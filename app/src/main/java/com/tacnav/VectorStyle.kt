package com.tacnav

import org.json.JSONArray
import org.json.JSONObject

// Fixed local style for the Protomaps v4 schema; map packs cannot inject URLs or styles.
private const val LOCAL_GLYPHS = "asset://fonts/{fontstack}/{range}.pbf"
private const val OCEAN_COLOR = "#152c3b"
private val GLOBAL_NAME_FIELD = JSONArray("""["coalesce",["get","name:ko"],["get","name:en"],["get","name"],""]""")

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
): JSONArray {
    val templates = JSONArray(
        """
        [
          {"id":"earth","type":"fill","source-layer":"earth","paint":{"fill-color":"#303c32"}},
          {"id":"landcover","type":"fill","source-layer":"landcover","paint":{"fill-color":["match",["get","kind"],"forest","#263d30","urban_area","#494940","farmland","#424735","#354332"]}},
          {"id":"green","type":"fill","source-layer":"landuse","filter":["in","kind","forest","wood","park","national_park","nature_reserve","grass"],"paint":{"fill-color":"#263d30"}},
          {"id":"water","type":"fill","source-layer":"water","filter":["==",["geometry-type"],"Polygon"],"paint":{"fill-color":"#152c3b"}},
          {"id":"waterways","type":"line","source-layer":"water","filter":["==",["geometry-type"],"LineString"],"paint":{"line-color":"#326078","line-width":1}},
          {"id":"buildings","type":"fill","source-layer":"buildings","minzoom":12,"paint":{"fill-color":"#596055","fill-opacity":0.6}},
          {"id":"roads","type":"line","source-layer":"roads","minzoom":5,"filter":["==",["geometry-type"],"LineString"],"paint":{"line-color":["match",["get","kind"],"highway","#dbbc73","major_road","#b6b096","#7e887e"],"line-width":["interpolate",["linear"],["zoom"],5,0.5,10,1,13,2,18,5]}},
          {"id":"boundaries","type":"line","source-layer":"boundaries","paint":{"line-color":"#b29eaf","line-width":1,"line-dasharray":[3,3]}},
          {"id":"road-labels","type":"symbol","source-layer":"roads","minzoom":12,"layout":{"symbol-placement":"line","text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#d2d9cb","text-halo-color":"#202c26","text-halo-width":1.5}},
          {"id":"places","type":"symbol","source-layer":"places","filter":["<=",["coalesce",["get","min_zoom"],0],["zoom"]],"layout":{"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],3,11,10,15,16,18],"text-padding":8},"paint":{"text-color":"#eef1df","text-halo-color":"#202c26","text-halo-width":2}}
        ]
        """.trimIndent(),
    )
    val overlayIds = setOf("roads", "boundaries", "road-labels", "places", "waterways")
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
            layer.getJSONObject("layout").put("text-field", GLOBAL_NAME_FIELD)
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

fun vectorStyle(tileUrl: String, manifest: MapManifest): String {
    val layers = JSONArray().put(backgroundLayer())
    appendLayers(layers, protomapsLayers("imagery", ""))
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
): String {
    if (detail.maxZoom <= world.maxZoom) return vectorStyle(detailUrl, detail)
    val detailStartZoom = world.maxZoom + 1
    val layers = JSONArray().put(backgroundLayer())
    appendLayers(layers, protomapsLayers("world", "world-", minZoomFloor = 0, excludeBoundsForSymbols = detail.bounds))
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
            getJSONObject("layout").put("text-field", GLOBAL_NAME_FIELD)
        },
    )
    appendLayers(layers, protomapsLayers("imagery", "", minZoomFloor = detailStartZoom))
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
    appendLayers(layers, protomapsLayers("world", "world-"))
    layers.put(
        JSONObject()
            .put("id", "imagery")
            .put("type", "raster")
            .put("source", "imagery")
            .put("paint", JSONObject().put("raster-opacity", rasterOpacity.coerceIn(0.1f, 1.0f))),
    )
    if (showVectorOverlay && roadOverlayUrl != null && roadOverlay != null) {
        sources.put("hybrid-overlay", vectorSource(roadOverlayUrl, roadOverlay))
        appendLayers(layers, protomapsLayers("hybrid-overlay", "overlay-", minZoomFloor = 5, overlayOnly = true))
    }
    return JSONObject()
        .put("version", 8)
        .put("glyphs", LOCAL_GLYPHS)
        .put("sources", sources)
        .put("layers", layers)
        .toString()
}
