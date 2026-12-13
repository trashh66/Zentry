package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RegionsTest {
    private val catalog by lazy { RegionCatalog.parse(File("src/main/assets/regions.txt").readText()) }

    @Test fun australiaHasItsStates() {
        val au = catalog.country("AU")!!
        val ids = au.regions.map { it.id }
        for (id in listOf("AU-NSW", "AU-ACT", "AU-VIC", "AU-QLD", "AU-SA", "AU-WA", "AU-TAS", "AU-NT")) assertTrue(id, id in ids)
        assertEquals("New South Wales", catalog.region("AU-NSW")!!.name)
    }

    @Test fun placesFallInTheRightState() {
        assertEquals("AU-NSW", catalog.at(-33.87, 151.21)?.id)
        assertEquals("AU-VIC", catalog.at(-37.81, 144.96)?.id)
        assertEquals("AU-ACT", catalog.at(-35.28, 149.13, listOf(catalog.region("AU-ACT")!!))?.id)
        assertEquals("US-CA", catalog.at(34.05, -118.24)?.id)
        assertEquals("DE-BY", catalog.at(48.14, 11.58)?.id)
    }

    @Test fun outlinesTakeInTheBorderRoads() {
        val nsw = catalog.region("AU-NSW")!!
        assertTrue(nsw.contains(-36.08, 146.92))
        assertFalse(nsw.contains(-37.81, 144.96))
    }

    @Test fun usStatesAreListedOneByOne() {
        assertEquals(51, catalog.country("US")!!.regions.size)
        assertNotNull(catalog.region("US-TX"))
    }

    @Test fun sizesAreSensible() {
        val nsw = catalog.region("AU-NSW")!!.areaKm2()
        assertTrue("NSW is about 800,000 km², got $nsw", nsw in 700_000.0..1_000_000.0)
    }

    @Test fun parsesTheFormat() {
        val c = RegionCatalog.parse("C|ZZ|Testland\nR|ZZ-A|Alpha|0,0;1,0;1,1;0,1\nR|ZZ-B|Beta|2,0;3,0;3,1\n")
        assertEquals(1, c.countries.size)
        assertEquals(2, c.countries[0].regions.size)
        assertTrue(c.region("ZZ-A")!!.contains(0.5, 0.5))
        assertFalse(c.region("ZZ-A")!!.contains(1.5, 0.5))
        assertEquals("ZZ", c.region("ZZ-B")!!.country)
    }
}
