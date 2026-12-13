package com.roadalert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Shader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The petrol pump drawn for the map, the button and the stop in the turn banner */
object FuelGlyph {
    /** Draws the pump in a 100 × 100 box */
    fun draw(c: Canvas, fill: Paint, stroke: Paint) {
        val body = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRoundRect(RectF(20f, 16f, 60f, 86f), 7f, 7f, Path.Direction.CW)
            addRoundRect(RectF(28f, 25f, 52f, 44f), 3f, 3f, Path.Direction.CW)
        }
        c.drawPath(body, fill)
        c.drawRoundRect(RectF(13f, 82f, 67f, 92f), 3f, 3f, fill)
        val w = stroke.strokeWidth
        stroke.strokeWidth = 6f
        val hose = Path().apply {
            moveTo(60f, 56f); lineTo(70f, 56f)
            quadTo(76f, 56f, 76f, 62f); lineTo(76f, 70f)
            quadTo(76f, 78f, 82f, 78f); quadTo(88f, 78f, 88f, 70f)
            lineTo(88f, 36f); lineTo(78f, 24f)
        }
        c.drawPath(hose, stroke)
        stroke.strokeWidth = w
        c.drawRoundRect(RectF(82f, 30f, 92f, 44f), 3f, 3f, fill)
    }

    /** A rounded square tile with the pump on it, for the map */
    fun tile(sizePx: Int, colors: IntArray, glyph: Int, rim: Int): Bitmap {
        val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val s = sizePx.toFloat()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, s, s, if (colors.size > 1) colors else intArrayOf(colors[0], colors[0]), null, Shader.TileMode.CLAMP)
        }
        val r = s * 0.24f
        val inset = s * 0.05f
        c.drawRoundRect(RectF(inset, inset, s - inset, s - inset), r, r, bg)
        c.drawRoundRect(RectF(inset, inset, s - inset, s - inset), r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = s * 0.05f; color = rim
        })
        c.save()
        c.translate(s * 0.2f, s * 0.18f); c.scale(s * 0.6f / 100f, s * 0.62f / 100f)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glyph; style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glyph; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        draw(c, fill, stroke)
        c.restore()
        return b
    }

    val GREY = intArrayOf(Color.parseColor("#9aa1ab"), Color.parseColor("#6e7580"))

    /** The station you're going to */
    fun target(tilePx: Int, colors: IntArray, glyph: Int): Bitmap {
        val size = (tilePx * 2.1f).toInt()
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val s = size.toFloat(); val mid = s / 2
        val r = s * 0.40f
        val oval = RectF(mid - r, mid - r, mid + r, mid + r)
        val w = s * 0.065f
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w + s * 0.035f; strokeCap = Paint.Cap.ROUND; color = Color.argb(150, 20, 20, 28) }
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
        c.drawCircle(mid, mid, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) })
        for (p in listOf(dark, white)) for (start in listOf(-120f, -30f, 60f, 150f)) c.drawArc(oval, start, 60f, false, p)
        val t = tile(tilePx, colors, glyph, Color.WHITE)
        c.drawBitmap(t, mid - tilePx / 2f, mid - tilePx / 2f, null)
        return b
    }
}

/** Petrol stations: where they are */
object Fuel {
    const val AHEAD_M = 7000.0
    const val SEARCH_M = 25_000.0

    class Pick(
        val station: Station,
        val meters: Double,
        val turnAround: Boolean,
        val graph: RoadGraph? = null,
        val route: RouteResult? = null,
    )

    /** Stations within [radiusM], nearest first */
    fun near(ctx: Context, lat: Double, lon: Double, radiusM: Double): List<Station> {
        val pack = Nav.roads(ctx)
        if (pack != null && pack.covers(lat, lon) && pack.stations.isNotEmpty()) return pack.stationsNear(lat, lon, radiusM)
        return online(lat, lon, radiusM)
    }

    /** The roads around you for choosing */
    fun localAreas(lat: Double, lon: Double): List<Overpass.Area> {
        fun box(level: Int, m: Double): Overpass.Area {
            val dLat = m / Geo.metersPerDegLat(); val dLon = m / Geo.metersPerDegLon(lat)
            return Overpass.Area(level, lat - dLat, lon - dLon, lat + dLat, lon + dLon)
        }
        return listOf(box(4, 9000.0), box(2, SEARCH_M))
    }

    /** The refill button: the closest station you can reach without turning round */
    fun choose(ctx: Context, f: Fix, heading: Double): Pick? {
        val pack = Nav.roads(ctx)
        if (pack != null && pack.covers(f.lat, f.lon) && pack.stations.isNotEmpty()) {
            val t0 = System.currentTimeMillis()
            val g = pack.load(localAreas(f.lat, f.lon))
            val list = pack.stationsNear(f.lat, f.lon, SEARCH_M)
            val p = pick(g, f.lat, f.lon, heading, f.speedMps, list)
            Logs.i("Fuel", "${list.size} stations around; picked ${p?.station?.name ?: "none"} " +
                "${p?.meters?.toInt() ?: 0} m${if (p?.turnAround == true) " (turning round)" else ""} in ${System.currentTimeMillis() - t0} ms")
            return p
        }
        val list = online(f.lat, f.lon, 15_000.0)
        if (list.isEmpty()) return null
        fun ahead(s: Station) = heading.isNaN() || kotlin.math.abs(((Geo.bearing(f.lat, f.lon, s.lat, s.lon) - heading + 540) % 360) - 180) < 60
        val front = list.firstOrNull { ahead(it) && Geo.distance(f.lat, f.lon, it.lat, it.lon) * 1.3 <= AHEAD_M }
        val st = front ?: list.first()
        return Pick(st, Geo.distance(f.lat, f.lon, st.lat, st.lon), front == null && !ahead(st))
    }

    /** The choice made on [g] (plain Kotlin, tested) */
    fun pick(
        g: RoadGraph, lat: Double, lon: Double, heading: Double, speedMps: Double, stations: List<Station>,
        cost: ((Int, Int, Int) -> Double)? = null,
    ): Pick? {
        if (stations.isEmpty() || g.size == 0) return null
        val snaps = stations.map { nodesNear(g, it) }
        fun best(dist: DoubleArray): Pair<Int, Double>? {
            var bi = -1; var bd = Double.POSITIVE_INFINITY
            for ((i, nodes) in snaps.withIndex()) for (n in nodes) if (dist[n] < bd) { bd = dist[n]; bi = i }
            return if (bi < 0) null else bi to bd
        }
        fun nodeFor(i: Int, dist: DoubleArray) = snaps[i].minBy { dist[it] }

        val ahead = Reroute.startAhead(g, lat, lon, heading, speedMps)
        if (ahead != null) {
            var lead = Geo.distance(lat, lon, g.lat[ahead.lead[1]], g.lon[ahead.lead[1]])
            for (k in 1 until ahead.lead.size - 1) lead += Geo.distance(g.lat[ahead.lead[k]], g.lon[ahead.lead[k]], g.lat[ahead.lead[k + 1]], g.lon[ahead.lead[k + 1]])
            val dist = Router.reach(g, ahead.node, (AHEAD_M - lead).coerceAtLeast(0.0), ahead.cameFrom)
            best(dist)?.let { (i, d) ->
                val r = Reroute.route(g, ahead, nodeFor(i, dist), cost)
                if (r != null) return Pick(stations[i], lead + d, false, g, r)
            }
        }
        val s = g.nearest(lat, lon, 150.0)
        if (s < 0) return null
        val dist = Router.reach(g, s, SEARCH_M)
        val (i, d) = best(dist) ?: return null
        val r = Router.route(g, s, nodeFor(i, dist), Algorithm.ASTAR, cost)
        if (!r.found) return null
        return Pick(stations[i], d, turnsRound(g, r.path, heading), g, r)
    }

    /** True if the route sets off more than 100° away from [heading] */
    private fun turnsRound(g: RoadGraph, path: IntArray, heading: Double): Boolean {
        if (heading.isNaN() || path.size < 2) return false
        var k = 1
        while (k < path.size - 1 && Geo.distance(g.lat[path[0]], g.lon[path[0]], g.lat[path[k]], g.lon[path[k]]) < 30) k++
        val b = Geo.bearing(g.lat[path[0]], g.lon[path[0]], g.lat[path[k]], g.lon[path[k]])
        return kotlin.math.abs(((b - heading + 540) % 360) - 180) > 100
    }

    /** The road points a station can be reached at */
    fun nodesNear(g: RoadGraph, st: Station): IntArray {
        val r = 60.0
        val dLat = r / Geo.metersPerDegLat(); val dLon = r / Geo.metersPerDegLon(st.lat)
        val out = ArrayList<Int>()
        g.inBox(st.lat - dLat, st.lat + dLat, st.lon - dLon, st.lon + dLon) { i ->
            if (g.main[i] && Geo.distance(st.lat, st.lon, g.lat[i], g.lon[i]) <= r) out.add(i)
        }
        if (out.isEmpty()) { val n = g.nearest(st.lat, st.lon, 250.0); if (n >= 0) out.add(n) }
        return out.toIntArray()
    }

    private class Cached(val lat: Double, val lon: Double, val radiusM: Double, val at: Long, val list: List<Station>)
    private var cache: Cached? = null

    @Volatile private var failedAt = 0L

    @Synchronized
    fun online(lat: Double, lon: Double, radiusM: Double): List<Station> {
        val c = cache
        if (c != null && System.currentTimeMillis() - c.at < 6 * 3600_000L && Geo.distance(lat, lon, c.lat, c.lon) + radiusM <= c.radiusM) {
            return c.list.filter { Geo.distance(lat, lon, it.lat, it.lon) <= radiusM }.sortedBy { Geo.distance(lat, lon, it.lat, it.lon) }
        }
        if (System.currentTimeMillis() - failedAt < 120_000) return emptyList()
        val fetchR = radiusM + 10_000
        val q = "[out:json][timeout:25];nwr[\"amenity\"=\"fuel\"](around:${fetchR.toInt()},$lat,$lon);out center tags;"
        for (url in Overpass.MIRRORS) {
            try {
                val con = URL(url).openConnection() as HttpURLConnection
                con.connectTimeout = 10_000; con.readTimeout = 30_000
                con.requestMethod = "POST"; con.doOutput = true
                con.setRequestProperty("User-Agent", Nav.UA)
                con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                con.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                if (con.responseCode != 200) { con.disconnect(); continue }
                val text = con.inputStream.bufferedReader().use { it.readText() }
                val list = parse(text)
                cache = Cached(lat, lon, fetchR, System.currentTimeMillis(), list)
                Logs.i("Fuel", "${list.size} stations from OpenStreetMap around $lat,$lon")
                return list.filter { Geo.distance(lat, lon, it.lat, it.lon) <= radiusM }.sortedBy { Geo.distance(lat, lon, it.lat, it.lon) }
            } catch (e: Exception) {
                Logs.w("Fuel", "Overpass ${URL(url).host} failed", e)
            }
        }
        failedAt = System.currentTimeMillis()
        return emptyList()
    }

    /** Overpass JSON (nodes, and ways/relations with a centre) to stations */
    fun parse(json: String): List<Station> {
        val root = MiniJson(json).parseValue() as? Map<*, *> ?: return emptyList()
        val els = root["elements"] as? List<*> ?: return emptyList()
        return els.mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val at = (m["center"] as? Map<*, *>) ?: m
            val la = (at["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lo = (at["lon"] as? Number)?.toDouble() ?: return@mapNotNull null
            val tags = m["tags"] as? Map<*, *> ?: emptyMap<String, String>()
            val access = tags["access"] as? String
            if (access == "private" || access == "no") return@mapNotNull null
            val brand = (tags["brand"] as? String) ?: (tags["operator"] as? String)
            Station(la, lo, (tags["name"] as? String) ?: brand ?: "Petrol station", brand)
        }
    }
}
