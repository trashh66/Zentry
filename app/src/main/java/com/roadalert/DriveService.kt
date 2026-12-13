package com.roadalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.abs

/** Snapshot of the drive for the screens to show */
data class DriveState(
    val running: Boolean = false,
    val fix: Fix? = null,
    val accuracyM: Float = 0f,
    val gpsOk: Boolean = false,
    val result: EngineResult? = null,
    val camerasLoaded: Int = 0,
)

/** Runs while you drive (also with the screen off or another app open) */
class DriveService : Service(), LocationListener {

    companion object {
        const val ACTION_STOP = "com.roadalert.STOP"
        const val ACTION_REPORT_POLICE = "com.roadalert.REPORT_POLICE"
        private const val CHANNEL = "drive"
        private const val NOTIF_ID = 1

        @Volatile var state = DriveState()
            private set
        var listener: (() -> Unit)? = null
        private var instance: DriveService? = null

        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, DriveService::class.java)) }
                .onFailure { Logs.e("Drive", "couldn't start the alert service", it) }
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, DriveService::class.java).setAction(ACTION_STOP))
        }

        /** Saves a report at your current position */
        fun report(ctx: Context, type: ReportType): Long? {
            val f = state.fix ?: return null
            val heading = state.result?.heading ?: Double.NaN
            val id = ReportDb.get(ctx).add(type, f.lat, f.lon, heading)
            instance?.beep(ToneGenerator.TONE_PROP_ACK)
            return id
        }

        fun refreshOverlay() { instance?.syncOverlay() }

        /** A short spoken notice (not a guidance line): spoken unless Zoe is silent */
        fun notice(text: String) {
            val s = instance ?: return
            if (Prefs.voice(s)) s.speak(text)
        }

        /** Changes what Zoe says */
        fun setVoiceMode(ctx: Context, mode: String) {
            val before = Prefs.voiceMode(ctx)
            Prefs.setVoiceMode(ctx, mode)
            if (mode == "silent" || (mode == "alerts" && before == "full")) instance?.hush()
        }

        /** Speaks a guidance sentence (if voice and guidance voice are on) */
        fun say(text: String) {
            val s = instance ?: return
            if (Prefs.voice(s) && Prefs.guidanceVoice(s)) s.speak(text)
        }

        /** Speaks a line even when the alert service isn't running */
        fun say(ctx: Context, text: String) {
            if (instance != null) { say(text); return }
            if (!Prefs.voice(ctx) || !Prefs.guidanceVoice(ctx)) return
            if (Prefs.voiceName(ctx) == "alba") Alba.preview(ctx.applicationContext, text) {}
        }

        /** Settings changed: work out the alerts again from the last position right away */
        fun settingsChanged() {
            val s = instance ?: return
            s.syncOverlay()
            s.lastLoc?.let { s.onLocationChanged(Location(it)) }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val engine = AlertEngine()
    private lateinit var lm: LocationManager
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var tone: ToneGenerator? = null
    private var lastBeep = 0L
    private var lastFixAt = 0L
    private var lastNotifText = ""
    private var overlay: AlertOverlay? = null
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Driving", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_REPORT_POLICE -> {
                val ok = report(this, ReportType.POLICE) != null
                Toast.makeText(this, if (ok) "Police reported here" else "No GPS fix yet", Toast.LENGTH_SHORT).show()
                return START_STICKY
            }
        }
        if (state.running) return START_STICKY

        val n = notification("Starting GPS…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(NOTIF_ID, n)

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Location permission is needed", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        engine.reset()
        startedAt = System.currentTimeMillis()
        WzSabre.connect(this)
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        runCatching {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, this, Looper.getMainLooper())
        }.onFailure { Logs.w("Drive", "network location not available", it) }
        CameraDb.loadAsync(this) { handler.post { publish(state.copy(camerasLoaded = CameraDb.store?.size ?: 0)) } }
        if (Prefs.voiceName(this) == "alba") Alba.warmUp(this)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            tts?.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { releaseFocus() }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { releaseFocus() }
            })
        }
        tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
        publish(DriveState(running = true, camerasLoaded = CameraDb.store?.size ?: 0))
        syncOverlay()
        handler.postDelayed(gpsWatchdog, 3000)
        return START_STICKY
    }

    override fun onDestroy() {
        lm.removeUpdates(this)
        handler.removeCallbacksAndMessages(null)
        tts?.shutdown(); tts = null
        tone?.release(); tone = null
        overlay?.remove(); overlay = null
        if (!MapActivity.isOpen) WzSabre.stop(this)
        instance = null
        publish(DriveState(running = false))
        super.onDestroy()
    }

    private val gpsWatchdog = object : Runnable {
        override fun run() {
            val ok = System.currentTimeMillis() - lastFixAt < 10_000
            if (ok != state.gpsOk) publish(state.copy(gpsOk = ok))
            if (!ok) updateNotification("Waiting for GPS…")
            handler.postDelayed(this, 3000)
        }
    }

    private var lastLoc: Location? = null
    private var startedAt = 0L

    private var lastGpsAt = 0L
    private var noGpsLogged = false

    override fun onLocationChanged(loc: Location) {
        val now = System.currentTimeMillis()
        if (loc.provider != LocationManager.GPS_PROVIDER) {
            if (now - lastGpsAt < 10_000) return
            lastLoc = loc
            val rough = Fix(loc.latitude, loc.longitude, Double.NaN, Double.NaN, now)
            if (!noGpsLogged && now - startedAt > 30_000) {
                noGpsLogged = true
                Logs.w("Drive", "no GPS fix for ${(now - maxOf(lastGpsAt, startedAt)) / 1000} s; showing the Wi-Fi/mobile location (±${loc.accuracy.toInt()} m)")
            }
            publish(state.copy(fix = rough, accuracyM = loc.accuracy, gpsOk = false))
            return
        }
        if (noGpsLogged) { noGpsLogged = false; Logs.i("Drive", "GPS fix back") }
        lastGpsAt = now
        lastLoc = loc
        lastFixAt = now
        val fix = Fix(
            loc.latitude, loc.longitude,
            if (loc.hasSpeed()) loc.speed.toDouble() else Double.NaN,
            if (loc.hasBearing()) loc.bearing.toDouble() else Double.NaN,
            lastFixAt,
        )
        engine.config = Prefs.engineConfig(this)
        val reports = if (Prefs.reportAlerts(this)) ReportDb.get(this).recent(Prefs.reportDays(this)) else emptyList()
        val speedMps = if (fix.speedMps.isNaN()) 0.0 else fix.speedMps
        if (Prefs.crowd(this)) {
            WzSabre.request(this, fix.lat, fix.lon, (speedMps * 360).coerceIn(6000.0, 15000.0), 60_000L)
            WzSabre.announceOutage(this)
            if (WzSabre.status == WzSabre.Status.NO_REPLY) WzSabre.wakeFromBackground(this)
        }
        val roadLimit = runCatching { RoadLimits.at(this, fix.lat, fix.lon, state.result?.heading ?: fix.bearing) }.getOrNull()
        val r = engine.update(fix, CameraDb.store, reports, if (Prefs.crowd(this)) WzSabre.alerts else emptyList(), roadLimit)

        val voiceOk = Prefs.voice(this) && r.speedMps * 3.6 >= Prefs.muteBelowKmh(this)
        r.newAlerts.firstOrNull()?.let { h ->
            beep(if (h.isReport) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP)
            if (voiceOk) speak(spoken(h, r))
        }
        if (Trip.active && !Trip.arrived) Traffic.refreshAsync(this)
        if (Trip.active && !Trip.arrived) Trip.onFix(this, fix, r.speedMps, r.heading) { words -> if (r.newAlerts.isEmpty()) speak(words) }
        if (r.overspeed && Prefs.overspeedBeep(this) && lastFixAt - lastBeep > 2500) {
            lastBeep = lastFixAt
            beep(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD)
        }

        val top = r.ahead.firstOrNull()
        val trip = Trip.now
        updateNotification(
            if (trip?.next != null && top == null) "${trip.next.text} in ${turnDistance(trip.nextM)}"
            else if (top == null) "No alerts ahead · ${Units.speed(this, r.speedMps)} ${Units.speedUnit(this)}"
            else "${top.title} in ${Units.distance(this, top.distanceM)}",
        )
        publish(state.copy(fix = fix, accuracyM = loc.accuracy, gpsOk = true, result = r, camerasLoaded = CameraDb.store?.size ?: 0))
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderDisabled(provider: String) {
        Toast.makeText(this, "GPS is off. Turn on Location.", Toast.LENGTH_LONG).show()
    }
    override fun onProviderEnabled(provider: String) {}

    private fun spoken(h: Hazard, r: EngineResult): String {
        if (h.live && h.kind == "police") return Lines.police(h.distanceM, r.speedMps, Side.of(h.facing, r.heading))
        if (h.live && h.kind == "mobile_camera") return Lines.mobileCamera(h.distanceM, r.speedMps, Side.of(h.facing, r.heading))
        val limit = h.limitKmh?.let { ", limit ${Units.limit(this, it)}" } ?: ""
        return "${h.spokenTitle}, ${Units.spokenDistance(this, h.distanceM)} ahead$limit"
    }

    private fun speak(text: String) {
        val pause = Prefs.musicWhileSpeaking(this) == "pause"
        val req = AudioFocusRequest.Builder(if (pause) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build()
        if (Prefs.voiceName(this) == "alba" && Alba.ready) {
            tts?.stop()
            if (focus == null) { audio.requestAudioFocus(req); focus = req }
            Music.voiceSpeaking = true
            val n = ++sentence
            if (Alba.speak(this, text, done = { handler.post { if (sentence == n) releaseFocus() } })) return
        } else if (Prefs.voiceName(this) == "alba") Alba.warmUp(this)
        val t = tts ?: return
        if (!ttsReady) return
        ++sentence
        if (focus == null) { focus = req; audio.requestAudioFocus(req) }
        Music.voiceSpeaking = true
        t.language = Locale.getDefault()
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alert")
    }

    /** Stops whatever is being said right now */
    private fun hush() {
        Alba.stop()
        tts?.stop()
        ++sentence
        releaseFocus()
    }

    private var sentence = 0

    private fun releaseFocus() { focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null; Music.voiceSpeaking = false }

    fun beep(t: Int) { runCatching { tone?.startTone(t, 250) } }

    private fun publish(s: DriveState) {
        state = s
        overlay?.render(s)
        listener?.invoke()
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MapActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, DriveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val police = PendingIntent.getService(this, 2, Intent(this, DriveService::class.java).setAction(ACTION_REPORT_POLICE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Zentry is watching the road")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Report police", police).build())
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun updateNotification(text: String) {
        if (text == lastNotifText) return
        lastNotifText = text
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    private var overlayTheme: Theme? = null

    fun syncOverlay() {
        val want = state.running && Prefs.overlay(this) && Settings.canDrawOverlays(this)
        if (want && overlay != null && overlayTheme !== Themes.current) { overlay?.remove(); overlay = null }
        if (want && overlay == null) { overlayTheme = Themes.current; overlay = AlertOverlay(this).also { it.show(); it.render(state) } }
        if (!want) { overlay?.remove(); overlay = null }
    }
}

@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class AlertOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dp = ctx.resources.displayMetrics.density
    private val root = LinearLayout(ctx)
    private val speed = TextView(ctx)
    private val unit = TextView(ctx)
    private val alertBox = LinearLayout(ctx)
    private val alertTitle = TextView(ctx)
    private val alertDist = TextView(ctx)
    private val limit = TextView(ctx)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        val (x, y) = Prefs.overlayPos(ctx); this.x = x; this.y = y
    }
    private val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, twoColours(glassFill(238))).apply { cornerRadius = 18 * dp; setStroke((1.5f * dp).toInt(), withAlpha(Zen.cyan, 200)) }

    init {
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.background = bg
        val p = (10 * dp).toInt()
        root.setPadding(p, p / 2, p, p / 2)

        val speedCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        speed.setTextColor(Zen.text); speed.textSize = 30f; speed.typeface = android.graphics.Typeface.DEFAULT_BOLD
        unit.setTextColor(withAlpha(Zen.text, 170)); unit.textSize = 11f
        speedCol.addView(speed); speedCol.addView(unit)
        root.addView(speedCol)

        limit.apply {
            textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(Color.BLACK); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke((4 * dp).toInt(), Color.rgb(220, 38, 38)) }
            layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()).apply { marginStart = (10 * dp).toInt() }
        }
        root.addView(limit)

        alertBox.orientation = LinearLayout.VERTICAL
        alertBox.setPadding((10 * dp).toInt(), 0, 0, 0)
        alertTitle.setTextColor(Zen.text); alertTitle.textSize = 15f; alertTitle.typeface = android.graphics.Typeface.DEFAULT_BOLD
        alertTitle.maxWidth = (190 * dp).toInt(); alertTitle.maxLines = 1; alertTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        alertDist.setTextColor(Zen.cyan); alertDist.textSize = 20f; alertDist.typeface = android.graphics.Typeface.DEFAULT_BOLD
        alertBox.addView(alertTitle); alertBox.addView(alertDist)
        root.addView(alertBox)

        val police = android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.ic_police); setColorFilter(Zen.onAccent)
            val pad = (10 * dp).toInt(); setPadding(pad, pad, pad, pad)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, twoColours(Zen.dusk)).apply { cornerRadius = 12 * dp }
            layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply { marginStart = (10 * dp).toInt() }
            setOnClickListener {
                val ok = DriveService.report(ctx, ReportType.POLICE) != null
                Toast.makeText(ctx, if (ok) "Police reported here" else "No GPS fix yet", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(police)

        var sx = 0f; var sy = 0f; var px = 0; var py = 0; var moved = false
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; px = params.x; py = params.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) + abs(e.rawY - sy) > 12 * dp) moved = true
                    if (moved) {
                        params.x = (px + e.rawX - sx).toInt(); params.y = (py + e.rawY - sy).toInt()
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) Prefs.overlayPos(ctx, params.x, params.y)
                    else ctx.startActivity(Intent(ctx, MapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            true
        }
    }

    fun show() { runCatching { wm.addView(root, params) }.onFailure { Logs.w("Drive", "floating alert failed", it) } }
    fun remove() { if (root.isAttachedToWindow) runCatching { wm.removeView(root) } }

    fun render(s: DriveState) {
        val f = s.fix
        val mps = s.result?.speedMps ?: f?.speedMps?.takeIf { !it.isNaN() } ?: 0.0
        speed.text = if (f == null) "–" else Units.speed(ctx, mps).toString()
        unit.text = if (s.gpsOk) Units.speedUnit(ctx) else "no GPS"
        val top = s.result?.ahead?.firstOrNull()
        val lim = s.result?.limit?.kmh?.takeIf { it > 0 } ?: s.result?.ahead?.firstOrNull { it.limitKmh != null }?.limitKmh
        limit.visibility = if (lim != null) View.VISIBLE else View.GONE
        if (lim != null) limit.text = Units.limit(ctx, lim).toString()
        if (top == null) {
            alertBox.visibility = View.GONE
            bg.colors = twoColours(if (s.result?.overspeed == true) Themes.current.alarmFill else glassFill(238))
        } else {
            alertBox.visibility = View.VISIBLE
            alertTitle.text = top.title
            alertDist.text = Units.distance(ctx, top.distanceM)
            bg.colors = twoColours(if (s.result?.overspeed == true) Themes.current.alarmFill else glassFill(244))
        }
    }
}
