package com.abrothers.cashreader

import android.content.Context
import android.media.AudioAttributes

class AppSettings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("cash_reader", Context.MODE_PRIVATE)

    var voice: String

        get() = (p.getString("voice", "Fatima") ?: "Fatima").let { if (it == "Female") "Fatima" else if (it == "Ajlan") "Azlan" else it }
        set(v) { p.edit().putString("voice", v).apply() }

    var autoFlash: Boolean
        get() = p.getBoolean("autoFlash", false)
        set(v) { p.edit().putBoolean("autoFlash", v).apply() }

    // 0 = manual only (flash button), 1 = automatic in low light, 2 = always on while scanning
    var flashMode: Int
        get() = p.getInt("flashMode", if (autoFlash) 2 else 0).coerceIn(0, 2)
        set(v) { p.edit().putInt("flashMode", v).apply() }

    var ttsDefault: Boolean
        get() = p.getBoolean("ttsDefault", false)
        set(v) { p.edit().putBoolean("ttsDefault", v).apply() }

    var logEnabled: Boolean
        get() = p.getBoolean("logEnabled", false)
        set(v) { p.edit().putBoolean("logEnabled", v).apply() }

    var ttsEngine: String
        get() = p.getString("ttsEngine", "") ?: ""
        set(v) { p.edit().putString("ttsEngine", v).apply() }

    var ttsLang: String
        get() = p.getString("ttsLang", "en") ?: "en"
        set(v) { p.edit().putString("ttsLang", v).apply() }

    var voiceLang: String
        get() = p.getString("voiceLang", "en") ?: "en"
        set(v) { p.edit().putString("voiceLang", v).apply() }

    var voiceSpeed: Float
        get() = p.getFloat("voiceSpeed", 1.0f)
        set(v) { p.edit().putFloat("voiceSpeed", v).apply() }

    var calculate: Boolean
        get() = p.getBoolean("calculate", false)
        set(v) { p.edit().putBoolean("calculate", v).apply() }

    var ttsSpeed: Float
        get() = p.getFloat("ttsSpeed", 1.0f)
        set(v) { p.edit().putFloat("ttsSpeed", v).apply() }

    var ttsChannel: Int
        get() = p.getInt("ttsChannel", 0).coerceIn(0, CHANNELS.size - 1)
        set(v) { p.edit().putInt("ttsChannel", v).apply() }

    fun channelUsage(): Int = CHANNELS[ttsChannel].second

    companion object {
        val SPEEDS = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f)
        val CHANNELS = listOf(
            "Music" to AudioAttributes.USAGE_MEDIA,
            "Notification" to AudioAttributes.USAGE_NOTIFICATION,
            "Accessibility" to AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
            "Alarm" to AudioAttributes.USAGE_ALARM,
            "Ringtone" to AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        )
    }
}
