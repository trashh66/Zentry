package com.roadalert

import kotlin.math.roundToInt
import kotlin.random.Random

/** The custom spoken lines */
object Lines {
    private val POLICE = listOf("coppers", "police", "twelve")
    private val MOBILE = listOf("statties", "stationaries", "a mobile speed camera")
    private val FUN = listOf("let's hit the bends", "twistees it is", "let's go carve some corners", "the long way round", "let's give the tyres a workout")
    private const val CRAWL = 3.0
    const val CLOSE_M = 400.0

    @Volatile var censored = false

    private val POLICE_CLEAN = listOf("police")
    private val FUN_CLEAN = listOf("let's hit the bends", "taking the winding way", "the long way round", "here's a fun drive")

    val REROUTE_FAILED get() = if (censored) "Sorry, I couldn't re-route you" else "Shit, I couldn't re-route you, sorry"

    /** "600 metres" (nearest 50) or "1.5 kilometres" */
    fun distance(m: Double): String =
        if (Units.now) Units.spokenIn(true, m)
        else if (m < 1000) "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} metres"
        else { val km = (m / 100).roundToInt() / 10.0; if (km == 1.0) "1 kilometre" else "${if (km % 1.0 == 0.0) km.toInt().toString() else km.toString()} kilometres" }

    /** "12 seconds", "1 minute", "1 minute 30" (minutes from 60 s, to the nearest 5 s) */
    fun time(sec: Double): String {
        val s = sec.roundToInt()
        if (s < 60) return if (s == 1) "1 second" else "$s seconds"
        val r = (s / 5.0).roundToInt() * 5
        val m = r / 60; val rest = r % 60
        val min = if (m == 1) "1 minute" else "$m minutes"
        return if (rest == 0) min else "$min $rest"
    }

    private fun secs(distanceM: Double, speedMps: Double): Double? = if (speedMps < CRAWL) null else distanceM / speedMps

    /** Police ahead */
    fun police(distanceM: Double, speedMps: Double, side: Side, rnd: Random = Random): String {
        val noun = (if (censored) POLICE_CLEAN else POLICE).random(rnd)
        val t = secs(distanceM, speedMps)
        val first = rnd.nextBoolean()
        if (distanceM <= CLOSE_M) {
            val sideText = when (side) {
                Side.SAME -> if (first) ", your side of the road" else ", your side"
                Side.OPPOSITE -> if (first) ", opposite side of the road" else ", opposite side"
                else -> ""
            }
            return if (first) "We got $noun up ahead$sideText" else "We've got $noun up ahead$sideText"
        }
        return if (first) {
            val sideText = when (side) { Side.SAME -> ", your side of the road"; Side.OPPOSITE -> ", opposite side of the road"; else -> "" }
            if (censored) "Police ahead, ${distance(distanceM)}" + (t?.let { ", about ${time(it)} away" } ?: "") + sideText
            else "Ayy, we got $noun up ahead, ${distance(distanceM)}" + (t?.let { ", 'bout ${time(it)} til intercept" } ?: "") + sideText
        } else {
            val sideText = when (side) { Side.SAME -> ", your side"; Side.OPPOSITE -> ", opposite side"; else -> "" }
            "Heads up, we've got $noun up ahead in ${distance(distanceM)}" + (t?.let { ", about ${it.roundToInt()} seconds out" } ?: "") + sideText
        }
    }

    /** A mobile speed camera ahead (no distance, only the time) */
    fun mobileCamera(distanceM: Double, speedMps: Double, side: Side, rnd: Random = Random): String {
        val t = secs(distanceM, speedMps)
        val sideText = when (side) { Side.SAME -> ", your side of the road"; Side.OPPOSITE -> ", opposite side of the road"; else -> "" }
        if (censored) return "Mobile speed camera ahead" + (t?.let { ", about ${time(it)} away" } ?: "") + sideText
        return "Hey, we've got ${MOBILE.random(rnd)} up ahead" + (t?.let { ", 'bout ${time(it)} til intercept" } ?: "") + sideText
    }

    /** Once the route to a petrol station has been worked out */
    fun pitStop(distanceM: Double) = "Alright, quick pit stop, ${distance(distanceM)} away from your location, taking you there now."

    /** A winding route was found */
    fun funRoute(rnd: Random = Random): String {
        if (censored) return "Alright, ${FUN_CLEAN.random(rnd)}"
        val k = rnd.nextInt(FUN.size + 1)
        return if (k == FUN.size) "Alright, let's fukking send it" else "Fukk yeah, ${FUN[k]}"
    }
}
