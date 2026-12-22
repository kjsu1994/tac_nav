package com.tacnav

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class CameraRequest(
    val point: GeoPoint,
    val zoomToLocation: Boolean = false,
    val targetZoom: Double? = null,
    val bearing: Double? = null,
)

class NavViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TacApplication
    val settings = app.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val waypoints = app.database.dao().waypoints().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val tracks = app.database.dao().tracks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val trackSummaries = app.database.dao().trackSummaries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val points = app.database.dao().points().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val maps = MutableStateFlow(app.maps.list())
    val demHeader = MutableStateFlow(app.dem.header())
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    // Persisted camera state survives tab switches & configuration changes.
    val center = MutableStateFlow(GeoPoint(37.5665, 126.9780))
    val cameraZoom = MutableStateFlow<Double?>(null)
    val cameraBearing = MutableStateFlow(0.0)
    var cameraInitialized = false
    var pendingFitBounds = false

    val target = MutableStateFlow<GeoPoint?>(null)
    val cell = MutableStateFlow<CoordinateCell?>(null)
    val route = MutableStateFlow<List<GeoPoint>>(emptyList())
    val measureMode = MutableStateFlow(false)
    val measurePoints = MutableStateFlow<List<GeoPoint>>(emptyList())
    val visibleTrackIds = MutableStateFlow<Set<Long>>(emptySet())
    val cameraRequest = MutableStateFlow<CameraRequest?>(null)
    val recording = MutableStateFlow(false)
    val offlinePlaces = MutableStateFlow<List<OfflinePlace>>(emptyList())

    private val fixes = MutableSharedFlow<PositionFix>()
    private var recordingJob: Job? = null
    private var foreground = false
    private var lastSavedCameraAt = 0L

    init {
        app.recovery
        viewModelScope.launch(Dispatchers.IO) {
            offlinePlaces.value = OfflineSearch.loadPlaces(app)
        }
        task {
            val currentSettings = app.settings.flow.first()
            if (!cameraInitialized && currentSettings.lastLat != null && currentSettings.lastLon != null && currentSettings.lastZoom != null) {
                center.value = GeoPoint(currentSettings.lastLat, currentSettings.lastLon)
                cameraZoom.value = currentSettings.lastZoom
                cameraInitialized = true
            }
            app.settings.update { current ->
                if (maps.value.any { it.id == current.activeMap }) current else current.copy(activeMap = BUILT_IN_MAP_ID)
            }
        }
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) stopRecording()
    }

    fun onCameraIdle(point: GeoPoint, zoom: Double, bearing: Double) {
        center.value = point
        cameraZoom.value = zoom
        cameraBearing.value = bearing
        cameraInitialized = true
        val now = System.currentTimeMillis()
        if (now - lastSavedCameraAt > 1200L) {
            lastSavedCameraAt = now
            viewModelScope.launch(Dispatchers.IO) {
                app.settings.saveCamera(point.latitude, point.longitude, zoom)
            }
        }
    }

    fun startRecording() {
        if (!foreground || recordingJob != null) return
        if (!app.hasPreciseLocation()) { message.value = "정확한 위치 권한이 필요합니다."; return }
        recording.value = true
        recordingJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var id = 0L
            var lastReceived = 0L
            var lastSaved = 0L
            var segment = 0
            try {
                app.recovery.await()
                withContext(NonCancellable) { id = app.database.dao().insertTrack(Track()) }
                fixes.collect { fix ->
                    if (!foreground || !fix.isLive() || fix.elapsedNanos <= lastReceived) return@collect
                    if (lastReceived > 0 && fix.elapsedNanos - lastReceived > 10_000_000_000L) segment++
                    lastReceived = fix.elapsedNanos
                    if (lastSaved > 0 && fix.elapsedNanos - lastSaved < settings.value.trackIntervalSeconds * 1_000_000_000L) return@collect
                    app.database.dao().insertPoint(
                        TrackPoint(
                            trackId = id,
                            latitude = fix.point.latitude,
                            longitude = fix.point.longitude,
                            time = fix.time,
                            accuracy = fix.accuracy,
                            segment = segment,
                        ),
                    )
                    lastSaved = fix.elapsedNanos
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message.value = "이동기록 저장 실패. 위치 권한과 저장공간을 확인하세요."
            } finally {
                try {
                    withContext(NonCancellable) { if (id != 0L) app.database.dao().finishTrack(id, System.currentTimeMillis()) }
                } catch (_: Exception) {
                    message.value = "기록 종료 저장 실패. 저장공간을 확인하고 앱을 다시 여세요."
                }
                recording.value = false
                recordingJob = null
            }
        }
        recordingJob?.start()
    }

    fun stopRecording() { recording.value = false; recordingJob?.cancel() }
    suspend fun recordFix(fix: PositionFix) { if (foreground && recording.value) fixes.emit(fix) }
    fun updateSettings(change: (AppSettings) -> AppSettings) { task { app.settings.update(change) } }

    fun select(point: GeoPoint, selectedCell: CoordinateCell? = null, zoom: Double? = null) {
        center.value = point
        target.value = point
        cell.value = selectedCell
        cameraRequest.value = CameraRequest(point, targetZoom = zoom)
    }

    fun centerOnLocation(point: GeoPoint) {
        cameraRequest.value = CameraRequest(point, zoomToLocation = true)
    }

    fun resetNorth() {
        cameraRequest.value = CameraRequest(center.value, targetZoom = cameraZoom.value, bearing = 0.0)
    }

    fun saveWaypoint(
        name: String,
        point: GeoPoint,
        category: WaypointCategory = WaypointCategory.GENERAL,
        note: String = "",
        radiusMeters: Int = 0,
    ) {
        task {
            require(name.trim().length in 1..80) { "지점 이름은 1~80자여야 합니다." }
            app.database.dao().insertWaypoint(
                Waypoint(
                    name = name.trim(),
                    latitude = point.latitude,
                    longitude = point.longitude,
                    category = category.name,
                    note = note.trim().take(300),
                    radiusMeters = radiusMeters.coerceIn(0, 50_000),
                ),
            )
            message.value = "지점을 저장했습니다."
        }
    }

    fun updateWaypoint(w: Waypoint) {
        task {
            require(w.name.trim().length in 1..80) { "지점 이름은 1~80자여야 합니다." }
            app.database.dao().updateWaypoint(w.copy(name = w.name.trim(), note = w.note.trim().take(300), radiusMeters = w.radiusMeters.coerceIn(0, 50_000)))
            message.value = "지점을 수정했습니다."
        }
    }

    fun renameWaypoint(w: Waypoint, name: String) = updateWaypoint(w.copy(name = name))

    fun setHomeWaypoint(w: Waypoint) {
        task {
            app.database.dao().setHomeWaypoint(w.id)
            message.value = "‘${w.name}’을(를) 기준 거점으로 설정했습니다."
        }
    }

    fun deleteWaypoint(w: Waypoint) { task { app.database.dao().deleteWaypoint(w); message.value = "지점을 삭제했습니다." } }

    fun renameTrack(track: Track, name: String) {
        task {
            require(name.trim().length <= 80) { "이동기록 이름은 80자 이하여야 합니다." }
            app.database.dao().updateTrack(track.copy(name = name.trim()))
            message.value = "기록 이름을 저장했습니다."
        }
    }

    fun deleteTrack(track: Track) {
        task {
            require(track.endedAt != null) { "기록을 먼저 종료하세요." }
            app.database.dao().deleteTrack(track)
            visibleTrackIds.value = visibleTrackIds.value - track.id
            message.value = "이동기록을 삭제했습니다."
        }
    }

    fun toggleTrackVisible(trackId: Long) {
        val current = visibleTrackIds.value
        visibleTrackIds.value = if (trackId in current) current - trackId else current + trackId
    }

    suspend fun loadTrackPoints(trackId: Long): List<TrackPoint> =
        withContext(Dispatchers.IO) { app.database.dao().pointsForTrack(trackId) }

    fun elevationAt(point: GeoPoint): Double? = app.dem.elevationMeters(point)
    fun losProfile(from: GeoPoint, to: GeoPoint): LosAnalysis = app.dem.profile(from, to)

    fun importDem(uri: Uri) {
        task(true) {
            val h = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { app.dem.import(it) } ?: error("DEM 파일을 열 수 없습니다.")
            }
            demHeader.value = h
            message.value = "고도(DEM) 팩 적용 완료 (${h.cols}×${h.rows})"
        }
    }

    fun clearDem() {
        task {
            withContext(Dispatchers.IO) { app.dem.clear() }
            demHeader.value = null
            message.value = "고도(DEM) 팩을 제거했습니다."
        }
    }

    fun importMap(uri: Uri) {
        task(true) {
            val map = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { app.maps.import(it) } ?: error("지도 파일을 열 수 없습니다.")
            }
            maps.value = withContext(Dispatchers.IO) { app.maps.list() }
            app.settings.update { it.copy(activeMap = map.id) }
            pendingFitBounds = true
            val b = map.defaultBounds ?: map.manifest.bounds
            select(GeoPoint(((b[1] + b[3]) / 2).coerceIn(-80.0, 84.0), (b[0] + b[2]) / 2))
            message.value = "지도팩 검증·반입 완료"
        }
    }

    fun deleteMap(map: InstalledMap) {
        task(true) {
            require(!map.builtIn) { "앱 기본 지도는 삭제할 수 없습니다." }
            app.settings.update { if (it.activeMap == map.id) it.copy(activeMap = BUILT_IN_MAP_ID) else it }
            withContext(Dispatchers.IO) { app.maps.delete(map) }
            maps.value = withContext(Dispatchers.IO) { app.maps.list() }
            message.value = "지도팩을 삭제했습니다."
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull().orEmpty()

    fun importGeoJson(uri: Uri) {
        task(true) {
            val fileName = withContext(Dispatchers.IO) { displayName(uri) }
            val imported = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { input ->
                    GpxKmlExchange.parseAny(GeoJsonExchange.read(input), fileName)
                } ?: error("파일을 열 수 없습니다.")
            }
            app.database.dao().importRichData(imported.waypoints, imported.richTracks)
            message.value = "지점 ${imported.waypoints.size}개·이동기록 ${imported.richTracks.size}개 반입 완료"
        }
    }

    fun exportGeoJson(uri: Uri) = exportWithFormat(uri, "geojson")
    fun exportGpx(uri: Uri) = exportWithFormat(uri, "gpx")
    fun exportKml(uri: Uri) = exportWithFormat(uri, "kml")

    private fun exportWithFormat(uri: Uri, format: String) {
        task(true) {
            val data = app.database.withTransaction {
                val dao = app.database.dao()
                require(dao.pointCount() <= 100000) { "한 번에 반출할 수 있는 기록은 100,000점까지입니다." }
                Triple(dao.exportWaypoints(), dao.exportTracks(), dao.exportPoints())
            }
            val text = withContext(Dispatchers.Default) {
                when (format) {
                    "gpx" -> GpxKmlExchange.exportGpx(data.first, data.second, data.third)
                    "kml" -> GpxKmlExchange.exportKml(data.first, data.second, data.third)
                    else -> GeoJsonExchange.export(data.first, data.second, data.third)
                }
            }
            require(text.toByteArray().size <= GeoJsonExchange.MAX_BYTES) { "반출 파일이 10MB를 초과합니다. 불필요한 자료를 정리하거나 별도 보관하세요." }
            withContext(Dispatchers.IO) {
                app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("반출 파일을 열 수 없습니다.")
            }
            message.value = "${format.uppercase()} 반출 완료 — 반출 파일은 평문입니다."
        }
    }

    fun task(blocking: Boolean = false, block: suspend () -> Unit) {
        if (blocking && busy.value) return
        viewModelScope.launch {
            if (blocking) busy.value = true
            try {
                block()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message.value = if (e is IllegalArgumentException || e is IllegalStateException || e is java.text.ParseException) {
                    e.message ?: "입력을 확인하세요."
                } else {
                    "작업 실패: 파일 접근 권한·형식·저장공간을 확인하세요."
                }
            } finally {
                if (blocking) busy.value = false
            }
        }
    }
}
