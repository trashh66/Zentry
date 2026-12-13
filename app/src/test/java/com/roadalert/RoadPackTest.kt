package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Plans real trips on the NSW road map (app/src/test/data/nsw.pack) */
class RoadPackTest {
    private val pack: RoadPack by lazy {
        val f = TestRoads.file
        RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
    }

    private class Trip(val g: RoadGraph, val fastest: RouteResult, val loadMs: Long)

    private fun trip(aLat: Double, aLon: Double, bLat: Double, bLon: Double, scenic: Boolean = false): Trip {
        val t0 = System.nanoTime()
        val areas = Overpass.areas(aLat, aLon, bLat, bLon, scenic, Nav.BUILT_IN_MAX_KM)!!
        val g = pack.load(areas)
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        val s = g.nearest(aLat, aLon); val e = g.nearest(bLat, bLon)
        assertTrue(s >= 0 && e >= 0)
        val r = Router.route(g, s, e, Algorithm.ASTAR)
        assertTrue(r.found)
        println("%.0f km in %.0f min over %,d points; loaded in %d ms, routed in %.0f ms; via %s".format(
            r.meters / 1000, r.seconds / 60, g.size, loadMs, r.millis, Guidance.via(g, r.path)))
        return Trip(g, r, loadMs)
    }

    @Test
    fun coversNsw() {
        assertTrue(pack.covers(-33.8688, 151.2093))
        assertTrue(pack.covers(-35.2809, 149.1300))
        assertTrue(pack.covers(-31.9505, 141.4533))
        assertTrue(!pack.covers(-37.8136, 144.9631))
        assertTrue(!pack.covers(-27.4698, 153.0251))
        assertTrue(pack.dataTime > 0)
    }

    @Test
    fun acrossSydney() {
        val t = trip(-33.8915, 151.2501, -33.8150, 151.0011)
        assertTrue(t.fastest.meters in 22_000.0..40_000.0)
        assertTrue(t.fastest.seconds in 25 * 60.0..70 * 60.0)
    }

    @Test
    fun sydneyToNewcastle() {
        val t = trip(-33.8688, 151.2093, -32.9283, 151.7817)
        assertTrue(t.fastest.meters in 140_000.0..190_000.0)
        assertTrue(t.fastest.seconds in 90 * 60.0..180 * 60.0)
        val g = t.g
        val avoid = Router.route(g, g.nearest(-33.8688, 151.2093), g.nearest(-32.9283, 151.7817), Algorithm.ASTAR, Avoid.penalty(g, true, null, null, null))
        assertTrue(avoid.found && avoid.seconds > t.fastest.seconds)
    }

    @Test
    fun sydneyToCanberra() {
        val t = trip(-33.8688, 151.2093, -35.2809, 149.1300)
        assertTrue(t.fastest.meters in 260_000.0..320_000.0)
        assertTrue(t.fastest.seconds in 150 * 60.0..240 * 60.0)
    }

    @Test
    fun sydneyToBrokenHillOnlyWorksOffline() {
        assertEquals(null, Overpass.areas(-33.8688, 151.2093, -31.9505, 141.4533))
        val t = trip(-33.8688, 151.2093, -31.9505, 141.4533)
        assertTrue(t.fastest.meters in 1_050_000.0..1_300_000.0)
        assertTrue(t.fastest.seconds in 10 * 3600.0..16 * 3600.0)
    }

    @Test
    fun funRouteTakesTheOldPacificHighway() {
        val aLat = -33.7025; val aLon = 151.0993; val bLat = -33.4267; val bLon = 151.3417
        val t = trip(aLat, aLon, bLat, bLon, scenic = true)
        val g = t.g
        val f = FunRoute.plan(g, g.nearest(aLat, aLon), g.nearest(bLat, bLon), t.fastest, null)
        assertNotNull(f)
        val fr = f!!.route
        val bendy = FunRoute.windingMeters(g, fr.path)
        val via = Guidance.via(g, fr.path)
        println("fun: %.0f min vs %.0f min, %.1f km winding (fastest has %.1f km); via %s".format(
            fr.seconds / 60, t.fastest.seconds / 60, bendy / 1000, FunRoute.windingMeters(g, t.fastest.path) / 1000, via))
        assertTrue(fr.seconds <= t.fastest.seconds * FunRoute.MAX_FACTOR)
        assertTrue(bendy > FunRoute.windingMeters(g, t.fastest.path) + 5000)
        val oldRoad = Router.roads(g, fr.path).filter { it.first == "Pacific Highway" || it.first == "Old Pacific Highway" }.sumOf { it.second }
        assertTrue(oldRoad > 20_000)
        assertTrue(Router.roads(g, fr.path).none { it.first == "Pacific Motorway" && it.second > 5000 })
    }
}
