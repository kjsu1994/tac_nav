package com.tacnav.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tacnav.InstalledMap
import com.tacnav.R

@Composable
fun StickyScreenHeader(
    title: String,
    subtitle: String,
    showLogo: Boolean = true,
    action: @Composable RowScope.() -> Unit = {},
) {
    val p = TacColors.current
    Surface(color = p.surface, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showLogo) {
                    Image(
                        painter = painterResource(R.drawable.brand_logo),
                        contentDescription = null,
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = action)
            }
            HorizontalDivider(thickness = 1.dp, color = p.outlineSubtle)
        }
    }
}

@Composable
fun TacToastHost(message: String?, modifier: Modifier = Modifier) {
    val p = TacColors.current
    AnimatedContent(
        targetState = message,
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp),
        transitionSpec = {
            (slideInVertically { it / 2 } + fadeIn(tween(180))) togetherWith
                (slideOutVertically { it / 2 } + fadeOut(tween(150)))
        },
        label = "tac-toast",
    ) { text ->
        if (text == null) {
            Box(Modifier.height(0.dp))
        } else {
            val isError = listOf("실패", "불가", "오류", "초과", "잘못", "없습니다", "필요합니다", "못했습니다").any { it in text }
            val isWarn = listOf("대기", "보정", "켜세요", "허용", "최대", "먼저").any { it in text }
            val accent = when {
                isError -> p.danger
                isWarn -> p.amber
                else -> p.olive
            }
            val icon = when {
                isError || isWarn -> TacIcons.Warning
                else -> TacIcons.Check
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = p.surfaceHigh.copy(alpha = 0.98f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    shadowElevation = 8.dp,
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                        }
                        Text(text, style = MaterialTheme.typography.bodySmall, color = p.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 2) {
    val p = TacColors.current
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 600f,
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer-x",
    )
    val brush = Brush.linearGradient(
        colors = listOf(p.surfaceHigh, p.outlineSubtle.copy(alpha = 0.7f), p.surfaceHigh),
        start = Offset(shift - 200f, 0f),
        end = Offset(shift + 200f, 120f),
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = p.surface,
        border = BorderStroke(1.dp, p.outlineSubtle),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxWidth(0.45f).height(16.dp).clip(RoundedCornerShape(6.dp)).background(brush))
            repeat(lines) { index ->
                Box(
                    Modifier
                        .fillMaxWidth(if (index == lines - 1) 0.65f else 0.92f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(brush),
                )
            }
        }
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = TacColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = p.surface,
        border = BorderStroke(1.dp, p.outlineSubtle),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(p.surfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = p.amber, modifier = Modifier.size(24.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmall, color = p.onSurface, textAlign = TextAlign.Center)
            Text(description, style = MaterialTheme.typography.bodySmall, color = p.onSurfaceMuted, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(onClick = onAction, shape = RoundedCornerShape(12.dp)) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun KpiTile(
    label: String,
    value: String,
    accent: Color,
    caption: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = TacColors.current
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = p.surface,
        border = BorderStroke(1.dp, p.outlineSubtle),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                Text(label, style = MaterialTheme.typography.labelMedium, color = p.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, style = NumericTextStyle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (caption != null) {
                Text(caption, style = MaterialTheme.typography.labelSmall, color = p.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SectionGroupCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = TacColors.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = p.amber,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = p.surface,
            border = BorderStroke(1.dp, p.outlineSubtle),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

// Lightweight vector preview thumbnail for each map pack (no bitmaps or network needed).
@Composable
fun MapPackThumbnail(map: InstalledMap, active: Boolean, modifier: Modifier = Modifier) {
    val p = TacColors.current
    val isRaster = map.manifest.kind != "protomaps-v4"
    val bgTop = when {
        isRaster -> Color(0xFF1A2923)
        map.builtIn -> Color(0xFF142731)
        else -> Color(0xFF1D2821)
    }
    val bgBottom = when {
        isRaster -> Color(0xFF283B2A)
        map.builtIn -> Color(0xFF20332C)
        else -> Color(0xFF263128)
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(Brush.linearGradient(listOf(bgTop, bgBottom))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val grid = Color.White.copy(alpha = 0.08f)
            val step = 22.dp.toPx()
            var x = step
            while (x < size.width) {
                drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                y += step
            }
            val cx = size.width * 0.72f
            val cy = size.height * 0.5f
            val accent = if (isRaster) p.olive else if (map.builtIn) p.cyan else p.amber
            if (map.builtIn) {
                drawCircle(accent.copy(alpha = 0.25f), radius = 34.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.5.dp.toPx()))
                drawCircle(accent.copy(alpha = 0.16f), radius = 22.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                drawLine(accent.copy(alpha = 0.22f), Offset(cx - 34.dp.toPx(), cy), Offset(cx + 34.dp.toPx(), cy), 1.dp.toPx())
                drawCircle(p.amber, radius = 4.dp.toPx(), center = Offset(cx + 6.dp.toPx(), cy - 4.dp.toPx()))
            } else {
                drawCircle(accent.copy(alpha = 0.22f), radius = 30.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.5.dp.toPx()))
                drawLine(accent.copy(alpha = 0.35f), Offset(cx - 42.dp.toPx(), cy + 16.dp.toPx()), Offset(cx + 42.dp.toPx(), cy - 18.dp.toPx()), 2.dp.toPx())
            }
        }
        Row(
            Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (active) p.amber else Color.Black.copy(alpha = 0.45f),
            ) {
                Text(
                    when {
                        active -> "사용 중"
                        map.builtIn -> "기본 내장"
                        isRaster -> "위성영상"
                        else -> "벡터 지도"
                    },
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) p.onAmber else Color(0xFFECEEE0),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.45f),
            ) {
                Text(
                    "z${map.manifest.minZoom}~${map.manifest.maxZoom}",
                    Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    style = NumericTextStyle.copy(fontSize = 11.sp),
                    color = Color(0xFFECEEE0),
                )
            }
        }
    }
}
