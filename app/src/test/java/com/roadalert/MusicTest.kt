package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class MusicTest {
    /** A Visualizer-style FFT (re, im pairs) of size [n] with one loud bin at [hz] */
    private fun fftWithTone(hz: Double, n: Int = 1024, rate: Double = 44_100.0, amp: Int = 100): ByteArray {
        val f = ByteArray(n)
        val k = Math.round(hz / (rate / n)).toInt()
        f[2 * k] = (amp * cos(PI / 4)).toInt().toByte(); f[2 * k + 1] = (amp * sin(PI / 4)).toInt().toByte()
        return f
    }

    @Test fun aBassToneLightsTheLeftBarsAndTrebleTheRight() {
        val a = BandAnalyzer()
        val bass = a.bands(fftWithTone(100.0), 44_100.0)
        assertTrue(bass.indexOfFirst { it == bass.max() } < 4)
        val b = BandAnalyzer()
        val treble = b.bands(fftWithTone(8000.0), 44_100.0)
        assertTrue(treble.indexOfFirst { it == treble.max() } > 11)
        assertEquals(1f, treble.max(), 0.01f)
    }

    @Test fun aBassHitJumpsAboveASteadyBassLine() {
        val a = BandAnalyzer()
        var steady = 0f
        repeat(40) { steady = a.bands(fftWithTone(60.0, amp = 40), 44_100.0).max() }
        val hit = a.bands(fftWithTone(60.0, amp = 120), 44_100.0).max()
        assertTrue("hit $hit vs steady $steady", hit > steady + 0.15f)
    }

    @Test fun deepBassReachesTheFirstBar() {
        val out = BandAnalyzer().bands(fftWithTone(45.0), 44_100.0)
        assertTrue(out[0] > 0.5f)
    }

    @Test fun silenceIsNotBlownUp() {
        val a = BandAnalyzer()
        val out = a.bands(ByteArray(1024), 44_100.0)
        assertTrue(out.all { it == 0f })
        assertTrue(!a.heard)
    }

    @Test fun barsRunLateByTheDelay() {
        val q = LevelQueue()
        q.push(1000, floatArrayOf(0.1f)); q.push(1100, floatArrayOf(0.2f)); q.push(1250, floatArrayOf(0.3f))
        assertEquals(0.2f, q.at(1260 - 100)!![0], 0f)
        assertEquals(0.3f, q.at(1260)!![0], 0f)
        assertNull(q.at(900))
        q.push(3000, floatArrayOf(0.4f))
        assertNull(q.at(1300))
    }
}
