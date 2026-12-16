package com.abrothers.cashreader

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class Speaker(context: Context) {
    private val app = context.applicationContext
    private val settings = AppSettings(app)
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var engineInUse = ""
    private var player: MediaPlayer? = null
    private var playbackToken = 0L
    private var playbackWatchdog: Runnable? = null
    private var utteranceToken = 0L
    private var utteranceWatchdog: Runnable? = null
    private var pendingSpeech: PendingSpeech? = null

    private data class PendingSpeech(
        val en: String,
        val ur: String,
        val finished: (() -> Unit)?,
        val lang: String?
    )

    @Volatile
    var busy = false
        private set

    init { createTts(settings.ttsEngine) }

    private fun createTts(engine: String) {
        try { tts?.shutdown() } catch (_: Throwable) { }
        ttsReady = false
        engineInUse = engine
        try {
            val listener = TextToSpeech.OnInitListener { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    main.post { flushPendingSpeech() }
                } else {
                    ErrorLog.add(app, "TTS", "init failed, status=$status engine='$engine'")
                }
            }
            tts = if (engine.isEmpty()) TextToSpeech(app, listener) else TextToSpeech(app, listener, engine)
        } catch (e: Throwable) {
            ErrorLog.error(app, "TTS init", e)
        }
    }

    fun setEngine(pkg: String) {
        stop()
        createTts(pkg)
    }

    fun syncEngine() {
        if (settings.ttsEngine != engineInUse) createTts(settings.ttsEngine)
    }

    fun engines(): List<TextToSpeech.EngineInfo> = try {
        if (ttsReady) tts?.engines ?: emptyList() else emptyList()
    } catch (e: Throwable) {
        ErrorLog.error(app, "TTS engines", e); emptyList()
    }

    private fun locale(code: String): Locale = if (code == "ur") Locale("ur", "PK") else Locale.ENGLISH

    fun languageAvailable(code: String): Boolean {
        val t = tts ?: return false
        if (!ttsReady) return false
        return try { t.isLanguageAvailable(locale(code)) >= TextToSpeech.LANG_AVAILABLE } catch (_: Throwable) { false }
    }

    fun speakAmount(amount: Int, useTts: Boolean, voice: String, finished: (() -> Unit)? = null) {
        stop()
        val fallbackLanguage = if (useTts) settings.ttsLang else settings.voiceLang
        if (!useTts) {
            val v = resolveVoice(voice)
            if (v != null) {
                val path = "voices/${settings.voiceLang}/$v/${AudioCrypto.fileName(settings.voiceLang, v, amount)}"
                val fallback = {
                    ErrorLog.add(app, "Voice fallback", "Recorded voice failed for $amount; using Android TTS")
                    say(Phrases.amountEn(amount), Phrases.amountUr(amount), finished, fallbackLanguage)
                }
                if (playRecorded(path, finished, fallback)) return
                ErrorLog.add(app, "Voice", "Recorded voice '$voice' (${settings.voiceLang}) for $amount could not start; using Android TTS")
            } else {
                ErrorLog.add(app, "Voice", "Recorded voice '$voice' (${settings.voiceLang}) is unavailable; using Android TTS")
            }
        }
        say(Phrases.amountEn(amount), Phrases.amountUr(amount), finished, fallbackLanguage)
    }

    private fun resolveVoice(voice: String): String? {
        val list = try {
            app.assets.list("voices/${settings.voiceLang}")?.sorted() ?: emptyList()
        } catch (_: Throwable) { emptyList() }
        return when {
            list.isEmpty() -> null
            voice in list -> voice
            else -> list.first()
        }
    }

    fun playRecorded(
        path: String,
        finished: (() -> Unit)? = null,
        onFailure: (() -> Unit)? = null
    ): Boolean {
        busy = true
        val token = ++playbackToken
        val mp = AudioUtil.playAsset(
            app,
            path,
            onError = { what, extra ->
                main.post {
                    if (token == playbackToken) {
                        playbackWatchdog?.let(main::removeCallbacks)
                        playbackWatchdog = null
                        playbackToken++ // Ignore any late completion callback from this failed player.
                        player = null // AudioUtil already released the failed player.
                        busy = false
                        ErrorLog.add(app, "Voice playback", "asynchronous failure what=$what extra=$extra path=$path")
                        onFailure?.invoke() ?: finished?.invoke()
                    }
                }
            },
            onFinished = {
                main.post {
                    if (token == playbackToken) {
                        playbackWatchdog?.let(main::removeCallbacks)
                        playbackWatchdog = null
                        player = null
                        busy = false
                        ErrorLog.info(app, "Voice playback", "completed path=$path")
                        finished?.invoke()
                    }
                }
            }
        )
        if (mp == null) {
            busy = false
            return false
        }
        player = mp
        ErrorLog.info(app, "Voice playback", "started path=$path")
        // All bundled amount recordings are <= 2.2 seconds. A missing completion
        // callback must not leave busy=true forever and permanently silence the scanner.
        val watchdog = Runnable {
            if (token == playbackToken && player === mp) {
                player = null
                playbackToken++
                try { mp.stop() } catch (_: Throwable) { }
                try { mp.release() } catch (_: Throwable) { }
                playbackWatchdog = null
                busy = false
                ErrorLog.add(app, "Voice playback", "watchdog timeout path=$path; using Android TTS")
                onFailure?.invoke() ?: finished?.invoke()
            }
        }
        playbackWatchdog = watchdog
        main.postDelayed(watchdog, RECORDED_VOICE_TIMEOUT_MS)
        return true
    }

    fun say(en: String, ur: String, finished: (() -> Unit)? = null, lang: String? = null) {
        val t = tts
        if (t == null || !ttsReady) {
            pendingSpeech = PendingSpeech(en, ur, finished, lang)
            busy = true
            main.removeCallbacks(pendingSpeechTimeout)
            main.postDelayed(pendingSpeechTimeout, TTS_INIT_TIMEOUT_MS)
            ErrorLog.add(app, "TTS", "engine not ready; queued announcement")
            return
        }
        speakNow(t, en, ur, finished, lang)
    }

    private val pendingSpeechTimeout = Runnable {
        val pending = pendingSpeech ?: return@Runnable
        pendingSpeech = null
        busy = false
        ErrorLog.add(app, "TTS", "engine did not become ready before queued announcement timeout")
        pending.finished?.invoke()
    }

    private fun flushPendingSpeech() {
        val pending = pendingSpeech ?: return
        pendingSpeech = null
        main.removeCallbacks(pendingSpeechTimeout)
        val t = tts
        if (t == null || !ttsReady) {
            pendingSpeech = pending
            return
        }
        speakNow(t, pending.en, pending.ur, pending.finished, pending.lang)
    }

    private fun speakNow(t: TextToSpeech, en: String, ur: String, finished: (() -> Unit)?, lang: String?) {
        var text = en
        try {
            if ((lang ?: settings.ttsLang) == "ur") {
                if (languageAvailable("ur")) {
                    t.setLanguage(locale("ur"))
                    text = ur
                } else {
                    ErrorLog.add(app, "TTS", "Urdu voice not available in engine '${engineInUse.ifEmpty { "default" }}', speaking English")
                    t.setLanguage(Locale.ENGLISH)
                }
            } else {
                t.setLanguage(Locale.ENGLISH)
            }
        } catch (e: Throwable) {
            ErrorLog.error(app, "TTS language", e)
        }
        try {
            t.setSpeechRate(settings.ttsSpeed)
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(settings.channelUsage())
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (e: Throwable) {
            ErrorLog.error(app, "TTS speed/channel", e)
        }

        val token = ++utteranceToken
        busy = true
        val watchdog = Runnable {
            if (token == utteranceToken && busy) {
                busy = false
                utteranceWatchdog = null
                ErrorLog.add(app, "TTS", "utterance watchdog timeout")
                finished?.invoke()
            }
        }
        utteranceWatchdog?.let(main::removeCallbacks)
        utteranceWatchdog = watchdog
        main.postDelayed(watchdog, TTS_SPEECH_TIMEOUT_MS)

        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                main.post {
                    if (token == utteranceToken) {
                        utteranceWatchdog?.let(main::removeCallbacks)
                        utteranceWatchdog = null
                        busy = false
                        finished?.invoke()
                    }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post {
                    if (token == utteranceToken) {
                        utteranceWatchdog?.let(main::removeCallbacks)
                        utteranceWatchdog = null
                        ErrorLog.add(app, "TTS", "speak error")
                        busy = false
                        finished?.invoke()
                    }
                }
            }
        })
        val result = t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cash_reader_utt_$token")
        if (result != TextToSpeech.SUCCESS) {
            utteranceWatchdog?.let(main::removeCallbacks)
            utteranceWatchdog = null
            ErrorLog.add(app, "TTS", "speak() returned $result")
            busy = false
            finished?.invoke()
        } else {
            ErrorLog.info(app, "TTS", "utterance queued lang=${lang ?: settings.ttsLang}")
        }
    }

    fun stop() {
        playbackToken++
        utteranceToken++
        playbackWatchdog?.let(main::removeCallbacks)
        playbackWatchdog = null
        utteranceWatchdog?.let(main::removeCallbacks)
        utteranceWatchdog = null
        main.removeCallbacks(pendingSpeechTimeout)
        pendingSpeech = null
        busy = false
        try { tts?.stop() } catch (_: Throwable) { }
        player?.let {
            try { it.stop() } catch (_: Throwable) { }
            try { it.release() } catch (_: Throwable) { }
        }
        player = null
    }

    fun shutdown() {
        stop()
        try { tts?.shutdown() } catch (_: Throwable) { }
        tts = null
    }

    companion object {
        private const val RECORDED_VOICE_TIMEOUT_MS = 4_500L
        private const val TTS_INIT_TIMEOUT_MS = 8_000L
        private const val TTS_SPEECH_TIMEOUT_MS = 15_000L
    }
}
