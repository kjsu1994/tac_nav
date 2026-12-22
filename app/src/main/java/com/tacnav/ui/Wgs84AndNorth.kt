package com.tacnav.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tacnav.*

// Compact pill summarizing active north reference (auto/manual), UTM zone, and correction values.
@Composable
fun NorthCorrectionCard(resolved: ResolvedNorth, modifier: Modifier = Modifier) {
    val p = TacColors.current
    val accent = when (resolved.reference) {
        NorthReference.TRUE -> p.olive
        NorthReference.GRID -> p.cyan
        NorthReference.MAGNETIC -> p.amber
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = p.surfaceHigh.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                    Text(
                        (if (resolved.isAuto) "자동 · " else "") + resolved.reference.label + (resolved.utmZone?.let { " ($it)" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                }
                Text(resolved.reason, style = MaterialTheme.typography.labelSmall, color = p.onSurfaceMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                resolved.correctionLine,
                style = NumericTextStyle.copy(fontSize = 11.5.sp),
                color = p.onSurface,
            )
            resolved.conversionHint?.let { hint ->
                Text(hint, style = NumericTextStyle.copy(fontSize = 11.sp), color = p.onSurfaceMuted)
            }
        }
    }
}

// Inline compact badge for Map HUD / Coordinate bottom sheet.
@Composable
fun Wgs84Row(
    point: GeoPoint,
    format: CoordinateFormat,
    onCopy: (String, String) -> Unit,
    onCycleFormat: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = TacColors.current
    val formatted = Coordinates.format(point, format)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCopy("WGS84 좌표", formatted) }
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(5.dp),
                color = p.cyan.copy(alpha = 0.16f),
                modifier = if (onCycleFormat != null) Modifier.clip(RoundedCornerShape(5.dp)).clickable(onClick = onCycleFormat) else Modifier,
            ) {
                Text(
                    "WGS84 · ${format.label}",
                    Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = p.cyan,
                    maxLines = 1,
                )
            }
            Text(
                formatted,
                style = NumericTextStyle.copy(fontSize = 12.sp),
                color = p.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(TacIcons.Copy, contentDescription = "WGS84 복사", tint = p.onSurfaceMuted, modifier = Modifier.size(14.dp))
    }
}

// All-3-formats WGS84 card (EPSG:4326) with individual 1-tap copy on the Coordinate screen.
@Composable
fun Wgs84MultiFormatCard(
    title: String,
    point: GeoPoint,
    onCopy: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = TacColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = p.surface,
        border = BorderStroke(1.dp, p.outlineSubtle),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = p.cyan)
                Surface(shape = RoundedCornerShape(6.dp), color = p.cyan.copy(alpha = 0.14f)) {
                    Text("EPSG:4326", Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = NumericTextStyle.copy(fontSize = 10.sp), color = p.cyan)
                }
            }
            CoordinateFormat.entries.forEach { fmt ->
                val text = Coordinates.format(point, fmt)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.surfaceHigh.copy(alpha = 0.65f))
                        .clickable { onCopy("WGS84 ${fmt.label}", text) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(fmt.label, style = MaterialTheme.typography.labelSmall, color = p.onSurfaceMuted)
                        Text(text, style = NumericTextStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = p.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(TacIcons.Copy, contentDescription = "${fmt.label} 복사", tint = p.cyan, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
