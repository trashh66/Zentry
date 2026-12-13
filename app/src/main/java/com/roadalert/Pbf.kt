package com.roadalert

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.zip.Inflater

/** The tags of one node or way, read straight from the block's string table */
class PbfTags {
    internal var strings: Array<String> = emptyArray()
    internal var keys = IntArray(32)
    internal var vals = IntArray(32)
    var size = 0
        internal set

    internal fun add(k: Int, v: Int) {
        if (size == keys.size) { keys = keys.copyOf(size * 2); vals = vals.copyOf(size * 2) }
        keys[size] = k; vals[size] = v; size++
    }

    operator fun get(key: String): String? {
        for (i in 0 until size) if (strings[keys[i]] == key) return strings[vals[i]]
        return null
    }

    fun toMap(): Map<String, String> = (0 until size).associate { strings[keys[it]] to strings[vals[it]] }
}

/** What a pass over the file wants to see */
abstract class PbfVisitor {
    open val wantNodes = false
    open val wantNodeTags = false
    open val wantWays = false
    /** [lat] and [lon] in micro-degrees */
    open fun node(id: Long, lat: Int, lon: Int, tags: PbfTags) {}
    /** [refs] holds [n] node ids (the array is reused: copy what you keep) */
    open fun way(id: Long, refs: LongArray, n: Int, tags: PbfTags) {}
}

class PbfReader(private val file: File) {
    var dataTime = 0L
        private set

    private val inflater = Inflater()
    private var raw = ByteArray(1 shl 20)
    private val tags = PbfTags()
    private var refs = LongArray(2048)

    /** Reads the whole file, calling [v] for what it wants */
    fun read(v: PbfVisitor, progress: (Double) -> Unit = {}, cancelled: () -> Boolean = { false }): LongArray {
        val total = file.length().toDouble()
        val nodeBlocks = ArrayList<Long>()
        DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { input ->
            var offset = 0L
            var lastShown = 0.0
            while (true) {
                if (cancelled()) throw InterruptedException("cancelled")
                val at = offset
                val len = try { input.readInt() } catch (_: EOFException) { break }
                val header = ByteArray(len).also { input.readFully(it) }
                val (type, size) = blobHeader(header)
                val blob = ByteArray(size).also { input.readFully(it) }
                offset += 4L + len + size
                val n = unpack(blob)
                if (type == "OSMHeader") headerBlock(n)
                else if (type == "OSMData" && block(n, v)) nodeBlocks.add(at)
                val f = offset / total
                if (f - lastShown >= 0.005) { lastShown = f; progress(f) }
            }
        }
        progress(1.0)
        return nodeBlocks.toLongArray()
    }

    /** Reads only the blocks at [offsets] (from [read]) */
    fun readAt(offsets: LongArray, v: PbfVisitor, progress: (Double) -> Unit = {}, cancelled: () -> Boolean = { false }) {
        RandomAccessFile(file, "r").use { f ->
            for ((i, at) in offsets.withIndex()) {
                if (cancelled()) throw InterruptedException("cancelled")
                f.seek(at)
                val len = f.readInt()
                val header = ByteArray(len).also { f.readFully(it) }
                val (type, size) = blobHeader(header)
                val blob = ByteArray(size).also { f.readFully(it) }
                if (type == "OSMData") block(unpack(blob), v)
                if (i % 20 == 0) progress(i.toDouble() / offsets.size)
            }
        }
        progress(1.0)
    }

    private fun blobHeader(b: ByteArray): Pair<String, Int> {
        val p = Pb(b, 0, b.size)
        var type = ""; var size = 0
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> { val n = p.len(); type = String(b, p.pos, n, Charsets.UTF_8); p.pos += n }
                3 -> size = p.varint().toInt()
                else -> p.skip(t and 7)
            }
        }
        return type to size
    }

    /** The blob's contents (inflated if compressed); returns the length, data in [raw] */
    private fun unpack(b: ByteArray): Int {
        val p = Pb(b, 0, b.size)
        var rawSize = 0; var zStart = -1; var zLen = 0; var rStart = -1; var rLen = 0
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> { rLen = p.len(); rStart = p.pos; p.pos += rLen }
                2 -> rawSize = p.varint().toInt()
                3 -> { zLen = p.len(); zStart = p.pos; p.pos += zLen }
                else -> p.skip(t and 7)
            }
        }
        if (rStart >= 0) {
            if (raw.size < rLen) raw = ByteArray(rLen)
            System.arraycopy(b, rStart, raw, 0, rLen); return rLen
        }
        require(zStart >= 0) { "Unsupported PBF compression (only zlib is read)" }
        if (raw.size < rawSize) raw = ByteArray(rawSize)
        inflater.reset()
        inflater.setInput(b, zStart, zLen)
        var got = 0
        while (got < rawSize) {
            val k = inflater.inflate(raw, got, rawSize - got)
            if (k == 0 && (inflater.finished() || inflater.needsInput())) break
            got += k
        }
        return got
    }

    private fun headerBlock(n: Int) {
        val p = Pb(raw, 0, n)
        while (p.more()) {
            val t = p.tag()
            if (t ushr 3 == 32) dataTime = p.varint() * 1000 else p.skip(t and 7)
        }
    }

    /** Parses one PrimitiveBlock; returns true if it held nodes */
    private fun block(n: Int, v: PbfVisitor): Boolean {
        val b = raw
        val p = Pb(b, 0, n)
        var strStart = -1; var strEnd = -1
        val groups = ArrayList<IntArray>()
        var gran = 100L; var latOff = 0L; var lonOff = 0L
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> { val l = p.len(); strStart = p.pos; strEnd = p.pos + l; p.pos += l }
                2 -> { val l = p.len(); groups.add(intArrayOf(p.pos, p.pos + l)); p.pos += l }
                17 -> gran = p.varint()
                19 -> latOff = p.varint()
                20 -> lonOff = p.varint()
                else -> p.skip(t and 7)
            }
        }
        var hasNodes = false; var hasWays = false
        for (g in groups) {
            val q = Pb(b, g[0], g[1])
            while (q.more()) {
                val t = q.tag(); val f = t ushr 3
                if (f == 1 || f == 2) hasNodes = true
                if (f == 3) hasWays = true
                q.skip(t and 7)
            }
        }
        val needStrings = (hasNodes && v.wantNodes && v.wantNodeTags) || (hasWays && v.wantWays)
        tags.strings = if (needStrings && strStart >= 0) strings(strStart, strEnd) else emptyArray()
        for (g in groups) {
            val q = Pb(b, g[0], g[1])
            while (q.more()) {
                val t = q.tag()
                when (t ushr 3) {
                    1 -> { val l = q.len(); if (v.wantNodes) plainNode(q.pos, q.pos + l, gran, latOff, lonOff, v); q.pos += l }
                    2 -> { val l = q.len(); if (v.wantNodes) dense(q.pos, q.pos + l, gran, latOff, lonOff, v); q.pos += l }
                    3 -> { val l = q.len(); if (v.wantWays) way(q.pos, q.pos + l, v); q.pos += l }
                    else -> q.skip(t and 7)
                }
            }
        }
        return hasNodes
    }

    private fun strings(start: Int, end: Int): Array<String> {
        val out = ArrayList<String>(1024)
        val p = Pb(raw, start, end)
        while (p.more()) {
            val t = p.tag()
            if (t ushr 3 == 1) { val l = p.len(); out.add(String(raw, p.pos, l, Charsets.UTF_8)); p.pos += l } else p.skip(t and 7)
        }
        return out.toTypedArray()
    }

    private fun micro(off: Long, gran: Long, v: Long): Int = Math.round((off + gran * v) / 1000.0).toInt()

    private fun dense(start: Int, end: Int, gran: Long, latOff: Long, lonOff: Long, v: PbfVisitor) {
        val p = Pb(raw, start, end)
        var ids = -1; var idsEnd = 0; var lats = -1; var latsEnd = 0; var lons = -1; var lonsEnd = 0; var kv = -1; var kvEnd = 0
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> { val l = p.len(); ids = p.pos; idsEnd = p.pos + l; p.pos += l }
                8 -> { val l = p.len(); lats = p.pos; latsEnd = p.pos + l; p.pos += l }
                9 -> { val l = p.len(); lons = p.pos; lonsEnd = p.pos + l; p.pos += l }
                10 -> { val l = p.len(); kv = p.pos; kvEnd = p.pos + l; p.pos += l }
                else -> p.skip(t and 7)
            }
        }
        if (ids < 0) return
        val pi = Pb(raw, ids, idsEnd); val pa = Pb(raw, lats, latsEnd); val po = Pb(raw, lons, lonsEnd)
        val pk = if (kv >= 0 && v.wantNodeTags) Pb(raw, kv, kvEnd) else null
        var id = 0L; var la = 0L; var lo = 0L
        while (pi.more()) {
            id += zig(pi.varint()); la += zig(pa.varint()); lo += zig(po.varint())
            tags.size = 0
            if (pk != null) while (pk.more()) {
                val k = pk.varint().toInt()
                if (k == 0) break
                tags.add(k, pk.varint().toInt())
            }
            v.node(id, micro(latOff, gran, la), micro(lonOff, gran, lo), tags)
        }
    }

    private fun plainNode(start: Int, end: Int, gran: Long, latOff: Long, lonOff: Long, v: PbfVisitor) {
        val p = Pb(raw, start, end)
        var id = 0L; var la = 0L; var lo = 0L
        var ks = -1; var ke = 0; var vs = -1; var ve = 0
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> id = zig(p.varint())
                2 -> { val l = p.len(); ks = p.pos; ke = p.pos + l; p.pos += l }
                3 -> { val l = p.len(); vs = p.pos; ve = p.pos + l; p.pos += l }
                8 -> la = zig(p.varint())
                9 -> lo = zig(p.varint())
                else -> p.skip(t and 7)
            }
        }
        tags.size = 0
        if (v.wantNodeTags && ks >= 0 && vs >= 0) { val a = Pb(raw, ks, ke); val b = Pb(raw, vs, ve); while (a.more() && b.more()) tags.add(a.varint().toInt(), b.varint().toInt()) }
        v.node(id, micro(latOff, gran, la), micro(lonOff, gran, lo), tags)
    }

    private fun way(start: Int, end: Int, v: PbfVisitor) {
        val p = Pb(raw, start, end)
        var id = 0L
        var ks = -1; var ke = 0; var vs = -1; var ve = 0; var rs = -1; var re = 0
        while (p.more()) {
            val t = p.tag()
            when (t ushr 3) {
                1 -> id = p.varint()
                2 -> { val l = p.len(); ks = p.pos; ke = p.pos + l; p.pos += l }
                3 -> { val l = p.len(); vs = p.pos; ve = p.pos + l; p.pos += l }
                8 -> { val l = p.len(); rs = p.pos; re = p.pos + l; p.pos += l }
                else -> p.skip(t and 7)
            }
        }
        tags.size = 0
        if (ks >= 0 && vs >= 0) { val a = Pb(raw, ks, ke); val b = Pb(raw, vs, ve); while (a.more() && b.more()) tags.add(a.varint().toInt(), b.varint().toInt()) }
        var n = 0
        if (rs >= 0) {
            val r = Pb(raw, rs, re)
            var ref = 0L
            while (r.more()) {
                ref += zig(r.varint())
                if (n == refs.size) refs = refs.copyOf(n * 2)
                refs[n++] = ref
            }
        }
        v.way(id, refs, n, tags)
    }

    private companion object {
        fun zig(v: Long) = (v ushr 1) xor -(v and 1)
    }
}

/** Protocol-buffer field reader over a byte range */
internal class Pb(private val b: ByteArray, var pos: Int, private val end: Int) {
    fun more() = pos < end
    fun varint(): Long {
        var r = 0L; var s = 0
        while (true) {
            val x = b[pos++].toInt()
            r = r or ((x and 0x7f).toLong() shl s)
            if (x >= 0) return r
            s += 7
        }
    }
    fun tag() = varint().toInt()
    fun len() = varint().toInt()
    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> pos += 8
            2 -> { val n = len(); pos += n }
            5 -> pos += 4
            else -> throw IllegalStateException("Bad PBF data (wire type $wire)")
        }
    }
}
