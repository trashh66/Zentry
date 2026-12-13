package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostTest {
    @Test fun normalLevelLeavesQuietSoundsAlone() {
        assertEquals(0.3f, boost(0.3f, 1f), 1e-6f)
        assertEquals(-0.5f, boost(-0.5f, 1f), 1e-6f)
    }

    @Test fun doubleVolumeIsTwiceAsLoud() {
        assertEquals(0.6f, boost(0.3f, 2f), 1e-6f)
        assertEquals(-0.7f, boost(-0.35f, 2f), 1e-6f)
    }

    @Test fun peaksAreRoundedOffNotCut() {
        val a = boost(0.6f, 2f); val b = boost(0.9f, 2f)
        assertTrue(a > 0.8f && a < 1f && b > a && b < 1f)
        assertTrue(boost(-0.9f, 2f) > -1f)
    }
}
