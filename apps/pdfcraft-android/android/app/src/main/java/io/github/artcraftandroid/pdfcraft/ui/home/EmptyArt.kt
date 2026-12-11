package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/**
 * The picture above an empty page (#1089): two sheets of paper in the app's flat neutrals with
 * the same thin outline as the Draw bar's pens, and a round badge holding the page's own icon.
 * Drawn on a 120 x 100 grid.
 */
@Composable
fun EmptyArt(icon: ImageVector, modifier: Modifier = Modifier) {
    val c = pdfColors
    val dark = c.dark
    val back = if (dark) Color(0xFF3C3C3C) else Color(0xFFECECEC)
    val front = if (dark) Color(0xFF2A2A2A) else Color.White
    val outline = if (dark) Color(0xFF7C7C7C) else Color(0xFF222222)
    val lines = if (dark) Color(0xFF555555) else Color(0xFFD5D5D5)
    val badge = if (dark) Color(0xFF1E3550) else Color(0xFFE3EEFD)
    Box(modifier.size(144.dp, 120.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 120f
            withTransform({ scale(s, s, Offset.Zero) }) {
                val thin = Stroke(width = 1.1f, join = StrokeJoin.Round)
                rotate(-9f, Offset(52f, 52f)) {
                    drawRoundRect(back, Offset(26f, 14f), Size(50f, 64f), CornerRadius(5f))
                    drawRoundRect(outline, Offset(26f, 14f), Size(50f, 64f), CornerRadius(5f), style = thin)
                }
                val sheet = PAGE.toPath()
                drawPath(sheet, front)
                drawPath(sheet, outline, style = thin)
                drawPath(FOLD.toPath(), outline, style = thin)
                for ((y, w) in listOf(40f to 26f, 48f to 30f, 56f to 20f)) {
                    drawLine(lines, Offset(47f, y), Offset(47f + w, y), strokeWidth = 3f, cap = StrokeCap.Round)
                }
                drawCircle(badge, 17f, Offset(84f, 72f))
                drawCircle(outline, 17f, Offset(84f, 72f), style = thin)
            }
        }
        // the badge's icon: 20 of 120 units, centred on (84, 72)
        Icon(icon, null, tint = c.accent, modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(x = (74 * 1.2f).dp, y = (62 * 1.2f).dp).size(24.dp))
    }
}

private val PAGE = PathParser().parsePathString("M44 18h28l12 12v52a5 5 0 0 1-5 5H44a5 5 0 0 1-5-5V23a5 5 0 0 1 5-5z")
private val FOLD = PathParser().parsePathString("M72 18v8a4 4 0 0 0 4 4h8")
