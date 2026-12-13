package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.time.ZonedDateTime

/** Live Traffic NSW feeds */
class TrafficTest {
    private fun feed(name: String): List<Incident> =
        File("src/test/resources/traffic/$name.json").reader().use { TrafficData.parse(StreamJson(it).read(), name) }

    @Test
    fun parsesFeeds() {
        val inc = feed("incident"); val rw = feed("roadwork")
        println("${inc.size} incidents, ${rw.size} roadworks; categories: " + (inc + rw).groupingBy { it.category }.eachCount())
        assertTrue(inc.size > 40 && rw.size > 250)
        val withLines = (inc + rw).filter { it.lines.isNotEmpty() }
        assertTrue(withLines.isNotEmpty())
        for (i in withLines) for (k in 0 until i.lines[0].size / 2) {
            assertTrue(i.lines[0][2 * k] in -38.0..-27.0 && i.lines[0][2 * k + 1] in 140.0..154.5)
        }
        assertTrue(rw.any { r -> r.periods.any { it.startMin > 0 } })
    }

    @Test
    fun periods() {
        val nights = Period(1 shl 0, 20 * 60, 5 * 60, false)
        val mon = ZonedDateTime.of(2026, 12, 7, 21, 0, 0, 0, Incident.SYDNEY)
        assertTrue(nights.activeAt(mon))
        assertTrue(nights.activeAt(mon.plusHours(6)))
        assertFalse(nights.activeAt(mon.minusHours(9)))
        assertFalse(nights.activeAt(mon.plusDays(1)))
        assertEquals(22 * 60 + 30, TrafficData.clock("10:30pm"))
        assertEquals(7 * 60, TrafficData.clock("7:00am"))
        assertEquals(0, TrafficData.clock("12:00am"))
    }

    @Test
    fun polyline() {
        val p = TrafficData.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(38.5, p[0], 1e-6); assertEquals(-120.2, p[1], 1e-6); assertEquals(-126.453, p[5], 1e-6)
    }

    @Test
    fun closureIsAvoided() {
        val f = TestRoads.file
        val pack = RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
        val g = pack.load(Overpass.areas(-33.815, 151.003, -33.873, 151.094)!!)
        val s = g.nearest(-33.815, 151.003); val e = g.nearest(-33.873, 151.094)
        val fast = Router.route(g, s, e, Algorithm.ASTAR)
        val mid = fast.path[fast.path.size / 2]
        val name = Guidance.via(g, fast.path)
        val closure = Incident("t1", "test", "CRASH", "Crash", "", "", g.lat[mid], g.lon[mid], closedAlways = true)
        val eff = TrafficData.Effect(g, listOf(closure), System.currentTimeMillis())
        assertEquals(1, eff.incidents.size)
        val r = Router.route(g, s, e, Algorithm.ASTAR) { x, _, _ -> eff.penalty[x] ?: 0.0 }
        println("fastest via $name; with the closure ${(r.seconds / 60).toInt()} min via ${Guidance.via(g, r.path)}")
        assertTrue(eff.on(fast.path).isNotEmpty())
        assertTrue(eff.on(r.path).isEmpty())
        assertTrue(r.seconds < TrafficData.CLOSED_SEC)
    }

    @Test
    fun realIncidentsMatchRoads() {
        val f = TestRoads.file
        val pack = RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
        val all = feed("incident") + feed("roadwork")
        val g = pack.load(listOf(Overpass.Area(4, -34.1, 150.7, -33.6, 151.35, 0, -33.87, 151.0)))
        val now = ZonedDateTime.of(2026, 12, 8, 23, 0, 0, 0, Incident.SYDNEY).toInstant().toEpochMilli()
        val eff = TrafficData.Effect(g, all, now)
        val area = all.filter { it.lat in -34.1..-33.6 && it.lon in 150.7..151.35 }
        val inArea = area.size
        val active = area.filter { it.activeAt(now) }
        val unmatched = active.filter { TrafficData.edgesOf(g, it).isEmpty() }
        println("active ${active.size}; not on a road: " + unmatched.take(8).joinToString { "${it.title} / ${it.road} (${it.lines.size} lines)" })
        println("Sydney: $inArea incidents in the area, ${eff.incidents.size} active and on a road, ${eff.closures} closed, ${eff.penalty.size} edges")
        assertTrue(eff.penalty.isNotEmpty())
    }
}
