package com.tacnav

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tacnav.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*

class MainActivity : ComponentActivity() {
    private val navigation: NavViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { TacNavApp(navigation) }
    }
    override fun onResume() { super.onResume(); navigation.setForeground(true) }
    override fun onPause() { navigation.setForeground(false); super.onPause() }
}

private enum class RecordFilter(val label: String) {
    ALL("전체"),
    WAYPOINTS("지점"),
    TRACKS("이동기록"),
    INTERRUPTED("중단된 기록"),
}

private fun stamp(time: Long) = SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA).format(Date(time))
private fun distance(meters: Double) =
    if (meters >= 1000) String.format(Locale.US, "%.2f km", meters / 1000)
    else String.format(Locale.US, "%.0f m", meters)

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun TacNavApp(vm: NavViewModel = viewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val dark = when (settings.theme) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    TacNavTheme(dark = dark) {
        val p = TacColors.current
        val context = LocalContext.current
        val activity = context as Activity
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val clipboard = LocalClipboardManager.current
        var page by rememberSaveable { mutableStateOf("지도") }
        var showCoordinatePanel by rememberSaveable { mutableStateOf(false) }
        var showGpsPanel by rememberSaveable { mutableStateOf(false) }
        var waitingForLocation by rememberSaveable { mutableStateOf(false) }
        var followLocation by rememberSaveable { mutableStateOf(false) }
        var followHeading by rememberSaveable { mutableStateOf(false) }
        val locationSensors = remember(context) { LocationSensors(context) }
        val locationManager = remember(context) { context.getSystemService(LocationManager::class.java) }
        var mapLicense by remember { mutableStateOf<InstalledMap?>(null) }
        var permissionEpoch by remember { mutableIntStateOf(0) }
        var precise by remember { mutableStateOf(context.hasPreciseLocation()) }
        var gpsEnabled by remember { mutableStateOf(false) }
        var fix by remember { mutableStateOf<PositionFix?>(null) }
        var heading by remember { mutableStateOf<Pair<Double, Int>?>(null) }
        var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
        var gridSpacing by remember { mutableStateOf("—") }
        val maps by vm.maps.collectAsStateWithLifecycle()
        val waypoints by vm.waypoints.collectAsStateWithLifecycle()
        val tracks by vm.tracks.collectAsStateWithLifecycle()
        val points by vm.points.collectAsStateWithLifecycle()
        val center by vm.center.collectAsStateWithLifecycle()
        val target by vm.target.collectAsStateWithLifecycle()
        val cell by vm.cell.collectAsStateWithLifecycle()
        val route by vm.route.collectAsStateWithLifecycle()
        val request by vm.cameraRequest.collectAsStateWithLifecycle()
        val message by vm.message.collectAsStateWithLifecycle()
        val busy by vm.busy.collectAsStateWithLifecycle()
        val recording by vm.recording.collectAsStateWithLifecycle()
        val installed = maps.firstOrNull { it.id == settings.activeMap } ?: maps.firstOrNull { it.builtIn }
        var naming by remember { mutableStateOf<GeoPoint?>(null) }
        var editing by remember { mutableStateOf<Waypoint?>(null) }
        var previewWaypoint by remember { mutableStateOf<Waypoint?>(null) }
        var previewTrack by remember { mutableStateOf<Track?>(null) }
        var exportConfirmation by remember { mutableStateOf(false) }
        var deleteConfirmation by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
        var toastText by remember { mutableStateOf<String?>(null) }

        fun copyText(label: String, value: String) {
            clipboard.setText(AnnotatedString(value))
            vm.message.value = "$label 복사됨"
        }

        val locationSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (waitingForLocation && !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                waitingForLocation = false
                followHeading = false
                vm.message.value = "기기 설정에서 위치를 켜세요."
            }
        }
        val requestPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            precise = context.hasPreciseLocation()
            permissionEpoch++
            if (waitingForLocation && !precise) {
                waitingForLocation = false
                followHeading = false
                vm.message.value = "정확한 위치 권한을 허용한 뒤 다시 시도하세요."
            } else if (waitingForLocation && !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationSettings.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }
        val importMap = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importMap) }
        val importData = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importGeoJson) }
        val exportData = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/geo+json")) { it?.let(vm::exportGeoJson) }

        LaunchedEffect(message) {
            val next = message ?: return@LaunchedEffect
            toastText = next
            vm.message.value = null
            delay(2600)
            if (toastText == next) toastText = null
        }
        LaunchedEffect(permissionEpoch, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                precise = context.hasPreciseLocation()
                if (precise) launch {
                    try {
                        locationSensors.lastPosition()?.let { cached ->
                            if (fix?.isLive() != true && cached.elapsedNanos > (fix?.elapsedNanos ?: 0)) fix = cached
                        }
                        locationSensors.positions().collect { received ->
                            val current = fix
                            if (current == null || received.elapsedNanos >= current.elapsedNanos || current.cached && received.isLive()) {
                                fix = received.copy(cached = !received.isLive())
                            }
                            vm.recordFix(received)
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        waitingForLocation = false
                        followLocation = false
                        followHeading = false
                        vm.message.value = "GPS를 사용할 수 없습니다. 위치 권한과 설정을 확인하세요."
                    }
                }
                launch {
                    try {
                        locationSensors.headings { @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.rotation }
                            .sample(200)
                            .distinctUntilChanged { previous, next ->
                                previous.second == next.second && abs((next.first - previous.first + 540) % 360 - 180) < 2
                            }
                            .collect { heading = it }
                    } finally {
                        heading = null
                    }
                }
                while (isActive) {
                    tick = System.currentTimeMillis()
                    gpsEnabled = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
                    delay(1000)
                }
            }
        }
        LaunchedEffect(waitingForLocation, precise, page, lifecycle) {
            if (page != "지도") {
                followLocation = false
                followHeading = false
                waitingForLocation = false
                return@LaunchedEffect
            }
            if (!waitingForLocation || !precise) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val preview = fix?.takeIf { it.isLive() }
                    ?: listOfNotNull(fix, locationSensors.lastPosition()).maxByOrNull { it.elapsedNanos }
                if (preview != null && !preview.isLive()) {
                    fix = preview.copy(cached = true)
                    vm.centerOnLocation(preview.point)
                }
                val position = withTimeoutOrNull(90_000) {
                    snapshotFlow { if (gpsEnabled) fix?.takeIf { it.isLive() } else null }.filterNotNull().first()
                }
                waitingForLocation = false
                if (position != null) {
                    followLocation = true
                    vm.centerOnLocation(position.point)
                } else {
                    followHeading = false
                    vm.message.value = "GPS를 수신하지 못했습니다. 하늘이 트인 곳에서 다시 시도하세요."
                }
            }
        }
        fun moveToLocation() {
            if (waitingForLocation || followLocation) {
                waitingForLocation = false
                followLocation = false
                followHeading = false
                return
            }
            precise = context.hasPreciseLocation()
            gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            waitingForLocation = true
            if (!precise) {
                requestPermissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            } else if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationSettings.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        }
        fun toggleRecording() {
            if (recording) vm.stopRecording()
            else if (!context.hasPreciseLocation()) {
                requestPermissions.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            } else if (!gpsEnabled) {
                vm.message.value = "기기 설정에서 GPS를 켜세요."
            } else {
                vm.startRecording()
            }
        }
        DisposableEffect(settings.keepScreenOn, page) {
            if (settings.keepScreenOn && page == "지도") activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        BackHandler(page != "지도") { page = "지도" }

        val age = remember(fix, tick) { fix?.ageSeconds() }
        val declination = remember(fix?.point, fix?.altitude) {
            fix?.let { MagneticModel.declination(it.point, it.altitude ?: 0.0) }
        }
        val facing = heading?.takeIf {
            precise && gpsEnabled && fix?.isLive() == true && it.second >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
        }?.let { sensor -> declination?.let { Coordinates.normalize(sensor.first + it) } }
        val status = when {
            !precise -> "정확한 위치 권한 필요"
            !gpsEnabled -> "GPS 꺼짐"
            fix == null -> "위성 위치 수신 대기"
            fix!!.cached -> "저장 위치 · ${stamp(fix!!.time)}"
            age != null && age > 10 -> "위치 갱신 중단 ${age}초"
            else -> "GPS ±${fix!!.accuracy.roundToInt()} m · ${age}초 전"
        }

        Scaffold(
            containerColor = p.background,
            bottomBar = {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 1.dp, color = p.outlineSubtle)
                    NavigationBar(containerColor = p.surface, tonalElevation = 0.dp) {
                        val tabs = listOf(
                            "지도" to TacIcons.MapTab,
                            "좌표" to TacIcons.CoordTab,
                            "지점·기록" to TacIcons.RecordsTab,
                            "설정" to TacIcons.SettingsTab,
                        )
                        tabs.forEach { (name, icon) ->
                            val selected = page == name
                            NavigationBarItem(
                                selected = selected,
                                onClick = { page = name },
                                icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
                                label = { Text(name, style = MaterialTheme.typography.labelSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = p.amber,
                                    selectedTextColor = p.amber,
                                    indicatorColor = p.amber.copy(alpha = 0.14f),
                                    unselectedIconColor = p.onSurfaceMuted,
                                    unselectedTextColor = p.onSurfaceMuted,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
                when (page) {
                    "지도" -> Box(Modifier.fillMaxSize()) {
                        MapSurface(
                            installed, settings, center, waypoints, points, fix, cell, target, route, request,
                            followLocation, followHeading, facing,
                            { vm.cameraRequest.compareAndSet(it, null) },
                            { followLocation = false; followHeading = false; waitingForLocation = false },
                            { vm.center.value = it }, { gridSpacing = it }, { vm.message.value = it },
                            Modifier.fillMaxSize(),
                        )
                        MapReticle(
                            color = p.amber,
                            modifier = Modifier.align(Alignment.Center).semantics { contentDescription = "지도 중심 십자선" },
                        )
                        // Floating translucent tactical HUD header
                        Column(
                            Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = p.surface.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, p.outlineSubtle.copy(alpha = 0.9f)),
                                shadowElevation = 4.dp,
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.brand_logo),
                                        contentDescription = null,
                                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text("TAC_NAV", fontWeight = FontWeight.Black, letterSpacing = 2.sp, fontSize = 15.sp, color = p.onSurface, maxLines = 1)
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Box(
                                                Modifier.size(6.dp).clip(CircleShape)
                                                    .background(if (recording) p.danger else p.olive),
                                            )
                                            Text(
                                                if (recording) "REC" else "OFFLINE",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (recording) p.danger else p.olive,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    HudToggleChip(
                                        checked = showGpsPanel,
                                        onCheckedChange = { showGpsPanel = it },
                                        description = "GPS 정보",
                                    ) {
                                        Icon(TacIcons.Satellite, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    HudToggleChip(
                                        checked = showCoordinatePanel,
                                        onCheckedChange = { showCoordinatePanel = it },
                                        description = "지도 중심 좌표 패널",
                                    ) {
                                        Icon(TacIcons.CoordTab, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = { mapLicense = installed },
                                        enabled = installed != null,
                                        modifier = Modifier.size(40.dp).semantics { contentDescription = "지도 출처 및 라이선스" },
                                    ) {
                                        Icon(TacIcons.Info, contentDescription = null, tint = p.onSurfaceMuted, modifier = Modifier.size(19.dp))
                                    }
                                }
                            }
                            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)), color = p.amber, trackColor = p.surfaceHigh)
                            if (fix?.cached == true) {
                                Surface(
                                    modifier = Modifier.align(Alignment.End).semantics { contentDescription = "저장 위치 수신 시각" },
                                    shape = RoundedCornerShape(999.dp),
                                    color = p.surface.copy(alpha = 0.94f),
                                    border = BorderStroke(1.dp, p.amber.copy(alpha = 0.5f)),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(p.amber))
                                        Text("저장 위치 · ${stamp(fix!!.time)}", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.amber)
                                    }
                                }
                            }
                            AnimatedVisibility(visible = showGpsPanel, enter = fadeIn() + slideInVertically { -it / 3 }, exit = fadeOut() + slideOutVertically { -it / 3 }) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = p.surface.copy(alpha = 0.95f),
                                    border = BorderStroke(1.dp, p.outlineSubtle),
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                val dotColor = if (age != null && age > 10 || !gpsEnabled || fix?.cached == true) p.amber else p.cyan
                                                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                                                Text(status, style = MaterialTheme.typography.labelMedium, color = dotColor)
                                            }
                                            Surface(shape = RoundedCornerShape(999.dp), color = p.surfaceHigh) {
                                                Text("격자 $gridSpacing", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = NumericTextStyle.copy(fontSize = 11.sp), color = p.olive)
                                            }
                                        }
                                        fix?.let { position ->
                                            val label = if (precise && gpsEnabled && position.isLive()) "현위치" else "저장 위치"
                                            val mgrsText = Coordinates.mgrs(position.point, settings.mgrsDigits)
                                            Row(
                                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { copyText("현위치 MGRS", mgrsText) }.padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text("$label MGRS $mgrsText", style = CoordinateTextStyle.copy(fontSize = 13.sp), color = p.onSurface)
                                                Icon(TacIcons.Copy, contentDescription = "복사", tint = p.onSurfaceMuted, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            if (installed == null || !installed.manifest.contains(center)) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = p.surface.copy(alpha = 0.94f),
                                    border = BorderStroke(1.dp, p.amber.copy(alpha = 0.4f)),
                                ) {
                                    Text(
                                        if (installed == null) "지도팩이 없습니다. 설정 → .tacmap 반입" else "상세 지도팩 범위 밖 — 전세계 기본 지도를 표시 중입니다.",
                                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.amber,
                                    )
                                }
                            }
                        }
                        // Bottom thumb-zone controls + floating drag-handle coordinate sheet
                        Column(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.align(Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                MapActionButton(
                                    checked = followHeading,
                                    activeColor = p.amber,
                                    onCheckedChange = { enabled ->
                                        if (enabled && !followLocation && !waitingForLocation) moveToLocation()
                                        followHeading = enabled
                                        if (enabled && (heading?.second ?: SensorManager.SENSOR_STATUS_UNRELIABLE) < SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) {
                                            vm.message.value = "방향 센서 수신 대기 · 금속·자석을 피하고 센서를 보정하세요."
                                        }
                                    },
                                    modifier = Modifier.semantics { contentDescription = "나침반 · 바라보는 방향으로 회전" },
                                ) {
                                    Icon(TacIcons.Heading, contentDescription = null, modifier = Modifier.size(22.dp))
                                }
                                MapActionButton(
                                    checked = waitingForLocation || followLocation,
                                    activeColor = if (followLocation) p.cyan else p.amber,
                                    onCheckedChange = { moveToLocation() },
                                    modifier = Modifier.semantics {
                                        contentDescription = "현위치"
                                        stateDescription = when {
                                            waitingForLocation -> "GPS 수신 대기 · 누르면 취소"
                                            followLocation -> "현위치 추적 중 · 누르면 해제"
                                            else -> "현위치 추적 꺼짐"
                                        }
                                    },
                                ) {
                                    if (waitingForLocation) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = p.amber)
                                    else Icon(TacIcons.Locate, contentDescription = null, modifier = Modifier.size(22.dp))
                                }
                            }
                            AnimatedVisibility(
                                visible = showCoordinatePanel,
                                enter = fadeIn() + slideInVertically { it / 2 },
                                exit = fadeOut() + slideOutVertically { it / 2 },
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = p.surface.copy(alpha = 0.98f),
                                    border = BorderStroke(1.dp, p.outlineSubtle),
                                    shadowElevation = 10.dp,
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        // Drag-handle visual affordance
                                        Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(RoundedCornerShape(999.dp)).background(p.outlineSubtle))
                                        if (target != null && fix?.isLive() == true) {
                                            val rb = Coordinates.range(fix!!.point, target!!)
                                            val decl = MagneticModel.declination(fix!!.point, fix!!.altitude ?: 0.0)
                                            val bearing = Coordinates.bearing(rb.trueDegrees, settings.northReference, decl, Coordinates.convergence(fix!!.point))
                                            Surface(shape = RoundedCornerShape(10.dp), color = p.cyan.copy(alpha = 0.12f)) {
                                                Text(
                                                    "선택점 ${distance(rb.meters)} · ${Coordinates.bearingText(bearing, settings.showMils)} ${settings.northReference.label}",
                                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                                                    style = NumericTextStyle.copy(fontSize = 12.sp),
                                                    color = p.cyan,
                                                )
                                            }
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("지도 중심", style = MaterialTheme.typography.labelMedium, color = p.onSurfaceMuted)
                                            Surface(shape = RoundedCornerShape(999.dp), color = p.surfaceHigh) {
                                                Text(
                                                    "MGRS · ${10.0.pow(5 - settings.mgrsDigits).toInt()} m 셀",
                                                    Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                                    style = NumericTextStyle.copy(fontSize = 11.sp),
                                                    color = p.olive,
                                                )
                                            }
                                        }
                                        val centerMgrs = Coordinates.mgrs(center, settings.mgrsDigits)
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.surfaceHigh.copy(alpha = 0.6f))
                                                .clickable { copyText("MGRS 좌표", centerMgrs) }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(centerMgrs, style = CoordinateTextStyle.copy(fontSize = 20.sp), color = p.onSurface)
                                                Text(Coordinates.format(center, settings.coordinateFormat), style = NumericTextStyle.copy(fontSize = 12.sp), color = p.onSurfaceMuted)
                                            }
                                            Icon(TacIcons.Copy, contentDescription = "좌표 복사", tint = p.onSurfaceMuted, modifier = Modifier.size(18.dp))
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Button(
                                                onClick = { naming = center },
                                                modifier = Modifier.weight(1f).height(48.dp),
                                                shape = RoundedCornerShape(14.dp),
                                            ) {
                                                Icon(TacIcons.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("지점 저장")
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    if (route.size < 100) vm.route.value = route + center
                                                    else vm.message.value = "경유점은 최대 100개입니다."
                                                },
                                                modifier = Modifier.weight(1f).height(48.dp),
                                                shape = RoundedCornerShape(14.dp),
                                                border = BorderStroke(1.dp, p.outlineSubtle),
                                            ) {
                                                Icon(TacIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("경유점 +")
                                            }
                                        }
                                        if (route.isNotEmpty()) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    "경유점 ${route.size}개 · ${distance(route.zipWithNext().sumOf { Coordinates.range(it.first, it.second).meters })}",
                                                    style = NumericTextStyle.copy(fontSize = 12.sp),
                                                    color = p.amber,
                                                )
                                                TextButton(onClick = { vm.route.value = emptyList() }) { Text("선 지우기", color = p.onSurfaceMuted) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    "좌표" -> CoordinateScreen(
                        settings = settings,
                        fix = fix,
                        heading = heading,
                        age = age,
                        onCopy = ::copyText,
                        onMap = { point, selected -> vm.select(point, selected); page = "지도" },
                        onSave = { point -> naming = point },
                        modifier = Modifier.fillMaxSize(),
                    )

                    "지점·기록" -> RecordsScreen(
                        settings = settings,
                        waypoints = waypoints,
                        tracks = tracks,
                        points = points,
                        busy = busy,
                        recording = recording,
                        onToggleRecording = ::toggleRecording,
                        onImport = { importData.launch(arrayOf("application/json", "application/geo+json", "application/octet-stream", "text/*")) },
                        onExport = { exportConfirmation = true },
                        onGoMap = { page = "지도" },
                        onOpenWaypoint = { previewWaypoint = it },
                        onOpenTrack = { previewTrack = it },
                        modifier = Modifier.fillMaxSize(),
                    )

                    "설정" -> SettingsScreen(
                        settings = settings,
                        update = { vm.updateSettings(it) },
                        maps = maps,
                        busy = busy,
                        onImport = { importMap.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onSelect = { m ->
                            vm.updateSettings { it.copy(activeMap = m.id) }
                            val b = m.defaultBounds ?: m.manifest.bounds
                            vm.select(GeoPoint(((b[1] + b[3]) / 2).coerceIn(-80.0, 84.0), (b[0] + b[2]) / 2))
                            vm.message.value = "${m.manifest.name} 활성화됨"
                        },
                        onDelete = { m ->
                            deleteConfirmation = "‘${m.manifest.name}’ 지도팩을 삭제할까요? 저장 지점과 이동기록은 유지됩니다." to { vm.deleteMap(m) }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Floating pill toast positioned above the bottom nav / controls
                TacToastHost(
                    message = toastText,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (page == "지도" && showCoordinatePanel) 256.dp else 18.dp),
                )
            }
        }

        // Modals
        mapLicense?.let { map -> MapLicenseDialog(map) { mapLicense = null } }
        naming?.let { pt -> NameDialog("지점 저장", "지점 ${waypoints.size + 1}", { naming = null }) { name -> vm.saveWaypoint(name, pt); naming = null } }
        editing?.let { w -> NameDialog("지점 이름 수정", w.name, { editing = null }) { name -> vm.renameWaypoint(w, name); editing = null } }
        previewWaypoint?.let { w ->
            WaypointDetailModal(
                waypoint = w,
                settings = settings,
                onDismiss = { previewWaypoint = null },
                onCopy = { copyText("MGRS 좌표", Coordinates.mgrs(w.point(), settings.mgrsDigits)) },
                onShowMap = { previewWaypoint = null; vm.select(w.point()); page = "지도" },
                onEdit = { previewWaypoint = null; editing = w },
                onDelete = {
                    previewWaypoint = null
                    deleteConfirmation = "‘${w.name}’ 지점을 삭제할까요?" to { vm.deleteWaypoint(w) }
                },
            )
        }
        previewTrack?.let { t ->
            val recorded = points.filter { it.trackId == t.id }
            TrackDetailModal(
                track = t,
                points = recorded,
                onDismiss = { previewTrack = null },
                onShowMap = {
                    previewTrack = null
                    recorded.lastOrNull()?.let { vm.select(it.point()); page = "지도" }
                },
                onDelete = {
                    previewTrack = null
                    deleteConfirmation = "이동기록과 포함된 위치를 삭제할까요?" to { vm.deleteTrack(t) }
                },
            )
        }
        deleteConfirmation?.let { (text, action) ->
            AlertDialog(
                onDismissRequest = { deleteConfirmation = null },
                shape = RoundedCornerShape(24.dp),
                containerColor = p.surface,
                title = { Text("삭제 확인", style = MaterialTheme.typography.titleMedium) },
                text = { Text(text, style = MaterialTheme.typography.bodyMedium, color = p.onSurfaceMuted) },
                confirmButton = {
                    Button(
                        onClick = { action(); deleteConfirmation = null },
                        colors = ButtonDefaults.buttonColors(containerColor = p.danger, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("삭제") }
                },
                dismissButton = { TextButton(onClick = { deleteConfirmation = null }) { Text("취소") } },
            )
        }
        if (exportConfirmation) {
            AlertDialog(
                onDismissRequest = { exportConfirmation = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = p.surface,
                title = { Text("GeoJSON 반출", style = MaterialTheme.typography.titleMedium) },
                text = {
                    Text(
                        "저장 지점 ${waypoints.size}개와 이동기록 ${tracks.size}개를 반출합니다. 위치가 포함된 평문 파일이며 앱 밖에서는 이 앱의 보호가 적용되지 않습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.onSurfaceMuted,
                    )
                },
                confirmButton = {
                    Button(onClick = { exportConfirmation = false; exportData.launch("Tac_Nav_${System.currentTimeMillis()}.geojson") }, shape = RoundedCornerShape(12.dp)) {
                        Text("파일 저장")
                    }
                },
                dismissButton = { TextButton(onClick = { exportConfirmation = false }) { Text("취소") } },
            )
        }
    }
}

@Composable
private fun HudToggleChip(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String,
    content: @Composable () -> Unit,
) {
    val p = TacColors.current
    Surface(
        onClick = { onCheckedChange(!checked) },
        modifier = Modifier.size(40.dp).semantics { contentDescription = description },
        shape = RoundedCornerShape(12.dp),
        color = if (checked) p.amber.copy(alpha = 0.2f) else p.surfaceHigh.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, if (checked) p.amber.copy(alpha = 0.7f) else Color.Transparent),
    ) {
        Box(contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides if (checked) p.amber else p.onSurface) {
                content()
            }
        }
    }
}

@Composable
private fun MapActionButton(
    checked: Boolean,
    activeColor: Color,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val p = TacColors.current
    Surface(
        onClick = { onCheckedChange(!checked) },
        modifier = modifier.size(50.dp),
        shape = CircleShape,
        color = if (checked) p.surfaceHigh else p.surface.copy(alpha = 0.94f),
        border = BorderStroke(if (checked) 2.dp else 1.dp, if (checked) activeColor else p.outlineSubtle),
        shadowElevation = 6.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides if (checked) activeColor else p.onSurface) {
                content()
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    val p = TacColors.current
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 80) name = it },
                label = { Text("이름 (최대 80자)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank(), shape = RoundedCornerShape(12.dp)) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}

@Composable
private fun WaypointDetailModal(
    waypoint: Waypoint,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShowMap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = TacColors.current
    val mgrs = Coordinates.mgrs(waypoint.point(), settings.mgrsDigits)
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(p.amber.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(TacIcons.Pin, contentDescription = null, tint = p.amber, modifier = Modifier.size(18.dp))
                }
                Text(waypoint.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    onClick = onCopy,
                    shape = RoundedCornerShape(14.dp),
                    color = p.surfaceHigh,
                    border = BorderStroke(1.dp, p.outlineSubtle),
                ) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(mgrs, style = CoordinateTextStyle.copy(fontSize = 16.sp), color = p.onSurface)
                            Text(Coordinates.format(waypoint.point(), settings.coordinateFormat), style = NumericTextStyle.copy(fontSize = 12.sp), color = p.onSurfaceMuted)
                        }
                        Icon(TacIcons.Copy, contentDescription = "복사", tint = p.amber, modifier = Modifier.size(18.dp))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(TacIcons.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("이름 수정")
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = p.danger),
                        border = BorderStroke(1.dp, p.danger.copy(alpha = 0.4f)),
                    ) {
                        Icon(TacIcons.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("삭제")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onShowMap, shape = RoundedCornerShape(12.dp)) { Text("지도에서 보기") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun TrackDetailModal(
    track: Track,
    points: List<TrackPoint>,
    onDismiss: () -> Unit,
    onShowMap: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = TacColors.current
    val totalDistance = remember(points) {
        points.groupBy { it.segment }.values.sumOf { seg ->
            seg.zipWithNext().sumOf { Coordinates.range(it.first.point(), it.second.point()).meters }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = { Text(stamp(track.startedAt), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KpiTile("기록 점", "${points.size}", p.cyan, modifier = Modifier.weight(1f))
                    KpiTile("이동 거리", distance(totalDistance), p.olive, modifier = Modifier.weight(1f))
                }
                Text(
                    when {
                        track.endedAt == null -> "현재 기록 중입니다."
                        track.interrupted -> "앱 종료·강제 중단으로 기록이 중단되었습니다."
                        else -> "종료 시각: ${stamp(track.endedAt)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (track.interrupted) p.danger else p.onSurfaceMuted,
                )
                if (points.any { it.accuracy < 0 }) {
                    Text("반입된 궤적입니다. 원본 시간·정확도는 보존되지 않습니다.", style = MaterialTheme.typography.labelSmall, color = p.amber)
                }
                if (track.endedAt != null) {
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = p.danger),
                        border = BorderStroke(1.dp, p.danger.copy(alpha = 0.4f)),
                    ) {
                        Icon(TacIcons.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("기록 삭제")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onShowMap, enabled = points.isNotEmpty(), shape = RoundedCornerShape(12.dp)) { Text("지도에서 보기") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun CoordinateScreen(
    settings: AppSettings,
    fix: PositionFix?,
    heading: Pair<Double, Int>?,
    age: Long?,
    onCopy: (String, String) -> Unit,
    onMap: (GeoPoint, CoordinateCell?) -> Unit,
    onSave: (GeoPoint) -> Unit,
    modifier: Modifier,
) {
    val p = TacColors.current
    var mgrsMode by rememberSaveable { mutableStateOf(true) }
    var mgrs by rememberSaveable { mutableStateOf("") }
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<CoordinateCell?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(modifier.background(p.background)) {
        StickyScreenHeader(
            title = "좌표 변환",
            subtitle = "WGS84 위경도 ↔ MGRS · 완전 오프라인",
            action = {
                Surface(shape = RoundedCornerShape(12.dp), color = p.surfaceHigh) {
                    Row(Modifier.padding(3.dp)) {
                        listOf(true to "MGRS", false to "위경도").forEach { (isMgrs, label) ->
                            val selected = mgrsMode == isMgrs
                            Surface(
                                onClick = { mgrsMode = isMgrs; error = null },
                                shape = RoundedCornerShape(9.dp),
                                color = if (selected) p.amber else Color.Transparent,
                            ) {
                                Text(
                                    label,
                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) p.onAmber else p.onSurfaceMuted,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = p.surface,
                border = BorderStroke(1.dp, p.outlineSubtle),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (mgrsMode) {
                        OutlinedTextField(
                            value = mgrs,
                            onValueChange = { mgrs = it.take(80) },
                            label = { Text("완전한 MGRS") },
                            placeholder = { Text("52S CG 12345 67890") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = NumericTextStyle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("구역·격자 문자를 포함하세요. 동·북방 좌표는 각각 1~5자리입니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    } else {
                        OutlinedTextField(
                            value = latitude,
                            onValueChange = { latitude = it.take(80) },
                            label = { Text("위도 · N/S") },
                            placeholder = { Text("37.5665 또는 37 33 59.4 N") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = NumericTextStyle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = longitude,
                            onValueChange = { longitude = it.take(80) },
                            label = { Text("경도 · E/W") },
                            placeholder = { Text("126.978 또는 126 58 40.8 E") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = NumericTextStyle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("십진도·도분·도분초 지원 · 남위 80°~북위 84° 범위", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    }
                    error?.let { Text(it, color = p.danger, style = MaterialTheme.typography.bodySmall) }
                    Button(
                        onClick = {
                            runCatching {
                                if (mgrsMode) Coordinates.parseMgrs(mgrs)
                                else CoordinateCell(GeoPoint(Coordinates.parseAngle(latitude, true), Coordinates.parseAngle(longitude, false)), emptyList(), 0)
                            }.onSuccess { result = it; error = null }
                                .onFailure { result = null; error = it.message ?: "좌표를 확인하세요." }
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("좌표 변환") }
                }
            }

            result?.let { r ->
                val resultMgrs = Coordinates.mgrs(r.center, settings.mgrsDigits)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = p.surface,
                    border = BorderStroke(1.dp, p.amber.copy(alpha = 0.6f)),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onCopy("변환 좌표", resultMgrs) }.padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(resultMgrs, style = CoordinateTextStyle.copy(fontSize = 20.sp), color = p.onSurface)
                                Text(Coordinates.format(r.center, settings.coordinateFormat), style = NumericTextStyle.copy(fontSize = 13.sp), color = p.onSurfaceMuted)
                            }
                            Icon(TacIcons.Copy, contentDescription = "복사", tint = p.amber, modifier = Modifier.size(18.dp))
                        }
                        if (r.sizeMeters > 0) {
                            Text("입력 격자 ${r.sizeMeters} × ${r.sizeMeters} m · 표시 위치는 셀 중심", style = MaterialTheme.typography.bodySmall, color = p.olive)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { onMap(r.center, r.takeIf { it.corners.isNotEmpty() }) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                                Text("지도에서 보기")
                            }
                            OutlinedButton(onClick = { onSave(r.center) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                                Text("지점 저장")
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("현위치 · 방위 계기", style = MaterialTheme.typography.labelLarge, color = p.amber, modifier = Modifier.padding(horizontal = 4.dp))
                if (fix == null) {
                    EmptyStateCard(
                        icon = TacIcons.Satellite,
                        title = "GPS 수신 대기 중",
                        description = "지도 화면에서 위치 권한을 허용하고 GPS를 켜면 실시간 좌표·편각 정보가 표시됩니다.",
                    )
                } else {
                    val decl = MagneticModel.declination(fix.point, fix.altitude ?: 0.0)
                    val conv = Coordinates.convergence(fix.point)
                    val sensorHeading = heading?.takeIf { fix.isLive() && it.second >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM }
                    val trueHeading = if (sensorHeading != null && decl != null) Coordinates.normalize(sensorHeading.first + decl) else null
                    val displayed = trueHeading?.let { Coordinates.bearing(it, settings.northReference, decl, conv) }
                    val currentMgrs = Coordinates.mgrs(fix.point, settings.mgrsDigits)
                    Surface(
                        onClick = { onCopy("현위치 MGRS", currentMgrs) },
                        shape = MaterialTheme.shapes.large,
                        color = p.surface,
                        border = BorderStroke(1.dp, p.outlineSubtle),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (fix.cached) Text("저장 위치 · ${stamp(fix.time)}", style = MaterialTheme.typography.labelSmall, color = p.amber)
                                Text(currentMgrs, style = CoordinateTextStyle.copy(fontSize = 18.sp), color = p.onSurface)
                                Text(Coordinates.format(fix.point, settings.coordinateFormat), style = NumericTextStyle.copy(fontSize = 12.sp), color = p.onSurfaceMuted)
                            }
                            Icon(TacIcons.Copy, contentDescription = "복사", tint = p.onSurfaceMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        KpiTile("정확도", "±${fix.accuracy.roundToInt()} m", if ((age ?: 0) > 10 || fix.cached) p.amber else p.cyan, "${age ?: 0}초 전", Modifier.weight(1f))
                        KpiTile("나침반 (${settings.northReference.label})", displayed?.let { String.format(Locale.US, "%.1f°", it) } ?: "대기", p.amber, if (settings.showMils && displayed != null) "${(displayed / 360.0 * 6400).roundToInt()} mil" else null, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        KpiTile("자기편각", decl?.let { String.format(Locale.US, "%.2f°", it) } ?: "기간 밖", p.olive, "WMM2025", Modifier.weight(1f))
                        KpiTile("도편각", String.format(Locale.US, "%.2f°", conv), p.cyan, "UTM 기준", Modifier.weight(1f))
                    }
                    if (sensorHeading == null) {
                        Text("방향 센서 없음 또는 신뢰도 낮음 · 금속·자석을 피하고 센서를 보정하세요.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    }
                    fix.course?.let {
                        Text("이동 방향 ${Coordinates.bearingText(it.toDouble(), settings.showMils)} · 진북", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    }
                    fix.altitude?.let {
                        Text("WGS84 타원체고 ${distance(it)} · 해발고도와 다릅니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordsScreen(
    settings: AppSettings,
    waypoints: List<Waypoint>,
    tracks: List<Track>,
    points: List<TrackPoint>,
    busy: Boolean,
    recording: Boolean,
    onToggleRecording: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onGoMap: () -> Unit,
    onOpenWaypoint: (Waypoint) -> Unit,
    onOpenTrack: (Track) -> Unit,
    modifier: Modifier,
) {
    val p = TacColors.current
    var filter by rememberSaveable { mutableStateOf(RecordFilter.ALL) }
    var showFilterSheet by remember { mutableStateOf(false) }

    val filteredWaypoints = if (filter == RecordFilter.ALL || filter == RecordFilter.WAYPOINTS) waypoints else emptyList()
    val filteredTracks = when (filter) {
        RecordFilter.ALL, RecordFilter.TRACKS -> tracks
        RecordFilter.INTERRUPTED -> tracks.filter { it.interrupted }
        RecordFilter.WAYPOINTS -> emptyList()
    }

    Column(modifier.background(p.background)) {
        StickyScreenHeader(
            title = "지점 · 이동기록",
            subtitle = "이 기기에만 로컬 저장 · 자동 공유 없음",
            action = {
                Button(
                    onClick = onToggleRecording,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (recording) p.danger else p.amber,
                        contentColor = if (recording) Color.White else p.onAmber,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(if (recording) TacIcons.StopSquare else TacIcons.RecordDot, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (recording) "기록 종료" else "기록 시작", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KpiTile("저장 지점", "${waypoints.size}", p.amber, "카드를 눌러 상세 보기", Modifier.weight(1f))
                    KpiTile("이동기록", "${tracks.size}", p.cyan, "총 ${points.size}점 로드됨", Modifier.weight(1f))
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onImport, enabled = !busy, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        Icon(TacIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("반입")
                    }
                    OutlinedButton(onClick = onExport, enabled = !busy, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        Icon(TacIcons.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("반출")
                    }
                    Spacer(Modifier.weight(1f))
                    FilterChip(
                        selected = filter != RecordFilter.ALL,
                        onClick = { showFilterSheet = true },
                        label = { Text(filter.label) },
                        leadingIcon = { Icon(TacIcons.Filter, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            }
            item {
                Text(
                    "기록 간격 ${settings.trackIntervalSeconds}초 · 화면을 닫으면 자동 종료 · 목록은 최근 10,000점까지 표시",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.onSurfaceMuted,
                )
            }
            if (busy) {
                items(3) { SkeletonCard(lines = 2) }
            } else {
                if (filter == RecordFilter.ALL || filter == RecordFilter.WAYPOINTS) {
                    item {
                        Text("저장 지점 (${filteredWaypoints.size})", style = MaterialTheme.typography.labelLarge, color = p.amber)
                    }
                    if (filteredWaypoints.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = TacIcons.Pin,
                                title = "아직 저장된 지점이 없어요",
                                description = "지도 중심이나 변환한 좌표를 저장하면 이곳에서 빠르게 조회할 수 있습니다.",
                                actionLabel = "지도로 이동",
                                onAction = onGoMap,
                            )
                        }
                    } else {
                        items(filteredWaypoints, key = { "w${it.id}" }) { w ->
                            Surface(
                                onClick = { onOpenWaypoint(w) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = p.surface,
                                border = BorderStroke(1.dp, p.outlineSubtle),
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(p.amber.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                        Icon(TacIcons.Pin, contentDescription = null, tint = p.amber, modifier = Modifier.size(18.dp))
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(w.name, style = MaterialTheme.typography.titleSmall, color = p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(Coordinates.mgrs(w.point(), settings.mgrsDigits), style = CoordinateTextStyle.copy(fontSize = 13.sp), color = p.onSurface)
                                        Text(Coordinates.format(w.point(), settings.coordinateFormat), style = NumericTextStyle.copy(fontSize = 11.sp), color = p.onSurfaceMuted)
                                    }
                                    Icon(TacIcons.ChevronRight, contentDescription = null, tint = p.onSurfaceMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                if (filter != RecordFilter.WAYPOINTS) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (filter == RecordFilter.INTERRUPTED) "중단된 이동기록 (${filteredTracks.size})" else "이동기록 (${filteredTracks.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = p.cyan,
                        )
                    }
                    if (filteredTracks.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = TacIcons.RecordsTab,
                                title = if (filter == RecordFilter.INTERRUPTED) "중단된 기록이 없어요" else "아직 이동기록이 없어요",
                                description = if (filter == RecordFilter.INTERRUPTED) "모든 이동기록이 정상 종료되었습니다." else "상단의 ‘기록 시작’ 버튼을 누르면 포그라운드에서 경로가 저장됩니다.",
                                actionLabel = if (filter == RecordFilter.INTERRUPTED) "전체 보기" else "이동기록 시작",
                                onAction = { if (filter == RecordFilter.INTERRUPTED) filter = RecordFilter.ALL else onToggleRecording() },
                            )
                        }
                    } else {
                        items(filteredTracks, key = { "t${it.id}" }) { t ->
                            val recorded = points.filter { it.trackId == t.id }
                            val accent = if (t.interrupted) p.danger else p.cyan
                            Surface(
                                onClick = { onOpenTrack(t) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = p.surface,
                                border = BorderStroke(1.dp, if (t.interrupted) p.danger.copy(alpha = 0.45f) else p.outlineSubtle),
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                        Icon(TacIcons.RecordsTab, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(stamp(t.startedAt), style = NumericTextStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = p.onSurface)
                                        Text(
                                            "${recorded.size}개 위치 · " + when {
                                                t.endedAt == null -> "기록 중"
                                                t.interrupted -> "중단됨 — 확인 필요"
                                                else -> "종료 ${stamp(t.endedAt)}"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (t.interrupted) p.danger else p.onSurfaceMuted,
                                        )
                                        if (recorded.any { it.accuracy < 0 }) {
                                            Text("반입 궤적 · 원본 시간·정확도 미보존", style = MaterialTheme.typography.labelSmall, color = p.amber)
                                        }
                                    }
                                    Icon(TacIcons.ChevronRight, contentDescription = null, tint = p.onSurfaceMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showFilterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            containerColor = p.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("목록 필터", style = MaterialTheme.typography.titleMedium, color = p.onSurface)
                Text("보고 싶은 항목만 골라 표시합니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                Spacer(Modifier.height(4.dp))
                RecordFilter.entries.forEach { option ->
                    val selected = filter == option
                    Surface(
                        onClick = { filter = option; showFilterSheet = false },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) p.amber.copy(alpha = 0.14f) else p.surfaceHigh,
                        border = BorderStroke(1.dp, if (selected) p.amber.copy(alpha = 0.6f) else Color.Transparent),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(option.label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) p.amber else p.onSurface)
                            if (selected) Icon(TacIcons.Check, contentDescription = null, tint = p.amber, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    settings: AppSettings,
    update: ((AppSettings) -> AppSettings) -> Unit,
    maps: List<InstalledMap>,
    busy: Boolean,
    onImport: () -> Unit,
    onSelect: (InstalledMap) -> Unit,
    onDelete: (InstalledMap) -> Unit,
    modifier: Modifier,
) {
    val p = TacColors.current
    var licenseMap by remember { mutableStateOf<InstalledMap?>(null) }
    licenseMap?.let { map -> MapLicenseDialog(map) { licenseMap = null } }

    Column(modifier.background(p.background)) {
        StickyScreenHeader(
            title = "설정",
            subtitle = "변경 사항은 기기에 자동 저장됩니다.",
            action = {
                Button(
                    onClick = onImport,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(TacIcons.Plus, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(".tacmap 반입", style = MaterialTheme.typography.labelLarge)
                }
            },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item {
                SectionGroupCard("좌표 · 방위") {
                    SettingChoice("좌표 표시", CoordinateFormat.entries.map { it.label }, settings.coordinateFormat.ordinal) { index ->
                        update { it.copy(coordinateFormat = CoordinateFormat.entries[index]) }
                    }
                    HorizontalDivider(color = p.outlineSubtle)
                    SettingChoice("MGRS 정밀도", listOf("10 km", "1 km", "100 m", "10 m", "1 m"), (settings.mgrsDigits - 1).coerceIn(0, 4)) { index ->
                        update { it.copy(mgrsDigits = index + 1) }
                    }
                    Text("표기 정밀도이며 GPS 정확도가 아닙니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    HorizontalDivider(color = p.outlineSubtle)
                    SettingToggle("6400밀 함께 표시", settings.showMils) { value -> update { it.copy(showMils = value) } }
                    HorizontalDivider(color = p.outlineSubtle)
                    SettingChoice("방위 기준", NorthReference.entries.map { it.label }, settings.northReference.ordinal) { index ->
                        update { it.copy(northReference = NorthReference.entries[index]) }
                    }
                }
            }
            item {
                SectionGroupCard("화면 · 지도") {
                    SettingChoice("화면", ThemeMode.entries.map { it.label }, settings.theme.ordinal) { index ->
                        update { it.copy(theme = ThemeMode.entries[index]) }
                    }
                    HorizontalDivider(color = p.outlineSubtle)
                    SettingToggle("MGRS 격자", settings.showGrid) { value -> update { it.copy(showGrid = value) } }
                    HorizontalDivider(color = p.outlineSubtle)
                    SettingToggle("지도 사용 중 화면 켜짐 유지", settings.keepScreenOn) { value -> update { it.copy(keepScreenOn = value) } }
                }
            }
            item {
                SectionGroupCard("이동기록") {
                    SettingChoice("이동기록 저장 간격", listOf("1초", "5초", "10초", "30초"), listOf(1, 5, 10, 30).indexOf(settings.trackIntervalSeconds)) { index ->
                        update { it.copy(trackIntervalSeconds = listOf(1, 5, 10, 30)[index]) }
                    }
                    Text("앱 화면을 보고 있을 때만 GPS·방향 센서·지도가 동작하며, 홈 이동·화면 꺼짐 시 기록은 저장 후 종료됩니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("오프라인 지도팩", style = MaterialTheme.typography.labelLarge, color = p.amber)
                        Text("전세계 기본 2D(한반도 상세 포함)는 설치 즉시 사용 가능하며 위성·권역 지도는 선택 반입합니다.", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                    }
                    if (maps.isEmpty()) {
                        EmptyStateCard(
                            icon = TacIcons.MapTab,
                            title = "지도팩이 없습니다",
                            description = "PC에서 제작한 .tacmap 파일을 기기로 복사한 뒤 반입하세요.",
                            actionLabel = ".tacmap 반입",
                            onAction = onImport,
                        )
                    } else {
                        // Adaptive card grid: 1 column on phones, 2 on tablets, 3 on wide screens.
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val columns = when {
                                maxWidth >= 900.dp -> 3
                                maxWidth >= 600.dp -> 2
                                else -> 1
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                maps.chunked(columns).forEach { rowMaps ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        rowMaps.forEach { map ->
                                            MapPackCard(
                                                map = map,
                                                active = map.id == settings.activeMap,
                                                busy = busy,
                                                onLicense = { licenseMap = map },
                                                onSelect = { onSelect(map) },
                                                onDelete = { onDelete(map) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(columns - rowMaps.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                if (busy) SkeletonCard(lines = 2)
                            }
                        }
                    }
                }
            }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = p.surface,
                    border = BorderStroke(1.dp, p.outlineSubtle),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Image(
                                painter = painterResource(R.drawable.brand_logo),
                                contentDescription = "Tac_Nav 로고",
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("TAC_NAV 0.2.0", style = MaterialTheme.typography.titleMedium, color = p.onSurface, letterSpacing = 1.sp)
                                Text("현장 검증 전 개발 버전 · 완전 오프라인", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                            }
                        }
                        HorizontalDivider(color = p.outlineSubtle)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "인터넷 권한 없음 · 자동 백업/기기 이전 제외",
                                "화면 캡처·최근 앱 미리보기 보호 (FLAG_SECURE)",
                                "앱 전용 저장소 · GeoJSON 반출 파일은 평문",
                                "WMM2025 자기편각 유효기간: 2029-12-31",
                            ).forEach { line ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(TacIcons.Shield, contentDescription = null, tint = p.olive, modifier = Modifier.size(16.dp))
                                    Text(line, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun MapPackCard(
    map: InstalledMap,
    active: Boolean,
    busy: Boolean,
    onLicense: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = TacColors.current
    val m = map.manifest
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = p.surface,
        border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) p.amber else p.outlineSubtle),
    ) {
        Column {
            MapPackThumbnail(map = map, active = active)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(m.name, style = MaterialTheme.typography.titleSmall, color = p.onSurface)
                Text(
                    "자료 ${m.captured} · ${m.detail}\n${String.format(Locale.US, "%.1f MB", map.totalBytes / 1048576.0)}" +
                        (map.worldBase?.let { " (전세계 베이스 포함)" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = p.onSurfaceMuted,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = onSelect,
                        enabled = !busy && !active,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text(if (active) "사용 중" else "사용") }
                    TextButton(onClick = onLicense) { Text("출처·라이선스") }
                    Spacer(Modifier.weight(1f))
                    if (!map.builtIn) {
                        IconButton(onClick = onDelete, enabled = !busy, modifier = Modifier.semantics { contentDescription = "삭제" }) {
                            Icon(TacIcons.Trash, contentDescription = null, tint = p.danger, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapLicenseDialog(map: InstalledMap, onClose: () -> Unit) {
    val p = TacColors.current
    val m = map.manifest
    AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = { Text("지도 출처·라이선스", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = p.surfaceHigh) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(m.name, fontWeight = FontWeight.Bold, color = p.onSurface)
                        Text(m.source, style = MaterialTheme.typography.bodySmall, color = p.onSurface)
                        Text(m.license, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                        Text("자료 ${m.captured} · 제작 ${m.produced}\n${m.detail} · 확대 ${m.minZoom}~${m.maxZoom} · ${String.format(Locale.US, "%.1f MB", m.tileBytes / 1048576.0)}", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.olive)
                    }
                }
                map.worldBase?.let { w ->
                    Surface(shape = RoundedCornerShape(14.dp), color = p.surfaceHigh) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("배경 전세계 지도: ${w.name}", fontWeight = FontWeight.Bold, color = p.onSurface)
                            Text(w.source, style = MaterialTheme.typography.bodySmall, color = p.onSurface)
                            Text(w.license, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                            Text("자료 ${w.captured} · 제작 ${w.produced}\n${w.detail} · 확대 ${w.minZoom}~${w.maxZoom} · ${String.format(Locale.US, "%.1f MB", w.tileBytes / 1048576.0)}", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.cyan)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}

@Composable
private fun SettingChoice(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val p = TacColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = p.onSurface)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, label ->
                FilterChip(
                    selected = selected == i,
                    onClick = { onSelect(i) },
                    label = { Text(label) },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = p.amber.copy(alpha = 0.2f),
                        selectedLabelColor = p.amber,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SettingToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = TacColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = p.onSurface, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onAmber,
                checkedTrackColor = p.amber,
                uncheckedThumbColor = p.onSurfaceMuted,
                uncheckedTrackColor = p.surfaceHigh,
            ),
        )
    }
}
