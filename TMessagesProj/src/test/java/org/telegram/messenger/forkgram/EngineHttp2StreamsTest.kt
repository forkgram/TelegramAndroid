package org.telegram.messenger.forkgram

import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Test

class EngineHttp2StreamsTest {
    @Test fun multiplexedMediaRelay() {
        val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        fun server(protocols: List<Protocol> = listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)): MockWebServer {
            return MockWebServer().apply { useHttps(serverCerts.sslSocketFactory()); this.protocols = protocols; start() }
        }
        fun client() = EngineHttp2Streams.clientBuilder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager).build()
        class Events: EngineTlsStreams.Callbacks {
            val chunks = ConcurrentHashMap<Long, ByteArrayOutputStream>()
            val closed = LinkedBlockingQueue<Long>()
            val opened = LinkedBlockingQueue<Long>()
            val complete = LinkedBlockingQueue<Long>()
            val paused = CountDownLatch(1)
            @Volatile var pauseId = -1L
            override fun opened(id: Long) { opened.add(id) }
            override fun received(id: Long, bytes: ByteArray, count: Int): Boolean {
                val stream = chunks.computeIfAbsent(id) { ByteArrayOutputStream() }
                synchronized(stream) { stream.write(bytes, 0, count) }
                if (id == pauseId) { pauseId = -1; paused.countDown(); return false }
                if (String(bytes, 0, count, Charsets.US_ASCII) == "0\r\n\r\n") complete.add(id)
                return true
            }
            override fun sent(id: Long, count: Int) {}
            override fun closed(id: Long, error: String?) { closed.add(id) }
            fun completeId(): Long = checkNotNull(complete.poll(10, TimeUnit.SECONDS))
            fun awaitClosed(): Long = checkNotNull(closed.poll(10, TimeUnit.SECONDS))
            fun data(id: Long): String {
                val stream = checkNotNull(chunks[id])
                return synchronized(stream) { stream.toString("UTF-8") }
            }
        }
        fun wire(port: Int, body: ByteArray, path: String = "/api", host: String = "localhost"): ByteArray =
            ("POST $path HTTP/1.1\r\nHost: $host:$port\r\nConnection: keep-alive\r\nContent-Type: application/octet-stream\r\nContent-Length: " + body.size + "\r\n\r\n").toByteArray() + body

        server().use { s ->
            val events = Events(); val bridge = EngineHttp2Streams(events, client())
            fun open(id: Long) { bridge.open(id, "localhost", s.port, "localhost"); check(events.opened.poll(2, TimeUnit.SECONDS)==id) }
            fun post(id: Long, payload: ByteArray, path: String="/api") { bridge.write(id, wire(s.port,payload,path)) }
            s.enqueue(MockResponse.Builder().body("warm").setHeader("Content-Type","application/octet-stream").build())
            open(1); events.pauseId=1
            val w = wire(s.port,"hello".toByteArray())
            for (byte in w) bridge.write(1, byteArrayOf(byte))
            check(events.paused.await(10,TimeUnit.SECONDS))
            check(events.complete.poll(200,TimeUnit.MILLISECONDS)==null)
            bridge.resume(1)
            check(events.completeId()==1L)
            val first=s.takeRequest(5,TimeUnit.SECONDS)!!
            check(first.method=="POST" && first.target=="/api" && first.body!!.utf8()=="hello")
            check(events.data(1).contains("4\r\nwarm\r\n0\r\n\r\n"))
            println("PASS fragmented request, trusted TLS, chunked response and read backpressure")

            val both = CountDownLatch(2)
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    both.countDown()
                    check(both.await(5,TimeUnit.SECONDS)) { "Requests did not overlap" }
                    return MockResponse.Builder().body(request.target).build()
                }
            }
            open(2); open(3)
            val large = ByteArray(1500000) { (it % 251).toByte() }
            val l = wire(s.port,large)
            for (i in l.indices step 16384) bridge.write(2,l.copyOfRange(i,minOf(i+16384,l.size)))
            post(3,"small".toByteArray(),"/api_test")
            val results=setOf(events.completeId(),events.completeId())
            check(results==setOf(2L,3L))
            val r2=s.takeRequest(5,TimeUnit.SECONDS)!!; val r3=s.takeRequest(5,TimeUnit.SECONDS)!!
            check(r2.connectionIndex==first.connectionIndex && r3.connectionIndex==first.connectionIndex)
            check(listOf(r2,r3).first { it.target=="/api" }.body!!.toByteArray().contentEquals(large))
            check(listOf(r2,r3).first { it.target=="/api_test" }.body!!.utf8()=="small")
            println("PASS two simultaneous HTTP/2 POSTs multiplexed over one TLS connection, 1.5 MB request")

            open(4); bridge.write(4,wire(s.port,"bad".toByteArray(),"/wrong"))
            check(events.awaitClosed()==4L); check(s.requestCount==3)
            println("PASS malformed path rejected before network")
            open(5); bridge.write(5,wire(s.port,"bad".toByteArray(),host="other.local"))
            check(events.awaitClosed()==5L); check(s.requestCount==3)
            println("PASS mismatched Host rejected before network")
            for (id in listOf(1L,2L,3L)) bridge.close(id)
            check(events.closed.poll(200,TimeUnit.MILLISECONDS)==null)
            println("PASS explicit close does not report duplicate end")
        }
        server(listOf(Protocol.HTTP_1_1)).use { s ->
            val events=Events(); val bridge=EngineHttp2Streams(events,client())
            bridge.open(6,"localhost",s.port,"localhost")
            bridge.write(6,wire(s.port,"not-sent".toByteArray()))
            check(events.awaitClosed()==6L); check(s.requestCount==0)
            println("PASS HTTP/1.1-only endpoint rejects before sending POST, allowing WSS fallback")
        }
        server().use { s ->
            val events=Events(); val bridge=EngineHttp2Streams(events,EngineHttp2Streams.clientBuilder().build())
            bridge.open(7,"localhost",s.port,"localhost")
            bridge.write(7,wire(s.port,"not-sent".toByteArray()))
            check(events.awaitClosed()==7L); check(s.requestCount==0)
            println("PASS untrusted certificate does not send POST")
        }
}
}
