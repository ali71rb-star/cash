package com.abrothers.cashreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

class AboutActivity : ComponentActivity() {
    private lateinit var settings: AppSettings
    private lateinit var logPanel: View
    private lateinit var logText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        settings = AppSettings(this)
        logPanel = findViewById(R.id.logPanel)
        logText = findViewById(R.id.logText)

        findViewById<TextView>(R.id.aboutText).text =
            "Cash Reader\nCreated by A Brothers\nVersion 1.4\n\n" +
            "Cash Reader helps blind and visually impaired people identify Pakistani currency notes " +
            "(Rs 10, 20, 50, 100, 500, 1000 and 5000), new and old designs.\n\n" +
            "Hold a note in front of the camera. The app announces the amount aloud and also shows " +
            "it on the screen together with a picture of the note.\n\n" +
            "A short beep sounds every 5 seconds while the app is scanning.\n\n" +
            "If something does not work, tick Error Log below, scan again, then use Copy or Share to send the log to the developer."

        val check = findViewById<CheckBox>(R.id.errorLogCheck)
        check.isChecked = settings.logEnabled
        check.setOnCheckedChangeListener { _, checked ->
            settings.logEnabled = checked
            if (checked) ErrorLog.add(this, "Log", "Error log switched on")
            applyState()
        }
        findViewById<Button>(R.id.contactButton).setOnClickListener { showContact() }
        findViewById<Button>(R.id.copyButton).setOnClickListener { copy() }
        findViewById<Button>(R.id.shareButton).setOnClickListener { share() }
        findViewById<Button>(R.id.clearButton).setOnClickListener {
            ErrorLog.clear(this); applyState()
        }
        applyState()
    }

    override fun onResume() {
        super.onResume()
        applyState()
    }

    private fun showContact() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Contact Us")
            .setMessage(ContactInfo.describe(this) + "\n" + ContactInfo.notice())
            .setPositiveButton("Open WhatsApp") { _, _ ->
                try {
                    startActivity(ContactInfo.whatsappIntent(this))
                } catch (e: Throwable) {
                    ErrorLog.error(this, "WhatsApp", e)
                    Toast.makeText(this, "WhatsApp could not be opened", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applyState() {
        findViewById<Button>(R.id.contactButton).visibility =
            if (settings.logEnabled) View.GONE else View.VISIBLE
        if (settings.logEnabled) {
            logPanel.visibility = View.VISIBLE
            val log = ErrorLog.read(this)
            logText.text = if (log.isBlank()) "No errors recorded." else log
        } else {
            logPanel.visibility = View.GONE
        }
    }

    private fun header(): String = DeviceInfo.describe(this)

    private fun logcat(): String = try {
        val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "150"))
        proc.inputStream.bufferedReader().use { it.readText() }
    } catch (e: Throwable) { "" }

    private fun fullText(): String {
        val log = ErrorLog.read(this)
        val system = logcat()
        return header() + (if (log.isBlank()) "No errors recorded.\n" else log) +
            (if (system.isBlank()) "" else "\n--- logcat ---\n$system")
    }

    private fun copy() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Cash Reader error log", fullText()))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        try {
            // Send the diagnostic directly to the developer number already shown
            // on the Contact screen, with the complete report prefilled in WhatsApp.
            val report = fullText().takeLast(45_000)
            startActivity(ContactInfo.whatsappIntent(this, report))
        } catch (e: Throwable) {
            ErrorLog.error(this, "Share to WhatsApp", e)
            Toast.makeText(this, "WhatsApp could not be opened. Please install or enable WhatsApp.", Toast.LENGTH_LONG).show()
        }
    }
}
