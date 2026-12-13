package com.roadalert

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel

/** A growable list of longs in a file, in 64 MB pieces */
class BigLongs(private val file: File, private val pieceBits: Int = 23) : Closeable {
    private val raf = RandomAccessFile(file, "rw")
    private val pieces = ArrayList<LongBuffer>()
    private val mask = (1 shl pieceBits) - 1
    var n = 0

    private fun piece(p: Int): LongBuffer {
        while (pieces.size <= p) pieces += raf.channel.map(FileChannel.MapMode.READ_WRITE, pieces.size.toLong() shl (pieceBits + 3), 8L shl pieceBits)
            .order(ByteOrder.nativeOrder()).asLongBuffer()
        return pieces[p]
    }

    operator fun get(i: Int): Long = pieces[i ushr pieceBits].get(i and mask)
    operator fun set(i: Int, v: Long) { piece(i ushr pieceBits).put(i and mask, v) }
    fun add(v: Long) { set(n, v); n++ }
    /** Makes room for [size] entries (new ones are 0) and sets [n] to it */
    fun size(size: Int) { if (size > 0) piece((size - 1) ushr pieceBits); n = size }

    override fun close() { pieces.clear(); runCatching { raf.close() }; file.delete() }
}

/** A growable list of ints in a file, in 64 MB pieces */
class BigInts(private val file: File, private val pieceBits: Int = 24) : Closeable {
    private val raf = RandomAccessFile(file, "rw")
    private val pieces = ArrayList<IntBuffer>()
    private val mask = (1 shl pieceBits) - 1
    var n = 0

    private fun piece(p: Int): IntBuffer {
        while (pieces.size <= p) pieces += raf.channel.map(FileChannel.MapMode.READ_WRITE, pieces.size.toLong() shl (pieceBits + 2), 4L shl pieceBits)
            .order(ByteOrder.nativeOrder()).asIntBuffer()
        return pieces[p]
    }

    operator fun get(i: Int): Int = pieces[i ushr pieceBits].get(i and mask)
    operator fun set(i: Int, v: Int) { piece(i ushr pieceBits).put(i and mask, v) }
    fun add(v: Int) { set(n, v); n++ }
    fun size(size: Int) { if (size > 0) piece((size - 1) ushr pieceBits); n = size }

    override fun close() { pieces.clear(); runCatching { raf.close() }; file.delete() }
}

/** Bytes written straight to a file, with varints; [n] is how many so far */
class ByteSink(val file: File) : Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    var n = 0L
        private set

    fun v(x: Int) {
        require(x >= 0)
        var r = x
        while (true) { val b = r and 0x7f; r = r ushr 7; if (r != 0) { out.write(b or 0x80); n++ } else { out.write(b); n++; return } }
    }
    fun z(x: Int) = v((x shl 1) xor (x shr 31))
    fun finish() = out.close()
    override fun close() { runCatching { out.close() }; file.delete() }
}

/** Sorts the first [n] of [src] into [dst] */
fun externalSort(src: BigLongs, n: Int, dst: BigLongs, runsFile: File, unique: Boolean, piece: Int = 1 shl 22, cancelled: () -> Boolean = { false }) {
    dst.n = 0
    if (n == 0) return
    val buf = LongArray(minOf(piece, n))
    BigLongs(runsFile).use { runs ->
        val starts = ArrayList<Int>(); val ends = ArrayList<Int>()
        var s = 0
        while (s < n) {
            if (cancelled()) throw InterruptedException()
            val m = minOf(piece, n - s)
            for (i in 0 until m) buf[i] = src[s + i]
            java.util.Arrays.sort(buf, 0, m)
            starts += runs.n
            for (i in 0 until m) if (!unique || i == 0 || buf[i] != buf[i - 1]) runs.add(buf[i])
            ends += runs.n
            s += m
        }
        val k = starts.size
        val pos = IntArray(k) { starts[it] }; val end = IntArray(k) { ends[it] }
        val head = LongArray(k) { runs[pos[it]] }
        val heap = IntArray(k) { it }; var size = k
        fun less(a: Int, b: Int) = head[heap[a]] < head[heap[b]]
        fun down(i0: Int) {
            var i = i0
            while (true) {
                val l = 2 * i + 1; val r = l + 1; var m = i
                if (l < size && less(l, m)) m = l
                if (r < size && less(r, m)) m = r
                if (m == i) return
                val t = heap[i]; heap[i] = heap[m]; heap[m] = t; i = m
            }
        }
        for (i in size / 2 - 1 downTo 0) down(i)
        var last = 0L; var any = false; var count = 0
        while (size > 0) {
            val r = heap[0]; val v = head[r]
            if (!unique || !any || v != last) { dst.add(v); last = v; any = true }
            pos[r]++
            if (pos[r] < end[r]) head[r] = runs[pos[r]] else { heap[0] = heap[--size] }
            down(0)
            if (++count and 0xFFFFF == 0 && cancelled()) throw InterruptedException()
        }
    }
}

/** Finds a value's position in a sorted list of distinct longs quickly */
class SortedIndex(private val ids: BigLongs) {
    private val u = ids.n
    private val base = if (u > 0) ids[0] else 0L
    private val top = if (u > 0) ids[u - 1] - base else 0L
    private val shift = maxOf(0, 64 - java.lang.Long.numberOfLeadingZeros(top) - 20)
    private val starts = IntArray(((top ushr shift) + 2).toInt())

    init {
        var b = 0
        for (i in 0 until u) { val bi = ((ids[i] - base) ushr shift).toInt(); while (b <= bi) starts[b++] = i }
        while (b < starts.size) starts[b++] = u
    }

    /** The position of [id], or -1 */
    fun find(id: Long): Int {
        val k = id - base
        if (u == 0 || k < 0 || k > top) return -1
        val b = (k ushr shift).toInt()
        var lo = starts[b]; var hi = starts[b + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = ids[mid]
            if (v < id) lo = mid + 1 else if (v > id) hi = mid - 1 else return mid
        }
        return -1
    }
}
