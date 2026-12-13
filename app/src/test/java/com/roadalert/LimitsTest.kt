package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.time.LocalDateTime

/** Official speed limits in the built-in map */
class LimitsTest {
    private val pack: RoadPack by lazy {
        val f = TestRoads.file
        RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
    }

    private fun finder(lat: Double, lon: Double): LimitFinder {
        val d = 0.02
        val g = pack.load(listOf(Overpass.Area(4, lat - d, lon - d, lat + d, lon + d, 0, lat, lon)))
        return LimitFinder(g, SpeedZones.Schools(pack.schools.calendars, pack.schools.near(lat, lon, 3000.0)))
    }

    /** The limit the finder gives in the middle of the [road] edge nearest the point */
    private fun limitOn(road: String, lat: Double, lon: Double): Int {
        val f = finder(lat, lon); val g = f.g
        var best = -1; var bestD = Double.MAX_VALUE; var bestFrom = -1
        for (a in 0 until g.size) for (e in g.first[a] until g.first[a + 1]) {
            if (g.edgeName[e] < 0 || !g.names[g.edgeName[e]].equals(road, true) || g.edgeLen[e] < 30) continue
            val d = Geo.distance(lat, lon, g.lat[a], g.lon[a])
            if (d < bestD) { bestD = d; best = e; bestFrom = a }
        }
        assertTrue("no $road near $lat, $lon", best >= 0)
        val b = g.edgeTo[best]
        val la = (g.lat[bestFrom] + g.lat[b]) / 2; val lo = (g.lon[bestFrom] + g.lon[b]) / 2
        val heading = Geo.bearing(g.lat[bestFrom], g.lon[bestFrom], g.lat[b], g.lon[b])
        val l = f.at(la, lo, heading, LocalDateTime.of(2026, 12, 6, 12, 0))!!
        println("$road near $lat, $lon: ${l.road} ${l.kmh} ${l.note ?: ""} (edge ${g.limitKmh(best)})")
        return l.kmh
    }

    @Test
    fun knownRoads() {
        assertTrue(pack.hasLimits)
        assertEquals(110, limitOn("Hume Motorway", -34.15, 150.74))
        assertEquals(110, limitOn("Pacific Motorway", -33.35, 151.30))
        assertTrue(limitOn("Parramatta Road", -33.876, 151.10) in 50..70)
    }

    @Test
    fun schoolZoneOnlyAtSchoolTimes() {
        val z = pack.schools.zones.first { it.am0 == 8 * 60 && it.pm1 == 16 * 60 }
        var p: Pair<Double, Double>? = null
        for (i in z.lat.indices) for (j in i + 1 until z.lat.size) {
            val la = (z.lat[i] + z.lat[j]) / 2e6; val lo = (z.lon[i] + z.lon[j]) / 2e6
            if (p == null && z.contains(la, lo)) p = la to lo
        }
        val (la, lo) = p!!
        val schools = SpeedZones.Schools(pack.schools.calendars, listOf(z))
        assertNotNull(schools.activeAt(la, lo, LocalDateTime.of(2026, 12, 3, 8, 30)))
        assertNull(schools.activeAt(la, lo, LocalDateTime.of(2026, 12, 3, 12, 0)))
        assertNull(schools.activeAt(la, lo, LocalDateTime.of(2026, 12, 5, 8, 30)))
        assertNull(schools.activeAt(la, lo, LocalDateTime.of(2027, 1, 5, 8, 30)))
        println("${z.name}: ${z.times}")
    }

    @Test
    fun routingUsesLimits() {
        val g = finder(-34.1186, 150.7616).g
        var n = 0
        for (e in 0 until g.edgeCount) if (g.edgeHighway[e] && g.limitKmh(e) == 110) n++
        assertTrue(n > 0)
    }
}
