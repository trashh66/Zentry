package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Choosing a petrol station for a refill, and routes with a stop */
class FuelTest {
    private val lat0 = -33.9
    private val step = 100.0 / Geo.metersPerDegLon(lat0)
    private fun lonAt(km: Double) = 151.0 + km * 10 * step
    private val road: RoadGraph by lazy {
        val b = RoadGraph.Builder()
        val n = 301
        b.addWay(LongArray(n) { it.toLong() }, DoubleArray(n) { lat0 }, DoubleArray(n) { 151.0 + it * step }, 80.0, 0, "Long Rd")
        b.build()
    }
    private fun station(km: Double, name: String) = Station(lat0 + 0.0002, lonAt(km), name, null)

    /** Driving east at 15 km */
    private fun pick(vararg st: Station) = Fuel.pick(road, lat0, lonAt(15.0), 90.0, 20.0, st.toList())

    @Test fun takesTheOneAheadEvenIfOneBehindIsCloser() {
        val p = pick(station(18.0, "Ahead"), station(14.0, "Behind"))!!
        assertEquals("Ahead", p.station.name)
        assertFalse(p.turnAround)
        assertEquals(3000.0, p.meters, 150.0)
    }

    @Test fun stillAheadAtSixAndAHalfKm() {
        val p = pick(station(21.5, "Ahead"), station(14.5, "Behind"))!!
        assertEquals("Ahead", p.station.name)
        assertFalse(p.turnAround)
    }

    @Test fun turnsRoundOnlyWhenNothingIsWithinSevenKmAhead() {
        val p = pick(station(25.0, "Ahead"), station(13.0, "Behind"))!!
        assertEquals("Behind", p.station.name)
        assertTrue(p.turnAround)
    }

    @Test fun farAheadIsStillFineIfItIsTheClosest() {
        val p = pick(station(24.0, "Ahead"), station(2.0, "Way behind"))!!
        assertEquals("Ahead", p.station.name)
        assertFalse(p.turnAround)
    }

    @Test fun routeViaAStopGoesThroughIt() {
        val start = Reroute.startAhead(road, lat0, lonAt(15.0), 90.0, 20.0)!!
        val stopNode = road.nearest(lat0, lonAt(17.0))
        val end = road.nearest(lat0, lonAt(10.0))
        val r = Reroute.via(road, start, stopNode, end, null)!!
        assertTrue(stopNode in r.path.toList())
        assertEquals(9000.0, r.meters, 400.0)
        val steps = Guidance.maneuvers(road, r.path)
        assertTrue(steps.any { it.turn == Turn.UTURN })
    }

    @Test fun parsesOverpassStations() {
        val js = """{"elements":[
            {"type":"node","id":1,"lat":-33.1,"lon":151.2,"tags":{"amenity":"fuel","name":"Corner Servo","brand":"BP"}},
            {"type":"way","id":2,"center":{"lat":-33.2,"lon":151.3},"tags":{"amenity":"fuel","operator":"Ampol"}},
            {"type":"node","id":3,"lat":-33.3,"lon":151.4,"tags":{"amenity":"fuel","access":"private"}}]}"""
        val list = Fuel.parse(js)
        assertEquals(2, list.size)
        assertEquals("Corner Servo", list[0].name); assertEquals("BP", list[0].brand)
        assertEquals("Ampol", list[1].name); assertEquals(-33.2, list[1].lat, 1e-9)
    }

    @Test fun picksOnRealRoads() {
        val f = TestRoads.file
        val pack = RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
        assertTrue(pack.stations.size > 1000)
        val g0 = pack.load(Fuel.localAreas(-33.873, 151.10))
        var u = -1; var v = -1; var bestD = Double.MAX_VALUE
        for (i in 0 until g0.size) for (e in g0.first[i] until g0.first[i + 1]) {
            if (g0.edgeName[e] < 0 || g0.names[g0.edgeName[e]] != "Parramatta Road") continue
            val d = Geo.distance(-33.873, 151.10, g0.lat[i], g0.lon[i])
            if (d < bestD) { bestD = d; u = i; v = g0.edgeTo[e] }
        }
        assertTrue(bestD < 1500)
        val lat = (g0.lat[u] + g0.lat[v]) / 2; val lon = (g0.lon[u] + g0.lon[v]) / 2
        val along = Geo.bearing(g0.lat[u], g0.lon[u], g0.lat[v], g0.lon[v])
        val g = pack.load(Fuel.localAreas(lat, lon))
        val near = pack.stationsNear(lat, lon, Fuel.SEARCH_M)
        for (hdg in listOf(along, (along + 180) % 360)) {
            val t0 = System.nanoTime()
            val p = Fuel.pick(g, lat, lon, hdg, 15.0, near)
            assertNotNull(p)
            println("heading $hdg: ${p!!.station.name} (${p.station.brand}) ${p.meters.toInt()} m, turn round ${p.turnAround}, ${(System.nanoTime() - t0) / 1_000_000} ms")
            assertFalse(p.turnAround)
            assertTrue(p.meters < Fuel.AHEAD_M)
        }
    }
}
