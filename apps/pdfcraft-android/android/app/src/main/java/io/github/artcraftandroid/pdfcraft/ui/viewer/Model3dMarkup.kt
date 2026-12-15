package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dMarkup
import io.github.artcraftandroid.pdfcraft.core.Model3dMarkupFrame
import io.github.artcraftandroid.pdfcraft.core.Model3dView

/**
 * The model's markup (PMI, #1177: dimensions, notes, tolerance frames, leaders) drawn over the
 * OpenGL picture. The engine projects it with the viewer's camera each time the picture moves
 * ([tick] changes); this only draws the lines, filled arrowheads and labels it gets back.
 */
@Composable
fun Model3dMarkupOverlay(model: Model3dView, tick: Int, modifier: Modifier = Modifier.fillMaxSize()) {
    Canvas(modifier) {
        // read so the canvas draws again when the camera moves
        if (tick < 0) return@Canvas
        val frame = try {
            model.markupFrame(size.width.toInt().coerceAtLeast(1).toUInt(), size.height.toInt().coerceAtLeast(1).toUInt(), density)
        } catch (_: Exception) {
            return@Canvas
        }
        drawMarkupFrame(frame)
    }
}

private fun argb(c: UInt): Color = Color(c.toInt())

internal fun DrawScope.drawMarkupFrame(frame: Model3dMarkupFrame) {
    val fills = frame.fills
    for (t in frame.fillColours.indices) {
        val k = t * 6
        if (k + 5 >= fills.size) break
        val path = Path().apply {
            moveTo(fills[k], fills[k + 1])
            lineTo(fills[k + 2], fills[k + 3])
            lineTo(fills[k + 4], fills[k + 5])
            close()
        }
        drawPath(path, argb(frame.fillColours[t]))
    }
    val lines = frame.lines
    for (s in frame.lineColours.indices) {
        val k = s * 4
        if (k + 3 >= lines.size) break
        drawLine(
            argb(frame.lineColours[s]), Offset(lines[k], lines[k + 1]), Offset(lines[k + 2], lines[k + 3]),
            strokeWidth = frame.lineWidths.getOrElse(s) { 2f }, cap = StrokeCap.Round,
        )
    }
    if (frame.labels.isEmpty()) return
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val canvas = drawContext.canvas.nativeCanvas
    for (l in frame.labels) {
        // a label smaller than a few pixels can't be read; one larger than the picture is a
        // size the file gives in other units
        if (l.size < 3f || l.size > size.height) continue
        paint.color = l.colour.toInt()
        paint.textSize = l.size
        canvas.save()
        canvas.rotate(l.angle, l.x, l.y)
        canvas.drawText(l.text, l.x, l.y, paint)
        canvas.restore()
    }
}

/** The list of markups, each with a switch, and one switch for them all. */
@Composable
fun Model3dMarkupList(markups: List<Model3dMarkup>, modifier: Modifier, onShown: (Int?, Boolean) -> Unit) {
    Column(modifier.fillMaxHeight().widthIn(max = 320.dp).background(Color(0xE6202124), RoundedCornerShape(12.dp)).padding(6.dp)) {
        val allShown = markups.all { it.shown }
        TextButton(onClick = { onShown(null, !allShown) }) {
            Text(stringResource(if (allShown) R.string.model3d_pmi_hide_all else R.string.model3d_show_all), color = Color.White)
        }
        LazyColumn {
            itemsIndexed(markups) { i, m ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = m.shown, onCheckedChange = { onShown(i, it) },
                        colors = CheckboxDefaults.colors(uncheckedColor = Color.White, checkmarkColor = Color.Black, checkedColor = Color.White),
                    )
                    Text(m.name, color = Color.White, modifier = Modifier.weight(1f), maxLines = 2)
                }
            }
        }
    }
}
