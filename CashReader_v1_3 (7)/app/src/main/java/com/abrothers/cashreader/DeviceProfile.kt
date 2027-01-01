package com.abrothers.cashreader

import android.os.Build
import android.util.Size

/**
 * Per-manufacturer camera / OCR settings.
 *
 * previewOcr  : every second frame is read from the on-screen preview instead of the ImageAnalysis stream
 *               (needed on phones whose analysis stream gives unreadable text, e.g. Samsung).
 * bound       : analysis frame size requested (4:3).
 * frameGapMs  : minimum gap between analysed frames (slower phones get more time per frame).
 *
 * Unknown brands get the default profile. The app also switches on preview OCR by itself if the
 * analysis stream stays blind (see MainActivity), so a missing brand here is not fatal.
 */
object DeviceProfile {
    class Profile(
        val name: String,
        val previewOcr: Boolean,
        val bound: Size,
        val frameGapMs: Long = 120L
    )

    private val DEFAULT = Profile("default", false, Size(1280, 960))

    private val SAMSUNG = Profile("samsung (preview OCR, analysis up to 1920x1440)", true, Size(1920, 1440))
    private val TRANSSION = Profile("transsion tecno/infinix/itel (entry-level, slower frames)", false, Size(1280, 960), 180L)
    private val CHINESE_HIGH = Profile("xiaomi/oppo/vivo/realme/honor class (1600x1200)", false, Size(1600, 1200))
    private val ENTRY = Profile("zte/nokia/motorola/other (1280x960)", false, Size(1280, 960), 150L)

    private val BRANDS: Map<String, Profile> = mapOf(
        "samsung" to SAMSUNG,
        "tecno" to TRANSSION, "tecno mobile" to TRANSSION, "infinix" to TRANSSION, "infinix mobility limited" to TRANSSION,
        "itel" to TRANSSION, "transsion" to TRANSSION, "spice" to TRANSSION,
        "xiaomi" to CHINESE_HIGH, "redmi" to CHINESE_HIGH, "poco" to CHINESE_HIGH, "blackshark" to CHINESE_HIGH,
        "oppo" to CHINESE_HIGH, "realme" to CHINESE_HIGH, "oneplus" to CHINESE_HIGH,
        "vivo" to CHINESE_HIGH, "iqoo" to CHINESE_HIGH,
        "huawei" to CHINESE_HIGH, "honor" to CHINESE_HIGH,
        "zte" to ENTRY, "nubia" to ENTRY, "nokia" to ENTRY, "hmd global" to ENTRY, "hmd" to ENTRY,
        "motorola" to ENTRY, "lenovo" to ENTRY, "alcatel" to ENTRY, "tcl" to ENTRY,
        "qmobile" to ENTRY, "voice" to ENTRY, "g'five" to ENTRY, "gfive" to ENTRY, "symphony" to ENTRY,
        "vgo" to ENTRY, "lava" to ENTRY, "micromax" to ENTRY, "sparx" to ENTRY, "zong" to ENTRY, "jazz" to ENTRY,
        "google" to DEFAULT, "sony" to DEFAULT, "asus" to DEFAULT, "lg" to DEFAULT
    )

    private fun key(s: String?): String = (s ?: "").trim().lowercase()

    val profile: Profile = run {
        val m = key(Build.MANUFACTURER)
        val b = key(Build.BRAND)
        BRANDS[m] ?: BRANDS[b]
            ?: BRANDS.entries.firstOrNull { it.key.length >= 5 && (m.contains(it.key) || b.contains(it.key)) }?.value
            ?: DEFAULT
    }

    val isSamsung: Boolean = profile === SAMSUNG
    val isSamsungA15: Boolean = isSamsung && Build.MODEL.uppercase().startsWith("SM-A155")

    val previewOcr: Boolean = profile.previewOcr
    val frameGapMs: Long = profile.frameGapMs

    fun analysisBound(): Size = profile.bound

    fun name(): String = "${profile.name} [${Build.MANUFACTURER}/${Build.BRAND} ${Build.MODEL}]"
}
