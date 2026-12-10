package io.github.artcraftandroid.pdfcraft.scanner

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkShapeMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.SnappedShape
import io.github.artcraftandroid.pdfcraft.ui.viewer.arrowPreview
import io.github.artcraftandroid.pdfcraft.ui.viewer.catalogShapeParts
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkShapeGeometry

/**
 * Markup's shapes (#862), from the viewer's shape geometry: a line, an arrow and a double arrow
 * along the drag, and a rectangle, an oval and the flat catalog shapes filling the dragged box
 * (`inkShapeGeometry`, `arrowPreview`, `catalogShapeParts`, #693). Shapes are worked out in pen
 * points, as Markup's pens are ([MarkupPen.PAGE_LONG]).
 */
internal object MarkupShapes {
    private val offered = listOf(
        "line" to InkShapeMode.Line, "arrow" to InkShapeMode.Arrow, "double_arrow" to InkShapeMode.DoubleArrow,
        "rectangle" to InkShapeMode.Rectangle, "oval" to InkShapeMode.Oval, "triangle" to InkShapeMode.Triangle,
        "right_triangle" to InkShapeMode.RightTriangle, "diamond" to InkShapeMode.Diamond,
        "pentagon" to InkShapeMode.Pentagon, "hexagon" to InkShapeMode.Hexagon,
    )

    /** The shapes Markup offers, in order. */
    @JvmStatic val keys: Array<String> = offered.map { it.first }.toTypedArray()

    @JvmStatic fun known(key: String?): Boolean = offered.any { it.first == key }

    /** The viewer's name for a shape. */
    @JvmStatic fun label(key: String): Int = when (key) {
        "line" -> R.string.ink_toolbar_line
        "arrow" -> R.string.ink_toolbar_arrow
        "double_arrow" -> R.string.ink_shape_double_arrow
        "rectangle" -> R.string.ink_toolbar_rectangle
        "oval" -> R.string.ink_toolbar_oval
        "triangle" -> R.string.ink_shape_triangle
        "right_triangle" -> R.string.ink_shape_right_triangle
        "diamond" -> R.string.ink_shape_diamond
        "pentagon" -> R.string.ink_shape_pentagon
        else -> R.string.ink_shape_hexagon
    }

    /**
     * The shape [key] dragged from (fx, fy) to (tx, ty) on a page [w] × [h] (pen points): each part
     * as x, y, x, y …, a closed part ending where it began. Empty for a drag too small to draw.
     */
    @JvmStatic fun parts(key: String, fx: Float, fy: Float, tx: Float, ty: Float, w: Float, h: Float): Array<FloatArray> {
        val mode = offered.firstOrNull { it.first == key }?.second ?: return emptyArray()
        val from = Offset(fx, fy)
        val to = Offset(tx, ty)
        val shape = inkShapeGeometry(mode, from, to, w, h) ?: return emptyArray()
        val lines: List<Pair<List<Offset>, Boolean>> = when {
            mode == InkShapeMode.Arrow && shape is SnappedShape.Line -> listOf(arrowPreview(shape.from, shape.to) to false)
            mode == InkShapeMode.DoubleArrow && shape is SnappedShape.Line ->
                listOf(arrowPreview(shape.from, shape.to) to false, arrowPreview(shape.to, shape.from) to false)
            mode == InkShapeMode.Line || mode == InkShapeMode.Rectangle || mode == InkShapeMode.Oval -> listOf(shape.outline() to false)
            shape is SnappedShape.Rectangle ->
                catalogShapeParts(mode, shape.left, shape.top, shape.right, shape.bottom, from, to)?.map { it.points to it.closed }.orEmpty()
            else -> emptyList()
        }
        return lines.filter { it.first.size >= 2 }.map { (points, closed) ->
            val all = if (closed) points + points.first() else points
            FloatArray(all.size * 2) { i -> if (i % 2 == 0) all[i / 2].x else all[i / 2].y }
        }.toTypedArray()
    }
}
