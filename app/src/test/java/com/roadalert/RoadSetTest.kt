package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Several road maps used as one */
class RoadSetTest {
    private val pack: RoadPack by lazy {
        val f = TestRoads.file
        RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
    }

    private fun route(g: RoadGraph, aLat: Double, aLon: Double, bLat: Double, bLon: Double): RouteResult {
        val r = Router.route(g, g.nearest(aLat, aLon), g.nearest(bLat, bLon), Algorithm.ASTAR)
        assertTrue(r.found)
        return r
    }

    @Test fun oneMapWorksAsBefore() {
        val set = RoadSet(listOf(RoadSet.Map("NSW", pack, { la, lo -> pack.covers(la, lo) })))
        val areas = Overpass.areas(-33.8915, 151.2501, -33.8150, 151.0011, false, Nav.BUILT_IN_MAX_KM)!!
        val a = route(pack.load(areas), -33.8915, 151.2501, -33.8150, 151.0011)
        val b = route(set.load(areas), -33.8915, 151.2501, -33.8150, 151.0011)
        assertEquals(a.seconds, b.seconds, 0.001)
    }

    @Test fun twoMapsJoinAtTheBorder() {
        val cut = -33.85
        val north = RoadSet.Map("north", pack, { la, _ -> la >= cut }, cut, pack.west, pack.north, pack.east)
        val south = RoadSet.Map("south", pack, { la, _ -> la < cut }, pack.south, pack.west, cut, pack.east)
        val set = RoadSet(listOf(north, south))
        val areas = Overpass.areas(-33.8915, 151.2501, -33.8150, 151.0011, false, Nav.BUILT_IN_MAX_KM)!!
        val one = route(pack.load(areas), -33.8915, 151.2501, -33.8150, 151.0011)
        val both = route(set.load(areas), -33.8915, 151.2501, -33.8150, 151.0011)
        assertEquals(one.seconds, both.seconds, 1.0)
        assertTrue(set.covers(-33.80, 151.0)); assertTrue(set.covers(-33.90, 151.2))
        assertFalse(RoadSet(listOf(north)).covers(-33.90, 151.2))
    }

    @Test fun stationsNearABorderCountOnce() {
        val set = RoadSet(listOf(RoadSet.Map("a", pack, { _, _ -> true }), RoadSet.Map("b", pack, { _, _ -> true })))
        val one = pack.stationsNear(-33.8688, 151.2093, 3000.0)
        assertEquals(one.size, set.stationsNear(-33.8688, 151.2093, 3000.0).size)
        assertEquals(pack.stations.size, set.stations.size)
    }

    @Test fun placeIdsMatchForTheSamePoint() {
        assertEquals(RoadPack.placeId(-33.8688001, 151.2093004), RoadPack.placeId(-33.8688, 151.2093))
        assertTrue(RoadPack.placeId(-33.8688, 151.2093) != RoadPack.placeId(-33.8689, 151.2093))
    }
}
