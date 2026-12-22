package com.tacnav

import org.junit.Assert.*
import org.junit.Test

class NorthResolverTest {
    private val seoul = GeoPoint(37.5665, 126.9780)
    private val highLat = GeoPoint(78.0, 15.0)
    private val westKorea = GeoPoint(37.0, 125.5)

    @Test fun selectsAutoNorthByContextAndValidity() {
        val noFix = NorthResolver.resolve(null, autoEnabled = true, manualReference = NorthReference.GRID, showGrid = true, compassActive = false, sensorReliable = false)
        assertEquals(NorthReference.TRUE, noFix.reference)

        val gridMode = NorthResolver.resolve(seoul, autoEnabled = true, manualReference = NorthReference.TRUE, showGrid = true, compassActive = false, sensorReliable = false) { _, _, _ -> -8.5 }
        assertEquals(NorthReference.GRID, gridMode.reference)
        assertEquals("52S", gridMode.utmZone)

        val compassMode = NorthResolver.resolve(seoul, autoEnabled = true, manualReference = NorthReference.TRUE, showGrid = true, compassActive = true, sensorReliable = true) { _, _, _ -> -8.5 }
        assertEquals(NorthReference.MAGNETIC, compassMode.reference)

        val expired = NorthResolver.resolve(seoul, autoEnabled = true, manualReference = NorthReference.MAGNETIC, showGrid = true, compassActive = true, sensorReliable = true) { _, _, _ -> null }
        assertEquals(NorthReference.GRID, expired.reference)
        assertNull(expired.declinationDeg)

        val expiredNoGrid = NorthResolver.resolve(seoul, autoEnabled = true, manualReference = NorthReference.MAGNETIC, showGrid = false, compassActive = true, sensorReliable = true) { _, _, _ -> null }
        assertEquals(NorthReference.TRUE, expiredNoGrid.reference)

        val polar = NorthResolver.resolve(highLat, autoEnabled = true, manualReference = NorthReference.MAGNETIC, showGrid = true, compassActive = true, sensorReliable = true) { _, _, _ -> 10.0 }
        assertEquals(NorthReference.TRUE, polar.reference)

        val manual = NorthResolver.resolve(seoul, autoEnabled = false, manualReference = NorthReference.TRUE, showGrid = true, compassActive = true, sensorReliable = true) { _, _, _ -> -8.5 }
        assertEquals(NorthReference.TRUE, manual.reference)
        assertFalse(manual.isAuto)
    }

    @Test fun computesGmAngleAndUtmZoneBoundary() {
        val resolved = NorthResolver.resolve(seoul, autoEnabled = true, manualReference = NorthReference.TRUE, showGrid = true, compassActive = false, sensorReliable = false) { _, _, _ -> -8.5 }
        assertNotNull(resolved.declinationDeg)
        assertNotNull(resolved.convergenceDeg)
        assertEquals(resolved.declinationDeg!! - resolved.convergenceDeg!!, resolved.gmAngleDeg!!, 1e-9)
        assertNotNull(resolved.gmSummary)
        assertNotNull(resolved.conversionHint)

        // Verify bearing round-trip consistency: Grid = Magnetic + gmAngle
        val trueBrg = 120.0
        val magBrg = Coordinates.bearing(trueBrg, NorthReference.MAGNETIC, resolved.declinationDeg, resolved.convergenceDeg!!)!!
        val gridBrg = Coordinates.bearing(trueBrg, NorthReference.GRID, resolved.declinationDeg, resolved.convergenceDeg!!)!!
        assertEquals(gridBrg, Coordinates.normalize(magBrg + resolved.gmAngleDeg!!), 1e-6)

        assertEquals("51S", NorthResolver.utmZoneLabel(westKorea))
        assertEquals("52S", NorthResolver.utmZoneLabel(seoul))
    }

    @Test fun cachesDeclinationAndAppliesHysteresis() {
        var calls = 0
        val p1 = GeoPoint(37.560, 126.970)
        val p2 = GeoPoint(37.561, 126.971)
        val t = 1_750_000_000_000L
        NorthResolver.cachedDeclination(p1, 10.0, t) { _, _, _ -> calls++; -8.4 }
        NorthResolver.cachedDeclination(p2, 20.0, t) { _, _, _ -> calls++; -8.4 }
        assertEquals(1, calls)

        // Hold previous GRID for 5 seconds when sensor flips to reliable
        val held = NorthResolver.resolve(
            seoul, autoEnabled = true, manualReference = NorthReference.TRUE, showGrid = true,
            compassActive = true, sensorReliable = true,
            previousRef = NorthReference.GRID, lastSwitchElapsedMs = 10_000L, nowElapsedMs = 12_000L,
        ) { _, _, _ -> -8.5 }
        assertEquals(NorthReference.GRID, held.reference)

        // Switch immediately when declination becomes unavailable
        val fallback = NorthResolver.resolve(
            seoul, autoEnabled = true, manualReference = NorthReference.TRUE, showGrid = false,
            compassActive = true, sensorReliable = true,
            previousRef = NorthReference.MAGNETIC, lastSwitchElapsedMs = 10_000L, nowElapsedMs = 11_000L,
        ) { _, _, _ -> null }
        assertEquals(NorthReference.TRUE, fallback.reference)
    }
}
