package com.abrothers.cashreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

class AboutActivity : ComponentActivity() {
    private lateinit var settings: AppSettings
    private lateinit var logPanel: LinearLayout
    private lateinit var logText: TextView
    private lateinit var updates: UpdateManager

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun detail(value: String, size: Float = 16f, heading: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.rgb(26, 46, 58))
        setPadding(dp(8), dp(8), dp(8), dp(8))
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = heading
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        minHeight = dp(48)
        contentDescription = label
        setOnClickListener { action() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = AppSettings(this)
        updates = UpdateManager(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(23, 61, 82))
        }
        header.addView(TextView(this).apply {
            text = "About"
            textSize = 19f
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(header)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        if (Build.VERSION.SDK_INT >= 28) content.accessibilityPaneTitle = "About"
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        content.addView(detail("Cash Reader Created by A Brothers", 20f, true))
        content.addView(detail(
            "Cash Reader helps blind and visually impaired people identify Pakistani currency notes, including Rs 10, 20, 50, 100, 500, 1000 and 5000, in both new and old designs."
        ))
        content.addView(detail(
            "Point your phone's camera towards a banknote. Cash Reader detects the note, announces its value aloud and displays the amount on the screen with a picture of the note."
        ))
        content.addView(detail(
            "The app supports English and Urdu voice announcements. A short beep sounds every 5 seconds while the camera is scanning."
        ))
        content.addView(detail("Credit for App Development", 18f, true))
        content.addView(detail("Ahmad Ali: Came up with the idea for this application."))
        content.addView(detail("Ali Gujjar: Developed this application."))
        content.addView(detail("Azlan Tahir: Tested this application."))

        content.addView(actionButton("Check for update") { updates.check(true) })
        content.addView(actionButton("Tutorial in MP3") {
            startActivity(Intent(this, TutorialActivity::class.java))
        })
        content.addView(actionButton("Contact us") { openContactUs() })

        val check = CheckBox(this).apply {
            text = "Error Log"
            textSize = 16f
            minHeight = dp(58)
            setTextColor(Color.rgb(26, 46, 58))
            isChecked = settings.logEnabled
        }
        content.addView(check)
        logPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        logText = detail("", 13f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }
        logPanel.addView(logText)
        logPanel.addView(actionButton("Copy") { copy() })
        logPanel.addView(actionButton("Share") { share() })
        logPanel.addView(actionButton("Clear") { ErrorLog.clear(this); applyState() })
        content.addView(logPanel)

        check.setOnCheckedChangeListener { _, checked ->
            settings.logEnabled = checked
            if (checked) ErrorLog.add(this, "Log", "Error log switched on")
            applyState()
        }
        setContentView(root)
        applyState()
    }

    override fun onResume() {
        super.onResume()
        updates.installPendingIfPermitted()
        if (::logPanel.isInitialized) applyState()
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
