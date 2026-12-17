package com.abrothers.cashreader

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

class Beeper(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var generation = 0L
    private var completionWatchdog: Runnable? = null

    @Volatile var busy = false
        private set

    /** Play one scan beep, then run the announcement once. A watchdog prevents
     * a missing OEM MediaPlayer completion callback from silencing the scanner. */
    fun playThen(onFinished: () -> Unit) {
        stop()
        val request = ++generation
        val delivered = AtomicBoolean(false)
        busy = true

        val finish: () -> Unit = {
            main.post {
                if (request == generation && delivered.compareAndSet(false, true)) {
                    completionWatchdog?.let(main::removeCallbacks)
                    completionWatchdog = null
                    player = null
                    busy = false
                    onFinished()
                }
            }
            Unit
        }

        val path = AudioCrypto.beepName()
        val mediaPlayer = AudioUtil.playAsset(
            context.applicationContext,
            path,
            onError = { _, _ -> finish() }
        ) { finish() }

        if (mediaPlayer == null) {
            finish()
            return
        }
        player = mediaPlayer
        val watchdog = Runnable {
            if (request == generation && delivered.compareAndSet(false, true)) {
                try { mediaPlayer.stop() } catch (_: Throwable) { }
                try { mediaPlayer.release() } catch (_: Throwable) { }
                player = null
                completionWatchdog = null
                busy = false
                onFinished()
            }
        }
        completionWatchdog = watchdog
        main.postDelayed(watchdog, 2500L)
    }

    fun stop() {
        generation++
        completionWatchdog?.let(main::removeCallbacks)
        completionWatchdog = null
        player?.let {
            try { it.stop() } catch (_: Throwable) { }
            try { it.release() } catch (_: Throwable) { }
        }
        player = null
        busy = false
    }
}
