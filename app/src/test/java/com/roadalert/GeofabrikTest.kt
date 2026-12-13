package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Picking Geofabrik's extract for a region */
class GeofabrikTest {
    private val catalog by lazy { RegionCatalog.parse(File("src/main/assets/regions.txt").readText()) }

    private fun f(id: String, parent: String?, name: String, iso1: String? = null, iso2: String? = null, path: String) =
        """{"type":"Feature","properties":{"id":"$id",""" + (parent?.let { """"parent":"$it",""" } ?: "") + """"name":"$name",""" +
            (iso1?.let { """"iso3166-1:alpha2":["$it"],""" } ?: "") + (iso2?.let { """"iso3166-2":["$it"],""" } ?: "") +
            """"urls":{"pbf":"https://download.geofabrik.de/$path-latest.osm.pbf","bz2":"x","shp":"x","pbf-internal":"x","history":"x","taginfo":"x","updates":"x"}},"geometry":null}"""

    private val index = """{"type":"FeatureCollection","features":[""" + listOf(
        f("australia-oceania", null, "Australia and Oceania", path = "australia-oceania"),
        f("australia", "australia-oceania", "Australia", iso1 = "AU", path = "australia-oceania/australia"),
        f("new-zealand", "australia-oceania", "New Zealand", iso1 = "NZ", path = "australia-oceania/new-zealand"),
        f("north-america", null, "North America", path = "north-america"),
        f("us", "north-america", "United States of America", iso1 = "US", path = "north-america/us"),
        f("texas", "us", "Texas", iso2 = "US-TX", path = "north-america/us/texas"),
        f("california", "us", "California", iso2 = "US-CA", path = "north-america/us/california"),
        f("norcal", "california", "Northern California", path = "north-america/us/california/norcal"),
        f("canada", "north-america", "Canada", iso1 = "CA", path = "north-america/canada"),
        f("ontario", "canada", "Ontario", iso2 = "CA-ON", path = "north-america/canada/ontario"),
        f("europe", null, "Europe", path = "europe"),
        f("germany", "europe", "Germany", iso1 = "DE", path = "europe/germany"),
        f("bayern", "germany", "Bayern", iso2 = "DE-BY", path = "europe/germany/bayern"),
        f("malta", "europe", "Malta", iso1 = "MT", path = "europe/malta"),
        f("great-britain", "europe", "Great Britain", iso1 = "GB", path = "europe/great-britain"),
        f("england", "great-britain", "England", iso2 = "GB-ENG", path = "europe/great-britain/england"),
        f("greater-london", "england", "Greater London", path = "europe/great-britain/england/greater-london"),
        f("italy", "europe", "Italy", iso1 = "IT", path = "europe/italy"),
        f("centro", "italy", "Centro", path = "europe/italy/centro"),
    ).joinToString(",") + "]}"

    private fun pick(id: String) = geofabrikFor(catalog.region(id)!!, parseGeofabrik(index))?.id

    @Test fun readsTheIndex() {
        val areas = parseGeofabrik(index)
        assertEquals(19, areas.size)
        val tx = areas.first { it.id == "texas" }
        assertEquals("us", tx.parent); assertEquals(listOf("US-TX"), tx.iso2)
        assertEquals("https://download.geofabrik.de/north-america/us/texas-latest.osm.pbf", tx.pbf)
        assertNull(areas.first { it.id == "europe" }.parent)
    }

    @Test fun picksTheRightExtract() {
        assertEquals("texas", pick("US-TX"))
        assertEquals("california", pick("US-CA"))
        assertEquals("ontario", pick("CA-ON"))
        assertEquals("bayern", pick("DE-BY"))
        assertEquals("malta", pick("MT"))
        assertEquals("greater-london", pick("GB-GREATER-LONDON"))
        assertNull(pick("AU-NSW"))
        assertNull(pick("AU-WA"))
        assertNull(pick("NZ-AUK"))
        assertNull(pick("IT-LAZIO"))
    }
}
