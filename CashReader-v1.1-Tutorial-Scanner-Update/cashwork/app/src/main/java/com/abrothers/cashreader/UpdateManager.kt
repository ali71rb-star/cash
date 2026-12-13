package com.abrothers.cashreader

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal object UpdateVersion {
    data class Release(val name: String, val code: Long? = null)

    fun parse(text: String): Release {
        val clean = text.trim().removePrefix("\uFEFF")
        require(clean.isNotEmpty()) { "GitHub version.txt is empty. Add the release version, for example 1.1." }
        val code = Regex("(?im)^\\s*versionCode\\s*[:=]\\s*(\\d+)\\s*$").find(clean)?.groupValues?.get(1)?.toLong()
        val name = Regex("(?im)^\\s*versionName\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+){0,3})\\s*$").find(clean)?.groupValues?.get(1)
            ?: clean.takeIf { it.matches(Regex("[0-9]+(?:\\.[0-9]+){0,3}")) }
            ?: throw IllegalArgumentException("Invalid version.txt. Use a version such as 1.1, or versionCode=18 and versionName=1.1 on separate lines.")
        return Release(name, code)
    }

    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toLong() }
        val y = b.split('.').map { it.toLong() }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0)
            if (c != 0) return c
        }
        return 0
    }
}

internal object GitHubRepository {
    const val OWNER = "ali71rb-star"
    const val NAME = "Cash-Reader-Created-by-A-Brothers"
    private val api = "https://api.github.com/repos/$OWNER/$NAME"

    data class Entry(val path: String, val sha: String)
    data class Candidate(val path: String, val url: String, val sha: String)
    data class Snapshot(val release: UpdateVersion.Release, val changes: String, val fingerprint: String, val apk: Candidate)

    private fun read(url: String, optional: Boolean = false): String? {
        val fresh = if (url.startsWith("https://api.github.com/repos/")) {
            url + (if (url.contains('?')) "&" else "?") + "cash_reader_refresh=" + System.currentTimeMillis()
        } else url
        val connection = URL(fresh).openConnection() as HttpURLConnection
        connection.useCaches = false
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty("User-Agent", "Cash-Reader-Android")
        connection.setRequestProperty("Accept", if (url.startsWith("https://api.github.com/repos/")) "application/vnd.github+json" else "text/plain")
        connection.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
        connection.setRequestProperty("Pragma", "no-cache")
        try {
            val status = connection.responseCode
            if (optional && status == 404) return null
            require(status == 200) {
                if (status == 403 || status == 429) "GitHub request limit reached. Please try again later."
                else "Repository returned HTTP $status"
            }
            return connection.inputStream.bufferedReader().use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    require(out.length + n <= 4_000_000) { "Repository listing is too large" }
                    out.append(buffer, 0, n)
                }
                out.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun escape(path: String) = path.split('/').joinToString("/") {
        java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }

    private fun raw(branch: String, path: String) = "https://raw.githubusercontent.com/$OWNER/$NAME/${escape(branch)}/${escape(path)}"

    private fun selectMetadata(entries: List<Entry>, filename: String): Entry? = entries
        .filter { it.path.substringAfterLast('/').equals(filename, true) }
        .minWithOrNull(compareBy<Entry> { it.path.count { c -> c == '/' } }.thenBy { it.path })

    private fun blob(entry: Entry, commit: String): String {
        return runCatching {
            val value = JSONObject(read("$api/git/blobs/${entry.sha}")!!)
            check(value.getString("encoding") == "base64") { "Unsupported metadata encoding" }
            String(android.util.Base64.decode(value.getString("content"), android.util.Base64.DEFAULT), Charsets.UTF_8)
        }.getOrElse { read(raw(commit, entry.path)) ?: throw it }
    }

    fun discover(): Snapshot {
        val repo = JSONObject(read(api)!!)
        val branch = repo.getString("default_branch")
        val head = JSONObject(read("$api/branches/${escape(branch)}")!!).getJSONObject("commit")
        val commit = head.getString("sha")
        val treeSha = head.getJSONObject("commit").getJSONObject("tree").getString("sha")
        val tree = JSONObject(read("$api/git/trees/$treeSha?recursive=1")!!)
        require(!tree.optBoolean("truncated")) { "Repository tree is truncated; keep release files in a smaller update repository" }
        val items = tree.getJSONArray("tree")
        val entries = (0 until items.length()).map { items.getJSONObject(it) }
            .filter { it.optString("type") == "blob" }
            .map { Entry(it.getString("path"), it.getString("sha")) }
        val version = selectMetadata(entries, "version.txt") ?: error("version.txt was not found in this repository")
        // The supplied Cash Reader repo names this file "What's new.txt"; normalize punctuation and spaces.
        val whatsNew = entries.filter {
            it.path.substringAfterLast('/').lowercase().filter(Char::isLetterOrDigit) == "whatsnew"
        }.minWithOrNull(compareBy<Entry> { it.path.count { c -> c == '/' } }.thenBy { it.path })
        val release = UpdateVersion.parse(blob(version, commit))
        val changes = whatsNew?.let { runCatching { blob(it, commit) }.getOrDefault("") }.orEmpty()
        val apks = entries.filter { it.path.endsWith(".apk", true) }
        require(apks.isNotEmpty()) { "No APK file exists in this repository" }
        require(apks.size <= 30) { "More than 30 APKs found; keep only current release APKs in this repository" }
        val newest = if (apks.size == 1) apks.first() else apks.map { apk ->
            val commits = JSONArray(read("$api/commits?path=${java.net.URLEncoder.encode(apk.path, "UTF-8")}&per_page=1&sha=$commit")!!)
            val date = if (commits.length() > 0) commits.getJSONObject(0).getJSONObject("commit").getJSONObject("committer").getString("date") else ""
            apk to date
        }.sortedWith(compareByDescending<Pair<Entry, String>> { it.second }.thenBy { it.first.path }).first().first
        return Snapshot(release, changes, version.sha + ":" + (whatsNew?.sha.orEmpty()), Candidate(newest.path, raw(commit, newest.path), newest.sha))
    }

    fun gitBlob(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal object PrivateDownloads {
    fun target(folder: File, name: String): File {
        require(name.isNotBlank() && name !in listOf(".", "..") && name.none { it == '/' || it == '\\' || it.isISOControl() }) { "Invalid download filename" }
        check(folder.isDirectory || folder.mkdirs()) { "App data folder is unavailable" }
        return File(folder, name)
    }

    fun fetch(url: String, target: File, limit: Long, validate: (File) -> Unit = {}) {
        require(URL(url).protocol == "https") { "Invalid download URL" }
        val part = File.createTempFile("cash-transfer-", ".part.${target.extension}", target.parentFile!!)
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.useCaches = false
        connection.setRequestProperty("Accept-Encoding", "identity")
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            val status = connection.responseCode
            require(status == 200 && connection.url.protocol == "https") { "Download failed (HTTP $status)" }
            require(connection.contentLengthLong <= limit) { "Download is too large" }
            var received = 0L
            connection.inputStream.use { input -> part.outputStream().use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    check(!Thread.currentThread().isInterrupted && android.os.SystemClock.elapsedRealtime() - started < 180000) { "Download cancelled or timed out" }
                    val n = input.read(buffer)
                    if (n < 0) break
                    received += n
                    require(received <= limit) { "Download is too large" }
                    output.write(buffer, 0, n)
                }
            } }
            require(received > 0 && (connection.contentLengthLong < 0 || received == connection.contentLengthLong)) { "Download is incomplete" }
            validate(part)
            check(part.renameTo(target)) { "Could not save download in app storage" }
        } finally {
            connection.disconnect()
            part.delete()
        }
    }
}

internal object ApkArchive {
    fun validate(file: File) {
        require(file.isFile && file.length() > 100) { "APK download is empty or incomplete. Download again." }
        val prefix = file.inputStream().use { input ->
            val b = ByteArray(160); val n = input.read(b); String(b, 0, n.coerceAtLeast(0), Charsets.US_ASCII).trimStart()
        }
        require(!prefix.startsWith("<") && !prefix.startsWith("<!") && !prefix.startsWith("version https://git-lfs.github.com/spec/")) {
            "The repository returned a web page or Git LFS pointer instead of an APK. Upload the original APK binary."
        }
        try {
            java.util.zip.ZipFile(file).use { zip ->
                val manifest = zip.getEntry("AndroidManifest.xml") ?: error("APK is missing AndroidManifest.xml. Upload the original signed release APK.")
                require(manifest.size in 8..2_000_000) { "APK manifest is damaged or incomplete." }
                val header = zip.getInputStream(manifest).use { input ->
                    val bytes = ByteArray(8); var n = 0
                    while (n < 8) { val count = input.read(bytes, n, 8 - n); if (count < 0) break; n += count }
                    bytes
                }
                require(header[0] == 3.toByte() && header[1] == 0.toByte()) { "APK does not contain a compiled Android manifest. Upload the signed release APK." }
                require(zip.getEntry("classes.dex") != null) { "APK contains no application code. Upload the complete APK." }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IllegalArgumentException("The APK stored in GitHub is damaged or has an invalid ZIP structure. Replace it with the original signed APK.", e)
        }
    }
}

internal class UpdateManager(private val activity: Activity) {
    private val prefs = activity.getSharedPreferences("cash_reader", android.content.Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val checking = AtomicBoolean(false)
    private var attached = true
    private var downloading = false
    private var installing = false
    private var permissionFlow = false
    private var offerDialog: AlertDialog? = null

    fun close() {
        attached = false
        offerDialog?.dismiss()
        executor.shutdownNow()
    }

    fun check(manual: Boolean) {
        if (!checking.compareAndSet(false, true)) return
        executor.submit {
            runCatching {
                val snapshot = GitHubRepository.discover()
                val installed = currentVersion()
                snapshot to (UpdateVersion.compare(snapshot.release.name, installed) > 0)
            }.onSuccess { (snapshot, offer) -> activity.runOnUiThread {
                checking.set(false)
                if (!attached || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (offer) available(snapshot) else if (manual) message("You are using latest version")
            } }.onFailure { error ->
                ErrorLog.error(activity, "GitHub check", error)
                activity.runOnUiThread {
                    checking.set(false)
                    if (manual && attached && !activity.isFinishing && !activity.isDestroyed)
                        message("Could not check for update. ${error.message ?: "Please try again later."}")
                }
            }
        }
    }

    private fun currentVersion(): String {
        @Suppress("DEPRECATION")
        val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return info.versionName ?: "1.0"
    }

    private fun message(text: String) {
        AlertDialog.Builder(activity).setMessage(text).setPositiveButton("OK", null).show()
    }

    private fun available(snapshot: GitHubRepository.Snapshot) {
        if (offerDialog?.isShowing == true) return
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
        }
        fun text(value: String, heading: Boolean = false) = TextView(activity).apply {
            id = View.generateViewId()
            text = value
            textSize = if (heading) 21f else 16f
            setPadding(0, dp(10), 0, dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = heading
            col.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val title = text("Update Available", true)
        val whatsNew = text("What's new", true)
        val changelog = text(snapshot.changes.trim().ifEmpty { "No release notes have been published yet." })
        val version = text("Installed version: ${currentVersion()}\nAvailable version: ${snapshot.release.name}")
        val cancel = Button(activity).apply { id = View.generateViewId(); text = "Cancel"; isAllCaps = false; col.addView(this) }
        val download = Button(activity).apply { id = View.generateViewId(); text = "Download"; isAllCaps = false; col.addView(this) }
        val order = listOf<View>(title, whatsNew, changelog, version, cancel, download)
        order.zipWithNext().forEach { (a, b) -> a.accessibilityTraversalBefore = b.id; b.accessibilityTraversalAfter = a.id }
        val dialog = AlertDialog.Builder(activity).setView(ScrollView(activity).apply { addView(col) }).create()
        cancel.setOnClickListener { dialog.dismiss() }
        download.setOnClickListener { dialog.dismiss(); download(snapshot) }
        offerDialog = dialog
        dialog.show()
        title.post { title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }

    private fun download(snapshot: GitHubRepository.Snapshot) {
        if (downloading || installing) { message("An update is already being processed."); return }
        downloading = true
        executor.submit {
            runCatching {
                require(snapshot.apk.path.substringAfterLast('/').endsWith(".apk", true)) { "Invalid APK name" }
                val filename = "cashreader.apk"
                val folder = File(activity.filesDir, "updates")
                val target = PrivateDownloads.target(folder, filename)
                PrivateDownloads.fetch(snapshot.apk.url, target, 120L * 1024 * 1024) { file ->
                    require(GitHubRepository.gitBlob(file) == snapshot.apk.sha) { "Downloaded APK does not match GitHub." }
                    ReleaseIdentity.verify(activity, file)
                }
                prefs.edit().putString("updateFileName", filename).putString("updateExpectedBlob", snapshot.apk.sha)
                    .putBoolean("updateReady", true).apply()
                target
            }.onSuccess { activity.runOnUiThread {
                downloading = false
                if (attached && !activity.isFinishing && !activity.isDestroyed) installPending()
            } }.onFailure { error ->
                ErrorLog.error(activity, "APK download", error)
                activity.runOnUiThread {
                    downloading = false
                    if (attached && !activity.isFinishing && !activity.isDestroyed) message(error.message ?: "APK download failed")
                }
            }
        }
    }

    fun installPendingIfPermitted() {
        if (permissionFlow) {
            permissionFlow = false
            if (!activity.packageManager.canRequestPackageInstalls()) return
        }
        if (prefs.getBoolean("updateReady", false)) installPending()
    }

    private fun installPending() {
        if (installing || downloading || !attached || !prefs.getBoolean("updateReady", false)) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            if (permissionFlow) return
            permissionFlow = true
            AlertDialog.Builder(activity)
                .setMessage("Android requires Allow from this source to open the installer.")
                .setPositiveButton("Open Settings") { _, _ ->
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                    }.onFailure { permissionFlow = false; message(it.message ?: "Could not open settings") }
                }
                .setOnCancelListener {
                    permissionFlow = false
                    prefs.edit().putBoolean("updateReady", false).apply()
                }
                .show()
            return
        }
        installing = true
        executor.submit {
            runCatching {
                val name = prefs.getString("updateFileName", "cashreader.apk") ?: "cashreader.apk"
                val file = PrivateDownloads.target(File(activity.filesDir, "updates"), name)
                require(file.isFile && GitHubRepository.gitBlob(file) == prefs.getString("updateExpectedBlob", "")) {
                    "Saved APK is missing or damaged. Download it again."
                }
                ReleaseIdentity.verify(activity, file)
                file
            }.onSuccess { file -> activity.runOnUiThread {
                installing = false
                if (!attached || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                runCatching {
                    val uri = ShareProvider.uri(activity, file)
                    activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").apply {
                        clipData = ClipData.newRawUri("Cash Reader update", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                    prefs.edit().putBoolean("updateReady", false).apply()
                }.onFailure { message("Android installer could not open: ${it.message}") }
            } }.onFailure { error ->
                ErrorLog.error(activity, "APK installer", error)
                activity.runOnUiThread {
                    installing = false
                    if (attached && !activity.isDestroyed && !activity.isFinishing) message(error.message ?: "Update could not be opened")
                }
            }
        }
    }
}

internal object ReleaseIdentity {
    @Suppress("DEPRECATION")
    fun verify(context: android.content.Context, file: File) {
        ApkArchive.validate(file)
        fun signers(info: android.content.pm.PackageInfo?): Set<String> {
            val modern: Array<android.content.pm.Signature>? = if (Build.VERSION.SDK_INT >= 28) info?.signingInfo?.apkContentsSigners else null
            val candidates: Array<android.content.pm.Signature> = modern?.takeIf { it.isNotEmpty() } ?: info?.signatures ?: emptyArray()
            return candidates.map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { b -> "%02x".format(b) }
            }.toSet()
        }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm = context.packageManager
        val incoming = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: pm.getPackageArchiveInfo(file.absolutePath, 0)
            ?: error("Android cannot read this APK. Publish the original signed release APK.")
        require(incoming.packageName == context.packageName) { "This download belongs to a different application" }
        val own = signers(pm.getPackageInfo(context.packageName, flags)).ifEmpty { signers(pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)) }
        val downloaded = signers(incoming).ifEmpty { signers(pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)) }
        require(own.isNotEmpty() && downloaded.isNotEmpty()) { "Android could not verify the signing certificate. Use the original signed release APK." }
        require(own == downloaded) { "Signing certificates differ. Publish a release signed with the installed app's original key." }
    }
}
