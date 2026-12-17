package com.abrothers.cashreader

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

object AudioUtil {

    /**
     * Play an encrypted app-owned asset. A MediaPlayer error is reported separately
     * from normal completion so spoken announcements can fall back to Android TTS.
     */
    fun playAsset(
        context: Context,
        path: String,
        usage: Int = AudioAttributes.USAGE_MEDIA,
        onError: ((Int, Int) -> Unit)? = null,
        onFinished: () -> Unit
    ): MediaPlayer? {
        var mp: MediaPlayer? = null
        return try {
            val bytes = AudioCrypto.read(context, path)
            val player = MediaPlayer()
            mp = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(BytesDataSource(bytes))
            player.setOnCompletionListener { m ->
                try { m.release() } catch (_: Throwable) { }
                onFinished()
            }
            player.setOnErrorListener { m, what, extra ->
                ErrorLog.add(context, "MediaPlayer", "error what=$what extra=$extra path=$path")
                try { m.release() } catch (_: Throwable) { }
                onError?.invoke(what, extra)
                true
            }
            player.prepare()
            player.start()
            player
        } catch (e: Throwable) {
            ErrorLog.error(context, "Play $path", e)
            try { mp?.release() } catch (_: Throwable) { }
            null
        }
    }
}
