package com.roadalert

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** What the heat map sweep covers */
interface SweepArea {
    val south: Double
    val north: Double
    val west: Double
    val east: Double
    val centreLat: Double
    val centreLon: Double
    fun contains(lat: Double, lon: Double): Boolean

    /** True if any part of the box is (roughly) in the area */
    fun touches(s: Double, n: Double, w: Double, e: Double): Boolean {
        if (n < south || s > north || e < west || w > east) return false
        for (a in 0..4) for (b in 0..4) if (contains(s + (n - s) * a / 4, w + (e - w) * b / 4)) return true
        return false
    }
}

/** The regions picked on the "Where do you drive?" screen, as one sweep area */
class RegionsArea(private val regions: List<Region>, override val centreLat: Double, override val centreLon: Double) : SweepArea {
    override val south = regions.minOf { r -> r.lat.min() }
    override val north = regions.maxOf { r -> r.lat.max() }
    override val west = regions.minOf { r -> r.lon.min() }
    override val east = regions.maxOf { r -> r.lon.max() }
    override fun contains(lat: Double, lon: Double) = regions.any { it.contains(lat, lon) }

    /** Also true when a region is small enough to fall between the sample points */
    override fun touches(s: Double, n: Double, w: Double, e: Double): Boolean {
        if (super.touches(s, n, w, e)) return true
        return regions.any { r -> r.lat.indices.any { i -> r.lat[i] in s..n && r.lon[i] in w..e } }
    }

    companion object {
        /** Centred on the biggest region's middle, unless [atLat]/[atLon] */
        fun of(regions: List<Region>, atLat: Double? = null, atLon: Double? = null): RegionsArea? {
            if (regions.isEmpty()) return null
            if (atLat != null && atLon != null && regions.any { it.contains(atLat, atLon) }) return RegionsArea(regions, atLat, atLon)
            val big = regions.maxBy { it.areaKm2() }
            return RegionsArea(regions, big.lat.average(), big.lon.average())
        }
    }
}

/** A rough outline of New South Wales */
object Nsw : SweepArea {
    private val pts = doubleArrayOf(
        141.00, -29.00, 148.95, -29.00, 150.05, -28.60, 151.05, -28.95, 152.05, -28.30, 153.55, -28.16,
        153.70, -28.70, 153.50, -29.50, 153.30, -30.30, 153.05, -31.45, 152.60, -32.20, 152.25, -32.70,
        151.90, -32.95, 151.50, -33.35, 151.40, -33.60, 151.36, -33.85, 151.28, -34.05, 150.98, -34.45,
        150.85, -35.00, 150.30, -35.80, 150.15, -36.60, 150.05, -37.55, 148.20, -36.80, 147.00, -36.00,
        144.90, -35.90, 143.30, -34.80, 141.00, -34.00,
    )
    const val SOUTH = -37.6
    const val NORTH = -28.1
    const val WEST = 140.95
    const val EAST = 153.75
    override val south = SOUTH
    override val north = NORTH
    override val west = WEST
    override val east = EAST
    override val centreLat = -33.87
    override val centreLon = 151.21

    override fun contains(lat: Double, lon: Double): Boolean {
        var inside = false
        val n = pts.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = pts[2 * i]; val yi = pts[2 * i + 1]; val xj = pts[2 * j]; val yj = pts[2 * j + 1]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

/** One square of the sweep grid */
data class SweepCell(val depth: Int, val row: Int, val col: Int) {
    val heightDeg get() = BASE_LAT / 2.0.pow(depth)
    val widthDeg get() = BASE_LON / 2.0.pow(depth)
    val south get() = ORIGIN_LAT + row * heightDeg
    val west get() = ORIGIN_LON + col * widthDeg
    val north get() = south + heightDeg
    val east get() = west + widthDeg
    val lat get() = south + heightDeg / 2
    val lon get() = west + widthDeg / 2

    val radiusM: Double get() {
        val h = heightDeg * Geo.metersPerDegLat()
        val w = widthDeg * Geo.metersPerDegLon(lat)
        return Math.hypot(h, w) / 2 * 1.02
    }

    fun children(area: SweepArea = Nsw): List<SweepCell> = listOf(
        SweepCell(depth + 1, row * 2, col * 2), SweepCell(depth + 1, row * 2, col * 2 + 1),
        SweepCell(depth + 1, row * 2 + 1, col * 2), SweepCell(depth + 1, row * 2 + 1, col * 2 + 1),
    ).filter { area.touches(it.south, it.north, it.west, it.east) }

    val key get() = "$depth:$row:$col"

    companion object {
        const val BASE_LAT = 0.6
        const val BASE_LON = 0.72
        const val MAX_DEPTH = 4
        const val ORIGIN_LAT = Nsw.SOUTH
        const val ORIGIN_LON = Nsw.WEST

        fun parse(k: String): SweepCell? = k.split(':').takeIf { it.size == 3 }?.let { p ->
            runCatching { SweepCell(p[0].toInt(), p[1].toInt(), p[2].toInt()) }.getOrNull()
        }

        /** The starting grid: every base square that touches the area */
        fun base(area: SweepArea = Nsw): List<SweepCell> {
            val r0 = Math.floor((area.south - ORIGIN_LAT) / BASE_LAT).toInt()
            val r1 = Math.ceil((area.north - ORIGIN_LAT) / BASE_LAT).toInt()
            val c0 = Math.floor((area.west - ORIGIN_LON) / BASE_LON).toInt()
            val c1 = Math.ceil((area.east - ORIGIN_LON) / BASE_LON).toInt()
            val out = ArrayList<SweepCell>()
            for (r in r0 until r1) for (c in c0 until c1) {
                val cell = SweepCell(0, r, c)
                if (area.touches(cell.south, cell.north, cell.west, cell.east)) out += cell
            }
            return out
        }
    }
}

/** The sweep plan: which squares to ask about, in what order */
class SweepPlan(split: Set<String> = emptySet(), val area: SweepArea = Nsw) {
    private val splitKeys = HashSet(split)
    val split: Set<String> get() = splitKeys

    /** The squares one full round asks about */
    fun cells(): List<SweepCell> {
        val out = ArrayList<SweepCell>()
        fun walk(c: SweepCell) {
            if (c.key in splitKeys && c.depth < SweepCell.MAX_DEPTH) c.children(area).forEach(::walk) else out += c
        }
        SweepCell.base(area).forEach(::walk)
        return out.sortedBy { Geo.distance(area.centreLat, area.centreLon, it.lat, it.lon) }
    }

    /** Records how many alerts a square's answer had */
    fun report(cell: SweepCell, count: Int): Boolean {
        if (count >= SPLIT_AT && cell.depth < SweepCell.MAX_DEPTH && cell.key !in splitKeys) {
            splitKeys += cell.key
            return true
        }
        return false
    }

    companion object {
        const val SPLIT_AT = 120
    }
}

/** Heat map weighting and grouping, shared by your reports and collected alerts */
object Heat {
    /** Weight halves every [halfLifeDays] days */
    fun weight(ageMs: Long, halfLifeDays: Double = 90.0) = 0.5.pow(max(0L, ageMs) / (halfLifeDays * 86_400_000)).coerceIn(0.15, 1.0)

    class Point(val lat: Double, val lon: Double, val weight: Double, val count: Int)

    /** Adds up weighted points into ~[cellM] metre squares */
    fun bin(lats: DoubleArray, lons: DoubleArray, weights: DoubleArray, n: Int, cellM: Double = 150.0): List<Point> {
        if (n == 0) return emptyList()
        val dLat = cellM / Geo.metersPerDegLat()
        val dLon = cellM / (Geo.metersPerDegLat() * max(0.2, cos(Math.toRadians(if (n > 0) lats[0] else -33.0))))
        class Acc { var w = 0.0; var la = 0.0; var lo = 0.0; var c = 0 }
        val m = HashMap<Long, Acc>()
        for (i in 0 until n) {
            val k = (Math.floor(lats[i] / dLat).toLong() shl 32) xor (Math.floor(lons[i] / dLon).toLong() and 0xffffffffL)
            val a = m.getOrPut(k) { Acc() }
            a.w += weights[i]; a.la += lats[i] * weights[i]; a.lo += lons[i] * weights[i]; a.c++
        }
        return m.values.map { Point(it.la / it.w, it.lo / it.w, it.w, it.c) }
    }

    fun clampWeight(w: Double) = min(w, 50.0)
}
