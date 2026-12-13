package com.roadalert

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Starts the crash and error logger before anything else runs */
class ZentryApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.firstStartChoices(this)
        Logs.init(this)
        Themes.load(this)
        Units.imperial(this)
        Lines.censored = Prefs.censorZoe(this)
    }
}

/** Crash and error logs, kept where you can get at them */
object Logs {
    const val FOLDER = "Documents/Zentry/logs"
    private const val MAX = 400_000L
    private lateinit var app: Context
    private lateinit var dir: File
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "logs").apply { isDaemon = true } }
    private val stamp get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
    @Volatile private var mirrorQueued = false
    @Volatile var screen = ""

    fun init(a: Application) {
        app = a.applicationContext
        dir = File(a.filesDir, "logs").apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { writeCrash(t, e) }
            previous?.uncaughtException(t, e)
        }
        i("Zentry", "started ${version()}")
        lastExit()
        mirrorSoon()
    }

    /** Why the last run ended, when Android says it wasn't a normal close */
    private fun lastExit() {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = app.getSystemService(android.app.ActivityManager::class.java) ?: return
            val prefs = app.getSharedPreferences("logs", Context.MODE_PRIVATE)
            val seen = prefs.getLong("exitSeen", 0L)
            val exits = am.getHistoricalProcessExitReasons(app.packageName, 0, 5).filter { it.timestamp > seen }
            for (x in exits.reversed()) {
                val why = when (x.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed in native code"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "killed: phone low on memory"
                    android.app.ApplicationExitInfo.REASON_ANR -> "stopped: not responding"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "killed by signal ${x.status}"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "killed: using too much"
                    else -> null
                } ?: continue
                val at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(x.timestamp))
                w("Zentry", "last run $why at $at (${x.description ?: "no detail"}; ${x.pss / 1024} MB)")
                if (x.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE && Build.VERSION.SDK_INT >= 31)
                    runCatching { x.traceInputStream?.use { Tombstone.summary(it.readBytes()) } }.getOrNull()?.let { w("Zentry", "native crash detail:\n$it") }
            }
            exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("exitSeen", it).apply() }
        }
    }

    private val ready get() = this::dir.isInitialized

    fun e(tag: String, msg: String, t: Throwable? = null) { Log.e(tag, msg, t); add("E", tag, msg, t) }
    fun w(tag: String, msg: String, t: Throwable? = null) { Log.w(tag, msg, t); add("W", tag, msg, t) }
    /** A note to help read the errors around it */
    fun i(tag: String, msg: String) { Log.i(tag, msg); add("I", tag, msg, null) }

    private fun add(level: String, tag: String, msg: String, t: Throwable?) {
        if (!ready) return
        val line = "$stamp $level/$tag: $msg\n" + (t?.let { trace(it) } ?: "")
        io.execute {
            runCatching {
                val f = File(dir, "errors.txt")
                if (f.length() > MAX) { File(dir, "errors-old.txt").delete(); f.renameTo(File(dir, "errors-old.txt")) }
                File(dir, "errors.txt").appendText(line)
            }
        }
        if (level != "I") mirrorSoon()
    }

    private fun trace(t: Throwable) = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    fun version(): String = runCatching {
        val pi = app.packageManager.getPackageInfo(app.packageName, 0)
        "Zentry ${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()})"
    }.getOrDefault("Zentry")

    fun device() = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** Zentry's own recent lines from the system log */
    private fun logcat(lines: Int): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", lines.toString(), "--pid=${Process.myPid()}"))
        val out = p.inputStream.bufferedReader().readText()
        p.destroy(); out
    }.getOrDefault("(system log not available)")

    private fun writeCrash(t: Thread, e: Throwable) {
        val name = "crash-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val text = buildString {
            append("ZENTRY CRASH REPORT\n")
            append("Time:    $stamp\n")
            append("App:     ${version()}\n")
            append("Phone:   ${device()}\n")
            append("Screen:  $screen\n")
            append("Thread:  ${t.name}\n")
            append("State:   " + runCatching { "map ${if (MapActivity.isOpen) "open" else "closed"}, trip ${if (Trip.active) "on" else "off"}, alerts ${if (DriveService.state.running) "on" else "off"}" }.getOrDefault("?") + "\n\n")
            append("---- What went wrong ----\n")
            append(trace(e))
            append("\n---- Recent errors ----\n")
            append(File(dir, "errors.txt").takeIf { it.exists() }?.readText()?.takeLast(12_000) ?: "(none)\n")
            append("\n---- System log (Zentry only) ----\n")
            append(logcat(400))
        }
        File(dir, name).writeText(text)
        app.getSharedPreferences("logs", Context.MODE_PRIVATE).edit().putString("unseenCrash", name).commit()
        runCatching { mirror() }
    }

    /** Crash files, newest first, then the error logs */
    fun files(): List<File> {
        if (!ready) return emptyList()
        val all = dir.listFiles()?.toList() ?: emptyList()
        return all.filter { it.name.startsWith("crash-") }.sortedByDescending { it.name } +
            listOfNotNull(File(dir, "errors.txt").takeIf { it.exists() }, File(dir, "errors-old.txt").takeIf { it.exists() })
    }

    fun crashCount() = files().count { it.name.startsWith("crash-") }

    /** The crash from last time, if nobody has looked at it yet */
    fun unseenCrash(ctx: Context): String? = ctx.getSharedPreferences("logs", Context.MODE_PRIVATE).getString("unseenCrash", null)
    fun markSeen(ctx: Context) = ctx.getSharedPreferences("logs", Context.MODE_PRIVATE).edit().remove("unseenCrash").apply()

    /** Everything in one piece of text, newest crash first, to paste into a chat */
    fun report(maxChars: Int = 90_000): String = buildString {
        append("Zentry logs · ${version()} · ${device()} · sent $stamp\nScreen: $screen\n\n")
        val crashes = files().filter { it.name.startsWith("crash-") }
        if (crashes.isEmpty()) append("No crashes recorded.\n\n")
        for (f in crashes.take(3)) { append("======== ${f.name} ========\n"); append(f.readText().take(30_000)); append("\n\n") }
        append("======== errors.txt (newest at the bottom) ========\n")
        val err = File(dir, "errors.txt").takeIf { it.exists() }?.readText() ?: "(empty)"
        val room = (maxChars - length - 200).coerceAtLeast(4000)
        append(if (err.length > room) "…\n" + err.takeLast(room) else err)
    }.take(maxChars)

    fun clear(ctx: Context) {
        files().forEach { it.delete() }
        markSeen(ctx)
        io.execute { runCatching { clearMirror() } }
    }

    private fun mirrorSoon() {
        if (mirrorQueued || !ready) return
        mirrorQueued = true
        io.execute {
            Thread.sleep(3000)
            mirrorQueued = false
            runCatching { mirror() }.onFailure { Log.w("Zentry", "log copy failed", it) }
        }
    }

    /** Where the copies are: content URIs (Android 10+) or files, by name */
    fun shared(): Map<String, Uri> {
        if (!ready) return emptyMap()
        val p = app.getSharedPreferences("logs", Context.MODE_PRIVATE)
        return files().mapNotNull { f -> p.getString("uri:${f.name}", null)?.let { f.name to Uri.parse(it) } }.toMap()
    }

    /** Copies every log file to Documents/Zentry/logs, replacing older copies */
    @Synchronized fun mirror() {
        if (!ready) return
        val prefs = app.getSharedPreferences("logs", Context.MODE_PRIVATE)
        for (f in files()) {
            val bytes = f.readBytes()
            if (Build.VERSION.SDK_INT >= 29) {
                val cr = app.contentResolver
                val known = prefs.getString("uri:${f.name}", null)?.let { Uri.parse(it) }
                val ok = known != null && runCatching { cr.openOutputStream(known, "wt")!!.use { it.write(bytes) }; true }.getOrDefault(false)
                if (!ok) {
                    val v = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "$FOLDER/")
                    }
                    val uri = cr.insert(MediaStore.Files.getContentUri("external"), v) ?: continue
                    cr.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                    prefs.edit().putString("uri:${f.name}", uri.toString()).commit()
                }
            } else {
                @Suppress("DEPRECATION")
                val out = File(app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "logs").apply { mkdirs() }
                File(out, f.name).writeBytes(bytes)
                prefs.edit().putString("uri:${f.name}", Uri.fromFile(File(out, f.name)).toString()).commit()
            }
        }
    }

    private fun clearMirror() {
        val prefs = app.getSharedPreferences("logs", Context.MODE_PRIVATE)
        val e = prefs.edit()
        for ((k, v) in prefs.all) if (k.startsWith("uri:")) {
            val u = Uri.parse(v.toString())
            runCatching { if (u.scheme == "file") File(u.path!!).delete() else app.contentResolver.delete(u, null, null) }
            e.remove(k)
        }
        e.commit()
    }

    /** Where to tell people the copies are */
    fun whereText(): String = if (Build.VERSION.SDK_INT >= 29) "Internal storage > $FOLDER"
        else "Android/data/${app.packageName}/files/Documents/logs"
}

/** Reads the parts of an Android native crash report */
object Tombstone {
    private class Pb(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun more() = p < end
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val x = b[p++].toInt(); r = r or ((x and 0x7f).toLong() shl s); if (x and 0x80 == 0) return r; s += 7 } }
        /** Next field: (number, wire type) */
        fun tag(): Pair<Int, Int> { val t = varint(); return (t ushr 3).toInt() to (t and 7).toInt() }
        fun bytes(): Pb { val n = varint().toInt(); val sub = Pb(b, p, p + n); p += n; return sub }
        fun str() = bytes().let { String(it.b, it.p, it.end - it.p) }
        fun skip(w: Int) { when (w) { 0 -> varint(); 1 -> p += 8; 2 -> p += varint().toInt(); 5 -> p += 4; else -> p = end } }
    }

    fun summary(data: ByteArray): String {
        val top = Pb(data)
        var tid = -1L; var abort = ""; var sig = ""; var fault = ""
        val threads = HashMap<Long, Pair<String, List<String>>>()
        while (top.more()) {
            val (f, w) = top.tag()
            when {
                f == 6 && w == 0 -> tid = top.varint()
                f == 14 && w == 2 -> abort = top.str()
                f == 10 && w == 2 -> { val s = top.bytes(); var name = ""; var code = ""
                    while (s.more()) { val (g, v) = s.tag(); when { g == 2 && v == 2 -> name = s.str(); g == 4 && v == 2 -> code = s.str()
                        g == 9 && v == 0 -> fault = "0x" + java.lang.Long.toHexString(s.varint()); else -> s.skip(v) } }
                    sig = "$name $code".trim() }
                f == 16 && w == 2 -> { val e = top.bytes(); var key = -1L; var th: Pair<String, List<String>>? = null
                    while (e.more()) { val (g, v) = e.tag(); when { g == 1 && v == 0 -> key = e.varint(); g == 2 && v == 2 -> th = thread(e.bytes()); else -> e.skip(v) } }
                    th?.let { threads[key] = it } }
                else -> top.skip(w)
            }
        }
        val t = threads[tid]
        return buildString {
            append("signal $sig").append(if (fault.isNotEmpty()) " at $fault" else "").append('\n')
            if (abort.isNotEmpty()) append("abort: ").append(abort.take(600)).append('\n')
            append("thread ").append(t?.first ?: "?").append('\n')
            t?.second?.take(24)?.forEach { append("  ").append(it).append('\n') }
        }.trimEnd()
    }

    private fun thread(p: Pb): Pair<String, List<String>> {
        var name = ""; val frames = ArrayList<String>()
        while (p.more()) {
            val (f, w) = p.tag()
            when {
                f == 2 && w == 2 -> name = p.str()
                f == 4 && w == 2 -> { val fr = p.bytes(); var fn = ""; var off = 0L; var file = ""; var pc = 0L
                    while (fr.more()) { val (g, v) = fr.tag(); when { g == 1 && v == 0 -> pc = fr.varint(); g == 4 && v == 2 -> fn = fr.str()
                        g == 5 && v == 0 -> off = fr.varint(); g == 6 && v == 2 -> file = fr.str(); else -> fr.skip(v) } }
                    frames += "#%02d %s (%s)".format(frames.size, if (fn.isNotEmpty()) "$fn+$off" else "pc 0x" + java.lang.Long.toHexString(pc), file.substringAfterLast('/')) }
                else -> p.skip(w)
            }
        }
        return name to frames
    }
}
