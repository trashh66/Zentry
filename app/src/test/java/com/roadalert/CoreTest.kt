package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreTest {

    private fun store(vararg lines: String) = ExCam.parse(lines.asSequence())

    /** A point [m] metres from (lat, lon) along [bearing] */
    private fun move(lat: Double, lon: Double, bearing: Double, m: Double): Pair<Double, Double> {
        val b = Math.toRadians(bearing)
        return (lat + m * Math.cos(b) / Geo.metersPerDegLat()) to (lon + m * Math.sin(b) / Geo.metersPerDegLon(lat))
    }

    @Test fun geoBasics() {
        val d = Geo.distance(-33.8688, 151.2093, -33.8688, 151.2193)
        assertEquals(924.0, d, 5.0)
        assertEquals(90.0, Geo.bearing(0.0, 0.0, 0.0, 1.0), 0.01)
        assertEquals(20.0, Geo.angleDiff(350.0, 10.0), 1e-9)
        assertEquals(180.0, Geo.angleDiff(0.0, 180.0), 1e-9)
    }

    @Test fun parsesExCamLines() {
        val s = store(
            """{"_meta": {"name": "World cameras", "date": "2026-10-18"}}""",
            """{"lat":39.75,"lon":-84.22,"str":"Roosevelt \"Elem\" é","flg":1,"spd":56,"dir":[282]}""",
            """{"lat":51.83828,"lon":5.801414,"str":"Neerbosscheweg","flg":2,"spd":null,"dir":null}""",
            "not json",
            "",
        )
        assertEquals(2, s.size)
        assertEquals("World cameras", s.sourceName)
        assertEquals("2026-10-18", s.sourceDate)
        assertEquals("Roosevelt \"Elem\" é", s.street[0])
        assertEquals(56, s.limit[0])
        assertEquals(282, s.dirs[0]!![0])
        assertEquals(-1, s.limit[1])
        assertNull(s.dirs[1])
        assertEquals(CamKind.RED_LIGHT, s.kind(1))
    }

    @Test fun decodesKinds() {
        assertEquals(CamKind.SPEED, CamKind.of(1))
        assertEquals(CamKind.RED_LIGHT_SPEED, CamKind.of(3))
        assertEquals(CamKind.SECTION_START, CamKind.of(5))
        assertEquals(CamKind.SECTION_END, CamKind.of(9))
        assertEquals(CamKind.SECTION, CamKind.of(13))
        assertEquals(CamKind.BUS_LANE, CamKind.of(33))
        assertEquals(CamKind.ZONE, CamKind.of(4096))
        assertEquals(CamKind.OTHER, CamKind.of(2048))
    }

    @Test fun gridFindsNearbyOnly() {
        val s = store(
            """{"lat":-33.0,"lon":151.0,"str":"a","flg":1,"spd":60,"dir":null}""",
            """{"lat":-33.0,"lon":151.05,"str":"b","flg":1,"spd":60,"dir":null}""",
            """{"lat":-34.0,"lon":151.0,"str":"c","flg":1,"spd":60,"dir":null}""",
        )
        val found = mutableListOf<String>()
        s.near(-33.001, 151.001, 1000.0) { found.add(s.street[it]) }
        assertEquals(listOf("a"), found)
    }

    private val home = -33.8 to 151.0

    private fun cameraAt(bearingFromHome: Double, m: Double, dir: String = "null", limit: String = "60"): CameraStore {
        val (la, lo) = move(home.first, home.second, bearingFromHome, m)
        return store("""{"lat":$la,"lon":$lo,"str":"Test Rd","flg":1,"spd":$limit,"dir":$dir}""")
    }

    /** Drives north from [home] at 25 m/s, returning the engine result at each second */
    private fun driveNorth(engine: AlertEngine, cams: CameraStore?, reports: List<Report> = emptyList(), seconds: Int = 60, speed: Double = 25.0): List<EngineResult> {
        val out = mutableListOf<EngineResult>()
        for (t in 0..seconds) {
            val (la, lo) = move(home.first, home.second, 0.0, speed * t)
            out.add(engine.update(Fix(la, lo, speed, 0.0, 1_000_000L + t * 1000L), cams, reports))
        }
        return out
    }

    @Test fun warnsOnceForCameraAheadAndDropsItAfterPassing() {
        val cams = cameraAt(0.0, 1000.0)
        val r = driveNorth(AlertEngine(), cams)
        val announceTimes = r.withIndex().filter { it.value.newAlerts.isNotEmpty() }.map { it.index }
        assertEquals("announced exactly once", 1, announceTimes.size)
        assertTrue(announceTimes[0] in 9..11)
        assertTrue("gone after passing", r.last().ahead.isEmpty())
    }

    @Test fun ignoresCameraBehindOrToTheSide() {
        assertTrue(driveNorth(AlertEngine(), cameraAt(180.0, 300.0), seconds = 10).all { it.ahead.isEmpty() })
        assertTrue(driveNorth(AlertEngine(), cameraAt(90.0, 500.0), seconds = 5).all { it.ahead.isEmpty() })
    }

    @Test fun respectsCameraDirection() {
        val opposite = cameraAt(0.0, 800.0, dir = "[180]")
        assertTrue(driveNorth(AlertEngine(), opposite, seconds = 20).all { it.ahead.isEmpty() })
        val ignoreDir = AlertEngine(EngineConfig(useCameraDirection = false))
        assertTrue(driveNorth(ignoreDir, opposite, seconds = 20).any { it.ahead.isNotEmpty() })
        val sameWay = cameraAt(0.0, 800.0, dir = "[10]")
        assertTrue(driveNorth(AlertEngine(), sameWay, seconds = 20).any { it.ahead.isNotEmpty() })
    }

    @Test fun overspeedOnlyWhenFasterThanLimit() {
        val cams = cameraAt(0.0, 700.0, limit = "60")
        assertTrue(driveNorth(AlertEngine(), cams, seconds = 25, speed = 25.0).any { it.overspeed })
        assertFalse(driveNorth(AlertEngine(), cams, seconds = 50, speed = 16.0).any { it.overspeed })
    }

    @Test fun disabledGroupsAreSilent() {
        val cams = cameraAt(0.0, 500.0)
        val e = AlertEngine(EngineConfig(enabledGroups = setOf("red")))
        assertTrue(driveNorth(e, cams, seconds = 20).all { it.ahead.isEmpty() })
    }

    @Test fun noAlertsBeforeHeadingIsKnown() {
        val cams = cameraAt(0.0, 300.0)
        val r = AlertEngine().update(Fix(home.first, home.second, 0.0, Double.NaN, 0L), cams, emptyList())
        assertTrue(r.ahead.isEmpty())
    }

    @Test fun derivesHeadingFromMovementWhenGpsHasNone() {
        val cams = cameraAt(0.0, 600.0)
        val e = AlertEngine()
        e.update(Fix(home.first, home.second, Double.NaN, Double.NaN, 0L), cams, emptyList())
        val (la, lo) = move(home.first, home.second, 0.0, 25.0)
        val r = e.update(Fix(la, lo, Double.NaN, Double.NaN, 1000L), cams, emptyList())
        assertEquals(0.0, r.heading, 1.0)
        assertEquals(1, r.ahead.size)
    }

    @Test fun ignoresGpsBearingThatContradictsMovement() {
        val cams = cameraAt(180.0, 900.0)
        val e = AlertEngine()
        val seen = mutableListOf<Double>()
        for (t in 0..60) {
            val (la, lo) = move(home.first, home.second, 180.0, 20.0 * t)
            val r = e.update(Fix(la, lo, 20.0, 0.0, t * 1000L), cams, emptyList())
            r.ahead.firstOrNull()?.let { seen.add(it.distanceM) }
        }
        assertTrue("warned on approach", seen.isNotEmpty())
        println("distances seen: $seen")
        assertTrue("only while approaching", seen.zipWithNext().all { (a, b) -> b < a || b < 30 })
    }

    @Test fun groupsPastReportsIntoOneHotSpot() {
        val day = 86_400_000L
        val now = 1_000_000L
        val (la, lo) = move(home.first, home.second, 0.0, 900.0)
        val reports = listOf(
            Report(1, ReportType.POLICE, la, lo, Double.NaN, now - 3 * day),
            Report(2, ReportType.POLICE, la + 0.0005, lo, 0.0, now - 10 * day),
            Report(3, ReportType.POLICE, la, lo + 0.0005, Double.NaN, now - 40 * day),
            Report(4, ReportType.POLICE, la, lo, 180.0, now - day),
        )
        val r = driveNorth(AlertEngine(), null, reports, seconds = 30)
        val alerts = r.flatMap { it.newAlerts }
        assertEquals(1, alerts.size)
        assertEquals("Police hot spot", alerts[0].title)
        assertEquals("Reported 3 times, last 3 days ago", alerts[0].detail)
    }

    @Test fun recentReportIsLiveButOwnFreshReportIsSkipped() {
        val (la, lo) = move(home.first, home.second, 0.0, 800.0)
        val start = 1_000_000L
        val recent = listOf(Report(1, ReportType.MOBILE_CAMERA, la, lo, Double.NaN, start - 30 * 60_000L))
        val a = driveNorth(AlertEngine(), null, recent, seconds = 20).flatMap { it.newAlerts }
        assertEquals("Mobile camera", a.single().title)
        assertEquals("Reported 30 min ago", a.single().detail)

        val justNow = listOf(Report(1, ReportType.POLICE, la, lo, Double.NaN, start))
        assertTrue(driveNorth(AlertEngine(), null, justNow, seconds = 20).all { it.ahead.isEmpty() })
    }

    /** Parses the real database if it has been downloaded to the scratch folder */
    @Test fun parsesRealDatabaseIfPresent() {
        val f = File(System.getenv("EXCAM_FILE") ?: return)
        if (!f.exists()) return
        val t0 = System.nanoTime()
        val s = f.bufferedReader().useLines { ExCam.parse(it) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("Parsed ${s.size} cameras in $ms ms; source=${s.sourceName} ${s.sourceDate}")
        assertTrue(s.size > 100_000)
        var n = 0
        s.near(-33.8688, 151.2093, 5000.0) { n++ }
        println("Cameras within 5 km of Sydney CBD: $n")
    }
}
