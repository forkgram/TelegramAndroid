package org.telegram.messenger.forkgram

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import org.telegram.messenger.FileLog
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC

object ImportedVoiceWaveform {
    const val KEY = "randomImportedVoiceWaveform"

    @JvmStatic
    fun isEnabled(): Boolean = MessagesController.getGlobalMainSettings().getBoolean(KEY, false)

    @JvmStatic
    fun isOggOpus(path: String): Boolean {
        if (MediaController.isOpusFile(path) == 1) return true
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(path)
            extractor.trackCount == 1 &&
                extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME) == "audio/opus"
        } catch (error: Exception) {
            FileLog.e(error)
            false
        } finally {
            extractor.release()
        }
    }

    @JvmStatic
    fun applySharedAudio(audio: TLRPC.TL_documentAttributeAudio, path: String) {
        apply(audio)
        try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                val milliseconds = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                if (milliseconds != null && milliseconds > 0) {
                    audio.duration = kotlin.math.ceil(milliseconds / 1000.0)
                }
            } finally {
                retriever.release()
            }
        } catch (error: Exception) {
            FileLog.e(error)
        }
    }

    @JvmStatic
    fun apply(audio: TLRPC.TL_documentAttributeAudio) {
        val sampleCount = 100
        val waveform = ByteArray((sampleCount * 5 + 7) / 8)
        for (i in 0 until sampleCount) {
            val value = 4 + Utilities.random.nextInt(28)
            val bit = i * 5
            val index = bit / 8
            val shift = bit % 8
            waveform[index] = (waveform[index].toInt() or (value shl shift)).toByte()
            if (shift > 3) {
                waveform[index + 1] = (waveform[index + 1].toInt() or (value ushr (8 - shift))).toByte()
            }
        }
        audio.waveform = waveform
        audio.flags = 4
    }
}
