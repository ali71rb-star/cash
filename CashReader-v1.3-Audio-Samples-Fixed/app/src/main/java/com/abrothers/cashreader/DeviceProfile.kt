package com.abrothers.cashreader

import android.os.Build
import android.util.Size

object DeviceProfile {
    val isSamsungA15: Boolean =
        Build.MANUFACTURER.equals("samsung", ignoreCase = true) && Build.MODEL.uppercase().startsWith("SM-A155")

    val previewOcr: Boolean = isSamsungA15

    fun analysisBound(): Size = if (isSamsungA15) Size(1920, 1440) else Size(1280, 960)

    fun name(): String = if (isSamsungA15) "samsung-a15 (preview OCR, analysis up to 1920x1440)" else "default"
}
