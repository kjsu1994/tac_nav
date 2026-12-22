package com.tacnav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.*
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*
import kotlin.math.*

private const val EMPTY_STYLE = """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#152c3b"}}]}"""
private fun GeoPoint.mapPoint() = Point.fromLngLat(longitude, latitude)
private fun featureLine(points: List<GeoPoint>) = Feature.fromGeometry(LineString.fromLngLats(points.map { it.mapPoint() }))

private fun circlePolygon(center: GeoPoint, radiusMeters: Double, sides: Int = 40): Feature {
    val latRad = Math.toRadians(center.latitude)
    val dLat = radiusMeters / 111_320.0
    val dLon = radiusMeters / (111_320.0 * max(0.1, abs(cos(latRad))))
    val ring = (0..sides).map { i ->
        val angle = 2.0 * PI * i / sides
        Point.fromLngLat(
            (center.longitude + dLon * cos(angle)).coerceIn(-180.0, 180.0),
            (center.latitude + dLat * sin(angle)).coerceIn(-80.0, 84.0),
        )
    }
    return Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))
}

@Composable
fun MapSurface(
    installed: InstalledMap?,
    settings: AppSettings,
    center: GeoPoint,
    initialZoom: Double?,
    initialBearing: Double,
    fitBoundsOnLoad: Boolean,
    onBoundsFitted: () -> Unit,
    waypoints: List<Waypoint>,
    points: List<TrackPoint>,
    fix: PositionFix?,
    selected: CoordinateCell?,
    target: GeoPoint?,
    route: List<GeoPoint>,
    measureMode: Boolean,
    measurePoints: List<GeoPoint>,
    mapLocked: Boolean,
    request: CameraRequest?,
    followLocation: Boolean,
    followHeading: Boolean,
    facing: Double?,
    onRequestHandled: (CameraRequest) -> Unit,
    onTrackingDismissed: () -> Unit,
    onCameraChanged: (GeoPoint, Double, Double) -> Unit,
    onGrid: (String) -> Unit,
    onMapLongClick: (GeoPoint) -> Unit,
    onMeasureTap: (GeoPoint) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val cameraCallback by rememberUpdatedState(onCameraChanged)
    val errorCallback by rememberUpdatedState(onError)
    val trackingDismissed by rememberUpdatedState(onTrackingDismissed)
    val longClickCallback by rememberUpdatedState(onMapLongClick)
    val measureTapCallback by rememberUpdatedState(onMeasureTap)
    val measureActive by rememberUpdatedState(measureMode)
    val boundsFittedCallback by rememberUpdatedState(onBoundsFitted)
    val savedZoom by rememberUpdatedState(initialZoom)
    val savedBearing by rememberUpdatedState(initialBearing)
    val savedCenter by rememberUpdatedState(center)
    val shouldFitBounds by rememberUpdatedState(fitBoundsOnLoad)

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).localIdeographFontFamilyEnabled(false)).apply {
            onCreate(Bundle())
        }
    }
    val labels = remember { GridZoneLabelsView(context) }
    val container = remember {
        FrameLayout(context).apply {
            addView(mapView, FrameLayout.LayoutParams(-1, -1))
            addView(labels, FrameLayout.LayoutParams(-1, -1))
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var viewport by remember { mutableStateOf<List<Double>?>(null) }

    DisposableEffect(mapView, lifecycle) {
        var started = false
        var resumed = false
        fun start() { if (!started) { mapView.onStart(); started = true } }
        fun resume() { start(); if (!resumed) { mapView.onResume(); resumed = true } }
        fun pause() { if (resumed) { mapView.onPause(); resumed = false } }
        fun stop() { pause(); if (started) { mapView.onStop(); started = false } }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_RESUME -> resume()
                Lifecycle.Event.ON_PAUSE -> stop()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resume()
        else if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        val failed = MapView.OnDidFailLoadingMapListener { _ -> errorCallback("지도 로딩 실패: 지도팩을 확인하세요.") }
        mapView.addOnDidFailLoadingMapListener(failed)
        mapView.getMapAsync { ready ->
            map = ready
            labels.map = ready
            ready.addOnCameraMoveListener { labels.invalidate() }
            ready.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) { trackingDismissed() }
                override fun onMove(detector: MoveGestureDetector) {}
                override fun onMoveEnd(detector: MoveGestureDetector) {}
            })
            ready.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: StandardScaleGestureDetector) { trackingDismissed() }
                override fun onScale(detector: StandardScaleGestureDetector) {}
                override fun onScaleEnd(detector: StandardScaleGestureDetector) {}
            })
            ready.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: RotateGestureDetector) { trackingDismissed() }
                override fun onRotate(detector: RotateGestureDetector) {}
                override fun onRotateEnd(detector: RotateGestureDetector) {}
            })
            ready.addOnMapLongClickListener { latLng ->
                if (latLng.latitude in -80.0..84.0) {
                    longClickCallback(GeoPoint(latLng.latitude, latLng.longitude))
                }
                true
            }
            ready.addOnMapClickListener { latLng ->
                if (measureActive && latLng.latitude in -80.0..84.0) {
                    measureTapCallback(GeoPoint(latLng.latitude, latLng.longitude))
                    true
                } else false
            }
            ready.setLatLngBoundsForCameraTarget(LatLngBounds.from(84.0, 180.0, -80.0, -180.0))
            ready.uiSettings.isLogoEnabled = false
            ready.uiSettings.isAttributionEnabled = false
            ready.uiSettings.isCompassEnabled = false
            ready.uiSettings.isTiltGesturesEnabled = false
            val startZoom = savedZoom ?: 11.5
            ready.cameraPosition = CameraPosition.Builder()
                .target(LatLng(savedCenter.latitude, savedCenter.longitude))
                .zoom(startZoom)
                .bearing(savedBearing)
                .build()
            ready.addOnCameraIdleListener {
                val pos = ready.cameraPosition
                val p = pos.target
                if (p != null && p.latitude in -80.0..84.0) {
                    cameraCallback(GeoPoint(p.latitude, p.longitude), pos.zoom, pos.bearing)
                }
                val b = ready.projection.visibleRegion.latLngBounds
                viewport = listOf(b.longitudeWest, b.latitudeSouth.coerceAtLeast(-80.0), b.longitudeEast, b.latitudeNorth.coerceAtMost(84.0))
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.removeOnDidFailLoadingMapListener(failed)
            stop()
            mapView.onDestroy()
        }
    }

    // Apply gesture lock / rotation preferences live
    LaunchedEffect(map, mapLocked, settings.allowMapRotation) {
        map?.uiSettings?.apply {
            isScrollGesturesEnabled = !mapLocked
            isZoomGesturesEnabled = !mapLocked
            isDoubleTapGesturesEnabled = !mapLocked
            isQuickZoomGesturesEnabled = !mapLocked
            isRotateGesturesEnabled = !mapLocked && settings.allowMapRotation
        }
    }

    // Reload style only when map ID or hybrid vector-overlay toggle changes (never resets camera on tab return).
    val styleKey = "${installed?.id}|${settings.showVectorOverlay}|${settings.mapLanguage.name}"
    LaunchedEffect(map, styleKey) {
        withContext(Dispatchers.Main.immediate) {
            style = null
            val styleJson = installed?.style(
                rasterOpacity = settings.overlayOpacity,
                showVectorOverlay = settings.showVectorOverlay,
                language = settings.mapLanguage,
            ) ?: EMPTY_STYLE
            map?.setStyle(Style.Builder().fromJson(styleJson)) { loaded ->
                if (!mapView.isDestroyed) {
                    for (id in listOf("grid", "wp-radius", "measure-poly", "measure-line", "measure-pts", "cell", "route", "route-pts", "track", "waypoints", "fix", "target")) {
                        loaded.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList())))
                    }
                    loaded.addLayer(LineLayer("grid-lines", "grid").withProperties(lineColor("#9db87a"), lineWidth(1f), lineOpacity(0.55f)))
                    loaded.addLayer(FillLayer("wp-radius-fill", "wp-radius").withProperties(fillColor(Expression.get("color")), fillOpacity(0.12f)))
                    loaded.addLayer(LineLayer("wp-radius-line", "wp-radius").withProperties(lineColor(Expression.get("color")), lineWidth(1.5f), lineDasharray(arrayOf(3f, 2f))))
                    loaded.addLayer(FillLayer("measure-poly-fill", "measure-poly").withProperties(fillColor("#79c7c9"), fillOpacity(0.18f)))
                    loaded.addLayer(LineLayer("measure-lines", "measure-line").withProperties(lineColor("#79c7c9"), lineWidth(2.5f), lineDasharray(arrayOf(2f, 2f))))
                    loaded.addLayer(CircleLayer("measure-dots", "measure-pts").withProperties(circleColor("#79c7c9"), circleRadius(6f), circleStrokeColor("#0f1411"), circleStrokeWidth(2f)))
                    loaded.addLayer(LineLayer("cell-lines", "cell").withProperties(lineColor("#e89b3c"), lineWidth(3f)))
                    loaded.addLayer(LineLayer("route-lines", "route").withProperties(lineColor("#e89b3c"), lineWidth(3f), lineDasharray(arrayOf(2f, 2f))))
                    loaded.addLayer(CircleLayer("route-dots", "route-pts").withProperties(circleColor("#e89b3c"), circleRadius(9f), circleStrokeColor("#171f1a"), circleStrokeWidth(2f)))
                    loaded.addLayer(
                        SymbolLayer("route-labels", "route-pts").withProperties(
                            textField(Expression.get("label")),
                            textFont(arrayOf("Noto Sans Regular")),
                            textSize(11f),
                            textColor("#171f1a"),
                            textAllowOverlap(true),
                            textIgnorePlacement(true),
                        ),
                    )
                    loaded.addLayer(LineLayer("track-lines", "track").withProperties(lineColor("#79c7c9"), lineWidth(3.2f)))
                    loaded.addLayer(
                        CircleLayer("waypoint-dots", "waypoints").withProperties(
                            circleColor(Expression.get("color")),
                            circleRadius(7.5f),
                            circleStrokeColor("#0f1411"),
                            circleStrokeWidth(2f),
                        ),
                    )
                    loaded.addLayer(
                        SymbolLayer("waypoint-labels", "waypoints").withProperties(
                            textField(Expression.get("name")),
                            textFont(arrayOf("Noto Sans Regular")),
                            textSize(12f),
                            textOffset(arrayOf(0f, 1.35f)),
                            textAnchor(Property.TEXT_ANCHOR_TOP),
                            textColor("#eceee0"),
                            textHaloColor("#0f1411"),
                            textHaloWidth(1.6f),
                            textOptional(true),
                        ),
                    )
                    loaded.addLayer(CircleLayer("fix-dot", "fix").withProperties(circleColor("#79c7c9"), circleRadius(8f), circleStrokeColor("#ffffff"), circleStrokeWidth(2f)))
                    val pointer = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    val path = Path().apply { moveTo(32f, 1f); lineTo(20f, 23f); lineTo(32f, 18f); lineTo(44f, 23f); close() }
                    val canvas = Canvas(pointer)
                    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; this.style = Paint.Style.STROKE; strokeWidth = 4f; strokeJoin = Paint.Join.ROUND })
                    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(121, 199, 201); this.style = Paint.Style.FILL })
                    loaded.addImage("location-bearing", pointer)
                    loaded.addLayer(
                        SymbolLayer("fix-bearing", "fix").withProperties(
                            iconImage("location-bearing"),
                            iconSize(0.75f),
                            iconAllowOverlap(true),
                            iconIgnorePlacement(true),
                            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                            iconOpacity(0f),
                        ),
                    )
                    loaded.addLayer(CircleLayer("target-dot", "target").withProperties(circleColor("#e89b3c"), circleRadius(5.5f), circleStrokeColor("#ffffff"), circleStrokeWidth(1.5f)))

                    if (shouldFitBounds || savedZoom == null) {
                        val focusBounds = installed?.defaultBounds ?: installed?.manifest?.bounds
                        focusBounds?.let { bounds ->
                            val south = bounds[1].coerceAtLeast(-80.0)
                            val north = bounds[3].coerceAtMost(84.0)
                            if (south < north) {
                                map?.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, bounds[2], south, bounds[0]), 28))
                            }
                        }
                        boundsFittedCallback()
                    } else {
                        map?.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder()
                                    .target(LatLng(savedCenter.latitude, savedCenter.longitude))
                                    .zoom(savedZoom!!)
                                    .bearing(savedBearing)
                                    .build(),
                            ),
                        )
                    }
                    val b = map?.projection?.visibleRegion?.latLngBounds
                    if (b != null) viewport = listOf(b.longitudeWest, b.latitudeSouth.coerceAtLeast(-80.0), b.longitudeEast, b.latitudeNorth.coerceAtMost(84.0))
                    style = loaded
                }
            }
        }
    }

    // Live raster satellite opacity adjustment without reloading the style.
    LaunchedEffect(style, settings.overlayOpacity) {
        style?.getLayerAs<RasterLayer>("imagery")?.setProperties(rasterOpacity(settings.overlayOpacity.coerceIn(0.2f, 1.0f)))
    }

    LaunchedEffect(style, viewport, settings.showGrid) {
        val s = style ?: return@LaunchedEffect
        val b = viewport
        val grid = if (settings.showGrid && b != null) withContext(Dispatchers.Default) { MgrsGrid.build(b[0], b[1], b[2], b[3]) } else GridGeometry(emptyList(), "끔")
        withContext(Dispatchers.Main.immediate) {
            s.getSourceAs<GeoJsonSource>("grid")?.setGeoJson(FeatureCollection.fromFeatures(grid.lines.map { featureLine(it) }))
            labels.labels = grid.labels
            labels.invalidate()
            onGrid(grid.spacing)
        }
    }

    LaunchedEffect(style, waypoints, points, selected, target, route, measurePoints) {
        withContext(Dispatchers.Main.immediate) {
            val s = style ?: return@withContext
            fun set(id: String, features: List<Feature>) {
                s.getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeatures(features))
            }
            set(
                "waypoints",
                waypoints.map { w ->
                    Feature.fromGeometry(w.point().mapPoint()).apply {
                        addStringProperty("name", w.name)
                        addStringProperty("color", w.categoryEnum().hex)
                    }
                },
            )
            set(
                "wp-radius",
                waypoints.filter { it.radiusMeters > 0 }.map { w ->
                    circlePolygon(w.point(), w.radiusMeters.toDouble()).apply {
                        addStringProperty("color", w.categoryEnum().hex)
                    }
                },
            )
            set("track", points.groupBy { it.trackId to it.segment }.values.filter { it.size >= 2 }.map { featureLine(it.map { p -> p.point() }) })
            set("target", listOfNotNull(target?.let { Feature.fromGeometry(it.mapPoint()) }))
            set("cell", selected?.let { listOf(featureLine(it.corners + it.corners.first())) } ?: emptyList())
            set("route", if (route.size >= 2) listOf(featureLine(route)) else emptyList())
            set(
                "route-pts",
                route.mapIndexed { idx, pt ->
                    Feature.fromGeometry(pt.mapPoint()).apply { addStringProperty("label", "${idx + 1}") }
                },
            )
            set("measure-pts", measurePoints.map { Feature.fromGeometry(it.mapPoint()) })
            set(
                "measure-line",
                when {
                    measurePoints.size >= 3 -> listOf(featureLine(measurePoints + measurePoints.first()))
                    measurePoints.size == 2 -> listOf(featureLine(measurePoints))
                    else -> emptyList()
                },
            )
            set(
                "measure-poly",
                if (measurePoints.size >= 3) {
                    val ring = (measurePoints + measurePoints.first()).map { it.mapPoint() }
                    listOf(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
                } else emptyList(),
            )
        }
    }

    LaunchedEffect(style, fix, facing) {
        style?.getSourceAs<GeoJsonSource>("fix")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(fix?.let { Feature.fromGeometry(it.point.mapPoint()) })))
        style?.getLayerAs<CircleLayer>("fix-dot")?.setProperties(
            circleColor(if (fix?.cached == true) "#ffce73" else "#79c7c9"),
        )
        style?.getLayerAs<SymbolLayer>("fix-bearing")?.setProperties(
            iconRotate((facing ?: 0.0).toFloat()),
            iconOpacity(if (facing != null && fix?.isLive() == true) 1f else 0f),
        )
    }

    DisposableEffect(map, style, request, lifecycleState) {
        val ready = map
        var active = true
        if (ready != null && style != null && request != null && lifecycleState == Lifecycle.State.RESUMED) {
            val point = LatLng(request.point.latitude, request.point.longitude)
            val update = when {
                request.bearing != null -> CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder(ready.cameraPosition).target(point).bearing(request.bearing).apply {
                        if (request.targetZoom != null) zoom(request.targetZoom)
                    }.build(),
                )
                request.zoomToLocation -> {
                    val safeMax = (installed?.maxNativeZoomAt(request.point) ?: 13) + 2.0
                    CameraUpdateFactory.newLatLngZoom(point, minOf(14.5, safeMax))
                }
                request.targetZoom != null -> CameraUpdateFactory.newLatLngZoom(point, request.targetZoom)
                else -> CameraUpdateFactory.newLatLng(point)
            }
            ready.animateCamera(update, 650, object : MapLibreMap.CancelableCallback {
                override fun onFinish() { if (active) onRequestHandled(request) }
                override fun onCancel() { if (active) onRequestHandled(request) }
            })
        }
        onDispose { active = false }
    }

    LaunchedEffect(map, style, followLocation, followHeading, fix, facing, request, lifecycleState) {
        val ready = map ?: return@LaunchedEffect
        if (style == null || request != null || lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        val liveFix = fix?.takeIf { it.isLive() }
        val trackPosition = followLocation && liveFix != null
        val rotateMap = followHeading && facing != null
        if (!trackPosition && !rotateMap && !followLocation) return@LaunchedEffect

        val camera = ready.cameraPosition
        val currentTarget = camera.target ?: return@LaunchedEffect
        val dest = if (trackPosition) LatLng(liveFix!!.point.latitude, liveFix.point.longitude) else currentTarget
        val bearing = when {
            rotateMap -> facing!!
            trackPosition -> 0.0
            else -> return@LaunchedEffect
        }
        val distMoved = if (trackPosition) currentTarget.distanceTo(dest) else 0.0
        val bearingDifference = abs((bearing - camera.bearing + 540) % 360 - 180)
        if (distMoved < 1.0 && bearingDifference < 1.5) return@LaunchedEffect
        ready.easeCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder(camera).target(dest).bearing(bearing).build(),
            ),
            160,
        )
    }

    AndroidView(factory = { container }, modifier = modifier)
}

private class GridZoneLabelsView(context: Context) : View(context) {
    var map: MapLibreMap? = null
    var labels: List<GridLabel> = emptyList()
    private val coordinate = LatLng()
    private val density = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(157, 184, 122)
        textSize = 11.5f * density
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val background = Paint().apply { color = Color.argb(200, 15, 20, 17) }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val projection = map?.projection ?: return
        for (label in labels.take(32)) {
            coordinate.latitude = label.point.latitude
            coordinate.longitude = label.point.longitude
            val screen = projection.toScreenLocation(coordinate)
            if (screen.x !in 0f..width.toFloat() || screen.y !in 0f..height.toFloat()) continue
            val w = text.measureText(label.text)
            canvas.drawRoundRect(screen.x - w / 2 - 5 * density, screen.y - 13 * density, screen.x + w / 2 + 5 * density, screen.y + 4 * density, 4 * density, 4 * density, background)
            canvas.drawText(label.text, screen.x - w / 2, screen.y, text)
        }
    }
}
