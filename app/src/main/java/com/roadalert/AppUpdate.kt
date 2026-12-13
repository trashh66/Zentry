package com.roadalert

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Updating the app from GitHub */
object AppUpdate {
    const val RELEASES_REPO = "trashh66/Zentry"
    private const val API = "https://api.github.com/repos/"
    private const val ACTION = "com.roadalert.INSTALL_STATUS"
    @Volatile private var busy = false

    private fun get(ctx: Context, url: String, accept: String = "application/vnd.github.raw"): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000
        c.setRequestProperty("Accept", accept)
        Prefs.updateToken(ctx).takeIf { it.isNotBlank() }?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        c.setRequestProperty("User-Agent", Nav.UA)
        return c
    }

    /** One file to fetch: the API [url] (raw or as an asset) and its size */
    class Part(val url: String, val size: Long, val asset: Boolean)

    /** A version on offer: where its APK is and the checksum to expect (if any) */
    class Latest(val code: Int, val name: String, val parts: () -> List<Part>, val sha: () -> String?)

    /** The newest release on GitHub Releases, or throws with a short reason */
    private fun fromReleases(ctx: Context): Latest {
        val c = get(ctx, "$API$RELEASES_REPO/releases/latest", "application/vnd.github+json")
        explain(c)
        val r = JSONObject(c.inputStream.bufferedReader().readText())
        val name = r.optString("tag_name").removePrefix("v")
        val code = Regex("""versionCode:\s*(\d+)""").find(r.optString("body"))?.groupValues?.get(1)?.toInt()
            ?: throw Exception("The newest release doesn't say its version code")
        val assets = r.optJSONArray("assets") ?: JSONArray()
        val list = (0 until assets.length()).map { assets.getJSONObject(it) }
        val apk = list.firstOrNull { it.getString("name").endsWith(".apk") } ?: throw Exception("The newest release has no APK")
        val sum = list.firstOrNull { it.getString("name").endsWith(".apk.sha256") }
        return Latest(code, name,
            parts = { listOf(Part(apk.getString("url"), apk.getLong("size"), asset = true)) },
            sha = { sum?.let { s -> get(ctx, s.getString("url"), "application/octet-stream").also { explain(it) }.inputStream.bufferedReader().readText().trim().split(Regex("\\s+"))[0] } })
    }

    private fun latest(ctx: Context): Latest = fromReleases(ctx)

    private fun explain(c: HttpURLConnection) {
        when (val code = c.responseCode) {
            200 -> {}
            401 -> throw Exception("GitHub refused the token (401). Set a new one.")
            403, 404 -> throw Exception("GitHub can't find the update ($code). If the app's repo is private, set a token that can read it.")
            else -> throw Exception("GitHub answered $code")
        }
    }

    private fun installedCode(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode }

    /** Entry point: checks and offers the update */
    fun check(act: Activity) {
        if (busy) { Toast.makeText(act, "Already updating", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(act, "Checking for an update…", Toast.LENGTH_SHORT).show()
        thread {
            val result = runCatching { latest(act) }
            act.runOnUiThread {
                if (act.isDestroyed) return@runOnUiThread
                result.onFailure { AlertDialog.Builder(act).setTitle("Couldn't check").setMessage(it.message ?: "No connection?")
                    .setPositiveButton("OK", null).setNeutralButton(if (Prefs.updateToken(act).isBlank()) "Set token" else "Change token") { _, _ -> askToken(act) {} }.show() }
                result.onSuccess { l ->
                    val mine = installedCode(act)
                    if (l.code <= mine) AlertDialog.Builder(act).setTitle("Up to date").setMessage("You have the newest version (${currentName(act)}).")
                        .setPositiveButton("OK", null).setNeutralButton("Reinstall") { _, _ -> download(act, l) }.show()
                    else AlertDialog.Builder(act).setTitle("Update available").setMessage("Version ${l.name} is ready (you have ${currentName(act)}). Best on Wi-Fi.")
                        .setPositiveButton("Download and install") { _, _ -> download(act, l) }.setNegativeButton("Later", null).show()
                }
            }
        }
    }

    private fun currentName(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    fun askToken(act: Activity, then: () -> Unit) {
        val box = EditText(act).apply {
            hint = "GitHub token (read-only, Contents)"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val pad = (20 * act.resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(act).apply { setPadding(pad, pad / 2, pad, 0); addView(box, -1, -2) }
        AlertDialog.Builder(act).setTitle("GitHub access token")
            .setMessage("Only needed while the app's repo is private. Create a fine-grained token on GitHub limited to the repo, with Contents: Read-only, and paste it here. It stays on this phone. Leave it empty to clear it.")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ -> Prefs.set(act, "updateToken", box.text.toString().trim()); then() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun download(act: Activity, l: Latest) {
        if (busy) return
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(act).setTitle("Allow installs")
                .setMessage("Android needs you to allow Zentry to install apps. Turn on \"Allow from this source\", come back and try again.")
                .setPositiveButton("Open settings") { _, _ ->
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                }.setNegativeButton("Cancel", null).show()
            return
        }
        busy = true
        val dlg = AlertDialog.Builder(act).setTitle("Downloading ${l.name}").setMessage("Starting…").setCancelable(false).show()
        fun say(t: String) = act.runOnUiThread { if (!act.isDestroyed) dlg.setMessage(t) }
        thread {
            val out = File(act.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
            val apk = File(out, "Zentry.apk")
            try {
                val parts = l.parts()
                if (parts.isEmpty()) throw Exception("No APK found")
                val total = parts.sumOf { it.size }.coerceAtLeast(1)
                val sha = MessageDigest.getInstance("SHA-256")
                var done = 0L
                apk.outputStream().use { o ->
                    for (p in parts) {
                        val c = get(act, p.url, if (p.asset) "application/octet-stream" else "application/vnd.github.raw"); explain(c)
                        c.inputStream.use { i ->
                            val buf = ByteArray(64 * 1024); var last = 0L
                            while (true) {
                                val n = i.read(buf); if (n < 0) break
                                o.write(buf, 0, n); sha.update(buf, 0, n); done += n
                                if (done - last > 1_000_000) { last = done; say("${done * 100 / total}%  (${done / 1_000_000} of ${total / 1_000_000} MB)") }
                            }
                        }
                    }
                }
                val want = runCatching { l.sha() }.getOrNull()
                val got = sha.digest().joinToString("") { "%02x".format(it) }
                if (want != null && !want.equals(got, true)) throw Exception("The download is damaged (checksum). Try again.")
                say("Installing…")
                act.runOnUiThread { dlg.dismiss(); install(act, apk) }
            } catch (e: Exception) {
                Logs.w("AppUpdate", "download failed", e)
                act.runOnUiThread {
                    dlg.dismiss()
                    if (!act.isDestroyed) AlertDialog.Builder(act).setTitle("Update failed").setMessage(e.message ?: "No connection?").setPositiveButton("OK", null).show()
                }
            } finally { busy = false }
        }
    }

    private fun install(act: Activity, apk: File) {
        val app = act.applicationContext
        val inst = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = inst.createSession(params)
        inst.openSession(id).use { s ->
            apk.inputStream().use { i -> s.openWrite("Zentry.apk", 0, apk.length()).use { o -> i.copyTo(o); s.fsync(o) } }
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            ask?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { c.startActivity(ask) }
                        }
                        PackageInstaller.STATUS_SUCCESS -> { runCatching { app.unregisterReceiver(this) }; apk.delete() }
                        else -> {
                            runCatching { app.unregisterReceiver(this) }
                            val why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown reason"
                            Toast.makeText(c, "Install didn't finish: $why", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(rx, IntentFilter(ACTION))
            val pi = PendingIntent.getBroadcast(app, id, Intent(ACTION).setPackage(app.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            s.commit(pi.intentSender)
        }
    }
}
