package com.roadalert

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/** Live crowd-sourced alerts */
object WzSabre {
    private const val TAG = "WzSabre"
    const val DOWNLOAD_URL = "https://wzsabre.rocks/"
    private const val RESPONSE = "com.roadalert.SABRE_RESPONSE"
    private const val DISCOVERY = "com.roadalert.SABRE_DISCOVERY"
    private const val METADATA = "com.roadalert.SABRE_METADATA"

    private const val REPLY_TIMEOUT_MS = 15_000L
    private const val KEEP_MS = 12 * 60_000L

    enum class Status(val text: String) {
        OFF("Off"),
        NOT_INSTALLED("wzsabre not installed"),
        CONNECTING("Connecting…"),
        LIVE("Live"),
        NO_REPLY("wzsabre isn't answering. Open it once to start it"),
        ERROR("Error"),
    }

    @Volatile var status = Status.OFF
        private set
    @Volatile var plugin: String? = null
        private set
    @Volatile var errorText: String? = null
        private set
    @Volatile var alerts: List<CrowdAlert> = emptyList()
        private set
    @Volatile var lastReply = 0L
        private set

    /** What a [fetch] got: the alerts, or [error] (plugin's message), or [timedOut] */
    class Answer(val alerts: List<CrowdAlert>, val error: String?, val timedOut: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var actions = Sabre.Actions()
    private val listeners = LinkedHashSet<() -> Unit>()

    private class Pending(val id: String, val done: (Answer) -> Unit) {
        val batches = HashMap<Int, List<CrowdAlert>>()
        var expected = 1
    }

    private val pending = HashMap<String, Pending>()
    private var seq = 0
    private val known = LinkedHashMap<String, Pair<CrowdAlert, Long>>()
    private var liveBusy = false
    private var lastAsk = 0L
    private var lastLat = Double.NaN
    private var lastLon = Double.NaN
    private var lastRadius = 0.0
    private var lastWake = 0L

    fun isInstalled(ctx: Context) = runCatching {
        if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(Sabre.PLUGIN_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(Sabre.PLUGIN_PACKAGE, 0)
    }.isSuccess

    /** What's wrong with live alerts, for a banner */
    class Problem(val text: String, val notInstalled: Boolean, val updateTo: String?)

    @Volatile var latestVersion: String? = null
        private set
    private var latestCheckedAt = 0L
    private var badSince = 0L
    @Volatile private var spokeOutage = false

    /** The version of wzsabre installed on this phone, e.g. "2.3" */
    fun installedVersion(ctx: Context): String? = runCatching {
        ctx.packageManager.getPackageInfo(Sabre.PLUGIN_PACKAGE, 0).versionName
    }.getOrNull()

    fun newer(a: String, b: String) = versionNewer(a, b)

    /** Asks wzsabre.rocks which version it is offering */
    private fun checkLatest(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - latestCheckedAt < 6 * 3_600_000L) return
        latestCheckedAt = now
        Thread {
            runCatching {
                val c = java.net.URL(DOWNLOAD_URL + "download").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", Nav.UA)
                try {
                    val name = c.getHeaderField("Content-Disposition") ?: ""
                    Regex("wzsabre-([0-9][0-9.]*[0-9])\\.apk", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.let { latestVersion = it; main.post { changed() } }
                } finally { c.disconnect() }
            }.onFailure { latestCheckedAt = now - 5 * 3_600_000L; Logs.w(TAG, "couldn't check for a new wzsabre", it) }
        }.start()
    }

    fun updateAvailable(ctx: Context): String? {
        val have = installedVersion(ctx) ?: return null
        val last = latestVersion ?: return null
        return last.takeIf { newer(it, have) }
    }

    /** Null while live alerts are fine, off, or only just starting */
    fun problem(ctx: Context): Problem? {
        if (!Prefs.crowd(ctx)) { badSince = 0; spokeOutage = false; return null }
        val bad = status == Status.NOT_INSTALLED || status == Status.NO_REPLY || status == Status.ERROR
        if (!bad) { badSince = 0; spokeOutage = false; return null }
        val now = System.currentTimeMillis()
        if (badSince == 0L) badSince = now
        if (status != Status.NOT_INSTALLED && now - badSince < 20_000L) return null
        checkLatest(ctx)
        val upd = updateAvailable(ctx)
        val text = when {
            status == Status.NOT_INSTALLED -> "Live alerts are off: wzsabre isn't installed"
            upd != null -> "Live alerts are offline. wzsabre $upd is out (you have ${installedVersion(ctx)}): update it"
            status == Status.ERROR -> "Live alerts are offline: ${errorText ?: "wzsabre reported an error"}"
            else -> "Live alerts are offline: wzsabre isn't answering"
        }
        return Problem(text, status == Status.NOT_INSTALLED, upd)
    }

    /** Says it out loud, once per outage, so you know without looking */
    fun announceOutage(ctx: Context) {
        val p = problem(ctx) ?: return
        if (spokeOutage || p.notInstalled) return
        spokeOutage = true
        DriveService.notice(if (p.updateTo != null) "Live police alerts are offline. wzsabre needs an update." else "Live police alerts are offline.")
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun changed() = listeners.toList().forEach { runCatching { it() } }

    /** One-line state for the screens, e.g. "Live · 14 alerts" */
    fun summary(): String = when (status) {
        Status.LIVE -> "Live · ${alerts.size} alert${if (alerts.size == 1) "" else "s"} nearby"
        Status.ERROR -> "wzsabre: ${errorText ?: "error"}"
        else -> status.text
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val data = i.getStringExtra("data") ?: return
            when (i.action) {
                DISCOVERY -> runCatching { Sabre.parseDiscovery(data) }.onSuccess { p ->
                    actions = p.actions
                    plugin = "${p.name} ${p.version}".trim()
                    changed()
                }
                RESPONSE -> runCatching { Sabre.parseFetch(data) }.onSuccess(::onBatch).onFailure { Logs.w(TAG, "bad reply", it) }
            }
        }
    }

    /** Registers for answers and says hello to the plugin */
    fun connect(ctx: Context, forCollector: Boolean = false): Boolean {
        val a = ctx.applicationContext
        if (!forCollector && !Prefs.crowd(a)) { if (status != Status.OFF) { status = Status.OFF; changed() }; return false }
        if (!isInstalled(a)) { if (status != Status.NOT_INSTALLED) { status = Status.NOT_INSTALLED; changed() }; return false }
        if (app == null) {
            app = a
            val f = IntentFilter().apply { addAction(RESPONSE); addAction(DISCOVERY); addAction(METADATA) }
            if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(receiver, f)
        }
        if (status == Status.OFF || status == Status.NOT_INSTALLED) {
            status = Status.CONNECTING
            send(a, Sabre.ACTION_HANDSHAKE, Sabre.discoveryRequest(DISCOVERY, METADATA))
            changed()
        }
        return true
    }

    private fun startIntent(ctx: Context) = Intent().apply {
        component = ComponentName(Sabre.PLUGIN_PACKAGE, actions.startupActivity ?: "${Sabre.PLUGIN_PACKAGE}.AltStartupActivity")
        putExtra("callback_app", ctx.packageName)
        putExtra("callback_component", SabreReturnActivity::class.java.name)
    }

    /** Starts the plugin's background service by briefly opening its start screen */
    fun wake(activity: Activity) {
        if (!isInstalled(activity)) return
        lastWake = System.currentTimeMillis()
        lastAsk = 0
        runCatching { activity.startActivity(startIntent(activity)) }.onFailure {
            Logs.w(TAG, "could not open wzsabre", it)
            openPlugin(activity)
        }
    }

    /** Called by a screen that's in front when the plugin isn't answering */
    fun autoWake(activity: Activity) {
        if (status != Status.NO_REPLY || System.currentTimeMillis() - lastWake < 4 * 60_000L) return
        wake(activity)
    }

    /** From a background service */
    fun wakeFromBackground(ctx: Context): Boolean {
        if (!Settings.canDrawOverlays(ctx) || System.currentTimeMillis() - lastWake < 10 * 60_000L) return false
        lastWake = System.currentTimeMillis()
        lastAsk = 0
        return runCatching {
            ctx.startActivity(startIntent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.isSuccess
    }

    fun openPlugin(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(Sabre.PLUGIN_PACKAGE)
        if (i != null) ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Asks the plugin for every alert within [radiusM] of a point */
    fun fetch(ctx: Context, lat: Double, lon: Double, radiusM: Double, forCollector: Boolean = false, done: (Answer) -> Unit) {
        if (!connect(ctx, forCollector)) { done(Answer(emptyList(), status.text, false)); return }
        val id = "ra-${++seq}-${System.currentTimeMillis() % 100000}"
        pending[id] = Pending(id, done)
        send(ctx.applicationContext, actions.request, Sabre.fetchRequest(id, lat, lon, radiusM, RESPONSE))
        main.postDelayed({ timeout(id) }, REPLY_TIMEOUT_MS)
    }

    /** Live alerts around a point, kept in [alerts] */
    fun request(ctx: Context, lat: Double, lon: Double, radiusM: Double, minIntervalMs: Long = 60_000L, force: Boolean = false) {
        if (!Prefs.crowd(ctx) || liveBusy) return
        val now = System.currentTimeMillis()
        if (!force) {
            if (now - lastAsk < 5_000L) return
            val moved = if (lastLat.isNaN()) Double.MAX_VALUE else Geo.distance(lastLat, lastLon, lat, lon)
            val sameArea = moved < lastRadius * 0.4 && radiusM < lastRadius * 1.3
            if (now - lastAsk < minIntervalMs && sameArea) return
        }
        lastAsk = now; lastLat = lat; lastLon = lon; lastRadius = radiusM
        liveBusy = true
        fetch(ctx, lat, lon, radiusM) { a ->
            liveBusy = false
            if (a.timedOut) { lastAsk = 0; return@fetch }
            if (a.error != null) return@fetch
            val t = System.currentTimeMillis()
            val ids = a.alerts.mapTo(HashSet()) { it.id }
            known.entries.removeAll { (id, v) ->
                (id !in ids && Geo.distance(lat, lon, v.first.lat, v.first.lon) <= radiusM * 0.95) || t - v.second > KEEP_MS
            }
            for (x in a.alerts) known[x.id] = x to t
            alerts = known.values.map { it.first }
            changed()
        }
    }

    private fun timeout(id: String) {
        val p = pending[id] ?: return
        if (p.batches.isNotEmpty()) { finish(p); return }
        pending.remove(id)
        if (System.currentTimeMillis() - lastReply > 3 * 60_000L && status != Status.NO_REPLY) {
            status = Status.NO_REPLY
            changed()
        }
        p.done(Answer(emptyList(), null, true))
    }

    private fun onBatch(b: Sabre.Batch) {
        val p = pending[b.requestId] ?: return
        lastReply = System.currentTimeMillis()
        if (b.error != null) {
            pending.remove(p.id)
            status = Status.ERROR; errorText = b.error
            changed()
            p.done(Answer(emptyList(), b.error, false))
            return
        }
        p.expected = b.count.coerceAtLeast(1)
        p.batches[b.index] = b.alerts
        if (p.batches.size >= p.expected) finish(p)
    }

    private fun finish(p: Pending) {
        pending.remove(p.id)
        val got = p.batches.values.flatten()
        if (status != Status.LIVE || errorText != null) { status = Status.LIVE; errorText = null; changed() }
        app?.let { HeatDb.get(it).recordAsync(got) }
        p.done(Answer(got, null, false))
    }

    /** Clears the live alerts and */
    fun stop(ctx: Context) {
        val a = ctx.applicationContext
        if (!HeatService.running && status != Status.OFF && status != Status.NOT_INSTALLED && isInstalled(a)) {
            send(a, actions.shutdown, "{}")
            status = Status.OFF
        }
        known.clear(); alerts = emptyList()
        lastLat = Double.NaN; lastAsk = 0
        changed()
    }

    /** After the live-alerts switch changes in Settings */
    fun settingsChanged(ctx: Context) {
        if (!Prefs.crowd(ctx)) stop(ctx) else connect(ctx)
    }

    private fun send(ctx: Context, action: String, json: String) {
        runCatching {
            ctx.sendBroadcast(Intent(action).setPackage(Sabre.PLUGIN_PACKAGE).putExtra("data", json).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
        }.onFailure { Logs.w(TAG, "send $action failed", it) }
    }
}

/** wzsabre opens this once its service is running */
class SabreReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** True when version [a] is higher than [b] ("2.10" is newer than "2.9") */
fun versionNewer(a: String, b: String): Boolean {
    val x = a.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toLong() }
    val y = b.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toLong() }
    for (i in 0 until maxOf(x.size, y.size)) {
        val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
        if (p != q) return p > q
    }
    return false
}
