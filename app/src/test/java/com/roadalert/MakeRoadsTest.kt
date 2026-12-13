package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Runs the same converter the app uses for "Update road map" */
class MakeRoadsTest {
    @Test
    fun convertsExtract() {
        val src = System.getenv("PBF_FILE")
        assumeTrue("PBF_FILE not set", src != null && File(src).isFile)
        val out = System.getenv("ROADS_OUT")?.let { File(it) } ?: File.createTempFile("roads", ".bin").apply { deleteOnExit() }
        var last = ""
        val log = { msg: String, _: Double -> if (msg != last) { println(msg); last = msg } }
        val zones = System.getenv("SPEED_ZIP")?.let { File(it) }?.takeIf { it.isFile }?.let { zip ->
            val z = File.createTempFile("zones", ".bin").apply { deleteOnExit() }
            val n = SpeedZones.prepare(zip, System.getenv("SCHOOL_ZIP")?.let { File(it) }, z, log)
            println("%,d zone lines, %,d bytes".format(n, z.length()))
            z
        }
        val st = MakeRoads.make(File(src!!), out, log, zones = zones)
        println(st)
        println("%,d roads, %,d points, %,d petrol stations, %,d bytes in %.0f s".format(st.roads, st.points, st.stations, st.bytes, st.seconds))
        val f = out
        val pack = RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
        assertEquals(st.stations, pack.stations.size)
        assertTrue(st.roads > 1000)
        if (pack.covers(-33.8688, 151.2093)) {
            val near = pack.stationsNear(-33.8688, 151.2093, 3000.0)
            println("Near Sydney CBD: " + near.take(5).joinToString { "${it.name} (${it.brand})" })
            assertTrue(near.isNotEmpty())
        }
        if (zones != null) {
            assertTrue(pack.hasLimits)
            println("%,d school zones".format(pack.schools.zones.size))
            assertTrue(pack.schools.zones.size > 1000)
            assertTrue(st.limitedSegments > 100_000)
        }
    }
}
