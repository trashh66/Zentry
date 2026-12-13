package com.roadalert

import java.io.Reader
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** A directed road graph in compressed form */
class RoadGraph(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val first: IntArray,
    val edgeTo: IntArray,
    val edgeSec: FloatArray,
    val edgeLen: FloatArray,
    val edgeName: IntArray,
    val names: Array<String>,
    val maxSpeed: Double,
    val main: BooleanArray,
    val edgeHighway: BooleanArray = BooleanArray(edgeTo.size),
    val edgeTwist: FloatArray = FloatArray(edgeTo.size),
    val edgeLimit: ByteArray = ByteArray(edgeTo.size),
) {
    /** The edge's speed limit in km/h, or 0 if not known */
    fun limitKmh(edge: Int) = SpeedZones.kmh(edgeLimit[edge].toInt() and 0xFF)
    val size get() = lat.size

    val minCos: Double by lazy { var m = 0.0; for (v in lat) m = max(m, kotlin.math.abs(v)); cos(Math.toRadians(m)) }
    val edgeCount get() = edgeTo.size

    private val cell = 0.01
    private val grid: Map<Long, IntArray> by lazy {
        val m = HashMap<Long, MutableList<Int>>()
        for (i in 0 until size) if (main[i]) m.getOrPut(key(lat[i], lon[i])) { ArrayList() }.add(i)
        m.mapValues { it.value.toIntArray() }
    }

    private fun key(la: Double, lo: Double) = keyOf(kotlin.math.floor(la / cell).toLong(), kotlin.math.floor(lo / cell).toLong())
    private fun keyOf(cy: Long, cx: Long) = (cy shl 32) xor (cx and 0xffffffffL)

    /** Closest node in the main network to the point, or -1 if none within [maxMeters] */
    fun nearest(la: Double, lo: Double, maxMeters: Double = 3000.0): Int {
        val cy = kotlin.math.floor(la / cell).toLong()
        val cx = kotlin.math.floor(lo / cell).toLong()
        var best = -1
        var bestD = maxMeters
        val ring = (maxMeters / (cell * Geo.metersPerDegLon(la))).toInt().coerceIn(1, 30)
        for (r in 0..ring) {
            if (best >= 0 && (r - 1) * cell * Geo.metersPerDegLon(la) > bestD) break
            for (dy in -r..r) for (dx in -r..r) {
                if (maxOf(kotlin.math.abs(dy), kotlin.math.abs(dx)) != r) continue
                val ids = grid[keyOf(cy + dy, cx + dx)] ?: continue
                for (i in ids) {
                    val d = Geo.distance(la, lo, lat[i], lon[i])
                    if (d < bestD) { bestD = d; best = i }
                }
            }
        }
        return best
    }

    /** Nodes in a box (for matching cameras to roads) */
    fun inBox(s: Double, n: Double, w: Double, e: Double, f: (Int) -> Unit) {
        for (cy in kotlin.math.floor(s / cell).toLong()..kotlin.math.floor(n / cell).toLong())
            for (cx in kotlin.math.floor(w / cell).toLong()..kotlin.math.floor(e / cell).toLong()) {
                val ids = grid[keyOf(cy, cx)] ?: continue
                for (i in ids) if (lat[i] in s..n && lon[i] in w..e) f(i)
            }
    }

    class Builder {
        private val ids = HashMap<Long, Int>()
        private val la = DList()
        private val lo = DList()
        private val from = IList()
        private val to = IList()
        private val sec = FList()
        private val len = FList()
        private val nm = IList()
        private val hw = IList()
        private val lim = IList()
        private val seg = IList()
        private var segs = 0
        private class Way(val ids: LongArray, val lats: DoubleArray, val lons: DoubleArray, val name: String, val weight: Double, val seg0: Int)
        private val ways = ArrayList<Way>()
        private val names = ArrayList<String>()
        private val nameIdx = HashMap<String, Int>()
        private var fastest = 1.0

        private fun node(id: Long, a: Double, o: Double): Int = ids.getOrPut(id) { la.add(a); lo.add(o); la.n - 1 }

        /** Adds one OSM way */
        fun addWay(nodeIds: LongArray, lats: DoubleArray, lons: DoubleArray, speedKmh: Double, oneway: Int, name: String,
                   highway: Boolean = false, funWeight: Double = 1.0,
                   limits: ByteArray? = null,
                   tagLimit: Int = 0,
                   limitUse: Int = 0) {
            val h = if (highway) 1 else 0
            if (nodeIds.size < 2 || nodeIds.size != lats.size) return
            val seg0 = segs
            segs += nodeIds.size - 1
            ways += Way(nodeIds, lats, lons, name, funWeight, seg0)
            val mps = speedKmh / 3.6
            fastest = max(fastest, mps)
            val n = if (name.isBlank()) -1 else nameIdx.getOrPut(name) { names.add(name); names.size - 1 }
            var prev = node(nodeIds[0], lats[0], lons[0])
            for (k in 1 until nodeIds.size) {
                val cur = node(nodeIds[k], lats[k], lons[k])
                if (cur == prev) continue
                val d = Geo.distance(lats[k - 1], lons[k - 1], lats[k], lons[k])
                val official = limits?.let { it[k - 1].toInt() and 0xFF } ?: 0
                val code = if (official != 0) official else tagLimit
                var v = mps
                if (official != 0 && limitUse != 0) {
                    val byLimit = SpeedZones.kmh(official) * 0.9 / 3.6
                    v = (if (limitUse == 1) byLimit else min(byLimit, mps)).coerceAtLeast(5 / 3.6)
                    fastest = max(fastest, v)
                }
                val t = (d / v).toFloat()
                if (oneway >= 0) edge(prev, cur, t, d.toFloat(), n, h, seg0 + k - 1, code)
                if (oneway <= 0) edge(cur, prev, t, d.toFloat(), n, h, seg0 + k - 1, code)
                prev = cur
            }
        }

        private fun edge(a: Int, b: Int, t: Float, d: Float, n: Int, h: Int, sg: Int, l: Int) { from.add(a); to.add(b); sec.add(t); len.add(d); nm.add(n); hw.add(h); seg.add(sg); lim.add(l) }

        /** Winding score for every segment */
        private fun twistScores(): FloatArray {
            val out = FloatArray(segs)
            val ends = HashMap<Long, MutableList<Int>>()
            for ((i, w) in ways.withIndex()) if (w.weight > 0 && w.name.isNotBlank()) {
                ends.getOrPut(w.ids.first()) { ArrayList(2) }.add(i)
                ends.getOrPut(w.ids.last()) { ArrayList(2) }.add(i)
            }
            val uses = HashMap<Long, Int>()
            for (w in ways) for (id in w.ids) if (ends.containsKey(id)) uses[id] = (uses[id] ?: 0) + 1
            val done = BooleanArray(ways.size)
            fun bearingAt(w: Way, atStart: Boolean): Double = if (atStart) Geo.bearing(w.lats[0], w.lons[0], w.lats[1], w.lons[1])
                else Geo.bearing(w.lats[w.lats.size - 2], w.lons[w.lons.size - 2], w.lats.last(), w.lons.last())
            /** The piece that carries on from way [i] at its [atEnd] end */
            fun next(i: Int, forward: Boolean): Pair<Int, Boolean>? {
                val w = ways[i]
                val node = if (forward) w.ids.last() else w.ids.first()
                val same = ends[node]?.filter { it != i && ways[it].name == w.name } ?: return null
                if (same.size != 1 || done[same[0]]) return null
                val o = ways[same[0]]
                val flipped = if (forward) o.ids.first() != node else o.ids.last() != node
                if ((uses[node] ?: 0) > 2) {
                    val out1 = if (forward) bearingAt(w, false) else (bearingAt(w, true) + 180) % 360
                    val in2 = if (forward) (if (flipped) (bearingAt(o, false) + 180) % 360 else bearingAt(o, true))
                        else (if (flipped) bearingAt(o, true) else (bearingAt(o, false) + 180) % 360)
                    if (kotlin.math.abs(((in2 - out1 + 540) % 360) - 180) > 45) return null
                }
                return same[0] to flipped
            }
            for (start in ways.indices) {
                if (done[start]) continue
                val w0 = ways[start]
                if (w0.weight <= 0) { done[start] = true; continue }
                done[start] = true
                val chain = ArrayDeque<Pair<Int, Boolean>>()
                chain.add(start to false)
                if (w0.name.isNotBlank()) {
                    var cur = start; var rev = false
                    while (true) { val n = next(cur, !rev) ?: break; done[n.first] = true; val r = n.second != rev; chain.addLast(n.first to r); cur = n.first; rev = r }
                    cur = start; rev = false
                    while (true) { val n = next(cur, rev) ?: break; done[n.first] = true; val r = n.second != rev; chain.addFirst(n.first to r); cur = n.first; rev = r }
                }
                var total = 0
                for ((i, _) in chain) total += ways[i].lats.size - 1
                val la = DoubleArray(total + 1); val lo = DoubleArray(total + 1)
                var p = 0
                for ((i, r) in chain) {
                    val w = ways[i]; val m = w.lats.size
                    for (k in 0 until m) {
                        if (k == 0 && p > 0) continue
                        val src = if (r) m - 1 - k else k
                        la[p] = w.lats[src]; lo[p] = w.lons[src]; p++
                    }
                }
                val score = Twist.ofWay(la, lo, 1.0)
                var q = 0
                for ((i, r) in chain) {
                    val w = ways[i]; val m = w.lats.size - 1
                    for (k in 0 until m) out[w.seg0 + (if (r) m - 1 - k else k)] = (score[q + k] * w.weight).toFloat()
                    q += m
                }
            }
            return out
        }

        /** The largest part of the network in which every node can reach every other */
        private fun largestStronglyConnected(n: Int, first: IntArray, to: IntArray): BooleanArray {
            if (n == 0) return BooleanArray(0)
            val seen = BooleanArray(n)
            val order = IntArray(n); var on = 0
            val stack = IntArray(n); val next = IntArray(n)
            for (root in 0 until n) {
                if (seen[root]) continue
                var sp = 0; stack[sp] = root; next[sp] = first[root]; sp++; seen[root] = true
                while (sp > 0) {
                    val u = stack[sp - 1]
                    if (next[sp - 1] < first[u + 1]) {
                        val v = to[next[sp - 1]++]
                        if (!seen[v]) { seen[v] = true; stack[sp] = v; next[sp] = first[v]; sp++ }
                    } else { order[on++] = u; sp-- }
                }
            }
            val rFirst = IntArray(n + 1)
            for (e in to.indices) rFirst[to[e] + 1]++
            for (i in 0 until n) rFirst[i + 1] += rFirst[i]
            val rTo = IntArray(to.size); val fill = rFirst.copyOf()
            for (u in 0 until n) for (e in first[u] until first[u + 1]) rTo[fill[to[e]]++] = u
            val comp = IntArray(n) { -1 }
            var best = -1; var bestSize = 0; var c = 0
            for (k in n - 1 downTo 0) {
                val root = order[k]
                if (comp[root] >= 0) continue
                var size = 0; var sp = 0
                stack[sp++] = root; comp[root] = c
                while (sp > 0) {
                    val u = stack[--sp]; size++
                    for (e in rFirst[u] until rFirst[u + 1]) { val v = rTo[e]; if (comp[v] < 0) { comp[v] = c; stack[sp++] = v } }
                }
                if (size > bestSize) { bestSize = size; best = c }
                c++
            }
            return BooleanArray(n) { comp[it] == best }
        }

        fun build(): RoadGraph {
            val n = la.n
            val m = from.n
            val first = IntArray(n + 1)
            for (k in 0 until m) first[from.a[k] + 1]++
            for (i in 0 until n) first[i + 1] += first[i]
            val pos = first.copyOf()
            val eTo = IntArray(m); val eSec = FloatArray(m); val eLen = FloatArray(m); val eName = IntArray(m); val eHw = BooleanArray(m); val eTw = FloatArray(m); val eLim = ByteArray(m)
            val twist = twistScores()
            for (k in 0 until m) {
                val p = pos[from.a[k]]++
                eTo[p] = to.a[k]; eSec[p] = sec.a[k]; eLen[p] = len.a[k]; eName[p] = nm.a[k]; eHw[p] = hw.a[k] == 1; eTw[p] = twist[seg.a[k]]; eLim[p] = lim.a[k].toByte()
            }
            val main = largestStronglyConnected(n, first, eTo)
            return RoadGraph(la.toArray(), lo.toArray(), first, eTo, eSec, eLen, eName, names.toTypedArray(), fastest, main, eHw, eTw, eLim)
        }
    }

    private class DList { var a = DoubleArray(1024); var n = 0; fun add(v: Double) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }; fun toArray() = a.copyOf(n) }
    private class IList { var a = IntArray(1024); var n = 0; fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v } }
    private class FList { var a = FloatArray(1024); var n = 0; fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v } }
}

enum class Algorithm(val label: String) { DIJKSTRA("Dijkstra"), ASTAR("A*") }

class RouteResult(
    val algorithm: Algorithm,
    val path: IntArray,
    val seconds: Double,
    val meters: Double,
    val explored: Int,
    val settledOrder: IntArray,
    val millis: Double,
) {
    val found get() = path.isNotEmpty()
}

/** Shortest path by travel time */
object Router {
    fun route(g: RoadGraph, start: Int, end: Int, algorithm: Algorithm, penalty: ((edge: Int, from: Int, to: Int) -> Double)? = null): RouteResult {
        val t0 = System.nanoTime()
        val n = g.size
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val done = BooleanArray(n)
        val order = IList()
        val heap = MinHeap()
        val endLat = g.lat[end]; val endLon = g.lon[end]
        val astar = algorithm == Algorithm.ASTAR
        val ky = 111_000.0 * 0.995 / g.maxSpeed
        val kx = ky * g.minCos
        fun h(i: Int): Double {
            if (!astar) return 0.0
            val dy = (g.lat[i] - endLat) * ky
            val dx = (g.lon[i] - endLon) * kx
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }
        dist[start] = 0.0
        heap.push(start, h(start))
        var explored = 0
        while (heap.size > 0) {
            val u = heap.pop()
            if (done[u]) continue
            done[u] = true
            explored++
            order.add(u)
            if (u == end) break
            val du = dist[u]
            for (e in g.first[u] until g.first[u + 1]) {
                val v = g.edgeTo[e]
                if (done[v]) continue
                var c = g.edgeSec[e].toDouble()
                if (penalty != null) c += penalty(e, u, v)
                val nd = du + c
                if (nd < dist[v]) {
                    dist[v] = nd
                    prev[v] = u
                    heap.push(v, nd + h(v))
                }
            }
        }
        val ms = (System.nanoTime() - t0) / 1e6
        if (!done[end]) return RouteResult(algorithm, IntArray(0), 0.0, 0.0, explored, order.toArray(), ms)
        val path = ArrayList<Int>()
        var c = end
        while (c != -1) { path.add(c); c = prev[c] }
        path.reverse()
        var sec = 0.0; var len = 0.0
        for (k in 0 until path.size - 1) {
            val e = edgeBetween(g, path[k], path[k + 1])
            sec += g.edgeSec[e]; len += g.edgeLen[e]
        }
        return RouteResult(algorithm, path.toIntArray(), sec, len, explored, order.toArray(), ms)
    }

    /** Up to [max] other sensible routes besides [main] */
    fun alternatives(
        g: RoadGraph, start: Int, end: Int, main: RouteResult, algorithm: Algorithm,
        penalty: ((edge: Int, from: Int, to: Int) -> Double)? = null, max: Int = 2,
    ): List<RouteResult> {
        if (!main.found) return emptyList()
        fun pairs(r: RouteResult): Set<Long> {
            val s = HashSet<Long>()
            for (k in 0 until r.path.size - 1) { val a = r.path[k]; val b = r.path[k + 1]; s.add(if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()) }
            return s
        }
        fun key(a: Int, b: Int) = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()
        val routes = arrayListOf(main)
        val used = HashMap<Long, Int>().apply { for (p in pairs(main)) put(p, 1) }
        val out = ArrayList<RouteResult>()
        var factor = 0.6
        repeat(4) {
            if (out.size >= max) return out
            val f = factor
            val r = route(g, start, end, algorithm) { e, from, to ->
                val n = used[key(from, to)] ?: 0
                (penalty?.invoke(e, from, to) ?: 0.0) + n * f * g.edgeSec[e]
            }
            if (!r.found) return out
            val mine = pairs(r)
            var len = 0.0
            for (k in 0 until r.path.size - 1) len += g.edgeLen[edgeBetween(g, r.path[k], r.path[k + 1])]
            val distinct = routes.all { other ->
                val theirs = pairs(other)
                var shared = 0.0
                for (k in 0 until r.path.size - 1) if (key(r.path[k], r.path[k + 1]) in theirs) shared += g.edgeLen[edgeBetween(g, r.path[k], r.path[k + 1])]
                shared < 0.75 * len
            }
            for (p in mine) used[p] = (used[p] ?: 0) + 1
            if (distinct && r.seconds < 1.5 * main.seconds) { out += r; routes += r } else factor *= 1.6
        }
        return out
    }

    /** Fastest edge from a to b (there can be more than one where ways overlap) */
    fun edgeBetween(g: RoadGraph, a: Int, b: Int): Int {
        var best = -1
        for (e in g.first[a] until g.first[a + 1]) if (g.edgeTo[e] == b && (best < 0 || g.edgeSec[e] < g.edgeSec[best])) best = e
        return best
    }

    /** Names of the roads along a path with the distance on each */
    fun roads(g: RoadGraph, path: IntArray): List<Pair<String, Double>> {
        val out = ArrayList<Pair<String, Double>>()
        for (k in 0 until path.size - 1) {
            val e = edgeBetween(g, path[k], path[k + 1])
            val name = g.edgeName[e].let { if (it < 0) "" else g.names[it] }
            val last = out.lastOrNull()
            if (last != null && last.first == name) out[out.size - 1] = name to last.second + g.edgeLen[e]
            else out.add(name to g.edgeLen[e].toDouble())
        }
        return out
    }

    /** [a] then [b], where [b] starts at the node [a] ends on */
    fun join(g: RoadGraph, a: RouteResult, b: RouteResult): RouteResult {
        val path = IntArray(a.path.size + b.path.size - 1)
        a.path.copyInto(path); b.path.copyInto(path, a.path.size, 1)
        return RouteResult(a.algorithm, path, a.seconds + b.seconds, a.meters + b.meters, a.explored + b.explored, IntArray(0), a.millis + b.millis)
    }

    /** Driving distance (metres) from [start] to every node within [maxM], or +inf */
    fun reach(g: RoadGraph, start: Int, maxM: Double, noBack: Int = -1): DoubleArray {
        val dist = DoubleArray(g.size) { Double.POSITIVE_INFINITY }
        val heap = MinHeap()
        dist[start] = 0.0; heap.push(start, 0.0)
        while (heap.size > 0) {
            val d = heap.topPri(); val u = heap.pop()
            if (d > dist[u]) continue
            for (e in g.first[u] until g.first[u + 1]) {
                val v = g.edgeTo[e]
                if (u == start && v == noBack) continue
                val nd = d + g.edgeLen[e]
                if (nd < dist[v] && nd <= maxM) { dist[v] = nd; heap.push(v, nd) }
            }
        }
        return dist
    }

    /** Binary min-heap of (node, priority) */
    private class MinHeap {
        fun topPri() = pri[0]
        private var node = IntArray(1024)
        private var pri = DoubleArray(1024)
        var size = 0

        fun push(v: Int, p: Double) {
            if (size == node.size) { node = node.copyOf(size * 2); pri = pri.copyOf(size * 2) }
            var i = size++
            while (i > 0) {
                val parent = (i - 1) / 2
                if (pri[parent] <= p) break
                node[i] = node[parent]; pri[i] = pri[parent]; i = parent
            }
            node[i] = v; pri[i] = p
        }

        fun pop(): Int {
            val top = node[0]
            size--
            if (size > 0) {
                val v = node[size]; val p = pri[size]
                var i = 0
                while (true) {
                    var c = 2 * i + 1
                    if (c >= size) break
                    if (c + 1 < size && pri[c + 1] < pri[c]) c++
                    if (pri[c] >= p) break
                    node[i] = node[c]; pri[i] = pri[c]; i = c
                }
                node[i] = v; pri[i] = p
            }
            return top
        }
    }

    private class IList { var a = IntArray(4096); var n = 0; fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }; fun toArray() = a.copyOf(n) }
}

/** Builds Overpass API queries for the roads needed between two points */
object Overpass {
    val MIRRORS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

    private const val MAJOR = "motorway|motorway_link|trunk|trunk_link|primary|primary_link"
    private const val SECONDARY = "$MAJOR|secondary|secondary_link"
    private const val TERTIARY = "$SECONDARY|tertiary|tertiary_link"
    private const val ALL = "$TERTIARY|unclassified|residential|living_street|service|road"

    const val MAX_KM = 400.0

    val LEVEL_TYPES = listOf(MAJOR, SECONDARY, TERTIARY, "$TERTIARY|unclassified", ALL)

    /** One piece of the area to fetch roads for */
    class Area(val level: Int, val s: Double, val w: Double, val n: Double, val e: Double,
               val aroundM: Int = 0, val lat: Double = 0.0, val lon: Double = 0.0)

    /** Longer trips fetch only bigger roads in the middle */
    fun areas(aLat: Double, aLon: Double, bLat: Double, bLon: Double, scenic: Boolean = false, maxKm: Double = MAX_KM): List<Area>? {
        val km = Geo.distance(aLat, aLon, bLat, bLon) / 1000
        if (km > maxKm) return null
        val padKm = if (scenic) 6 + km * 0.35 else 3 + km * 0.2
        val padLat = padKm * 1000 / Geo.metersPerDegLat()
        val padLon = padKm * 1000 / Geo.metersPerDegLon((aLat + bLat) / 2)
        val s = min(aLat, bLat) - padLat; val w = min(aLon, bLon) - padLon
        val n = max(aLat, bLat) + padLat; val e = max(aLon, bLon) + padLon
        val parts = ArrayList<Area>()
        fun box(level: Int) { parts += Area(level, s, w, n, e) }
        fun around(m: Int, level: Int) {
            for ((la, lo) in listOf(aLat to aLon, bLat to bLon)) {
                val dLat = m / Geo.metersPerDegLat(); val dLon = m / Geo.metersPerDegLon(la)
                parts += Area(level, la - dLat, lo - dLon, la + dLat, lo + dLon, m, la, lo)
            }
        }
        if (scenic) when {
            km <= 8 -> box(4)
            km <= 80 -> { box(3); around(3000, 4) }
            km <= 200 -> { box(2); around(2500, 4) }
            else -> { box(1); around(20000, 2); around(2500, 4) }
        } else when {
            km <= 12 -> box(4)
            km <= 50 -> { box(2); around(3000, 4) }
            km <= 150 -> { box(1); around(8000, 2); around(2500, 4) }
            else -> { box(0); around(20000, 1); around(8000, 2); around(2500, 4) }
        }
        return parts
    }

    /** The Overpass query for [areas] */
    fun query(areas: List<Area>): String {
        val parts = areas.map { a ->
            val where = if (a.aroundM > 0) "around:${a.aroundM},%.6f,%.6f".format(java.util.Locale.US, a.lat, a.lon)
                else "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, a.s, a.w, a.n, a.e)
            "way[\"highway\"~\"^(${LEVEL_TYPES[a.level]})$\"][\"area\"!=\"yes\"][\"access\"!~\"^(no|private)$\"][\"motor_vehicle\"!~\"^(no|private)$\"]" +
                "[\"service\"!~\"^(parking_aisle|driveway|drive-through|emergency_access)$\"]($where);"
        }
        return "[out:json][timeout:120];(${parts.joinToString("")});out body geom qt;"
    }

    fun query(aLat: Double, aLon: Double, bLat: Double, bLon: Double, scenic: Boolean = false): String? =
        areas(aLat, aLon, bLat, bLon, scenic)?.let { query(it) }

    /** Typical driving speed, km/h, when the road has no usable maxspeed tag */
    fun defaultSpeed(highway: String) = when (highway) {
        "motorway" -> 100.0
        "trunk" -> 85.0
        "primary" -> 65.0
        "secondary" -> 55.0
        "tertiary" -> 45.0
        "motorway_link" -> 60.0
        "trunk_link" -> 50.0
        "primary_link", "secondary_link", "tertiary_link" -> 40.0
        "unclassified" -> 40.0
        "residential", "road" -> 30.0
        "living_street" -> 10.0
        "service" -> 15.0
        else -> 25.0
    }

    /** Numeric maxspeed in km/h ("60", "60 mph", "50;60"), or null */
    fun maxspeed(tag: String?): Double? {
        if (tag == null) return null
        val m = Regex("""(\d+(?:\.\d+)?)\s*(mph)?""").find(tag) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return if (m.groupValues[2] == "mph") v * 1.609344 else v
    }

    /** The road's own posted limit */
    fun limitCode(tags: Map<*, *>): Int = maxspeed(tags["maxspeed"] as? String)?.let { SpeedZones.code(Math.round(it).toInt()) } ?: 0

    /** How an official limit sets a road's driving speed */
    fun limitUse(tags: Map<*, *>): Int {
        if (tags["maxspeed"] != null) return 0
        return when (tags["highway"] as? String ?: "") {
            "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link" -> 1
            else -> 2
        }
    }

    /** 1 forward only, -1 backward only, 0 both ways */
    fun oneway(tags: Map<*, *>): Int {
        val ow = (tags["oneway"] as? String)?.lowercase()
        return when {
            ow == "-1" || ow == "reverse" -> -1
            ow == "yes" || ow == "1" || ow == "true" -> 1
            ow == "no" || ow == "false" || ow == "0" -> 0
            tags["junction"] == "roundabout" || tags["junction"] == "circular" -> 1
            tags["highway"] == "motorway" -> 1
            else -> 0
        }
    }

    /** How much a road's bends count toward a fun route */
    fun funWeight(tags: Map<*, *>): Double {
        if (tags["junction"] == "roundabout" || tags["junction"] == "circular") return 0.0
        return when (tags["highway"] as? String) {
            "primary", "secondary", "tertiary" -> 1.0
            "unclassified", "road" -> 0.85
            "trunk" -> 0.6
            "residential" -> 0.25
            else -> 0.0
        }
    }

    /** Motorways, freeways and highways (and their on/off ramps) */
    fun isHighway(tags: Map<*, *>) = (tags["highway"] as? String) in setOf("motorway", "motorway_link", "trunk", "trunk_link")

    fun speedFor(tags: Map<*, *>): Double {
        val hw = tags["highway"] as? String ?: ""
        val posted = maxspeed(tags["maxspeed"] as? String)
        return (posted?.let { it * 0.9 } ?: defaultSpeed(hw)).coerceIn(5.0, 130.0)
    }

    /** Streams an Overpass JSON answer */
    fun parse(reader: Reader): RoadGraph = parse(StreamJson(reader))

    fun parse(js: StreamJson): RoadGraph {
        val b = RoadGraph.Builder()
        js.elements { el ->
            if (el["type"] != "way") return@elements
            val tags = el["tags"] as? Map<*, *> ?: return@elements
            val nodes = (el["nodes"] as? List<*>) ?: return@elements
            val geom = (el["geometry"] as? List<*>) ?: return@elements
            if (nodes.size != geom.size) return@elements
            val ids = LongArray(nodes.size) { (nodes[it] as Double).toLong() }
            val la = DoubleArray(geom.size) { ((geom[it] as Map<*, *>)["lat"] as Double) }
            val lo = DoubleArray(geom.size) { ((geom[it] as Map<*, *>)["lon"] as Double) }
            val name = (tags["name"] as? String) ?: (tags["ref"] as? String) ?: ""
            b.addWay(ids, la, lo, speedFor(tags), oneway(tags), name, isHighway(tags), funWeight(tags), null, limitCode(tags))
        }
        return b.build()
    }
}

/** Streaming JSON reader */
class StreamJson(private val r: Reader) {
    private val buf = CharArray(65536)
    private var len = 0
    private var pos = 0
    var remark: String? = null

    private fun peek(): Char {
        if (pos == len) { len = r.read(buf); pos = 0; if (len <= 0) { len = 0; return '\u0000' } }
        return buf[pos]
    }
    private fun next(): Char { val c = peek(); pos++; return c }
    private fun ws() { while (peek().let { it == ' ' || it == '\n' || it == '\r' || it == '\t' }) pos++ }
    private fun expect(c: Char) { ws(); val got = next(); if (got != c) throw IllegalStateException("Bad map data (expected '$c', got '$got')") }

    fun elements(f: (Map<String, Any?>) -> Unit) {
        expect('{')
        ws()
        if (peek() == '}') return
        while (true) {
            ws()
            val key = str()
            expect(':')
            ws()
            if (key == "elements") {
                expect('[')
                ws()
                if (peek() == ']') next() else while (true) {
                    @Suppress("UNCHECKED_CAST")
                    (value() as? Map<String, Any?>)?.let(f)
                    ws()
                    if (next() == ']') break
                }
            } else {
                val v = value()
                if (key == "remark") remark = v as? String
            }
            ws()
            if (next() != ',') return
        }
    }

    /** For a document that is a top-level array */
    fun items(f: (Any?) -> Unit) {
        expect('[')
        ws()
        if (peek() == ']') return
        while (true) {
            f(value()); ws()
            if (next() != ',') return
        }
    }

    /** The whole document (or the next value) as maps */
    fun read(): Any? = value()

    private fun value(): Any? {
        ws()
        return when (val c = peek()) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> { repeat(4) { next() }; true }
            'f' -> { repeat(5) { next() }; false }
            'n' -> { repeat(4) { next() }; null }
            else -> if (c == '-' || c.isDigit()) num() else throw IllegalStateException("Bad map data near '$c'")
        }
    }

    private fun obj(): Map<String, Any?> {
        next()
        val m = HashMap<String, Any?>()
        ws()
        if (peek() == '}') { next(); return m }
        while (true) {
            ws(); val k = str(); expect(':'); m[k] = value(); ws()
            if (next() == '}') return m
        }
    }

    private fun arr(): List<Any?> {
        next()
        val l = ArrayList<Any?>()
        ws()
        if (peek() == ']') { next(); return l }
        while (true) {
            l.add(value()); ws()
            if (next() == ']') return l
        }
    }

    private fun str(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            val c = next()
            when (c) {
                '"' -> return sb.toString()
                '\\' -> when (val e = next()) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                    'u' -> { val h = CharArray(4) { next() }; sb.append(String(h).toInt(16).toChar()) }
                    else -> sb.append(e)
                }
                '\u0000' -> if (len == 0) throw IllegalStateException("Map data ended early") else sb.append(c)
                else -> sb.append(c)
            }
        }
    }

    private fun num(): Double {
        val sb = StringBuilder()
        while (peek().let { it.isDigit() || it == '-' || it == '+' || it == '.' || it == 'e' || it == 'E' }) sb.append(next())
        return sb.toString().toDouble()
    }
}

/** Cameras and report hot spots along a route */
object RouteCams {
    /** Edge bearing in degrees */
    fun bearing(g: RoadGraph, a: Int, b: Int) = Geo.bearing(g.lat[a], g.lon[a], g.lat[b], g.lon[b])

    /** Camera indices within [radius] m of each node */
    fun camsByNode(g: RoadGraph, cams: CameraStore, groups: Set<String>, radius: Double = 35.0): Map<Int, IntArray> {
        val out = HashMap<Int, MutableList<Int>>()
        if (g.size == 0) return emptyMap()
        var s = 90.0; var n = -90.0; var w = 180.0; var e = -180.0
        for (i in 0 until g.size) { s = min(s, g.lat[i]); n = max(n, g.lat[i]); w = min(w, g.lon[i]); e = max(e, g.lon[i]) }
        for (c in 0 until cams.size) {
            if (cams.lat[c] !in s..n || cams.lon[c] !in w..e || cams.kind(c).group !in groups) continue
            val dLat = radius / Geo.metersPerDegLat(); val dLon = radius / Geo.metersPerDegLon(cams.lat[c])
            g.inBox(cams.lat[c] - dLat, cams.lat[c] + dLat, cams.lon[c] - dLon, cams.lon[c] + dLon) { i ->
                if (Geo.distance(cams.lat[c], cams.lon[c], g.lat[i], g.lon[i]) <= radius) out.getOrPut(i) { ArrayList() }.add(c)
            }
        }
        return out.mapValues { it.value.toIntArray() }
    }

    /** True if a camera that watches [dirs] */
    fun watches(dirs: IntArray?, heading: Double) = dirs == null || dirs.any { Geo.angleDiff(it.toDouble(), heading) <= 60 }

    /** Distinct cameras a path drives past in a watched direction */
    fun onPath(g: RoadGraph, path: IntArray, byNode: Map<Int, IntArray>, cams: CameraStore): List<Int> {
        val seen = LinkedHashSet<Int>()
        for (k in 1 until path.size) {
            val list = byNode[path[k]] ?: continue
            val hdg = bearing(g, path[k - 1], path[k])
            for (c in list) if (watches(cams.dirs[c], hdg)) seen.add(c)
        }
        return seen.toList()
    }
}

/** What "avoid" adds to the cost of a road, in seconds */
object Avoid {
    const val HIGHWAY_FACTOR = 4.0
    const val POLICE_SEC = 240.0
    const val MOBILE_CAM_SEC = 120.0

    /** Nodes within [radiusM] of any of [points] (lat, lon) */
    fun zone(g: RoadGraph, points: List<Pair<Double, Double>>, radiusM: Double): BooleanArray {
        val out = BooleanArray(g.size)
        for ((lat, lon) in points) {
            val dLat = radiusM / Geo.metersPerDegLat(); val dLon = radiusM / Geo.metersPerDegLon(lat)
            g.inBox(lat - dLat, lat + dLat, lon - dLon, lon + dLon) { i -> if (Geo.distance(lat, lon, g.lat[i], g.lon[i]) <= radiusM) out[i] = true }
        }
        return out
    }

    /** The penalty for the router, or null when nothing is avoided */
    fun penalty(g: RoadGraph, highways: Boolean, police: BooleanArray?, mobileCams: BooleanArray?,
                fixedCams: ((from: Int, to: Int) -> Double)?): ((Int, Int, Int) -> Double)? {
        if (!highways && police == null && mobileCams == null && fixedCams == null) return null
        return { e, from, to ->
            var p = 0.0
            if (highways && g.edgeHighway[e]) p += g.edgeSec[e] * HIGHWAY_FACTOR
            if (police != null && police[to] && !police[from]) p += POLICE_SEC
            if (mobileCams != null && mobileCams[to] && !mobileCams[from]) p += MOBILE_CAM_SEC
            if (fixedCams != null) p += fixedCams(from, to)
            p
        }
    }
}

/** How winding a road is */
object Twist {
    private const val HALF_WINDOW = 250.0
    private const val STRAIGHT = 60.0
    private const val TWISTY = 420.0

    /** One score per segment of the way */
    fun ofWay(lats: DoubleArray, lons: DoubleArray, weight: Double): FloatArray {
        val n = lats.size
        val out = FloatArray(maxOf(0, n - 1))
        if (n < 3 || weight <= 0) return out
        val at = DoubleArray(n)
        for (k in 1 until n) at[k] = at[k - 1] + Geo.distance(lats[k - 1], lons[k - 1], lats[k], lons[k])
        val total = at[n - 1]
        if (total < 300) return out
        val bend = DoubleArray(n)
        for (k in 1 until n - 1) {
            val a = Geo.bearing(lats[k - 1], lons[k - 1], lats[k], lons[k])
            val b = Geo.bearing(lats[k], lons[k], lats[k + 1], lons[k + 1])
            bend[k] = kotlin.math.abs(((b - a + 540) % 360) - 180).coerceAtMost(100.0)
        }
        val upTo = DoubleArray(n)
        for (j in 1 until n) upTo[j] = upTo[j - 1] + bend[j]
        var jLo = 1; var jHi = 0
        for (k in 0 until n - 1) {
            val mid = (at[k] + at[k + 1]) / 2
            val lo = (mid - HALF_WINDOW).coerceAtLeast(0.0); val hi = (mid + HALF_WINDOW).coerceAtMost(total)
            while (jLo < n - 1 && at[jLo] < lo) jLo++
            while (jHi + 1 < n - 1 && at[jHi + 1] <= hi) jHi++
            val sum = if (jHi >= jLo) upTo[jHi] - upTo[jLo - 1] else 0.0
            val perKm = sum / ((hi - lo).coerceAtLeast(100.0) / 1000)
            out[k] = (((perKm - STRAIGHT) / (TWISTY - STRAIGHT)).coerceIn(0.0, 1.0) * weight).toFloat()
        }
        return out
    }
}

/** The fun route: the router is told that straight */
object FunRoute {
    const val MAX_FACTOR = 2.0
    private val strengths = listOf(0.4, 0.2, 0.1, 0.05, 0.025)

    /** Extra cost for a hop */
    fun penalty(g: RoadGraph, k: Double, base: ((Int, Int, Int) -> Double)?): (Int, Int, Int) -> Double = { e, u, v ->
        g.edgeLen[e] * k * (1.0 - g.edgeTwist[e]) + (base?.invoke(e, u, v) ?: 0.0)
    }

    class Result(val route: RouteResult, val cost: (Int, Int, Int) -> Double)

    /** The most winding route within [MAX_FACTOR] of [fastest]'s time */
    fun plan(g: RoadGraph, start: Int, end: Int, fastest: RouteResult, base: ((Int, Int, Int) -> Double)?): Result? {
        for (k in strengths) {
            val cost = penalty(g, k, base)
            val r = Router.route(g, start, end, Algorithm.ASTAR, cost)
            if (r.found && r.seconds <= fastest.seconds * MAX_FACTOR) return Result(r, cost)
        }
        return null
    }

    /** Metres of the route on properly winding road (score 0.35 or more) */
    fun windingMeters(g: RoadGraph, path: IntArray): Double {
        var m = 0.0
        for (k in 0 until path.size - 1) {
            val e = Router.edgeBetween(g, path[k], path[k + 1])
            if (e >= 0 && g.edgeTwist[e] >= 0.35f) m += g.edgeLen[e]
        }
        return m
    }
}

/** Quick re-routing after a missed turn */
object Reroute {
    class Start(
        val lead: IntArray,
        val node: Int,
        val cameFrom: Int,
    )

    fun lookahead(speedMps: Double) = (if (speedMps.isNaN()) 0.0 else speedMps * 4.0).coerceIn(60.0, 220.0)

    /** [heading] in degrees (NaN if unknown: then only the closest road counts) */
    fun startAhead(g: RoadGraph, lat: Double, lon: Double, heading: Double, speedMps: Double): Start? {
        val r = 60.0
        val dLat = r / Geo.metersPerDegLat(); val dLon = r / Geo.metersPerDegLon(lat)
        var bestE = -1; var bestU = -1; var bestD = Double.MAX_VALUE
        val k = kotlin.math.cos(Math.toRadians(lat))
        g.inBox(lat - dLat, lat + dLat, lon - dLon, lon + dLon) { u ->
            for (e in g.first[u] until g.first[u + 1]) {
                val v = g.edgeTo[e]
                val ax = g.lon[u] * k; val ay = g.lat[u]; val bx = g.lon[v] * k; val by = g.lat[v]
                val px = lon * k; val py = lat
                val dx = bx - ax; val dy = by - ay
                val len = dx * dx + dy * dy
                val t = if (len == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0.0, 1.0)
                val d = Geo.distance(lat, lon, ay + dy * t, (ax + dx * t) / k)
                if (d > 45) continue
                if (!heading.isNaN()) {
                    val b = Geo.bearing(g.lat[u], g.lon[u], g.lat[v], g.lon[v])
                    if (kotlin.math.abs(((b - heading + 540) % 360) - 180) > 55) continue
                }
                if (d < bestD) { bestD = d; bestE = e; bestU = u }
            }
        }
        if (bestE < 0) return null
        val lead = arrayListOf(bestU, g.edgeTo[bestE])
        var prev = bestU; var cur = g.edgeTo[bestE]
        var travelled = Geo.distance(lat, lon, g.lat[cur], g.lon[cur])
        val want = lookahead(speedMps)
        var name = g.edgeName[bestE]
        while (travelled < want && lead.size < 400) {
            val inB = Geo.bearing(g.lat[prev], g.lon[prev], g.lat[cur], g.lon[cur])
            var pick = -1; var pickScore = Double.MAX_VALUE
            for (e in g.first[cur] until g.first[cur + 1]) {
                val w = g.edgeTo[e]
                if (w == prev) continue
                val turn = kotlin.math.abs(((Geo.bearing(g.lat[cur], g.lon[cur], g.lat[w], g.lon[w]) - inB + 540) % 360) - 180)
                if (turn > 60) continue
                val score = turn - (if (g.edgeName[e] == name && name >= 0) 25 else 0)
                if (score < pickScore) { pickScore = score; pick = e }
            }
            if (pick < 0) break
            prev = cur; cur = g.edgeTo[pick]; name = g.edgeName[pick]
            lead.add(cur); travelled += g.edgeLen[pick]
        }
        return Start(lead.toIntArray(), cur, prev)
    }

    /** The new route: [start]'s lead, then the best way on from its end with [cost] */
    fun route(g: RoadGraph, start: Start, end: Int, cost: ((Int, Int, Int) -> Double)?): RouteResult? {
        val noUturn: (Int, Int, Int) -> Double = { e, u, v ->
            (if (u == start.node && v == start.cameFrom) 1e5 else 0.0) + (cost?.invoke(e, u, v) ?: 0.0)
        }
        val r = Router.route(g, start.node, end, Algorithm.ASTAR, noUturn)
        if (!r.found) return null
        val path = start.lead.toMutableList()
        for (i in 1 until r.path.size) path.add(r.path[i])
        var sec = 0.0; var len = 0.0
        for (i in 0 until path.size - 1) {
            val e = Router.edgeBetween(g, path[i], path[i + 1])
            if (e >= 0) { sec += g.edgeSec[e]; len += g.edgeLen[e] }
        }
        return RouteResult(Algorithm.ASTAR, path.toIntArray(), sec, len, r.explored, IntArray(0), r.millis)
    }

    /** Like [route], but by way of [stop] (a node) first */
    fun via(g: RoadGraph, start: Start, stop: Int, end: Int, cost: ((Int, Int, Int) -> Double)?): RouteResult? {
        val a = route(g, start, stop, cost) ?: return null
        val b = Router.route(g, stop, end, Algorithm.ASTAR, cost)
        return if (b.found) Router.join(g, a, b) else null
    }
}
