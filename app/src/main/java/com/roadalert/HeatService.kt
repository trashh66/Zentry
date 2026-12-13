package com.roadalert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.Executors

/** Builds the heat map in the background */
class HeatService : Service() {

    companion object {
        private const val ACTION_STOP = "com.roadalert.HEAT_STOP"
        private const val CHANNEL = "heat"
        private const val NOTIF_ID = 2

        @Volatile var running = false
            private set
        @Volatile var progress = ""
            private set

        fun start(ctx: Context) {
            Prefs.set(ctx, "heatCollect", true)
            ctx.startForegroundService(Intent(ctx, HeatService::class.java))
        }

        fun stop(ctx: Context) {
            Prefs.set(ctx, "heatCollect", false)
            ctx.startService(Intent(ctx, HeatService::class.java).setAction(ACTION_STOP))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var wake: PowerManager.WakeLock? = null
    private lateinit var plan: SweepPlan
    private var cells: List<SweepCell> = emptyList()
    private var idx = 0
    private var misses = 0
    private var waiting = false
    private var stats: HeatDb.Stats? = null
    private var steps = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Heat map", NotificationManager.IMPORTANCE_MIN))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_STICKY
        val n = notification("Starting…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIF_ID, n)
        running = true
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RoadAlert:heat").apply { setReferenceCounted(false); acquire() }
        plan = SweepPlan(Prefs.sweepSplit(this), Maps.sweepArea(this) ?: Nsw)
        cells = plan.cells()
        if (cells.isEmpty()) { running = false; stopSelf(); return START_NOT_STICKY }
        idx = Prefs.sweepIdx(this).coerceIn(0, cells.size - 1)
        WzSabre.connect(this, forCollector = true)
        refreshStats()
        handler.postDelayed(::step, 2000)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        progress = ""
        handler.removeCallbacksAndMessages(null)
        wake?.release(); wake = null
        if (!DriveService.state.running && !MapActivity.isOpen) WzSabre.stop(this)
        io.shutdown()
        super.onDestroy()
    }

    private fun charging(): Boolean {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
        return i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    private fun step() {
        if (!running) return
        if (Prefs.heatChargingOnly(this) && !charging()) {
            show("Paused until the phone is charging")
            handler.postDelayed(::step, 60_000L); return
        }
        if (!WzSabre.isInstalled(this)) {
            show("Install wzsabre to collect alerts")
            handler.postDelayed(::step, 60_000L); return
        }
        val cell = cells[idx]
        waiting = true
        WzSabre.fetch(this, cell.lat, cell.lon, cell.radiusM, forCollector = true) { a -> done(cell, a) }
    }

    private fun done(cell: SweepCell, a: WzSabre.Answer) {
        waiting = false
        if (!running) return
        val interval = Prefs.heatInterval(this) * 1000L
        if (a.timedOut || a.error != null) {
            misses++
            if (misses >= 2) {
                val started = WzSabre.wakeFromBackground(this)
                show(if (a.error != null) "wzsabre: ${a.error}" else if (started) "Starting wzsabre…" else "wzsabre isn't answering. Tap Start wzsabre")
            }
            handler.postDelayed(::step, if (misses >= 2) 60_000L else interval)
            return
        }
        misses = 0
        if (plan.report(cell, a.alerts.size)) {
            Prefs.set(this, "sweepSplit", plan.split)
            val next = cells.getOrNull(idx + 1)
            cells = plan.cells()
            idx = (next?.let { n -> cells.indexOf(n) } ?: cells.size) - 1
        }
        idx++
        if (idx >= cells.size) {
            idx = 0
            Prefs.set(this, "sweepRounds", Prefs.sweepRounds(this) + 1)
            Prefs.set(this, "sweepRoundAt", System.currentTimeMillis())
        }
        Prefs.set(this, "sweepIdx", idx)
        if (++steps % 4 == 1) refreshStats()
        show(null)
        handler.postDelayed(::step, interval)
    }

    private fun refreshStats() {
        io.execute {
            val s = runCatching { HeatDb.get(this).stats() }.getOrNull()
            handler.post { stats = s; if (running && !waiting) show(null) }
        }
    }

    private fun show(problem: String?) {
        val round = Prefs.sweepRounds(this) + 1
        progress = problem ?: "Round $round · area ${idx + 1} of ${cells.size}"
        val s = stats
        val saved = s?.let {
            val police = (it.byKind[CrowdKind.POLICE.name] ?: 0) + (it.byKind[CrowdKind.MOBILE_CAMERA.name] ?: 0)
            "${"%,d".format(it.total)} alerts saved (${"%,d".format(police)} police) · +${"%,d".format(it.last24h)} today"
        } ?: ""
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(listOf(progress, saved).filter { it.isNotEmpty() }.joinToString("\n"), problem != null))
    }

    private fun notification(text: String, problem: Boolean = false): Notification {
        val open = PendingIntent.getActivity(this, 10, Intent(this, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 11, Intent(this, HeatService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mapmode)
            .setContentTitle("Building the heat map")
            .setContentText(text.substringBefore('\n'))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
        if (problem) {
            val start = Intent().apply {
                component = ComponentName(Sabre.PLUGIN_PACKAGE, "${Sabre.PLUGIN_PACKAGE}.AltStartupActivity")
                putExtra("callback_app", packageName)
                putExtra("callback_component", SabreReturnActivity::class.java.name)
            }
            b.addAction(Notification.Action.Builder(null, "Start wzsabre", PendingIntent.getActivity(this, 12, start, PendingIntent.FLAG_IMMUTABLE)).build())
        }
        return b.build()
    }
}

/** Restarts the heat-map collector after the phone restarts, if it was on */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        if (Prefs.heatCollect(c) && Prefs.heatOnBoot(c)) runCatching { c.startForegroundService(Intent(c, HeatService::class.java)) }
    }
}
