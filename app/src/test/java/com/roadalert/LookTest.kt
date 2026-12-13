package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    @Test fun picksTheLook() {
        assertEquals(MapLook.LIGHT, MapLook.pick("auto", systemDark = false))
        assertEquals(MapLook.DARK, MapLook.pick("auto", systemDark = true))
        assertEquals(MapLook.DARK, MapLook.pick("dark", systemDark = false))
        assertEquals(MapLook.LIGHT, MapLook.pick("light", systemDark = true))
        assertEquals(MapLook.NEON, MapLook.pick("neon", systemDark = false))
    }

    @Test fun tracksProgressAlongARoute() {
        val m = 1 / Geo.metersPerDegLat()
        val lats = doubleArrayOf(-33.9, -33.9 + 1000 * m, -33.9 + 2000 * m, -33.9 + 2000 * m)
        val e = 1000 / Geo.metersPerDegLon(-33.88)
        val lons = doubleArrayOf(151.0, 151.0, 151.0, 151.0 + e)
        val t = RouteTracker(lats, lons)
        assertEquals(3000.0, t.totalM, 5.0)
        val w = t.locate(-33.9 + 500 * m, 151.0 + 20 / Geo.metersPerDegLon(-33.9))
        assertEquals(0, w.segment)
        assertEquals(20.0, w.offRouteM, 1.0)
        assertEquals(2500.0, w.remainingM, 5.0)
        val (la, lo) = t.ahead(w)
        assertEquals(4, la.size)
        assertEquals(-33.9 + 500 * m, la[0], 1e-6)
        assertEquals(151.0 + e, lo.last(), 1e-9)
        val w2 = t.locate(-33.9 + 2000 * m, 151.0 + e / 2)
        assertEquals(2, w2.segment)
        assertEquals(500.0, w2.remainingM, 5.0)
        assertTrue(t.locate(-33.95, 151.0).offRouteM > 3000)
    }

    @Test fun theOtherSideOfTheBlockTheWrongWayIsOffTheRoute() {
        val m = 1 / Geo.metersPerDegLat()
        val e = 100 / Geo.metersPerDegLon(-33.9)
        val lats = doubleArrayOf(-33.9, -33.9 + 300 * m, -33.9 + 300 * m, -33.9)
        val lons = doubleArrayOf(151.0, 151.0, 151.0 + e, 151.0 + e)
        val t = RouteTracker(lats, lons)
        assertTrue(t.locate(-33.9 + 100 * m, 151.0 + e, heading = 0.0).offRouteM > 90)
        assertTrue(RouteTracker(lats, lons).locate(-33.9 + 100 * m, 151.0 + e).offRouteM < 5)
        assertTrue(RouteTracker(lats, lons).locate(-33.9 + 100 * m, 151.0 + e, heading = 180.0).offRouteM < 5)
    }
}
