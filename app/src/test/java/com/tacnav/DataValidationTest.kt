package com.tacnav

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DataValidationTest {
    private fun manifest()=MapManifest("시험 지도",listOf(126.0,37.0,127.0,38.0),5,14,10.0,"2026-01-01","2026-01-02","Copernicus Sentinel-2","Copernicus terms","imagery.pmtiles",127,"0".repeat(64)).json()
    @Test fun boundedReaderWorksOnOlderAndroidApis() {
        val text="{\"type\":\"FeatureCollection\",\"features\":[]}"
        assertEquals(text,GeoJsonExchange.read(text.byteInputStream()))
        assertThrows(Exception::class.java) { GeoJsonExchange.read(java.io.ByteArrayInputStream(ByteArray(GeoJsonExchange.MAX_BYTES+1))) }
    }
    @Test fun manifestRoundTrip() { val parsed=MapManifest.parse(manifest().toString());assertEquals("시험 지도",parsed.name);assertTrue(parsed.contains(GeoPoint(37.5,126.5)));assertFalse(parsed.contains(GeoPoint(36.0,126.5))) }
    @Test fun manifestRejectsPathTraversal() { val j=manifest();j.getJSONObject("tiles").put("path","../imagery.pmtiles");assertThrows(Exception::class.java) { MapManifest.parse(j.toString()) } }
    @Test fun manifestRejectsRemoteUrls() { val j=manifest();j.getJSONObject("tiles").put("path","https://example.org/a.pmtiles");assertThrows(Exception::class.java) { MapManifest.parse(j.toString()) } }
    @Test fun manifestRejectsReversedBounds() { val j=manifest().put("bounds",JSONArray(listOf(127,37,126,38)));assertThrows(Exception::class.java) { MapManifest.parse(j.toString()) } }
    @Test fun manifestRejectsBadHashAndSize() { for(field in listOf("sha256","bytes")) { val j=manifest();j.getJSONObject("tiles").put(field,if(field=="sha256") "invalid" else -1);assertThrows(Exception::class.java) { MapManifest.parse(j.toString()) } } }
    @Test fun manifestRejectsUnsupportedVersion() { assertThrows(Exception::class.java) { MapManifest.parse(manifest().put("version",2).toString()) } }
    @Test fun legacyRasterAndExplicitVectorManifest() {
        val legacy=manifest().apply { remove("kind") }
        assertEquals("raster",MapManifest.parse(legacy.toString()).kind)
        val vector=manifest().put("kind","protomaps-v4").put("resolutionMeters",0)
        val parsed=MapManifest.parse(vector.toString())
        assertEquals(parsed,MapManifest.parse(parsed.json().toString()))
        val style=org.json.JSONObject(vectorStyle("pmtiles://file:///local/map.pmtiles",parsed))
        assertEquals("asset://fonts/{fontstack}/{range}.pbf",style.getString("glyphs"))
        assertEquals("vector",style.getJSONObject("sources").getJSONObject("imagery").getString("type"))
    }
    @Test fun manifestRejectsUnknownKindAndIncorrectResolution() {
        for(kind in listOf("remote-style","protomaps-v4")) {
            assertThrows(Exception::class.java) { MapManifest.parse(manifest().put("kind",kind).toString()) }
        }
        assertThrows(Exception::class.java) { MapManifest.parse(manifest().put("resolutionMeters",0).toString()) }
    }
    @Test fun worldWebMercatorBoundsAcceptedAndBeyondRejected() {
        val world = manifest()
            .put("kind", "protomaps-v4")
            .put("resolutionMeters", 0)
            .put("minZoom", 0)
            .put("maxZoom", 6)
            .put("bounds", JSONArray(listOf(-180.0, -85.0511287, 180.0, 85.0511287)))
        val parsed = MapManifest.parse(world.toString())
        assertEquals(6, parsed.maxZoom)
        assertTrue(parsed.contains(GeoPoint(51.5074, -0.1278)))
        assertTrue(parsed.contains(GeoPoint(-33.8688, 151.2093)))
        for (bad in listOf(-86.0, 86.0)) {
            val invalid = world.put("bounds", JSONArray(listOf(-180.0, if (bad < 0) bad else -80.0, 180.0, if (bad > 0) bad else 80.0)))
            assertThrows(Exception::class.java) { MapManifest.parse(invalid.toString()) }
        }
    }
    @Test fun compositeAndRasterOverWorldStylesKeepLocalOfflineSources() {
        val world = MapManifest("전세계 기본 2D", listOf(-180.0, -85.0511287, 180.0, 85.0511287), 0, 6, 0.0, "2026-12-21", "2026-12-22", "OSM", "ODbL", "world.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        val korea = MapManifest("한반도 상세 2D", listOf(124.0, 32.0, 132.0, 43.2), 0, 13, 0.0, "2026-11-09", "2026-11-10", "OSM", "ODbL", "korea.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        val composite = org.json.JSONObject(compositeVectorStyle("pmtiles://asset://maps/world.pmtiles", world, "pmtiles://asset://maps/korea.pmtiles", korea))
        assertEquals("asset://fonts/{fontstack}/{range}.pbf", composite.getString("glyphs"))
        val sources = composite.getJSONObject("sources")
        assertTrue(sources.has("world"))
        assertTrue(sources.has("imagery"))
        assertEquals(6, sources.getJSONObject("world").getInt("maxzoom"))
        val layers = composite.getJSONArray("layers")
        var checkedDetail = 0
        for (i in 0 until layers.length()) {
            val layer = layers.getJSONObject(i)
            if (layer.optString("source") == "imagery") {
                assertTrue("Detail layer ${layer.getString("id")} must start at >= 7", layer.optInt("minzoom", 0) >= 7)
                checkedDetail++
            }
            if (layer.getString("id") == "world-places-detail-low") {
                assertEquals(7, layer.getInt("maxzoom"))
            }
        }
        assertTrue(checkedDetail >= 8)
        assertFalse(composite.toString().contains("https://"))
        assertFalse(composite.toString().contains("http://"))
        val fallbackWorld = MapManifest("세계 팩", listOf(-180.0, -85.0, 180.0, 85.0), 0, 6, 0.0, "2026", "2026", "OSM", "ODbL", "w.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        val replaced = org.json.JSONObject(compositeVectorStyle("pmtiles://asset://maps/world.pmtiles", world, "pmtiles://file:///local/w.pmtiles", fallbackWorld))
        assertFalse(replaced.getJSONObject("sources").has("world"))
        val raster = MapManifest("위성", listOf(126.0, 37.0, 127.0, 38.0), 5, 14, 10.0, "2026", "2026", "Sentinel-2", "CC BY", "sat.pmtiles", 127, "0".repeat(64), "raster")
        val rasterStyle = org.json.JSONObject(rasterOverWorldStyle("pmtiles://asset://maps/world.pmtiles", world, "pmtiles://file:///local/sat.pmtiles", raster))
        assertTrue(rasterStyle.getJSONObject("sources").has("world"))
        assertEquals("raster", rasterStyle.getJSONObject("sources").getJSONObject("imagery").getString("type"))
    }
    @Test fun geoJsonUsesLongitudeLatitudeOrder() {
        val text=GeoJsonExchange.export(listOf(Waypoint(name="서울",latitude=37.5,longitude=126.5)),emptyList(),emptyList())
        val parsed=GeoJsonExchange.parse(text)
        assertEquals(37.5,parsed.waypoints.single().latitude,0.0)
        assertEquals(126.5,parsed.waypoints.single().longitude,0.0)
    }
    @Test fun geoJsonPreservesReceptionGaps() {
        val points=listOf(0,0,1,1).mapIndexed { index,segment -> TrackPoint(trackId=1,latitude=37.0+index*.001,longitude=127.0,time=index.toLong(),accuracy=3f,segment=segment) }
        val text=GeoJsonExchange.export(emptyList(),listOf(Track(id=1,endedAt=1)),points)
        val parsed=GeoJsonExchange.parse(text)
        assertEquals(2,parsed.tracks.single().size)
        assertEquals(2,parsed.tracks.single().first().size)
    }
    @Test fun geoJsonRejectsUnsupportedGeometry() { assertThrows(Exception::class.java) { GeoJsonExchange.parse("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[]}}]}""") } }
    @Test fun geoJsonRejectsOutOfRangePoint() { assertThrows(Exception::class.java) { GeoJsonExchange.parse("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[300,37]}}]}""") } }
    @Test fun geoJsonRejectsAlternateCrs() { assertThrows(Exception::class.java) { GeoJsonExchange.parse("""{"type":"FeatureCollection","crs":{},"features":[]}""") } }
}
