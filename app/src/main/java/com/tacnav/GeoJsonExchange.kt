package com.tacnav

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

data class ImportedData(
    val waypoints: List<Waypoint>,
    val tracks: List<List<List<GeoPoint>>>,
    val richTracks: List<ImportedTrack> = tracks.map { ImportedTrack(segments = it) },
)

object GeoJsonExchange {
    const val MAX_BYTES = 10 * 1024 * 1024

    fun export(waypoints: List<Waypoint>, tracks: List<Track>, points: List<TrackPoint>): String {
        val features = JSONArray()
        waypoints.forEach { w ->
            val props = JSONObject()
                .put("name", w.name)
                .put("createdAt", w.createdAt)
                .put("category", w.category)
                .put("note", w.note)
                .put("radiusMeters", w.radiusMeters)
                .put("isHome", w.isHome)
            features.put(
                JSONObject()
                    .put("type", "Feature")
                    .put("properties", props)
                    .put("geometry", JSONObject().put("type", "Point").put("coordinates", coordinate(w.point()))),
            )
        }
        tracks.forEach { t ->
            val segments = points.filter { it.trackId == t.id }.groupBy { it.segment }.values.filter { it.size >= 2 }
            if (segments.isNotEmpty()) {
                val props = JSONObject()
                    .put("name", t.name.ifBlank { "이동기록 ${t.id}" })
                    .put("startedAt", t.startedAt)
                    .put("endedAt", t.endedAt)
                    .put("interrupted", t.interrupted)
                features.put(
                    JSONObject()
                        .put("type", "Feature")
                        .put("properties", props)
                        .put(
                            "geometry",
                            JSONObject()
                                .put("type", "MultiLineString")
                                .put("coordinates", JSONArray(segments.map { segment -> JSONArray(segment.map { coordinate(it.point()) }) })),
                        ),
                )
            }
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString(2)
    }

    fun read(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(output.size() + n <= MAX_BYTES) { "교환 파일은 10MB 이하여야 합니다." }
            output.write(buffer, 0, n)
        }
        return output.toString("UTF-8")
    }

    fun parse(text: String): ImportedData {
        require(text.toByteArray().size <= MAX_BYTES) { "교환 파일은 10MB 이하여야 합니다." }
        val root = JSONObject(text)
        require(root.getString("type") == "FeatureCollection" && !root.has("crs")) { "WGS84 GeoJSON FeatureCollection만 지원합니다." }
        val features = root.getJSONArray("features")
        require(features.length() <= 10000) { "항목 수 제한을 초과했습니다." }
        val waypoints = mutableListOf<Waypoint>()
        val richTracks = mutableListOf<ImportedTrack>()
        var vertices = 0
        fun point(a: JSONArray): GeoPoint {
            require(a.length() in 2..3)
            vertices++
            require(vertices <= 100000)
            return GeoPoint(a.getDouble(1), a.getDouble(0))
        }
        fun line(a: JSONArray): List<GeoPoint> {
            require(a.length() >= 2)
            return (0 until a.length()).map { point(a.getJSONArray(it)) }
        }
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            require(f.getString("type") == "Feature")
            val props = f.optJSONObject("properties")
            val geometry = f.getJSONObject("geometry")
            val coordinates = geometry.getJSONArray("coordinates")
            when (geometry.getString("type")) {
                "Point" -> {
                    val p = point(coordinates)
                    val name = props?.optString("name")?.takeIf { it.isNotBlank() } ?: "반입 지점"
                    require(name.length <= 80)
                    val category = WaypointCategory.parse(props?.optString("category")).name
                    val note = props?.optString("note")?.take(300).orEmpty()
                    val radius = (props?.optInt("radiusMeters", 0) ?: 0).coerceIn(0, 50_000)
                    val createdAt = props?.optLong("createdAt", 0L)?.takeIf { it > 0L } ?: System.currentTimeMillis()
                    waypoints.add(
                        Waypoint(
                            name = name,
                            latitude = p.latitude,
                            longitude = p.longitude,
                            createdAt = createdAt,
                            category = category,
                            note = note,
                            radiusMeters = radius,
                            isHome = false,
                        ),
                    )
                }
                "LineString" -> richTracks.add(extractTrack(props, listOf(line(coordinates))))
                "MultiLineString" -> {
                    require(coordinates.length() > 0)
                    richTracks.add(extractTrack(props, (0 until coordinates.length()).map { line(coordinates.getJSONArray(it)) }))
                }
                else -> error("Point·LineString·MultiLineString만 반입할 수 있습니다.")
            }
        }
        return ImportedData(waypoints, richTracks.map { it.segments }, richTracks)
    }

    private fun extractTrack(props: JSONObject?, segments: List<List<GeoPoint>>): ImportedTrack {
        val name = props?.optString("name")?.trim()?.take(80).orEmpty()
        val startedAt = props?.optLong("startedAt", 0L)?.takeIf { it > 0L }
        val endedAt = if (props != null && props.has("endedAt") && !props.isNull("endedAt")) {
            props.optLong("endedAt", 0L).takeIf { it > 0L }
        } else null
        val interrupted = props?.optBoolean("interrupted", false) ?: false
        return ImportedTrack(name = name, startedAt = startedAt, endedAt = endedAt, interrupted = interrupted, segments = segments)
    }

    private fun coordinate(p: GeoPoint) = JSONArray().put(p.longitude).put(p.latitude)
}
