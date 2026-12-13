package com.roadalert

import java.nio.ByteBuffer

/** The road map built into the app */
data class Station(val lat: Double, val lon: Double, val name: String, val brand: String?)

class RoadPack(buffer: ByteBuffer) {
    private val buf: ByteBuffer = buffer.duplicate()
    val dataTime: Long
    val south: Double; val west: Double; val north: Double; val east: Double
    private val tile: Int
    private val rows: Int
    private val cols: Int
    private val levels: Int
    private val s0: Int
    private val w0: Int
    private val oWays: Int
    private val oTable: Int
    private val oLists: Int
    private val names: Array<String>
    private val styleSpeed: DoubleArray
    private val styleOneway: IntArray
    private val styleHighway: BooleanArray
    private val styleFun: DoubleArray
    val stations: List<Station>
    private val version: Int
    private val oSchools: Int
    private val styleLimit: IntArray
    private val styleUse: IntArray
    val schools: SpeedZones.Schools by lazy {
        if (oSchools < 0) SpeedZones.Schools.NONE
        else runCatching { SpeedZones.readSchools(buf.duplicate().also { it.position(oSchools) }) }.getOrElse { SpeedZones.Schools.NONE }
    }
    val hasLimits get() = version >= 3

    init {
        val b = buf
        b.position(0)
        val magic = ByteArray(4).also { b.get(it) }
        require(String(magic, Charsets.US_ASCII) == "ZRD1") { "Not a Zentry road file" }
        version = b.int
        require(version in 1..3) { "Unsupported road file version $version" }
        dataTime = b.long
        val s = b.int; val w = b.int; val n = b.int; val e = b.int
        south = s / 1e6; west = w / 1e6; north = n / 1e6; east = e / 1e6
        tile = b.int; rows = b.int; cols = b.int; levels = b.int
        val oStrings = b.long.toInt(); val oStyles = b.long.toInt()
        oWays = b.long.toInt(); oTable = b.long.toInt(); oLists = b.long.toInt()
        val oFuel = if (version >= 2) b.long.toInt() else -1
        oSchools = if (version >= 3) b.long.toInt() else -1
        s0 = Math.floorDiv(s, tile) * tile
        w0 = Math.floorDiv(w, tile) * tile

        b.position(oStrings)
        val strings = Array(uv(b)) {
            val len = uv(b)
            val bytes = ByteArray(len); b.get(bytes)
            String(bytes, Charsets.UTF_8)
        }
        names = strings
        b.position(oStyles)
        val count = uv(b)
        styleSpeed = DoubleArray(count); styleOneway = IntArray(count); styleHighway = BooleanArray(count); styleFun = DoubleArray(count)
        styleLimit = IntArray(count); styleUse = IntArray(count)
        for (i in 0 until count) {
            val tags = HashMap<String, String>()
            repeat(uv(b)) { val k = strings[uv(b)]; tags[k] = strings[uv(b)] }
            styleSpeed[i] = Overpass.speedFor(tags)
            styleOneway[i] = Overpass.oneway(tags)
            styleHighway[i] = Overpass.isHighway(tags)
            styleFun[i] = Overpass.funWeight(tags)
            styleLimit[i] = Overpass.limitCode(tags)
            styleUse[i] = Overpass.limitUse(tags)
        }
        if (oFuel >= 0) {
            b.position(oFuel)
            val n = uv(b)
            var la = 0; var lo = 0
            stations = List(n) {
                la += zv(b); lo += zv(b)
                val nm = uv(b); val br = uv(b)
                Station(la / 1e6, lo / 1e6, if (nm == 0) "Petrol station" else strings[nm - 1], if (br == 0) null else strings[br - 1])
            }
        } else stations = emptyList()
    }

    /** Petrol stations within [radiusM] of a point, nearest first */
    fun stationsNear(lat: Double, lon: Double, radiusM: Double): List<Station> {
        val dLat = radiusM / Geo.metersPerDegLat()
        var lo = 0; var hi = stations.size
        while (lo < hi) { val m = (lo + hi) / 2; if (stations[m].lat < lat - dLat) lo = m + 1 else hi = m }
        val out = ArrayList<Station>()
        var i = lo
        while (i < stations.size && stations[i].lat <= lat + dLat) {
            val st = stations[i]
            if (Geo.distance(lat, lon, st.lat, st.lon) <= radiusM) out.add(st)
            i++
        }
        return out.sortedBy { Geo.distance(lat, lon, it.lat, it.lon) }
    }

    /** True if the point is inside the area the file covers */
    fun covers(lat: Double, lon: Double) = lat in south..north && lon in west..east

    /** True if the file's rectangle touches the area */
    fun touches(a: Overpass.Area) = a.n >= south && a.s <= north && a.e >= west && a.w <= east

    /** Roads of each area's level or bigger inside it, as one graph */
    fun load(areas: List<Overpass.Area>): RoadGraph = RoadGraph.Builder().also { loadInto(areas, it, null) }.build()

    /** Adds the roads [load] would give to [builder] */
    fun loadInto(areas: List<Overpass.Area>, builder: RoadGraph.Builder, shared: HashSet<Long>?) {
        val b = buf.duplicate()
        var picks = LongArray(4096); var n = 0
        for ((ai, a) in areas.withIndex()) {
            for (r in row(a.s)..row(a.n)) for (c in col(a.w)..col(a.e)) {
                b.position(oTable + 4 * (r * cols + c))
                b.position(oLists + b.int)
                for (level in 0..minOf(a.level, levels - 1)) {
                    var off = 0
                    repeat(uv(b)) {
                        off += uv(b)
                        if (n == picks.size) picks = picks.copyOf(n * 2)
                        picks[n++] = (off.toLong() shl 8) or ai.toLong()
                    }
                }
            }
        }
        java.util.Arrays.sort(picks, 0, n)
        var ids = LongArray(256); var la = DoubleArray(256); var lo = DoubleArray(256); var lim = ByteArray(256)
        val wanted = ArrayList<Overpass.Area>()
        var i = 0
        while (i < n) {
            val off = (picks[i] ushr 8).toInt()
            wanted.clear()
            while (i < n && (picks[i] ushr 8).toInt() == off) { wanted.add(areas[(picks[i] and 0xFF).toInt()]); i++ }
            b.position(oWays + off)
            val style = uv(b)
            val name = uv(b)
            val count = uv(b)
            if (count > ids.size) { ids = LongArray(count); la = DoubleArray(count); lo = DoubleArray(count); lim = ByteArray(count) }
            var id = 0L; var y = 0; var x = 0
            var inside = false
            for (k in 0 until count) {
                id += zv(b); y += zv(b); x += zv(b)
                ids[k] = id; la[k] = y / 1e6; lo[k] = x / 1e6
                if (!inside) for (a in wanted) if (within(a, la[k], lo[k])) { inside = true; break }
            }
            var limits: ByteArray? = null
            if (version >= 3) {
                val nRuns = uv(b)
                if (nRuns > 0 && inside) {
                    var k = 0
                    repeat(nRuns) { val c = uv(b); val code = uv(b); repeat(c) { if (k < count - 1) lim[k++] = code.toByte() } }
                    limits = lim.copyOf(count - 1)
                } else repeat(nRuns * 2) { uv(b) }
            }
            if (!inside) continue
            if (shared != null) {
                for (k in 0 until count) ids[k] = placeId(la[k], lo[k])
                if (!shared.add(wayKey(ids, count, styleOneway[style]))) continue
            }
            builder.addWay(ids.copyOf(count), la.copyOf(count), lo.copyOf(count), styleSpeed[style], styleOneway[style],
                if (name == 0) "" else names[name - 1], styleHighway[style], styleFun[style], limits, styleLimit[style], styleUse[style])
        }
    }

    private fun within(a: Overpass.Area, lat: Double, lon: Double): Boolean {
        if (lat < a.s || lat > a.n || lon < a.w || lon > a.e) return false
        return a.aroundM <= 0 || Geo.distance(a.lat, a.lon, lat, lon) <= a.aroundM
    }

    private fun row(lat: Double) = (Math.floorDiv(Math.round(lat * 1e6).toInt() - s0, tile)).coerceIn(0, rows - 1)
    private fun col(lon: Double) = (Math.floorDiv(Math.round(lon * 1e6).toInt() - w0, tile)).coerceIn(0, cols - 1)

    companion object {
        /** A point known by where it is */
        fun placeId(lat: Double, lon: Double): Long =
            (Math.round(lat * 1e6) shl 32) or (Math.round(lon * 1e6) and 0xffffffffL)

        /** A road told apart by its points and direction */
        fun wayKey(ids: LongArray, count: Int, oneway: Int): Long {
            var h = 1125899906842597L xor count.toLong()
            for (k in 0 until count) h = h * 31 + ids[k]
            return h * 31 + oneway
        }

        private fun uv(b: ByteBuffer): Int {
            var r = 0; var shift = 0
            while (true) {
                val x = b.get().toInt()
                r = r or ((x and 0x7F) shl shift)
                if (x >= 0) return r
                shift += 7
            }
        }
        private fun zv(b: ByteBuffer): Int { val u = uv(b); return (u ushr 1) xor -(u and 1) }
    }
}

/** The road maps on the phone */
class RoadSet(val maps: List<Map>) {
    /** One road file and the area it stands for */
    class Map(val name: String, val pack: RoadPack, val covers: (Double, Double) -> Boolean,
              val s: Double = pack.south, val w: Double = pack.west, val n: Double = pack.north, val e: Double = pack.east) {
        fun touches(a: Overpass.Area) = a.n >= s && a.s <= n && a.e >= w && a.w <= e
    }

    /** True if the point is on one of the maps */
    fun covers(lat: Double, lon: Double) = maps.any { it.covers(lat, lon) }

    val dataTime: Long get() = maps.minOfOrNull { it.pack.dataTime } ?: 0L
    val hasLimits get() = maps.any { it.pack.hasLimits }

    val stations: List<Station> by lazy {
        if (maps.size == 1) maps[0].pack.stations
        else maps.flatMap { it.pack.stations }.distinctBy { Math.round(it.lat * 1e5) * 1_000_000_000L + Math.round(it.lon * 1e5) }.sortedBy { it.lat }
    }

    /** Petrol stations within [radiusM] of a point, nearest first */
    fun stationsNear(lat: Double, lon: Double, radiusM: Double): List<Station> {
        if (maps.size == 1) return maps[0].pack.stationsNear(lat, lon, radiusM)
        return maps.flatMap { it.pack.stationsNear(lat, lon, radiusM) }
            .distinctBy { Math.round(it.lat * 1e5) * 1_000_000_000L + Math.round(it.lon * 1e5) }
            .sortedBy { Geo.distance(lat, lon, it.lat, it.lon) }
    }

    /** School zones within [radiusM] of a point, from the map it's on */
    fun schoolsNear(lat: Double, lon: Double, radiusM: Double): SpeedZones.Schools {
        val m = maps.firstOrNull { it.covers(lat, lon) && it.pack.schools.zones.isNotEmpty() } ?: return SpeedZones.Schools.NONE
        return SpeedZones.Schools(m.pack.schools.calendars, m.pack.schools.near(lat, lon, radiusM))
    }

    /** Roads of each area's level or bigger inside it */
    fun load(areas: List<Overpass.Area>): RoadGraph {
        val used = maps.filter { m -> areas.any { m.touches(it) } }.ifEmpty { maps.take(1) }
        if (used.size == 1) return used[0].pack.load(areas)
        val b = RoadGraph.Builder()
        val shared = HashSet<Long>()
        for (m in used) m.pack.loadInto(areas, b, shared)
        return b.build()
    }
}
