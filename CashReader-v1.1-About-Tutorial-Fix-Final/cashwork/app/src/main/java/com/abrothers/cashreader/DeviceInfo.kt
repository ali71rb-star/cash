package com.abrothers.cashreader

import android.app.ActivityManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import java.io.File

object DeviceInfo {

    fun contactDetails(): String {
        val securityPatch = if (Build.VERSION.SDK_INT >= 23) Build.VERSION.SECURITY_PATCH else "Unavailable"
        return buildString {
            append("App: Cash Reader\n")
            append("Device Company/Manufacturer: ${Build.MANUFACTURER}\n")
            append("Device Brand: ${Build.BRAND}\n")
            append("Device Name: ${Build.DEVICE}\n")
            append("Device Model: ${Build.MODEL}\n")
            append("Android Version: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("Security Patch Level: $securityPatch\n")
        }
    }
    fun describe(context: Context): String {
        val sb = StringBuilder()
        sb.append("Cash Reader 1.1\n")
        sb.append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("Processor: ${processor()}\n")
        sb.append("CPU cores: ${Runtime.getRuntime().availableProcessors()}  max clock: ${maxClock()}\n")
        sb.append("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append("RAM: ${ram(context)}\n")
        val dm = context.resources.displayMetrics
        sb.append("Screen: ${dm.widthPixels}x${dm.heightPixels} density ${dm.densityDpi}\n")
        sb.append("Analysis frame requested: about ${DeviceProfile.analysisBound().width}x${DeviceProfile.analysisBound().height} (4:3)\n")
        sb.append("Profile: ${DeviceProfile.name()}\n")
        sb.append(cameras(context))
        sb.append("\n")
        return sb.toString()
    }

    fun backOisSupported(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        var ok = false
        for (id in cm.cameraIdList) {
            val c = cm.getCameraCharacteristics(id)
            if (c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                ok = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.any { it == 1 } ?: false
                break
            }
        }
        ok
    } catch (_: Throwable) { false }

    private fun processor(): String {
        val parts = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            if (Build.SOC_MANUFACTURER.isNotBlank()) parts.add(Build.SOC_MANUFACTURER)
            if (Build.SOC_MODEL.isNotBlank()) parts.add(Build.SOC_MODEL)
        }
        parts.add("hardware=${Build.HARDWARE}")
        parts.add("board=${Build.BOARD}")
        return parts.joinToString(" ")
    }

    private fun maxClock(): String = try {
        val khz = File("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
        "${khz / 1000} MHz"
    } catch (_: Throwable) { "unknown" }

    private fun ram(context: Context): String = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        "${info.totalMem / (1024 * 1024)} MB total, ${info.availMem / (1024 * 1024)} MB free"
    } catch (_: Throwable) { "unknown" }

    private fun cameras(context: Context): String {
        val sb = StringBuilder()
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            for (id in cm.cameraIdList) {
                val c = cm.getCameraCharacteristics(id)
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "back"
                    CameraCharacteristics.LENS_FACING_FRONT -> "front"
                    else -> "external"
                }
                val size = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = if (size != null) "%.1f MP (%dx%d)".format(size.width * size.height / 1_000_000f, size.width, size.height) else "unknown"
                val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString { "%.1f".format(it) } ?: "?"
                val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                val minFocusText = if (minFocus == null || minFocus <= 0f) "fixed focus" else "closest focus %.0f cm".format(100f / minFocus)
                val af = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.joinToString() ?: "?"
                val ois = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.any { it == 1 } ?: false
                val flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false
                val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level3"
                    else -> "unknown"
                }
                sb.append("Camera $id: $facing, $mp, focal $focal mm, $minFocusText, AF modes [$af], OIS $ois, flash $flash, $level\n")
            }
        } catch (e: Throwable) {
            sb.append("Cameras: unavailable (${e.javaClass.simpleName})\n")
        }
        return sb.toString()
    }
}
