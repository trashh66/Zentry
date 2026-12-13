package com.roadalert

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

/** Every crowd alert Zentry has seen */
class HeatDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "heat.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE alerts (id TEXT PRIMARY KEY, kind TEXT NOT NULL, type TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, " +
                "heading REAL, street TEXT, reported INTEGER NOT NULL, confirmed INTEGER, first_seen INTEGER NOT NULL, last_seen INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX alerts_reported ON alerts(reported)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Volatile var version = 0L
        private set

    fun recordAsync(list: List<CrowdAlert>) {
        if (list.isEmpty()) return
        io.execute { runCatching { record(list) } }
    }

    /** Saves new alerts and refreshes known ones */
    fun record(list: List<CrowdAlert>, now: Long = System.currentTimeMillis()): Int {
        var added = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (a in list) {
                val v = ContentValues().apply {
                    put("id", a.id); put("kind", a.kind.name); put("type", a.type)
                    put("lat", a.lat); put("lon", a.lon)
                    if (a.heading.isNaN()) putNull("heading") else put("heading", a.heading)
                    put("street", a.street); put("reported", a.reportTime)
                    a.confirmTime?.let { put("confirmed", it) } ?: putNull("confirmed")
                    put("first_seen", now); put("last_seen", now)
                }
                if (db.insertWithOnConflict("alerts", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
                else db.update("alerts", ContentValues().apply {
                    put("last_seen", now)
                    a.confirmTime?.let { put("confirmed", it) }
                }, "id = ?", arrayOf(a.id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (added > 0) version++
        return added
    }

    class Stats(val total: Int, val byKind: Map<String, Int>, val last24h: Int, val oldest: Long?)

    fun stats(): Stats {
        val db = readableDatabase
        val by = HashMap<String, Int>()
        var total = 0
        db.rawQuery("SELECT kind, COUNT(*) FROM alerts GROUP BY kind", null).use { c ->
            while (c.moveToNext()) { by[c.getString(0)] = c.getInt(1); total += c.getInt(1) }
        }
        val day = db.rawQuery("SELECT COUNT(*) FROM alerts WHERE first_seen >= ?", arrayOf((System.currentTimeMillis() - 86_400_000L).toString())).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val oldest = db.rawQuery("SELECT MIN(first_seen) FROM alerts", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
        return Stats(total, by, day, oldest)
    }

    /** Heat map points for the given kinds */
    fun heatPoints(kinds: Set<CrowdKind>, reports: List<Report>, now: Long = System.currentTimeMillis()): List<Heat.Point> {
        val names = kinds.joinToString(",") { "'${it.name}'" }
        val lats = ArrayList<Double>(); val lons = ArrayList<Double>(); val ws = ArrayList<Double>()
        if (kinds.isNotEmpty()) {
            readableDatabase.rawQuery("SELECT lat, lon, reported, confirmed, last_seen FROM alerts WHERE kind IN ($names)", null).use { c ->
                while (c.moveToNext()) {
                    val reported = c.getLong(2)
                    val lastSign = maxOf(if (c.isNull(3)) reported else c.getLong(3), c.getLong(4))
                    val hoursUp = (lastSign - reported) / 3_600_000.0
                    val strength = 1.0 + (hoursUp / 2).coerceIn(0.0, 1.0)
                    lats += c.getDouble(0); lons += c.getDouble(1); ws += Heat.weight(now - reported) * strength
                }
            }
        }
        for (r in reports) { lats += r.lat; lons += r.lon; ws += Heat.weight(now - r.time) * 1.5 }
        return Heat.bin(lats.toDoubleArray(), lons.toDoubleArray(), ws.toDoubleArray(), lats.size)
    }

    fun csv(): String = buildString {
        append("id,kind,type,latitude,longitude,heading,street,reported_utc,confirmed_utc,first_seen_utc,last_seen_utc\n")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        fun t(c: android.database.Cursor, i: Int) = if (c.isNull(i)) "" else fmt.format(java.util.Date(c.getLong(i)))
        readableDatabase.rawQuery("SELECT id, kind, type, lat, lon, heading, street, reported, confirmed, first_seen, last_seen FROM alerts ORDER BY reported", null).use { c ->
            while (c.moveToNext()) {
                val street = (c.getString(6) ?: "").replace("\"", "\"\"")
                append("${c.getString(0)},${c.getString(1)},${c.getString(2)},${c.getDouble(3)},${c.getDouble(4)},")
                append("${if (c.isNull(5)) "" else c.getDouble(5).toInt()},\"$street\",${t(c, 7)},${t(c, 8)},${t(c, 9)},${t(c, 10)}\n")
            }
        }
    }

    fun deleteAll() { writableDatabase.delete("alerts", null, null); version++ }

    companion object {
        private val io = Executors.newSingleThreadExecutor()
        @Volatile private var instance: HeatDb? = null
        fun get(ctx: Context) = instance ?: synchronized(this) { instance ?: HeatDb(ctx.applicationContext).also { instance = it } }
    }
}
