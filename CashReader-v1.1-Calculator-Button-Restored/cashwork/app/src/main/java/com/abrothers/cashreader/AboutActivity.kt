package com.abrothers.cashreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
    private lateinit var updates: UpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        settings = AppSettings(this)
        updates = UpdateManager(this)
        logPanel = findViewById(R.id.logPanel)
        logText = findViewById(R.id.logText)

        findViewById<TextView>(R.id.aboutText).text =
            "Cash Reader\nCreated by A Brothers\nVersion 1.1\n\n" +
            "Cash Reader helps blind and visually impaired people identify Pakistani currency notes " +
            "(Rs 10, 20, 50, 100, 500, 1000 and 5000), new and old designs.\n\n" +
            "Hold a note in front of the camera. The app announces the amount aloud and also shows " +
            "it on the screen together with a picture of the note.\n\n" +
            "A short beep sounds every 5 seconds while the app is scanning.\n\n" +
            "If something does not work, tick Error Log below, scan again, then Copy or Share the log and send it to the developer."

        val check = findViewById<CheckBox>(R.id.errorLogCheck)
        check.isChecked = settings.logEnabled
        check.setOnCheckedChangeListener { _, checked ->
            settings.logEnabled = checked
            if (checked) ErrorLog.add(this, "Log", "Error log switched on")
            applyState()
        }
        findViewById<Button>(R.id.checkForUpdateButton).setOnClickListener { updates.check(true) }
        findViewById<Button>(R.id.tutorialButton).setOnClickListener { startActivity(Intent(this, TutorialActivity::class.java)) }
        findViewById<Button>(R.id.contactUsButton).setOnClickListener { openContactUs() }
        findViewById<Button>(R.id.copyButton).setOnClickListener { copy() }
        findViewById<Button>(R.id.shareButton).setOnClickListener { share() }
        findViewById<Button>(R.id.clearButton).setOnClickListener {
            ErrorLog.clear(this); applyState()
        }
        applyState()
    }

    override fun onResume() {
        super.onResume()
        updates.installPendingIfPermitted()
        applyState()
    }

    override fun onDestroy() {
        super.onDestroy()
        updates.close()
    }

    private fun applyState() {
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

    private fun openContactUs() {
        val processor = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() }.joinToString(" ")
        } else {
            listOf(Build.HARDWARE, Build.BOARD).filter { it.isNotBlank() }.distinct().joinToString(" / ")
        }
        val message = DeviceInfo.contactDetails() +
            "Processor: ${processor.ifBlank { "Unavailable" }}\n\n" +
            "Note: This device information is collected only for troubleshooting and resolving Cash Reader issues and for no other purpose.\n\n" +
            "Issue or feedback:\n"
        try {
            val url = "https://api.whatsapp.com/send?phone=923477583735&text=" + Uri.encode(message)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Throwable) {
            ErrorLog.error(this, "Contact Us WhatsApp", e)
            Toast.makeText(this, "Could not open WhatsApp.", Toast.LENGTH_LONG).show()
        }
    }

    private fun share() {
        val log = ErrorLog.read(this).trim()
        if (log.isBlank()) {
            Toast.makeText(this, "No error recorded.", Toast.LENGTH_SHORT).show()
            return
        }
        val report = DeviceInfo.contactDetails() +
            "\nNote: This device information and the error log are being shared only for bug fixing and resolving Cash Reader issues. They will not be used for any other purpose.\n\n" +
            "Error Log:\n" + log.takeLast(2800) +
            "\n\nIssue / Message:\n"
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Cash Reader Error Log", report))
            val url = "https://api.whatsapp.com/send?phone=923477583735&text=" + Uri.encode(report)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Throwable) {
            ErrorLog.error(this, "Share", e)
            Toast.makeText(this, "Could not open WhatsApp. The error report was copied.", Toast.LENGTH_LONG).show()
        }
    }
}
