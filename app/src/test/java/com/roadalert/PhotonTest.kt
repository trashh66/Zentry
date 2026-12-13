package com.roadalert

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotonTest {
    @Test fun parsesNamesAndPlaces() {
        val json = """{"type":"FeatureCollection","features":[
          {"type":"Feature","properties":{"name":"Cherrybrook Technology High School","housenumber":"28","street":"Purchase Road","district":"Cherrybrook","city":"Sydney","state":"New South Wales"},"geometry":{"type":"Point","coordinates":[151.0380763,-33.7202465]}},
          {"type":"Feature","properties":{"name":"Cherrybrook","city":"Sydney","state":"New South Wales"},"geometry":{"type":"Point","coordinates":[151.0461111,-33.7227]}},
          {"type":"Feature","properties":{"housenumber":"24","street":"Russell Avenue","district":"Wahroonga","city":"Sydney","state":"New South Wales"},"geometry":{"type":"Point","coordinates":[151.11,-33.72]}}
        ]}"""
        val l = Nav.parsePhoton(json)
        assertEquals(3, l.size)
        assertEquals("Cherrybrook Technology High School", l[0].name)
        assertEquals("28 Purchase Road, Cherrybrook, Sydney", l[0].address)
        assertEquals(-33.7202465, l[0].lat, 1e-9)
        assertEquals("Cherrybrook", l[1].name)
        assertEquals("Sydney, New South Wales", l[1].address)
        assertEquals("24 Russell Avenue", l[2].name)
        assertEquals("Wahroonga, Sydney, New South Wales", l[2].address)
    }
}
