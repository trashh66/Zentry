package com.roadalert

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class UnitsTest {
    @After fun reset() { Units.now = false; Lines.censored = false }

    @Test fun countriesPickTheirUnits() {
        assertTrue(Units.imperialFor(listOf("US")))
        assertTrue(Units.imperialFor(listOf("GB", "US")))
        assertFalse(Units.imperialFor(listOf("AU")))
        assertFalse(Units.imperialFor(listOf("GB", "FR")))
        assertFalse(Units.imperialFor(emptyList()))
    }

    @Test fun speedsAndLimitsInMph() {
        assertEquals(60, Units.speedIn(false, 16.6667))
        assertEquals(37, Units.speedIn(true, 16.6667))
        assertEquals(30, Units.limitIn(true, 48))
        assertEquals(70, Units.limitIn(true, 113))
        assertEquals(65, Units.limitIn(true, 105))
        assertEquals(50, Units.limitIn(false, 50))
        assertEquals(0, Units.limitIn(true, 0))
    }

    @Test fun distancesInMiles() {
        assertEquals("350 m", Units.distanceIn(false, 350.0))
        assertEquals("1.2 km", Units.distanceIn(false, 1200.0))
        assertEquals("330 ft", Units.distanceIn(true, 100.0))
        assertEquals("0.5 mi", Units.distanceIn(true, 805.0))
        assertEquals("400 metres", Units.spokenIn(false, 400.0))
        assertEquals("300 feet", Units.spokenIn(true, 90.0))
        assertEquals("half a mile", Units.spokenIn(true, 800.0))
        assertEquals("1 mile", Units.spokenIn(true, 1609.0))
        assertEquals("2.5 miles", Units.spokenIn(true, 4023.0))
    }

    @Test fun spokenLinesFollowTheUnits() {
        assertEquals("400 metres", Lines.distance(400.0))
        Units.now = true
        assertEquals("a quarter of a mile", Lines.distance(400.0))
    }

    @Test fun censorZoeKeepsItClean() {
        val rude = Regex("(?i)shit|fukk|twelve|coppers|statties|intercept|ayy")
        Lines.censored = true
        repeat(30) { i ->
            val r = Random(i)
            for (line in listOf(
                Lines.police(900.0, 20.0, Side.SAME, r), Lines.police(200.0, 20.0, Side.OPPOSITE, r),
                Lines.mobileCamera(900.0, 20.0, Side.SAME, r), Lines.funRoute(r), Lines.REROUTE_FAILED,
            )) assertFalse(line, rude.containsMatchIn(line))
        }
        Lines.censored = false
        assertTrue(Lines.REROUTE_FAILED.startsWith("Shit"))
    }
}

class SweepAreaTest {
    private val catalog by lazy { RegionCatalog.parse(File("src/main/assets/regions.txt").readText()) }

    @Test fun nswGridIsUnchanged() {
        val cells = SweepCell.base(Nsw)
        assertEquals(SweepCell.base(), cells)
        assertTrue(cells.all { it.row >= 0 && it.col >= 0 })
    }

    @Test fun coversOtherRegions() {
        val vic = catalog.region("AU-VIC")!!
        val area = RegionsArea.of(listOf(vic))!!
        val cells = SweepPlan(emptySet(), area).cells()
        assertTrue("was ${cells.size}", cells.size in 30..200)
        assertTrue(cells.any { -37.81 >= it.south && -37.81 < it.north && 144.96 >= it.west && 144.96 < it.east })
        assertTrue(cells.any { it.row < 0 })
        val act = RegionsArea.of(listOf(catalog.region("AU-ACT")!!))!!
        assertTrue(SweepCell.base(act).isNotEmpty())
        val ca = RegionsArea.of(listOf(catalog.region("US-CA")!!), 34.05, -118.24)!!
        val first = SweepPlan(emptySet(), ca).cells().first()
        assertTrue(Geo.distance(first.lat, first.lon, 34.05, -118.24) < 60_000)
    }
}
