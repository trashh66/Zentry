package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/** The converter's file-backed lists and sorting */
class ScratchTest {
    private val dir = Files.createTempDirectory("scratch").toFile().apply { deleteOnExit() }
    private fun f(name: String) = File(dir, name)

    @Test fun listsGrowAcrossPieces() {
        BigLongs(f("l"), pieceBits = 4).use { l ->
            for (i in 0 until 1000) l.add(i * 3_000_000_000L)
            assertEquals(1000, l.n)
            for (i in 0 until 1000) assertEquals(i * 3_000_000_000L, l[i])
            l[500] = -7; assertEquals(-7, l[500])
        }
        BigInts(f("i"), pieceBits = 3).use { l ->
            l.size(100)
            assertEquals(0, l[99])
            for (i in 0 until 100) l[i] = -i
            for (i in 0 until 100) assertEquals(-i, l[i])
        }
        assertFalse(f("l").exists()); assertFalse(f("i").exists())
    }

    @Test fun sortsInPiecesAndMerges() {
        val rnd = Random(7)
        val values = LongArray(5000) { rnd.nextLong(0, 2000) * 1_000_003L }
        BigLongs(f("src"), pieceBits = 6).use { src ->
            values.forEach { src.add(it) }
            BigLongs(f("dst"), pieceBits = 5).use { dst ->
                externalSort(src, src.n, dst, f("runs"), unique = true, piece = 300)
                val want = values.distinct().sorted()
                assertEquals(want.size, dst.n)
                for (i in want.indices) assertEquals(want[i], dst[i])
                val idx = SortedIndex(dst)
                for (i in want.indices) assertEquals(i, idx.find(want[i]))
                assertEquals(-1, idx.find(want[0] - 1)); assertEquals(-1, idx.find(want.last() + 1)); assertEquals(-1, idx.find(want[0] + 1))
            }
            BigLongs(f("all"), pieceBits = 5).use { dst ->
                externalSort(src, src.n, dst, f("runs"), unique = false, piece = 333)
                val want = values.sorted()
                assertEquals(want.size, dst.n)
                for (i in want.indices) assertEquals(want[i], dst[i])
            }
        }
        assertFalse(f("runs").exists())
    }

    @Test fun findsInAnEmptyOrOneItemList() {
        BigLongs(f("e")).use { assertEquals(-1, SortedIndex(it).find(5)) }
        BigLongs(f("one")).use { it.add(42); val idx = SortedIndex(it); assertEquals(0, idx.find(42)); assertEquals(-1, idx.find(41)) }
    }
}
