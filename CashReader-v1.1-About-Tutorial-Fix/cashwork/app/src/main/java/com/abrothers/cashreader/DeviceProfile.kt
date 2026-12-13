package com.abrothers.cashreader

import android.os.Build
import android.util.Size

object DeviceProfile {
    private val samsungModel = Build.MODEL.uppercase()
    private val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    val isSamsungA15: Boolean = samsung && samsungModel.startsWith("SM-A155")
    val isSamsungNote: Boolean = samsung && (samsungModel.startsWith("SM-N") || samsungModel.startsWith("GT-N") || samsungModel.contains("NOTE"))

    // Samsung Note camera pipelines vary significantly by generation. Use the preview-frame OCR
    // path for those devices rather than relying solely on the ImageAnalysis stream.
    val previewOcr: Boolean = isSamsungA15 || isSamsungNote

    fun analysisBound(): Size = if (previewOcr) Size(1920, 1440) else Size(1280, 960)

    fun name(): String = when {
        isSamsungA15 -> "samsung-a15 (preview OCR, analysis up to 1920x1440)"
        isSamsungNote -> "samsung-note (preview OCR, analysis up to 1920x1440)"
        else -> "default"
    }
}
