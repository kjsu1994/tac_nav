package com.tacnav

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// Pure-Android offline GPX/KML exchange compatible with commercial map & GPS apps (Garmin, Google Earth, ATAK, etc.).
object GpxKmlExchange {
    private val ISO = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)

    private fun esc(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    fun exportGpx(waypoints: List<Waypoint>, tracks: List<Track>, points: List<TrackPoint>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<gpx version="1.1" creator="Tac_Nav" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        waypoints.forEach { w ->
            sb.append("""  <wpt lat="${w.latitude}" lon="${w.longitude}">""")
            sb.append("<name>${esc(w.name)}</name>")
            if (w.note.isNotBlank()) sb.append("<desc>${esc(w.note)}</desc>")
            sb.append("<type>${esc(w.category)}</type>")
            sb.append("<time>${ISO.format(Instant.ofEpochMilli(w.createdAt))}</time>")
            sb.append("</wpt>\n")
        }
        tracks.forEach { t ->
            val segs = points.filter { it.trackId == t.id }.groupBy { it.segment }.values.filter { it.size >= 2 }
            if (segs.isNotEmpty()) {
                sb.append("  <trk><name>${esc(t.name.ifBlank { "Track ${t.id}" })}</name>\n")
                segs.forEach { seg ->
                    sb.append("    <trkseg>\n")
                    seg.forEach { pt ->
                        sb.append("""      <trkpt lat="${pt.latitude}" lon="${pt.longitude}"><time>${ISO.format(Instant.ofEpochMilli(pt.time))}</time></trkpt>""").append('\n')
                    }
                    sb.append("    </trkseg>\n")
                }
                sb.append("  </trk>\n")
            }
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun exportKml(waypoints: List<Waypoint>, tracks: List<Track>, points: List<TrackPoint>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Tac_Nav</name>""").append('\n')
        waypoints.forEach { w ->
            sb.append("  <Placemark><name>${esc(w.name)}</name>")
            if (w.note.isNotBlank()) sb.append("<description>${esc(w.note)}</description>")
            sb.append("<Point><coordinates>${w.longitude},${w.latitude},0</coordinates></Point></Placemark>\n")
        }
        tracks.forEach { t ->
            val segs = points.filter { it.trackId == t.id }.groupBy { it.segment }.values.filter { it.size >= 2 }
            segs.forEachIndexed { idx, seg ->
                val coords = seg.joinToString(" ") { "${it.longitude},${it.latitude},0" }
                sb.append("  <Placemark><name>${esc(t.name.ifBlank { "Track ${t.id}" })}${if (segs.size > 1) " #${idx + 1}" else ""}</name>")
                sb.append("<LineString><coordinates>$coords</coordinates></LineString></Placemark>\n")
            }
        }
        sb.append("</Document></kml>\n")
        return sb.toString()
    }

    fun parseAny(text: String, fileName: String = ""): ImportedData {
        require(text.toByteArray().size <= GeoJsonExchange.MAX_BYTES) { "교환 파일은 10MB 이하여야 합니다." }
        val trimmed = text.trimStart('\uFEFF').trimStart()
        return when {
            trimmed.startsWith("{") -> GeoJsonExchange.parse(trimmed)
            fileName.endsWith(".gpx", ignoreCase = true) || trimmed.contains("<gpx") -> parseGpx(trimmed)
            fileName.endsWith(".kml", ignoreCase = true) || trimmed.contains("<kml") -> parseKml(trimmed)
            else -> error("GeoJSON(.geojson/.json), GPX(.gpx), KML(.kml) 형식만 지원합니다.")
        }
    }

    fun parseGpx(xml: String): ImportedData {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(xml))
        }
        val waypoints = mutableListOf<Waypoint>()
        val tracks = mutableListOf<ImportedTrack>()
        var wptLat: Double? = null
        var wptLon: Double? = null
        var name = ""
        var desc = ""
        var type = ""
        var timeMs: Long? = null
        var inWpt = false
        var inTrk = false
        var inSeg = false
        var trkName = ""
        var trkStart: Long? = null
        var trkEnd: Long? = null
        var currentSeg = mutableListOf<GeoPoint>()
        val currentSegs = mutableListOf<List<GeoPoint>>()
        var tag = ""
        var event = parser.eventType
        var vertices = 0

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    when (tag) {
                        "wpt" -> {
                            inWpt = true
                            wptLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            wptLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            name = ""; desc = ""; type = ""; timeMs = null
                        }
                        "trk" -> { inTrk = true; trkName = ""; trkStart = null; trkEnd = null; currentSegs.clear() }
                        "trkseg" -> { inSeg = true; currentSeg = mutableListOf() }
                        "trkpt" -> if (inSeg) {
                            val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            if (lat != null && lon != null && lat in -80.0..84.0 && lon in -180.0..180.0) {
                                vertices++
                                require(vertices <= 100000) { "좌표 수가 제한(100,000)을 초과했습니다." }
                                currentSeg.add(GeoPoint(lat, lon))
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val value = parser.text?.trim().orEmpty()
                    if (value.isNotEmpty()) {
                        when {
                            inWpt && tag == "name" -> name = value.take(80)
                            inWpt && tag == "desc" -> desc = value.take(300)
                            inWpt && tag == "type" -> type = value
                            inWpt && tag == "time" -> timeMs = runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
                            inTrk && !inSeg && tag == "name" -> trkName = value.take(80)
                            inSeg && tag == "time" -> runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()?.let {
                                if (trkStart == null || it < trkStart!!) trkStart = it
                                if (trkEnd == null || it > trkEnd!!) trkEnd = it
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "wpt" -> {
                            if (wptLat != null && wptLon != null && wptLat!! in -80.0..84.0 && wptLon!! in -180.0..180.0) {
                                waypoints.add(
                                    Waypoint(
                                        name = name.ifBlank { "GPX 지점" },
                                        latitude = wptLat!!,
                                        longitude = wptLon!!,
                                        createdAt = timeMs ?: System.currentTimeMillis(),
                                        category = WaypointCategory.parse(type).name,
                                        note = desc,
                                    ),
                                )
                            }
                            inWpt = false
                        }
                        "trkseg" -> {
                            if (currentSeg.size >= 2) currentSegs.add(currentSeg.toList())
                            inSeg = false
                        }
                        "trk" -> {
                            if (currentSegs.isNotEmpty()) {
                                tracks.add(ImportedTrack(name = trkName, startedAt = trkStart, endedAt = trkEnd, segments = currentSegs.toList()))
                            }
                            inTrk = false
                        }
                    }
                    tag = ""
                }
            }
            event = parser.next()
        }
        return ImportedData(waypoints, tracks.map { it.segments }, tracks)
    }

    fun parseKml(xml: String): ImportedData {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(xml))
        }
        val waypoints = mutableListOf<Waypoint>()
        val tracks = mutableListOf<ImportedTrack>()
        var inPlacemark = false
        var inPoint = false
        var inLine = false
        var name = ""
        var desc = ""
        var tag = ""
        val coordBuf = StringBuilder()
        var event = parser.eventType
        var vertices = 0

        fun parseCoords(raw: String): List<GeoPoint> = raw.trim().split(Regex("\\s+")).mapNotNull { token ->
            val parts = token.split(',')
            if (parts.size < 2) return@mapNotNull null
            val lon = parts[0].toDoubleOrNull() ?: return@mapNotNull null
            val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            if (lat !in -80.0..84.0 || lon !in -180.0..180.0) return@mapNotNull null
            vertices++
            require(vertices <= 100000) { "좌표 수가 제한(100,000)을 초과했습니다." }
            GeoPoint(lat, lon)
        }

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    when (tag) {
                        "Placemark" -> { inPlacemark = true; name = ""; desc = "" }
                        "Point" -> { inPoint = true; coordBuf.setLength(0) }
                        "LineString" -> { inLine = true; coordBuf.setLength(0) }
                        "coordinates" -> coordBuf.setLength(0)
                    }
                }
                XmlPullParser.TEXT -> {
                    val value = parser.text.orEmpty()
                    when {
                        inPlacemark && tag == "name" -> name = (name + value).trim().take(80)
                        inPlacemark && tag == "description" -> desc = (desc + value).trim().take(300)
                        (inPoint || inLine) && tag == "coordinates" -> coordBuf.append(value)
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "Point" -> {
                            parseCoords(coordBuf.toString()).firstOrNull()?.let { pt ->
                                waypoints.add(Waypoint(name = name.ifBlank { "KML 지점" }, latitude = pt.latitude, longitude = pt.longitude, note = desc))
                            }
                            inPoint = false
                        }
                        "LineString" -> {
                            val line = parseCoords(coordBuf.toString())
                            if (line.size >= 2) tracks.add(ImportedTrack(name = name, segments = listOf(line)))
                            inLine = false
                        }
                        "Placemark" -> inPlacemark = false
                    }
                    tag = ""
                }
            }
            event = parser.next()
        }
        return ImportedData(waypoints, tracks.map { it.segments }, tracks)
    }
}
