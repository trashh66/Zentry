package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SabreTest {

    @Test fun mapsWazeTypes() {
        assertEquals(CrowdKind.POLICE, CrowdKind.of("POLICE"))
        assertEquals(CrowdKind.POLICE, CrowdKind.of("POLICE_HIDING"))
        assertEquals(CrowdKind.MOBILE_CAMERA, CrowdKind.of("POLICE_WITH_MOBILE_CAMERA"))
        assertEquals(CrowdKind.ACCIDENT, CrowdKind.of("ACCIDENT_MAJOR"))
        assertEquals(CrowdKind.HAZARD, CrowdKind.of("HAZARD_ON_ROAD_POT_HOLE"))
        assertEquals(CrowdKind.HAZARD, CrowdKind.of("CONSTRUCTION"))
        assertEquals(CrowdKind.CLOSURE, CrowdKind.of("ROAD_CLOSED_EVENT"))
        assertNull(CrowdKind.of("JAM_STAND_STILL_TRAFFIC"))
        assertNull(CrowdKind.of("CAMERA"))
    }

    @Test fun buildsRequests() {
        val d = MiniJson(Sabre.discoveryRequest("com.roadalert.R", "com.roadalert.M")).parseValue() as Map<*, *>
        assertEquals(1.0, d["protocol_version"])
        assertEquals("com.roadalert.R", d["response_action"])
        val f = MiniJson(Sabre.fetchRequest("id\"1", -33.87, 151.21, 8000.0, "com.roadalert.R")).parseValue() as Map<*, *>
        assertEquals("id\"1", f["request_id"])
        assertEquals(-33.87, f["lat"] as Double, 1e-9)
        assertEquals(151.21, f["lon"] as Double, 1e-9)
        assertEquals(8000.0, f["radius_m"])
    }

    @Test fun readsHandshakeReply() {
        val p = Sabre.parseDiscovery("""{"id":"wz","name":"WzSabre","package_name":"app.sabre.wzsabre","version":"2.3",
            "supported_sources":[{"id":"waze","name":"Waze"}],"request_action":"app.sabre.wzsabre.REQUEST",
            "report_action":"app.sabre.wzsabre.REPORT","shutdown_action":"app.sabre.wzsabre.SHUTDOWN",
            "alternative_startup_activity":"app.sabre.wzsabre.AltStartupActivity"}""")
        assertEquals("WzSabre", p.name)
        assertEquals("2.3", p.version)
        assertEquals(listOf("Waze"), p.sources)
        assertEquals("app.sabre.wzsabre.REQUEST", p.actions.request)
        assertEquals("app.sabre.wzsabre.AltStartupActivity", p.actions.startupActivity)
    }

    @Test fun readsAlertBatch() {
        val b = Sabre.parseFetch("""{"request_id":"r7","error_message":null,"response":{"n_batches":2,"batch_id":1,"alerts":[
            {"alert_source":"waze","alert_id":"alert-1/abc","type":"POLICE_HIDING","lat":-33.86,"lon":151.2,"heading_deg":-720,"street_name":"George St","report_ts":1700000000,"confirm_ts":1700000600},
            {"alert_source":"waze","alert_id":"alert-2/def","type":"ACCIDENT","lat":-33.87,"lon":151.21,"heading_deg":90.5,"street_name":null,"report_ts":1700000100,"confirm_ts":null},
            {"alert_source":"waze","alert_id":"alert-3/ghi","type":"JAM_HEAVY_TRAFFIC","lat":-33.8,"lon":151.1,"heading_deg":0,"report_ts":1700000000},
            {"alert_source":"waze","alert_id":"alert-4/x","type":"POLICE","lat":95,"lon":151.1,"heading_deg":0,"report_ts":1700000000}
        ]}}""")
        assertEquals("r7", b.requestId)
        assertEquals(2, b.count)
        assertEquals(1, b.index)
        assertNull(b.error)
        assertEquals(2, b.alerts.size)
        val p = b.alerts[0]
        assertEquals(CrowdKind.POLICE, p.kind)
        assertTrue(p.heading.isNaN())
        assertEquals("George St", p.street)
        assertEquals(1_700_000_000_000L, p.reportTime)
        assertEquals(1_700_000_600_000L, p.lastSeen)
        assertEquals(90.5, b.alerts[1].heading, 1e-9)
        assertEquals("", b.alerts[1].street)
    }

    @Test fun readsErrors() {
        val b = Sabre.parseFetch("""{"request_id":"r8","error_message":"Not logged in","response":null}""")
        assertEquals("Not logged in", b.error)
        assertTrue(b.alerts.isEmpty())
    }

    private val home = -33.8 to 151.0
    private fun north(m: Double) = (home.first + m / Geo.metersPerDegLat()) to home.second

    private fun alert(kind: CrowdKind, m: Double, heading: Double = Double.NaN, ageMin: Long = 5, id: String = "a") =
        north(m).let { (la, lo) -> CrowdAlert(id, kind, kind.name, la, lo, heading, "Test Rd", 1_000_000L - ageMin * 60_000, null) }

    private fun drive(engine: AlertEngine, crowd: List<CrowdAlert>, seconds: Int = 40): List<EngineResult> =
        (0..seconds).map { t ->
            val (la, lo) = north(25.0 * t)
            engine.update(Fix(la, lo, 25.0, 0.0, 1_000_000L + t * 1000L), null, emptyList(), crowd)
        }

    @Test fun warnsOnceAboutCrowdAlertAhead() {
        val r = drive(AlertEngine(), listOf(alert(CrowdKind.POLICE, 1200.0)))
        val news = r.flatMap { it.newAlerts }
        assertEquals(1, news.size)
        assertEquals("Police reported", news[0].spokenTitle)
        assertTrue(news[0].detail.startsWith("Waze"))
    }

    @Test fun ignoresWrongDirectionStaleAndDisabled() {
        assertTrue(drive(AlertEngine(), listOf(alert(CrowdKind.POLICE, 800.0, heading = 180.0))).all { it.ahead.isEmpty() })
        assertTrue(drive(AlertEngine(), listOf(alert(CrowdKind.POLICE, 800.0, ageMin = 300))).all { it.ahead.isEmpty() })
        assertTrue(drive(AlertEngine(EngineConfig(crowdGroups = setOf("hazard"))), listOf(alert(CrowdKind.POLICE, 800.0))).all { it.ahead.isEmpty() })
        assertTrue(drive(AlertEngine(EngineConfig(crowdAlerts = false)), listOf(alert(CrowdKind.ACCIDENT, 800.0))).all { it.ahead.isEmpty() })
        assertTrue(drive(AlertEngine(), listOf(alert(CrowdKind.ACCIDENT, 800.0, heading = 10.0, ageMin = 300))).any { it.ahead.isNotEmpty() })
    }

    @Test fun mergesDuplicateReports() {
        val r = drive(AlertEngine(), listOf(alert(CrowdKind.HAZARD, 900.0, id = "1"), alert(CrowdKind.HAZARD, 950.0, id = "2")))
        assertEquals(1, r.flatMap { it.newAlerts }.size)
    }
}
