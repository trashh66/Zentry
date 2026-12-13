package com.roadalert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.channels.FileChannel
import java.util.Locale

/** A ready-made extract on Geofabrik */
fun parseGeofabrik(text: String): List<GeofabrikArea> {
    val root = MiniJson(text).parseValue() as Map<*, *>
    return (root["features"] as List<*>).mapNotNull { f ->
        val p = (f as? Map<*, *>)?.get("properties") as? Map<*, *> ?: return@mapNotNull null
        val pbf = (p["urls"] as? Map<*, *>)?.get("pbf") as? String ?: return@mapNotNull null
        fun list(k: String) = (p[k] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        GeofabrikArea(p["id"] as? String ?: return@mapNotNull null, p["name"] as? String ?: "", (p["parent"] as? String)?.ifEmpty { null },
            list("iso3166-1:alpha2"), list("iso3166-2"), pbf)
    }
}

class GeofabrikArea(val id: String, val name: String, val parent: String?, val iso1: List<String>, val iso2: List<String>, val pbf: String)

/** Which Geofabrik extract stands for a region, if any */
fun geofabrikFor(region: Region, areas: List<GeofabrikArea>): GeofabrikArea? {
    areas.firstOrNull { region.id in it.iso2 }?.let { return it }
    val countryAreas = areas.filter { region.country in it.iso1 }
    val country = countryAreas.firstOrNull { a -> countryAreas.none { it.id == a.parent } }
    if (region.id == region.country) return country
    if (country == null) return null
    fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("[^A-Za-z0-9]"), "").lowercase()
    val inside = HashSet<String>().apply { add(country.id) }
    var grew = true
    while (grew) { grew = false; for (a in areas) if (a.parent in inside && inside.add(a.id)) grew = true }
    return areas.firstOrNull { it.id != country.id && it.id in inside && norm(it.name) == norm(region.name) }
}

/** Getting the road maps for the regions the user drives in */
object MapDownloads {
    private const val GEOFABRIK_INDEX = "https://download.geofabrik.de/index-v1-nogeom.json"
    val HOSTS = listOf("https://download.bbbike.org/osm/extract/", "https://download2.bbbike.org/osm/extract/")
    private const val FORM = "https://extract.bbbike.org/"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("mapupdate", Context.MODE_PRIVATE)

    /** Regions waiting to be downloaded, in order */
    fun queued(c: Context): List<String> = sp(c).getString("queue", "")!!.split(',').filter { it.isNotBlank() }
    private fun setQueue(c: Context, ids: List<String>) = sp(c).edit().putString("queue", ids.distinct().joinToString(",")).apply()

    /** What went wrong with each region that couldn't be downloaded */
    fun failures(c: Context): Map<String, String> = sp(c).getString("failed", "")!!.lineSequence().filter { '|' in it }
        .associate { it.substringBefore('|') to it.substringAfter('|') }
    private fun setFailure(c: Context, id: String, msg: String?) {
        val m = failures(c).toMutableMap(); if (msg == null) m.remove(id) else m[id] = msg.replace('\n', ' ')
        sp(c).edit().putString("failed", m.entries.joinToString("\n") { "${it.key}|${it.value}" }).apply()
    }

    /** Downloads [ids] */
    fun add(c: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        setQueue(c, queued(c) + ids)
        ids.forEach { setFailure(c, it, null) }
        MapUpdateService.start(c)
    }

    /** Stops waiting for a region (it stays off the phone) */
    fun cancel(c: Context, id: String) { setQueue(c, queued(c) - id) }

    /** Geofabrik's list of extracts (kept for a week) */
    fun geofabrik(c: Context): List<GeofabrikArea> {
        val f = File(Maps.dir(c), "geofabrik.json")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7 * 86_400_000L) {
            runCatching { f.writeText(get(GEOFABRIK_INDEX)) }.onFailure { Logs.w("MapUpdate", "couldn't get Geofabrik's list", it) }
        }
        if (!f.exists()) return emptyList()
        return runCatching { parseGeofabrik(f.readText()) }
            .onFailure { Logs.w("MapUpdate", "Geofabrik's list unreadable", it); f.delete() }.getOrDefault(emptyList())
    }

    /** An extract on a server: where, when it was made, how big */
    class Remote(val url: String, val modified: Long, val bytes: Long)

    private fun head(url: String): Remote? = try {
        val con = URL(url).openConnection() as HttpURLConnection
        con.requestMethod = "HEAD"; con.connectTimeout = 15_000; con.readTimeout = 20_000
        con.setRequestProperty("User-Agent", Nav.UA)
        val r = if (con.responseCode == 200) Remote(url, con.lastModified, con.contentLengthLong) else null
        con.disconnect(); r
    } catch (e: Exception) { Logs.w("MapUpdate", "couldn't check $url", e); null }

    /** BBBike's rectangle for a region */
    class Box(val swLng: String, val swLat: String, val neLng: String, val neLat: String, val km2: Double) {
        val file get() = "planet_$swLng,${swLat}_$neLng,$neLat.osm.pbf"
    }

    fun box(r: Region): Box {
        fun f(v: Double) = String.format(Locale.US, "%.3f", v)
        val km2 = (r.north - r.south) * 111.32 * (r.east - r.west) * 111.32 * Math.cos(Math.toRadians((r.north + r.south) / 2))
        return Box(f(r.west), f(r.south), f(r.east), f(r.north), Math.max(1.0, km2))
    }

    fun findBBBike(b: Box): Remote? { for (h in HOSTS) head(h + b.file)?.let { return it }; return null }

    /** Asks BBBike for the rectangle */
    fun requestBBBike(b: Box, name: String) {
        val form = get("$FORM?lang=en")
        val expire = Regex("""name="expire"\s+value="(\d+)"""").find(form)?.groupValues?.get(1)
            ?: Regex("""value="(\d+)"\s+name="expire"""").find(form)?.groupValues?.get(1)
            ?: throw Exception("BBBike's form has changed; please update the app")
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        val q = "sw_lng=${b.swLng}&sw_lat=${b.swLat}&ne_lng=${b.neLng}&ne_lat=${b.neLat}&format=osm.pbf&city=${e("$name (Zentry)")}" +
            "&email=nobody&as=${String.format(Locale.US, "%.0f", b.km2)}&pg=1&coords=&oi=0&layers=&expire=$expire&lang=en&submit=extract"
        val answer = get("$FORM?$q")
        val err = Regex("""<p class="error">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL).find(answer)?.groupValues?.get(1)
            ?.replace(Regex("<[^>]+>"), "")?.trim()
        if (!err.isNullOrEmpty()) throw Exception("BBBike: $err")
        if (!answer.contains("Thank you", ignoreCase = true) && answer.contains("not valid", ignoreCase = true))
            throw Exception("BBBike didn't take the request")
        Logs.i("MapUpdate", "BBBike asked for ${b.file}")
    }

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 15_000; con.readTimeout = 60_000
        con.setRequestProperty("User-Agent", Nav.UA)
        val code = con.responseCode
        val text = (if (code < 400) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        con.disconnect()
        if (code >= 400) throw Exception("${URL(url).host} answered $code")
        return text
    }

    /** Downloads [r] to [to], carrying on from where an earlier try stopped */
    fun download(r: Remote, to: File, progress: (Long, Long) -> Unit, cancelled: () -> Boolean) {
        to.parentFile?.mkdirs()
        var tries = 0
        while (true) {
            val have = if (to.exists()) to.length() else 0L
            if (r.bytes > 0 && have == r.bytes) return
            try {
                val con = URL(r.url).openConnection() as HttpURLConnection
                con.connectTimeout = 20_000; con.readTimeout = 60_000
                con.setRequestProperty("User-Agent", Nav.UA)
                if (have > 0) con.setRequestProperty("Range", "bytes=$have-")
                val code = con.responseCode
                val append = code == 206
                if (code != 200 && code != 206) throw Exception("download answered $code")
                val total = if (append) have + con.contentLengthLong else con.contentLengthLong
                var done = if (append) have else 0L
                FileOutputStream(to, append).use { out ->
                    con.inputStream.use { inp ->
                        val buf = ByteArray(1 shl 16)
                        var last = 0L
                        while (true) {
                            if (cancelled()) throw InterruptedException()
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (done - last > 2_000_000) { last = done; progress(done, total) }
                        }
                    }
                }
                con.disconnect()
                if (total <= 0 || done >= total) return
            } catch (e: InterruptedException) { throw e } catch (e: Exception) {
                if (++tries >= 5) throw e
                Logs.w("MapUpdate", "download interrupted, resuming", e)
                Thread.sleep(5000L * tries)
            }
        }
    }

    /** The official speed zones, ready for [MakeRoads] */
    fun zonesFile(c: Context) = File(Maps.dir(c), "zones.bin")

    /** Downloads Transport for NSW's speed zones and school zones */
    fun speedZones(c: Context, progress: (String) -> Unit, cancelled: () -> Boolean): File? {
        val dir = Maps.dir(c)
        val speedZip = File(dir, "speedzones.zip"); val schoolZip = File(dir, "schoolzones.zip")
        val out = zonesFile(c)
        try {
            progress("Downloading speed zones…")
            speedZip.delete(); schoolZip.delete()
            download(Remote(SpeedZones.SPEED_URL, 0L, 0L), speedZip, { done, total -> progress("Downloading speed zones: %.0f of %.0f MB…".format(done / 1e6, total / 1e6)) }, cancelled)
            runCatching { download(Remote(SpeedZones.SCHOOL_URL, 0L, 0L), schoolZip, { _, _ -> }, cancelled) }
                .onFailure { if (it is InterruptedException) throw it; Logs.w("MapUpdate", "school zones download failed", it) }
            val n = SpeedZones.prepare(speedZip, schoolZip.takeIf { it.exists() }, out, { msg, _ -> progress(msg) }, cancelled)
            Logs.i("MapUpdate", "speed zones: $n lines")
        } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
            Logs.w("MapUpdate", "speed zones failed; using the last ones if any", e)
        } finally { speedZip.delete(); schoolZip.delete() }
        return out.takeIf { it.exists() }
    }

    /** Converts [pbf] for region [id] */
    fun install(c: Context, id: String, source: String, pbf: File, progress: (String, Double) -> Unit, cancelled: () -> Boolean, zones: File? = null): MakeRoads.Stats {
        val name = Maps.fileFor(id)
        val tmp = File(Maps.dir(c), "$name.new")
        try {
            val st = MakeRoads.make(pbf, tmp, progress, cancelled, zones)
            val pack = RandomAccessFile(tmp, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, tmp.length())) }
            require(st.roads > 0) { "The new map has no roads" }
            if (id == Maps.NSW) {
                require(pack.covers(-33.8688, 151.2093)) { "The new map doesn't cover Sydney" }
                val g = pack.load(Overpass.areas(-33.87, 151.21, -33.81, 151.00)!!)
                require(Router.route(g, g.nearest(-33.87, 151.21), g.nearest(-33.81, 151.00), Algorithm.ASTAR).found) { "The new map can't route across Sydney" }
            }
            val dst = File(Maps.dir(c), name)
            dst.delete()
            if (!tmp.renameTo(dst)) throw Exception("Couldn't save the new map")
            Maps.put(c, MapEntry(name, listOf(id), source, System.currentTimeMillis()))
            return st
        } finally { tmp.delete() }
    }

    /** Works through the regions waiting; called on the service's thread */
    fun work(c: Context, show: (String) -> Unit, cancelled: () -> Boolean): List<String> {
        val results = ArrayList<String>()
        val cat = Maps.catalog(c)
        val gf by lazy { geofabrik(c) }
        val asked = HashMap<String, Long>()
        for (id in queued(c)) {
            if (cancelled()) throw InterruptedException()
            val r = cat.region(id) ?: continue
            if (geofabrikFor(r, gf) != null) continue
            val b = box(r)
            val have = findBBBike(b)
            if (have != null && have.modified > System.currentTimeMillis() - 2 * 86_400_000L) continue
            runCatching { show("Asking BBBike for ${r.name}…"); requestBBBike(b, r.name); asked[id] = System.currentTimeMillis() }
                .onFailure { if (it is InterruptedException) throw it; Logs.w("MapUpdate", "BBBike request for $id failed", it) }
        }
        var n = 0
        while (true) {
            val q = queued(c)
            val id = q.firstOrNull() ?: break
            n++
            val r = cat.region(id)
            val left = q.size
            val label = r?.name ?: id
            val pbf = File(Maps.dir(c), Maps.fileFor(id) + ".osm.pbf")
            try {
                if (r == null) throw Exception("Unknown region")
                val g = geofabrikFor(r, gf)
                val remote: Remote
                val source: String
                if (g != null) {
                    source = "geofabrik"
                    remote = head(g.pbf) ?: Remote(g.pbf, 0L, 0L)
                } else {
                    source = "bbbike"
                    val b = box(r)
                    val since = (asked[id] ?: 0L) - 10 * 60_000L
                    val until = System.currentTimeMillis() + 60 * 60_000L
                    var found = findBBBike(b)?.takeIf { it.modified > System.currentTimeMillis() - 2 * 86_400_000L && it.modified >= since }
                    if (found == null && asked[id] == null) { requestBBBike(b, r.name); asked[id] = System.currentTimeMillis() }
                    while (found == null) {
                        if (cancelled()) throw InterruptedException()
                        show("BBBike is making $label (usually 2 to 10 minutes)…" + if (left > 1) " · $left regions to go" else "")
                        Thread.sleep(45_000)
                        found = findBBBike(b)?.takeIf { it.modified >= (asked[id] ?: 0L) - 10 * 60_000L }
                        if (found == null && System.currentTimeMillis() > until) throw Exception("BBBike hasn't made it after an hour. Try again later.")
                    }
                    remote = found
                }
                Logs.i("MapUpdate", "$id from ${remote.url}, ${remote.bytes} bytes, made ${remote.modified}")
                pbf.delete()
                val need = (remote.bytes * 2.2).toLong() + 200_000_000L
                val free = Maps.dir(c).usableSpace
                if (remote.bytes > 0 && free < need)
                    throw Exception("Not enough free storage: $label needs about %,d MB, the phone has %,d MB free".format(need / 1_000_000, free / 1_000_000))
                download(remote, pbf, { done, total -> show("Downloading $label: %.0f of %.0f MB…".format(done / 1e6, total / 1e6)) }) { cancelled() }
                var lastShown = 0L
                fun step(msg: String) { val now = System.currentTimeMillis(); if (now - lastShown > 1500) { lastShown = now; show(msg) } }
                val zones = if (id == Maps.NSW) speedZones(c, { step(it) }) { cancelled() } else null
                val st = install(c, id, source, pbf, { msg, _ -> step("Building the map of $label: $msg") }, cancelled, zones)
                Logs.i("MapUpdate", "installed $id: $st")
                results += "$label: ${"%,d".format(st.roads)} roads"
                setFailure(c, id, null)
            } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
                Logs.e("MapUpdate", "map for $id failed", e)
                setFailure(c, id, e.message ?: e.javaClass.simpleName)
                results += "$label: failed (${e.message ?: e.javaClass.simpleName})"
            } finally {
                pbf.delete()
                setQueue(c, queued(c) - id)
            }
        }
        return results
    }
}

/** Runs [MapDownloads] in the background with its progress in a notification */
class MapUpdateService : Service() {
    companion object {
        private const val CHANNEL = "mapupdate"
        private const val NOTIF_ID = 7
        private const val ACTION_STOP = "com.roadalert.MAP_UPDATE_STOP"
        @Volatile var running = false
            private set
        @Volatile var status = ""
            private set

        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, MapUpdateService::class.java)) }.onFailure { Logs.e("MapUpdate", "couldn't start", it) } }
        fun stop(c: Context) { c.startService(Intent(c, MapUpdateService::class.java).setAction(ACTION_STOP)) }
    }

    @Volatile private var cancelled = false
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Road maps", NotificationManager.IMPORTANCE_LOW))
        val n = notification("Starting…", ongoing = true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NOTIF_ID, n)
        if (intent?.action == ACTION_STOP) { cancelled = true; worker?.interrupt(); if (worker == null) finish(null); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        running = true; cancelled = false
        wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zentry:mapupdate").apply { acquire(4 * 60 * 60_000L) }
        worker = Thread({ work() }, "mapupdate").also { it.start() }
        return START_NOT_STICKY
    }

    private fun show(text: String) {
        status = text
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text, ongoing = true))
    }

    private fun work() {
        try {
            val lines = MapDownloads.work(this, { show(it) }) { cancelled }
            finish(if (lines.isEmpty()) null else "Road maps: " + lines.joinToString(" · "))
        } catch (e: InterruptedException) {
            finish(null)
        } catch (e: Throwable) {
            Logs.e("MapUpdate", "map downloads failed", e)
            finish("Road maps failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Ends the service, leaving [result] in a notification (none if stopped by you) */
    private fun finish(result: String?) {
        running = false
        status = result ?: ""
        runCatching { wake?.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (result != null) getSystemService(NotificationManager::class.java).notify(NOTIF_ID + 1, notification(result, ongoing = false))
        stopSelf()
    }

    private fun notification(text: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 20, Intent(this, MapActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mapmode)
            .setContentTitle("Road maps")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
        if (ongoing) b.addAction(Notification.Action.Builder(null, "Stop",
            PendingIntent.getService(this, 21, Intent(this, MapUpdateService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)).build())
        return b.build()
    }
}
