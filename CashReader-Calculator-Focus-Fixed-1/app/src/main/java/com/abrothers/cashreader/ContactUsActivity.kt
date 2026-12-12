package com.abrothers.cashreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.Toast
import androidx.activity.ComponentActivity

class ContactUsActivity : ComponentActivity() {
    private lateinit var settings: AppSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_contact_us)
        settings = AppSettings(this)

        val includeLog = findViewById<CheckBox>(R.id.includeErrorLogCheck)
        includeLog.isChecked = settings.logEnabled
        findViewById<Button>(R.id.shareWhatsAppButton).setOnClickListener { openWhatsApp(includeLog.isChecked) }
    }

    private fun contactMessage(includeLog: Boolean): String {
        val log = if (includeLog) ErrorLog.read(this).trim() else ""
        val logText = if (log.isBlank()) "No Error Update" else log.takeLast(2800)
        return "Cash Reader - Contact Us\n" +
            DeviceInfo.contactDetails() +
            "\nNote: This device information and the optional error log are being shared only for bug fixing and resolving Cash Reader issues. They will not be used for any other purpose.\n\n" +
            "Error Log:\n$logText\n\nIssue / Message:\n"
    }

    private fun openWhatsApp(includeLog: Boolean) {
        val message = contactMessage(includeLog)
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Cash Reader Contact Us", message))
            val url = "https://api.whatsapp.com/send?phone=923477583735&text=" + Uri.encode(message)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Throwable) {
            ErrorLog.error(this, "Contact Us WhatsApp", e)
            Toast.makeText(this, "Could not open WhatsApp. The contact message was copied.", Toast.LENGTH_LONG).show()
        }
    }
}
