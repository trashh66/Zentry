package com.roadalert

import android.content.Context
import android.os.Handler
import android.os.Looper

/** How far off the route counts as off it, or null when it shouldn't count at all */
fun offRouteLimit(speedMps: Double, joined: Boolean): Double? = when {
    speedMps.isNaN() || speedMps < 2.5 -> null
    !joined -> 100.0
    else -> (20.0 + speedMps * 0.5).coerceAtMost(40.0)
}

/** The trip you're driving */
object Trip {
    class Now(
        val where: RouteTracker.Where,
        val next: Maneuver?,
        val nextM: Double,
        val then: Maneuver?,
        val road: String,
        val remainingM: Double,
        val remainingSec: Double,
    )

    @Volatile var plan: Nav.Plan? = null
        private set
    @Volatile var route: RouteResult? = null
        private set
    @Volatile var now: Now? = null
        private set
    @Volatile var rerouting = false
        private set
    @Volatile var arrived = false
        private set
    @Volatile var notice: String? = null
        private set
    @Volatile var noticeUntil = 0L
        private set
    @Volatile var noticeBig = false
        private set
    val active get() = route != null
    @Volatile var stop: Station? = null
        private set
    private var stopAtM = Double.NaN

    private var tracker: RouteTracker? = null
    private var steps: List<Maneuver> = emptyList()
    private var along = DoubleArray(0)
    private var roadOf = Array(0) { "" }
    private var stepIdx = 0
    private var said = 0
    private var offRoute = 0
    private var joined = false
    private var endNode = -1
    private var lastOnRouteSec = Double.NaN
    private var lastRerouteAt = 0L
    private val main = Handler(Looper.getMainLooper())

    /** [driving]: a re-route while you're already on the road */
    fun start(p: Nav.Plan, r: RouteResult, stop: Station? = p.stop, driving: Boolean = false) {
        val g = p.graph
        val path = r.path
        plan = p; route = r; arrived = false; rerouting = false
        this.stop = stop
        Logs.i("Trip", "route to ${p.toName}: ${r.path.size} points, ${r.meters.toInt()} m")
        tracker = RouteTracker(DoubleArray(path.size) { g.lat[path[it]] }, DoubleArray(path.size) { g.lon[path[it]] })
        steps = Guidance.maneuvers(g, path)
        along = DoubleArray(path.size)
        roadOf = Array(path.size) { "" }
        for (k in 0 until path.size - 1) {
            val e = Router.edgeBetween(g, path[k], path[k + 1])
            along[k + 1] = along[k] + Geo.distance(g.lat[path[k]], g.lon[path[k]], g.lat[path[k + 1]], g.lon[path[k + 1]])
            roadOf[k] = if (e >= 0 && g.edgeName[e] >= 0) g.names[g.edgeName[e]] else ""
        }
        stopAtM = Double.NaN
        if (stop != null) {
            val d = DoubleArray(path.size) { Geo.distance(stop.lat, stop.lon, g.lat[path[it]], g.lon[path[it]]) }
            val min = d.minOrNull() ?: 0.0
            val k = d.indexOfFirst { it <= min + 5 }
            stopAtM = along[k]
            steps = (steps + Maneuver(stopAtM, Turn.STOP, stop.name, g.lat[path[k]], g.lon[path[k]])).sortedBy { it.atM }
        }
        stepIdx = 0; said = 0; offRoute = 0; joined = driving
        endNode = g.nearest(p.toLat, p.toLon)
        now = null
    }

    fun stop() {
        plan = null; route = null; now = null; tracker = null; steps = emptyList(); rerouting = false; stop = null
        notice = null; lastOnRouteSec = Double.NaN
    }

    /** Called for every GPS fix while a trip is on */
    fun onFix(ctx: Context, f: Fix, speedMps: Double, heading: Double = Double.NaN, say: (String) -> Unit) {
        val t = tracker ?: return
        val r = route ?: return
        val p = plan ?: return
        lastSpeed = speedMps
        val w = t.locate(f.lat, f.lon, if (speedMps > 4 && !heading.isNaN()) heading else Double.NaN)
        val total = t.totalM.coerceAtLeast(1.0)
        val done = total - w.remainingM
        while (stepIdx < steps.size - 1 && steps[stepIdx].atM < done - 5) { stepIdx++; said = 0 }
        val next = steps.getOrNull(stepIdx)
        val nextM = if (next == null) w.remainingM else (next.atM - done).coerceAtLeast(0.0)
        val after = steps.getOrNull(stepIdx + 1)
        val then = if (next != null && after != null && after.atM - next.atM < 250) after else null
        val road = roadOf.getOrElse(w.segment) { "" }
        now = Now(w, next, nextM, then, road, w.remainingM, r.seconds * (w.remainingM / total))

        if (next != null && w.offRouteM < 50) {
            Guidance.prompt(next, nextM, speedMps, said)?.let { (lvl, words) ->
                said = lvl
                if (Prefs.voice(ctx) && Prefs.guidanceVoice(ctx)) say(if (then != null && lvl == 2 && then.turn != Turn.ARRIVE) "$words, then ${then.turn.verb.lowercase()}" else words)
            }
        }
        val st = stop
        if (st != null && done >= stopAtM - 30 && w.offRouteM < 60) {
            stop = null
            Logs.i("Trip", "reached the stop ${st.name}")
            notice = "On to ${p.toName} after ${st.name}"; noticeBig = false
            noticeUntil = System.currentTimeMillis() + 8_000
        }
        if (w.remainingM < 35 && w.offRouteM < 50) {
            arrived = true
            return
        }
        if (w.offRouteM < 25) lastOnRouteSec = now!!.remainingSec
        if (w.offRouteM < 25) joined = true
        val limit = offRouteLimit(speedMps, joined)
        offRoute = if (limit != null && w.offRouteM > limit) offRoute + 1 else 0
        val nowMs = System.currentTimeMillis()
        if (offRoute >= 2 && !rerouting && nowMs - lastRerouteAt > 3000) {
            offRoute = 0
            rerouting = true
            lastRerouteAt = nowMs
            reroute(ctx, f, speedMps, heading, w.offRouteM, say)
        }
    }

    /** Missed a turn: assume you carry on */
    private fun reroute(ctx: Context, f: Fix, speedMps: Double, heading: Double, offM: Double, say: (String) -> Unit) {
        val p = plan ?: return
        val before = lastOnRouteSec
        val hdg = if (!heading.isNaN()) heading else f.bearing
        Thread({
            val t0 = System.nanoTime()
            val g = p.graph
            val ahead = runCatching { Reroute.startAhead(g, f.lat, f.lon, hdg, speedMps) }.getOrNull()
            val st = stop
            val stopNode = if (st != null) g.nearest(st.lat, st.lon, 300.0) else -1
            val r = when {
                ahead == null || endNode < 0 -> null
                st != null && stopNode < 0 -> null
                st != null -> runCatching { Reroute.via(g, ahead, stopNode, endNode, p.cost) }.getOrNull()
                else -> runCatching { Reroute.route(g, ahead, endNode, p.cost) }.getOrNull()
            }
            val ms = (System.nanoTime() - t0) / 1e6
            if (r == null) {
                Logs.w("Trip", "quick re-route found nothing (${offM.toInt()} m off, ${"%.0f".format(ms)} ms); planning in full")
                Nav.plan(ctx, f.lat, f.lon, p.toLat, p.toLon, p.toName, progress = {}, alternatives = false, via = st, done = { np, err ->
                    if (np == null) Logs.w("Trip", "re-route failed: $err")
                    main.post {
                        rerouting = false
                        if (np != null && route != null) { start(np, np.main, st, driving = true); announce(ctx, np.main.seconds, before, say) }
                    }
                })
                return@Thread
            }
            Logs.i("Trip", "re-routed in ${"%.0f".format(ms)} ms from ${ahead!!.lead.size} nodes ahead, ${offM.toInt()} m off, ${(speedMps * 3.6).toInt()} km/h")
            main.post {
                rerouting = false
                if (route == null) return@post
                start(p, r, st, driving = true)
                announce(ctx, r.seconds, before, say)
            }
        }, "reroute").start()
    }

    /** Adds [st] as a stop before the destination, planned from where you're driving */
    fun addStop(ctx: Context, st: Station, f: Fix, heading: Double, done: (String?) -> Unit) {
        val p = plan ?: return done("No trip on")
        val app = ctx.applicationContext
        val before = now?.remainingSec ?: route?.seconds ?: Double.NaN
        fun use(np: Nav.Plan) {
            if (route == null) return
            start(np, np.main, st, driving = true)
            val added = if (before.isNaN()) 0.0 else np.main.seconds - before
            val min = Math.round(added / 60).toInt()
            notice = "Refill stop: ${st.name}" + if (min >= 1) " · +$min min" else ""
            noticeBig = false
            noticeUntil = System.currentTimeMillis() + 8_000
            DriveService.say(app, Lines.pitStop(stopAtM.takeIf { !it.isNaN() } ?: np.main.meters))
            Logs.i("Trip", "stop added: ${st.name}, +${added.toInt()} s")
        }
        rerouting = true
        Thread({
            val np = runCatching { Nav.planDriving(app, f, heading, st, p.toLat, p.toLon, p.toName) }
                .onFailure { Logs.w("Trip", "couldn't plan the stop on the built-in map", it) }.getOrNull()
            if (np != null) { main.post { rerouting = false; use(np); done(null) }; return@Thread }
            Nav.plan(app, f.lat, f.lon, p.toLat, p.toLon, p.toName, progress = {}, alternatives = false, via = st, done = { np2, err ->
                main.post {
                    rerouting = false
                    if (np2 != null) { use(np2); done(null) } else done(err ?: "Couldn't plan the stop")
                }
            })
        }, "stop").start()
    }

    private var lastSpeed = Double.NaN
    private const val QUIET_REROUTE_MPS = 7.0

    private fun announce(ctx: Context, newSec: Double, beforeSec: Double, say: (String) -> Unit) {
        val added = if (beforeSec.isNaN()) 0.0 else newSec - beforeSec
        val min = Math.round(added / 60).toInt()
        noticeBig = added >= 300
        notice = when {
            noticeBig -> "New route adds $min min to your trip"
            min >= 1 -> "Re-routed · +$min min"
            else -> "Re-routed"
        }
        noticeUntil = System.currentTimeMillis() + if (noticeBig) 15_000 else 5_000
        val slow = lastSpeed.isNaN() || lastSpeed < QUIET_REROUTE_MPS
        if (!slow && Prefs.voice(ctx) && Prefs.guidanceVoice(ctx)) say(if (noticeBig) "New route. This adds $min minutes to your trip" else "New route")
        Logs.i("Trip", notice ?: "")
    }
}
