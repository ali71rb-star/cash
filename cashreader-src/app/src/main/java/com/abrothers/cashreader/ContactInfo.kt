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

    fun whatsappIntent(context: Context, message: String = ""): Intent {
        // wa.me opens the configured developer chat and pre-fills the message;
        // unlike ACTION_SEND it does not show Android's generic share chooser.
        val text = if (message.isBlank()) describe(context) + "\n" + NOTE + "\n\nMy message:\n" else message
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${internationalNumber()}?text=" + Uri.encode(text)))
    }
}
