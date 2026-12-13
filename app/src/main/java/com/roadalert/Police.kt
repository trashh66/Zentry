package com.roadalert

import kotlin.math.abs

/** Where a spotted unit is facing compared with you */
enum class Side(val text: String, val short: String) {
    SAME("Same direction", "same side"), OPPOSITE("Opposite side", "opposite"), CROSS("Cross street", "cross street"), UNKNOWN("", "");

    companion object {
        /** [facing] is the unit's heading, [mine] yours (either NaN if unknown) */
        fun of(facing: Double, mine: Double): Side {
            if (facing.isNaN() || mine.isNaN()) return UNKNOWN
            val d = Geo.angleDiff(facing, mine)
            return when { d <= 45 -> SAME; d >= 135 -> OPPOSITE; else -> CROSS }
        }
    }
}

class Spotted(
    val key: String,
    val title: String,
    val street: String,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val relBearing: Double,
    val relFacing: Double,
    val side: Side,
    val etaSec: Double?,
    val ageSec: Long,
    val confirmed: Boolean,
    val fromWaze: Boolean,
) {
    val ageMin get() = ageSec / 60
    val heading get() = if (side == Side.UNKNOWN) title else "$title (${side.short})"
    val ageText get() = (if (!fromWaze) "Marked by you" else if (confirmed) "Confirmed" else "Reported") + " ${Police.ago(ageSec)} ago"
}

object Police {
    const val AHEAD_DEG = 50.0

    /** Police and mobile cameras within [radiusM] of [fix] */
    fun around(
        fix: Fix, heading: Double, speedMps: Double, crowd: List<CrowdAlert>, reports: List<Report>,
        radiusM: Double = 2500.0, maxAgeMin: Int = 120,
    ): List<Spotted> {
        val out = ArrayList<Spotted>()
        fun add(key: String, title: String, street: String, lat: Double, lon: Double, facing: Double, ageSec: Long, confirmed: Boolean, waze: Boolean) {
            if (ageSec / 60 > maxAgeMin) return
            val d = Geo.distance(fix.lat, fix.lon, lat, lon)
            if (d > radiusM) return
            if (out.any { it.title == title && Geo.distance(it.lat, it.lon, lat, lon) < 150 }) return
            val b = Geo.bearing(fix.lat, fix.lon, lat, lon)
            val ref = if (heading.isNaN()) 0.0 else heading
            val rel = norm(b - ref)
            val relF = if (facing.isNaN()) Double.NaN else norm(facing - ref)
            val ahead = !heading.isNaN() && (abs(signed(rel)) <= AHEAD_DEG || d < 30)
            val eta = if (ahead && speedMps > 2) d / speedMps else null
            out += Spotted(key, title, street, lat, lon, d, rel, relF, Side.of(facing, heading), eta, ageSec.coerceAtLeast(0), confirmed, waze)
        }
        for (a in mergeNearby(crowd.filter { it.kind == CrowdKind.POLICE || it.kind == CrowdKind.MOBILE_CAMERA }, 150.0, fix.lat, fix.lon).sortedByDescending { it.lastSeen }) {
            add("w${a.id}", a.kind.label, a.street, a.lat, a.lon, a.heading, (fix.time - a.lastSeen) / 1000, a.confirmTime != null && a.confirmTime > a.reportTime, true)
        }
        for (r in reports.sortedByDescending { it.time }) {
            if (r.type != ReportType.POLICE && r.type != ReportType.MOBILE_CAMERA) continue
            add("r${r.id}", r.type.label, "", r.lat, r.lon, r.heading, (fix.time - r.time) / 1000, false, false)
        }
        out.sortBy { it.distanceM }
        return out
    }

    /** An angle in 0 to 360 degrees */
    fun norm(a: Double) = ((a % 360) + 360) % 360
    /** An angle in -180 to 180 degrees */
    fun signed(a: Double) = norm(a + 180) - 180

    /** Short age like Highway Radar's: "10s", "13m", "2h", "3d" */
    fun ago(sec: Long): String = when {
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m"
        sec < 86_400 -> "${sec / 3600}h"
        else -> "${sec / 86_400}d"
    }

    /** "1.2 km", "350 m" */
    fun distance(m: Double): String = if (Units.now) Units.distanceIn(true, m) else if (m >= 1000) "%.1f km".format(java.util.Locale.US, m / 1000) else "${((m / 10).toInt() * 10).coerceAtLeast(10)} m"

    /** "45 s", "2 min", "1 h 5 min" */
    fun eta(sec: Double): String {
        val s = sec.toInt()
        return when {
            s < 60 -> "${(s / 5) * 5} s"
            s < 3600 -> "${(s + 30) / 60} min"
            else -> "${s / 3600} h ${(s % 3600 + 30) / 60} min"
        }
    }
}
