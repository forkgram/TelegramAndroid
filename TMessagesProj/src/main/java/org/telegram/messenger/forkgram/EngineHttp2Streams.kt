package org.telegram.messenger.forkgram

import java.io.ByteArrayOutputStream
import java.net.ProtocolException
import java.net.Proxy
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class EngineHttp2Streams(
    private val callbacks: EngineTlsStreams.Callbacks,
    private val client: OkHttpClient,
    private val limit: Int = 64,
) {
    private val streams = ConcurrentHashMap<Long, Stream>()
    private val permits = Semaphore(limit)
    private val budget = AtomicLong()
    private val workers = ThreadPoolExecutor(0, limit, 30, TimeUnit.SECONDS, SynchronousQueue(),
        { task -> Thread(task, "MTProto HTTP/2").apply { isDaemon = true } })

    fun owns(id: Long) = streams.containsKey(id)
    fun open(id: Long, host: String, port: Int, serverName: String) {
        if (host != serverName || host.isBlank() || port !in 1..65535 || !permits.tryAcquire()) {
            callbacks.closed(id, "HTTP/2 endpoint unavailable")
            return
        }
        val stream = try {
            Stream(id, HttpUrl.Builder().scheme("https").host(host).port(port).build())
        } catch (_: IllegalArgumentException) {
            permits.release()
            callbacks.closed(id, "Invalid HTTP/2 endpoint")
            return
        }
        if (streams.putIfAbsent(id, stream) != null) {
            permits.release()
            return
        }
        callbacks.opened(id)
    }
    fun write(id: Long, bytes: ByteArray) { streams[id]?.receiveRequest(bytes) }
    fun close(id: Long) { streams[id]?.end(null, false) }
    fun resume(id: Long) { streams[id]?.resume() }

    private fun reserve(count: Int): Boolean {
        while (true) {
            val current = budget.get()
            if (count > GLOBAL_BUDGET - current) return false
            if (budget.compareAndSet(current, current + count)) return true
        }
    }

    private data class Job(val path: String, val body: ByteArray)

    private inner class Stream(private val id: Long, private val base: HttpUrl) {
        private val lock = java.lang.Object()
        private val pending = ArrayDeque<Job>()
        private val head = ByteArrayOutputStream()
        private var tail = 0
        private var path = ""
        private var body: ByteArray? = null
        private var bodyOffset = 0
        private var ownedBytes = 0
        private var running = false
        private var stopped = false
        private var resumeEpoch = 0L
        private var activeCall: Call? = null

        private fun reserveBody(count: Int): Boolean {
            if (count !in 1..MAX_REQUEST || count > PER_STREAM_BUDGET - ownedBytes || !reserve(count)) return false
            ownedBytes += count
            return true
        }

        private fun releaseBody(count: Int) {
            ownedBytes -= count
            budget.addAndGet(-count.toLong())
        }

        private fun parseHead(): Boolean {
            val lines = head.toString("US-ASCII").removeSuffix("\r\n\r\n").split("\r\n")
            head.reset()
            tail = 0
            if (lines.size != 5) return false
            path = when (lines[0]) {
                "POST /api HTTP/1.1" -> "/api"
                "POST /api_test HTTP/1.1" -> "/api_test"
                else -> return false
            }
            val hostHeader = lines[1]
            if (hostHeader != "Host: ${base.host}:${base.port}" &&
                !(base.port == 443 && hostHeader == "Host: ${base.host}")) return false
            if (lines[2] != "Connection: keep-alive" || lines[3] != "Content-Type: application/octet-stream") return false
            val prefix = "Content-Length: "
            if (!lines[4].startsWith(prefix)) return false
            val count = lines[4].substring(prefix.length).toIntOrNull() ?: return false
            if (!reserveBody(count)) return false
            try { body = ByteArray(count) } catch (_: OutOfMemoryError) { releaseBody(count); return false }
            bodyOffset = 0
            return true
        }

        fun receiveRequest(bytes: ByteArray) {
            var launch = false
            val valid = synchronized(lock) {
                if (stopped) return
                var at = 0
                while (at < bytes.size) {
                    var current = body
                    if (current == null) {
                        val b = bytes[at++].toInt() and 255
                        head.write(b)
                        tail = (tail shl 8) or b
                        if (head.size() > MAX_HEAD) return@synchronized false
                        if (tail == 0x0d0a0d0a && !parseHead()) return@synchronized false
                    } else {
                        val count = minOf(current.size - bodyOffset, bytes.size - at)
                        bytes.copyInto(current, bodyOffset, at, at + count)
                        at += count
                        bodyOffset += count
                        if (bodyOffset == current.size) {
                            if (pending.size >= MAX_QUEUED) return@synchronized false
                            pending.addLast(Job(path, current))
                            body = null
                            bodyOffset = 0
                        }
                    }
                }
                if (!running && pending.isNotEmpty()) { running = true; launch = true }
                true
            }
            if (!valid) { end("Invalid or oversized HTTP/2 request", true); return }
            callbacks.sent(id, bytes.size)
            if (launch) {
                try { workers.execute(::work) }
                catch (_: RejectedExecutionException) { end("HTTP/2 worker unavailable", true) }
            }
        }

        fun resume() = synchronized(lock) { resumeEpoch++; lock.notifyAll() }

        private fun receive(bytes: ByteArray, count: Int = bytes.size): Boolean {
            val epoch = synchronized(lock) { if (stopped) return false; resumeEpoch }
            if (!callbacks.received(id, bytes, count)) synchronized(lock) {
                while (!stopped && resumeEpoch == epoch) lock.wait()
                if (stopped) return false
            }
            return synchronized(lock) { !stopped }
        }

        private fun work() {
            while (true) {
                val job = synchronized(lock) {
                    if (stopped || pending.isEmpty()) { running = false; return }
                    pending.removeFirst()
                }
                try {
                    val request = Request.Builder().url(base.newBuilder().encodedPath(job.path).build())
                        .header("Accept-Encoding", "identity")
                        .header("Cache-Control", "no-store")
                        .post(job.body.toRequestBody("application/octet-stream".toMediaType())).build()
                    val call = client.newCall(request)
                    synchronized(lock) {
                        if (stopped) { call.cancel(); return }
                        activeCall = call
                    }
                    call.execute().use { response ->
                        if (response.protocol != Protocol.HTTP_2) throw ProtocolException("HTTP/2 not negotiated")
                        val contentType = response.header("Content-Type")?.takeIf { it.none { c -> c == '\r' || c == '\n' } }
                        val headers = buildString {
                            append("HTTP/1.1 ${response.code} Relay\r\n")
                            if (contentType != null) append("Content-Type: ").append(contentType).append("\r\n")
                            append("Connection: keep-alive\r\nTransfer-Encoding: chunked\r\n\r\n")
                        }.toByteArray(Charsets.US_ASCII)
                        if (!receive(headers)) return
                        var total = 0
                        val input = response.body.byteStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            total += count
                            if (total > MAX_RESPONSE) throw ProtocolException("HTTP/2 response too large")
                            if (!receive((count.toString(16) + "\r\n").toByteArray(Charsets.US_ASCII)) ||
                                !receive(buffer, count) || !receive("\r\n".toByteArray(Charsets.US_ASCII))) return
                        }
                        if (!receive("0\r\n\r\n".toByteArray(Charsets.US_ASCII))) return
                    }
                } catch (e: Exception) {
                    end(e.javaClass.simpleName, true)
                    return
                } finally {
                    synchronized(lock) { activeCall = null; releaseBody(job.body.size) }
                }
            }
        }

        fun end(error: String?, report: Boolean) {
            val call = synchronized(lock) {
                if (stopped) return
                stopped = true
                body?.let { releaseBody(it.size) }
                body = null
                for (job in pending) releaseBody(job.body.size)
                pending.clear()
                lock.notifyAll()
                activeCall
            }
            call?.cancel()
            streams.remove(id, this)
            permits.release()
            if (report) callbacks.closed(id, error)
        }
    }

    companion object {
        const val MAX_HEAD = 4096
        const val MAX_REQUEST = 2 * 1024 * 1024
        const val MAX_RESPONSE = 4 * 1024 * 1024
        const val MAX_QUEUED = 8
        const val PER_STREAM_BUDGET = 8 * 1024 * 1024
        const val GLOBAL_BUDGET = 32L * 1024 * 1024
        fun clientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .writeTimeout(65, TimeUnit.SECONDS)
            .callTimeout(65, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                if (chain.connection()?.protocol() != Protocol.HTTP_2) throw ProtocolException("HTTP/2 not negotiated")
                chain.proceed(chain.request())
            }
    }
}
