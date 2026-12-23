package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset

/**
 * What the lasso copied (#1218), to paste on any page of any open document: draft strokes as
 * copies of their own, and saved comments as the engine's XFDF. Kept in memory only.
 * [bounds] is the whole selection's box on the page it came from, [savedCenter] the middle of the
 * saved comments' own box, which is where the engine places them by.
 */
internal class InkClip(val strokes: List<InkStroke>, val xfdf: String?, val bounds: InkLassoBounds, val savedCenter: Offset?, val savedCount: Int) {
    val center: Offset get() = Offset((bounds.left + bounds.right) / 2f, (bounds.top + bounds.bottom) / 2f)
}

/** How far a duplicate lands from what it copies, in points, right and down. */
internal const val INK_DUPLICATE_STEP_PT = 14f

/**
 * How far to move a copied selection in [bounds] so its middle is at [at], as near as keeps it on
 * a page of [pageWidth] by [pageHeight]; one larger than the page sits at the page's top left.
 */
internal fun inkPasteOffset(bounds: InkLassoBounds, at: Offset, pageWidth: Float, pageHeight: Float): Offset {
    fun along(from: Float, to: Float, middle: Float, size: Float): Float {
        val length = to - from
        return (middle - length / 2f).coerceIn(0f, (size - length).coerceAtLeast(0f)) - from
    }
    return Offset(along(bounds.left, bounds.right, at.x, pageWidth), along(bounds.top, bounds.bottom, at.y, pageHeight))
}

/** Copies of [strokes] on [page], moved [by]. A dashed line's pieces stay one line, but never the original's. */
internal fun copiedDrafts(strokes: List<InkStroke>, page: Int, by: Offset = Offset.Zero): List<InkStroke> {
    val groups = HashMap<Any, Any>()
    return strokes.map { s ->
        InkStroke(page, s.appearance, s.pressureSensitive, s.shapeMode, null, s.stylus).also {
            it.pattern = s.pattern
            it.group = s.group?.let { g -> groups.getOrPut(g) { Any() } }
            it.points.addAll(s.points.map { p -> p + by })
            it.scales.addAll(s.scales)
            it.densities.addAll(s.densities)
        }
    }
}
