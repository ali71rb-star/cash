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
    private lateinit var contactButton: Button
    private lateinit var tutorialButton: Button
    private lateinit var updateButton: Button
    private lateinit var updates: UpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        settings = AppSettings(this)
        logPanel = findViewById(R.id.logPanel)
        logText = findViewById(R.id.logText)

        findViewById<TextView>(R.id.aboutText).text =
            "Cash Reader\nCreated by A Brothers\nVersion 1.5\n\n" +
            "Cash Reader helps blind and visually impaired people identify Pakistani currency notes " +
            "(Rs 10, 20, 50, 100, 500, 1000 and 5000), new and old designs.\n\n" +
            "Hold a note in front of the camera. The app announces the amount aloud and also shows " +
            "it on the screen together with a picture of the note.\n\n" +
            "A short beep sounds while a note is in front of the camera.\n\n" +
            "If something does not work, tick Error Log below, scan again, then Copy or Share the log and send it to the developer on WhatsApp (03477583735)."

        val check = findViewById<CheckBox>(R.id.errorLogCheck)
        check.isChecked = settings.logEnabled
        check.setOnCheckedChangeListener { _, checked ->
            settings.logEnabled = checked
            if (checked) ErrorLog.add(this, "Log", "Error log switched on")
            applyState()
        }
        updates = UpdateManager(this)
        updateButton = findViewById(R.id.updateButton)
        updateButton.setOnClickListener { updates.check(true) }
        tutorialButton = findViewById(R.id.tutorialButton)
        // Tutorial screen with download + player (brought over from the 1.2 project as it is).
        tutorialButton.setOnClickListener { startActivity(Intent(this, TutorialActivity::class.java)) }
        contactButton = findViewById(R.id.contactButton)
        contactButton.setOnClickListener { showContact() }
        findViewById<Button>(R.id.copyButton).setOnClickListener { copy() }
        findViewById<Button>(R.id.shareButton).setOnClickListener { share() }
        findViewById<Button>(R.id.clearButton).setOnClickListener {
            ErrorLog.clear(this); applyState()
        }
        applyState()
    }

    override fun onResume() {
        super.onResume()
        updates.attach()
        applyState()
    }

    override fun onPause() {
        super.onPause()
        updates.detach()
    }

    override fun onDestroy() {
        super.onDestroy()
        updates.close()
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
        // While Error Log is ticked only the log text with Copy / Share / Clear stays;
        // Tutorial, Check for Update and Contact Us come back when it is unticked.
        val logOn = settings.logEnabled
        contactButton.visibility = if (logOn) View.GONE else View.VISIBLE
        tutorialButton.visibility = if (logOn) View.GONE else View.VISIBLE
        updateButton.visibility = if (logOn) View.GONE else View.VISIBLE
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
        if (ErrorLog.read(this).isBlank()) {
            Toast.makeText(this, "No error record", Toast.LENGTH_LONG).show()
            return
        }
        val full = fullText()
        try {
            // Full text goes to the clipboard; the newest part is also put into the WhatsApp message box
            // (WhatsApp links cannot carry the whole log).
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Cash Reader error log", full))
            startActivity(ContactInfo.whatsappLogIntent(this, full))
        } catch (e: Throwable) {
            ErrorLog.error(this, "Share", e)
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Cash Reader error log")
                    putExtra(Intent.EXTRA_TEXT, full.takeLast(100_000))
                }
                startActivity(Intent.createChooser(send, "Share error log"))
            } catch (e2: Throwable) {
                Toast.makeText(this, "WhatsApp could not be opened", Toast.LENGTH_LONG).show()
            }
        }
    }
}
