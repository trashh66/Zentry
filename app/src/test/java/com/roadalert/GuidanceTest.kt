package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidanceTest {
    /** A grid of named streets */
    private fun grid(n: Int): RoadGraph {
        val b = RoadGraph.Builder()
        fun id(r: Int, c: Int) = (r * n + c).toLong()
        fun la(r: Int) = -33.9 + r * 0.0009
        fun lo(c: Int) = 151.1 + c * 0.00108
        for (r in 0 until n) for (c in 0 until n) {
            if (c + 1 < n) b.addWay(longArrayOf(id(r, c), id(r, c + 1)), doubleArrayOf(la(r), la(r)), doubleArrayOf(lo(c), lo(c + 1)), 50.0, 0, "Row $r St")
            if (r + 1 < n) b.addWay(longArrayOf(id(r, c), id(r + 1, c)), doubleArrayOf(la(r), la(r + 1)), doubleArrayOf(lo(c), lo(c)), 50.0, 0, "Col $c Rd")
        }
        return b.build()
    }

    private fun node(g: RoadGraph, r: Int, c: Int) = g.nearest(-33.9 + r * 0.0009, 151.1 + c * 0.00108)

    @Test fun turnsFromAnglesAreRight() {
        assertEquals(Turn.STRAIGHT, Turn.of(10.0))
        assertEquals(Turn.RIGHT, Turn.of(90.0))
        assertEquals(Turn.LEFT, Turn.of(-90.0))
        assertEquals(Turn.SLIGHT_RIGHT, Turn.of(40.0))
        assertEquals(Turn.SHARP_LEFT, Turn.of(-150.0))
        assertEquals(Turn.UTURN, Turn.of(178.0))
    }

    @Test fun findsTheTurnsOnAGridRoute() {
        val g = grid(6)
        val path = (listOf(node(g, 0, 0), node(g, 0, 1), node(g, 0, 2), node(g, 0, 3)) + (1..4).map { node(g, it, 3) }).toIntArray()
        val m = Guidance.maneuvers(g, path)
        assertEquals(2, m.size)
        assertEquals(Turn.LEFT, m[0].turn)
        assertEquals("Col 3 Rd", m[0].road)
        assertEquals("Turn left onto Col 3 Rd", m[0].text)
        assertEquals(300.0, m[0].atM, 15.0)
        assertEquals(Turn.ARRIVE, m[1].turn)
        assertEquals(700.0, m[1].atM, 25.0)
        assertEquals("Row 0 St, Col 3 Rd", Guidance.via(g, path))
    }

    @Test fun saysThingsAtTheRightTime() {
        val m = Maneuver(1000.0, Turn.RIGHT, "George St", 0.0, 0.0)
        assertNull(Guidance.prompt(m, 900.0, 13.9, 0))
        assertEquals(1 to "In 400 metres, turn right onto George St", Guidance.prompt(m, 400.0, 13.9, 0))
        assertNull(Guidance.prompt(m, 300.0, 13.9, 1))
        assertEquals(2 to "Turn right onto George St", Guidance.prompt(m, 90.0, 13.9, 1))
        assertNull(Guidance.prompt(m, 50.0, 13.9, 2))
        assertEquals(2, Guidance.prompt(m, 80.0, 13.9, 0)!!.first)
        assertEquals("1.5 kilometres", Guidance.spoken(1490.0))
        assertTrue(Guidance.spoken(120.0) == "100 metres")
    }
}
