package com.roadalert

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Where to put the time bubble on each route when choosing between them */
object BubblePlacer {
    /** [routes]: each route's points (lat, lon) */
    fun place(routes: List<List<Pair<Double, Double>>>, sizesDp: List<Pair<Double, Double>>, selected: Int, zoom: Double): List<Pair<Double, Double>> {
        if (routes.isEmpty()) return emptyList()
        val lat0 = routes.flatten().map { it.first }.average()
        val lon0 = routes.flatten().map { it.second }.average()
        val kx = 111_320.0 * cos(Math.toRadians(lat0))
        val ky = 111_320.0
        val mPerDp = 40_075_016.7 * cos(Math.toRadians(lat0)) / (512.0 * 2.0.pow(zoom))
        val xy = routes.map { r -> r.map { (la, lo) -> (lo - lon0) * kx to (la - lat0) * ky } }
        val coarse = xy.map { r -> if (r.size <= 300) r else r.filterIndexed { k, _ -> k % (r.size / 300 + 1) == 0 } }

        val order = (routes.indices).sortedBy { if (it == selected) -1 else it }
        val placed = ArrayList<DoubleArray>()
        val result = arrayOfNulls<Pair<Double, Double>>(routes.size)
        for (i in order) {
            val r = xy[i]
            if (r.isEmpty()) { result[i] = routes[i].firstOrNull() ?: (lat0 to lon0); continue }
            val (wDp, hDp) = sizesDp.getOrElse(i) { 100.0 to 50.0 }
            val w = (wDp + 8) * mPerDp
            val h = (hDp + 6) * mPerDp
            var best = r.size / 2
            var bestScore = Double.NEGATIVE_INFINITY
            val from = (r.size * 0.12).toInt()
            val to = max(from + 1, (r.size * 0.88).toInt())
            val step = max(1, (to - from) / 160)
            var k = from
            while (k < to && k < r.size) {
                val (x, y) = r[k]
                val box = doubleArrayOf(x - w / 2, y, x + w / 2, y + h)
                var overlap = 0.0
                for (o in placed) overlap += overlapArea(box, o)
                var near = 3.0 * w
                for (j in coarse.indices) if (j != i) for ((ox, oy) in coarse[j]) near = min(near, sqrt((ox - x) * (ox - x) + (oy - y) * (oy - y)))
                val middle = 1.0 - kotlin.math.abs(k.toDouble() / r.size - 0.5)
                val score = -overlap / (w * h) * 1e6 + min(near, w) + middle * w * 0.3
                if (score > bestScore) { bestScore = score; best = k }
                k += step
            }
            val (x, y) = r[best]
            placed += doubleArrayOf(x - w / 2, y, x + w / 2, y + h)
            result[i] = routes[i][best]
        }
        return result.map { it!! }
    }

    private fun overlapArea(a: DoubleArray, b: DoubleArray): Double {
        val dx = min(a[2], b[2]) - max(a[0], b[0])
        val dy = min(a[3], b[3]) - max(a[1], b[1])
        return if (dx > 0 && dy > 0) dx * dy else 0.0
    }
}
