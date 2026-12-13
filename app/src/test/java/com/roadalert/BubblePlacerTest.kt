package com.roadalert

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BubblePlacerTest {
    /** A straight north-south route at [lon], from lat -33.70 to -33.80 */
    private fun line(lon: Double) = (0..200).map { -33.70 - it * 0.0005 to lon }

    @Test fun bubblesOnCloseRoutesDoNotOverlap() {
        val routes = listOf(line(151.10), line(151.104), line(151.108))
        val sizes = List(3) { 110.0 to 56.0 }
        val spots = BubblePlacer.place(routes, sizes, 0, 11.0)
        val mPerDp = 40_075_016.7 * kotlin.math.cos(Math.toRadians(-33.75)) / (512.0 * Math.pow(2.0, 11.0))
        for (a in 0 until 3) for (b in a + 1 until 3) {
            val dx = abs(spots[a].second - spots[b].second) * 111_320 * kotlin.math.cos(Math.toRadians(-33.75))
            val dy = abs(spots[a].first - spots[b].first) * 111_320
            val apart = dx >= 118 * mPerDp || dy >= 62 * mPerDp
            assertTrue("bubbles $a and $b overlap", apart)
        }
    }

    @Test fun bubbleGoesWhereRoutesPart() {
        val shared = line(151.10)
        val other = shared.mapIndexed { k, (la, lo) -> la to (if (k in 80..120) lo + 0.02 else lo) }
        val spots = BubblePlacer.place(listOf(shared, other), List(2) { 100.0 to 50.0 }, 0, 14.0)
        assertTrue(spots[1].second > 151.11)
    }
}
