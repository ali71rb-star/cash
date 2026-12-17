package com.abrothers.cashreader

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ErrorLog {
    private const val FILE = "error_log.txt"
    private const val MAX_BYTES = 200_000

    // The user asked for scan diagnostics only while an actual banknote is present.
    // This is deliberately process-local and starts closed on every app/session start.
    @Volatile private var banknotePresent = false

    fun setBanknotePresent(present: Boolean) {
        banknotePresent = present
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun enabled(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences("cash_reader", Context.MODE_PRIVATE).getBoolean("logEnabled", false)
    } catch (_: Throwable) { false }

    fun info(context: Context, area: String, message: String) = add(context, "INFO $area", message)

    @Synchronized
    fun add(context: Context, area: String, message: String) {
        try {
            if (!enabled(context) || !banknotePresent) return
            Log.e("CashReader", "$area: $message")
            val f = file(context)
            if (f.exists() && f.length() > MAX_BYTES) {
                val keep = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText(keep)
            }
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            f.appendText("[$time] $area\n$message\n\n")
        } catch (_: Throwable) {

        }
    }

    fun error(context: Context, area: String, t: Throwable) = add(context, area, Log.getStackTraceString(t))

    @Synchronized
    fun read(context: Context): String = try {
        val f = file(context)
        if (f.exists()) f.readText() else ""
    } catch (_: Throwable) { "" }

    /** Whether any diagnostic record exists, including INFO scan records. */
    @Synchronized
    fun hasEntries(context: Context): Boolean = try {
        read(context).isNotBlank()
    } catch (_: Throwable) { false }

    @Synchronized
    fun clear(context: Context) {
        try {
            // Delete the app-owned file so an old log cannot reappear after the
            // Error Log checkbox is switched off and on again.
            val f = file(context)
            if (f.exists() && !f.delete()) f.writeText("")
        } catch (_: Throwable) { }
    }
}
