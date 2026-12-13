package com.roadalert

import android.content.Context
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Route planning: takes the roads from the map built into the app */
object Nav {
    const val UA = "Zentry/3.14.1 (Android; +https://github.com/trashh66/Zentry)"

    enum class Mode(val label: String) { ASTAR("A*"), DIJKSTRA("Dijkstra"), COMPARE("Compare") }

    class Plan(
        val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val toName: String,
        val graph: RoadGraph,
        val main: RouteResult,
        val other: RouteResult?,
        val cams: List<Int>,
        val hotSpots: Int,
        val avoid: Boolean,
        val downloadMs: Long,
        val bytes: Long,
        val alts: List<RouteResult> = emptyList(),
        val cost: ((Int, Int, Int) -> Double)? = null,
        val isFun: Boolean = false,
        val fastestSec: Double = main.seconds,
        val builtIn: Boolean = false,
        val stop: Station? = null,
    ) {
        val routes get() = listOf(main) + alts
        /** "Via Pacific Hwy, Epping Rd" for a route */
        fun via(r: RouteResult) = Guidance.via(graph, r.path)
        /** Cameras along a route that watch your direction (indices into CameraDb.store) */
        fun camsOn(r: RouteResult): List<Int> = if (r === main) cams else {
            val store = CameraDb.store
            if (store == null) emptyList() else RouteCams.onPath(graph, r.path, RouteCams.camsByNode(graph, store, groupsUsed), store)
        }
        internal var groupsUsed: Set<String> = emptySet()
        var traffic: TrafficInfo? = null
    }

    /** Incidents the route passes */
    class TrafficInfo(val passes: List<Incident>, val avoided: Int, val closuresAvoided: Int)

    @Volatile var plan: Plan? = null
    @Volatile var busy = false
    private val worker = Executors.newSingleThreadExecutor()

    private var lastQuery: String? = null
    private var lastGraph: RoadGraph? = null
    private var lastSpanM = 0.0
    private var lastFun = false

    const val BUILT_IN_MAX_KM = 1500.0

    private var pack: RoadSet? = null
    private var packTried = false

    /** The road maps on the phone */
    fun roads(c: Context): RoadSet? = synchronized(this) {
        if (!packTried) {
            packTried = true
            val t0 = System.currentTimeMillis()
            pack = runCatching { Maps.open(c.applicationContext) }.onFailure { Logs.w("Route", "road maps won't open", it) }.getOrNull()
            pack?.let { Logs.i("Route", "${it.maps.size} road map(s) opened in ${System.currentTimeMillis() - t0} ms: ${it.maps.joinToString { m -> m.name }}") }
        }
        pack
    }

    /** Opens the road map again */
    fun reloadRoads() = synchronized(this) { packTried = false; pack = null; lastGraph = null; lastQuery = null; RoadLimits.reset() }

    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun mode(c: Context) = runCatching { Mode.valueOf(sp(c).getString("routeMode", null)!!) }.getOrDefault(Mode.ASTAR)
    fun setMode(c: Context, m: Mode) = sp(c).edit().putString("routeMode", m.name).apply()
    /** Route options */
    fun avoid(c: Context, key: String) = sp(c).getBoolean(key, false)
    fun setAvoid(c: Context, key: String, v: Boolean) = sp(c).edit().putBoolean(key, v).apply()
    val AVOID_KEYS = listOf("avoidCams" to "Speed cameras", "avoidPolice" to "Police", "avoidHighways" to "Highways")
    fun avoidingAny(c: Context) = AVOID_KEYS.any { avoid(c, it.first) }
    val ROUTE_CHIPS = listOf("funRoute" to "Fun route") + AVOID_KEYS.map { (k, n) -> k to "Avoid ${n.lowercase()}" }
    fun funRoute(c: Context) = avoid(c, "funRoute")

    /** Plans a route on a background thread */
    fun plan(
        ctx: Context, fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, toName: String,
        progress: (String) -> Unit, done: (Plan?, String?) -> Unit, alternatives: Boolean = true,
        via: Station? = null,
    ) {
        val app = ctx.applicationContext
        busy = true
        worker.execute {
            try {
                val wantFun = funRoute(app)
                val roads = roads(app)
                val builtIn = roads != null && roads.covers(fromLat, fromLon) && roads.covers(toLat, toLon) && (via == null || roads.covers(via.lat, via.lon))
                val maxKm = if (builtIn) BUILT_IN_MAX_KM else Overpass.MAX_KM
                val tooFar = "That's too far to plan here (limit ${maxKm.toInt()} km in a straight line)."
                val areas = if (via == null) Overpass.areas(fromLat, fromLon, toLat, toLon, wantFun, maxKm) ?: return@execute done(null, tooFar)
                    else (Overpass.areas(fromLat, fromLon, via.lat, via.lon, false, maxKm) ?: return@execute done(null, tooFar)) +
                        (Overpass.areas(via.lat, via.lon, toLat, toLon, false, maxKm) ?: return@execute done(null, tooFar))
                val q = Overpass.query(areas)
                var bytes = 0L
                val t0 = System.currentTimeMillis()
                val have = lastGraph
                val reuse = have != null && via == null && (q == lastQuery || ((!wantFun || lastFun) && have.nearest(fromLat, fromLon, 250.0) >= 0 && have.nearest(toLat, toLon, 250.0) >= 0 &&
                    Geo.distance(fromLat, fromLon, toLat, toLon) < 0.8 * lastSpanM))
                val g = if (reuse) have!! else {
                    lastGraph = null
                    val got = if (builtIn) {
                        progress("Loading roads…")
                        roads!!.load(areas).also { Logs.i("Route", "built-in roads: ${it.size} points in ${System.currentTimeMillis() - t0} ms") }
                    } else download(q, progress) { bytes = it }
                    got.also { lastQuery = q; lastGraph = it; lastFun = wantFun; lastSpanM = Geo.distance(fromLat, fromLon, toLat, toLon) + 3000 }
                }
                val dlMs = System.currentTimeMillis() - t0
                if (Traffic.enabled(app)) { progress("Checking live traffic…"); runCatching { Traffic.refresh(app) } }
                progress("Finding the fastest route…")
                val s = g.nearest(fromLat, fromLon)
                val e = g.nearest(toLat, toLon)
                if (s < 0) return@execute done(null, "No road found near the start.")
                if (e < 0) return@execute done(null, "No road found near the destination.")

                val c = costs(app, g)
                val store = c.store; val groups = c.groups; val byNode = c.byNode; val avoid = c.avoid; val hot = c.hot; val penalty = c.penalty
                Logs.i("Route", "planning to $toName" + (if (via != null) " via ${via.name}" else "") + "; avoiding " + c.avoiding)
                if (via != null) {
                    val v = g.nearest(via.lat, via.lon, 300.0)
                    if (v < 0) return@execute done(null, "No road found near ${via.name}.")
                    val a = Router.route(g, s, v, Algorithm.ASTAR, penalty)
                    val b = Router.route(g, v, e, Algorithm.ASTAR, penalty)
                    if (!a.found || !b.found) return@execute done(null, "No route found by way of ${via.name}.")
                    val r = Router.join(g, a, b)
                    val cams = if (store != null) RouteCams.onPath(g, r.path, byNode, store) else emptyList()
                    val p = Plan(fromLat, fromLon, toLat, toLon, toName, g, r, null, cams, r.path.count { it in hot }, avoid, dlMs, bytes,
                        cost = penalty, builtIn = builtIn, stop = via)
                    p.groupsUsed = groups
                    p.traffic = c.traffic?.effect?.let { TrafficInfo(it.on(r.path), 0, 0) }
                    return@execute done(p, null)
                }
                val mode = mode(app)
                if (mode == Mode.COMPARE) {
                    Router.route(g, s, e, Algorithm.DIJKSTRA, penalty); Router.route(g, s, e, Algorithm.ASTAR, penalty)
                }
                val other = if (mode == Mode.COMPARE) Router.route(g, s, e, Algorithm.DIJKSTRA, penalty) else null
                val main = Router.route(g, s, e, if (mode == Mode.DIJKSTRA) Algorithm.DIJKSTRA else Algorithm.ASTAR, penalty)
                if (!main.found) return@execute done(null, "No route found between those points.")
                val cams = if (store != null) RouteCams.onPath(g, main.path, byNode, store) else emptyList()
                val hotOnRoute = main.path.count { it in hot }
                if (wantFun) {
                    progress("Looking for winding roads…")
                    val f = FunRoute.plan(g, s, e, main, penalty)
                    val bendy = f?.let { FunRoute.windingMeters(g, it.route.path) } ?: 0.0
                    Logs.i("Route", "fun route: " + (if (f == null) "none" else "${(f.route.seconds / 60).toInt()} min vs ${(main.seconds / 60).toInt()} min, ${bendy.toInt()} m winding"))
                    if (f != null && !f.route.path.contentEquals(main.path)) {
                        val fc = if (store != null) RouteCams.onPath(g, f.route.path, byNode, store) else emptyList()
                        val p = Plan(fromLat, fromLon, toLat, toLon, toName, g, f.route, null, fc, f.route.path.count { it in hot }, avoid, dlMs, bytes,
                            listOf(main), f.cost, isFun = true, fastestSec = main.seconds, builtIn = builtIn)
                        p.groupsUsed = groups
                        p.traffic = c.traffic?.effect?.let { TrafficInfo(it.on(f.route.path), 0, 0) }
                        plan = p
                        return@execute done(p, null)
                    }
                }
                if (alternatives) progress("Finding other routes…")
                val alts = if (alternatives) runCatching { Router.alternatives(g, s, e, main, main.algorithm, penalty) }.getOrDefault(emptyList()) else emptyList()
                val p = Plan(fromLat, fromLon, toLat, toLon, toName, g, main, other, cams, hotOnRoute, avoid, dlMs, bytes, alts, penalty, builtIn = builtIn)
                p.groupsUsed = groups
                p.traffic = c.trafficOn(g, main, s, e)
                plan = p
                done(p, null)
            } catch (t: Throwable) {
                Logs.e("Zentry", "route planning failed", t)
                done(null, t.message ?: t.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    private class Costs(
        val penalty: ((Int, Int, Int) -> Double)?, val store: CameraStore?, val groups: Set<String>,
        val byNode: Map<Int, IntArray>, val avoid: Boolean, val avoiding: String, val hot: Set<Int>,
        val base: ((Int, Int, Int) -> Double)? = null, val traffic: Traffic.Holder? = null,
    ) {
        /** What live traffic changes about [r] */
        fun trafficOn(g: RoadGraph, r: RouteResult, s: Int, e: Int): TrafficInfo? {
            val eff = traffic?.effect ?: return null
            val passes = eff.on(r.path)
            val plain = runCatching { Router.route(g, s, e, Algorithm.ASTAR, base) }.getOrNull()
            val missed = if (plain == null || !plain.found) emptyList() else eff.on(plain.path).filter { it !in passes }
            val now = System.currentTimeMillis()
            return TrafficInfo(passes, missed.size, missed.count { it.closedAt(now) })
        }
    }

    /** What the router adds to each hop for your avoid options, on graph [g] */
    private fun costs(app: Context, g: RoadGraph): Costs {
        val store = CameraDb.store
        val groups = Prefs.groups(app)
        val byNode = if (store != null) RouteCams.camsByNode(g, store, groups) else emptyMap()
        val avCams = avoid(app, "avoidCams")
        val avPolice = avoid(app, "avoidPolice")
        val avHighways = avoid(app, "avoidHighways")
        val now = System.currentTimeMillis()
        fun live(k: CrowdKind) = WzSabre.alerts.filter { it.kind == k && now - (it.confirmTime ?: it.reportTime) < 2 * 3600_000L }.map { it.lat to it.lon }
        fun mine(t: ReportType, days: Int) = ReportDb.get(app).recent(days).filter { it.type == t }.map { it.lat to it.lon }
        val policeZone = if (!avPolice) null else Avoid.zone(g, live(CrowdKind.POLICE) + mine(ReportType.POLICE, 30), 250.0)
        val mobileZone = if (!avCams) null else Avoid.zone(g, live(CrowdKind.MOBILE_CAMERA) + mine(ReportType.MOBILE_CAMERA, 30), 200.0)
        val fixed: ((Int, Int) -> Double)? = if (!avCams || store == null) null else { from, to ->
            var p = 0.0
            val list = byNode[to]
            if (list != null) {
                val hdg = RouteCams.bearing(g, from, to)
                for (c in list) if (RouteCams.watches(store.dirs[c], hdg)) p += 90.0
            }
            p
        }
        val base = Avoid.penalty(g, avHighways, policeZone, mobileZone, fixed)
        val holder = if (Traffic.enabled(app)) Traffic.holder(app, g) else null
        val penalty: ((Int, Int, Int) -> Double)? = if (holder == null) base else { e, from, to ->
            (base?.invoke(e, from, to) ?: 0.0) + (holder.effect?.edgePen?.get(e) ?: 0.0)
        }
        val names = listOfNotNull("cameras".takeIf { avCams }, "police".takeIf { avPolice }, "highways".takeIf { avHighways },
            holder?.effect?.let { "${it.incidents.size} traffic incidents" })
        return Costs(penalty, store, groups, byNode, names.isNotEmpty(), names.joinToString(" ").ifEmpty { "nothing" }, hotSpotNodes(app, g), base, holder)
    }

    /** A plan from where you're driving, carrying on the way you're going */
    fun planDriving(
        ctx: Context, f: Fix, heading: Double, stop: Station?, toLat: Double, toLon: Double, toName: String,
    ): Plan? {
        val app = ctx.applicationContext
        val roads = roads(app) ?: return null
        if (!roads.covers(f.lat, f.lon) || !roads.covers(toLat, toLon) || (stop != null && !roads.covers(stop.lat, stop.lon))) return null
        val t0 = System.currentTimeMillis()
        val areas = (if (stop == null) Overpass.areas(f.lat, f.lon, toLat, toLon, false, BUILT_IN_MAX_KM) ?: return null
            else (Overpass.areas(f.lat, f.lon, stop.lat, stop.lon, false, BUILT_IN_MAX_KM) ?: return null) +
                (Overpass.areas(stop.lat, stop.lon, toLat, toLon, false, BUILT_IN_MAX_KM) ?: return null)) +
            Fuel.localAreas(f.lat, f.lon).take(1)
        val g = roads.load(areas)
        val loadMs = System.currentTimeMillis() - t0
        val c = costs(app, g)
        val e = g.nearest(toLat, toLon)
        if (e < 0) return null
        val v = if (stop != null) g.nearest(stop.lat, stop.lon, 300.0).also { if (it < 0) return null } else -1
        val ahead = Reroute.startAhead(g, f.lat, f.lon, heading, f.speedMps)
        val r = if (ahead != null) {
            if (v >= 0) Reroute.via(g, ahead, v, e, c.penalty) else Reroute.route(g, ahead, e, c.penalty)
        } else {
            val s = g.nearest(f.lat, f.lon).takeIf { it >= 0 } ?: return null
            if (v >= 0) {
                val a = Router.route(g, s, v, Algorithm.ASTAR, c.penalty); val b = Router.route(g, v, e, Algorithm.ASTAR, c.penalty)
                if (a.found && b.found) Router.join(g, a, b) else null
            } else Router.route(g, s, e, Algorithm.ASTAR, c.penalty).takeIf { it.found }
        } ?: return null
        val cams = if (c.store != null) RouteCams.onPath(g, r.path, c.byNode, c.store) else emptyList()
        Logs.i("Route", "driving plan to $toName" + (if (stop != null) " via ${stop.name}" else "") + ": ${(r.seconds / 60).toInt()} min, roads in $loadMs ms")
        return Plan(f.lat, f.lon, toLat, toLon, toName, g, r, null, cams, r.path.count { it in c.hot }, c.avoid, loadMs, 0,
            cost = c.penalty, builtIn = true, stop = stop).also { it.groupsUsed = c.groups; it.traffic = c.traffic?.effect?.let { eff -> TrafficInfo(eff.on(r.path), 0, 0) } }
    }

    /** Graph nodes within 150 m of a recent report (police / mobile camera / hazard) */
    private fun hotSpotNodes(c: Context, g: RoadGraph): Set<Int> {
        val out = HashSet<Int>()
        for (r in ReportDb.get(c).recent(Prefs.reportDays(c))) {
            val dLat = 150 / Geo.metersPerDegLat(); val dLon = 150 / Geo.metersPerDegLon(r.lat)
            g.inBox(r.lat - dLat, r.lat + dLat, r.lon - dLon, r.lon + dLon) { i ->
                if (Geo.distance(r.lat, r.lon, g.lat[i], g.lon[i]) <= 150) out.add(i)
            }
        }
        return out
    }

    /** Tries each Overpass server in turn */
    private fun download(query: String, progress: (String) -> Unit, size: (Long) -> Unit): RoadGraph {
        var last: Exception? = null
        for ((n, url) in Overpass.MIRRORS.withIndex()) {
            val host = URL(url).host
            progress(if (n == 0) "Downloading roads from OpenStreetMap…" else "Trying another map server ($host)…")
            try {
                val con = URL(url).openConnection() as HttpURLConnection
                con.connectTimeout = 15_000
                con.readTimeout = 130_000
                con.requestMethod = "POST"
                con.doOutput = true
                con.setRequestProperty("User-Agent", UA)
                con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                con.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
                val code = con.responseCode
                if (code != 200) { con.disconnect(); last = Exception("$host answered $code"); continue }
                var count = 0L
                var shown = 0L
                val counted = object : java.io.FilterInputStream(con.inputStream) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val r = super.read(b, off, len)
                        if (r > 0) {
                            count += r
                            if (count - shown > 500_000) { shown = count; progress("Downloading roads… %.1f MB".format(count / 1e6)) }
                        }
                        return r
                    }
                }
                val js = StreamJson(InputStreamReader(counted.buffered(), Charsets.UTF_8))
                val g = Overpass.parse(js)
                con.disconnect()
                size(count)
                if (g.size == 0) {
                    last = Exception(js.remark ?: "$host returned no roads")
                    continue
                }
                return g
            } catch (e: Exception) {
                Logs.w("Zentry", "Overpass $host failed", e)
                last = Exception("$host: ${e.message}")
            }
        }
        throw Exception("Couldn't download the roads. ${last?.message ?: ""}".trim())
    }

    /** Address / place search */
    fun search(q: String, nearLat: Double?, nearLon: Double?): List<Place> {
        var url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&q=" + URLEncoder.encode(q, "UTF-8")
        if (nearLat != null && nearLon != null) {
            url += "&viewbox=%.4f,%.4f,%.4f,%.4f".format(java.util.Locale.US, nearLon - 1.5, nearLat + 1.5, nearLon + 1.5, nearLat - 1.5)
        }
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000
        con.readTimeout = 20_000
        con.setRequestProperty("User-Agent", UA)
        val text = con.inputStream.bufferedReader().use { it.readText() }
        val list = MiniJson(text).parseValue() as? List<*> ?: return emptyList()
        return list.mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            val lat = (m["lat"] as? String)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = (m["lon"] as? String)?.toDoubleOrNull() ?: return@mapNotNull null
            Place.fromSearch(m["display_name"] as? String ?: "$lat, $lon", lat, lon, "result")
        }
    }

    /** Suggestions while you type, from Photon */
    fun suggest(q: String, nearLat: Double?, nearLon: Double?): List<Place> {
        var url = "https://photon.komoot.io/api/?limit=7&lang=en&q=" + URLEncoder.encode(q, "UTF-8")
        if (nearLat != null && nearLon != null) url += "&lat=%.4f&lon=%.4f".format(java.util.Locale.US, nearLat, nearLon)
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 6_000
        con.readTimeout = 8_000
        con.setRequestProperty("User-Agent", UA)
        return parsePhoton(con.inputStream.bufferedReader().use { it.readText() })
    }

    /** Photon's answer (GeoJSON) as places */
    fun parsePhoton(text: String): List<Place> {
        val root = MiniJson(text).parseValue() as? Map<*, *> ?: return emptyList()
        val out = ArrayList<Place>()
        for (o in root["features"] as? List<*> ?: emptyList<Any>()) {
            val f = o as? Map<*, *> ?: continue
            val pr = f["properties"] as? Map<*, *> ?: continue
            val c = (f["geometry"] as? Map<*, *>)?.get("coordinates") as? List<*> ?: continue
            val lon = (c.getOrNull(0) as? Number)?.toDouble() ?: continue
            val lat = (c.getOrNull(1) as? Number)?.toDouble() ?: continue
            fun p(k: String) = (pr[k] as? String)?.takeIf { it.isNotBlank() }
            val street = listOfNotNull(p("housenumber"), p("street")).joinToString(" ").takeIf { it.isNotBlank() }
            val name = p("name") ?: street ?: p("district") ?: p("city") ?: continue
            val where = listOfNotNull(street?.takeIf { it != name }, p("district")?.takeIf { it != name }, p("city")?.takeIf { it != name }, p("state"))
                .distinct().take(3).joinToString(", ")
            val place = Place(name, where, lat, lon, "result")
            if (out.none { it.name == place.name && it.same(place) }) out += place
        }
        return out
    }
}
