package com.roadalert

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.pow
import kotlin.math.roundToInt

/** The camera database: downloaded from the WzSabre ExCam feed and kept on the phone */
object CameraDb {
    const val FEED_URL = "https://wzsabre.rocks/cameras"
    private val USER_AGENT get() = Nav.UA

    @Volatile var store: CameraStore? = null
        private set
    @Volatile var busy = false
        private set

    private fun file(ctx: Context) = File(ctx.filesDir, "cameras.ndjson")
    fun downloaded(ctx: Context) = file(ctx).exists()

    private val loadLock = Any()
    private val updateLock = Any()

    /** Parses the saved database into memory (about half a second) */
    fun load(ctx: Context): CameraStore? = synchronized(loadLock) {
        store?.let { return it }
        val f = file(ctx)
        if (!f.exists()) return null
        runCatching { f.bufferedReader().useLines { ExCam.parse(it) } }.getOrNull()?.also { store = it }
    }

    fun loadAsync(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        Thread { load(app); done() }.start()
    }

    /** Downloads the database if the feed has a newer one (or [force]) */
    fun update(ctx: Context, force: Boolean = false): String = synchronized(updateLock) {
        busy = true
        try {
            val feed = JSONObject(get(FEED_URL).readBytes().toString(Charsets.UTF_8))
            val link = feed.getJSONObject("_link")
            val dataUrl = link.getString("dataUrl")
            val date = link.optString("date")
            Prefs.lastDbCheck(ctx, System.currentTimeMillis())
            if (!force && downloaded(ctx) && date.isNotEmpty() && date == Prefs.dbDate(ctx)) {
                return "Camera database is up to date ($date)"
            }
            val tmp = File(ctx.filesDir, "cameras.tmp")
            XZInputStream(BufferedInputStream(get(dataUrl), 1 shl 16)).use { input ->
                tmp.outputStream().buffered(1 shl 16).use { input.copyTo(it) }
            }
            val parsed = tmp.bufferedReader().useLines { ExCam.parse(it) }
            if (parsed.size < 1000) {
                tmp.delete()
                return "Download looked wrong (${parsed.size} cameras); kept the old database"
            }
            tmp.renameTo(file(ctx))
            store = parsed
            Prefs.dbDate(ctx, parsed.sourceDate.ifEmpty { date })
            return "Downloaded ${"%,d".format(parsed.size)} cameras (${parsed.sourceDate.ifEmpty { date }})"
        } finally {
            busy = false
        }
    }

    /** Checks for a new database at most once a week */
    fun updateIfStale(ctx: Context, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        if (!downloaded(app) || System.currentTimeMillis() - Prefs.lastDbCheck(app) < 7 * 86_400_000L) return
        Thread { done(runCatching { update(app) }.getOrNull()) }.start()
    }

    private fun get(url: String): java.io.InputStream {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        if (c.responseCode !in 200..299) throw java.io.IOException("Server answered ${c.responseCode} for $url")
        return c.inputStream
    }
}

/** Your own reports, stored in a small SQLite database on the phone */
class ReportDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "reports.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE reports (id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, heading REAL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX reports_time ON reports(time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Volatile private var cache: List<Report>? = null

    fun all(): List<Report> = cache ?: readableDatabase.rawQuery("SELECT id, type, lat, lon, heading, time FROM reports ORDER BY time", null).use { c ->
        val out = ArrayList<Report>(c.count)
        while (c.moveToNext()) {
            val type = runCatching { ReportType.valueOf(c.getString(1)) }.getOrNull() ?: continue
            out.add(Report(c.getLong(0), type, c.getDouble(2), c.getDouble(3), if (c.isNull(4)) Double.NaN else c.getDouble(4), c.getLong(5)))
        }
        out
    }.also { cache = it }

    /** Reports from the last [days] days */
    fun recent(days: Int): List<Report> {
        val since = System.currentTimeMillis() - days * 86_400_000L
        return all().filter { it.time >= since }
    }

    fun add(type: ReportType, lat: Double, lon: Double, heading: Double, time: Long = System.currentTimeMillis()): Long {
        val id = writableDatabase.insert("reports", null, ContentValues().apply {
            put("type", type.name); put("lat", lat); put("lon", lon)
            if (heading.isNaN()) putNull("heading") else put("heading", heading)
            put("time", time)
        })
        cache = null
        return id
    }

    fun delete(id: Long) { writableDatabase.delete("reports", "id = ?", arrayOf(id.toString())); cache = null }
    fun deleteAll() { writableDatabase.delete("reports", null, null); cache = null }

    fun csv(): String = buildString {
        append("id,type,latitude,longitude,heading,time_utc\n")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        for (r in all()) {
            append("${r.id},${r.type.name},${r.lat},${r.lon},${if (r.heading.isNaN()) "" else r.heading.roundToInt()},${fmt.format(java.util.Date(r.time))}\n")
        }
    }

    companion object {
        @Volatile private var instance: ReportDb? = null
        fun get(ctx: Context) = instance ?: synchronized(this) { instance ?: ReportDb(ctx.applicationContext).also { instance = it } }

        /** Heat weight: halves every 90 days, never below 0.15 */
        fun weight(r: Report, now: Long) = 0.5.pow((now - r.time) / (90.0 * 86_400_000)).coerceIn(0.15, 1.0)
    }
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun voice(ctx: Context) = p(ctx).getBoolean("voice", true)
    /** Which voice speaks: "alba" (built in) or "phone" (the phone's text-to-speech) */
    fun censorZoe(ctx: Context) = p(ctx).getBoolean("censorZoe", true)
    fun censorZoe(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("censorZoe", on).apply(); Lines.censored = on }

    /** Once, on the first start of a version that has these settings */
    fun firstStartChoices(ctx: Context) {
        val sp = p(ctx)
        if (sp.contains("censorZoe")) return
        val before = sp.all.isNotEmpty() || File(ctx.filesDir, "cameras.ndjson").exists() || File(ctx.filesDir, "roads").exists()
        sp.edit().putBoolean("censorZoe", !before).putBoolean("existingInstall", before || sp.getBoolean("existingInstall", false)).apply()
    }

    fun voiceName(ctx: Context) = p(ctx).getString("voiceName", "alba") ?: "alba"
    fun muteBelowKmh(ctx: Context) = p(ctx).getInt("muteBelow", 20)
    /** Zoe's loudness, 10-100 */
    fun musicWhileSpeaking(ctx: Context) = p(ctx).getString("musicWhileSpeaking", "duck") ?: "duck"
    /** Music on the map (now playing) */
    fun musicOn(ctx: Context) = p(ctx).getBoolean("musicOn", false)
    /** The equaliser bars: "real" */
    fun musicBars(ctx: Context) = p(ctx).getString("musicBars", "real") ?: "real"
    /** How late to draw the bars while the sound goes over Bluetooth */
    fun barsDelayMs(ctx: Context) = p(ctx).getInt("barsDelayMs", 250)
    fun askedBars(ctx: Context) = p(ctx).getBoolean("askedBars", false)
    /** You on the map: "arrow" (the theme's) or "car" (your own picture) */
    fun meIcon(ctx: Context) = p(ctx).getString("meIcon", "arrow") ?: "arrow"
    /** A soft glow round your icon on the map */
    fun meGlow(ctx: Context) = p(ctx).getBoolean("meGlow", true)
    /** Which way the front of the car points in the picture */
    fun carFacing(ctx: Context) = p(ctx).getInt("carFacing", 0)
    /** How long the car is drawn on the map, in dp */
    fun carSize(ctx: Context) = p(ctx).getInt("carSize", 56)
    fun albaVolume(ctx: Context) = p(ctx).getInt("albaVolume", 50)
    fun overspeedBeep(ctx: Context) = p(ctx).getBoolean("overspeedBeep", true)
    fun toleranceKmh(ctx: Context) = p(ctx).getInt("tolerance", 3)
    fun warnSeconds(ctx: Context) = p(ctx).getInt("warnSeconds", 30)
    fun useDirection(ctx: Context) = p(ctx).getBoolean("useDir", true)
    fun reportAlerts(ctx: Context) = p(ctx).getBoolean("reportAlerts", true)
    fun reportDays(ctx: Context) = p(ctx).getInt("reportDays", 365)
    fun overlay(ctx: Context) = p(ctx).getBoolean("overlay", false)
    fun groups(ctx: Context): Set<String> = p(ctx).getStringSet("groups", null) ?: setOf("speed", "red", "section", "other")
    fun dbDate(ctx: Context) = p(ctx).getString("dbDate", "") ?: ""
    fun lastDbCheck(ctx: Context) = p(ctx).getLong("lastDbCheck", 0)
    fun overlayPos(ctx: Context) = p(ctx).getInt("ovX", 24) to p(ctx).getInt("ovY", 300)
    /** Live crowd alerts through the wzsabre plugin */
    fun crowd(ctx: Context) = p(ctx).getBoolean("crowd", true)
    /** Map look: "theme" (suits the app's theme) */
    fun mapStyle(ctx: Context) = p(ctx).getString("mapStyle", "theme") ?: "theme"
    /** NSW heat map collector */
    fun heatCollect(ctx: Context) = p(ctx).getBoolean("heatCollect", false)
    fun heatInterval(ctx: Context) = p(ctx).getInt("heatInterval", 15)
    fun heatChargingOnly(ctx: Context) = p(ctx).getBoolean("heatCharging", false)
    fun heatOnBoot(ctx: Context) = p(ctx).getBoolean("heatBoot", true)
    /** Which collected alerts the heat map shows */
    fun heatKinds(ctx: Context) = p(ctx).getString("heatKinds", "police") ?: "police"
    fun heatKindSet(ctx: Context): Set<CrowdKind> =
        if (heatKinds(ctx) == "all") CrowdKind.entries.toSet() else setOf(CrowdKind.POLICE, CrowdKind.MOBILE_CAMERA)
    fun sweepSplit(ctx: Context): Set<String> = p(ctx).getStringSet("sweepSplit", null) ?: emptySet()
    fun sweepIdx(ctx: Context) = p(ctx).getInt("sweepIdx", 0)
    fun sweepRounds(ctx: Context) = p(ctx).getInt("sweepRounds", 0)
    fun sweepRoundAt(ctx: Context) = p(ctx).getLong("sweepRoundAt", 0)
    /** Police and camera alerts run whenever the app is open */
    fun alertsOn(ctx: Context) = p(ctx).getBoolean("alertsOn", true)
    /** Spoken turn-by-turn directions during a trip */
    fun guidanceVoice(ctx: Context) = p(ctx).getBoolean("guidanceVoice", true)
    /** Updating the app from its GitHub repo (private: needs a read-only token) */
    fun updateToken(ctx: Context) = p(ctx).getString("updateToken", "") ?: ""
    /** What Zoe says: "silent" */
    fun voiceMode(ctx: Context) = when {
        !voice(ctx) -> "silent"
        !guidanceVoice(ctx) -> "alerts"
        else -> "full"
    }
    fun setVoiceMode(ctx: Context, mode: String) {
        p(ctx).edit().putBoolean("voice", mode != "silent").putBoolean("guidanceVoice", mode == "full").apply()
    }
    /** Map layers, toggled from the menu */
    fun showHeat(ctx: Context) = p(ctx).getBoolean("showHeat", true)
    /** Range rings around you (500 m, 1 km, 2 km) */
    fun showRings(ctx: Context) = p(ctx).getBoolean("showRings", true)
    /** Each ring on its own: 500, 1000 or 2000 metres */
    fun ring(ctx: Context, m: Int) = p(ctx).getBoolean("ring$m", true)
    /** The rings to draw, with their colour keys (a red, b yellow, c green) */
    fun rings(ctx: Context): List<Pair<Double, String>> =
        listOf(500 to "a", 1000 to "b", 2000 to "c").filter { ring(ctx, it.first) }.map { it.first.toDouble() to it.second }
    fun showCams(ctx: Context) = p(ctx).getBoolean("showCams", true)
    fun showCrowd(ctx: Context) = p(ctx).getBoolean("showCrowd", true)
    fun showFuel(ctx: Context) = p(ctx).getBoolean("showFuel", true)
    /** Draw the area the route search explored (to see Dijkstra vs A*) */
    fun showExplored(ctx: Context) = p(ctx).getBoolean("showExplored", false)
    fun crowdGroups(ctx: Context): Set<String> = p(ctx).getStringSet("crowdGroups", null) ?: CrowdKind.GROUPS.map { it.first }.toSet()

    fun set(ctx: Context, key: String, v: Any) = p(ctx).edit().apply {
        when (v) {
            is Boolean -> putBoolean(key, v)
            is Int -> putInt(key, v)
            is Long -> putLong(key, v)
            is String -> putString(key, v)
            is Set<*> -> putStringSet(key, v.map { it.toString() }.toSet())
        }
    }.apply()

    fun dbDate(ctx: Context, v: String) = set(ctx, "dbDate", v)
    fun lastDbCheck(ctx: Context, v: Long) = set(ctx, "lastDbCheck", v)
    fun overlayPos(ctx: Context, x: Int, y: Int) { set(ctx, "ovX", x); set(ctx, "ovY", y) }

    fun engineConfig(ctx: Context) = EngineConfig(
        warnSeconds = warnSeconds(ctx).toDouble(),
        useCameraDirection = useDirection(ctx),
        enabledGroups = groups(ctx),
        reportAlerts = reportAlerts(ctx),
        overspeedToleranceKmh = toleranceKmh(ctx),
        crowdAlerts = crowd(ctx),
        crowdGroups = crowdGroups(ctx),
    )
}

/** Speed and distance formatting, metric */
object Units {
    private const val KEY = "units"
    private const val PICKED = "unitsPicked"
    val IMPERIAL_COUNTRIES = setOf("US", "GB", "LR", "MM", "PR", "GU", "VI", "AS", "MP", "IM", "JE", "GG", "FK", "SH")

    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun imperial(ctx: Context) = (p(ctx).getString(KEY, "metric") == "imperial").also { now = it }

    @Volatile var now = false

    /** Set by the user in Settings; from then on [chooseFor] leaves it alone */
    fun set(ctx: Context, imperial: Boolean) {
        p(ctx).edit().putString(KEY, if (imperial) "imperial" else "metric").putBoolean(PICKED, true).apply()
        now = imperial
    }

    /** Picks units for the countries being driven in, unless the user chose in Settings */
    fun chooseFor(ctx: Context, countries: Collection<String>) {
        if (p(ctx).getBoolean(PICKED, false)) return
        val imp = imperialFor(countries)
        p(ctx).edit().putString(KEY, if (imp) "imperial" else "metric").apply()
        now = imp
    }

    fun imperialFor(countries: Collection<String>) = countries.isNotEmpty() && countries.all { it.uppercase() in IMPERIAL_COUNTRIES }

    fun speed(ctx: Context, mps: Double): Int = speedIn(imperial(ctx), mps)
    fun speedUnit(ctx: Context) = if (imperial(ctx)) "mph" else "km/h"
    fun limit(ctx: Context, kmh: Int): Int = limitIn(imperial(ctx), kmh)
    fun distance(ctx: Context, m: Double): String = distanceIn(imperial(ctx), m)
    fun spokenDistance(ctx: Context, m: Double): String = spokenIn(imperial(ctx), m)

    fun speedIn(imperial: Boolean, mps: Double): Int = if (imperial) (mps * 2.236936).roundToInt() else (mps * 3.6).roundToInt()

    /** A km/h limit in the display unit */
    fun limitIn(imperial: Boolean, kmh: Int): Int = if (!imperial || kmh <= 0) kmh else ((kmh / 1.609344) / 5).roundToInt() * 5

    fun distanceIn(imperial: Boolean, m: Double): String = when {
        !imperial -> if (m < 1000) "${((m / 10).roundToInt() * 10).coerceAtLeast(10)} m" else String.format(java.util.Locale.US, "%.1f km", m / 1000)
        m < 160 -> "${((m * 3.28084 / 10).roundToInt() * 10).coerceAtLeast(10)} ft"
        else -> String.format(java.util.Locale.US, "%.1f mi", m / 1609.344)
    }

    fun spokenIn(imperial: Boolean, m: Double): String = when {
        !imperial -> if (m < 1000) "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} metres"
            else { val km = (m / 100).roundToInt() / 10.0; if (km == 1.0) "1 kilometre" else "$km kilometres" }
        m < 300 -> "${((m * 3.28084 / 50).roundToInt() * 50).coerceAtLeast(50)} feet"
        m < 1400 -> when ((m / 1609.344 * 4).roundToInt()) { 0, 1 -> "a quarter of a mile"; 2 -> "half a mile"; 3 -> "three quarters of a mile"; else -> "1 mile" }
        else -> { val mi = (m / 160.9344).roundToInt() / 10.0; if (mi == 1.0) "1 mile" else "$mi miles" }
    }
}
