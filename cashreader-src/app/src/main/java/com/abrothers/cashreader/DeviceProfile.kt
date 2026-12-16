package com.abrothers.cashreader

import android.os.Build
import android.content.Context
import android.app.ActivityManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import kotlin.math.abs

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

    /**
     * Pick an analysis size that the current rear camera actually advertises.
     * This avoids assuming every OEM supports the same 4:3 stream size.
     */
    fun analysisBound(context: Context): Size {
        // Keep the capture stream detailed enough for OCR without forcing a
        // 2.7 MP frame on mid-range phones. CameraX selects the best supported
        // 4:3 size at or below this per-device budget.
        val requested = if (isSamsungA15 || prefersHighResolution(context)) Size(1600, 1200) else Size(1280, 960)
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: return requested
            val map = manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return requested
            val supported = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            if (supported.isEmpty()) return requested
            val fourByThree = supported.filter { size ->
                size.width > 0 && size.height > 0 && abs(size.width.toFloat() / size.height - (4f / 3f)) <= 0.035f
            }
            val withinRequest = fourByThree.filter {
                it.width <= requested.width && it.height <= requested.height
            }
            when {
                withinRequest.isNotEmpty() -> withinRequest.maxBy { it.width.toLong() * it.height }
                fourByThree.isNotEmpty() -> fourByThree.minBy {
                    abs(it.width - requested.width) + abs(it.height - requested.height)
                }
                else -> requested
            }
        } catch (_: Throwable) {
            requested
        }
    }

    private fun prefersHighResolution(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        Runtime.getRuntime().availableProcessors() >= 8 && memory.totalMem >= 4L * 1024L * 1024L * 1024L
    } catch (_: Throwable) {
        false
    }

    fun analysisBound(): Size = if (isSamsungA15) Size(1600, 1200) else Size(1280, 960)

    fun name(context: Context): String {
        val size = analysisBound(context)
        return "$manufacturerFamily/${Build.MODEL} (Android $androidMajorVersion, API ${Build.VERSION.SDK_INT}, analysis=${size.width}x${size.height}${if (isSamsungA15) ", preview OCR" else ""})"
    }

    fun name(): String = "$manufacturerFamily/${Build.MODEL} (Android $androidMajorVersion, API ${Build.VERSION.SDK_INT}, analysis=${analysisBound().width}x${analysisBound().height}${if (isSamsungA15) ", preview OCR" else ""})"
}
