package org.telegram.messenger.forkgram

import androidx.annotation.Keep

@Keep
object EngineStreamHost {
    private val streams = EngineTlsStreams(object : EngineTlsStreams.Callbacks {
        override fun opened(id: Long) = nativeOpened(id)
        override fun received(id: Long, bytes: ByteArray, count: Int) = nativeReceived(id, bytes, count)
        override fun sent(id: Long, count: Int) = nativeSent(id, count)
        override fun closed(id: Long, error: String?) = nativeClosed(id, error)
    }, resolve = EngineTlsDns::resolve)

    @JvmStatic fun open(id: Long, host: String, port: Int, serverName: String, alpn: String, carrier: Boolean) =
        streams.open(id, host, port, serverName, alpn, carrier)
    @JvmStatic fun write(id: Long, bytes: ByteArray) = streams.write(id, bytes)
    @JvmStatic fun close(id: Long) = streams.close(id)
    @JvmStatic fun resume(id: Long) = streams.resume(id)


    @JvmStatic private external fun nativeOpened(id: Long)
    @JvmStatic private external fun nativeReceived(id: Long, bytes: ByteArray, count: Int): Boolean
    @JvmStatic private external fun nativeSent(id: Long, count: Int)
    @JvmStatic private external fun nativeClosed(id: Long, error: String?)
}
