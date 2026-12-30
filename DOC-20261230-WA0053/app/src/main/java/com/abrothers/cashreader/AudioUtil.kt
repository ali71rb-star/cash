package com.abrothers.cashreader

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

object AudioUtil {

    fun playAsset(context: Context, path: String, usage: Int = AudioAttributes.USAGE_MEDIA, onFinished: () -> Unit): MediaPlayer? {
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
            player.setOnCompletionListener { m -> m.release(); onFinished() }
            player.setOnErrorListener { m, what, extra ->
                ErrorLog.add(context, "MediaPlayer", "error what=$what extra=$extra path=$path")
                m.release(); onFinished(); true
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
