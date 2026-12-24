package com.abrothers.cashreader

import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** User-supplied GitHub files. Never treat a missing/blank version as 'up to date'. */
object UpdateVersion {
    data class Release(val name: String, val code: Long? = null)
    fun parse(text: String): Release {
        val clean = text.trim().removePrefix("\uFEFF")
        require(clean.isNotEmpty()) { "GitHub version.txt is empty. Add the release version, for example 1.0." }
        val code = Regex("(?im)^\\s*versionCode\\s*[:=]\\s*(\\d+)\\s*$").find(clean)?.groupValues?.get(1)?.toLong()
        val name = Regex("(?im)^\\s*versionName\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+){0,3})\\s*$").find(clean)?.groupValues?.get(1)
            ?: clean.takeIf { it.matches(Regex("[0-9]+(?:\\.[0-9]+){0,3}")) }
            ?: throw IllegalArgumentException("Invalid version.txt. Use a version such as 3.0.0, or versionCode=3 and versionName=3.0.0 on separate lines.")
        return Release(name, code)
    }
    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toLong() }; val y = b.split('.').map { it.toLong() }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0)
            if (c != 0) return c
        }
        return 0
    }
    @Suppress("UNUSED_PARAMETER")
    fun newer(remote:Release,code:Long,name:String)=compare(remote.name,name)!=0
}

class UpdateManager(private val activity: Activity) {
    private val prefs = PlayerPrefs(activity)
    private fun appVersion(): String = try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0" } catch (_: Throwable) { "1.0" }
    private val executor = Executors.newSingleThreadExecutor()
    private var checking = false
    private var attached = false
    private var offerDialog:AlertDialog?=null
    fun attach() { attached=true }
    fun detach() { attached=false }
    fun close() { detach();offerDialog?.dismiss();executor.shutdownNow() }
    fun check(manual: Boolean) {
        if (checking) return
        checking=true
        executor.submit {
            runCatching {
                val snapshot=GitHubRepository.discover()
                val installedVersion=appVersion()
                val offer=GitHubRepository.shouldOffer(snapshot,0,installedVersion,"","")
                if(!offer) prefs.put("repositoryRevision",snapshot.fingerprint)
                snapshot to offer
            }.onSuccess { (snapshot,offer) -> activity.runOnUiThread {
                checking=false
                if(activity.isDestroyed || activity.isFinishing || (!manual && !attached)) return@runOnUiThread
                if(offer) {
                    available(snapshot)
                } else if(manual) message("You are using latest version")
            } }.onFailure { e -> activity.runOnUiThread {
                checking=false
                ErrorLog.error(activity,"GitHub check",e)
                if(manual && !activity.isDestroyed && !activity.isFinishing) message("Could not check for update. ${e.message}")
            } }
        }
    }
    private fun message(text: String) {
        AlertDialog.Builder(activity).setMessage(text).setPositiveButton("OK", null).show()
    }
    private fun available(snapshot: GitHubRepository.Snapshot) {
        if(offerDialog?.isShowing==true)return
        val remote=snapshot.release; val changes=snapshot.changes
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(18), dp(22), dp(18)) }
        fun text(value: String, heading: Boolean = false) = TextView(activity).apply {
            id = View.generateViewId(); text = value; textSize = if (heading) 21f else 16f
            setPadding(0, dp(10), 0, dp(10)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = heading
            col.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val title = text("Update Available", true)
        val whatsNew = text("What's new", true)
        val changelog = text(changes.trim().ifEmpty { "No release notes have been published yet." })
        val version = text("Installed version: ${appVersion()}\nAvailable version: ${remote.name}")
        val cancel = Button(activity).apply { id = View.generateViewId(); text = "Cancel"; isAllCaps = false; col.addView(this) }
        val download = Button(activity).apply { id = View.generateViewId(); text = "Download"; isAllCaps = false; col.addView(this) }
        val order = listOf<View>(title, whatsNew, changelog, version, cancel, download)
        order.zipWithNext().forEach { (a, b) -> a.accessibilityTraversalBefore = b.id; b.accessibilityTraversalAfter = a.id }
        val dialog = AlertDialog.Builder(activity).setView(ScrollView(activity).apply { addView(col) }).create()
        cancel.setOnClickListener { dialog.dismiss() }
        download.setOnClickListener { dialog.dismiss(); download(snapshot) }
        offerDialog=dialog
        dialog.show()
        title.post { title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }
    private fun download(snapshot:GitHubRepository.Snapshot) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(snapshot.apk.url))) }
            .onFailure { e -> ErrorLog.error(activity,"APK download",e); message("No browser could open the download.") }
    }
}
