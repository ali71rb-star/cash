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
    private lateinit var errorStatusText: TextView
    private lateinit var updates: UpdateManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        settings = AppSettings(this)
        updates = UpdateManager(this)
        logPanel = findViewById(R.id.logPanel)
        logText = findViewById(R.id.logText)
        errorStatusText = findViewById(R.id.errorStatusText)

        findViewById<TextView>(R.id.aboutText).text =
            "Cash Reader\nCreated by A Brothers\nVersion 1.3\n\n" +
            "Cash Reader helps blind and visually impaired people identify Pakistani currency notes " +
            "(Rs 10, 20, 50, 100, 500, 1000 and 5000), new and old designs.\n\n" +
            "Hold a note in front of the camera. The app announces the amount aloud and also shows " +
            "it on the screen together with a picture of the note.\n\n" +
            "A short beep sounds every 5 seconds while a banknote is being scanned.\n\n" +
            "If something does not work, tick Error Log below, scan again, then use Copy or Share to send the log to the developer."

        val check = findViewById<CheckBox>(R.id.errorLogCheck)
        check.isChecked = settings.logEnabled
        check.setOnCheckedChangeListener { _, checked ->
            settings.logEnabled = checked
            if (!checked) ErrorLog.clear(this)
            applyState()
        }
        findViewById<Button>(R.id.contactButton).setOnClickListener { showContact() }
        findViewById<Button>(R.id.tutorialButton).setOnClickListener { showTutorial() }
        findViewById<Button>(R.id.manualUpdateButton).setOnClickListener { updates.check(true) }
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
        updates.detach()
        super.onPause()
    }

    override fun onDestroy() {
        updates.close()
        super.onDestroy()
    }

    private fun showTutorial() {
        val message = "1. Open Cash Reader and allow camera access.\n\n" +
            "2. Hold a Pakistani banknote in front of the rear camera, with the full note visible.\n\n" +
            "3. Keep the phone steady and use good, even lighting.\n\n" +
            "4. Turn the note over to let the scanner identify the other side.\n\n" +
            "5. Use the Flash button if the area is dark. The app announces the detected amount aloud."
        android.app.AlertDialog.Builder(this)
            .setTitle("Tutorial")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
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
        val enabled = settings.logEnabled
        // Keep the Error Log checkbox and its status heading visible. When logging
        // is enabled, only the log actions remain; normal About actions are hidden.
        findViewById<Button>(R.id.contactButton).visibility = if (enabled) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.tutorialButton).visibility = if (enabled) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.manualUpdateButton).visibility = if (enabled) View.GONE else View.VISIBLE
        logPanel.visibility = if (enabled) View.VISIBLE else View.GONE

        val log = ErrorLog.read(this)
        errorStatusText.text = if (ErrorLog.hasEntries(this)) "Error recorded." else "No error recorded."
        logText.text = log
    }

    private fun header(): String = DeviceInfo.describe(this)

    private fun fullText(): String {
        val log = ErrorLog.read(this)
        return header() + (if (log.isBlank()) "No error recorded.\n" else log)
    }

    private fun copy() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Cash Reader error log", fullText()))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        if (!ErrorLog.hasEntries(this)) {
            Toast.makeText(this, "No error recorded.", Toast.LENGTH_SHORT).show()
            return
        }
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
