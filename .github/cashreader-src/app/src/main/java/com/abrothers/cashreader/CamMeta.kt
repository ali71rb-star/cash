package com.abrothers.cashreader

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

class CamMeta(
    val focusDiopter: Float,
    val afState: Int,
    val iso: Int,
    val exposureNs: Long,
    val aperture: Float,
    val aeState: Int
) {
    fun distanceCm(): Float? = if (focusDiopter > 0.05f) 100f / focusDiopter else null

    fun lux(): Int? {
        if (iso <= 0 || exposureNs <= 0L || aperture <= 0f) return null
        val t = exposureNs / 1_000_000_000.0
        val ev100 = ln(aperture * aperture / t) / ln(2.0) - ln(iso / 100.0) / ln(2.0)
        return (2.5 * 2.0.pow(ev100)).roundToInt()
    }

    fun afName(): String = when (afState) {
        0 -> "inactive"
        1 -> "scanning"
        2 -> "focused"
        3 -> "active-scan"
        4 -> "focused-locked"
        5 -> "not-focused-locked"
        6 -> "not-focused"
        else -> "unknown"
    }

    fun focused(): Boolean = afState == 2 || afState == 4

    fun light(): String {
        val l = lux() ?: return "unknown"
        return when {
            l < 40 -> "dark"
            l < 200 -> "dim"
            l < 2000 -> "normal"
            else -> "bright"
        }
    }

    fun describe(): String {
        val d = distanceCm()
        val e = if (exposureNs > 0) "1/${(1_000_000_000.0 / exposureNs).roundToInt()}s" else "?"
        return "focus=${if (d != null) "%.0fcm".format(d) else "far"} af=${afName()} iso=$iso exp=$e exposure-estimate~${lux() ?: "?"} (camera metadata; not measured lux)"
    }
}
