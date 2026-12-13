package com.roadalert

import android.content.Context
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** When an incident is in force (roadworks often only at night) */
class Period(val days: Int, val startMin: Int, val endMin: Int, val closed: Boolean) {
    fun activeAt(t: ZonedDateTime): Boolean {
        val m = t.hour * 60 + t.minute
        val dow = t.dayOfWeek.value
        fun on(d: Int) = (days shr (d - 1)) and 1 == 1
        if (startMin == 0 && endMin >= 24 * 60) return on(dow)
        return if (endMin > startMin) on(dow) && m in startMin until endMin
        else (on(dow) && m >= startMin) || (on(if (dow == 1) 7 else dow - 1) && m < endMin)
    }
}

/** A traffic incident: from Live Traffic NSW */
class Incident(
    val id: String,
    val source: String,
    val category: String,
    val title: String,
    val road: String,
    val suburb: String,
    val lat: Double,
    val lon: Double,
    val lines: List<DoubleArray> = emptyList(),
    val bothWays: Boolean = true,
    val closedAlways: Boolean = false,
    val lanesClosed: Boolean = false,
    val delayMin: Int = 0,
    val limitKmh: Int = 0,
    val periods: List<Period> = emptyList(),
    val start: Long = 0,
    val end: Long = 0,
    val advice: String = "",
) {
    fun activeAt(ms: Long, zone: ZoneId = SYDNEY): Boolean {
        if (start > 0 && ms < start - 15 * 60_000L) return false
        if (end > 0 && ms > end) return false
        if (periods.isEmpty()) return true
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        return periods.any { it.activeAt(t) }
    }

    fun closedAt(ms: Long, zone: ZoneId = SYDNEY): Boolean {
        if (!activeAt(ms, zone)) return false
        if (closedAlways) return true
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)
        return periods.any { it.closed && it.activeAt(t) }
    }

    val delaySec: Double get() {
        if (delayMin > 0) return delayMin * 60.0
        val c = category.uppercase()
        val base = when {
            "CRASH" in c || c == "ACCIDENT" -> 300.0
            "BREAKDOWN" in c -> 150.0
            "EMERGENCY ROADWORK" in c -> 240.0
            "ROADWORK" in c -> 90.0
            "FLOOD" in c -> 300.0
            "FIRE" in c || "WEATHER" in c -> 120.0
            "HAZARD" in c || "EVENT" in c -> 90.0
            else -> 60.0
        }
        return if (lanesClosed) base * 2 else base
    }

    val label: String get() = category.lowercase().replaceFirstChar { it.uppercase() }

    companion object { val SYDNEY: ZoneId = ZoneId.of("Australia/Sydney") }
}

/** Parsing Live Traffic NSW hazard feeds and working out what they mean for a road graph */
object TrafficData {
    val FEEDS = listOf("incident", "roadwork", "majorevent", "flood", "fire", "alpine", "regional-lga-incident")
    fun url(feed: String) = "https://api.transport.nsw.gov.au/v1/live/hazards/$feed/open"

    /** The incidents in one feed's GeoJSON */
    fun parse(json: Any?, feed: String): List<Incident> {
        val features = (json as? Map<*, *>)?.get("features") as? List<*> ?: return emptyList()
        val out = ArrayList<Incident>()
        for (f in features) {
            val m = f as? Map<*, *> ?: continue
            runCatching { incident(m, feed) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    private fun str(v: Any?): String = when (v) { null -> ""; is Double -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString(); else -> v.toString() }.let { if (it == "None" || it == "null") "" else it }
    private fun bool(v: Any?) = v == true || str(v).equals("true", true)
    private fun num(v: Any?): Long = str(v).trim().toDoubleOrNull()?.toLong() ?: 0L

    private fun incident(m: Map<*, *>, feed: String): Incident? {
        val p = m["properties"] as? Map<*, *> ?: return null
        if (bool(p["ended"])) return null
        val geo = m["geometry"] as? Map<*, *>
        val xy = geo?.get("coordinates") as? List<*> ?: return null
        if (geo["type"] != "Point" || xy.size < 2) return null
        val lon = (xy[0] as? Double) ?: return null; val lat = (xy[1] as? Double) ?: return null
        val cat = str(p["mainCategory"]).trim().uppercase().ifEmpty { feed.uppercase() }
        if ("FERRY" in cat) return null
        val roads = p["roads"] as? List<*> ?: emptyList<Any>()
        val r0 = roads.firstOrNull() as? Map<*, *>
        var lanesClosed = false; var closedLanes = false
        for (r in roads) for (l in ((r as? Map<*, *>)?.get("impactedLanes") as? List<*> ?: emptyList<Any>())) {
            val ext = str((l as? Map<*, *>)?.get("extent")).lowercase()
            if (ext == "closed") closedLanes = true else if ("lane" in ext && "closed" in ext) lanesClosed = true
        }
        val periods = ArrayList<Period>()
        for (pp in (p["periods"] as? List<*> ?: emptyList<Any>())) {
            val q = pp as? Map<*, *> ?: continue
            period(q)?.let { periods.add(it) }
        }
        val lines = ArrayList<DoubleArray>(); var both = true
        for (pl in (p["encodedPolylines"] as? List<*> ?: emptyList<Any>())) {
            val q = pl as? Map<*, *> ?: continue
            val pts = decodePolyline(str(q["coords"]))
            if (pts.size >= 4) lines.add(pts)
            val dir = str(q["direction"]).uppercase()
            if (dir.isNotEmpty() && "BOTH" !in dir && "ALL" !in dir) both = false
        }
        val closed = "4WD" in cat || closedLanes
        val title = str(p["displayName"]).ifEmpty { str(p["headline"]) }.ifEmpty { cat }
        val advice = listOf(p["adviceA"], p["adviceB"], p["adviceC"]).map { str(it).trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
        return Incident(
            id = "nsw:" + str(m["id"]).ifEmpty { "${lat},${lon},$cat" }, source = "Live Traffic NSW", category = cat,
            title = title.lowercase().replaceFirstChar { it.uppercase() },
            road = str(r0?.get("mainStreet")), suburb = str(r0?.get("suburb")),
            lat = lat, lon = lon, lines = lines, bothWays = both,
            closedAlways = closed, lanesClosed = lanesClosed || closedLanes,
            delayMin = num(p["expectedDelay"]).toInt().coerceAtLeast(0),
            limitKmh = num(p["speedLimit"]).toInt().coerceAtLeast(0),
            periods = periods, start = num(p["start"]), end = num(p["end"]), advice = advice,
        )
    }

    private val DAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    private fun period(q: Map<*, *>): Period? {
        val from = str(q["fromDay"]).trim().lowercase(); val to = str(q["toDay"]).trim().lowercase()
        val days = when {
            from.isEmpty() || from.startsWith("every") || from == "daily" -> 0x7F
            from.startsWith("weekday") -> 0x1F
            from.startsWith("weekend") -> 0x60
            else -> {
                val a = DAYS.indexOfFirst { from.startsWith(it.take(3)) }
                val b = DAYS.indexOfFirst { to.startsWith(it.take(3)) }
                when {
                    a < 0 -> 0x7F
                    b < 0 -> 1 shl a
                    else -> { var mask = 0; var d = a; while (true) { mask = mask or (1 shl d); if (d == b) break; d = (d + 1) % 7 }; mask }
                }
            }
        }
        val st = str(q["startTime"]).trim().lowercase(); val fi = str(q["finishTime"]).trim().lowercase()
        val closed = str(q["roadextent"]).equals("closed", true)
        if (st.isEmpty() || st.startsWith("all")) return Period(days, 0, 24 * 60, closed)
        val a = clock(st) ?: return Period(days, 0, 24 * 60, closed)
        val b = clock(fi) ?: (24 * 60)
        return Period(days, a, b, closed)
    }

    /** "7:00am" / "10:30pm" / "noon" to minutes since midnight */
    fun clock(s: String): Int? {
        if (s.startsWith("noon")) return 12 * 60
        if (s.startsWith("midnight")) return 0
        val m = Regex("""(\d{1,2})(?::(\d\d))?\s*([ap])?""").find(s) ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].toIntOrNull() ?: 0
        val ap = m.groupValues[3]
        if (ap == "p" && h < 12) h += 12
        if (ap == "a" && h == 12) h = 0
        return (h * 60 + min).coerceIn(0, 24 * 60)
    }

    /** Google encoded polyline (precision 5) to lat, lon pairs */
    fun decodePolyline(s: String): DoubleArray {
        val out = ArrayList<Double>()
        var i = 0; var lat = 0; var lon = 0
        while (i < s.length) {
            var res = 0; var shift = 0; var b: Int
            do { if (i >= s.length) return out.toDoubleArray(); b = s[i++].code - 63; res = res or ((b and 0x1f) shl shift); shift += 5 } while (b >= 0x20)
            lat += if (res and 1 != 0) (res shr 1).inv() else res shr 1
            res = 0; shift = 0
            do { if (i >= s.length) return out.toDoubleArray(); b = s[i++].code - 63; res = res or ((b and 0x1f) shl shift); shift += 5 } while (b >= 0x20)
            lon += if (res and 1 != 0) (res shr 1).inv() else res shr 1
            out.add(lat / 1e5); out.add(lon / 1e5)
        }
        return out.toDoubleArray()
    }

    /** Waze accidents and closures as incidents (a point each) */
    fun fromWaze(alerts: List<CrowdAlert>, now: Long): List<Incident> = alerts.filter {
        (it.kind == CrowdKind.ACCIDENT || it.kind == CrowdKind.CLOSURE) && now - it.lastSeen < 3 * 3600_000L
    }.map {
        Incident("waze:${it.id}", "Waze", if (it.kind == CrowdKind.CLOSURE) "CLOSURE" else "ACCIDENT",
            if (it.kind == CrowdKind.CLOSURE) "Road closed" else "Accident", it.street, "", it.lat, it.lon,
            closedAlways = it.kind == CrowdKind.CLOSURE)
    }

    /** What the incidents mean for graph [g] at time [now] */
    class Effect(val g: RoadGraph, all: List<Incident>, now: Long) {
        val incidents: List<Incident>
        val penalty = HashMap<Int, Double>()
        val byEdge = HashMap<Int, IntArray>()
        val closures: Int
        val edgePen = DoubleArray(g.edgeCount)

        init {
            var s = 90.0; var n = -90.0; var w = 180.0; var e = -180.0
            for (i in 0 until g.size) { s = minOf(s, g.lat[i]); n = maxOf(n, g.lat[i]); w = minOf(w, g.lon[i]); e = maxOf(e, g.lon[i]) }
            val kept = ArrayList<Incident>(); var closedCount = 0
            val tmp = HashMap<Int, MutableList<Int>>()
            for (inc in all) {
                if (inc.lat < s - 0.05 || inc.lat > n + 0.05 || inc.lon < w - 0.05 || inc.lon > e + 0.05) continue
                if (!inc.activeAt(now)) continue
                val edges = edgesOf(g, inc)
                if (edges.isEmpty()) continue
                val idx = kept.size; kept.add(inc)
                val closed = inc.closedAt(now)
                if (closed) closedCount++
                var total = 0.0
                for (x in edges) total += g.edgeLen[x]
                val delay = inc.delaySec
                for (x in edges) {
                    val oneWayLen = if (inc.bothWays) total / 2 else total
                    val add = if (closed) CLOSED_SEC else minOf(delay, delay * g.edgeLen[x] / maxOf(oneWayLen, 1.0))
                    penalty[x] = (penalty[x] ?: 0.0) + add
                    tmp.getOrPut(x) { ArrayList(1) }.add(idx)
                }
            }
            incidents = kept; closures = closedCount
            for ((k, v) in tmp) byEdge[k] = v.toIntArray()
            for ((k, v) in penalty) edgePen[k] = v
        }

        val isEmpty get() = incidents.isEmpty()

        /** Incidents along a route (node path), in order, each once */
        fun on(path: IntArray): List<Incident> {
            val seen = LinkedHashSet<Int>()
            for (k in 1 until path.size) {
                val a = path[k - 1]; val b = path[k]
                for (x in g.first[a] until g.first[a + 1]) if (g.edgeTo[x] == b) { byEdge[x]?.forEach { seen.add(it) }; break }
            }
            return seen.map { incidents[it] }
        }
    }

    const val CLOSED_SEC = 4 * 3600.0

    /** The edges an incident affects */
    fun edgesOf(g: RoadGraph, inc: Incident): IntArray {
        val out = LinkedHashSet<Int>()
        val ky = Geo.metersPerDegLat(); val kx = ky * cos(Math.toRadians(inc.lat))
        if (inc.lines.isNotEmpty()) {
            for (line in inc.lines) {
                val cand = HashSet<Int>()
                var la0 = Double.NaN; var lo0 = Double.NaN
                for (k in 0 until line.size / 2) {
                    val la = line[2 * k]; val lo = line[2 * k + 1]
                    if (!la0.isNaN() && Geo.distance(la0, lo0, la, lo) < 60) continue
                    la0 = la; lo0 = lo
                    val d = 150 / ky; val dx = 150 / kx
                    g.inBox(la - d, la + d, lo - dx, lo + dx) { cand.add(it) }
                }
                for (a in cand) for (x in g.first[a] until g.first[a + 1]) {
                    val b = g.edgeTo[x]
                    val mla = (g.lat[a] + g.lat[b]) / 2; val mlo = (g.lon[a] + g.lon[b]) / 2
                    val (dist, seg) = nearestOnLine(line, mla, mlo, ky, kx)
                    if (dist > 20) continue
                    val eb = Geo.bearing(g.lat[a], g.lon[a], g.lat[b], g.lon[b])
                    val lb = Geo.bearing(line[2 * seg], line[2 * seg + 1], line[2 * seg + 2], line[2 * seg + 3])
                    val diff = Geo.angleDiff(eb, lb)
                    if (g.edgeLen[x] > 8 && (if (inc.bothWays) minOf(diff, 180 - diff) > 35 else diff > 35)) continue
                    out.add(x)
                }
            }
            if (out.isNotEmpty()) return out.toIntArray()
        }
        val d = 120 / ky; val dx = 120 / kx
        val near = ArrayList<Int>()
        g.inBox(inc.lat - d, inc.lat + d, inc.lon - dx, inc.lon + dx) { a ->
            for (x in g.first[a] until g.first[a + 1]) {
                val b = g.edgeTo[x]
                val dist = segDist(inc.lat, inc.lon, g.lat[a], g.lon[a], g.lat[b], g.lon[b], ky, kx)
                if (dist <= 35) near.add(x)
            }
        }
        val road = inc.road.lowercase().trim()
        val named = if (road.length < 3) emptyList() else near.filter { x ->
            val n = if (g.edgeName[x] >= 0) g.names[g.edgeName[x]].lowercase() else ""
            n.isNotEmpty() && (n.contains(road) || road.contains(n))
        }
        if (named.isNotEmpty()) return named.toIntArray()
        var best = -1; var bestD = 20.0
        g.inBox(inc.lat - d, inc.lat + d, inc.lon - dx, inc.lon + dx) { a ->
            for (x in g.first[a] until g.first[a + 1]) {
                val b = g.edgeTo[x]
                val dist = segDist(inc.lat, inc.lon, g.lat[a], g.lon[a], g.lat[b], g.lon[b], ky, kx)
                if (dist < bestD) { bestD = dist; best = x }
            }
        }
        if (best < 0) return IntArray(0)
        return near.filter { g.edgeName[it] == g.edgeName[best] && (g.edgeName[it] >= 0 || it == best) }.toIntArray()
    }

    private fun segDist(la: Double, lo: Double, la1: Double, lo1: Double, la2: Double, lo2: Double, ky: Double, kx: Double): Double {
        val ay = (la1 - la) * ky; val ax = (lo1 - lo) * kx
        val sy = (la2 - la1) * ky; val sx = (lo2 - lo1) * kx
        val sl = sy * sy + sx * sx
        val t = if (sl == 0.0) 0.0 else (-(ay * sy + ax * sx) / sl).coerceIn(0.0, 1.0)
        val py = ay + sy * t; val px = ax + sx * t
        return sqrt(py * py + px * px)
    }

    private fun nearestOnLine(line: DoubleArray, la: Double, lo: Double, ky: Double, kx: Double): Pair<Double, Int> {
        var best = Double.MAX_VALUE; var seg = 0
        for (k in 0 until line.size / 2 - 1) {
            if (abs(line[2 * k] - la) * ky > 400 && abs(line[2 * k + 2] - la) * ky > 400) continue
            val d = segDist(la, lo, line[2 * k], line[2 * k + 1], line[2 * k + 2], line[2 * k + 3], ky, kx)
            if (d < best) { best = d; seg = k }
        }
        return best to seg
    }
}

/** Live traffic for routing */
object Traffic {
    @Volatile var incidents: List<Incident> = emptyList(); private set
    @Volatile var updatedAt = 0L; private set
    @Volatile var lastError: String? = null; private set
    @Volatile private var fetching = false
    @Volatile private var lastAttempt = 0L
    private const val MAX_AGE = 5 * 60_000L
    private val pool = Executors.newFixedThreadPool(4)
    private var effectCache: Pair<RoadGraph, Pair<Long, TrafficData.Effect>>? = null

    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** On, and the user drives in NSW (Live Traffic NSW isn't offered anywhere else) */
    fun enabled(c: Context) = sp(c).getBoolean("liveTraffic", true) && Maps.inNsw(c)
    fun setEnabled(c: Context, on: Boolean) = sp(c).edit().putBoolean("liveTraffic", on).apply()
    /** The user's own Live Traffic NSW key, set in Settings (Zentry carries none) */
    fun customKey(c: Context) = sp(c).getString("tfnswKey", "") ?: ""
    fun setCustomKey(c: Context, k: String) { sp(c).edit().putString("tfnswKey", k.trim()).apply(); updatedAt = 0 }
    fun key(c: Context) = customKey(c)
    /** True until the key has been offered once */
    fun shouldOfferKey(c: Context) = customKey(c).isBlank() && !sp(c).getBoolean("tfnswKeyOffered", false)
    fun keyOffered(c: Context) = sp(c).edit().putBoolean("tfnswKeyOffered", true).apply()

    /** Fetches the feeds if what we have is older than five minutes */
    fun refresh(c: Context, force: Boolean = false) {
        if (!enabled(c)) return
        if (!force && System.currentTimeMillis() - updatedAt < MAX_AGE) return
        val key = key(c)
        if (key.isBlank()) { lastError = "No API key yet: add yours in Settings > Maps & traffic"; return }
        if (fetching) return
        if (!force && System.currentTimeMillis() - lastAttempt < 60_000) return
        fetching = true
        lastAttempt = System.currentTimeMillis()
        try {
            val jobs = TrafficData.FEEDS.map { feed -> pool.submit<List<Incident>> { fetch(feed, key) } }
            val got = ArrayList<Incident>(); var failed = 0; var err: String? = null
            for (j in jobs) runCatching { got.addAll(j.get(15, TimeUnit.SECONDS)) }.onFailure { failed++; err = it.cause?.message ?: it.message }
            if (failed < jobs.size) {
                incidents = got.distinctBy { it.id }
                updatedAt = System.currentTimeMillis()
                synchronized(this) { effectCache = null }
            }
            lastError = if (failed == 0) null else "$failed of ${jobs.size} feeds failed" + (err?.let { ": $it" } ?: "")
            Logs.i("Traffic", "${got.size} incidents" + (lastError?.let { " ($it)" } ?: ""))
        } finally { fetching = false }
    }

    /** [refresh] in the background */
    fun refreshAsync(c: Context) {
        val app = c.applicationContext
        val now = System.currentTimeMillis()
        if (enabled(app) && now - updatedAt > MAX_AGE && now - lastAttempt > 60_000 && !fetching) pool.execute { runCatching { refresh(app); updateHolder(app) } }
    }

    private fun fetch(feed: String, key: String): List<Incident> {
        val con = URL(TrafficData.url(feed)).openConnection() as HttpURLConnection
        con.connectTimeout = 8000; con.readTimeout = 12_000
        con.setRequestProperty("Authorization", "apikey $key")
        con.setRequestProperty("Accept", "application/json")
        con.setRequestProperty("User-Agent", Nav.UA)
        try {
            val code = con.responseCode
            if (code == 401 || code == 403) throw Exception("the API key was refused ($code)")
            if (code != 200) throw Exception("$feed answered $code")
            val json = InputStreamReader(con.inputStream, Charsets.UTF_8).use { StreamJson(it).read() }
            return TrafficData.parse(json, feed)
        } finally { con.disconnect() }
    }

    /** Everything in force now, Waze included (empty when switched off) */
    fun all(c: Context): List<Incident> {
        if (!enabled(c)) return emptyList()
        val now = System.currentTimeMillis()
        val waze = if (Prefs.crowd(c)) TrafficData.fromWaze(WzSabre.alerts, now) else emptyList()
        return incidents + waze
    }

    /** What the incidents mean for [g] now (cached for a minute per graph) */
    fun effect(c: Context, g: RoadGraph): TrafficData.Effect? {
        if (!enabled(c)) return null
        val now = System.currentTimeMillis()
        synchronized(this) {
            val ec = effectCache
            if (ec != null && ec.first === g && now - ec.second.first < 60_000) return ec.second.second
        }
        val eff = TrafficData.Effect(g, all(c), now)
        synchronized(this) { effectCache = g to (now to eff) }
        return eff
    }

    /** The traffic a route's cost reads */
    class Holder(val g: RoadGraph) { @Volatile var effect: TrafficData.Effect? = null }
    @Volatile private var holder: Holder? = null

    /** A holder for [g] with the traffic now; refreshed whenever new data comes in */
    fun holder(c: Context, g: RoadGraph): Holder {
        val h = holder?.takeIf { it.g === g } ?: Holder(g).also { holder = it }
        h.effect = effect(c, g)?.takeIf { !it.isEmpty }
        return h
    }

    private fun updateHolder(c: Context) { holder?.let { h -> h.effect = TrafficData.Effect(h.g, all(c), System.currentTimeMillis()).takeIf { !it.isEmpty } } }

    /** "Live Traffic NSW: 23 incidents, updated 2 min ago" for Settings */
    fun status(c: Context): String {
        if (!enabled(c)) return "Live traffic is off"
        if (updatedAt == 0L) return lastError?.let { "Live Traffic NSW: $it" } ?: "Live Traffic NSW: not fetched yet (it updates when you plan a route)"
        val min = (System.currentTimeMillis() - updatedAt) / 60_000
        return "Live Traffic NSW: ${incidents.size} incidents, updated " + (if (min < 1) "just now" else "$min min ago") + (lastError?.let { " ($it)" } ?: "")
    }
}
