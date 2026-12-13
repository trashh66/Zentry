package com.roadalert

/** What kind of crowd report an alert is, and the Settings switch it belongs to */
enum class CrowdKind(val label: String, val spoken: String, val group: String) {
    POLICE("Police", "Police", "police"),
    MOBILE_CAMERA("Mobile camera", "Mobile speed camera", "police"),
    ACCIDENT("Accident", "Accident", "accident"),
    HAZARD("Hazard", "Hazard", "hazard"),
    CLOSURE("Road closed", "Road closed", "closure");

    companion object {
        val GROUPS = listOf("police" to "Police & mobile cameras", "accident" to "Accidents", "hazard" to "Hazards & roadworks", "closure" to "Road closures")

        /** Maps a SABRE/Waze alert type */
        fun of(type: String): CrowdKind? {
            val t = type.uppercase()
            return when {
                t.startsWith("POLICE") -> if ("CAMERA" in t) MOBILE_CAMERA else POLICE
                t.startsWith("ACCIDENT") -> ACCIDENT
                t.startsWith("ROAD_CLOSED") || t == "SYSTEM_ROAD_CLOSED" || t.startsWith("TURN_CLOSED") -> CLOSURE
                t.startsWith("HAZARD") || t == "CONSTRUCTION" || t.startsWith("LANE_CLOSURE") || t == "NEW_LANE_CLOSED" ||
                    t.startsWith("BAD_WEATHER") || t == "NEW_BAD_WEATHER" -> HAZARD
                else -> null
            }
        }
    }
}

/** One live alert from the plugin */
data class CrowdAlert(
    val id: String,
    val kind: CrowdKind,
    val type: String,
    val lat: Double,
    val lon: Double,
    val heading: Double,
    val street: String,
    val reportTime: Long,
    val confirmTime: Long?,
) {
    val lastSeen get() = confirmTime?.let { maxOf(it, reportTime) } ?: reportTime
}

object Sabre {
    const val PLUGIN_PACKAGE = "app.sabre.wzsabre"
    const val PROTOCOL_VERSION = 1
    const val ACTION_HANDSHAKE = "app.sabre.wzsabre.HANDSHAKE"

    /** Action names the plugin listens on; its handshake reply can override them */
    data class Actions(
        val request: String = "app.sabre.wzsabre.REQUEST",
        val shutdown: String = "app.sabre.wzsabre.SHUTDOWN",
        val startupActivity: String? = null,
    )

    data class Plugin(val name: String, val version: String, val sources: List<String>, val actions: Actions)

    class Batch(val requestId: String, val count: Int, val index: Int, val error: String?, val alerts: List<CrowdAlert>)

    fun discoveryRequest(responseAction: String, metadataAction: String): String =
        """{"protocol_version":$PROTOCOL_VERSION,"response_action":${q(responseAction)},"metadata_action":${q(metadataAction)}}"""

    fun fetchRequest(requestId: String, lat: Double, lon: Double, radiusM: Double, responseAction: String): String =
        """{"request_id":${q(requestId)},"lat":${num(lat)},"lon":${num(lon)},"radius_m":${num(radiusM)},"response_action":${q(responseAction)}}"""

    /** Reads the plugin's handshake reply (its name and the action names to use) */
    fun parseDiscovery(json: String): Plugin {
        val o = MiniJson(json).parseValue() as? Map<*, *> ?: error("Unexpected handshake reply")
        val d = Actions()
        val sources = (o["supported_sources"] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.get("name") as? String } ?: emptyList()
        return Plugin(
            name = o["name"] as? String ?: "wzsabre",
            version = o["version"] as? String ?: "",
            sources = sources,
            actions = Actions(
                request = o["request_action"] as? String ?: d.request,
                shutdown = o["shutdown_action"] as? String ?: d.shutdown,
                startupActivity = o["alternative_startup_activity"] as? String,
            ),
        )
    }

    /** Reads one batch of a fetch reply */
    fun parseFetch(json: String): Batch {
        val o = MiniJson(json).parseValue() as? Map<*, *> ?: error("Unexpected reply")
        val id = o["request_id"] as? String ?: ""
        val err = o["error_message"] as? String
        val r = o["response"] as? Map<*, *>
        val alerts = (r?.get("alerts") as? List<*>)?.mapNotNull { a -> (a as? Map<*, *>)?.let(::alert) } ?: emptyList()
        return Batch(
            requestId = id,
            count = (r?.get("n_batches") as? Double)?.toInt() ?: 1,
            index = (r?.get("batch_id") as? Double)?.toInt() ?: 0,
            error = err,
            alerts = alerts,
        )
    }

    private fun alert(a: Map<*, *>): CrowdAlert? {
        val type = a["type"] as? String ?: return null
        val kind = CrowdKind.of(type) ?: return null
        val lat = a["lat"] as? Double ?: return null
        val lon = a["lon"] as? Double ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val h = (a["heading_deg"] as? Double)?.takeIf { it in 0.0..360.0 } ?: Double.NaN
        val reported = (a["report_ts"] as? Double)?.toLong()?.times(1000) ?: return null
        return CrowdAlert(
            id = (a["alert_source"] as? String ?: "") + ":" + (a["alert_id"] as? String ?: "$lat,$lon"),
            kind = kind,
            type = type,
            lat = lat,
            lon = lon,
            heading = h,
            street = a["street_name"] as? String ?: "",
            reportTime = reported,
            confirmTime = (a["confirm_ts"] as? Double)?.toLong()?.times(1000),
        )
    }

    private fun num(v: Double) = if (v.isFinite()) "%.7f".format(java.util.Locale.US, v) else "0"

    private fun q(s: String): String {
        val b = StringBuilder("\"")
        for (c in s) when (c) {
            '"' -> b.append("\\\""); '\\' -> b.append("\\\\"); '\n' -> b.append("\\n"); '\r' -> b.append("\\r"); '\t' -> b.append("\\t")
            else -> if (c < ' ') b.append("\\u%04x".format(c.code)) else b.append(c)
        }
        return b.append('"').toString()
    }
}

/** Reports of the same kind on the same road that sit within [gapM] of each other */
fun mergeNearby(alerts: List<CrowdAlert>, gapM: Double = 150.0, refLat: Double? = null, refLon: Double? = null): List<CrowdAlert> {
    val n = alerts.size
    val parent = IntArray(n) { it }
    fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
    for (i in 0 until n) for (j in i + 1 until n) {
        val a = alerts[i]; val b = alerts[j]
        if (a.kind != b.kind) continue
        if (a.street.isNotBlank() && b.street.isNotBlank() && !a.street.equals(b.street, ignoreCase = true)) continue
        if (!a.heading.isNaN() && !b.heading.isNaN() && Geo.angleDiff(a.heading, b.heading) > 90) continue
        if (Geo.distance(a.lat, a.lon, b.lat, b.lon) <= gapM) parent[find(i)] = find(j)
    }
    val better = compareBy<CrowdAlert>({ it.confirmTime ?: Long.MIN_VALUE }, { it.reportTime }, {
        if (refLat == null || refLon == null) 0.0 else -Geo.distance(refLat, refLon, it.lat, it.lon)
    })
    return alerts.indices.groupBy { find(it) }.values.map { g -> g.map { alerts[it] }.maxWithOrNull(better)!! }
}
