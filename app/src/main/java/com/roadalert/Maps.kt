package com.roadalert

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** One road map on the phone */
class MapEntry(val file: String, val regions: List<String>, val source: String, val madeAt: Long) {
    fun line() = listOf(file, regions.joinToString(","), source, madeAt.toString()).joinToString("|")

    companion object {
        fun parse(line: String): MapEntry? {
            val f = line.split('|')
            if (f.size < 4 || f[0].isBlank()) return null
            return MapEntry(f[0], f[1].split(',').filter { it.isNotBlank() }, f[2], f[3].toLongOrNull() ?: 0L)
        }
        fun parseAll(text: String) = text.lineSequence().mapNotNull { if (it.isBlank()) null else parse(it) }.toList()
    }
}

/** The road maps on the phone, one per region the user drives in */
object Maps {
    const val NSW = "AU-NSW"
    const val ACT = "AU-ACT"
    private const val LEGACY = "legacy"

    fun dir(c: Context) = File(c.applicationContext.filesDir, "roads").apply { mkdirs() }
    private fun listFile(c: Context) = File(dir(c), "maps.txt")

    @Volatile private var catalog: RegionCatalog? = null

    /** Every country and region that can be picked */
    fun catalog(c: Context): RegionCatalog = catalog ?: synchronized(this) {
        catalog ?: RegionCatalog.parse(c.applicationContext.assets.open("regions.txt").bufferedReader().use { it.readText() }).also { catalog = it }
    }

    @Volatile private var cached: List<MapEntry>? = null

    /** The maps on the phone */
    @Synchronized fun entries(c: Context): List<MapEntry> {
        cached?.let { return it }
        migrate(c)
        return runCatching { MapEntry.parseAll(listFile(c).readText()) }.getOrDefault(emptyList())
            .filter { File(dir(c), it.file).exists() }.also { cached = it }
    }

    @Synchronized private fun save(c: Context, list: List<MapEntry>) {
        cached = null
        val tmp = File(dir(c), "maps.txt.tmp")
        tmp.writeText(list.joinToString("\n") { it.line() } + "\n")
        if (!tmp.renameTo(listFile(c))) { listFile(c).writeText(tmp.readText()); tmp.delete() }
    }

    /** Puts a new map in place: it replaces any map for the same regions */
    @Synchronized fun put(c: Context, e: MapEntry) {
        val old = entries(c)
        val replaced = old.filter { o -> o.file == e.file || o.regions.any { it in e.regions } }
        val keep = (old - replaced.toSet()) + replaced.filter { it.file != e.file }
            .mapNotNull { o -> (o.regions - e.regions.toSet()).takeIf { it.isNotEmpty() }?.let { MapEntry(o.file, it, o.source, o.madeAt) } }
        save(c, keep + e)
        for (r in replaced) if (r.file != e.file && keep.none { it.file == r.file }) File(dir(c), r.file).delete()
        Nav.reloadRoads()
    }

    /** Takes a region off the phone (its map file goes if nothing else uses it) */
    @Synchronized fun remove(c: Context, regionId: String) {
        val old = entries(c)
        val out = ArrayList<MapEntry>()
        for (e in old) {
            if (regionId !in e.regions) { out += e; continue }
            val rest = e.regions - regionId
            if (rest.isNotEmpty()) out += MapEntry(e.file, rest, e.source, e.madeAt)
            else if (old.none { it !== e && it.file == e.file }) File(dir(c), e.file).delete()
        }
        save(c, out)
        Nav.reloadRoads()
    }

    /** The regions the user drives in */
    fun chosen(c: Context): Set<String> = entries(c).flatMap { it.regions }.toSet() + MapDownloads.queued(c)

    /** True when the user drives in NSW */
    fun inNsw(c: Context) = NSW in chosen(c)

    /** What the heat map sweep covers */
    fun sweepArea(c: Context): SweepArea? {
        val ids = entries(c).flatMap { it.regions }.toSet()
        if (ids.isEmpty()) return null
        if (NSW in ids && ids.all { it == NSW || it == ACT }) return Nsw
        val cat = catalog(c)
        return RegionsArea.of(ids.mapNotNull { cat.region(it) })
    }

    /** No maps and none on the way: "Where do you drive?" must be answered */
    fun needsSetup(c: Context) = chosen(c).isEmpty()

    /** True on a phone that was set up before regions */
    fun existingInstall(c: Context) = sp(c).getBoolean("nswInstall", false) || sp(c).getBoolean("existingInstall", false)

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The file a region's map is kept in */
    fun fileFor(regionId: String) = regionId.replace(Regex("[^A-Za-z0-9-]"), "_") + ".bin"

    /** Keeps the NSW map from before regions as the NSW and ACT region */
    private fun migrate(c: Context) {
        if (listFile(c).exists()) return
        c.applicationContext.getSharedPreferences("mapupdate", Context.MODE_PRIVATE).edit().remove("email").remove("requestedAt").apply()
        val d = dir(c)
        val updated = File(d, "nsw.bin"); val builtIn = File(d, "builtin.bin")
        val legacy = when { updated.exists() -> updated; builtIn.exists() -> builtIn; else -> null }
        if (legacy != null) {
            save(c, listOf(MapEntry(legacy.name, listOf(NSW, ACT), LEGACY, legacy.lastModified())))
            sp(c).edit().putBoolean("existingInstall", true).apply()
            if (legacy == updated) { builtIn.delete(); File(d, "builtin.version").delete() }
            Logs.i("Maps", "kept the NSW map from before regions: ${legacy.name}")
        } else save(c, emptyList())
    }

    /** Opens the maps on the phone as one set, or null if there are none */
    fun open(c: Context): RoadSet? {
        val cat = catalog(c)
        val maps = ArrayList<RoadSet.Map>()
        val opened = HashMap<String, RoadPack>()
        for (e in entries(c)) {
            val f = File(dir(c), e.file)
            val pack = opened[e.file] ?: runCatching {
                RandomAccessFile(f, "r").use { RoadPack(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())) }
            }.onFailure { Logs.w("Maps", "map ${e.file} won't open", it) }.getOrNull() ?: continue
            opened[e.file] = pack
            val regions = e.regions.mapNotNull { cat.region(it) }
            maps += if ((e.source == LEGACY && NSW in e.regions) || regions.isEmpty()) RoadSet.Map(name(c, e), pack, { la, lo -> pack.covers(la, lo) })
            else RoadSet.Map(name(c, e), pack, { la, lo -> regions.any { it.contains(la, lo) } },
                regions.minOf { it.south }, regions.minOf { it.west }, regions.maxOf { it.north }, regions.maxOf { it.east })
        }
        return if (maps.isEmpty()) null else RoadSet(maps)
    }

    /** "New South Wales and Australian Capital Territory" */
    fun name(c: Context, e: MapEntry): String {
        val names = e.regions.map { catalog(c).region(it)?.name ?: it }
        return if (names.size <= 1) names.firstOrNull() ?: e.file else names.dropLast(1).joinToString(", ") + " and " + names.last()
    }
}
