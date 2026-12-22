package com.tacnav

import android.content.Context
import org.json.JSONArray

data class OfflinePlace(val nameKo: String, val nameEn: String, val region: String, val lat: Double, val lon: Double, val zoom: Double) {
    fun point() = GeoPoint(lat, lon)
}

sealed interface SearchHit {
    val title: String
    val subtitle: String
    val point: GeoPoint
    val zoom: Double

    data class Coord(override val title: String, override val subtitle: String, override val point: GeoPoint, val cell: CoordinateCell?, override val zoom: Double = 14.0) : SearchHit
    data class Saved(val waypoint: Waypoint, override val zoom: Double = 14.0) : SearchHit {
        override val title: String get() = waypoint.name
        override val subtitle: String get() = "${waypoint.categoryEnum().label} · 저장 지점"
        override val point: GeoPoint get() = waypoint.point()
    }
    data class Place(val place: OfflinePlace) : SearchHit {
        override val title: String get() = place.nameKo
        override val subtitle: String get() = "${place.nameEn} · ${place.region}"
        override val point: GeoPoint get() = place.point()
        override val zoom: Double get() = place.zoom
    }
}

object OfflineSearch {
    fun loadPlaces(context: Context): List<OfflinePlace> = runCatching {
        val text = context.assets.open("places/core_places.json").bufferedReader().use { it.readText() }
        parsePlaces(text)
    }.getOrDefault(emptyList())

    fun parsePlaces(json: String): List<OfflinePlace> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            OfflinePlace(o.getString("ko"), o.getString("en"), o.getString("region"), o.getDouble("lat"), o.getDouble("lon"), o.optDouble("zoom", 11.0))
        }
    }

    fun search(query: String, waypoints: List<Waypoint>, places: List<OfflinePlace>): List<SearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = mutableListOf<SearchHit>()

        // 1) Direct MGRS coordinate match
        runCatching { Coordinates.parseMgrs(q) }.getOrNull()?.let { cell ->
            hits.add(SearchHit.Coord(Coordinates.mgrs(cell.center), "MGRS ${cell.sizeMeters} m 셀 중심", cell.center, cell, 14.5))
        }
        // 2) Direct "lat, lon" or "lat lon" WGS84 match
        val pair = Regex("^\\s*([^,]+)[,\\s]+([^,]+)\\s*$").matchEntire(q)
        if (pair != null && hits.isEmpty()) {
            val lat = runCatching { Coordinates.parseAngle(pair.groupValues[1], true) }.getOrNull()
            val lon = runCatching { Coordinates.parseAngle(pair.groupValues[2], false) }.getOrNull()
            if (lat != null && lon != null) {
                val p = GeoPoint(lat, lon)
                hits.add(SearchHit.Coord(Coordinates.mgrs(p), Coordinates.format(p, CoordinateFormat.DD), p, null, 13.5))
            }
        }

        val lower = q.lowercase()
        // 3) Saved waypoints
        waypoints.filter {
            it.name.lowercase().contains(lower) || it.note.lowercase().contains(lower) || it.categoryEnum().label.contains(q)
        }.take(10).forEach { hits.add(SearchHit.Saved(it)) }

        // 4) Bundled Korean & global offline gazetteer
        places.filter {
            it.nameKo.lowercase().contains(lower) || it.nameEn.lowercase().contains(lower) || it.region.lowercase().contains(lower)
        }.take(20).forEach { hits.add(SearchHit.Place(it)) }

        return hits
    }
}
