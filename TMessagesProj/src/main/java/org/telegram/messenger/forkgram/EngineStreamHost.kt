package org.telegram.messenger.forkgram

import androidx.annotation.Keep

@Keep
object EngineStreamHost {
    private val callbacks = object : EngineTlsStreams.Callbacks {
        override fun opened(id: Long) = nativeOpened(id)
        override fun received(id: Long, bytes: ByteArray, count: Int) = nativeReceived(id, bytes, count)
        override fun sent(id: Long, count: Int) = nativeSent(id, count)
        override fun closed(id: Long, error: String?) = nativeClosed(id, error)
    }
    private val streams = EngineTlsStreams(callbacks, resolve = EngineTlsDns::resolve)
    private val http2 = lazy {
        val client = EngineHttp2Streams.clientBuilder().dns { host -> EngineTlsDns.resolve(host) }.build()
        EngineHttp2Streams(callbacks, client)
    }
    private fun http2For(id: Long): EngineHttp2Streams? =
        if (http2.isInitialized()) http2.value.takeIf { it.owns(id) } else null

    @JvmStatic fun open(id: Long, host: String, port: Int, serverName: String, alpn: String, carrier: Boolean) {
        if (!carrier && alpn == "h2") http2.value.open(id, host, port, serverName)
        else streams.open(id, host, port, serverName, alpn, carrier)
    }
    @JvmStatic fun write(id: Long, bytes: ByteArray) {
        val relay = http2For(id)
        if (relay != null) relay.write(id, bytes) else streams.write(id, bytes)
    }
    @JvmStatic fun close(id: Long) {
        val relay = http2For(id)
        if (relay != null) relay.close(id) else streams.close(id)
    }
    @JvmStatic fun resume(id: Long) {
        val relay = http2For(id)
        if (relay != null) relay.resume(id) else streams.resume(id)
    }

    @JvmStatic private external fun nativeOpened(id: Long)
    @JvmStatic private external fun nativeReceived(id: Long, bytes: ByteArray, count: Int): Boolean
    @JvmStatic private external fun nativeSent(id: Long, count: Int)
    @JvmStatic private external fun nativeClosed(id: Long, error: String?)
}
