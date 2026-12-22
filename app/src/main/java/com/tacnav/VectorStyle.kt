package com.tacnav

import org.json.JSONArray
import org.json.JSONObject

// Fixed local style for the Protomaps v4 schema; map packs cannot inject URLs or styles.
private const val LOCAL_GLYPHS = "asset://fonts/{fontstack}/{range}.pbf"
private const val OCEAN_COLOR = "#152c3b"
private fun coalesceExpr(fields: List<String>): JSONArray = JSONArray().apply {
    put("coalesce")
    fields.forEach { put(JSONArray().put("get").put(it)) }
    put("")
}

private fun nameField(language: MapLanguage): JSONArray = coalesceExpr(language.fields)

private fun peakLabelField(language: MapLanguage): JSONArray = JSONArray()
    .put("case")
    .put(JSONArray().put("has").put("elevation"))
    .put(JSONArray().put("concat").put(nameField(language)).put(" ").put(JSONArray().put("to-string").put(JSONArray().put("round").put(JSONArray().put("get").put("elevation")))).put("m"))
    .put(nameField(language))

private fun airportLabelField(language: MapLanguage): JSONArray = JSONArray()
    .put("case")
    .put(JSONArray().put("has").put("iata"))
    .put(JSONArray().put("concat").put(nameField(language)).put(" (").put(JSONArray().put("get").put("iata")).put(")"))
    .put(nameField(language))

private fun roadLabelField(language: MapLanguage): JSONArray {
    val ordered = if (language == MapLanguage.KO) listOf("name:ko", "name", "name:en") else language.fields
    return coalesceExpr(ordered + listOf("shield_text", "ref"))
}

private val ROAD_REF_FIELD = JSONArray(
    """["coalesce",["get","shield_text"],["get","ref"],""]""",
)

private fun vectorSource(tileUrl: String, manifest: MapManifest): JSONObject = JSONObject()
    .put("type", "vector")
    .put("url", tileUrl)
    .put("minzoom", manifest.minZoom)
    .put("maxzoom", manifest.maxZoom)
    .put("bounds", JSONArray(manifest.bounds))

private fun bboxPolygon(bounds: List<Double>): JSONObject {
    val (west, south, east, north) = listOf(bounds[0], bounds[1], bounds[2], bounds[3])
    return JSONObject().put("type", "Polygon").put(
        "coordinates",
        JSONArray().put(
            JSONArray()
                .put(JSONArray().put(west).put(south))
                .put(JSONArray().put(east).put(south))
                .put(JSONArray().put(east).put(north))
                .put(JSONArray().put(west).put(north))
                .put(JSONArray().put(west).put(south)),
        ),
    )
}

private fun excludeBoundsFilter(baseFilter: Any?, bounds: List<Double>): JSONArray {
    val outside = JSONArray().put("!").put(JSONArray().put("within").put(bboxPolygon(bounds)))
    return if (baseFilter != null) JSONArray().put("all").put(baseFilter).put(outside) else outside
}

private fun protomapsLayers(
    sourceId: String,
    idPrefix: String,
    minZoomFloor: Int = 0,
    excludeBoundsForSymbols: List<Double>? = null,
    overlayOnly: Boolean = false,
    language: MapLanguage = MapLanguage.KO,
): JSONArray {
    val templates = JSONArray(
        """
        [
          {"id":"earth","type":"fill","source-layer":"earth","paint":{"fill-color":"#2e3930"}},
          {"id":"landcover","type":"fill","source-layer":"landcover","paint":{"fill-color":["match",["get","kind"],"forest","#233a2c","urban_area","#43443d","farmland","#3f4431","barren","#47463a","#323f30"]}},
          {"id":"green","type":"fill","source-layer":"landuse","filter":["in","kind","forest","wood","park","national_park","nature_reserve","grass","grassland","meadow","scrub","heath","farmland","orchard","vineyard","wetland","mud","marsh","bog","sand","beach","bare_rock","scree","military","aerodrome","industrial","quarry","railway"],"paint":{"fill-color":["match",["get","kind"],["forest","wood"],"#22392b",["park","national_park","nature_reserve","grass","grassland","meadow"],"#2c432e",["scrub","heath"],"#34422f",["farmland","orchard","vineyard"],"#3f4330",["wetland","mud","marsh","bog"],"#223b3c",["sand","beach","bare_rock","scree"],"#4e4b3d","military","#4a352c","aerodrome","#3b4045",["industrial","quarry","railway"],"#383c3e","#2c432e"]}},
          {"id":"military-outline","type":"line","source-layer":"landuse","minzoom":9,"filter":["==",["get","kind"],"military"],"paint":{"line-color":"#c97b63","line-width":1.1,"line-dasharray":[3,2],"line-opacity":0.85}},
          {"id":"water","type":"fill","source-layer":"water","filter":["==",["geometry-type"],"Polygon"],"paint":{"fill-color":"#152c3b"}},
          {"id":"waterways","type":"line","source-layer":"water","filter":["==",["geometry-type"],"LineString"],"paint":{"line-color":"#326078","line-width":1.1}},
          {"id":"buildings","type":"fill","source-layer":"buildings","minzoom":12,"paint":{"fill-color":"#596055","fill-opacity":0.62}},
          {"id":"roads-tunnel","type":"line","source-layer":"roads","minzoom":9,"filter":["all",["==",["geometry-type"],"LineString"],["==",["get","is_tunnel"],true]],"paint":{"line-color":"#6b756d","line-width":["interpolate",["linear"],["zoom"],9,0.8,13,1.8,18,4],"line-dasharray":[2,2],"line-opacity":0.85}},
          {"id":"roads","type":"line","source-layer":"roads","minzoom":5,"filter":["all",["==",["geometry-type"],"LineString"],["!=",["get","is_tunnel"],true]],"paint":{"line-color":["match",["get","kind"],"highway","#dbbc73","major_road","#b6b096","minor_road","#8b9389","#727d73"],"line-width":["interpolate",["linear"],["zoom"],5,0.5,10,1.1,13,2.2,18,5]}},
          {"id":"roads-bridge","type":"line","source-layer":"roads","minzoom":11,"filter":["all",["==",["geometry-type"],"LineString"],["==",["get","is_bridge"],true]],"paint":{"line-color":"#e8e4cf","line-width":["interpolate",["linear"],["zoom"],11,1.6,13,2.8,18,6],"line-opacity":0.35}},
          {"id":"boundaries","type":"line","source-layer":"boundaries","filter":["!=",["get","disputed"],true],"paint":{"line-color":"#b29eaf","line-width":1,"line-dasharray":[3,3]}},
          {"id":"boundaries-disputed","type":"line","source-layer":"boundaries","filter":["==",["get","disputed"],true],"paint":{"line-color":"#d97a66","line-width":1.3,"line-dasharray":[2,2]}},
          {"id":"water-labels","type":"symbol","source-layer":"water","minzoom":8,"filter":["any",["has","name:ko"],["has","name"],["has","name:en"]],"layout":{"text-font":["Noto Sans Regular"],"text-size":11,"text-padding":10},"paint":{"text-color":"#8bc4d6","text-halo-color":"#10222d","text-halo-width":1.4}},
          {"id":"earth-labels","type":"symbol","source-layer":"earth","minzoom":6,"filter":["all",["==",["geometry-type"],"Point"],["any",["has","name:ko"],["has","name"],["has","name:en"]]],"layout":{"text-font":["Noto Sans Regular"],"text-size":11,"text-padding":10},"paint":{"text-color":"#c8cfb9","text-halo-color":"#1a241d","text-halo-width":1.4}},
          {"id":"road-refs","type":"symbol","source-layer":"roads","minzoom":9,"filter":["all",["in","kind","highway","major_road"],["any",["has","shield_text"],["has","ref"]]],"layout":{"symbol-placement":"line","symbol-spacing":280,"text-font":["Noto Sans Regular"],"text-size":10},"paint":{"text-color":"#171f1a","text-halo-color":"#dbbc73","text-halo-width":3.2}},
          {"id":"road-labels","type":"symbol","source-layer":"roads","minzoom":12,"layout":{"symbol-placement":"line","text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#d2d9cb","text-halo-color":"#202c26","text-halo-width":1.5}},
          {"id":"poi-dots","type":"circle","source-layer":"pois","minzoom":10,"filter":["in","kind","peak","volcano","aerodrome","airport","hospital","station","ferry_terminal","port","harbor"],"paint":{"circle-radius":["match",["get","kind"],["aerodrome","airport"],4,["peak","volcano"],3,2.6],"circle-color":["match",["get","kind"],["aerodrome","airport"],"#79c7c9",["peak","volcano"],"#e89b3c","hospital","#e06c61","#c6d1bf"],"circle-stroke-color":"#0f1411","circle-stroke-width":1}},
          {"id":"poi-peaks","type":"symbol","source-layer":"pois","minzoom":10,"filter":["in","kind","peak","volcano"],"layout":{"text-font":["Noto Sans Regular"],"text-size":11,"text-offset":[0,0.9],"text-anchor":"top","text-optional":true},"paint":{"text-color":"#f2c683","text-halo-color":"#171f1a","text-halo-width":1.5}},
          {"id":"poi-airports","type":"symbol","source-layer":"pois","minzoom":9,"filter":["in","kind","aerodrome","airport"],"layout":{"text-font":["Noto Sans Regular"],"text-size":11,"text-offset":[0,0.9],"text-anchor":"top","text-optional":true},"paint":{"text-color":"#92dce0","text-halo-color":"#122124","text-halo-width":1.5}},
          {"id":"poi-facilities","type":"symbol","source-layer":"pois","minzoom":12,"filter":["in","kind","hospital","station","ferry_terminal","port","harbor"],"layout":{"text-font":["Noto Sans Regular"],"text-size":10,"text-offset":[0,0.85],"text-anchor":"top","text-optional":true},"paint":{"text-color":"#dbe0d1","text-halo-color":"#1a221d","text-halo-width":1.4}},
          {"id":"places","type":"symbol","source-layer":"places","filter":["<=",["coalesce",["get","min_zoom"],0],["zoom"]],"layout":{"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],3,11,10,15,16,18],"text-padding":8},"paint":{"text-color":"#eef1df","text-halo-color":"#202c26","text-halo-width":2}}
        ]
        """.trimIndent(),
    )
    val overlayIds = setOf(
        "roads-tunnel", "roads", "roads-bridge", "boundaries", "boundaries-disputed",
        "waterways", "water-labels", "earth-labels", "road-refs", "road-labels",
        "poi-dots", "poi-peaks", "poi-airports", "poi-facilities", "places",
    )
    val layers = JSONArray()
    for (i in 0 until templates.length()) {
        val layer = templates.getJSONObject(i)
        val rawId = layer.getString("id")
        if (overlayOnly && rawId !in overlayIds) continue
        layer.put("id", "$idPrefix$rawId")
        layer.put("source", sourceId)
        val effectiveMin = maxOf(layer.optInt("minzoom", 0), minZoomFloor)
        if (effectiveMin > 0) layer.put("minzoom", effectiveMin)
        if (layer.getString("type") == "symbol") {
            val field = when (rawId) {
                "poi-peaks" -> peakLabelField(language)
                "poi-airports" -> airportLabelField(language)
                "road-labels" -> roadLabelField(language)
                "road-refs" -> ROAD_REF_FIELD
                else -> nameField(language)
            }
            layer.getJSONObject("layout").put("text-field", field)
            if (excludeBoundsForSymbols != null && rawId == "places") {
                layer.put("filter", excludeBoundsFilter(layer.opt("filter"), excludeBoundsForSymbols))
            }
        }
        layers.put(layer)
    }
    return layers
}

private fun appendLayers(target: JSONArray, extra: JSONArray) {
    for (i in 0 until extra.length()) target.put(extra.getJSONObject(i))
}

private fun backgroundLayer(): JSONObject = JSONObject()
    .put("id", "background")
    .put("type", "background")
    .put("paint", JSONObject().put("background-color", OCEAN_COLOR))

fun vectorStyle(tileUrl: String, manifest: MapManifest, language: MapLanguage = MapLanguage.KO): String {
    val layers = JSONArray().put(backgroundLayer())
    appendLayers(layers, protomapsLayers("imagery", "", language = language))
    return JSONObject()
        .put("version", 8)
        .put("glyphs", LOCAL_GLYPHS)
        .put("sources", JSONObject().put("imagery", vectorSource(tileUrl, manifest)))
        .put("layers", layers)
        .toString()
}

// Layered style: bundled global low-zoom basemap beneath regional detailed vector tiles.
// Detail layers start at world.maxZoom + 1 so low-zoom boundary tiles never clash or double-render.
fun compositeVectorStyle(
    worldUrl: String,
    world: MapManifest,
    detailUrl: String,
    detail: MapManifest,
    language: MapLanguage = MapLanguage.KO,
): String {
    if (detail.maxZoom <= world.maxZoom) return vectorStyle(detailUrl, detail, language)
    val detailStartZoom = world.maxZoom + 1
    val layers = JSONArray().put(backgroundLayer())
    appendLayers(layers, protomapsLayers("world", "world-", minZoomFloor = 0, excludeBoundsForSymbols = detail.bounds, language = language))
    layers.put(
        JSONObject("""
            {"id":"world-places-detail-low","type":"symbol","source":"world","source-layer":"places",
             "layout":{"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],3,11,10,15,16,18],"text-padding":8},
             "paint":{"text-color":"#eef1df","text-halo-color":"#202c26","text-halo-width":2}}
        """.trimIndent()).apply {
            put("maxzoom", detailStartZoom)
            put("filter", JSONArray().put("all")
                .put(JSONArray("""["<=",["coalesce",["get","min_zoom"],0],["zoom"]]"""))
                .put(JSONArray().put("within").put(bboxPolygon(detail.bounds))))
            getJSONObject("layout").put("text-field", nameField(language))
        },
    )
    appendLayers(layers, protomapsLayers("imagery", "", minZoomFloor = detailStartZoom, language = language))
    return JSONObject()
        .put("version", 8)
        .put("glyphs", LOCAL_GLYPHS)
        .put(
            "sources",
            JSONObject()
                .put("world", vectorSource(worldUrl, world))
                .put("imagery", vectorSource(detailUrl, detail)),
        )
        .put("layers", layers)
        .toString()
}

// Hybrid satellite style: global vector base -> raster satellite (adjustable opacity) -> optional 2D roads/labels overlay.
fun rasterOverWorldStyle(
    worldUrl: String,
    world: MapManifest,
    rasterUrl: String,
    raster: MapManifest,
    rasterOpacity: Float = 1.0f,
    roadOverlayUrl: String? = null,
    roadOverlay: MapManifest? = null,
    showVectorOverlay: Boolean = false,
    language: MapLanguage = MapLanguage.KO,
): String {
    val sources = JSONObject()
        .put("world", vectorSource(worldUrl, world))
        .put(
            "imagery",
            JSONObject()
                .put("type", "raster")
                .put("url", rasterUrl)
                .put("tileSize", 256)
                .put("minzoom", raster.minZoom)
                .put("maxzoom", raster.maxZoom)
                .put("bounds", JSONArray(raster.bounds)),
        )
    val layers = JSONArray().put(backgroundLayer())
    appendLayers(layers, protomapsLayers("world", "world-", language = language))
    layers.put(
        JSONObject()
            .put("id", "imagery")
            .put("type", "raster")
            .put("source", "imagery")
            .put("paint", JSONObject().put("raster-opacity", rasterOpacity.coerceIn(0.1f, 1.0f))),
    )
    if (showVectorOverlay && roadOverlayUrl != null && roadOverlay != null) {
        sources.put("hybrid-overlay", vectorSource(roadOverlayUrl, roadOverlay))
        appendLayers(layers, protomapsLayers("hybrid-overlay", "overlay-", minZoomFloor = 5, overlayOnly = true, language = language))
    }
    return JSONObject()
        .put("version", 8)
        .put("glyphs", LOCAL_GLYPHS)
        .put("sources", sources)
        .put("layers", layers)
        .toString()
}
