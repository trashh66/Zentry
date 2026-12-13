package com.roadalert

import kotlin.math.cos

/** The map's looks */
enum class MapLook(val asset: String, val minimap: Boolean, val dark: Boolean) {
    LIGHT("minimap_light.json", true, false),
    DARK("minimap_dark.json", true, true),
    NEON("neon_style.json", false, true),
    SCANNER("scanner_style.json", true, true),
    CODE("code_style.json", true, true);

    companion object {
        /** [pref] is "theme" */
        fun pick(pref: String, systemDark: Boolean, themeMap: String = "auto"): MapLook = when (if (pref == "theme") themeMap else pref) {
            "light" -> LIGHT
            "dark" -> DARK
            "neon" -> NEON
            "scanner" -> SCANNER
            "code" -> CODE
            else -> if (systemDark) DARK else LIGHT
        }

        val OPTIONS = listOf(
            "theme" to "Match the theme", "auto" to "Match the phone (light or dark mode)", "light" to "Light", "dark" to "Dark",
            "neon" to "Neon", "scanner" to "Scanner (black and red)", "code" to "Code Rain (black and green)",
        )
    }
}

/** Follows your position along a route ([lats]/[lons] are its points in order) */
class RouteTracker(private val lats: DoubleArray, private val lons: DoubleArray) {
    private companion object {
        const val WRONG_WAY = 120.0
    }

    private val toEnd = DoubleArray(lats.size).also { d ->
        for (i in lats.size - 2 downTo 0) d[i] = d[i + 1] + Geo.distance(lats[i], lons[i], lats[i + 1], lons[i + 1])
    }
    val totalM get() = if (toEnd.isEmpty()) 0.0 else toEnd[0]
    private var seg = 0

    class Where(val segment: Int, val lat: Double, val lon: Double, val offRouteM: Double, val remainingM: Double)

    /** Snaps a position onto the route, searching near where you were last time */
    fun locate(lat: Double, lon: Double, heading: Double = Double.NaN): Where {
        if (lats.size < 2) return Where(0, lats.firstOrNull() ?: lat, lons.firstOrNull() ?: lon, 0.0, 0.0)
        var best = Double.MAX_VALUE
        var bi = seg; var bt = 0.0
        val from = (seg - 30).coerceAtLeast(0)
        val to = (seg + 400).coerceAtMost(lats.size - 2)
        fun scan(a: Int, b: Int) {
            for (i in a..b) {
                if (!heading.isNaN() && Geo.distance(lats[i], lons[i], lats[i + 1], lons[i + 1]) > 3 &&
                    Geo.angleDiff(Geo.bearing(lats[i], lons[i], lats[i + 1], lons[i + 1]), heading) > WRONG_WAY) continue
                val t = project(lat, lon, i)
                val pl = lats[i] + (lats[i + 1] - lats[i]) * t
                val po = lons[i] + (lons[i + 1] - lons[i]) * t
                val d = Geo.distance(lat, lon, pl, po)
                if (d < best) { best = d; bi = i; bt = t }
            }
        }
        scan(from, to)
        if (best > 150) scan(0, lats.size - 2)
        if (best == Double.MAX_VALUE) return locate(lat, lon)
        seg = bi
        val pl = lats[bi] + (lats[bi + 1] - lats[bi]) * bt
        val po = lons[bi] + (lons[bi + 1] - lons[bi]) * bt
        val rem = toEnd[bi + 1] + Geo.distance(pl, po, lats[bi + 1], lons[bi + 1])
        return Where(bi, pl, po, best, rem)
    }

    /** The rest of the route from a [locate] result */
    fun ahead(w: Where): Pair<DoubleArray, DoubleArray> {
        val n = lats.size - (w.segment + 1)
        val la = DoubleArray(n + 1); val lo = DoubleArray(n + 1)
        la[0] = w.lat; lo[0] = w.lon
        System.arraycopy(lats, w.segment + 1, la, 1, n); System.arraycopy(lons, w.segment + 1, lo, 1, n)
        return la to lo
    }

    /** How far along segment i */
    private fun project(lat: Double, lon: Double, i: Int): Double {
        val k = cos(Math.toRadians(lat))
        val ax = lons[i] * k; val ay = lats[i]
        val bx = lons[i + 1] * k; val by = lats[i + 1]
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        if (len == 0.0) return 0.0
        return (((lon * k - ax) * dx + (lat - ay) * dy) / len).coerceIn(0.0, 1.0)
    }
}
