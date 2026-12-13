package com.abrothers.cashreader

import android.app.AlertDialog
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

class TutorialActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var transfer: Future<*>? = null
    private var player: MediaPlayer? = null
    private var tick: Runnable? = null
    private lateinit var status: TextView
    private lateinit var download: Button
    private lateinit var pause: Button
    private lateinit var seek: SeekBar
    private lateinit var times: TextView
    private lateinit var progress: ProgressBar
    private lateinit var rewind: Button
    private lateinit var forward: Button
    private lateinit var tutorialName: TextView

    private val localFile by lazy { PrivateDownloads.target(File(filesDir, "tutorial"), "cash-reader-tutorial.mp3") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        fun label(value: String, size: Float = 17f) = TextView(this).apply { text = value; textSize = size; setPadding(0, 10, 0, 10) }
        root.addView(label("How to use Cash Reader", 22f))
        status = label("Ready to download this tutorial.", 15f); root.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE; max = 100 }
        root.addView(progress)
        download = Button(this).apply { text = "Download" }; root.addView(download)
        tutorialName = label("How to use Cash Reader Created by A Brothers.mp3", 16f).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }
        root.addView(tutorialName)
        times = label("00:00 / 00:00", 14f).apply { visibility = View.GONE }; root.addView(times)
        seek = SeekBar(this).apply { visibility = View.GONE; contentDescription = "Tutorial playback position" }; root.addView(seek)
        rewind = Button(this).apply { text = "Rewind 10 seconds"; visibility = View.GONE }; root.addView(rewind)
        pause = Button(this).apply { text = "Pause"; visibility = View.GONE }; root.addView(pause)
        forward = Button(this).apply { text = "Fast Forward 10 seconds"; visibility = View.GONE }; root.addView(forward)
        setContentView(root)

        if (localFile.isFile && localFile.length() > 0) ready("Already downloaded tutorial. Long press the tutorial name to delete.")
        download.setOnClickListener { startDownload() }
        tutorialName.setOnClickListener { startPlayback() }
        tutorialName.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle("Delete tutorial?")
                .setMessage("Are you sure you want to delete the downloaded tutorial?")
                .setNegativeButton("No", null)
                .setPositiveButton("Yes") { _, _ ->
                    releasePlayer()
                    if (localFile.exists() && localFile.delete()) {
                        status.text = "Tutorial deleted."
                        tutorialName.visibility = View.GONE
                        listOf(times, seek, rewind, pause, forward).forEach { it.visibility = View.GONE }
                        download.visibility = View.VISIBLE
                        download.isEnabled = true
                        download.text = "Download"
                    } else {
                        status.text = "Could not delete the tutorial."
                    }
                }
                .show()
            true
        }
        pause.setOnClickListener { player?.let { runCatching { if (it.isPlaying) it.pause() else it.start() }; pause.text = if (it.isPlaying) "Pause" else "Play" } }
        rewind.setOnClickListener { player?.let { runCatching { it.seekTo((it.currentPosition - 10000).coerceAtLeast(0)) } } }
        forward.setOnClickListener { player?.let { mp -> runCatching { mp.seekTo((mp.currentPosition + 10000).coerceAtMost(mp.duration)) } } }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) { if (fromUser) runCatching { player?.seekTo(value) } }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun startDownload() {
        download.isEnabled = false
        progress.visibility = View.VISIBLE
        status.text = "Downloading in progress…"
        transfer = worker.submit {
            var last = -1
            runCatching {
                PrivateDownloads.fetch(TUTORIAL_URL, localFile, 50L * 1024 * 1024, progress = { done, total ->
                    val percent = if (total > 0) (done * 100 / total).toInt() else -1
                    if (percent != last) { last = percent; handler.post { progress.isIndeterminate = percent < 0; if (percent >= 0) progress.progress = percent; status.text = if (percent >= 0) "Downloading… $percent%" else "Downloading…" } }
                }, validate = { file ->
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        check((retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) > 0) {
                            "Invalid tutorial audio"
                        }
                    } finally {
                        retriever.release()
                    }
                })
            }.onSuccess { handler.post { progress.visibility = View.GONE; download.isEnabled = true; ready("Download successfully completed.") } }
                .onFailure { e -> handler.post { progress.visibility = View.GONE; download.isEnabled = true; download.text = "Try Again"; status.text = "Download failed: ${e.message ?: "Please try again."}" } }
        }
    }

    private fun ready(message: String) {
        status.text = message
        download.visibility = View.GONE
        tutorialName.visibility = View.VISIBLE
    }

    private fun startPlayback() {
        if (!localFile.isFile) { status.text = "Please download the tutorial first."; return }
        releasePlayer()
        val mp = MediaPlayer(); player = mp
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(localFile.absolutePath)
            mp.setOnPreparedListener { readyPlayer(it) }
            mp.setOnCompletionListener { pause.text = "Play" }
            mp.setOnErrorListener { _, what, extra -> status.text = "Tutorial playback error ($what/$extra)"; true }
            mp.prepareAsync()
        } catch (e: Exception) { status.text = "Playback failed: ${e.message}"; releasePlayer() }
    }

    private fun readyPlayer(mp: MediaPlayer) {
        listOf(times, seek, rewind, pause, forward).forEach { it.visibility = View.VISIBLE }
        seek.max = mp.duration.coerceAtLeast(1)
        mp.start(); pause.text = "Pause"
        tick = object : Runnable {
            override fun run() {
                if (player !== mp) return
                runCatching { seek.progress = mp.currentPosition; times.text = "${time(mp.currentPosition)} / ${time(mp.duration)}"; pause.text = if (mp.isPlaying) "Pause" else "Play" }
                handler.postDelayed(this, 500)
            }
        }
        handler.post(tick!!)
    }

    private fun time(ms: Int): String = "%02d:%02d".format(ms / 60000, (ms / 1000) % 60)
    private fun releasePlayer() { tick?.let(handler::removeCallbacks); tick = null; runCatching { player?.release() }; player = null }
    override fun onDestroy() { transfer?.cancel(true); releasePlayer(); worker.shutdownNow(); super.onDestroy() }

    companion object {
        private const val TUTORIAL_URL = "https://raw.githubusercontent.com/ali71rb-star/Cash-Reader-Created-by-A-Brothers/main/How%20to%20use%20Cash%20Reader%20Created%20by%20A%20Brothers.mp3"
    }
}
