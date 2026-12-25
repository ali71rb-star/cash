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
                if (status == TextToSpeech.SUCCESS) ttsReady = true
                else ErrorLog.add(app, "TTS", "init failed, status=$status engine='${engine}'")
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

    private fun locale(code: String): Locale = when (code) {
        "ur" -> Locale("ur", "PK")
        "pa" -> Locale("pa", "IN")
        else -> Locale.ENGLISH
    }

    private var busyToken = 0

    // A speech that never reports 'done' (engine bug, missing voice data) must not block scanning for ever.
    private fun armWatchdog(ms: Long) {
        val token = ++busyToken
        main.postDelayed({ if (token == busyToken) busy = false }, ms)
    }

    fun languageAvailable(code: String): Boolean {
        val t = tts ?: return false
        if (!ttsReady) return false
        return try { t.isLanguageAvailable(locale(code)) >= TextToSpeech.LANG_AVAILABLE } catch (_: Throwable) { false }
    }

    fun beepThen(next: () -> Unit) {
        stop()
        busy = true
        armWatchdog(5000L)
        val mp = AudioUtil.playAsset(app, AudioCrypto.beepName()) {
            player = null
            next()
        }
        if (mp == null) next() else player = mp
    }

    fun speakAmount(amount: Int, useTts: Boolean, voice: String, finished: (() -> Unit)? = null) {
        stop()
        if (!useTts) {
            val v = resolveVoice(voice)
            if (v != null && playRecorded("voices/${settings.voiceLang}/$v/${AudioCrypto.fileName(settings.voiceLang, v, amount)}", finished)) return
            ErrorLog.add(app, "Voice", "Recorded voice '$voice' (${settings.voiceLang}) for $amount not available, using TTS")
        }
        say(Phrases.amountEn(amount), Phrases.amountUr(amount), finished, null, Phrases.amountPa(amount))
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

    fun playRecorded(path: String, finished: (() -> Unit)? = null): Boolean {
        busy = true
        armWatchdog(15000L)
        val mp = AudioUtil.playAsset(app, path) {
            player = null
            busy = false
            finished?.invoke()
        }
        if (mp == null) { busy = false; return false }
        player = mp
        val speed = settings.voiceSpeed
        if (speed != 1f) {
            try { mp.playbackParams = mp.playbackParams.setSpeed(speed) } catch (e: Throwable) { ErrorLog.error(app, "Voice speed", e) }
        }
        return true
    }

    fun say(
        en: String, ur: String, finished: (() -> Unit)? = null, lang: String? = null,
        pa: String? = null, blocking: Boolean = true
    ) {
        val t = tts
        if (t == null || !ttsReady) {
            ErrorLog.add(app, "TTS", "engine not ready")
            busy = false
            finished?.invoke()
            return
        }
        var text = en
        try {
            val wanted = lang ?: settings.ttsLang
            if (wanted == "pa") {
                if (languageAvailable("pa") && pa != null) {
                    t.setLanguage(locale("pa"))
                    text = pa
                } else {
                    ErrorLog.add(app, "TTS", "Punjabi voice not available in engine '${engineInUse.ifEmpty { "default" }}', speaking English")
                    t.setLanguage(Locale.ENGLISH)
                }
            } else if (wanted == "ur") {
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
        if (blocking) { busy = true; armWatchdog(15000L) }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                main.post { if (blocking) busy = false; finished?.invoke() }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post {
                    ErrorLog.add(app, "TTS", "speak error")
                    if (blocking) busy = false
                    finished?.invoke()
                }
            }
        })
        val result = t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cash_reader_utt")
        if (result != TextToSpeech.SUCCESS) {
            ErrorLog.add(app, "TTS", "speak() returned $result")
            if (blocking) busy = false
            finished?.invoke()
        }
    }

    fun stop() {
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
}
