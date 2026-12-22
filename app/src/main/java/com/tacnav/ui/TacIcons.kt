package com.tacnav.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply(block)
        .build()

private fun ImageVector.Builder.stroke(width: Float = 1.8f, block: PathBuilder.() -> Unit) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero,
        pathBuilder = block,
    )
}

private fun ImageVector.Builder.filled(block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Black), pathBuilder = block)
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx + r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
    close()
}

// Consistent 24dp tactical stroke icon set replacing inconsistent Unicode symbols.
object TacIcons {
    val MapTab = strokeIcon("MapTab") {
        stroke {
            moveTo(9f, 4f); lineTo(3.5f, 6.2f); lineTo(3.5f, 20f); lineTo(9f, 17.8f); lineTo(15f, 20f); lineTo(20.5f, 17.8f); lineTo(20.5f, 4f); lineTo(15f, 6.2f); close()
            moveTo(9f, 4f); lineTo(9f, 17.8f)
            moveTo(15f, 6.2f); lineTo(15f, 20f)
        }
    }
    val CoordTab = strokeIcon("CoordTab") {
        stroke {
            circle(12f, 12f, 7f)
            moveTo(12f, 2.5f); lineTo(12f, 6f)
            moveTo(12f, 18f); lineTo(12f, 21.5f)
            moveTo(2.5f, 12f); lineTo(6f, 12f)
            moveTo(18f, 12f); lineTo(21.5f, 12f)
        }
        filled { circle(12f, 12f, 1.5f) }
    }
    val RecordsTab = strokeIcon("RecordsTab") {
        stroke {
            circle(6f, 18f, 2.2f)
            circle(18f, 6f, 2.2f)
            moveTo(8.2f, 18f); lineTo(12f, 18f); curveTo(14.8f, 18f, 14.8f, 13f, 12f, 12f)
            curveTo(9.2f, 11f, 9.2f, 6f, 12f, 6f); lineTo(15.8f, 6f)
        }
    }
    val SettingsTab = strokeIcon("SettingsTab") {
        stroke {
            circle(12f, 12f, 3.2f)
            moveTo(12f, 2.8f); lineTo(12f, 5.2f)
            moveTo(12f, 18.8f); lineTo(12f, 21.2f)
            moveTo(2.8f, 12f); lineTo(5.2f, 12f)
            moveTo(18.8f, 12f); lineTo(21.2f, 12f)
            moveTo(5.5f, 5.5f); lineTo(7.2f, 7.2f)
            moveTo(16.8f, 16.8f); lineTo(18.5f, 18.5f)
            moveTo(18.5f, 5.5f); lineTo(16.8f, 7.2f)
            moveTo(7.2f, 16.8f); lineTo(5.5f, 18.5f)
            circle(12f, 12f, 6.8f)
        }
    }
    val Locate = strokeIcon("Locate") {
        stroke {
            circle(12f, 12f, 6.5f)
            moveTo(12f, 2.5f); lineTo(12f, 5.5f)
            moveTo(12f, 18.5f); lineTo(12f, 21.5f)
            moveTo(2.5f, 12f); lineTo(5.5f, 12f)
            moveTo(18.5f, 12f); lineTo(21.5f, 12f)
        }
        filled { circle(12f, 12f, 2.3f) }
    }
    val Heading = strokeIcon("Heading") {
        stroke {
            moveTo(12f, 3.5f); lineTo(19f, 19.5f); lineTo(12f, 15.8f); lineTo(5f, 19.5f); close()
        }
    }
    val Info = strokeIcon("Info") {
        stroke {
            circle(12f, 12f, 9f)
            moveTo(12f, 11f); lineTo(12f, 16.5f)
        }
        filled { circle(12f, 7.6f, 1.1f) }
    }
    val Satellite = strokeIcon("Satellite") {
        stroke {
            moveTo(4f, 16f); curveTo(4f, 10f, 10f, 4f, 16f, 4f)
            moveTo(7.5f, 16f); curveTo(7.5f, 12f, 12f, 7.5f, 16f, 7.5f)
            moveTo(11f, 16f); curveTo(11f, 13.8f, 13.8f, 11f, 16f, 11f)
        }
        filled { circle(5.5f, 18.5f, 1.6f) }
    }
    val Pin = strokeIcon("Pin") {
        stroke {
            moveTo(12f, 21f)
            curveTo(12f, 21f, 18.5f, 14.8f, 18.5f, 10f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, 5.5f, 10f)
            curveTo(5.5f, 14.8f, 12f, 21f, 12f, 21f)
            close()
            circle(12f, 10f, 2.3f)
        }
    }
    val Plus = strokeIcon("Plus") {
        stroke {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(5f, 12f); lineTo(19f, 12f)
        }
    }
    val Close = strokeIcon("Close") {
        stroke {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }
    val Copy = strokeIcon("Copy") {
        stroke {
            moveTo(9f, 9f); lineTo(18.5f, 9f); lineTo(18.5f, 19.5f); lineTo(9f, 19.5f); close()
            moveTo(15f, 9f); lineTo(15f, 5.5f); lineTo(5.5f, 5.5f); lineTo(5.5f, 16f); lineTo(9f, 16f)
        }
    }
    val Check = strokeIcon("Check") {
        stroke(2.2f) {
            moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7f)
        }
    }
    val Warning = strokeIcon("Warning") {
        stroke {
            moveTo(12f, 3.8f); lineTo(20.5f, 19.2f); lineTo(3.5f, 19.2f); close()
            moveTo(12f, 9.5f); lineTo(12f, 13.8f)
        }
        filled { circle(12f, 16.5f, 1f) }
    }
    val Filter = strokeIcon("Filter") {
        stroke {
            moveTo(4f, 6.5f); lineTo(20f, 6.5f)
            moveTo(7f, 12f); lineTo(17f, 12f)
            moveTo(10f, 17.5f); lineTo(14f, 17.5f)
        }
    }
    val Upload = strokeIcon("Upload") {
        stroke {
            moveTo(12f, 15.5f); lineTo(12f, 4.5f)
            moveTo(7.5f, 9f); lineTo(12f, 4.5f); lineTo(16.5f, 9f)
            moveTo(5f, 19.5f); lineTo(19f, 19.5f)
        }
    }
    val Download = strokeIcon("Download") {
        stroke {
            moveTo(12f, 4.5f); lineTo(12f, 15.5f)
            moveTo(7.5f, 11f); lineTo(12f, 15.5f); lineTo(16.5f, 11f)
            moveTo(5f, 19.5f); lineTo(19f, 19.5f)
        }
    }
    val Trash = strokeIcon("Trash") {
        stroke {
            moveTo(4.5f, 7f); lineTo(19.5f, 7f)
            moveTo(9f, 7f); lineTo(9.6f, 4.5f); lineTo(14.4f, 4.5f); lineTo(15f, 7f)
            moveTo(6.5f, 7f); lineTo(7.4f, 19.5f); lineTo(16.6f, 19.5f); lineTo(17.5f, 7f)
        }
    }
    val Edit = strokeIcon("Edit") {
        stroke {
            moveTo(4.5f, 19.5f); lineTo(5.8f, 14.8f); lineTo(16.2f, 4.4f); lineTo(19.6f, 7.8f); lineTo(9.2f, 18.2f); close()
            moveTo(14.2f, 6.4f); lineTo(17.6f, 9.8f)
        }
    }
    val Shield = strokeIcon("Shield") {
        stroke {
            moveTo(12f, 3.2f); lineTo(19f, 6.2f); lineTo(19f, 11.8f)
            curveTo(19f, 16.4f, 15.8f, 19.6f, 12f, 21f)
            curveTo(8.2f, 19.6f, 5f, 16.4f, 5f, 11.8f)
            lineTo(5f, 6.2f); close()
            moveTo(9f, 12f); lineTo(11.1f, 14.1f); lineTo(15.2f, 10f)
        }
    }
    val ChevronRight = strokeIcon("ChevronRight") {
        stroke {
            moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f)
        }
    }
    val RecordDot = strokeIcon("RecordDot") {
        stroke { circle(12f, 12f, 8f) }
        filled { circle(12f, 12f, 3.8f) }
    }
    val StopSquare = strokeIcon("StopSquare") {
        filled {
            moveTo(7f, 7f); lineTo(17f, 7f); lineTo(17f, 17f); lineTo(7f, 17f); close()
        }
    }
    val Layers = strokeIcon("Layers") {
        stroke {
            moveTo(12f, 4f); lineTo(20.5f, 8.5f); lineTo(12f, 13f); lineTo(3.5f, 8.5f); close()
            moveTo(3.5f, 12.5f); lineTo(12f, 17f); lineTo(20.5f, 12.5f)
            moveTo(3.5f, 16.5f); lineTo(12f, 21f); lineTo(20.5f, 16.5f)
        }
    }
    val Search = strokeIcon("Search") {
        stroke {
            circle(11f, 11f, 6.5f)
            moveTo(16f, 16f); lineTo(20.5f, 20.5f)
        }
    }
    val Measure = strokeIcon("Measure") {
        stroke {
            moveTo(3.5f, 16.5f); lineTo(16.5f, 3.5f); lineTo(20.5f, 7.5f); lineTo(7.5f, 20.5f); close()
            moveTo(9f, 11f); lineTo(11f, 13f)
            moveTo(12f, 8f); lineTo(13.8f, 9.8f)
            moveTo(6f, 14f); lineTo(7.8f, 15.8f)
        }
    }
    val Lock = strokeIcon("Lock") {
        stroke {
            moveTo(6f, 11f); lineTo(18f, 11f); lineTo(18f, 20f); lineTo(6f, 20f); close()
            moveTo(8.5f, 11f); lineTo(8.5f, 8f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.5f, 8f)
            lineTo(15.5f, 11f)
        }
        filled { circle(12f, 15.5f, 1.4f) }
    }
    val Unlock = strokeIcon("Unlock") {
        stroke {
            moveTo(6f, 11f); lineTo(18f, 11f); lineTo(18f, 20f); lineTo(6f, 20f); close()
            moveTo(8.5f, 11f); lineTo(8.5f, 8f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15f, 6.5f)
        }
        filled { circle(12f, 15.5f, 1.4f) }
    }
    val Home = strokeIcon("Home") {
        stroke {
            moveTo(4f, 11f); lineTo(12f, 4f); lineTo(20f, 11f)
            moveTo(6.5f, 9.5f); lineTo(6.5f, 20f); lineTo(17.5f, 20f); lineTo(17.5f, 9.5f)
            moveTo(10f, 20f); lineTo(10f, 14.5f); lineTo(14f, 14.5f); lineTo(14f, 20f)
        }
    }
    val Mountain = strokeIcon("Mountain") {
        stroke {
            moveTo(2.5f, 19f); lineTo(9.5f, 6f); lineTo(14f, 13.5f); lineTo(16.8f, 9.5f); lineTo(21.5f, 19f); close()
        }
    }
    val Undo = strokeIcon("Undo") {
        stroke {
            moveTo(8f, 7f); lineTo(4f, 11f); lineTo(8f, 15f)
            moveTo(4.5f, 11f); lineTo(14.5f, 11f)
            arcTo(4.5f, 4.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19f, 15.5f)
            lineTo(19f, 17f)
        }
    }
    val Eye = strokeIcon("Eye") {
        stroke {
            moveTo(2.5f, 12f)
            curveTo(5.5f, 6.5f, 9f, 5f, 12f, 5f)
            curveTo(15f, 5f, 18.5f, 6.5f, 21.5f, 12f)
            curveTo(18.5f, 17.5f, 15f, 19f, 12f, 19f)
            curveTo(9f, 19f, 5.5f, 17.5f, 2.5f, 12f)
            close()
            circle(12f, 12f, 2.8f)
        }
    }
    val CompassDial = strokeIcon("CompassDial") {
        stroke {
            circle(12f, 12f, 9f)
            moveTo(15.5f, 8.5f); lineTo(13.2f, 13.2f); lineTo(8.5f, 15.5f); lineTo(10.8f, 10.8f); close()
        }
    }
    val Eco = strokeIcon("Eco") {
        stroke {
            moveTo(19f, 5f)
            curveTo(10f, 5f, 5f, 10f, 5f, 19f)
            curveTo(14f, 19f, 19f, 14f, 19f, 5f)
            close()
            moveTo(5f, 19f); lineTo(13f, 11f)
        }
    }
}

// Precision tactical reticle replacing raw Unicode "＋" at map center.
@Composable
fun MapReticle(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(44.dp)) {
        val c = center
        val r = size.minDimension * 0.28f
        val gap = 4.dp.toPx()
        val outer = size.minDimension * 0.48f
        val stroke = 1.8.dp.toPx()
        // Subtle dark halo for readability over bright satellite imagery
        val halo = Color.Black.copy(alpha = 0.45f)
        drawCircle(color = halo, radius = r, center = c, style = Stroke(stroke + 2.dp.toPx()))
        drawCircle(color = color, radius = r, center = c, style = Stroke(stroke))
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
            val start = Offset(c.x + dx * (r - gap * 0.4f), c.y + dy * (r - gap * 0.4f))
            val end = Offset(c.x + dx * outer, c.y + dy * outer)
            drawLine(halo, start, end, strokeWidth = stroke + 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(color, start, end, strokeWidth = stroke, cap = StrokeCap.Round)
        }
        drawCircle(halo, radius = 3.dp.toPx(), center = c)
        drawCircle(color, radius = 2.dp.toPx(), center = c)
    }
}
