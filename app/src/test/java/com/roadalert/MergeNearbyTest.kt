package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Test

class MergeNearbyTest {
    private fun a(id: String, kind: CrowdKind, lonStepM: Double, street: String = "Smith St", seen: Long = 0L) =
        CrowdAlert(id, kind, "", -33.8, 151.0 + lonStepM / 92_500.0, 0.0, street, seen, null)

    @Test fun runAlongOneRoadBecomesOne() {
        val list = (0 until 5).map { a("h$it", CrowdKind.HAZARD, it * 100.0, seen = it.toLong()) }
        val out = mergeNearby(list)
        assertEquals(1, out.size); assertEquals("h4", out[0].id)
    }

    @Test fun farApartStaySeparate() {
        assertEquals(2, mergeNearby(listOf(a("a", CrowdKind.HAZARD, 0.0), a("b", CrowdKind.HAZARD, 400.0))).size)
    }

    @Test fun differentKindsOrRoadsStaySeparate() {
        assertEquals(2, mergeNearby(listOf(a("a", CrowdKind.HAZARD, 0.0), a("b", CrowdKind.POLICE, 50.0))).size)
        assertEquals(2, mergeNearby(listOf(a("a", CrowdKind.POLICE, 0.0, "Smith St"), a("b", CrowdKind.POLICE, 50.0, "Jones Rd"))).size)
    }

    private fun c(id: String, lonM: Double, report: Long, confirm: Long?) =
        CrowdAlert(id, CrowdKind.POLICE, "", -33.8, 151.0 + lonM / 92_500.0, Double.NaN, "Smith St", report, confirm)

    @Test fun picksConfirmedThenNewestThenClosest() {
        assertEquals("a", mergeNearby(listOf(c("a", 0.0, 10, 50), c("b", 60.0, 90, null))).single().id)
        assertEquals("b", mergeNearby(listOf(c("a", 0.0, 10, 50), c("b", 60.0, 10, 70))).single().id)
        assertEquals("b", mergeNearby(listOf(c("a", 0.0, 10, null), c("b", 60.0, 20, null))).single().id)
        val tie = listOf(c("a", 0.0, 10, null), c("b", 60.0, 10, null))
        assertEquals("a", mergeNearby(tie, 150.0, -33.8, 151.0).single().id)
        assertEquals("b", mergeNearby(tie, 150.0, -33.8, 151.0 + 60.0 / 92_500.0).single().id)
    }

    @Test fun oppositeDirectionsStaySeparate() {
        val x = CrowdAlert("x", CrowdKind.POLICE, "", -33.8, 151.0, 0.0, "S", 1, null)
        val y = CrowdAlert("y", CrowdKind.POLICE, "", -33.8, 151.0005, 180.0, "S", 1, null)
        assertEquals(2, mergeNearby(listOf(x, y)).size)
    }
}
