package com.tacnav

import mil.nga.mgrs.MGRS
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class ResolvedNorth(
    val reference: NorthReference,
    val isAuto: Boolean,
    val reason: String,
    val utmZone: String?,
    val declinationDeg: Double?,   // δ: True -> Magnetic (east positive)
    val convergenceDeg: Double?,   // γ: True -> Grid (east positive)
    val gmAngleDeg: Double?,       // δ - γ: Grid -> Magnetic
) {
    // Magnetic = Grid - (δ - γ)  |  Grid = Magnetic + (δ - γ)
    val gmSummary: String?
        get() = gmAngleDeg?.let { gm ->
            val sign = if (gm >= 0) "+" else ""
            String.format(Locale.US, "G-M %s%.1f°", sign, gm)
        }

    val correctionLine: String
        get() = buildList {
            declinationDeg?.let { add(String.format(Locale.US, "자편각 %+.1f°", it)) } ?: add("자편각 불가")
            convergenceDeg?.let { add(String.format(Locale.US, "도편각 %+.1f°", it)) }
            gmAngleDeg?.let { add(String.format(Locale.US, "도자각 %+.1f°", it)) }
        }.joinToString(" · ")

    val conversionHint: String?
        get() = gmAngleDeg?.let { gm ->
            String.format(Locale.US, "도북 = 자북 %+.1f°  |  자북 = 도북 %+.1f°", gm, -gm)
        }
}

private data class DeclinationKey(val latDeci: Int, val lonDeci: Int, val altKm: Int, val epochDay: Long)

// Resolves active North reference and caches WMM2025 declination by ~10 km cell + UTC day.
object NorthResolver {
    private val declinationCache = object : LinkedHashMap<DeclinationKey, Double?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DeclinationKey, Double?>?): Boolean = size > 32
    }

    @Synchronized
    fun cachedDeclination(
        point: GeoPoint,
        altitudeMeters: Double = 0.0,
        timeMillis: Long = System.currentTimeMillis(),
        provider: (GeoPoint, Double, Long) -> Double? = { p, a, t -> MagneticModel.declination(p, a, t) },
    ): Double? {
        val day = Instant.ofEpochMilli(timeMillis).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
        val key = DeclinationKey(
            latDeci = (point.latitude * 10.0).roundToInt(),
            lonDeci = (point.longitude * 10.0).roundToInt(),
            altKm = (altitudeMeters / 1000.0).roundToInt().coerceIn(-1, 20),
            epochDay = day,
        )
        return if (declinationCache.containsKey(key)) declinationCache[key]
        else provider(point, altitudeMeters, timeMillis).also { declinationCache[key] = it }
    }

    fun utmZoneLabel(point: GeoPoint): String? = runCatching {
        val m = MGRS.from(point.nga())
        "${m.zone}${m.band}"
    }.getOrNull()

    fun resolve(
        point: GeoPoint?,
        altitudeMeters: Double = 0.0,
        timeMillis: Long = System.currentTimeMillis(),
        autoEnabled: Boolean,
        manualReference: NorthReference,
        showGrid: Boolean,
        compassActive: Boolean,
        sensorReliable: Boolean,
        previousRef: NorthReference? = null,
        lastSwitchElapsedMs: Long = 0L,
        nowElapsedMs: Long = 0L,
        declinationProvider: (GeoPoint, Double, Long) -> Double? = { p, a, t -> cachedDeclination(p, a, t) },
    ): ResolvedNorth {
        if (point == null) {
            return ResolvedNorth(
                reference = if (autoEnabled) NorthReference.TRUE else manualReference,
                isAuto = autoEnabled,
                reason = "GPS 대기 — 기본 기준",
                utmZone = null,
                declinationDeg = null,
                convergenceDeg = null,
                gmAngleDeg = null,
            )
        }
        val inUtm = point.latitude in -80.0..84.0
        val decl = declinationProvider(point, altitudeMeters, timeMillis)
        val conv = if (inUtm) Coordinates.convergence(point) else null
        val gm = if (decl != null && conv != null) decl - conv else null
        val zone = if (inUtm) utmZoneLabel(point) else null

        if (!autoEnabled) {
            val reason = when {
                manualReference == NorthReference.MAGNETIC && decl == null -> "수동(자북 불가 — 기기 날짜 확인)"
                manualReference == NorthReference.GRID && conv == null -> "수동(도북 불가 — UTM 범위 밖)"
                else -> "수동 선택"
            }
            return ResolvedNorth(manualReference, isAuto = false, reason, zone, decl, conv, gm)
        }

        val (ideal, idealReason) = when {
            !inUtm -> NorthReference.TRUE to "UTM 범위 밖"
            decl == null && showGrid -> NorthReference.GRID to "자편각 기간 밖 · 격자 기준"
            decl == null -> NorthReference.TRUE to "자편각 기간 밖"
            abs(point.latitude) >= 75.0 -> NorthReference.TRUE to "고위도 자기편각 주의"
            compassActive && sensorReliable -> NorthReference.MAGNETIC to "나침반·지향 연동"
            showGrid -> NorthReference.GRID to "MGRS 격자 기준"
            else -> NorthReference.TRUE to "일반 이동 기준"
        }

        // Hysteresis: hold previous auto choice for 5s unless current choice becomes invalid.
        val previousInvalid = (previousRef == NorthReference.MAGNETIC && decl == null) ||
            (previousRef == NorthReference.GRID && !inUtm)
        val holdPrevious = previousRef != null && !previousInvalid && previousRef != ideal &&
            nowElapsedMs > 0L && lastSwitchElapsedMs > 0L && (nowElapsedMs - lastSwitchElapsedMs) < 5_000L

        val finalRef = if (holdPrevious) previousRef else ideal
        val finalReason = if (holdPrevious) "이전 기준 유지" else idealReason
        return ResolvedNorth(finalRef, isAuto = true, finalReason, zone, decl, conv, gm)
    }
}
