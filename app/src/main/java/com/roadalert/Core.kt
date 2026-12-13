package com.roadalert

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure Kotlin (no Android) so it can be unit tested on the JVM */

object Geo {
    private const val R = 6_371_000.0

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * R * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Initial bearing from point 1 to point 2, 0..360 degrees (0 = north) */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** Smallest difference between two headings, 0..180 */
    fun angleDiff(a: Double, b: Double): Double = abs(((a - b) % 360 + 540) % 360 - 180)

    fun metersPerDegLat() = 111_320.0
    fun metersPerDegLon(lat: Double) = 111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01)
}

/** Camera categories decoded from the ExCam "flg" bit mask */
enum class CamKind(val label: String, val spoken: String) {
    SPEED("Speed camera", "Speed camera"),
    RED_LIGHT("Red light camera", "Red light camera"),
    RED_LIGHT_SPEED("Red light & speed camera", "Red light and speed camera"),
    SECTION_START("Average speed zone start", "Average speed zone starts"),
    SECTION_END("Average speed zone end", "Average speed zone ends"),
    SECTION("Average speed camera", "Average speed camera"),
    BUS_LANE("Bus lane camera", "Bus lane camera"),
    ZONE("Restricted zone camera", "Restricted zone camera"),
    OTHER("Camera", "Camera");

    val group: String
        get() = when (this) {
            SPEED -> "speed"
            RED_LIGHT, RED_LIGHT_SPEED -> "red"
            SECTION_START, SECTION_END, SECTION -> "section"
            BUS_LANE -> "bus"
            ZONE -> "zone"
            OTHER -> "other"
        }

    companion object {
        /** Bits seen in the database */
        fun of(flg: Int): CamKind = when {
            flg and 4 != 0 && flg and 8 != 0 -> SECTION
            flg and 4 != 0 -> SECTION_START
            flg and 8 != 0 -> SECTION_END
            flg and 32 != 0 -> BUS_LANE
            flg and 1 != 0 && flg and 2 != 0 -> RED_LIGHT_SPEED
            flg and 2 != 0 -> RED_LIGHT
            flg and 1 != 0 -> SPEED
            flg and 4096 != 0 -> ZONE
            else -> OTHER
        }
    }
}

/** All cameras, held in flat arrays with a grid index for fast "what's near me" queries */
class CameraStore(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val flg: IntArray,
    val limit: IntArray,
    val dirs: Array<IntArray?>,
    val street: Array<String>,
    val sourceName: String,
    val sourceDate: String,
) {
    val size get() = lat.size
    private val grid = HashMap<Long, IntArray>()

    init {
        val tmp = HashMap<Long, MutableList<Int>>()
        for (i in lat.indices) tmp.getOrPut(cell(lat[i], lon[i])) { mutableListOf() }.add(i)
        for ((k, v) in tmp) grid[k] = v.toIntArray()
    }

    fun kind(i: Int) = CamKind.of(flg[i])

    /** Calls [f] for every camera index inside the box */
    fun inBox(latMin: Double, latMax: Double, lonMin: Double, lonMax: Double, f: (Int) -> Unit) {
        val r0 = floor(latMin / CELL).toLong()
        val r1 = floor(latMax / CELL).toLong()
        val c0 = floor(lonMin / CELL).toLong()
        val c1 = floor(lonMax / CELL).toLong()
        if ((r1 - r0 + 1) * (c1 - c0 + 1) > 40_000) return
        for (r in r0..r1) for (c in c0..c1) {
            val ids = grid[key(r, c)] ?: continue
            for (i in ids) {
                if (lat[i] in latMin..latMax && lon[i] in lonMin..lonMax) f(i)
            }
        }
    }

    fun near(la: Double, lo: Double, radiusM: Double, f: (Int) -> Unit) {
        val dLat = radiusM / Geo.metersPerDegLat()
        val dLon = radiusM / Geo.metersPerDegLon(la)
        inBox(la - dLat, la + dLat, lo - dLon, lo + dLon, f)
    }

    private fun cell(la: Double, lo: Double) = key(floor(la / CELL).toLong(), floor(lo / CELL).toLong())
    private fun key(r: Long, c: Long) = (r shl 32) xor (c and 0xffffffffL)

    companion object {
        const val CELL = 0.02
    }
}

/** Reads the ExCam format */
object ExCam {
    fun parse(lines: Sequence<String>): CameraStore {
        val la = DoubleList()
        val lo = DoubleList()
        val fl = ArrayList<Int>()
        val sp = ArrayList<Int>()
        val di = ArrayList<IntArray?>()
        val st = ArrayList<String>()
        var name = ""
        var date = ""
        for (line in lines) {
            if (line.isBlank()) continue
            val o = try { MiniJson(line).parseValue() as? Map<*, *> } catch (e: Exception) { null } ?: continue
            val meta = o["_meta"] as? Map<*, *>
            if (meta != null) {
                name = meta["name"] as? String ?: ""
                date = meta["date"] as? String ?: ""
                continue
            }
            val lat = (o["lat"] as? Double) ?: continue
            val lon = (o["lon"] as? Double) ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            la.add(lat); lo.add(lon)
            fl.add((o["flg"] as? Double)?.toInt() ?: 0)
            sp.add((o["spd"] as? Double)?.toInt()?.takeIf { it > 0 } ?: -1)
            di.add((o["dir"] as? List<*>)?.mapNotNull { (it as? Double)?.toInt() }?.takeIf { it.isNotEmpty() }?.toIntArray())
            st.add(o["str"] as? String ?: "")
        }
        return CameraStore(la.toArray(), lo.toArray(), fl.toIntArray(), sp.toIntArray(), di.toTypedArray(), st.toTypedArray(), name, date)
    }

    private class DoubleList {
        private var a = DoubleArray(1024)
        private var n = 0
        fun add(v: Double) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
        fun toArray() = a.copyOf(n)
    }
}

/** Minimal JSON reader: objects, arrays, strings, numbers */
class MiniJson(private val s: String) {
    private var i = 0

    fun parseValue(): Any? {
        ws()
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> { i += 4; true }
            'f' -> { i += 5; false }
            'n' -> { i += 4; null }
            else -> if (c == '-' || c.isDigit()) num() else error("bad json at $i")
        }
    }

    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }

    private fun obj(): Map<String, Any?> {
        val m = HashMap<String, Any?>()
        i++; ws()
        if (s[i] == '}') { i++; return m }
        while (true) {
            ws(); val k = str(); ws()
            i++
            m[k] = parseValue(); ws()
            if (s[i] == ',') { i++; continue }
            i++
            return m
        }
    }

    private fun arr(): List<Any?> {
        val l = ArrayList<Any?>()
        i++; ws()
        if (s[i] == ']') { i++; return l }
        while (true) {
            l.add(parseValue()); ws()
            if (s[i] == ',') { i++; continue }
            i++
            return l
        }
    }

    private fun str(): String {
        i++
        val sb = StringBuilder()
        while (true) {
            val c = s[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    when (val e = s[i++]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                        'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun num(): Double {
        val start = i
        while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
        return s.substring(start, i).toDouble()
    }
}

enum class ReportType(val label: String, val spoken: String) {
    POLICE("Police", "Police"),
    MOBILE_CAMERA("Mobile camera", "Mobile speed camera"),
    HAZARD("Hazard", "Hazard"),
}

/** One of your own reports */
data class Report(val id: Long, val type: ReportType, val lat: Double, val lon: Double, val heading: Double, val time: Long)

/** One GPS fix */
data class Fix(val lat: Double, val lon: Double, val speedMps: Double, val bearing: Double, val time: Long)

data class Hazard(
    val key: String,
    val kind: String,
    val title: String,
    val spokenTitle: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val limitKmh: Int?,
    val isReport: Boolean,
    val facing: Double = Double.NaN,
    val live: Boolean = true,
)

data class EngineConfig(
    val warnSeconds: Double = 30.0,
    val minWarnM: Double = 400.0,
    val maxWarnM: Double = 1500.0,
    val aheadDeg: Double = 35.0,
    val dirToleranceDeg: Double = 60.0,
    val useCameraDirection: Boolean = true,
    val enabledGroups: Set<String> = setOf("speed", "red", "section", "other"),
    val reportAlerts: Boolean = true,
    val clusterM: Double = 300.0,
    val liveMinutes: Int = 120,
    val overspeedToleranceKmh: Int = 3,
    val crowdAlerts: Boolean = true,
    val crowdGroups: Set<String> = setOf("police", "accident", "hazard", "closure"),
    val crowdPoliceMaxMinutes: Int = 180,
)

data class EngineResult(
    val ahead: List<Hazard>,
    val newAlerts: List<Hazard>,
    val overspeed: Boolean,
    val heading: Double,
    val around: List<Spotted> = emptyList(),
    val speedMps: Double = 0.0,
    val limit: LimitNow? = null,
    val activeLimitKmh: Int = 0,
)

/** Decides which cameras and reported places are ahead of you and when to warn */
class AlertEngine(var config: EngineConfig = EngineConfig()) {
    private var last: Fix? = null
    private var heading = Double.NaN
    private var headingTime = 0L
    private val announced = HashMap<String, Long>()
    private val crowdPlaces = HashMap<String, CrowdAlert>()

    private var anchor: Fix? = null
    private var moveBearing = Double.NaN
    private var moveTime = 0L

    fun reset() { last = null; anchor = null; heading = Double.NaN; moveBearing = Double.NaN; announced.clear(); crowdPlaces.clear() }

    fun update(fix: Fix, cams: CameraStore?, reports: List<Report>, crowd: List<CrowdAlert> = emptyList(), roadLimit: LimitNow? = null): EngineResult {
        val prev = last
        var speed = fix.speedMps
        if ((speed.isNaN() || speed < 0.5) && prev != null && fix.time > prev.time) {
            val moved = Geo.distance(prev.lat, prev.lon, fix.lat, fix.lon) / ((fix.time - prev.time) / 1000.0)
            if (speed.isNaN() || moved > 3) speed = moved
        }
        if (speed.isNaN()) speed = 0.0
        last = fix

        val a = anchor
        if (a == null || fix.time - a.time > 20_000) {
            anchor = fix
        } else if (Geo.distance(a.lat, a.lon, fix.lat, fix.lon) >= 15) {
            moveBearing = Geo.bearing(a.lat, a.lon, fix.lat, fix.lon); moveTime = fix.time; anchor = fix
        }
        val moveFresh = !moveBearing.isNaN() && fix.time - moveTime < 6000
        val gpsHeading = !fix.bearing.isNaN() && speed > 1.5
        if (gpsHeading && (!moveFresh || Geo.angleDiff(fix.bearing, moveBearing) <= 90)) {
            heading = fix.bearing; headingTime = fix.time
        } else if (moveFresh) {
            heading = moveBearing; headingTime = fix.time
        } else if (fix.time - headingTime > 60_000) {
            heading = Double.NaN
        }

        val c = config
        val warnM = (speed * c.warnSeconds).coerceIn(c.minWarnM, c.maxWarnM)
        val ahead = ArrayList<Hazard>()
        if (!heading.isNaN()) {
            cams?.near(fix.lat, fix.lon, warnM) { i ->
                val kind = cams.kind(i)
                if (kind.group !in c.enabledGroups) return@near
                val d = Geo.distance(fix.lat, fix.lon, cams.lat[i], cams.lon[i])
                if (d > warnM || !isAhead(fix, cams.lat[i], cams.lon[i], d)) return@near
                val dirs = cams.dirs[i]
                if (c.useCameraDirection && dirs != null && dirs.none { Geo.angleDiff(it.toDouble(), heading) <= c.dirToleranceDeg }) return@near
                val lim = cams.limit[i].takeIf { it > 0 }
                ahead.add(Hazard(
                    key = "c$i", kind = "camera", title = kind.label, spokenTitle = kind.spoken,
                    detail = cams.street[i], lat = cams.lat[i], lon = cams.lon[i], distanceM = d,
                    limitKmh = lim, isReport = false,
                ))
            }
            if (c.reportAlerts) ahead.addAll(reportHazards(fix, reports, warnM))
            if (c.crowdAlerts) ahead.addAll(crowdHazards(fix, crowd, warnM))
        }
        ahead.sortBy { it.distanceM }

        val aheadKeys = ahead.mapTo(HashSet()) { it.key }
        announced.entries.removeAll { (k, t) -> k !in aheadKeys && fix.time - t > 90_000 }
        crowdPlaces.keys.retainAll(announced.keys + aheadKeys)
        val fresh = ahead.filter { it.key !in announced }
        fresh.forEach { announced[it.key] = fix.time }

        val nearestLimited = ahead.firstOrNull { it.limitKmh != null && it.distanceM < 600 }
        val road = roadLimit?.kmh?.takeIf { it > 0 }
        val cam = nearestLimited?.limitKmh?.takeIf { it > 0 }
        val active = listOfNotNull(road, cam).minOrNull() ?: 0
        val overspeed = active > 0 && speed * 3.6 > active + c.overspeedToleranceKmh
        val around = if (c.crowdAlerts || c.reportAlerts)
            Police.around(fix, heading, speed, if (c.crowdAlerts && "police" in c.crowdGroups) crowd else emptyList(),
                if (c.reportAlerts) reports else emptyList(), maxAgeMin = minOf(c.crowdPoliceMaxMinutes, c.liveMinutes))
        else emptyList()
        return EngineResult(ahead, fresh, overspeed, heading, around, speed, roadLimit, active)
    }

    private fun isAhead(fix: Fix, lat: Double, lon: Double, d: Double): Boolean {
        if (d < 30) return true
        val b = Geo.bearing(fix.lat, fix.lon, lat, lon)
        return Geo.angleDiff(b, heading) <= config.aheadDeg
    }

    /** Groups nearby reports of the same type into places and returns the ones ahead */
    private fun reportHazards(fix: Fix, reports: List<Report>, warnM: Double): List<Hazard> {
        val c = config
        val near = reports.filter {
            if (fix.time - it.time in 0 until 180_000) return@filter false
            val d = Geo.distance(fix.lat, fix.lon, it.lat, it.lon)
            d <= warnM + c.clusterM &&
                (it.heading.isNaN() || Geo.angleDiff(it.heading, heading) <= c.dirToleranceDeg)
        }
        if (near.isEmpty()) return emptyList()
        val out = ArrayList<Hazard>()
        val used = HashSet<Long>()
        for (r in near.sortedByDescending { it.time }) {
            if (r.id in used) continue
            val group = near.filter {
                it.type == r.type && it.id !in used && Geo.distance(r.lat, r.lon, it.lat, it.lon) <= c.clusterM
            }
            group.forEach { used.add(it.id) }
            val d = Geo.distance(fix.lat, fix.lon, r.lat, r.lon)
            if (d > warnM || !isAhead(fix, r.lat, r.lon, d)) continue
            val ageMin = (fix.time - r.time) / 60_000
            val live = ageMin in 0..c.liveMinutes
            val detail = when {
                live -> "Reported ${ageText(ageMin)}"
                group.size == 1 -> "Reported once, ${ageText(ageMin)}"
                else -> "Reported ${group.size} times, last ${ageText(ageMin)}"
            }
            out.add(Hazard(
                key = "r${r.id}",
                kind = r.type.name.lowercase(),
                title = if (live) r.type.label else "${r.type.label} hot spot",
                spokenTitle = if (live) "${r.type.spoken} reported" else "${r.type.spoken} often here",
                detail = detail, lat = r.lat, lon = r.lon, distanceM = d, limitKmh = null, isReport = true,
                facing = r.heading, live = live,
            ))
        }
        return out
    }

    /** Live alerts from other drivers (via wzsabre) that are ahead and facing your way */
    private fun crowdHazards(fix: Fix, crowd: List<CrowdAlert>, warnM: Double): List<Hazard> {
        val c = config
        val out = ArrayList<Hazard>()
        for (a in mergeNearby(crowd.filter { it.kind.group in c.crowdGroups }, 150.0, fix.lat, fix.lon).sortedByDescending { it.lastSeen }) {
            if (a.kind.group !in c.crowdGroups) continue
            val ageMin = (fix.time - a.lastSeen) / 60_000
            if ((a.kind == CrowdKind.POLICE || a.kind == CrowdKind.MOBILE_CAMERA) && ageMin > c.crowdPoliceMaxMinutes) continue
            val d = Geo.distance(fix.lat, fix.lon, a.lat, a.lon)
            if (d > warnM || !isAhead(fix, a.lat, a.lon, d)) continue
            if (!a.heading.isNaN() && Geo.angleDiff(a.heading, heading) > c.dirToleranceDeg) continue
            if (out.any { it.title == a.kind.label && Geo.distance(it.lat, it.lon, a.lat, a.lon) < 150 }) continue
            val key = crowdPlaces.entries.firstOrNull { (_, p) ->
                p.kind == a.kind && Geo.distance(p.lat, p.lon, a.lat, a.lon) < 150
            }?.key ?: "w${a.id}"
            crowdPlaces.putIfAbsent(key, a)
            val reported = (fix.time - a.reportTime) / 60_000
            val detail = buildString {
                append("Waze · reported ${ageText(reported)}")
                a.confirmTime?.let { append(" · confirmed ${ageText((fix.time - it) / 60_000)}") }
                if (a.street.isNotBlank()) append(" · ${a.street}")
            }
            out.add(Hazard(
                key = key, kind = a.kind.name.lowercase(), title = a.kind.label, spokenTitle = "${a.kind.spoken} reported",
                detail = detail, lat = a.lat, lon = a.lon, distanceM = d, limitKmh = null, isReport = true,
                facing = a.heading,
            ))
        }
        return out
    }

    companion object {
        fun ageText(min: Long): String = when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 48 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} days ago"
        }
    }
}
