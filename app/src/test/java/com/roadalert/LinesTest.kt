package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LinesTest {
    @Test
    fun times() {
        assertEquals("12 seconds", Lines.time(12.3))
        assertEquals("1 minute", Lines.time(61.0))
        assertEquals("1 minute 30", Lines.time(89.0))
        assertEquals("2 minutes 15", Lines.time(134.0))
    }

    @Test
    fun distances() {
        assertEquals("600 metres", Lines.distance(612.0))
        assertEquals("1.5 kilometres", Lines.distance(1480.0))
        assertEquals("2 kilometres", Lines.distance(2010.0))
    }

    @Test
    fun policeLines() {
        val seen = HashSet<String>()
        val rnd = Random(1)
        repeat(200) {
            val far = Lines.police(900.0, 20.0, Side.SAME, rnd)
            assertTrue(far, far.startsWith("Ayy, we got ") || far.startsWith("Heads up, we've got "))
            if (far.startsWith("Ayy")) assertTrue(far, far.endsWith(", 900 metres, 'bout 45 seconds til intercept, your side of the road"))
            else assertTrue(far, far.endsWith(" up ahead in 900 metres, about 45 seconds out, your side"))
            seen.add(far.split(" ")[if (far.startsWith("Ayy")) 3 else 4])
            val close = Lines.police(350.0, 20.0, Side.OPPOSITE, rnd)
            assertTrue(close, close.startsWith("We got ") || close.startsWith("We've got "))
            assertTrue(close, close.endsWith("up ahead, opposite side of the road") || close.endsWith("up ahead, opposite side"))
            assertFalse(close.contains("metres"))
        }
        assertEquals(setOf("coppers", "police", "twelve"), seen)
        val stopped = Lines.police(900.0, 0.5, Side.CROSS, Random(3))
        assertFalse(stopped, stopped.contains("seconds") || stopped.contains("side"))
    }

    @Test
    fun mobileAndOthers() {
        val m = Lines.mobileCamera(1200.0, 25.0, Side.SAME, Random(2))
        assertTrue(m, m.startsWith("Hey, we've got ") && m.endsWith("up ahead, 'bout 48 seconds til intercept, your side of the road"))
        assertFalse(m.contains("metres"))
        assertEquals("Alright, quick pit stop, 2.4 kilometres away from your location, taking you there now.", Lines.pitStop(2390.0))
        val lines = HashSet<String>(); val rnd = Random(5)
        repeat(100) { lines.add(Lines.funRoute(rnd)) }
        assertEquals(6, lines.size)
        assertTrue("Alright, let's fukking send it" in lines && "Fukk yeah, twistees it is" in lines)
    }
}
