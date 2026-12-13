package com.roadalert

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** The speed limit where you are */
data class LimitNow(val kmh: Int, val road: String, val note: String? = null, val school: SpeedZones.School? = null, val official: Boolean = true)

/** Finds the road you're on in a small piece of the road map and reads its speed limit */
class LimitFinder(val g: RoadGraph, private val schools: SpeedZones.Schools = SpeedZones.Schools.NONE) {
    private val cell = 0.001
    private val grid = HashMap<Long, IntArray>()
    private var lastEdge = -1

    init {
        val tmp = HashMap<Long, MutableList<Int>>()
        for (a in 0 until g.size) for (e in g.first[a] until g.first[a + 1]) {
            val b = g.edgeTo[e]
            val steps = (maxOf(abs(g.lat[b] - g.lat[a]), abs(g.lon[b] - g.lon[a])) / (cell / 2)).toInt() + 1
            var last = Long.MIN_VALUE
            for (t in 0..steps) {
                val k = key(g.lat[a] + (g.lat[b] - g.lat[a]) * t / steps, g.lon[a] + (g.lon[b] - g.lon[a]) * t / steps)
                if (k == last) continue
                last = k
                tmp.getOrPut(k) { ArrayList(4) }.add(e)
            }
        }
        for ((k, v) in tmp) grid[k] = v.toIntArray()
    }

    private val from: IntArray by lazy { IntArray(g.edgeCount).also { for (a in 0 until g.size) for (e in g.first[a] until g.first[a + 1]) it[e] = a } }
    private fun key(la: Double, lo: Double) = (kotlin.math.floor(la / cell).toLong() shl 32) xor (kotlin.math.floor(lo / cell).toLong() and 0xffffffffL)

    /** The edge you're most likely driving along */
    fun edgeAt(lat: Double, lon: Double, heading: Double): Int {
        val cy = kotlin.math.floor(lat / cell).toLong(); val cx = kotlin.math.floor(lon / cell).toLong()
        val ky = Geo.metersPerDegLat(); val kx = ky * cos(Math.toRadians(lat))
        var best = -1; var bestScore = Double.MAX_VALUE
        val seen = HashSet<Int>()
        for (dy in -1L..1L) for (dx in -1L..1L) {
            val ids = grid[((cy + dy) shl 32) xor ((cx + dx) and 0xffffffffL)] ?: continue
            for (e in ids) {
                if (!seen.add(e)) continue
                val a = from[e]; val b = g.edgeTo[e]
                val ay = (g.lat[a] - lat) * ky; val ax = (g.lon[a] - lon) * kx
                val sy = (g.lat[b] - g.lat[a]) * ky; val sx = (g.lon[b] - g.lon[a]) * kx
                val sl = sy * sy + sx * sx
                val t = if (sl == 0.0) 0.0 else (-(ay * sy + ax * sx) / sl).coerceIn(0.0, 1.0)
                val py = ay + sy * t; val px = ax + sx * t
                val d = sqrt(py * py + px * px)
                if (d > 30) continue
                var score = d
                if (!heading.isNaN() && sl > 1) {
                    val diff = Geo.angleDiff(Math.toDegrees(kotlin.math.atan2(sx, sy)).let { (it + 360) % 360 }, heading)
                    if (diff > 60) continue
                    score += diff * 0.25
                }
                if (lastEdge >= 0 && (e == lastEdge || (g.edgeName[e] >= 0 && g.edgeName[e] == g.edgeName[lastEdge]))) score -= 6
                if (score < bestScore) { bestScore = score; best = e }
            }
        }
        if (best >= 0) lastEdge = best
        return best
    }

    /** The limit here, or null if you aren't on a road in this piece of map */
    fun at(lat: Double, lon: Double, heading: Double, now: java.time.LocalDateTime = java.time.LocalDateTime.now()): LimitNow? {
        val e = edgeAt(lat, lon, heading)
        if (e < 0) return null
        val code = g.edgeLimit[e].toInt() and 0xFF
        val road = if (g.edgeName[e] >= 0) g.names[g.edgeName[e]] else ""
        schools.activeAt(lat, lon, now)?.let { return LimitNow(it.kmh, road, "School zone", it) }
        val note = when {
            code and SpeedZones.VARIABLE != 0 -> "Variable limit"
            code and SpeedZones.WET != 0 -> "Lower when wet"
            else -> null
        }
        return LimitNow(SpeedZones.kmh(code), road, note)
    }
}

/** The limit sign's source while driving */
object RoadLimits {
    @Volatile private var finder: LimitFinder? = null
    @Volatile private var loading = false
    private var cLat = Double.NaN; private var cLon = Double.NaN
    private const val HALF = 0.03

    /** The limit where you are, or null if not known (yet) */
    fun at(ctx: android.content.Context, lat: Double, lon: Double, heading: Double): LimitNow? {
        val f = finder
        val off = if (cLat.isNaN()) Double.MAX_VALUE else Geo.distance(cLat, cLon, lat, lon)
        if ((f == null || off > 1500) && !loading) {
            loading = true
            val app = ctx.applicationContext
            Thread {
                try {
                    val pack = Nav.roads(app)
                    if (pack != null && pack.covers(lat, lon)) {
                        val g = pack.load(listOf(Overpass.Area(4, lat - HALF, lon - HALF * 1.2, lat + HALF, lon + HALF * 1.2, 0, lat, lon)))
                        finder = LimitFinder(g, pack.schoolsNear(lat, lon, 4000.0))
                        cLat = lat; cLon = lon
                    } else { finder = null; cLat = lat; cLon = lon }
                } catch (t: Throwable) {
                    Logs.w("Limits", "couldn't load roads for the limit sign", t)
                } finally { loading = false }
            }.apply { name = "limits" }.start()
        }
        if (f == null || off > 2800) return null
        val l = synchronized(f) { f.at(lat, lon, heading) } ?: return null
        return roadworks(ctx, l, lat, lon) ?: l
    }

    /** A reduced limit at live roadworks on the road you're on */
    private fun roadworks(ctx: android.content.Context, l: LimitNow, lat: Double, lon: Double): LimitNow? {
        if (!Traffic.enabled(ctx) || l.road.isBlank()) return null
        val now = System.currentTimeMillis()
        val road = l.road.lowercase()
        for (inc in Traffic.incidents) {
            if (inc.limitKmh <= 0 || (l.kmh in 1..inc.limitKmh)) continue
            if (kotlin.math.abs(inc.lat - lat) > 0.05 || kotlin.math.abs(inc.lon - lon) > 0.06) continue
            val r = inc.road.lowercase()
            if (r.length < 3 || !(r.contains(road) || road.contains(r))) continue
            val near = Geo.distance(lat, lon, inc.lat, inc.lon) < 150 || inc.lines.any { line ->
                (0 until line.size / 2).any { Geo.distance(lat, lon, line[2 * it], line[2 * it + 1]) < 40 }
            }
            if (near && inc.activeAt(now)) return LimitNow(inc.limitKmh, l.road, "Roadworks")
        }
        return null
    }

    /** The road map changed (map update): load again */
    fun reset() { finder = null; cLat = Double.NaN; cLon = Double.NaN }
}
