package com.roadalert

/** The countries and states/provinces a user can pick in "Where do you drive?" */
class Region(
    val id: String,
    val name: String,
    val country: String,
    val lon: DoubleArray, val lat: DoubleArray,
) {
    val south = lat.min(); val north = lat.max(); val west = lon.min(); val east = lon.max()

    /** Inside the outline (even-odd rule) */
    fun contains(la: Double, lo: Double): Boolean {
        if (la < south || la > north || lo < west || lo > east) return false
        var inside = false
        var j = lon.size - 1
        for (i in lon.indices) {
            if ((lat[i] > la) != (lat[j] > la) && lo < (lon[j] - lon[i]) * (la - lat[i]) / (lat[j] - lat[i]) + lon[i]) inside = !inside
            j = i
        }
        return inside
    }

    /** Roughly how big, in km² (for the size of the download) */
    fun areaKm2(): Double {
        var a = 0.0
        var j = lon.size - 1
        for (i in lon.indices) { a += (lon[j] + lon[i]) * (lat[j] - lat[i]); j = i }
        val midLat = Math.toRadians((south + north) / 2)
        return Math.abs(a / 2) * 111.32 * 111.32 * Math.cos(midLat)
    }

    override fun toString() = "$name ($id)"
}

class Country(val code: String, val name: String, val regions: List<Region>)

class RegionCatalog(val countries: List<Country>) {
    private val byId = countries.flatMap { it.regions }.associateBy { it.id }
    fun region(id: String) = byId[id]
    fun country(code: String) = countries.firstOrNull { it.code == code }
    /** The region a point is in, from those given (or all) */
    fun at(lat: Double, lon: Double, among: Collection<Region> = byId.values): Region? = among.firstOrNull { it.contains(lat, lon) }

    companion object {
        fun parse(text: String): RegionCatalog {
            val out = ArrayList<Country>()
            var code = ""; var name = ""; var list = ArrayList<Region>()
            fun flush() { if (code.isNotEmpty() && list.isNotEmpty()) out += Country(code, name, list) }
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                val f = line.split('|')
                when (f[0]) {
                    "C" -> { flush(); code = f[1]; name = f[2]; list = ArrayList() }
                    "R" -> {
                        val pts = f[3].split(';')
                        val lo = DoubleArray(pts.size); val la = DoubleArray(pts.size)
                        for ((i, p) in pts.withIndex()) { val c = p.indexOf(','); lo[i] = p.substring(0, c).toDouble(); la[i] = p.substring(c + 1).toDouble() }
                        list += Region(f[1], f[2], code, lo, la)
                    }
                }
            }
            flush()
            return RegionCatalog(out)
        }
    }
}
