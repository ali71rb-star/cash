package com.abrothers.cashreader

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

class Beeper(private val context: Context, private val canBeep: () -> Boolean) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var player: MediaPlayer? = null
    private var lastBeepAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            beepNow()
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    private fun beepNow() {
        if (!canBeep()) return
        lastBeepAt = android.os.SystemClock.elapsedRealtime()
        player = AudioUtil.playAsset(context.applicationContext, AudioCrypto.beepName()) { player = null }
    }

    // Called when a note has just been seen: beep at once (not after up to 5 s) unless we beeped a moment ago.
    fun poke() {
        if (!running) return
        if (android.os.SystemClock.elapsedRealtime() - lastBeepAt >= 2500L) {
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        player?.let {
            try { it.stop() } catch (_: Throwable) { }
            try { it.release() } catch (_: Throwable) { }
        }
        player = null
    }

    companion object { const val INTERVAL_MS = 5000L }
}
