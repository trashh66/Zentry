package com.roadalert

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.Rating
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import android.media.audiofx.Visualizer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Android only lets an app see what's playing */
class MusicListener : NotificationListenerService()

/** The song playing now, from the player's own "now playing" information */
class NowPlaying(
    val title: String, val artist: String, val album: String, val art: Bitmap?,
    val playing: Boolean, private val positionMs: Long, private val positionAt: Long, private val speed: Float,
    val durationMs: Long, val packageName: String,
) {
    /** Where in the song it is now */
    fun positionNow(): Long {
        val p = if (playing) positionMs + ((SystemClock.elapsedRealtime() - positionAt) * speed).toLong() else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else max(0, p)
    }
}

/** Music on the map: what's playing and its controls */
object Music {
    @Volatile var now: NowPlaying? = null
        private set
    @Volatile var lastPlayingAt = 0L
        private set
    @Volatile var bluetooth = false
        private set
    @Volatile var voiceSpeaking = false

    private const val STORE = "music"
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var app: Context? = null
    private var msm: MediaSessionManager? = null
    private var controller: MediaController? = null

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = main.post { listeners.forEach { it() } }

    /** Has the user turned on notification access for Zentry */
    fun hasAccess(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return list.split(':').any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }

    /** The Android page where notification access is turned on */
    fun accessSettings() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Starts following the players, if music is turned on and allowed */
    fun start(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        if (!Prefs.musicOn(c) || !hasAccess(c)) return
        if (lastPlayingAt == 0L) lastPlayingAt = c.getSharedPreferences(STORE, Context.MODE_PRIVATE).getLong("lastPlayingAt", 0L)
            .takeIf { it <= SystemClock.elapsedRealtime() } ?: 0L
        msm?.let { reattach(c, it); return }
        val m = c.getSystemService(MediaSessionManager::class.java) ?: return
        val comp = ComponentName(c, MusicListener::class.java)
        runCatching {
            m.addOnActiveSessionsChangedListener(sessionsChanged, comp, main)
            msm = m
            pick(m.getActiveSessions(comp))
        }.onFailure { Logs.w("Music", "couldn't follow the music players", it); msm = null }
        val am = c.getSystemService(AudioManager::class.java)
        am?.registerAudioDeviceCallback(devices, main)
        checkBluetooth()
    }

    /** Already following: register the session listener and the player's callback again */
    private fun reattach(c: Context, m: MediaSessionManager) {
        val comp = ComponentName(c, MusicListener::class.java)
        runCatching {
            m.removeOnActiveSessionsChangedListener(sessionsChanged)
            m.addOnActiveSessionsChangedListener(sessionsChanged, comp, main)
            pick(m.getActiveSessions(comp), fresh = true)
        }.onFailure {
            Logs.w("Music", "couldn't follow the music players again", it)
            runCatching { m.removeOnActiveSessionsChangedListener(sessionsChanged) }
            msm = null
            controller?.unregisterCallback(callback); controller = null
            app?.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(devices)
            update()
        }
    }

    /** Stops following the players (music turned off) */
    fun stop() {
        runCatching { msm?.removeOnActiveSessionsChangedListener(sessionsChanged) }
        msm = null
        controller?.unregisterCallback(callback); controller = null
        app?.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(devices)
        now = null
        changed()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list ?: emptyList()) }

    /** Follows the player that's playing */
    private fun pick(list: List<MediaController>, fresh: Boolean = false) {
        val pkg = app?.packageName
        val others = list.filter { it.packageName != pkg }
        val playing = others.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val keep = controller?.let { c -> others.firstOrNull { it.sessionToken == c.sessionToken } }
        val chosen = playing ?: keep ?: others.firstOrNull()
        if (fresh || chosen?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = chosen
            chosen?.registerCallback(callback, main)
        }
        update()
    }

    private val callback = object : MediaController.Callback() {
        /** When this player stops, another one may have started */
        override fun onPlaybackStateChanged(state: PlaybackState?) { if (state?.state != PlaybackState.STATE_PLAYING) repick() else update() }
        override fun onExtrasChanged(extras: android.os.Bundle?) = update()
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onSessionDestroyed() { controller?.unregisterCallback(this); controller = null; repick() }
    }

    private fun repick() {
        val m = msm; val a = app
        if (m == null || a == null) { update(); return }
        runCatching { pick(m.getActiveSessions(ComponentName(a, MusicListener::class.java))) }.onFailure { update() }
    }

    private fun update() {
        val c = controller
        val md = c?.metadata
        val st = c?.playbackState
        val title = md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_TITLE)
        now = if (c == null || md == null || title.isNullOrBlank()) null else {
            val playing = st?.state == PlaybackState.STATE_PLAYING || st?.state == PlaybackState.STATE_BUFFERING
            if (playing) {
                lastPlayingAt = SystemClock.elapsedRealtime()
                app?.getSharedPreferences(STORE, Context.MODE_PRIVATE)?.edit()?.putLong("lastPlayingAt", lastPlayingAt)?.apply()
            }
            NowPlaying(
                title = title,
                artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "",
                album = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "",
                art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
                playing = playing,
                positionMs = st?.position ?: 0, positionAt = st?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
                speed = st?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
                durationMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION),
                packageName = c.packageName,
            )
        }
        logActions(st)
        like = if (now == null) null else findLike(c, md, st)
        shuffle = if (now == null) null else findMode(st, "shuffle")
        repeat = if (now == null) null else findMode(st, "repeat")
        Spectrum.playingChanged(now?.playing == true)
        changed()
    }

    /** Show the pill: something is loaded, and it played in the last 10 minutes */
    fun showPill(): Boolean {
        val n = now ?: return false
        return n.playing || SystemClock.elapsedRealtime() - lastPlayingAt < 10 * 60_000L
    }

    /** The player's own "add to liked songs" button, if it offers one to other apps */
    class Like(val action: PlaybackState.CustomAction?, val liked: Boolean)

    @Volatile var like: Like? = null
        private set

    private val LIKE_WORDS = Regex("like|save|favou?rite|heart|collection|add to|thumb", RegexOption.IGNORE_CASE)
    private val DONE_WORDS = Regex("remove|unlike|unsave|saved|liked|added|in your|delete", RegexOption.IGNORE_CASE)

    private fun findLike(c: MediaController?, md: MediaMetadata?, st: PlaybackState?): Like? {
        st?.customActions?.firstOrNull { LIKE_WORDS.containsMatchIn("${it.name} ${it.action}") }?.let {
            return Like(it, DONE_WORDS.containsMatchIn("${it.name} ${it.action}"))
        }
        if (c != null && c.ratingType == Rating.RATING_HEART) {
            val r = md?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
            return Like(null, r?.hasHeart() == true)
        }
        return null
    }

    /** Shuffle and repeat, the same way */
    class Mode(val action: PlaybackState.CustomAction, val state: Int) {
        val on get() = state > 0
        val one get() = state == 2
    }

    @Volatile var shuffle: Mode? = null
        private set
    @Volatile var repeat: Mode? = null
        private set
    private var repeatHasOne = false

    private fun findMode(st: PlaybackState?, word: String): Mode? {
        val a = st?.customActions?.firstOrNull { "${it.name} ${it.action}".contains(word, ignoreCase = true) } ?: return null
        val (state, sawOne) = parseMode(a.action, a.name.toString(), word, repeatHasOne)
        if (sawOne) repeatHasOne = true
        return Mode(a, state)
    }

    fun toggleShuffle(): Boolean {
        val m = shuffle ?: return false
        controller?.transportControls?.sendCustomAction(m.action, null)
        shuffle = Mode(m.action, 1 - m.state)
        return true
    }

    /** Cycles no repeat, repeat the playlist, repeat this song */
    fun toggleRepeat(): Boolean {
        val m = repeat ?: return false
        controller?.transportControls?.sendCustomAction(m.action, null)
        repeat = Mode(m.action, (m.state + 1) % (if (repeatHasOne) 3 else 2))
        return true
    }

    /** What the player offers, as text for a dialog */
    fun diagnostics(): String {
        val c = controller ?: return "Nothing is playing (no player found)."
        val st = c.playbackState
        val sb = StringBuilder()
        sb.append("Player: ${c.packageName}\n")
        sb.append("State: ${st?.state}   actions: 0x${java.lang.Long.toHexString(st?.actions ?: 0)}\n")
        sb.append("Rating type: ${c.ratingType}\n\n")
        val list = st?.customActions.orEmpty()
        if (list.isEmpty()) sb.append("No custom actions.\n") else {
            sb.append("Custom actions:\n")
            for (a in list) sb.append("  ${a.action}  |  ${a.name}\n")
        }
        sb.append("\nSeen as:\n")
        sb.append("  shuffle: ${shuffle?.let { "state ${it.state} via ${it.action.action}" } ?: "none"}\n")
        sb.append("  repeat: ${repeat?.let { "state ${it.state} via ${it.action.action}" } ?: "none"}\n")
        sb.append("  ${Spectrum.summary()}\n")
        sb.append("  like: ${like?.let { (if (it.liked) "saved" else "not saved") + (if (it.action != null) " via ${it.action.action}" else " via rating") } ?: "none"}")
        return sb.toString()
    }

    private var lastActionIds = ""

    /** Writes the player's controls to the log whenever they change */
    private fun logActions(st: PlaybackState?) {
        val ids = st?.customActions.orEmpty().joinToString(", ") { "${it.action}/${it.name}" }
        if (ids != lastActionIds) { lastActionIds = ids; Logs.i("Music", "player controls: ${ids.ifEmpty { "none" }}") }
    }

    /** Taps the like button */
    fun toggleLike(): Boolean {
        val l = like ?: return false
        val t = controller?.transportControls ?: return false
        if (l.action != null) t.sendCustomAction(l.action, null) else t.setRating(Rating.newHeartRating(!l.liked))
        return true
    }

    fun playPause() { val n = now ?: return; controller?.transportControls?.let { if (n.playing) it.pause() else it.play() } }
    fun next() { controller?.transportControls?.skipToNext() }
    fun previous() { controller?.transportControls?.skipToPrevious() }
    fun seekTo(ms: Long) { controller?.transportControls?.seekTo(ms) }

    /** Opens the player app (its own "now playing" screen when it offers one) */
    fun open(ctx: Context) {
        val c = controller ?: return
        val sent = runCatching { c.sessionActivity?.send(); c.sessionActivity != null }.getOrDefault(false)
        if (!sent) ctx.packageManager.getLaunchIntentForPackage(c.packageName)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = checkBluetooth()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = checkBluetooth()
    }

    private fun checkBluetooth() {
        val am = app?.getSystemService(AudioManager::class.java) ?: return
        val bt = mutableSetOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= 31) { bt += AudioDeviceInfo.TYPE_BLE_HEADSET; bt += AudioDeviceInfo.TYPE_BLE_SPEAKER }
        bluetooth = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in bt } }.getOrDefault(false)
    }

    /** How far behind the bars should run */
    fun barsDelayMs(ctx: Context): Long = if (bluetooth) Prefs.barsDelayMs(ctx).toLong() else 0L
}

/** The music's levels for the equaliser bars, read from what the phone is playing */
object Spectrum {
    private var vis: Visualizer? = null
    private var wanted = false
    private val analyzer = BandAnalyzer()
    private val queue = LevelQueue()
    @Volatile private var lastSound = 0L
    private var app: Context? = null
    private val sessions = HashMap<String, Int>()
    private var rx: BroadcastReceiver? = null
    private var preferGlobal = false
    private var startedAt = 0L
    private var lastSwitch = 0L
    @Volatile private var heardThisSource = false
    @Volatile var status = "not started"
        private set
    @Volatile private var peakDb = -200.0

    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun summary(): String = "bars: $status; sessions announced: ${if (sessions.isEmpty()) "none" else sessions.entries.joinToString { "${it.key}=${it.value}" }}; loudest seen: ${if (peakDb < -100) "nothing" else "%.0f dB".format(peakDb)}"

    /** The bars are on screen: listen while music is playing */
    fun start(ctx: Context) {
        app = ctx.applicationContext; wanted = true
        listenForSessions(ctx.applicationContext)
        playingChanged(Music.now?.playing == true)
    }

    /** No bars on screen (app in the background): stop listening */
    fun stop() { wanted = false; release(); status = "stopped" }

    private fun listenForSessions(c: Context) {
        if (rx != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                val pkg = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: return
                val id = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
                if (i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION && id > 0) sessions[pkg] = id else sessions.remove(pkg)
                Logs.i("Music", "$pkg ${if (id > 0 && i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) "opened" else "closed"} audio session $id")
                if (pkg == Music.now?.packageName && wanted) { release(); playingChanged(Music.now?.playing == true) }
            }
        }
        val f = IntentFilter().apply { addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION); addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION) }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else c.registerReceiver(r, f)
            rx = r
        }
    }

    fun playingChanged(playing: Boolean) {
        val c = app
        if (!wanted || !playing || c == null || !Prefs.musicOn(c) || Prefs.musicBars(c) != "real") { if (!playing) release(); return }
        if (!allowed(c)) { status = "no permission (RECORD_AUDIO)"; return }
        if (vis != null) return
        val session = if (preferGlobal) 0 else (sessions[Music.now?.packageName] ?: 0)
        startedAt = SystemClock.uptimeMillis()
        runCatching {
            vis = Visualizer(session).apply {
                enabled = false
                captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, rate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) { if (fft != null) take(fft, rate / 1000.0) }
                }, Visualizer.getMaxCaptureRate(), false, true)
                enabled = true
            }
            status = if (session == 0) "listening to the whole phone output" else "listening to the player's own audio (session $session)"
        }.onFailure {
            status = "couldn't listen (${it.javaClass.simpleName}: ${it.message})"
            Logs.w("Music", "can't read the sound for the bars (session $session); using gentle bars", it); release()
            if (session != 0) { preferGlobal = true; playingChanged(playing) }
        }
    }

    private fun release() { runCatching { vis?.enabled = false; vis?.release() }; vis = null }

    private fun take(fft: ByteArray, sampleRateHz: Double) {
        if (Music.voiceSpeaking) return
        val now = SystemClock.uptimeMillis()
        val lv = analyzer.bands(fft, sampleRateHz)
        if (analyzer.heard) { lastSound = now; heardThisSource = true }
        peakDb = max(peakDb, analyzer.loudestDb)
        queue.push(now, lv)
    }

    /** The levels to draw now */
    fun levels(delayMs: Long): FloatArray? {
        val now = SystemClock.uptimeMillis()
        if (vis == null || now - lastSound > 2500) {
            if (wanted && Music.now?.playing == true && now - maxOf(startedAt, lastSwitch) > 4000) {
                lastSwitch = now
                if (!heardThisSource && sessions.containsKey(Music.now?.packageName)) { preferGlobal = !preferGlobal; heardThisSource = false }
                Handler(Looper.getMainLooper()).post { release(); playingChanged(true) }
            }
            return null
        }
        return queue.at(now - delayMs)
    }
}

/** Turns one FFT from the Visualizer into [count] bar heights */
class BandAnalyzer(val count: Int = 16, private val lowHz: Double = 35.0, private val highHz: Double = 12_000.0) {
    private val edges = DoubleArray(count + 1) { lowHz * (highHz / lowHz).pow(it / count.toDouble()) }
    private var peakDb = FLOOR_DB
    private val avg = DoubleArray(count)
    var heard = false
        private set
    var loudestDb = -200.0
        private set

    fun bands(fft: ByteArray, sampleRateHz: Double): FloatArray {
        val n = fft.size
        val out = FloatArray(count)
        if (n < 8 || sampleRateHz <= 0) return out
        val binHz = sampleRateHz / n
        val lastBin = n / 2 - 1
        val db = DoubleArray(count)
        var loudest = -200.0
        for (b in 0 until count) {
            val k0 = Math.round(edges[b] / binHz).toInt().coerceIn(1, lastBin)
            val k1 = (floor(edges[b + 1] / binHz).toInt()).coerceIn(k0, lastBin)
            var e = 0.0
            for (k in k0..k1) { val m = hypot(fft[2 * k].toDouble(), fft[2 * k + 1].toDouble()); e = max(e, m) }
            db[b] = 20 * log10(e + 1e-3) + tilt(b)
            loudest = max(loudest, db[b])
        }
        heard = loudest > SILENT_DB
        loudestDb = loudest
        val bottom = peakDb - RANGE_DB
        peakDb = if (loudest > peakDb) peakDb + (loudest - peakDb) * ATTACK else max(FLOOR_DB, peakDb - FALL_DB)
        for (b in 0 until count) {
            val level = ((db[b] - bottom) / RANGE_DB * HEADROOM).coerceIn(0.0, 1.0)
            val hit = (level - avg[b]).coerceAtLeast(0.0)
            avg[b] += (level - avg[b]) * AVG_RATE
            val punch = if (b < count / 4) PUNCH else PUNCH * 0.4
            out[b] = (level * 0.85 + hit * punch).toFloat().coerceIn(0f, 1f)
        }
        return out
    }

    /** Lifts the bass a little and the top a little less */
    private fun tilt(b: Int): Double = when {
        b < count / 4 -> 4.0
        b < count / 2 -> 1.5
        else -> 0.0
    }

    private companion object {
        const val RANGE_DB = 30.0
        const val FLOOR_DB = 18.0
        const val FALL_DB = 0.3
        const val SILENT_DB = 6.0
        const val PUNCH = 1.6
        const val AVG_RATE = 0.12
        const val HEADROOM = 0.8
        const val ATTACK = 0.35
    }
}

/** A short history of bar levels with the time each was read */
class LevelQueue(private val keepMs: Long = 800) {
    private val times = ArrayDeque<Long>()
    private val values = ArrayDeque<FloatArray>()

    @Synchronized fun push(t: Long, v: FloatArray) {
        times.addLast(t); values.addLast(v)
        while (times.size > 1 && times.first() < t - keepMs) { times.removeFirst(); values.removeFirst() }
    }

    /** The newest levels read at or before [t]; null if there are none that old yet */
    @Synchronized fun at(t: Long): FloatArray? {
        for (i in times.indices.reversed()) if (times[i] <= t) return values[i]
        return null
    }
}

/** What state a shuffle or repeat control says the player is in */
fun parseMode(action: String, name: String, word: String, repeatHasOne: Boolean): Pair<Int, Boolean> {
    val id = action.uppercase()
    Regex("(ALL|ONE)_(ON|OFF)").find(id)?.let { m ->
        val state = when ("${m.groupValues[1]}_${m.groupValues[2]}") { "ALL_ON" -> 0; "ONE_ON" -> 1; "ALL_OFF" -> 1; else -> 2 }
        return state to (m.groupValues[1] == "ONE")
    }
    if (word == "shuffle" && Regex("_(ON|OFF)$").containsMatchIn(id)) return (if (id.endsWith("_OFF")) 1 else 0) to false
    val t = "$id $name".lowercase()
    val off = Regex("\\boff\\b|disable|_off").containsMatchIn(t)
    val on = Regex("\\bon\\b|enable|_on").containsMatchIn(t)
    val one = Regex("\\bone\\b|_one|single").containsMatchIn(t)
    val state = when {
        word != "repeat" -> if (off) 1 else 0
        one && on -> 1
        off -> if (repeatHasOne || one) 2 else 1
        else -> 0
    }
    return state to (word == "repeat" && one)
}
