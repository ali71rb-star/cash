package com.abrothers.cashreader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

object ContactInfo {
    private const val DISPLAY_NUMBER = "03477583735"
    private const val NOTE = "This information is taken only so that, if the developer gets bugs or errors, they can be found and fixed."

    private fun internationalNumber(): String = "92" + DISPLAY_NUMBER.removePrefix("0")

    fun describe(context: Context): String {
        val info = context.applicationInfo
        val minSdk = if (Build.VERSION.SDK_INT >= 24) info.minSdkVersion.toString() else "26"
        val appVersion = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0" } catch (_: Throwable) { "1.0" }
        val sb = StringBuilder()
        sb.append("Company: ${Build.MANUFACTURER}\n")
        sb.append("Brand: ${Build.BRAND}\n")
        sb.append("Phone name: ${Build.DEVICE}\n")
        sb.append("Model: ${Build.MODEL}\n")
        sb.append("Product: ${Build.PRODUCT}\n")
        sb.append("Android version: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        sb.append("Security patch level: ${Build.VERSION.SECURITY_PATCH}\n")
        sb.append("Processor: ${DeviceInfo.processor()}\n")
        sb.append("CPU cores: ${Runtime.getRuntime().availableProcessors()}\n")
        sb.append("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append("App version: $appVersion\n")
        sb.append("App target SDK: ${info.targetSdkVersion} (minimum SDK $minSdk)\n")
        return sb.toString()
    }

    fun notice(): String = "$NOTE\nDeveloper WhatsApp: $DISPLAY_NUMBER"

    // Opens the developer's WhatsApp chat with the (newest part of the) error log in the message box.
    fun whatsappLogIntent(context: Context, log: String): Intent {
        val body = "Cash Reader error log\n" + log.take(1200) + (if (log.length > 1200) "\n...\n" + log.takeLast(1800) else "")
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${internationalNumber()}?text=" + Uri.encode(body.take(3500))))
    }

    fun whatsappIntent(context: Context): Intent {
        val text = describe(context) + "\n" + NOTE + "\n\nMy message:\n"
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${internationalNumber()}?text=" + Uri.encode(text)))
    }
}
