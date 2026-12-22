package com.tacnav.ui

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tacnav.*
import java.util.Locale
import kotlin.math.*

fun triggerHaptic(context: Context, strong: Boolean = false) {
    runCatching {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return@runCatching
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(if (strong) 70L else 28L, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(if (strong) 70L else 28L)
        }
    }
}

private fun formatDist(meters: Double) =
    if (meters >= 1000.0) String.format(Locale.US, "%.2f km", meters / 1000.0)
    else String.format(Locale.US, "%.0f m", meters)

// Dynamic Web Mercator scale bar + zoom level pill.
@Composable
fun MapScaleBar(latitude: Double, zoom: Double, modifier: Modifier = Modifier) {
    val p = TacColors.current
    val metersPerDp = 156543.03392 * cos(Math.toRadians(latitude.coerceIn(-80.0, 80.0))) / 2.0.pow(zoom)
    val candidates = listOf(10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10_000, 20_000, 50_000, 100_000, 200_000, 500_000, 1_000_000, 2_000_000, 5_000_000)
    val targetDp = 76.0
    val chosenMeters = candidates.minByOrNull { abs(it / metersPerDp - targetDp) } ?: 1000
    val barDp = (chosenMeters / metersPerDp).coerceIn(36.0, 128.0).toFloat()
    val label = if (chosenMeters >= 1000) "${chosenMeters / 1000} km" else "$chosenMeters m"

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = p.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, p.outlineSubtle.copy(alpha = 0.8f)),
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = NumericTextStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = p.onSurface)
                Canvas(Modifier.width(barDp.dp).height(5.dp)) {
                    val y = size.height - 1.dp.toPx()
                    drawLine(p.olive, Offset(0f, 0f), Offset(0f, y), strokeWidth = 1.6.dp.toPx())
                    drawLine(p.olive, Offset(size.width, 0f), Offset(size.width, y), strokeWidth = 1.6.dp.toPx())
                    drawLine(p.olive, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.8.dp.toPx())
                }
            }
            Box(Modifier.width(1.dp).height(18.dp).background(p.outlineSubtle))
            Text(
                String.format(Locale.US, "z%.1f", zoom),
                style = NumericTextStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium),
                color = p.onSurfaceMuted,
            )
        }
    }
}

@Composable
fun NorthCompassBadge(bearing: Double, onResetNorth: () -> Unit, modifier: Modifier = Modifier) {
    val p = TacColors.current
    Surface(
        onClick = onResetNorth,
        modifier = modifier.size(44.dp),
        shape = CircleShape,
        color = p.surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, p.amber.copy(alpha = 0.6f)),
        shadowElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(26.dp)) {
                rotate((-bearing).toFloat()) {
                    val north = Path().apply {
                        moveTo(size.width / 2f, 2f)
                        lineTo(size.width / 2f - 5.dp.toPx(), size.height / 2f)
                        lineTo(size.width / 2f + 5.dp.toPx(), size.height / 2f)
                        close()
                    }
                    val south = Path().apply {
                        moveTo(size.width / 2f, size.height - 2f)
                        lineTo(size.width / 2f - 5.dp.toPx(), size.height / 2f)
                        lineTo(size.width / 2f + 5.dp.toPx(), size.height / 2f)
                        close()
                    }
                    drawPath(north, p.danger)
                    drawPath(south, p.onSurfaceMuted.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    waypoints: List<Waypoint>,
    places: List<OfflinePlace>,
    onSelect: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = TacColors.current
    val s = S.current
    var query by remember { mutableStateOf("") }
    val results = remember(query, waypoints, places) {
        OfflineSearch.search(query, waypoints, places)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(s.searchTitle, style = MaterialTheme.typography.titleMedium, color = p.onSurface)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(80) },
                placeholder = { Text(s.searchPlaceholder) },
                leadingIcon = { Icon(TacIcons.Search, contentDescription = null, tint = p.amber, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(TacIcons.Close, contentDescription = "지우기", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (query.isBlank()) {
                Text("주요 추천 (오프라인 내장)", style = MaterialTheme.typography.labelSmall, color = p.onSurfaceMuted)
                val quick = places.filter { it.nameKo in listOf("서울", "부산", "제주", "독도", "평양", "도쿄", "런던", "뉴욕") }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(quick) { pl ->
                        SearchRow(title = pl.nameKo, subtitle = "${pl.nameEn} · ${pl.region}", accent = p.cyan) {
                            onSelect(SearchHit.Place(pl))
                        }
                    }
                }
            } else if (results.isEmpty()) {
                EmptyStateCard(
                    icon = TacIcons.Search,
                    title = "일치하는 결과가 없어요",
                    description = "도시/산 이름, 저장 지점명, 또는 완전한 MGRS·위경도(예: 37.56, 126.97)를 입력하세요.",
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results) { hit ->
                        val accent = when (hit) {
                            is SearchHit.Coord -> p.olive
                            is SearchHit.Saved -> p.amber
                            is SearchHit.Place -> p.cyan
                        }
                        SearchRow(title = hit.title, subtitle = hit.subtitle, accent = accent) { onSelect(hit) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SearchRow(title: String, subtitle: String, accent: Color, onClick: () -> Unit) {
    val p = TacColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = p.surfaceHigh,
        border = BorderStroke(1.dp, p.outlineSubtle),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(TacIcons.ChevronRight, contentDescription = null, tint = p.onSurfaceMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayerSwitcherSheet(
    maps: List<InstalledMap>,
    settings: AppSettings,
    demHeader: DemHeader?,
    onSelectMap: (InstalledMap) -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onImportDem: () -> Unit,
    onClearDem: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = TacColors.current
    val s = S.current
    val activeMap = maps.firstOrNull { it.id == settings.activeMap }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(s.layerTitle, style = MaterialTheme.typography.titleMedium, color = p.onSurface)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                maps.forEach { map ->
                    val active = map.id == settings.activeMap
                    Surface(
                        onClick = { onSelectMap(map) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) p.amber.copy(alpha = 0.14f) else p.surfaceHigh,
                        border = BorderStroke(1.dp, if (active) p.amber else p.outlineSubtle),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(map.manifest.name, style = MaterialTheme.typography.titleSmall, color = if (active) p.amber else p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("z${map.manifest.minZoom}~${map.manifest.maxZoom} · ${map.manifest.detail}", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                            }
                            if (active) Icon(TacIcons.Check, contentDescription = null, tint = p.amber, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (activeMap?.isRaster == true) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("위성영상 투명도", style = MaterialTheme.typography.labelMedium, color = p.onSurface)
                        Text("${(settings.overlayOpacity * 100).roundToInt()}%", style = NumericTextStyle.copy(fontSize = 12.sp), color = p.amber)
                    }
                    Slider(
                        value = settings.overlayOpacity,
                        onValueChange = { value -> onUpdateSettings { it.copy(overlayOpacity = value) } },
                        valueRange = 0.2f..1.0f,
                    )
                    SheetToggle("위성 위 도로·지명 오버레이", settings.showVectorOverlay) { v ->
                        onUpdateSettings { it.copy(showVectorOverlay = v) }
                    }
                }
            }
            HorizontalDivider(color = p.outlineSubtle)
            Text(s.mapLanguage, style = MaterialTheme.typography.labelMedium, color = p.onSurfaceMuted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MapLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = settings.mapLanguage == lang,
                        onClick = { onUpdateSettings { it.copy(mapLanguage = lang) } },
                        label = { Text(lang.label) },
                        shape = RoundedCornerShape(10.dp),
                    )
                }
            }
            HorizontalDivider(color = p.outlineSubtle)
            SheetToggle(s.mgrsGrid, settings.showGrid) { v -> onUpdateSettings { it.copy(showGrid = v) } }
            SheetToggle(s.allowRotation, settings.allowMapRotation) { v -> onUpdateSettings { it.copy(allowMapRotation = v) } }
            SheetToggle(s.ecoMode, settings.ecoMode) { v -> onUpdateSettings { it.copy(ecoMode = v) } }
            HorizontalDivider(color = p.outlineSubtle)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("로컬 고도(DEM) 팩", style = MaterialTheme.typography.labelLarge, color = p.onSurface)
                    Text(
                        demHeader?.let { "적용됨 (${it.cols}×${it.rows}) · 해발고도/가시선 활성" } ?: "미설치 (.tacdem 파일 반입 시 단면도/LOS 활성)",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.onSurfaceMuted,
                    )
                }
                if (demHeader != null) {
                    TextButton(onClick = onClearDem) { Text("제거", color = p.danger) }
                } else {
                    FilledTonalButton(onClick = onImportDem, shape = RoundedCornerShape(10.dp)) { Text("반입") }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun SheetToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = TacColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = p.onSurface)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = p.onAmber, checkedTrackColor = p.amber),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LongPressSheet(
    point: GeoPoint,
    settings: AppSettings,
    resolvedNorth: ResolvedNorth,
    fix: PositionFix?,
    elevationMeters: Double?,
    onCopy: (String, String) -> Unit,
    onCycleFormat: () -> Unit,
    onSave: () -> Unit,
    onAddRoute: () -> Unit,
    onStartMeasure: () -> Unit,
    onOpenLos: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = TacColors.current
    val s = S.current
    val mgrs = Coordinates.mgrs(point, settings.mgrsDigits)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(s.quickMenuTitle, style = MaterialTheme.typography.titleMedium, color = p.onSurface)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = p.surfaceHigh,
                border = BorderStroke(1.dp, p.outlineSubtle),
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onCopy("선택 MGRS", mgrs) }.padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(mgrs, style = CoordinateTextStyle.copy(fontSize = 18.sp), color = p.onSurface)
                        Icon(TacIcons.Copy, contentDescription = "MGRS 복사", tint = p.amber, modifier = Modifier.size(18.dp))
                    }
                    Wgs84Row(point = point, format = settings.coordinateFormat, onCopy = onCopy, onCycleFormat = onCycleFormat)
                    elevationMeters?.let {
                        Text("해발고도 ${it.roundToInt()} m (DEM)", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.olive)
                    }
                }
            }
            if (fix != null) {
                val rb = Coordinates.range(fix.point, point)
                val brg = Coordinates.bearing(rb.trueDegrees, resolvedNorth.reference, resolvedNorth.declinationDeg, resolvedNorth.convergenceDeg ?: Coordinates.convergence(fix.point))
                Surface(shape = RoundedCornerShape(10.dp), color = p.cyan.copy(alpha = 0.12f)) {
                    Text(
                        "${if (fix.isLive()) "현위치" else "저장 위치"}에서 ${formatDist(rb.meters)} · ${Coordinates.bearingText(brg, settings.showMils)} ${resolvedNorth.reference.label}",
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        style = NumericTextStyle.copy(fontSize = 12.sp),
                        color = p.cyan,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onSave, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(TacIcons.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.saveWaypoint)
                }
                OutlinedButton(onClick = onAddRoute, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(TacIcons.Plus, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.addRoutePoint)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onStartMeasure, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(TacIcons.Measure, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.measureTool)
                }
                OutlinedButton(onClick = onOpenLos, enabled = fix != null, modifier = Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(TacIcons.Mountain, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.elevationLos)
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

// Bearing Finder HUD: large tactical dial pointing toward a target waypoint with alignment haptic feedback.
@Composable
fun BearingFinderModal(
    targetName: String,
    targetPoint: GeoPoint,
    fix: PositionFix?,
    trueHeading: Double?,
    resolvedNorth: ResolvedNorth,
    settings: AppSettings,
    onDismiss: () -> Unit,
) {
    val p = TacColors.current
    val context = LocalContext.current
    val rb = fix?.let { Coordinates.range(it.point, targetPoint) }
    val displayBearing = if (rb != null) {
        Coordinates.bearing(rb.trueDegrees, resolvedNorth.reference, resolvedNorth.declinationDeg, resolvedNorth.convergenceDeg ?: 0.0)
    } else null
    val delta = if (rb != null && trueHeading != null) {
        ((rb.trueDegrees - trueHeading + 540.0) % 360.0) - 180.0
    } else null
    val aligned = delta != null && abs(delta) <= 5.0
    var lastAligned by remember { mutableStateOf(false) }
    LaunchedEffect(aligned) {
        if (aligned && !lastAligned) triggerHaptic(context, strong = false)
        lastAligned = aligned
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = { Text("방위 파인더 · $targetName", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension * 0.44f
                        val ringColor = if (aligned) p.cyan else p.outlineSubtle
                        drawCircle(ringColor, radius = r, style = Stroke(if (aligned) 4.dp.toPx() else 2.dp.toPx()))
                        drawCircle(p.surfaceHigh, radius = r - 12.dp.toPx(), style = Stroke(1.dp.toPx()))
                        for (deg in 0 until 360 step 30) {
                            rotate(deg.toFloat()) {
                                val major = deg % 90 == 0
                                drawLine(
                                    if (major) p.amber else p.onSurfaceMuted.copy(alpha = 0.45f),
                                    Offset(center.x, center.y - r),
                                    Offset(center.x, center.y - r + (if (major) 12.dp.toPx() else 6.dp.toPx())),
                                    strokeWidth = if (major) 2.5.dp.toPx() else 1.2.dp.toPx(),
                                )
                            }
                        }
                        if (delta != null) {
                            rotate(delta.toFloat()) {
                                val arrow = Path().apply {
                                    moveTo(center.x, center.y - r + 18.dp.toPx())
                                    lineTo(center.x - 14.dp.toPx(), center.y + 10.dp.toPx())
                                    lineTo(center.x, center.y)
                                    lineTo(center.x + 14.dp.toPx(), center.y + 10.dp.toPx())
                                    close()
                                }
                                drawPath(arrow, if (aligned) p.cyan else p.amber)
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            rb?.let { formatDist(it.meters) } ?: "GPS 대기",
                            style = CoordinateTextStyle.copy(fontSize = 20.sp),
                            color = if (aligned) p.cyan else p.onSurface,
                        )
                        Text(
                            when {
                                delta == null -> "방향 보정 대기"
                                aligned -> "정렬 완료 (±5°)"
                                delta > 0 -> String.format(Locale.US, "우측 %.0f° 회전", delta)
                                else -> String.format(Locale.US, "좌측 %.0f° 회전", -delta)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (aligned) p.cyan else p.amber,
                        )
                    }
                }
                Text(
                    "목표 방위: ${Coordinates.bearingText(displayBearing, settings.showMils)} (${resolvedNorth.reference.label})",
                    style = NumericTextStyle.copy(fontSize = 12.sp),
                    color = p.onSurfaceMuted,
                )
                resolvedNorth.gmSummary?.let {
                    Text(
                        (resolvedNorth.utmZone?.let { z -> "$z · " } ?: "") + resolvedNorth.correctionLine,
                        style = NumericTextStyle.copy(fontSize = 11.sp),
                        color = p.olive,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
fun ElevationProfileModal(
    from: GeoPoint,
    to: GeoPoint,
    analysis: LosAnalysis,
    demInstalled: Boolean,
    onImportDem: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = TacColors.current
    val dist = Coordinates.range(from, to).meters
    val valid = analysis.samples.filter { it.elevationMeters != null }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = p.surface,
        title = { Text("고도 단면 · 가시선(LOS)", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("직선 거리 ${formatDist(dist)} · 관측/목표 높이 2 m 가정", style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted)
                if (!demInstalled || valid.size < 2) {
                    EmptyStateCard(
                        icon = TacIcons.Mountain,
                        title = if (!demInstalled) "로컬 DEM(.tacdem) 미설치" else "선택 구간 고도 데이터 부족",
                        description = "오프라인 지형 고도 팩(.tacdem)을 반입하면 실제 해발고도 단면도와 지구 곡률 보정 가시선 차폐 여부를 분석합니다.",
                        actionLabel = "DEM 팩 반입",
                        onAction = onImportDem,
                    )
                } else {
                    val minE = valid.minOf { it.elevationMeters!! }
                    val maxE = valid.maxOf { it.elevationMeters!! }
                    val span = max(10.0, maxE - minE)
                    Surface(shape = RoundedCornerShape(14.dp), color = p.surfaceHigh, border = BorderStroke(1.dp, p.outlineSubtle)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                                val fill = Path()
                                val line = Path()
                                val maxD = max(1.0, valid.last().distanceMeters)
                                valid.forEachIndexed { idx, s ->
                                    val x = (s.distanceMeters / maxD * size.width).toFloat()
                                    val y = (size.height - ((s.elevationMeters!! - minE) / span * (size.height - 16f)) - 8f).toFloat()
                                    if (idx == 0) {
                                        fill.moveTo(x, size.height); fill.lineTo(x, y); line.moveTo(x, y)
                                    } else {
                                        fill.lineTo(x, y); line.lineTo(x, y)
                                    }
                                }
                                fill.lineTo(size.width, size.height); fill.close()
                                drawPath(fill, p.olive.copy(alpha = 0.25f))
                                drawPath(line, p.olive, style = Stroke(2.dp.toPx()))
                                val y0 = (size.height - (((valid.first().elevationMeters!! + 2.0) - minE) / span * (size.height - 16f)) - 8f).toFloat()
                                val y1 = (size.height - (((valid.last().elevationMeters!! + 2.0) - minE) / span * (size.height - 16f)) - 8f).toFloat()
                                drawLine(if (analysis.clear) p.cyan else p.danger, Offset(0f, y0), Offset(size.width, y1), strokeWidth = 1.8.dp.toPx())
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("최저 ${minE.roundToInt()} m", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.onSurfaceMuted)
                                Text("최고 ${maxE.roundToInt()} m", style = NumericTextStyle.copy(fontSize = 11.sp), color = p.onSurfaceMuted)
                            }
                        }
                    }
                    Surface(shape = RoundedCornerShape(10.dp), color = (if (analysis.clear) p.cyan else p.danger).copy(alpha = 0.14f)) {
                        Text(
                            if (analysis.clear) "가시선 확보됨 (최소 여유 ${analysis.minClearanceMeters?.roundToInt() ?: 0} m)"
                            else "지형 차폐됨 (최소 여유 ${analysis.minClearanceMeters?.roundToInt() ?: 0} m)",
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (analysis.clear) p.cyan else p.danger,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
fun TrackSparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    val p = TacColors.current
    Canvas(modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(10.dp)).background(p.surfaceHigh).padding(6.dp)) {
        if (values.size < 2) return@Canvas
        val minV = values.minOrNull() ?: 0f
        val maxV = values.maxOrNull() ?: 1f
        val span = max(0.5f, maxV - minV)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx.toFloat() / (values.size - 1) * size.width
            val y = size.height - ((v - minV) / span * size.height)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}
