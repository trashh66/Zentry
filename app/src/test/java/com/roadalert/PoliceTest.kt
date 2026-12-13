package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliceTest {
    private val now = 1_700_000_000_000L
    private fun alert(id: String, lat: Double, lon: Double, heading: Double, minAgo: Int = 5) =
        CrowdAlert(id, CrowdKind.POLICE, "POLICE_VISIBLE", lat, lon, heading, "Pacific Hwy", now - minAgo * 60_000L, null)

    @Test fun pointsAtPoliceAndSaysWhichWayTheyFace() {
        val fix = Fix(-33.80, 151.18, 20.0, 0.0, now)
        val list = Police.around(fix, 0.0, 20.0, listOf(alert("a", -33.791, 151.18, 180.0)), emptyList())
        assertEquals(1, list.size)
        val p = list[0]
        assertEquals(1000.0, p.distanceM, 20.0)
        assertTrue(Police.signed(p.relBearing) in -2.0..2.0)
        assertEquals(180.0, p.relFacing, 0.5)
        assertEquals(Side.OPPOSITE, p.side)
        assertEquals(50.0, p.etaSec!!, 2.0)
        assertEquals("Pacific Hwy", p.street)
        assertEquals("Police (opposite)", p.heading)
        assertEquals("Reported 5m ago", p.ageText)
    }

    @Test fun behindHasNoInterceptTimeAndDuplicatesMerge() {
        val fix = Fix(-33.80, 151.18, 20.0, 0.0, now)
        val list = Police.around(fix, 0.0, 20.0, listOf(
            alert("a", -33.805, 151.18, 0.0), alert("b", -33.8051, 151.1801, 0.0),
            alert("old", -33.799, 151.18, 0.0, minAgo = 500),
            alert("far", -33.70, 151.18, 0.0),
        ), emptyList())
        assertEquals(1, list.size)
        assertNull(list[0].etaSec)
        assertEquals(Side.SAME, list[0].side)
        assertTrue(kotlin.math.abs(Police.signed(list[0].relBearing)) > 170)
    }

    @Test fun formatsDistancesAndTimes() {
        assertEquals("350 m", Police.distance(354.0))
        assertEquals("1.2 km", Police.distance(1240.0))
        assertEquals("45 s", Police.eta(47.0))
        assertEquals("2 min", Police.eta(110.0))
        assertEquals("10s", Police.ago(10)); assertEquals("13m", Police.ago(13 * 60 + 5)); assertEquals("2h", Police.ago(7300))
    }
}
