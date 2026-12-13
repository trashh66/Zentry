package com.roadalert

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sqrt

/** Official NSW speed limits (Transport for NSW "Speed Zones" open data, CC BY 4.0) */
object SpeedZones {
    const val SPEED_URL = "https://opendata.transport.nsw.gov.au/data/dataset/4253a054-b377-4b5b-83d1-71385bb6ff33/resource/72cd0f29-f231-4c8c-a885-595946f3f202/download/speedzones.zip"
    const val SCHOOL_URL = "https://opendata.transport.nsw.gov.au/data/dataset/4253a054-b377-4b5b-83d1-71385bb6ff33/resource/b6d7d02c-5625-461c-8b44-bba1a6ef3e0f/download/schoolzones.zip"

    const val VARIABLE = 32
    const val WET = 64
    const val SCHOOL_LINE = 128

    fun kmh(code: Int) = (code and 31) * 10
    fun code(kmh: Int, flags: Int = 0) = if (kmh <= 0) 0 else ((kmh + 5) / 10).coerceIn(1, 31) or flags

    /** A school zone: 40 (usually) during its morning and afternoon times on school days */
    class School(val name: String, val kmh: Int, val am0: Int, val am1: Int, val pm0: Int, val pm1: Int, val calendar: Int,
                 val lat: IntArray, val lon: IntArray) {
        val south = lat.min(); val north = lat.max(); val west = lon.min(); val east = lon.max()
        fun contains(la: Double, lo: Double): Boolean {
            val y = (la * 1e6).toInt(); val x = (lo * 1e6).toInt()
            if (y < south || y > north || x < west || x > east) return false
            var inside = false
            var j = lat.size - 1
            for (i in lat.indices) {
                if ((lat[i] > y) != (lat[j] > y) && x < (lon[j] - lon[i]).toDouble() * (y - lat[i]) / (lat[j] - lat[i]) + lon[i]) inside = !inside
                j = i
            }
            return inside
        }
        val times get() = "${clock(am0)}–${clock(am1)} am, ${clock(pm0)}–${clock(pm1)} pm"
        private fun clock(m: Int) = "%d:%02d".format(((m / 60) + 11) % 12 + 1, m % 60)
    }

    /** School days: [ranges] holds */
    class Calendar(val ranges: IntArray) {
        val lastDay get() = (1 until ranges.size step 3).maxOfOrNull { ranges[it] } ?: 0
        fun isSchoolDay(epochDay: Int, dayOfWeek: Int): Boolean {
            if (epochDay > lastDay || ranges.isEmpty()) {
                val md = java.time.LocalDate.ofEpochDay(epochDay.toLong())
                val summer = (md.monthValue == 12 && md.dayOfMonth >= 19) || (md.monthValue == 1) || (md.monthValue == 2 && md.dayOfMonth < 2)
                return dayOfWeek in 1..5 && !summer
            }
            for (i in ranges.indices step 3) if (epochDay in ranges[i]..ranges[i + 1] && (ranges[i + 2] shr (dayOfWeek - 1)) and 1 == 1) return true
            return false
        }
    }

    class Schools(val calendars: List<Calendar>, val zones: List<School>) {
        /** The school zone you're in that is on right now (local time), or null */
        fun activeAt(lat: Double, lon: Double, now: java.time.LocalDateTime = java.time.LocalDateTime.now()): School? {
            val m = now.hour * 60 + now.minute
            val day = now.toLocalDate().toEpochDay().toInt(); val dow = now.dayOfWeek.value
            for (s in zones) {
                if (!(m in s.am0 until s.am1 || m in s.pm0 until s.pm1)) continue
                if (!s.contains(lat, lon)) continue
                val cal = calendars.getOrNull(s.calendar)
                if (cal == null) { if (dow in 1..5) return s else continue }
                if (cal.isSchoolDay(day, dow)) return s
            }
            return null
        }
        fun near(lat: Double, lon: Double, radiusM: Double): List<School> {
            val d = (radiusM / Geo.metersPerDegLat() * 1e6).toInt(); val y = (lat * 1e6).toInt(); val x = (lon * 1e6).toInt()
            val dx = (d / cos(Math.toRadians(lat))).toInt()
            return zones.filter { it.north >= y - d && it.south <= y + d && it.east >= x - dx && it.west <= x + dx }
        }
        companion object { val NONE = Schools(emptyList(), emptyList()) }
    }

    /** Zone lines, ready for matching */
    class Zones(val lat: IntArray, val lon: IntArray, val segCode: ByteArray, val schoolBytes: ByteArray, val dataTime: Long)

    /** Reads the two zips and writes the zones file */
    fun prepare(speedZip: File, schoolZip: File?, out: File, progress: (String, Double) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): Int {
        var codes = ByteArray(0)
        val recLat = IntList(1 shl 20); val recLon = IntList(1 shl 20); val recStart = IntList(1 shl 16)
        val total = speedZip.length().toDouble()
        val counted = CountingStream(FileInputStream(speedZip))
        ZipInputStream(BufferedInputStream(counted, 1 shl 16)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name.lowercase()
                if (name.endsWith(".dbf")) codes = readDbf(zip) { if (cancelled()) throw InterruptedException(); progress("Reading speed zones… %d%%".format((counted.n * 100 / total).toInt()), 0.8 * counted.n / total) }
                else if (name.endsWith(".shp")) readShp(zip, recStart, recLat, recLon) { if (cancelled()) throw InterruptedException(); progress("Reading speed zones… %d%%".format((counted.n * 100 / total).toInt()), 0.8 * counted.n / total) }
            }
        }
        require(codes.isNotEmpty() && recStart.n > 0) { "That isn't the speed zones download" }
        progress("Reading school zones…", 0.85)
        val schools = if (schoolZip != null && schoolZip.exists()) ZipInputStream(BufferedInputStream(FileInputStream(schoolZip), 1 shl 16)).use { zip ->
            var b: ByteArray? = null
            while (true) { val e = zip.nextEntry ?: break; if (e.name.lowercase().endsWith(".json")) { b = schoolSection(zip); break } }
            b
        } else null
        recStart.add(recLat.n)
        var kept = 0
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { d ->
            d.write("ZSZ1".toByteArray(Charsets.US_ASCII)); d.writeLong(System.currentTimeMillis())
            val body = VarOut(1 shl 22)
            var pla = 0; var plo = 0
            for (r in 0 until minOf(codes.size, recStart.n - 1)) {
                val c = codes[r].toInt() and 0xFF
                val a = recStart.a[r]; val b = recStart.a[r + 1]
                if (c == 0 || b - a < 2) continue
                body.write(c); body.v(b - a)
                for (k in a until b) { body.z(recLat.a[k] - pla); body.z(recLon.a[k] - plo); pla = recLat.a[k]; plo = recLon.a[k] }
                kept++
            }
            d.writeInt(kept); d.write(body.buf(), 0, body.size())
            val s = schools ?: VarOut(4).also { it.v(0); it.v(0); it.v(0) }.toByteArray()
            d.writeInt(s.size); d.write(s)
        }
        if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) }
        progress("Speed zones ready", 0.9)
        return kept
    }

    /** Reads the zones file made by [prepare] */
    fun load(file: File): Zones {
        DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { d ->
            val magic = ByteArray(4); d.readFully(magic)
            require(String(magic, Charsets.US_ASCII) == "ZSZ1") { "Not a speed zones file" }
            val time = d.readLong()
            val n = d.readInt()
            val lat = IntList(1 shl 20); val lon = IntList(1 shl 20); val code = ByteList(1 shl 20)
            var la = 0; var lo = 0
            repeat(n) {
                val c = d.readUnsignedByte(); val pts = uv(d)
                for (k in 0 until pts) { la += zv(d); lo += zv(d); lat.add(la); lon.add(lo); code.add(if (k < pts - 1) c else 0) }
            }
            val sb = ByteArray(d.readInt()); d.readFully(sb)
            return Zones(lat.a.copyOf(lat.n), lon.a.copyOf(lat.n), code.a.copyOf(code.n), sb, time)
        }
    }

    private fun zoneCode(type: String, speed: String, status: String): Int {
        if (status.isNotEmpty() && !status.equals("Existing", true)) return 0
        val kmh = Regex("""(\d+)""").find(speed)?.groupValues?.get(1)?.toIntOrNull() ?: return 0
        val t = type.lowercase()
        val flags = when {
            t.startsWith("school") -> SCHOOL_LINE
            t.startsWith("variable") -> VARIABLE
            t.startsWith("wet") -> WET
            else -> 0
        }
        return code(kmh, flags)
    }

    private fun readDbf(input: InputStream, tick: () -> Unit): ByteArray {
        val d = DataInputStream(input)
        val head = ByteArray(32); d.readFully(head)
        val bb = ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val n = bb.getInt(4); val headLen = bb.getShort(8).toInt() and 0xFFFF; val recLen = bb.getShort(10).toInt() and 0xFFFF
        val fields = ArrayList<Triple<String, Int, Int>>()
        var off = 1; var read = 32
        while (true) {
            val first = d.readUnsignedByte(); read++
            if (first == 0x0D) break
            val f = ByteArray(31); d.readFully(f); read += 31
            val nm = (byteArrayOf(first.toByte()) + f.copyOf(10)).toString(Charsets.ISO_8859_1).substringBefore('\u0000')
            val len = f[15].toInt() and 0xFF
            fields.add(Triple(nm, off, len)); off += len
        }
        d.skipBytes(headLen - read)
        fun field(vararg names: String) = fields.firstOrNull { f -> names.any { it.equals(f.first, true) } }
        val fType = field("Type", "sz_type"); val fSpeed = field("Speed", "sz_speed") ?: error("No speed in the zones file"); val fStatus = field("Status", "sz_status")
        val rec = ByteArray(recLen)
        val out = ByteArray(n)
        fun text(r: ByteArray, f: Triple<String, Int, Int>?) = if (f == null) "" else String(r, f.second, f.third, Charsets.ISO_8859_1).trim()
        for (i in 0 until n) {
            d.readFully(rec)
            out[i] = if (rec[0] == '*'.code.toByte()) 0 else zoneCode(text(rec, fType), text(rec, fSpeed), text(rec, fStatus)).toByte()
            if (i and 0x3FFF == 0) tick()
        }
        return out
    }

    private fun readShp(input: InputStream, start: IntList, lat: IntList, lon: IntList, tick: () -> Unit) {
        val d = DataInputStream(input)
        val head = ByteArray(100); d.readFully(head)
        val fileWords = ByteBuffer.wrap(head).getInt(24).toLong()
        var at = 100L
        var buf = ByteArray(1 shl 16)
        var count = 0
        while (at < fileWords * 2) {
            d.readInt()
            val words = d.readInt()
            val len = words * 2
            if (len > buf.size) buf = ByteArray(len)
            d.readFully(buf, 0, len)
            at += 8 + len
            start.add(lat.n)
            val b = ByteBuffer.wrap(buf, 0, len).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val type = b.getInt(0)
            if (type == 3 || type == 13 || type == 23) {
                val parts = b.getInt(36); val pts = b.getInt(40)
                val p0 = 44 + 4 * parts
                val end = if (parts > 1) b.getInt(44 + 4) else pts
                for (k in 0 until end) {
                    val x = b.getDouble(p0 + 16 * k); val y = b.getDouble(p0 + 16 * k + 8)
                    lon.add(Math.round(Math.toDegrees(x / R) * 1e6).toInt())
                    lat.add(Math.round(Math.toDegrees(2 * atan(exp(y / R)) - Math.PI / 2) * 1e6).toInt())
                }
            }
            if (++count and 0x3FFF == 0) tick()
        }
    }
    private const val R = 6378137.0

    private val CAL = Regex("""StartDate='(\d{4})-(\d\d)-(\d\d)'\s+EndDate='(\d{4})-(\d\d)-(\d\d)'\s+Recurrence='([^']*)'""")

    private fun minutes(t: Any?): Int {
        val m = Regex("""(\d{1,2}):(\d\d)\s*([AaPp])?""").find(t as? String ?: return -1) ?: return -1
        var h = m.groupValues[1].toInt() % 12
        if (m.groupValues[3].equals("p", true)) h += 12 else if (m.groupValues[3].isEmpty()) h = m.groupValues[1].toInt()
        return h * 60 + m.groupValues[2].toInt()
    }

    private fun weekdays(rec: String): Int {
        val dow = rec.trim().split(Regex("\\s+")).getOrNull(3) ?: return 0x1F
        if (dow == "*") return 0x7F
        var mask = 0
        for (part in dow.split(',')) {
            val ab = part.split('-').mapNotNull { it.toIntOrNull() }
            if (ab.isEmpty()) continue
            for (x in ab[0]..(ab.getOrNull(1) ?: ab[0])) { val iso = if (x == 0) 7 else x; mask = mask or (1 shl (iso - 1)) }
        }
        return if (mask == 0) 0x1F else mask
    }

    /** Streams SchoolZones.json into the school section bytes */
    private fun schoolSection(input: InputStream): ByteArray {
        val cals = ArrayList<IntArray>(); val calIdx = HashMap<String, Int>()
        val body = VarOut(1 shl 20); var count = 0
        val names = ArrayList<String>()
        StreamJson(InputStreamReader(input, Charsets.UTF_8)).items { el ->
            val f = el as? Map<*, *> ?: return@items
            if (f["json_geometry"] == null) return@items
            val geom = f["json_geometry"] as? Map<*, *> ?: return@items
            val ring = when (geom["type"]) {
                "Polygon" -> (geom["coordinates"] as? List<*>)?.firstOrNull() as? List<*>
                "MultiPolygon" -> ((geom["coordinates"] as? List<*>)?.firstOrNull() as? List<*>)?.firstOrNull() as? List<*>
                else -> null
            } ?: return@items
            if (ring.size < 3) return@items
            val kmh = Regex("""(\d+)""").find(f["SZ_SPEED"] as? String ?: "40")?.groupValues?.get(1)?.toIntOrNull() ?: 40
            val am0 = minutes(f["START_TIME_AM"]); val am1 = minutes(f["END_TIME_AM"]); val pm0 = minutes(f["START_TIME_PM"]); val pm1 = minutes(f["END_TIME_PM"])
            val calText = f["OP_CAL"] as? String ?: ""
            val cal = calIdx.getOrPut(calText) {
                val r = ArrayList<Int>()
                for (m in CAL.findAll(calText)) {
                    val g = m.groupValues
                    r.add(java.time.LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt()).toEpochDay().toInt())
                    r.add(java.time.LocalDate.of(g[4].toInt(), g[5].toInt(), g[6].toInt()).toEpochDay().toInt())
                    r.add(weekdays(g[7]))
                }
                cals.add(r.toIntArray()); cals.size - 1
            }
            body.v(cal); body.v(kmh)
            body.v(maxOf(am0, 0)); body.v(maxOf(am1, 0)); body.v(maxOf(pm0, 0)); body.v(maxOf(pm1, 0))
            val nm = (f["SCL_NAME"] as? String)?.trim() ?: ""
            body.v(names.size); names.add(nm)
            body.v(ring.size)
            var pla = 0; var plo = 0
            for (p in ring) {
                val xy = p as List<*>
                val lo = Math.round((xy[0] as Double) * 1e6).toInt(); val la = Math.round((xy[1] as Double) * 1e6).toInt()
                body.z(la - pla); body.z(lo - plo); pla = la; plo = lo
            }
            count++
        }
        val out = VarOut(body.size() + 4096)
        out.v(cals.size)
        for (c in cals) { out.v(c.size / 3); for (i in c.indices step 3) { out.v(c[i]); out.v(c[i + 1] - c[i]); out.v(c[i + 2]) } }
        out.v(names.size)
        for (s in names) { val b = s.toByteArray(Charsets.UTF_8); out.v(b.size); out.write(b, 0, b.size) }
        out.v(count)
        out.write(body.buf(), 0, body.size())
        return out.toByteArray()
    }

    /** Reads a school section (from the zones file or the road file) */
    fun readSchools(b: ByteBuffer): Schools {
        val cals = List(uv(b)) {
            val n = uv(b)
            val r = IntArray(n * 3)
            for (i in 0 until n) { val a = uv(b); r[i * 3] = a; r[i * 3 + 1] = a + uv(b); r[i * 3 + 2] = uv(b) }
            Calendar(r)
        }
        val names = Array(uv(b)) { val len = uv(b); val by = ByteArray(len); b.get(by); String(by, Charsets.UTF_8) }
        val zones = List(uv(b)) {
            val cal = uv(b); val kmh = uv(b); val am0 = uv(b); val am1 = uv(b); val pm0 = uv(b); val pm1 = uv(b)
            val nm = names.getOrElse(uv(b)) { "" }
            val n = uv(b)
            val la = IntArray(n); val lo = IntArray(n); var y = 0; var x = 0
            for (k in 0 until n) { y += zv(b); x += zv(b); la[k] = y; lo[k] = x }
            School(nm, kmh, am0, am1, pm0, pm1, cal, la, lo)
        }
        return Schools(cals, zones)
    }

    /** Finds the zone line lying along a road segment */
    class Matcher(private val z: Zones) {
        private val cell = 1000
        private val lat0: Int; private val lon0: Int; private val cols: Int
        private val keys: LongArray

        init {
            var s = Int.MAX_VALUE; var w = Int.MAX_VALUE; var e = Int.MIN_VALUE
            for (i in z.lat.indices) { s = minOf(s, z.lat[i]); w = minOf(w, z.lon[i]); e = maxOf(e, z.lon[i]) }
            lat0 = s - 2 * cell; lon0 = w - 2 * cell; cols = (e - lon0) / cell + 4
            var k = LongArray(z.lat.size + (z.lat.size shr 2)); var n = 0
            for (i in 0 until z.lat.size - 1) {
                if (z.segCode[i].toInt() == 0) continue
                val dy = z.lat[i + 1] - z.lat[i]; val dx = z.lon[i + 1] - z.lon[i]
                val steps = maxOf(abs(dy), abs(dx)) / (cell / 2) + 1
                var last = -1L
                for (t in 0..steps) {
                    val c = cellOf(z.lat[i] + (dy.toLong() * t / steps).toInt(), z.lon[i] + (dx.toLong() * t / steps).toInt())
                    if (c == last) continue
                    last = c
                    if (n == k.size) k = k.copyOf(n + (n shr 1))
                    k[n++] = (c shl 32) or i.toLong()
                }
            }
            java.util.Arrays.sort(k, 0, n)
            keys = k.copyOf(n)
        }

        private fun cellOf(la: Int, lo: Int): Long = ((la - lat0) / cell).toLong() * cols + (lo - lon0) / cell

        private fun lower(key: Long): Int {
            var lo = 0; var hi = keys.size
            while (lo < hi) { val m = (lo + hi) ushr 1; if (keys[m] < key) lo = m + 1 else hi = m }
            return lo
        }

        /** The limit code for a road segment (micro-degrees), or 0 if no zone line matches */
        fun code(la1: Int, lo1: Int, la2: Int, lo2: Int): Int {
            val my = (la1 + la2) / 2; val mx = (lo1 + lo2) / 2
            if (my < lat0 || mx < lon0) return 0
            val ky = 0.1111949; val kx = ky * cos(Math.toRadians(my / 1e6))
            val ry = (la2 - la1) * ky; val rx = (lo2 - lo1) * kx
            val rLen = sqrt(ry * ry + rx * rx)
            val r = (my - lat0) / cell; val c = (mx - lon0) / cell
            var best = 0; var bestScore = Double.MAX_VALUE
            for (row in r - 1..r + 1) {
                val from = (row.toLong() * cols + c - 1) shl 32
                val to = (row.toLong() * cols + c + 2) shl 32
                var p = lower(from)
                while (p < keys.size && keys[p] < to) {
                    val i = (keys[p] and 0xFFFFFFFFL).toInt(); p++
                    val code = z.segCode[i].toInt() and 0xFF
                    val ay = (z.lat[i] - my) * ky; val ax = (z.lon[i] - mx) * kx
                    val by = (z.lat[i + 1] - my) * ky; val bx = (z.lon[i + 1] - mx) * kx
                    val sy = by - ay; val sx = bx - ax
                    val sl = sy * sy + sx * sx
                    val t = if (sl == 0.0) 0.0 else (-(ay * sy + ax * sx) / sl).coerceIn(0.0, 1.0)
                    val py = ay + sy * t; val px = ax + sx * t
                    val dist = sqrt(py * py + px * px)
                    if (dist > 20) continue
                    var angle = 0.0
                    if (rLen >= 8 && sl > 1) {
                        val cosA = abs(ry * sy + rx * sx) / (rLen * sqrt(sl))
                        angle = Math.toDegrees(kotlin.math.acos(cosA.coerceIn(0.0, 1.0)))
                        if (angle > 30) continue
                    }
                    val score = dist + angle * 0.4 + (if (code and SCHOOL_LINE != 0) 1000 else 0)
                    if (score < bestScore) { bestScore = score; best = code }
                }
            }
            return if (best and SCHOOL_LINE != 0) 0 else best
        }
    }

    private class CountingStream(i: InputStream) : java.io.FilterInputStream(i) {
        var n = 0L
        override fun read(): Int { val r = super.read(); if (r >= 0) n++; return r }
        override fun read(b: ByteArray, off: Int, len: Int): Int { val r = super.read(b, off, len); if (r > 0) n += r; return r }
        override fun skip(k: Long): Long { val r = super.skip(k); n += r; return r }
    }
    class IntList(cap: Int = 1024) { var a = IntArray(maxOf(cap, 16)); var n = 0; fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v } }
    private class ByteList(cap: Int) { var a = ByteArray(cap); var n = 0; fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v.toByte() } }
    /** Byte buffer with the road file's varints ("v" unsigned LEB128, "z" zigzag) */
    class VarOut(cap: Int) : ByteArrayOutputStream(cap) {
        fun v(x: Int) { require(x >= 0); var r = x; while (true) { val b = r and 0x7f; r = r ushr 7; if (r != 0) write(b or 0x80) else { write(b); return } } }
        fun z(x: Int) = v((x shl 1) xor (x shr 31))
        fun buf(): ByteArray = buf
    }
    private fun uv(d: DataInputStream): Int { var r = 0; var s = 0; while (true) { val x = d.readUnsignedByte(); r = r or ((x and 0x7F) shl s); if (x < 0x80) return r; s += 7 } }
    private fun zv(d: DataInputStream): Int { val u = uv(d); return (u ushr 1) xor -(u and 1) }
    fun uv(b: ByteBuffer): Int { var r = 0; var s = 0; while (true) { val x = b.get().toInt(); r = r or ((x and 0x7F) shl s); if (x >= 0) return r; s += 7 } }
    fun zv(b: ByteBuffer): Int { val u = uv(b); return (u ushr 1) xor -(u and 1) }
}
