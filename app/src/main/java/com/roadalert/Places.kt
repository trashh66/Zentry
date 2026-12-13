package com.roadalert

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A saved or recent place */
class Place(val name: String, val address: String, val lat: Double, val lon: Double, val kind: String = "fav") {
    val icon get() = when (kind) { "home" -> R.drawable.ic_home; "work" -> R.drawable.ic_work; "recent" -> R.drawable.ic_recent; "result", "here" -> R.drawable.ic_pin; else -> R.drawable.ic_star }
    fun same(o: Place) = Geo.distance(lat, lon, o.lat, o.lon) < 60

    fun json() = JSONObject().put("n", name).put("a", address).put("la", lat).put("lo", lon).put("k", kind)

    companion object {
        fun of(o: JSONObject) = Place(o.optString("n"), o.optString("a"), o.optDouble("la"), o.optDouble("lo"), o.optString("k", "fav"))

        /** Splits a place label into its name and address */
        fun fromSearch(full: String, lat: Double, lon: Double, kind: String): Place {
            val parts = full.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
            val name = if (parts.size > 1 && parts[0].all { it.isDigit() || it in "-/ab" }) "${parts[0]} ${parts[1]}" else parts.firstOrNull() ?: full
            val skip = if (name.contains(' ') && parts.size > 1 && name.endsWith(parts[1])) 2 else 1
            val rest = parts.drop(skip).filterNot { it == "Australia" || it.matches(Regex("\\d{4}")) }.take(2)
            return Place(name, rest.joinToString(", "), lat, lon, kind)
        }
    }
}

/** Saved places (Home, Work, favourites) and the most recent destinations */
object Places {
    private fun sp(c: Context) = c.getSharedPreferences("places", Context.MODE_PRIVATE)
    private fun load(c: Context, key: String): MutableList<Place> = runCatching {
        val a = JSONArray(sp(c).getString(key, "[]"))
        (0 until a.length()).map { Place.of(a.getJSONObject(it)) }.toMutableList()
    }.getOrElse { ArrayList() }
    private fun store(c: Context, key: String, list: List<Place>) =
        sp(c).edit().putString(key, JSONArray().apply { list.forEach { put(it.json()) } }.toString()).apply()

    /** Home first, then Work, then favourites in the order saved */
    fun saved(c: Context): List<Place> = load(c, "saved").sortedBy { when (it.kind) { "home" -> 0; "work" -> 1; else -> 2 } }
    fun home(c: Context) = saved(c).firstOrNull { it.kind == "home" }
    fun work(c: Context) = saved(c).firstOrNull { it.kind == "work" }

    /** Saves a place; Home and Work replace the old one */
    fun save(c: Context, p: Place) {
        val list = load(c, "saved")
        if (p.kind == "home" || p.kind == "work") list.removeAll { it.kind == p.kind }
        list.removeAll { it.kind == "fav" && it.same(p) && p.kind == "fav" }
        list += p
        store(c, "saved", list)
    }

    fun remove(c: Context, p: Place) = store(c, "saved", load(c, "saved").filterNot { it.kind == p.kind && it.same(p) && it.name == p.name })
    fun isSaved(c: Context, lat: Double, lon: Double) = load(c, "saved").any { Geo.distance(lat, lon, it.lat, it.lon) < 60 }

    fun recent(c: Context): List<Place> = load(c, "recent")
    fun addRecent(c: Context, p: Place) {
        val list = load(c, "recent")
        list.removeAll { it.same(p) }
        list.add(0, Place(p.name, p.address, p.lat, p.lon, "recent"))
        store(c, "recent", list.take(15))
    }
    fun removeRecent(c: Context, p: Place) = store(c, "recent", load(c, "recent").filterNot { it.same(p) })
}
