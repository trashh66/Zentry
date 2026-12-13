package com.roadalert

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.StringReader
import kotlin.random.Random

class RouteTest {
    /** A city-block grid with random speeds and some one-way streets */
    private fun grid(n: Int, seed: Int): RoadGraph {
        val rnd = Random(seed)
        val b = RoadGraph.Builder()
        fun id(r: Int, c: Int) = (r * n + c).toLong()
        fun la(r: Int) = -33.9 + r * 0.0009
        fun lo(c: Int) = 151.1 + c * 0.0011
        for (r in 0 until n) for (c in 0 until n) {
            val speed = listOf(30.0, 50.0, 60.0, 80.0)[rnd.nextInt(4)]
            val ow = if (rnd.nextInt(6) == 0) 1 else 0
            if (c + 1 < n) b.addWay(longArrayOf(id(r, c), id(r, c + 1)), doubleArrayOf(la(r), la(r)), doubleArrayOf(lo(c), lo(c + 1)), speed, ow, "Row $r")
            if (r + 1 < n) b.addWay(longArrayOf(id(r, c), id(r + 1, c)), doubleArrayOf(la(r), la(r + 1)), doubleArrayOf(lo(c), lo(c)), speed, -ow, "Col $c")
        }
        return b.build()
    }

    /** Slow but obviously correct: relax every edge until nothing changes */
    private fun bellmanFord(g: RoadGraph, s: Int): DoubleArray {
        val d = DoubleArray(g.size) { Double.POSITIVE_INFINITY }
        d[s] = 0.0
        var changed = true
        while (changed) {
            changed = false
            for (u in 0 until g.size) if (d[u] < Double.POSITIVE_INFINITY) for (e in g.first[u] until g.first[u + 1]) {
                val nd = d[u] + g.edgeSec[e]
                if (nd < d[g.edgeTo[e]] - 1e-9) { d[g.edgeTo[e]] = nd; changed = true }
            }
        }
        return d
    }

    @Test
    fun dijkstraAndAStarFindTheFastestRoute() {
        for (seed in 1..5) {
            val g = grid(25, seed)
            val rnd = Random(seed * 31)
            repeat(20) {
                val s = rnd.nextInt(g.size)
                val t = rnd.nextInt(g.size)
                val truth = bellmanFord(g, s)[t]
                val d = Router.route(g, s, t, Algorithm.DIJKSTRA)
                val a = Router.route(g, s, t, Algorithm.ASTAR)
                if (truth.isInfinite()) {
                    assertFalse(d.found); assertFalse(a.found)
                } else {
                    assertEquals(truth, d.seconds, 1e-3)
                    assertEquals(truth, a.seconds, 1e-3)
                    assertEquals(s, d.path.first()); assertEquals(t, d.path.last())
                    assertTrue("A* should never explore more than Dijkstra", a.explored <= d.explored)
                }
            }
        }
    }

    @Test
    fun aStarExploresFarLessOnLongTrips() {
        val g = grid(80, 7)
        val s = 0
        val t = g.size - 1
        val d = Router.route(g, s, t, Algorithm.DIJKSTRA)
        val a = Router.route(g, s, t, Algorithm.ASTAR)
        assertEquals(d.seconds, a.seconds, 1e-3)
        assertTrue("explored A*=${a.explored} Dijkstra=${d.explored}", a.explored < d.explored)
    }

    @Test
    fun respectsOneWayStreets() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2), doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, 0.01), 100.0, 1, "One way")
        b.addWay(longArrayOf(2, 3, 1), doubleArrayOf(0.0, 0.005, 0.0), doubleArrayOf(0.01, 0.005, 0.0), 20.0, 0, "Detour")
        val g = b.build()
        for (alg in Algorithm.entries) {
            val fwd = Router.route(g, 0, 1, alg)
            assertArrayEquals(intArrayOf(0, 1), fwd.path)
            val back = Router.route(g, 1, 0, alg)
            assertArrayEquals(intArrayOf(1, 2, 0), back.path)
        }
    }

    @Test
    fun penaltySteersAroundACamera() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 3, 2), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.005, 0.01), 60.0, 0, "Fast")
        b.addWay(longArrayOf(1, 4, 2), doubleArrayOf(0.0, 0.001, 0.0), doubleArrayOf(0.0, 0.005, 0.01), 50.0, 0, "Slow")
        val g = b.build()
        val plain = Router.route(g, 0, 2, Algorithm.ASTAR)
        assertEquals(1, plain.path[1])
        val avoid = Router.route(g, 0, 2, Algorithm.ASTAR) { _, _, to -> if (to == 1) 120.0 else 0.0 }
        assertEquals(3, avoid.path[1])
        assertTrue(avoid.seconds < 120)
    }

    @Test
    fun snapsToTheMainNetwork() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2, 3), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.001, 0.002), 50.0, 0, "Main")
        b.addWay(longArrayOf(10, 11), doubleArrayOf(0.0005, 0.0005), doubleArrayOf(0.0049, 0.005), 50.0, 0, "Island")
        val g = b.build()
        val i = g.nearest(0.0005, 0.005)
        assertEquals(2, i)
        assertEquals(-1, g.nearest(1.0, 1.0, 500.0))
    }

    @Test
    fun parsesOverpassJson() {
        val json = """
            {"version":0.6,"generator":"Overpass API","osm3s":{"copyright":"x \"quoted\""},
             "elements":[
              {"type":"way","id":1,"bounds":{"minlat":0},"nodes":[10,11,12],
               "geometry":[{"lat":-33.0,"lon":151.0},{"lat":-33.001,"lon":151.0},{"lat":-33.002,"lon":151.0}],
               "tags":{"highway":"primary","name":"George St","maxspeed":"60","oneway":"yes"}},
              {"type":"way","id":2,"nodes":[12,13],"geometry":[{"lat":-33.002,"lon":151.0},{"lat":-33.002,"lon":151.001}],
               "tags":{"highway":"residential","name":"König Rd"}},
              {"type":"node","id":99,"lat":1,"lon":2}
             ]}
        """.trimIndent()
        val g = Overpass.parse(StringReader(json))
        assertEquals(4, g.size)
        assertEquals(4, g.edgeCount)
        assertTrue("König Rd" in g.names)
        assertEquals(54 / 3.6, g.maxSpeed, 1e-6)
        val r = Router.route(g, 0, 3, Algorithm.DIJKSTRA)
        assertTrue(r.found)
        assertEquals(listOf("George St", "König Rd"), Router.roads(g, r.path).map { it.first })
        assertFalse(Router.route(g, 3, 0, Algorithm.ASTAR).found)
    }

    @Test
    fun readsTags() {
        assertEquals(60.0, Overpass.maxspeed("60")!!, 0.0)
        assertEquals(40 * 1.609344, Overpass.maxspeed("40 mph")!!, 1e-9)
        assertNull(Overpass.maxspeed("signals"))
        assertEquals(1, Overpass.oneway(mapOf("highway" to "motorway")))
        assertEquals(0, Overpass.oneway(mapOf("highway" to "motorway", "oneway" to "no")))
        assertEquals(-1, Overpass.oneway(mapOf("highway" to "primary", "oneway" to "-1")))
        assertEquals(1, Overpass.oneway(mapOf("highway" to "primary", "junction" to "roundabout")))
        assertEquals(0, Overpass.oneway(mapOf("highway" to "residential")))
    }

    @Test
    fun picksSmallerRoadsOnlyNearTheEndsOfLongTrips() {
        val short = Overpass.query(-33.87, 151.21, -33.90, 151.25)!!
        assertTrue(short.contains("residential"))
        assertFalse(short.contains("around"))
        val long = Overpass.query(-33.87, 151.21, -34.5, 150.8)!!
        assertTrue(long.contains("around:2500"))
        assertNull(Overpass.query(-33.87, 151.21, -37.81, 144.96))
    }

    @Test
    fun matchesCamerasByDirection() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2, 3), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.001, 0.002), 50.0, 0, "Road")
        val g = b.build()
        val cams = CameraStore(doubleArrayOf(0.0), doubleArrayOf(0.001), intArrayOf(1), intArrayOf(50), arrayOf(intArrayOf(90)), arrayOf("Road"), "t", "")
        val byNode = RouteCams.camsByNode(g, cams, setOf("speed"))
        assertNotNull(byNode[1])
        val east = Router.route(g, 0, 2, Algorithm.ASTAR).path
        val west = Router.route(g, 2, 0, Algorithm.ASTAR).path
        assertEquals(listOf(0), RouteCams.onPath(g, east, byNode, cams))
        assertEquals(emptyList<Int>(), RouteCams.onPath(g, west, byNode, cams))
    }

    @Test
    fun realMapData() {
        val path = System.getenv("OVERPASS_FILE") ?: return
        var t = System.nanoTime()
        val g = File(path).bufferedReader().use { Overpass.parse(it) }
        println("parsed ${g.size} nodes, ${g.edgeCount} edges in ${(System.nanoTime() - t) / 1_000_000} ms, main=${g.main.count { it }}")
        val pts = System.getenv("OVERPASS_PTS")!!.split(",").map { it.toDouble() }
        t = System.nanoTime()
        val s = g.nearest(pts[0], pts[1]); val e = g.nearest(pts[2], pts[3])
        println("snap ${(System.nanoTime() - t) / 1_000_000} ms")
        val runs = HashMap<Algorithm, RouteResult>()
        for (alg in listOf(Algorithm.DIJKSTRA, Algorithm.ASTAR, Algorithm.DIJKSTRA, Algorithm.ASTAR)) {
            val r = Router.route(g, s, e, alg)
            runs[alg] = r
            println("${alg.label}: ${"%.1f".format(r.meters / 1000)} km, ${"%.1f".format(r.seconds / 60)} min, explored ${r.explored}, ${"%.1f".format(r.millis)} ms")
            println(Router.roads(g, r.path).filter { it.second > 400 }.joinToString(" → ") { it.first.ifBlank { "?" } })
        }
        System.getenv("OVERPASS_GEOJSON")?.let { out ->
            fun pt(i: Int) = "[${g.lon[i]},${g.lat[i]}]"
            val feats = ArrayList<String>()
            for ((alg, tag) in listOf(Algorithm.DIJKSTRA to "d", Algorithm.ASTAR to "a")) {
                val order = runs[alg]!!.settledOrder
                val step = maxOf(1, order.size / 25_000)
                for (k in order.indices step step) feats += """{"type":"Feature","properties":{"layer":"explored","a":"$tag"},"geometry":{"type":"Point","coordinates":${pt(order[k])}}}"""
            }
            val path = runs[Algorithm.ASTAR]!!.path
            feats += """{"type":"Feature","properties":{"layer":"route","k":"main"},"geometry":{"type":"LineString","coordinates":[${path.joinToString(",") { pt(it) }}]}}"""
            File(out).writeText("""{"type":"FeatureCollection","features":[${feats.joinToString(",")}]}""")
        }
    }

    @Test fun findsDifferentAlternativeRoutes() {
        val g = grid(14, 3)
        val s = g.nearest(-33.9, 151.1); val e = g.nearest(-33.9 + 13 * 0.0009, 151.1 + 13 * 0.0011)
        val main = Router.route(g, s, e, Algorithm.ASTAR)
        val alts = Router.alternatives(g, s, e, main, Algorithm.ASTAR)
        assertTrue(alts.isNotEmpty())
        for (a in alts) {
            assertTrue(a.seconds >= main.seconds - 1e-6)
            assertTrue(a.seconds < 1.5 * main.seconds)
            assertEquals(s, a.path.first()); assertEquals(e, a.path.last())
            assertTrue(!a.path.contentEquals(main.path))
        }
    }

    @Test
    fun avoidHighwaysTakesTheOtherRoad() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2, 3), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.005, 0.01), 100.0, 0, "M1", highway = true)
        b.addWay(longArrayOf(1, 4, 3), doubleArrayOf(0.0, 0.002, 0.0), doubleArrayOf(0.0, 0.005, 0.01), 60.0, 0, "Local Rd")
        val g = b.build()
        val s = g.nearest(0.0, 0.0); val e = g.nearest(0.0, 0.01)
        val normal = Router.route(g, s, e, Algorithm.ASTAR)
        val avoid = Router.route(g, s, e, Algorithm.ASTAR, Avoid.penalty(g, true, null, null, null))
        assertTrue(normal.path.any { Geo.distance(g.lat[it], g.lon[it], 0.0, 0.005) < 5 })
        assertTrue(avoid.path.any { Geo.distance(g.lat[it], g.lon[it], 0.002, 0.005) < 5 })
        assertTrue(avoid.seconds > normal.seconds && avoid.seconds < normal.seconds * 3)
    }

    @Test
    fun avoidPoliceSteersAroundTheReport() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2, 3), doubleArrayOf(0.0, 0.0, 0.0), doubleArrayOf(0.0, 0.01, 0.02), 60.0, 0, "Main Rd")
        b.addWay(longArrayOf(1, 4, 3), doubleArrayOf(0.0, 0.006, 0.0), doubleArrayOf(0.0, 0.01, 0.02), 60.0, 0, "Back Rd")
        val g = b.build()
        val s = g.nearest(0.0, 0.0); val e = g.nearest(0.0, 0.02)
        val zone = Avoid.zone(g, listOf(0.0 to 0.01), 250.0)
        val r = Router.route(g, s, e, Algorithm.ASTAR, Avoid.penalty(g, false, zone, null, null))
        assertTrue(r.path.none { zone[it] })
        val plain = Router.route(g, s, e, Algorithm.ASTAR)
        assertTrue(plain.path.any { zone[it] })
    }

    /** A way made of points every [stepM] metres along [lons] */
    private fun wiggle(from: Double, to: Double, n: Int, ampDeg: Double, period: Int): Pair<DoubleArray, DoubleArray> {
        val lons = DoubleArray(n) { from + (to - from) * it / (n - 1) }
        val lats = DoubleArray(n) { if (it == 0 || it == n - 1) 0.0 else ampDeg * kotlin.math.sin(2 * Math.PI * it / period) }
        return lats to lons
    }

    @Test
    fun twistScoresWindingRoadsButNotJunctionZigzags() {
        val (la, lo) = wiggle(0.0, 0.018, 61, 0.0004, 6)
        val bendy = Twist.ofWay(la, lo, 1.0)
        assertTrue(bendy.average() > 0.5)
        val straight = Twist.ofWay(DoubleArray(20), DoubleArray(20) { it * 0.001 }, 1.0)
        assertTrue(straight.all { it == 0f })
        val (sla, slo) = wiggle(0.0, 0.002, 9, 0.0002, 4)
        assertTrue(Twist.ofWay(sla, slo, 1.0).all { it == 0f })
        val g = grid(12, 7)
        val path = ArrayList<Int>()
        var r = 0; var c = 0
        while (r < 11 && c < 11) { path += g.nearest(-33.9 + r * 0.0009, 151.1 + c * 0.0011); if (path.size % 2 == 0) r++ else c++ }
        assertEquals(0.0, FunRoute.windingMeters(g, path.toIntArray()), 1e-9)
        assertTrue((0 until g.edgeTwist.size).all { g.edgeTwist[it] == 0f })
    }

    @Test
    fun funRoutePicksTheWindingRoadWithinTwiceTheTime() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2, 3), doubleArrayOf(0.0, -0.002, 0.0), doubleArrayOf(0.0, 0.009, 0.018), 80.0, 0, "Highway")
        val (la, lo) = wiggle(0.0, 0.018, 61, 0.0004, 6)
        b.addWay(LongArray(61) { if (it == 0) 1 else if (it == 60) 3 else 100L + it }, la, lo, 60.0, 0, "Mountain Rd", funWeight = 1.0)
        val g = b.build()
        val s = g.nearest(0.0, 0.0); val e = g.nearest(0.0, 0.018)
        val fastest = Router.route(g, s, e, Algorithm.ASTAR)
        assertEquals(0.0, FunRoute.windingMeters(g, fastest.path), 1e-9)
        val f = FunRoute.plan(g, s, e, fastest, null)
        assertNotNull(f)
        assertTrue(f!!.route.seconds > fastest.seconds && f.route.seconds <= fastest.seconds * FunRoute.MAX_FACTOR)
        assertTrue(FunRoute.windingMeters(g, f.route.path) > 1000)
    }

    @Test
    fun funRouteNeverMoreThanDoubleTheTime() {
        val b = RoadGraph.Builder()
        b.addWay(longArrayOf(1, 2), doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, 0.018), 100.0, 0, "Highway")
        val (la, lo) = wiggle(0.0, 0.018, 61, 0.0004, 6)
        b.addWay(LongArray(61) { if (it == 0) 1 else if (it == 60) 2 else 100L + it }, la, lo, 25.0, 0, "Goat Track", funWeight = 1.0)
        val g = b.build()
        val s = g.nearest(0.0, 0.0); val e = g.nearest(0.0, 0.018)
        val fastest = Router.route(g, s, e, Algorithm.ASTAR)
        val f = FunRoute.plan(g, s, e, fastest, null)
        assertTrue(f == null || f.route.path.contentEquals(fastest.path))
    }

    /** An east-west road with a parallel road joined at both ends */
    private fun loop(): RoadGraph {
        val b = RoadGraph.Builder()
        val n = 51
        b.addWay(LongArray(n) { it.toLong() + 1 }, DoubleArray(n), DoubleArray(n) { it * 0.0002 }, 60.0, 0, "Main St")
        b.addWay(LongArray(n) { if (it == 0) 1 else if (it == n - 1) n.toLong() else 100L + it }, DoubleArray(n) { if (it == 0 || it == n - 1) 0.0 else 0.001 },
            DoubleArray(n) { it * 0.0002 }, 60.0, 0, "Back St")
        return b.build()
    }

    @Test
    fun rerouteLooksAheadAndNeverTurnsAround() {
        val g = loop()
        val ahead = Reroute.startAhead(g, 0.00002, 0.0031, 90.0, 25.0)!!
        val lead = ahead.lead
        for (i in 1 until lead.size) assertTrue(g.lon[lead[i]] > g.lon[lead[i - 1]])
        val gone = Geo.distance(0.0, 0.0031, g.lat[ahead.node], g.lon[ahead.node])
        assertTrue("planned from $gone m ahead", gone >= 80 && gone <= 160)
        val end = g.nearest(0.0, 0.0)
        val r = Reroute.route(g, ahead, end, null)!!
        val i = lead.size - 1
        assertTrue(r.path[i + 1] != ahead.cameFrom)
        assertTrue(r.path.any { g.lat[it] > 0.0005 })
        val slow = Reroute.startAhead(g, 0.00002, 0.0031, 90.0, 5.0)!!
        assertTrue(Geo.distance(0.0, 0.0031, g.lat[slow.node], g.lon[slow.node]) < gone)
    }

    @Test
    fun rerouteHeadingPicksTheRightDirectionAndDeadEndsStillWork() {
        val b = RoadGraph.Builder()
        b.addWay(LongArray(6) { it.toLong() + 1 }, DoubleArray(6), DoubleArray(6) { it * 0.0005 }, 50.0, 0, "Dead End Rd")
        val g = b.build()
        val west = Reroute.startAhead(g, 0.00002, 0.0018, 270.0, 15.0)!!
        assertTrue(g.lon[west.node] < 0.0018)
        val r = Reroute.route(g, west, g.nearest(0.0, 0.0025), null)
        assertNotNull(r)
        assertEquals(g.nearest(0.0, 0.0025), r!!.path.last())
    }
}
