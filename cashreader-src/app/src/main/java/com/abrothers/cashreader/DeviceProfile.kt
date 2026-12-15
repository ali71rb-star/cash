package com.abrothers.cashreader

import android.os.Build
import android.util.Size

/**
 * Runtime device identification for CameraX scanning.
 *
 * Do not maintain a hard-coded list of retail phone names: Android exposes the
 * actual manufacturer/model on the device. CameraX then selects the closest
 * supported 4:3 analysis stream for that camera.
 */
object DeviceProfile {
    private val manufacturer: String = Build.MANUFACTURER.trim().lowercase()

    val manufacturerFamily: String = when {
        manufacturer.contains("samsung") -> "Samsung"
        manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> "Xiaomi/Redmi/POCO"
        manufacturer.contains("oppo") -> "OPPO"
        manufacturer.contains("realme") -> "realme"
        manufacturer.contains("vivo") -> "vivo"
        manufacturer.contains("infinix") -> "Infinix"
        manufacturer.contains("tecno") -> "TECNO"
        manufacturer.contains("huawei") || manufacturer.contains("honor") -> "Huawei/HONOR"
        else -> Build.MANUFACTURER.ifBlank { "Unknown OEM" }
    }

    val androidMajorVersion: Int = when {
        Build.VERSION.SDK_INT >= 37 -> 17
        Build.VERSION.SDK_INT >= 36 -> 16
        Build.VERSION.SDK_INT >= 35 -> 15
        Build.VERSION.SDK_INT >= 34 -> 14
        Build.VERSION.SDK_INT >= 33 -> 13
        Build.VERSION.SDK_INT >= 32 -> 12
        Build.VERSION.SDK_INT >= 30 -> 11
        Build.VERSION.SDK_INT >= 29 -> 10
        Build.VERSION.SDK_INT >= 28 -> 9
        Build.VERSION.SDK_INT >= 26 -> 8
        else -> Build.VERSION.SDK_INT
    }

    // Keep the already-existing Samsung A15 handling; all other models use
    // the common CameraX 4:3 request and CameraX falls back to a supported size.
    val isSamsungA15: Boolean =
        manufacturerFamily == "Samsung" && Build.MODEL.uppercase().startsWith("SM-A155")

    val previewOcr: Boolean = isSamsungA15

    fun analysisBound(): Size = if (isSamsungA15) Size(1920, 1440) else Size(1280, 960)

    fun name(): String = "$manufacturerFamily/${Build.MODEL} (Android $androidMajorVersion, API ${Build.VERSION.SDK_INT}, analysis=${analysisBound().width}x${analysisBound().height}${if (isSamsungA15) ", preview OCR" else ""})"
}
