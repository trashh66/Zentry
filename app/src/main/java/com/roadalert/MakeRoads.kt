package com.roadalert

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

/** Makes Zentry's road file ([RoadPack]) from an OpenStreetMap extract (.osm.pbf) */
object MakeRoads {
    const val TILE = 100_000
    const val LEVELS = 5
    private val LEVEL = HashMap<String, Int>().apply {
        for (h in listOf("motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link")) put(h, 0)
        for (h in listOf("secondary", "secondary_link")) put(h, 1)
        for (h in listOf("tertiary", "tertiary_link")) put(h, 2)
        put("unclassified", 3)
        for (h in listOf("residential", "living_street", "service", "road")) put(h, 4)
    }
    private val STYLE_KEYS = listOf("highway", "maxspeed", "oneway", "junction")
    private val NO_SERVICE = setOf("parking_aisle", "driveway", "drive-through", "emergency_access")

    /** The road level of a way (0..4), or -1 if it isn't a road a car can use */
    fun level(t: PbfTags): Int {
        val lv = LEVEL[t["highway"] ?: return -1] ?: return -1
        if (t["area"] == "yes") return -1
        val access = t["access"]; val mv = t["motor_vehicle"]
        if (access == "no" || access == "private" || mv == "no" || mv == "private") return -1
        if (t["service"] in NO_SERVICE) return -1
        return lv
    }

    private fun isFuel(t: PbfTags) = t["amenity"] == "fuel" && t["access"] != "private" && t["access"] != "no"

    class Stats(val roads: Int, val points: Int, val stations: Int, val bytes: Long, val dataTime: Long, val seconds: Double, val limitedSegments: Long = 0) {
        override fun toString() = "%,d roads, %,d points, %,d petrol stations, %,d segments with official limits, %.1f MB in %.0f s".format(roads, points, stations, limitedSegments, bytes / 1e6, seconds)
    }

    /** Reads an OpenStreetMap extract */
    fun make(pbf: File, out: File, progress: (String, Double) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }, zones: File? = null): Stats {
        val t0 = System.nanoTime()
        val reader = PbfReader(pbf)
        out.parentFile?.mkdirs()
        val scratch = ArrayList<Closeable>()
        fun <T : Closeable> keep(c: T): T { scratch += c; return c }
        fun tmp(name: String) = File(out.parentFile ?: File("."), "${out.name}.$name.tmp")
        try {

        val strings = ArrayList<String>(); val stringIdx = HashMap<String, Int>()
        fun sid(s: String) = stringIdx.getOrPut(s) { strings.add(s); strings.size - 1 }
        val styles = ArrayList<IntArray>(); val styleIdx = HashMap<String, Int>()
        val refs = keep(BigLongs(tmp("refs")))
        val wayStart = keep(BigInts(tmp("start"))); val wayLevel = keep(BigInts(tmp("level")))
        val wayStyle = keep(BigInts(tmp("style"))); val wayName = keep(BigInts(tmp("name")))
        val fuelLat = IntList(); val fuelLon = IntList(); val fuelName = IntList(); val fuelBrand = IntList()
        val fuelWayStart = IntList(); val fuelWayName = IntList(); val fuelWayBrand = IntList()
        val fuelRefs = LongList(1 shl 12)

        fun stationNames(t: PbfTags): Pair<Int, Int> {
            val brand = t["brand"] ?: t["operator"]
            val name = t["name"] ?: brand ?: "Petrol station"
            return sid(name) to (if (brand != null) sid(brand) else -1)
        }

        val nodeBlocks = reader.read(object : PbfVisitor() {
            override val wantNodes = true
            override val wantNodeTags = true
            override val wantWays = true
            override fun node(id: Long, lat: Int, lon: Int, tags: PbfTags) {
                if (tags.size == 0 || !isFuel(tags)) return
                val (n, b) = stationNames(tags)
                fuelLat.add(lat); fuelLon.add(lon); fuelName.add(n); fuelBrand.add(b)
            }
            override fun way(id: Long, refs0: LongArray, n: Int, tags: PbfTags) {
                if (n < 2) return
                val lv = level(tags)
                if (lv >= 0) {
                    val key = StringBuilder()
                    for (k in STYLE_KEYS) { val v = tags[k] ?: continue; key.append(k).append('\u0000').append(v).append('\u0001') }
                    val st = styleIdx.getOrPut(key.toString()) {
                        val pairs = ArrayList<Int>()
                        for (k in STYLE_KEYS) { val v = tags[k] ?: continue; pairs.add(sid(k)); pairs.add(sid(v)) }
                        styles.add(pairs.toIntArray()); styles.size - 1
                    }
                    val name = tags["name"] ?: tags["ref"] ?: ""
                    wayStart.add(refs.n); wayLevel.add(lv); wayStyle.add(st); wayName.add(if (name.isEmpty()) -1 else sid(name))
                    for (i in 0 until n) refs.add(refs0[i])
                } else if (isFuel(tags)) {
                    val (nm, b) = stationNames(tags)
                    fuelWayStart.add(fuelRefs.n); fuelWayName.add(nm); fuelWayBrand.add(b)
                    for (i in 0 until n) fuelRefs.add(refs0[i])
                }
            }
        }, { progress("Reading roads… %d%%".format((it * 100).toInt()), it * 0.45) }, cancelled)
        wayStart.add(refs.n); fuelWayStart.add(fuelRefs.n)
        val ways = wayLevel.n

        progress("Sorting points…", 0.45)
        val ids = keep(BigLongs(tmp("ids")))
        val roadN = refs.n
        for (k in 0 until fuelRefs.n) refs.add(fuelRefs.a[k])
        externalSort(refs, refs.n, ids, tmp("runs"), unique = true, cancelled = cancelled)
        refs.n = roadN
        val u = ids.n
        val idx = SortedIndex(ids)
        val lat = keep(BigInts(tmp("lat"))).apply { size(u) }
        val lon = keep(BigInts(tmp("lon"))).apply { size(u) }
        val have = LongArray((u ushr 6) + 1)
        fun has(i: Int) = have[i ushr 6] and (1L shl i) != 0L
        reader.readAt(nodeBlocks, object : PbfVisitor() {
            override val wantNodes = true
            private var cursor = 0
            override fun node(id: Long, lat0: Int, lon0: Int, tags: PbfTags) {
                var i: Int
                if (cursor < u && ids[cursor] <= id) {
                    while (cursor < u && ids[cursor] < id) cursor++
                    i = if (cursor < u && ids[cursor] == id) cursor else -1
                } else i = idx.find(id)
                if (i >= 0) { lat[i] = lat0; lon[i] = lon0; have[i ushr 6] = have[i ushr 6] or (1L shl i) }
            }
        }, { progress("Placing roads… %d%%".format((it * 100).toInt()), 0.45 + it * 0.4) }, cancelled)
        fun index(id: Long) = idx.find(id)

        val pts = keep(BigInts(tmp("pts")))
        val start = keep(BigInts(tmp("wstart"))).apply { size(ways + 1) }
        for (w in 0 until ways) {
            start[w] = pts.n
            for (k in wayStart[w] until wayStart[w + 1]) { val i = index(refs[k]); if (i >= 0 && has(i)) pts.add(i) }
            if (pts.n - start[w] < 2) pts.n = start[w]
            if (w and 0xFFFF == 0 && cancelled()) throw InterruptedException()
        }
        start[ways] = pts.n
        refs.close(); wayStart.close()
        val matcher = zones?.takeIf { it.exists() }?.let {
            progress("Matching speed zones…", 0.86)
            runCatching { SpeedZones.load(it) }.onFailure { e -> System.err.println("speed zones unreadable: $e") }.getOrNull()
        }
        val schoolBytes = matcher?.schoolBytes
        val match = matcher?.let { SpeedZones.Matcher(it) }
        var limited = 0L
        progress("Writing the road file…", 0.88)

        var south = Int.MAX_VALUE; var north = Int.MIN_VALUE; var west = Int.MAX_VALUE; var east = Int.MIN_VALUE
        for (k in 0 until pts.n) { val i = pts[k]; val la = lat[i]; val lo = lon[i]; south = minOf(south, la); north = maxOf(north, la); west = minOf(west, lo); east = maxOf(east, lo) }
        require(pts.n > 0) { "No roads in that file" }
        val s0 = Math.floorDiv(south, TILE) * TILE; val w0 = Math.floorDiv(west, TILE) * TILE
        val rows = Math.floorDiv(north - s0, TILE) + 1; val cols = Math.floorDiv(east - w0, TILE) + 1
        fun row(la: Int) = Math.floorDiv(la - s0, TILE)
        fun col(lo: Int) = Math.floorDiv(lo - w0, TILE)

        val order = LongArray(ways); var kept = 0
        for (w in 0 until ways) {
            if (start[w + 1] - start[w] < 2) continue
            val i = pts[start[w]]
            val key = ((row(lat[i]) * cols + col(lon[i])).toLong() * LEVELS + wayLevel[w])
            order[kept++] = (key shl 32) or w.toLong()
        }
        java.util.Arrays.sort(order, 0, kept)

        val number = keep(BigInts(tmp("number"))).apply { size(u) }; var numbered = 0
        val wayBytes = keep(ByteSink(tmp("ways")))
        val entries = keep(BigLongs(tmp("entries")))
        val seen = HashSet<Int>(); val runs = IntList()
        for (o in 0 until kept) {
            val w = (order[o] and 0xffffffffL).toInt()
            require(wayBytes.n < Int.MAX_VALUE) { "The region is too big for one road file" }
            val off = wayBytes.n.toInt()
            wayBytes.v(wayStyle[w]); wayBytes.v(wayName[w] + 1); wayBytes.v(start[w + 1] - start[w])
            var pn = 0; var pla = 0; var plo = 0
            seen.clear()
            var r0 = 0; var c0 = 0
            for (k in start[w] until start[w + 1]) {
                val i = pts[k]
                var num = number[i]
                if (num == 0) { num = ++numbered; number[i] = num }
                val la = lat[i]; val lo = lon[i]
                wayBytes.z(num - 1 - pn); wayBytes.z(la - pla); wayBytes.z(lo - plo)
                pn = num - 1; pla = la; plo = lo
                val r1 = row(la); val c1 = col(lo)
                if (k == start[w]) { r0 = r1; c0 = c1 }
                for (r in minOf(r0, r1)..maxOf(r0, r1)) for (c in minOf(c0, c1)..maxOf(c0, c1)) seen.add(r * cols + c)
                r0 = r1; c0 = c1
            }
            if (match == null) wayBytes.v(0) else {
                runs.n = 0
                var cur = -1; var cnt = 0
                for (k in start[w] + 1 until start[w + 1]) {
                    val a = pts[k - 1]; val b = pts[k]
                    val c = match.code(lat[a], lon[a], lat[b], lon[b])
                    if (c != 0) limited++
                    if (c == cur) cnt++ else { if (cnt > 0) { runs.add(cnt); runs.add(cur) }; cur = c; cnt = 1 }
                }
                if (cnt > 0) { runs.add(cnt); runs.add(cur) }
                if (runs.n == 2 && runs.a[1] == 0) wayBytes.v(0) else {
                    wayBytes.v(runs.n / 2); for (x in 0 until runs.n) wayBytes.v(runs.a[x])
                }
            }
            if (o and 0xFFFF == 0) { if (cancelled()) throw InterruptedException(); progress("Writing the road file… %d%%".format(o * 100 / kept), 0.88 + 0.1 * o / kept) }
            val lv = wayLevel[w]
            for (t in seen) entries.add(((t.toLong() * LEVELS + lv) shl 32) or off.toLong())
        }
        wayBytes.finish()
        number.close(); pts.close(); start.close()
        val sorted = keep(BigLongs(tmp("sorted")))
        externalSort(entries, entries.n, sorted, tmp("runs"), unique = false, cancelled = cancelled)
        entries.close()

        val lists = Bytes(1 shl 20)
        val table = IntArray(rows * cols + 1)
        var e = 0
        for (t in 0 until rows * cols) {
            table[t] = lists.n
            for (level in 0 until LEVELS) {
                val key = t.toLong() * LEVELS + level
                var end = e
                while (end < sorted.n && (sorted[end] ushr 32) == key) end++
                lists.v(end - e)
                var prev = 0
                for (k in e until end) { val off = (sorted[k] and 0xffffffffL).toInt(); lists.v(off - prev); prev = off }
                e = end
            }
        }
        table[rows * cols] = lists.n

        val sLat = IntList(); val sLon = IntList(); val sName = IntList(); val sBrand = IntList()
        for (k in 0 until fuelLat.n) { sLat.add(fuelLat.a[k]); sLon.add(fuelLon.a[k]); sName.add(fuelName.a[k]); sBrand.add(fuelBrand.a[k]) }
        for (f in 0 until fuelWayName.n) {
            var sl = 0L; var so = 0L; var c = 0
            for (k in fuelWayStart.a[f] until fuelWayStart.a[f + 1]) { val i = index(fuelRefs.a[k]); if (i >= 0 && has(i)) { sl += lat[i]; so += lon[i]; c++ } }
            if (c > 0) { sLat.add((sl / c).toInt()); sLon.add((so / c).toInt()); sName.add(fuelWayName.a[f]); sBrand.add(fuelWayBrand.a[f]) }
        }
        val fuelOrder = (0 until sLat.n).sortedBy { sLat.a[it] }
        val fuel = Bytes(1 shl 16)
        fuel.v(fuelOrder.size)
        var fla = 0; var flo = 0
        for (k in fuelOrder) {
            fuel.z(sLat.a[k] - fla); fuel.z(sLon.a[k] - flo); fla = sLat.a[k]; flo = sLon.a[k]
            fuel.v(sName.a[k] + 1); fuel.v(sBrand.a[k] + 1)
        }

        val strBytes = Bytes(1 shl 20)
        strBytes.v(strings.size)
        for (s in strings) { val b = s.toByteArray(Charsets.UTF_8); strBytes.v(b.size); strBytes.raw(b) }
        val styleBytes = Bytes(1 shl 12)
        styleBytes.v(styles.size)
        for (st in styles) { styleBytes.v(st.size / 2); for (x in st) styleBytes.v(x) }

        val schools = schoolBytes ?: byteArrayOf(0, 0, 0)
        val headLen = 4 + 4 + 8 + 4 * 4 + 4 * 4 + 8 * 7
        val oStrings = headLen.toLong()
        val oStyles = oStrings + strBytes.n
        val oWays = oStyles + styleBytes.n
        val oTable = oWays + wayBytes.n
        val oLists = oTable + 4L * table.size
        val oFuel = oLists + lists.n
        val oSchools = oFuel + fuel.n
        DataOutputStream(BufferedOutputStream(FileOutputStream(out), 1 shl 16)).use { d ->
            d.write("ZRD1".toByteArray(Charsets.US_ASCII))
            d.writeInt(3); d.writeLong(reader.dataTime)
            d.writeInt(south); d.writeInt(west); d.writeInt(north); d.writeInt(east)
            d.writeInt(TILE); d.writeInt(rows); d.writeInt(cols); d.writeInt(LEVELS)
            for (o in longArrayOf(oStrings, oStyles, oWays, oTable, oLists, oFuel, oSchools)) d.writeLong(o)
            d.write(strBytes.a, 0, strBytes.n); d.write(styleBytes.a, 0, styleBytes.n)
            wayBytes.file.inputStream().use { it.copyTo(d, 1 shl 16) }
            for (x in table) d.writeInt(x)
            d.write(lists.a, 0, lists.n); d.write(fuel.a, 0, fuel.n); d.write(schools)
        }
        progress("Done", 1.0)
        return Stats(kept, numbered, fuelOrder.size, out.length(), reader.dataTime, (System.nanoTime() - t0) / 1e9, limited)
        } finally {
            for (c in scratch) runCatching { c.close() }
        }
    }

    private class IntList(cap: Int = 1024) {
        var a = IntArray(maxOf(cap, 16)); var n = 0
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    }
    private class LongList(cap: Int = 1024) {
        var a = LongArray(maxOf(cap, 16)); var n = 0
        fun add(v: Long) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    }
    private class Bytes(cap: Int) {
        var a = ByteArray(cap); var n = 0
        private fun room(k: Int) { if (n + k > a.size) a = a.copyOf(maxOf(a.size * 2, n + k)) }
        fun v(x: Int) {
            require(x >= 0)
            room(5)
            var r = x
            while (true) { val b = r and 0x7f; r = r ushr 7; if (r != 0) a[n++] = (b or 0x80).toByte() else { a[n++] = b.toByte(); return } }
        }
        fun z(x: Int) = v((x shl 1) xor (x shr 31))
        fun raw(b: ByteArray) { room(b.size); System.arraycopy(b, 0, a, n, b.size); n += b.size }
    }
}
