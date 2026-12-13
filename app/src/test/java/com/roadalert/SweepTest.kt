package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepTest {

    @Test fun knowsWhereNswIs() {
        assertTrue(Nsw.contains(-33.87, 151.21))
        assertTrue(Nsw.contains(-32.93, 151.78))
        assertTrue(Nsw.contains(-35.12, 147.37))
        assertTrue(Nsw.contains(-31.95, 141.47))
        assertTrue(Nsw.contains(-28.81, 153.28))
        assertTrue(Nsw.contains(-37.07, 149.90))
        assertFalse(Nsw.contains(-37.81, 144.96))
        assertFalse(Nsw.contains(-27.47, 153.03))
        assertFalse(Nsw.contains(-34.93, 138.60))
        assertFalse(Nsw.contains(-34.0, 152.5))
    }

    @Test fun baseGridCoversNswOnce() {
        val cells = SweepCell.base()
        assertTrue("about 150 areas, was ${cells.size}", cells.size in 100..260)
        val towns = listOf(-33.87 to 151.21, -35.12 to 147.37, -31.95 to 141.47, -28.81 to 153.28, -37.07 to 149.90, -30.5 to 145.0)
        for ((la, lo) in towns) {
            val hit = cells.filter { la >= it.south && la < it.north && lo >= it.west && lo < it.east }
            assertEquals(1, hit.size)
            assertTrue(Geo.distance(hit[0].lat, hit[0].lon, la, lo) <= hit[0].radiusM)
        }
        assertTrue(cells.all { it.radiusM in 40_000.0..60_000.0 })
    }

    @Test fun splitsCrowdedAreas() {
        val plan = SweepPlan()
        val before = plan.cells()
        val sydney = before.first()
        assertTrue(Geo.distance(sydney.lat, sydney.lon, -33.87, 151.21) < 60_000)
        assertFalse(plan.report(sydney, 40))
        assertTrue(plan.report(sydney, SweepPlan.SPLIT_AT))
        val after = plan.cells()
        assertTrue(sydney !in after)
        val kids = after.filter { it.depth == 1 }
        assertTrue(kids.size in 1..4)
        assertEquals(before.size - 1 + kids.size, after.size)
        var c = kids.first()
        repeat(10) { if (plan.report(c, 999)) c = plan.cells().first { it.depth == c.depth + 1 && it.row / 2 == c.row && it.col / 2 == c.col } }
        assertEquals(SweepCell.MAX_DEPTH, c.depth)
        assertTrue(c.radiusM < 5000)
        assertEquals(plan.cells(), SweepPlan(plan.split).cells())
        assertEquals(c, SweepCell.parse(c.key))
    }

    @Test fun binsHeatPoints() {
        val lats = doubleArrayOf(-33.8700, -33.87005, -33.8800, -33.8700)
        val lons = doubleArrayOf(151.2100, 151.21005, 151.2100, 151.2100)
        val w = doubleArrayOf(1.0, 1.0, 1.0, 0.5)
        val pts = Heat.bin(lats, lons, w, 4)
        assertEquals(2, pts.size)
        val big = pts.maxByOrNull { it.weight }!!
        assertEquals(2.5, big.weight, 1e-9)
        assertEquals(3, big.count)
        assertEquals(1.0, Heat.weight(0), 1e-9)
        assertEquals(0.5, Heat.weight(90L * 86_400_000), 1e-9)
        assertEquals(0.15, Heat.weight(3650L * 86_400_000), 1e-9)
    }
}
