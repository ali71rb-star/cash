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
import java.util.concurrent.Future
import java.security.MessageDigest
import java.io.File
import android.provider.Settings
import android.content.pm.PackageManager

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
    private fun updateStamp(): String =
        try { activity.packageManager.getPackageInfo(activity.packageName, 0).lastUpdateTime.toString() } catch (_: Throwable) { "" }

    // A release counts as installed once Android has really replaced the app after we opened its installer.
    private fun installedRelease(): String {
        val pending = prefs.str("pendingRelease", "")
        if (pending.isNotEmpty() && prefs.str("pendingStamp", "") != updateStamp()) {
            prefs.put("installedRelease", pending)
            prefs.put("pendingRelease", "")
        }
        return prefs.str("installedRelease", "")
    }
    private var waitingName = ""

    fun attach() { attached=true; if(waitingApk!=null) install() }
    fun detach() { attached=false }
    fun close() { detach();offerDialog?.dismiss();downloadDialog?.dismiss();executor.shutdownNow() }
    fun check(manual: Boolean) {
        if (checking) return
        checking=true
        executor.submit {
            runCatching {
                val snapshot=GitHubRepository.discover()
                val installedVersion=appVersion()
                // version.txt may be ahead of the APK's own version name, so remember what was installed from it.
                val done=installedRelease()
                val offer=GitHubRepository.shouldOffer(snapshot,0,installedVersion,"","") &&
                    (done.isEmpty() || UpdateVersion.compare(snapshot.release.name,done)>0)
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
    private var downloadDialog: AlertDialog? = null
    private var downloadTask: Future<*>? = null
    private var waitingApk: File? = null
    private var askedPermission = false

    private fun alive() = !activity.isFinishing && !activity.isDestroyed

    private fun download(snapshot: GitHubRepository.Snapshot) {
        if (downloadDialog?.isShowing == true) return
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(18), dp(22), dp(18)) }
        fun text(value: String, size: Float) = TextView(activity).apply {
            text = value; textSize = size; setPadding(0, dp(8), 0, dp(8)); isFocusable = true
            col.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val title = text("Downloading update", 21f)
        if (Build.VERSION.SDK_INT >= 28) title.isAccessibilityHeading = true
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; isIndeterminate = true; isFocusable = true; contentDescription = "Download progress"
            col.addView(this, LinearLayout.LayoutParams(-1, dp(36)))
        }
        val percent = text("Starting", 16f)
        val cancel = Button(activity).apply { text = "Cancel"; isAllCaps = false; col.addView(this) }
        val dialog = AlertDialog.Builder(activity).setView(col).setCancelable(false).create()
        cancel.setOnClickListener {
            downloadTask?.cancel(true)
            downloadTask = null
            dialog.dismiss()
        }
        downloadDialog = dialog
        dialog.show()
        title.post { title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }

        // A cancelled download must never touch the dialog of a later one.
        fun current() = alive() && downloadDialog === dialog && dialog.isShowing
        downloadTask = executor.submit {
            var shown = -1
            runCatching {
                val target = PrivateDownloads.target(File(activity.filesDir, "updates"), "cashreader.apk")
                PrivateDownloads.fetch(snapshot.apk.url, target, 120L * 1024 * 1024, progress = { done, total ->
                    val value = if (total > 0) (done * 100 / total).toInt() else -1
                    if (value != shown) {
                        shown = value
                        activity.runOnUiThread {
                            if (current() && value >= 0) {
                                bar.isIndeterminate = false; bar.progress = value; percent.text = "$value percent"
                            }
                        }
                    }
                }, validate = { file ->
                    require(GitHubRepository.gitBlob(file) == snapshot.apk.sha) { "Downloaded APK does not match GitHub." }
                    ReleaseIdentity.verify(activity, file)
                })
                target
            }.onSuccess { file ->
                activity.runOnUiThread {
                    if (!current()) return@runOnUiThread
                    dialog.dismiss()
                    waitingApk = file
                    waitingName = snapshot.release.name
                    if (attached) install()
                }
            }.onFailure { e ->
                activity.runOnUiThread {
                    if (!current()) return@runOnUiThread
                    dialog.dismiss()
                    ErrorLog.error(activity, "APK download", e)
                    message(e.message ?: "APK download failed")
                }
            }
        }
    }

    // Opens Android's own "Do you want to install this app?" screen.
    private fun install() {
        val file = waitingApk ?: return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            if (askedPermission) { askedPermission = false; waitingApk = null; return }
            askedPermission = true
            AlertDialog.Builder(activity).setMessage("To install the update, turn on Allow from this source, then come back.")
                .setPositiveButton("Open Settings") { _, _ ->
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                    }.onFailure { message("Settings could not be opened.") }
                }
                .setNegativeButton("Cancel") { _, _ -> waitingApk = null; askedPermission = false }
                .setCancelable(false).show()
            return
        }
        askedPermission = false
        waitingApk = null
        runCatching {
            val uri = ShareProvider.uri(activity, file)
            prefs.put("pendingStamp", updateStamp())
            prefs.put("pendingRelease", waitingName)
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").apply {
                clipData = ClipData.newRawUri("Cash Reader update", uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }.onFailure { e -> ErrorLog.error(activity, "APK installer", e); message("Android installer could not open: ${e.message}") }
    }
}

internal object ReleaseIdentity {
    fun verify(context:Context,file:File) {
                ApkArchive.validate(file)
        @Suppress("DEPRECATION")
        fun readSigners(info:android.content.pm.PackageInfo?):Set<String> {
            val certificates=(if(Build.VERSION.SDK_INT>=28)info?.signingInfo?.apkContentsSigners else null)
                ?.takeIf { it.isNotEmpty() } ?: info?.signatures
            return certificates?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b->"%02x".format(b) } }?.toSet().orEmpty()
        }
        @Suppress("DEPRECATION")
        val flags = if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm=context.packageManager
        @Suppress("DEPRECATION")
        val next=pm.getPackageArchiveInfo(file.absolutePath,flags) ?: pm.getPackageArchiveInfo(file.absolutePath,0)
            ?: error("Android cannot read this APK. Publish the original signed release APK.")
        require(next.packageName==context.packageName) { "This download belongs to a different application" }
        @Suppress("DEPRECATION")
        val own=readSigners(pm.getPackageInfo(context.packageName,flags)).ifEmpty { readSigners(pm.getPackageInfo(context.packageName,PackageManager.GET_SIGNATURES)) }
        @Suppress("DEPRECATION")
        val incoming=readSigners(next).ifEmpty { readSigners(pm.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNATURES)) }
        require(incoming.isNotEmpty() && own.isNotEmpty()) { "Android could not verify the signing certificate. Use the original signed release APK." }
        require(incoming==own) { "Signing certificates differ. Installed: ${own.sorted().joinToString()}. Downloaded: ${incoming.sorted().joinToString()}. Publish a release signed with the installed app's original key." }
    }
}
