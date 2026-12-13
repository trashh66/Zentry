package com.roadalert

import kotlin.math.abs

/** Plain Kotlin: turn-by-turn instructions from a planned path */

enum class Turn(val verb: String) {
    STRAIGHT("Continue"),
    SLIGHT_LEFT("Keep left"), LEFT("Turn left"), SHARP_LEFT("Turn sharp left"),
    SLIGHT_RIGHT("Keep right"), RIGHT("Turn right"), SHARP_RIGHT("Turn sharp right"),
    UTURN("Make a U-turn"),
    STOP("Stop"),
    ARRIVE("Arrive");

    companion object {
        /** [delta] is the change of direction in degrees */
        fun of(delta: Double): Turn {
            val a = abs(delta)
            return when {
                a < 25 -> STRAIGHT
                a > 165 -> UTURN
                delta > 0 -> if (a < 60) SLIGHT_RIGHT else if (a < 135) RIGHT else SHARP_RIGHT
                else -> if (a < 60) SLIGHT_LEFT else if (a < 135) LEFT else SHARP_LEFT
            }
        }
    }
}

/** One instruction: at [atM] metres along the route, [turn] onto [road] */
class Maneuver(val atM: Double, val turn: Turn, val road: String, val lat: Double, val lon: Double) {
    val text: String get() = when {
        turn == Turn.ARRIVE -> "Arrive at your destination"
        turn == Turn.STOP -> "Your stop, $road"
        road.isEmpty() -> turn.verb
        turn == Turn.STRAIGHT -> "Continue onto $road"
        else -> "${turn.verb} onto $road"
    }
}

object Guidance {
    /** Instructions along a path of graph nodes */
    fun maneuvers(g: RoadGraph, path: IntArray): List<Maneuver> {
        val n = path.size
        if (n < 2) return emptyList()
        val along = DoubleArray(n)
        val name = Array(n - 1) { "" }
        for (k in 0 until n - 1) {
            val e = Router.edgeBetween(g, path[k], path[k + 1])
            along[k + 1] = along[k] + if (e >= 0) g.edgeLen[e].toDouble() else Geo.distance(g.lat[path[k]], g.lon[path[k]], g.lat[path[k + 1]], g.lon[path[k + 1]])
            name[k] = if (e >= 0 && g.edgeName[e] >= 0) g.names[g.edgeName[e]] else ""
        }
        fun pointBack(k: Int): Int { var j = k; while (j > 0 && along[k] - along[j] < 25) j--; return j }
        fun pointAhead(k: Int): Int { var j = k; while (j < n - 1 && along[j] - along[k] < 25) j++; return j }
        fun bearing(a: Int, b: Int) = Geo.bearing(g.lat[path[a]], g.lon[path[a]], g.lat[path[b]], g.lon[path[b]])
        fun degree(node: Int) = g.first[node + 1] - g.first[node]

        val out = ArrayList<Maneuver>()
        for (k in 1 until n - 1) {
            val before = name[k - 1]; val after = name[k]
            val b0 = pointBack(k); val a1 = pointAhead(k)
            if (b0 == k || a1 == k) continue
            var d = bearing(k, a1) - bearing(b0, k)
            while (d > 180) d -= 360
            while (d < -180) d += 360
            val turn = Turn.of(d)
            val junction = degree(path[k]) > 2
            val renamed = after != before && after.isNotEmpty()
            if (!(renamed || turn == Turn.UTURN || (junction && turn != Turn.STRAIGHT))) continue
            if (turn == Turn.STRAIGHT && !renamed) continue
            val last = out.lastOrNull()
            if (last != null && along[k] - last.atM < 20) {
                val keep = if (abs(d) > 25 || last.turn == Turn.STRAIGHT) turn else last.turn
                out[out.size - 1] = Maneuver(last.atM, keep, after.ifEmpty { last.road }, last.lat, last.lon)
                continue
            }
            out += Maneuver(along[k], turn, after, g.lat[path[k]], g.lon[path[k]])
        }
        out += Maneuver(along[n - 1], Turn.ARRIVE, "", g.lat[path[n - 1]], g.lon[path[n - 1]])
        return out
    }

    /** The main roads of a route for "Via …" */
    fun via(g: RoadGraph, path: IntArray): String {
        val roads = Router.roads(g, path).filter { it.first.isNotEmpty() }
        val byLength = roads.groupBy { it.first }.mapValues { e -> e.value.sumOf { it.second } }
        val top = byLength.entries.sortedByDescending { it.value }.take(2).map { it.key }.toSet()
        return roads.map { it.first }.distinct().filter { it in top }.joinToString(", ")
    }

    /** What to say for the next maneuver [m] */
    fun prompt(m: Maneuver, distM: Double, speedMps: Double, said: Int): Pair<Int, String>? {
        val near = (speedMps * 7).coerceIn(60.0, 250.0)
        val early = (speedMps * 30).coerceIn(300.0, 1200.0)
        return when {
            m.turn == Turn.ARRIVE && distM <= near && said < 2 -> 2 to "You have arrived"
            m.turn == Turn.STOP && distM <= near && said < 2 -> 2 to "Arriving at ${m.road}"
            said < 2 && distM <= near -> 2 to m.text
            said < 1 && distM <= early && distM > near * 1.5 && m.turn != Turn.ARRIVE -> 1 to "In ${spoken(distM)}, ${m.text.replaceFirstChar { it.lowercase() }}"
            else -> null
        }
    }

    /** Rounded for speech: "400 metres", "1.5 kilometres" */
    fun spoken(m: Double): String = if (Units.now) Units.spokenIn(true, m) else if (m < 1000) "${((m / 50).toInt().coerceAtLeast(1)) * 50} metres"
        else { val km = Math.round(m / 100) / 10.0; if (km == 1.0) "1 kilometre" else "$km kilometres" }
}
