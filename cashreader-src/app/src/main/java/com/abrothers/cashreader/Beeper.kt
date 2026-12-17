package com.abrothers.cashreader

import android.content.Context
import android.media.MediaPlayer

class Beeper(private val context: Context) {
    private var player: MediaPlayer? = null
    @Volatile var busy = false
        private set

    /** Play one scan beep, then run the announcement only after the beep completes. */
    fun playThen(onFinished: () -> Unit) {
        stop()
        busy = true
        var callbackDelivered = false
        val finish = {
            if (!callbackDelivered) {
                callbackDelivered = true
                busy = false
                player = null
                onFinished()
            }
        }
        val path = AudioCrypto.beepName()
        val mp = AudioUtil.playAsset(
            context.applicationContext,
            path,
            onError = { _, _ -> finish() }
        ) { finish() }
        if (mp == null) finish() else player = mp
    }

    fun stop() {
        player?.let {
            try { it.stop() } catch (_: Throwable) { }
            try { it.release() } catch (_: Throwable) { }
        }
        player = null
        busy = false
    }
}
