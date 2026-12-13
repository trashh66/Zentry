package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OffRouteTest {
    @Test fun stoppedOrCrawlingNeverCounts() {
        assertNull(offRouteLimit(0.0, joined = true))
        assertNull(offRouteLimit(2.0, joined = true))
        assertNull(offRouteLimit(Double.NaN, joined = true))
        assertNull(offRouteLimit(0.5, joined = false))
    }

    @Test fun beforeJoiningOnlyFarOffCounts() {
        assertEquals(100.0, offRouteLimit(10.0, joined = false)!!, 0.0)
    }

    @Test fun onTheRouteAboutTwentyFiveMetres() {
        assertEquals(25.0, offRouteLimit(10.0, joined = true)!!, 1e-9)
        assertEquals(40.0, offRouteLimit(50.0, joined = true)!!, 0.0)
    }
}
