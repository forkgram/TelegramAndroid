package org.telegram.messenger.forkgram

import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal class EngineTlsStreams(
    private val callbacks: Callbacks,
    private val socketFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val limit: Int = 64,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    interface Callbacks {
        fun opened(id: Long)
        fun received(id: Long, bytes: ByteArray, count: Int): Boolean
        fun sent(id: Long, count: Int)
        fun closed(id: Long, error: String?)
    }

    private val streams = ConcurrentHashMap<Long, Stream>()
    private val permits = Semaphore(limit)
    private fun executor(name: String) = ThreadPoolExecutor(
        0, limit, 30, TimeUnit.SECONDS, SynchronousQueue(),
        { runnable -> Thread(runnable, name).apply { isDaemon = true } },
    )
    private val readers = executor("MTProto TLS read")
    private val writers = executor("MTProto TLS write")

    fun open(id: Long, host: String, port: Int, serverName: String, alpn: String, carrier: Boolean) {
        if (carrier || host.isBlank() || serverName.isBlank() || port !in 1..65535 || !permits.tryAcquire()) {
            callbacks.closed(id, "TLS stream unavailable")
            return
        }
        val stream = Stream(id, host, port, serverName, alpn)
        if (streams.putIfAbsent(id, stream) != null) {
            permits.release()
            return
        }
        try {
            readers.execute(stream::read)
        } catch (_: RejectedExecutionException) {
            stream.end("TLS reader unavailable", true)
        }
    }

    fun write(id: Long, bytes: ByteArray) {
        streams[id]?.enqueue(bytes)
    }

    fun close(id: Long) {
        streams[id]?.end(null, false)
    }

    fun resume(id: Long) {
        streams[id]?.resume()
    }

    private inner class Stream(
        private val id: Long,
        private val host: String,
        private val port: Int,
        private val serverName: String,
        private val alpn: String,
    ) {
        private val lock = java.lang.Object()
        private val pending = ArrayDeque<ByteArray>()
        private var queuedBytes = 0
        private var stopped = false
        private var resumeEpoch = 0L
        private var activeSocket: Socket? = null

        private fun install(socket: Socket): Boolean = synchronized(lock) {
            if (stopped) false else {
                activeSocket = socket
                true
            }
        }

        fun enqueue(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val overflow = synchronized(lock) {
                if (stopped) return
                if (bytes.size > WRITE_WINDOW - queuedBytes) true else {
                    pending.addLast(bytes)
                    queuedBytes += bytes.size
                    lock.notifyAll()
                    false
                }
            }
            if (overflow) end("TLS write window exceeded", true)
        }

        fun resume() = synchronized(lock) {
            resumeEpoch++
            lock.notifyAll()
        }

        fun read() {
            var raw: Socket? = null
            try {
                val addresses = resolve(host).take(3)
                if (addresses.isEmpty()) throw UnknownHostException(host)
                var failure: Exception? = null
                for (address in addresses) {
                    val candidate = Socket()
                    if (!install(candidate)) { candidate.close(); return }
                    try {
                        candidate.tcpNoDelay = true
                        candidate.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT / addresses.size)
                        raw = candidate
                        break
                    } catch (e: Exception) {
                        failure = e
                        candidate.closeQuietly()
                    }
                }
                val connected = raw ?: throw failure ?: UnknownHostException(host)
                connected.soTimeout = CONNECT_TIMEOUT
                val tls = socketFactory.createSocket(connected, serverName, port, true) as SSLSocket
                if (!install(tls)) { tls.close(); return }
                val parameters = tls.sslParameters
                val endpointCheck = try {
                    SSLParameters::class.java.getMethod("setEndpointIdentificationAlgorithm", String::class.java)
                        .invoke(parameters, "HTTPS")
                    true
                } catch (_: ReflectiveOperationException) {
                    false
                }
                val protocols = alpn.split(",").filter { it.isNotEmpty() }.toTypedArray()
                if (protocols.isNotEmpty()) {
                    try {
                        SSLParameters::class.java.getMethod("setApplicationProtocols", Array<String>::class.java)
                            .invoke(parameters, protocols as Any)
                    } catch (_: ReflectiveOperationException) {
                        if (protocols.any { it != "http/1.1" }) throw IllegalStateException("TLS ALPN unsupported")
                    }
                }
                tls.sslParameters = parameters
                tls.startHandshake()
                if (!endpointCheck && !HttpsURLConnection.getDefaultHostnameVerifier().verify(serverName, tls.session)) {
                    throw javax.net.ssl.SSLPeerUnverifiedException("TLS hostname mismatch")
                }
                tls.soTimeout = 0
                callbacks.opened(id)
                writers.execute { writeLoop(tls) }
                val input = tls.inputStream
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val epoch = synchronized(lock) { if (stopped) return; resumeEpoch }
                    val count = input.read(buffer)
                    if (count < 0) { end(null, true); return }
                    if (count == 0) continue
                    if (!callbacks.received(id, buffer, count)) synchronized(lock) {
                        while (!stopped && resumeEpoch == epoch) lock.wait()
                        if (stopped) return
                    }
                }
            } catch (e: Exception) {
                end(if (e is EOFException) null else e.javaClass.simpleName, true)
            } finally {
                raw?.closeQuietly()
            }
        }

        private fun writeLoop(socket: SSLSocket) {
            try {
                val output = socket.outputStream
                while (true) {
                    val data = synchronized(lock) {
                        while (!stopped && pending.isEmpty()) lock.wait()
                        if (stopped) return
                        pending.removeFirst()
                    }
                    output.write(data)
                    output.flush()
                    synchronized(lock) { queuedBytes -= data.size }
                    callbacks.sent(id, data.size)
                }
            } catch (e: Exception) {
                end(e.javaClass.simpleName, true)
            }
        }

        fun end(error: String?, report: Boolean) {
            val socket = synchronized(lock) {
                if (stopped) return
                stopped = true
                pending.clear()
                lock.notifyAll()
                activeSocket.also { activeSocket = null }
            }
            socket?.closeQuietly()
            streams.remove(id, this)
            permits.release()
            if (report) callbacks.closed(id, error)
        }
    }

    private fun Socket.closeQuietly() {
        try { close() } catch (_: Exception) {}
    }

    private companion object {
        const val WRITE_WINDOW = 1024 * 1024
        const val CONNECT_TIMEOUT = 10000
    }
}
