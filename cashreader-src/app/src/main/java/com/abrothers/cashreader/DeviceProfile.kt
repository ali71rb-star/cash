package com.abrothers.cashreader

import android.os.Build
import android.content.Context
import android.app.ActivityManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import kotlin.math.abs

/** Runtime camera/performance profile. Never assumes every OEM exposes the same streams. */
object DeviceProfile {
    private val manufacturer: String = Build.MANUFACTURER.trim().lowercase()
    private val hardwareSignature: String = listOf(
        Build.HARDWARE, Build.BOARD, Build.DEVICE, Build.MODEL, Build.PRODUCT
    ).joinToString(" ").lowercase()
    // The MT6768/MT6769 family exposes a fast-looking core count but benefits
    // from a balanced OCR stream rather than the largest available camera frame.
    private val needsBalancedAnalysisResolution: Boolean =
        hardwareSignature.contains("mt6768") || hardwareSignature.contains("mt6769") ||
            hardwareSignature.contains("gale")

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

    // Some low-cost chipsets expose eight logical CPUs but cannot sustain the same
    // camera/OCR cadence as higher-performance eight-core processors.
    val isLowPerformancePlatform: Boolean = listOf(
        "sp9863a", "sc9863a", "s9863a", "p963f66", "z2466"
    ).any { hardwareSignature.contains(it) }

    val isSamsungA15: Boolean =
        manufacturerFamily == "Samsung" && Build.MODEL.uppercase().startsWith("SM-A155")

    val previewOcr: Boolean = isSamsungA15

    fun isFastDevice(context: Context): Boolean {
        if (isLowPerformancePlatform) return false
        return try {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(memory)
            Runtime.getRuntime().availableProcessors() >= 6 &&
                memory.totalMem >= 4L * 1024L * 1024L * 1024L
        } catch (_: Throwable) {
            Runtime.getRuntime().availableProcessors() >= 8 && !isLowPerformancePlatform
        }
    }

    private fun prefersHighResolution(context: Context): Boolean =
        !isLowPerformancePlatform && isFastDevice(context)

    private fun requestedAnalysisSize(context: Context): Size =
        if (isSamsungA15 || (prefersHighResolution(context) && !needsBalancedAnalysisResolution)) {
            Size(1600, 1200)
        } else {
            // 1280x960 reduces OCR work on the MT6768/MT6769 family while keeping
            // banknote lettering comfortably above the recognizer's minimum size.
            Size(1280, 960)
        }

    /**
     * Return camera-advertised YUV sizes in descending quality order. Trying these
     * exact sizes one by one lets CameraX fall back on OEMs with restrictive stream
     * combinations rather than repeatedly requesting an unsupported stream.
     */
    fun analysisCandidates(context: Context): List<Size> {
        val requested = requestedAnalysisSize(context)
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: return listOf(requested, Size(960, 720), Size(640, 480)).distinct()
            val map = manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return listOf(requested, Size(960, 720), Size(640, 480)).distinct()
            val supported = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
                .filter { it.width >= 320 && it.height >= 240 }
            if (supported.isEmpty()) return listOf(requested, Size(960, 720), Size(640, 480)).distinct()

            val fourByThree = supported.filter { size ->
                abs(size.width.toFloat() / size.height - (4f / 3f)) <= 0.035f
            }
            val pool = if (fourByThree.isNotEmpty()) fourByThree else supported
            val requestArea = requested.width.toLong() * requested.height
            val below = pool.filter { it.width.toLong() * it.height <= requestArea }
                .sortedByDescending { it.width.toLong() * it.height }
            val above = pool.filter { it.width.toLong() * it.height > requestArea }
                .sortedBy { it.width.toLong() * it.height }
            (below + above).distinct().take(6).ifEmpty {
                listOf(requested, Size(960, 720), Size(640, 480)).distinct()
            }
        } catch (_: Throwable) {
            listOf(requested, Size(960, 720), Size(640, 480)).distinct()
        }
    }

    fun analysisBound(context: Context): Size = analysisCandidates(context).firstOrNull()
        ?: requestedAnalysisSize(context)

    fun analysisBound(): Size = if (isSamsungA15) Size(1600, 1200) else Size(1280, 960)

    fun name(context: Context): String {
        val size = analysisBound(context)
        val performance = if (isLowPerformancePlatform) "low-load" else if (isFastDevice(context)) "fast" else "standard"
        val candidates = analysisCandidates(context).joinToString("/") { "${it.width}x${it.height}" }
        return "$manufacturerFamily/${Build.MODEL} (Android $androidMajorVersion, API ${Build.VERSION.SDK_INT}, analysis=${size.width}x${size.height}, class=$performance, candidates=$candidates${if (isSamsungA15) ", preview OCR" else ""})"
    }

    fun name(): String = "$manufacturerFamily/${Build.MODEL} (Android $androidMajorVersion, API ${Build.VERSION.SDK_INT}, analysis=${analysisBound().width}x${analysisBound().height})"
}
