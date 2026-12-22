package com.tacnav

import net.sf.geographiclib.Geodesic
import net.sf.geographiclib.PolygonArea
import java.util.Locale
import kotlin.math.abs

data class MeasureSummary(
    val points: List<GeoPoint>,
    val segmentMeters: List<Double>,
    val totalMeters: Double,
    val areaSqMeters: Double?,
)

object MeasureGeometry {
    fun compute(points: List<GeoPoint>): MeasureSummary {
        if (points.size < 2) return MeasureSummary(points, emptyList(), 0.0, null)
        val segments = points.zipWithNext().map { Coordinates.range(it.first, it.second).meters }
        val total = segments.sum()
        val area = if (points.size >= 3) {
            val poly = PolygonArea(Geodesic.WGS84, false)
            points.forEach { poly.AddPoint(it.latitude, it.longitude) }
            abs(poly.Compute().area)
        } else null
        return MeasureSummary(points, segments, total, area)
    }

    fun formatArea(sqMeters: Double): String = when {
        sqMeters >= 1_000_000.0 -> String.format(Locale.US, "%.2f km²", sqMeters / 1_000_000.0)
        sqMeters >= 10_000.0 -> String.format(Locale.US, "%.2f ha", sqMeters / 10_000.0)
        else -> String.format(Locale.US, "%.0f m²", sqMeters)
    }
}
