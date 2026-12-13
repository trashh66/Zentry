package com.roadalert

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WzSabreVersionTest {
    @Test fun newerVersionsAreSpotted() {
        assertTrue(versionNewer("2.4", "2.3"))
        assertTrue(versionNewer("2.10", "2.9"))
        assertTrue(versionNewer("3.0", "2.99"))
        assertTrue(versionNewer("2.3.1", "2.3"))
    }

    @Test fun sameOrOlderIsNotAnUpdate() {
        assertFalse(versionNewer("2.3", "2.3"))
        assertFalse(versionNewer("2.3.0", "2.3"))
        assertFalse(versionNewer("2.2", "2.3"))
    }
}
