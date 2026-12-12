package com.abrothers.cashreader

import android.os.Build
import android.util.Size

object DeviceProfile {
    val isSamsungA15: Boolean =
        Build.MANUFACTURER.equals("samsung", ignoreCase = true) && Build.MODEL.uppercase().startsWith("SM-A155")

    val previewOcr: Boolean = isSamsungA15
    // Vivo devices on Android 11 can report larger frame-to-frame image changes
    // while the same note remains under a steady focus. Use a stricter same-note
    // gate on this camera/OS combination to avoid counting one note repeatedly.
    val isVivoAndroid11: Boolean = Build.MANUFACTURER.equals("vivo", ignoreCase = true) && Build.VERSION.SDK_INT == 30

    fun analysisBound(): Size = if (isSamsungA15) Size(1920, 1440) else Size(1280, 960)

    fun name(): String = when {
        isSamsungA15 -> "samsung-a15 (preview OCR, analysis up to 1920x1440)"
        isVivoAndroid11 -> "vivo-android-11 (strict calculator duplicate guard)"
        else -> "default"
    }
}
