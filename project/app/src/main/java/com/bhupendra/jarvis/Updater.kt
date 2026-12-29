package com.bhupendra.jarvis

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Self-updater. Reads version.json from the latest GitHub release, downloads the APK in the background
 * as soon as an update is found (on Wi-Fi / unmetered data), verifies its SHA-256, and installs it with
 * PackageInstaller the moment the user taps the button.
 */
object Updater {
    private const val EVERY_MS = 6L * 60 * 60 * 1000
    @Volatile private var running = false
    @Volatile private var downloading = false
    @Volatile private var installAfter = false
    @Volatile private var apkUrl = ""
    @Volatile private var sha = ""
    @Volatile private var newCode = 0L
    @Volatile var available = false
    @Volatile var ready = false
    @Volatile var progress = -1
    @Volatile var latest = ""
    @Volatile var listener: ((String?) -> Unit)? = null

    fun label(): String = when {
        progress >= 0 -> "Downloading $progress%"
        ready -> "Update install karein (taiyaar)"
        else -> "Update install karein"
    }

    fun schedule(c: Context) {
        val ctx = c.applicationContext
        val tick = object : Runnable { override fun run() { check(ctx); JarvisApp.main.postDelayed(this, EVERY_MS) } }
        JarvisApp.main.postDelayed(tick, 15_000)
    }

    private fun notifyUi(msg: String?) { JarvisApp.main.post { listener?.invoke(msg) } }

    private fun apkFile(ctx: Context) = File(ctx.cacheDir, "update-$newCode.apk")

    private fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun matchesSha256(file: File, expected: String): Boolean =
        try { file.isFile && expected.matches(Regex("^[0-9a-fA-F]{64}$")) && fileSha256(file).equals(expected, true) }
        catch (_: Exception) { false }

    private fun metered(ctx: Context): Boolean =
        try { ctx.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true } catch (_: Exception) { true }

    fun check(c: Context) {
        if (running) return
        running = true
        val ctx = c.applicationContext
        thread(name = "updater") {
            try {
                val j = JSONObject(http(versionUrl()).bufferedReader().use { it.readText() })
                val cur = ctx.packageManager.getPackageInfo(ctx.packageName, 0).let {
                    if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() }
                val code = j.optLong("versionCode", 0)
                val url = j.optString("apkUrl")
                val checksum = j.optString("sha256")
                if (code > cur) {
                    if (!ReleaseMetadata.isValid(code, url, checksum)) throw java.io.IOException("Invalid release metadata")
                    newCode = code
                    apkUrl = url
                    sha = checksum
                    latest = j.optString("notes").ifBlank { "Naya version" }
                    if (!available) Bus.say("Jarvis", "An update is available. The Update button in Settings is highlighted.")
                    available = true
                    val cached = apkFile(ctx)
                    ready = matchesSha256(cached, sha)
                    if (!ready) cached.delete()
                    if (!ready && (installAfter || !metered(ctx))) startDownload(ctx)
                } else {
                    available = false; ready = false; latest = ""
                    ctx.cacheDir.listFiles()?.filter { it.name.startsWith("update-") }?.forEach { it.delete() }
                }
            } catch (_: Exception) {
            } finally {
                running = false
                notifyUi(null)
            }
        }
    }

    /** Button tap: installs at once if the APK is already downloaded, otherwise downloads and then installs. */
    fun installNow(c: Context) {
        val ctx = c.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            notifyUi("Allow Jarvis under 'Install unknown apps' once, then tap the button.")
            try {
                ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return
        }
        val f = apkFile(ctx)
        if (apkUrl.isBlank() || sha.isBlank()) { installAfter = true; check(ctx); notifyUi("progress"); return }
        if (f.isFile) {
            thread(name = "installer-verify") {
                if (matchesSha256(f, sha)) {
                    ready = true
                    installFile(ctx, f)
                } else {
                    f.delete()
                    ready = false
                    installAfter = true
                    startDownload(ctx)
                    notifyUi("progress")
                }
            }
            return
        }
        installAfter = true
        startDownload(ctx)
        notifyUi("progress")
    }

    private fun startDownload(ctx: Context) {
        if (downloading || apkUrl.isBlank()) return
        downloading = true
        progress = 0
        thread(name = "updater-dl") {
            try {
                val f = apkFile(ctx)
                val part = File(ctx.cacheDir, f.name + ".part")
                part.delete()
                val md = MessageDigest.getInstance("SHA-256")
                val conn = open(apkUrl)
                val total = conn.contentLengthLong
                var last = -1
                conn.inputStream.use { inp -> part.outputStream().use { out ->
                    val buf = ByteArray(128 * 1024); var n: Int; var got = 0L
                    while (inp.read(buf).also { n = it } > 0) {
                        out.write(buf, 0, n); md.update(buf, 0, n); got += n
                        if (total > 0) {
                            val pc = (got * 100 / total).toInt()
                            if (pc >= last + 2) { last = pc; progress = pc; notifyUi("progress") }
                        }
                    }
                } }
                val hex = md.digest().joinToString("") { "%02x".format(it) }
                if (!hex.equals(sha, true)) { part.delete(); throw java.io.IOException("checksum") }
                f.delete()
                if (!part.renameTo(f)) throw java.io.IOException("rename")
                ready = true
                progress = -1
                notifyUi("progress")
                if (installAfter) { installAfter = false; installFile(ctx, f) }
            } catch (_: Exception) {
                progress = -1; installAfter = false
                notifyUi("The update could not be downloaded or verified. Check your connection and retry.")
            } finally {
                downloading = false
                progress = -1
                notifyUi(null)
            }
        }
    }

    private fun installFile(ctx: Context, f: File) {
        try { install(ctx, f) } catch (e: Exception) { notifyUi("Could not start the installation: ${e.message}") }
    }

    fun versionUrl() = "https://github.com/" + Prefs.repo + "/releases/latest/download/version.json"

    private fun open(u: String): HttpURLConnection {
        require(u.startsWith("https://"))
        var url = URL(u); var hops = 0
        while (true) {
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 60000; c.instanceFollowRedirects = false
            if (c.responseCode in 301..308 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); require(url.protocol == "https"); continue }
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c
        }
    }

    private fun http(u: String): java.io.InputStream = open(u).inputStream

    private fun install(c: Context, apk: File) {
        val pi = c.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            apk.inputStream().use { inp -> s.openWrite("jarvis.apk", 0, apk.length()).use { out -> inp.copyTo(out); s.fsync(out) } }
            val intent = Intent(c, UpdateReceiver::class.java).setPackage(c.packageName)
            val pend = PendingIntent.getBroadcast(c, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(pend.intentSender)
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { c.startActivity(it) }
            }
        }
    }
}
