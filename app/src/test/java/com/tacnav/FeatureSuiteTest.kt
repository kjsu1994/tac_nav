package com.tacnav

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FeatureSuiteTest {
    @Test fun geoJsonRoundTripPreservesMetadata() {
        val wp = Waypoint(
            id = 1,
            name = "1초소",
            latitude = 37.5,
            longitude = 126.9,
            createdAt = 1_700_000_000_000L,
            category = WaypointCategory.OBSERVE.name,
            note = "북쪽 능선",
            radiusMeters = 500,
            isHome = true,
        )
        val tr = Track(id = 7, startedAt = 1_700_000_100_000L, endedAt = 1_700_000_900_000L, interrupted = true, name = "야간 정찰")
        val pts = listOf(
            TrackPoint(trackId = 7, latitude = 37.50, longitude = 126.90, time = 1_700_000_100_000L, accuracy = 4f, segment = 0),
            TrackPoint(trackId = 7, latitude = 37.51, longitude = 126.91, time = 1_700_000_200_000L, accuracy = 5f, segment = 0),
        )
        val json = GeoJsonExchange.export(listOf(wp), listOf(tr), pts)
        val imported = GeoJsonExchange.parse(json)
        val rwp = imported.waypoints.single()
        assertEquals("1초소", rwp.name)
        assertEquals("OBSERVE", rwp.category)
        assertEquals("북쪽 능선", rwp.note)
        assertEquals(500, rwp.radiusMeters)
        assertEquals(1_700_000_000_000L, rwp.createdAt)
        val rtr = imported.richTracks.single()
        assertEquals("야간 정찰", rtr.name)
        assertEquals(1_700_000_100_000L, rtr.startedAt)
        assertEquals(1_700_000_900_000L, rtr.endedAt)
        assertTrue(rtr.interrupted)
    }

    @Test fun measureGeometryComputesGeodesicDistanceAndArea() {
        val a = GeoPoint(37.5600, 126.9700)
        val b = GeoPoint(37.5600, 126.9800)
        val c = GeoPoint(37.5690, 126.9800)
        val d = GeoPoint(37.5690, 126.9700)
        val summary = MeasureGeometry.compute(listOf(a, b, c, d))
        assertEquals(3, summary.segmentMeters.size)
        assertTrue(summary.totalMeters in 2700.0..2900.0)
        assertNotNull(summary.areaSqMeters)
        // Roughly 0.88 km x 1.00 km ~= 880,000 m²
        assertTrue("Area=${summary.areaSqMeters}", summary.areaSqMeters!! in 800_000.0..950_000.0)
        assertEquals("1.25 km²", MeasureGeometry.formatArea(1_250_000.0))
        assertEquals("2.50 ha", MeasureGeometry.formatArea(25_000.0))
        assertEquals("450 m²", MeasureGeometry.formatArea(450.0))
    }

    @Test fun offlineSearchFindsPlacesWaypointsAndCoordinates() {
        val places = listOf(
            OfflinePlace("서울", "Seoul", "대한민국", 37.5665, 126.9780, 11.5),
            OfflinePlace("런던", "London", "영국", 51.5074, -0.1278, 6.5),
        )
        val wps = listOf(Waypoint(name = "집결지 A", latitude = 37.6, longitude = 127.0, category = WaypointCategory.RALLY.name))
        assertTrue(OfflineSearch.search("서울", wps, places).any { it is SearchHit.Place && it.title == "서울" })
        assertTrue(OfflineSearch.search("london", wps, places).any { it is SearchHit.Place && it.title == "런던" })
        assertTrue(OfflineSearch.search("집결", wps, places).any { it is SearchHit.Saved && it.title == "집결지 A" })
        assertTrue(OfflineSearch.search("31U DQ 48251 11932", wps, places).first() is SearchHit.Coord)
        assertTrue(OfflineSearch.search("37.5665, 126.9780", wps, places).first() is SearchHit.Coord)
    }

    @Test fun demHeaderValidationAndLosAnalysis() {
        val buf = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("TACD".toByteArray(Charsets.US_ASCII))
        buf.putInt(1)
        buf.putDouble(126.0); buf.putDouble(37.0); buf.putDouble(127.0); buf.putDouble(38.0)
        buf.putInt(10); buf.putInt(10)
        val header = DemStore.parseHeader(buf.array(), 48L + 10L * 10L * 2L)
        assertEquals(10, header.cols)
        assertTrue(header.contains(GeoPoint(37.5, 126.5)))
        assertThrows(IllegalArgumentException::class.java) { DemStore.parseHeader(buf.array(), 100L) }

        val flat = listOf(
            ElevationSample(0.0, GeoPoint(37.0, 126.0), 100.0),
            ElevationSample(500.0, GeoPoint(37.004, 126.0), 100.0),
            ElevationSample(1000.0, GeoPoint(37.009, 126.0), 100.0),
        )
        assertTrue(DemStore.analyzeLos(flat).clear)

        val ridge = listOf(
            ElevationSample(0.0, GeoPoint(37.0, 126.0), 100.0),
            ElevationSample(500.0, GeoPoint(37.004, 126.0), 250.0),
            ElevationSample(1000.0, GeoPoint(37.009, 126.0), 100.0),
        )
        val blocked = DemStore.analyzeLos(ridge)
        assertFalse(blocked.clear)
        assertNotNull(blocked.obstructionPoint)
    }

    @Test fun gpsAnomalyDetectorFlagsJumpRegressionAndWeakSignal() {
        val t0 = 10_000_000_000L
        val a = PositionFix(GeoPoint(37.5665, 126.9780), 5f, t0, 1000L, 50.0, 0f)
        val normal = PositionFix(GeoPoint(37.5666, 126.9780), 5f, t0 + 2_000_000_000L, 3000L, 50.0, 0f)
        assertNull(GpsAnomalyDetector.check(a, normal))

        val jump = PositionFix(GeoPoint(38.0, 127.0), 5f, t0 + 2_000_000_000L, 3000L, 50.0, 0f)
        assertTrue(GpsAnomalyDetector.check(a, jump)!!.severe)

        val back = PositionFix(GeoPoint(37.5665, 126.9780), 5f, t0 - 1_000_000_000L, 500L, 50.0, 0f)
        assertTrue(GpsAnomalyDetector.check(a, back)!!.severe)

        val weak = GnssSnapshot(satellitesInView = 8, satellitesUsed = 0, avgCn0DbHz = 12f)
        assertNotNull(GpsAnomalyDetector.check(a, normal, weak))
    }

    @Test fun hybridRasterOverlayAndNativeZoomClamping() {
        val world = MapManifest("세계", listOf(-180.0, -85.0511287, 180.0, 85.0511287), 0, 6, 0.0, "2026", "2026", "OSM", "ODbL", "w.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        val korea = MapManifest("한반도", listOf(124.0, 32.0, 132.0, 43.2), 0, 13, 0.0, "2026", "2026", "OSM", "ODbL", "k.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        val sat = MapManifest("위성", listOf(126.0, 37.0, 127.0, 38.0), 5, 14, 10.0, "2026", "2026", "S2", "CC BY", "s.pmtiles", 127, "0".repeat(64), "raster")
        val style = JSONObject(
            rasterOverWorldStyle(
                worldUrl = "pmtiles://asset://maps/w.pmtiles",
                world = world,
                rasterUrl = "pmtiles://file:///local/s.pmtiles",
                raster = sat,
                rasterOpacity = 0.65f,
                roadOverlayUrl = "pmtiles://asset://maps/k.pmtiles",
                roadOverlay = korea,
                showVectorOverlay = true,
            ),
        )
        assertTrue(style.getJSONObject("sources").has("hybrid-overlay"))
        val layers = style.getJSONArray("layers")
        val rasterLayer = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == "imagery" }
        assertEquals(0.65, rasterLayer.getJSONObject("paint").getDouble("raster-opacity"), 0.01)

        val installed = InstalledMap(BUILT_IN_MAP_ID, korea, File("."), worldBase = world, defaultBounds = korea.bounds)
        assertEquals(13, installed.maxNativeZoomAt(GeoPoint(37.5665, 126.9780)))
        assertEquals(6, installed.maxNativeZoomAt(GeoPoint(51.5074, -0.1278)))
    }

    @Test fun mapLanguageChangesLabelCoalesceOrder() {
        val korea = MapManifest("한반도", listOf(124.0, 32.0, 132.0, 43.2), 0, 13, 0.0, "2026", "2026", "OSM", "ODbL", "k.pmtiles", 127, "0".repeat(64), "protomaps-v4")
        for (lang in MapLanguage.entries) {
            val style = JSONObject(vectorStyle("pmtiles://asset://maps/k.pmtiles", korea, language = lang))
            val layers = style.getJSONArray("layers")
            val places = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == "places" }
            val textField = places.getJSONObject("layout").getJSONArray("text-field")
            assertEquals("coalesce", textField.getString(0))
            assertEquals(lang.fields.first(), textField.getJSONArray(1).getString(1))
        }
    }
}
