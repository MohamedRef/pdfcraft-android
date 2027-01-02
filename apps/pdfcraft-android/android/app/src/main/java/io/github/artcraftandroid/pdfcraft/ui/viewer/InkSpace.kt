package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Open a space between written lines (#1422): a press between two lines and a drag down moves
// everything written below it. Page points throughout, y pointing down.

/** How far from the touch the line may settle in a clearer gap, in dp on the glass. */
internal const val INK_SPACE_REACH_DP = 12f

/** A space smaller than this (page points) is a tap, not a drag. */
internal const val INK_SPACE_MIN_PT = 0.5f

/**
 * Where the writing is parted for a touch at [y]: within [reach] of it, the widest gap that the
 * fewest of the [boxes] cross, at [y] itself when it is in that gap. So a touch a little into a
 * line's letters, or between Arabic letters and their dots, still parts the lines and not a word.
 */
internal fun inkSpaceLine(y: Float, boxes: List<InkLassoBounds>, reach: Float): Float {
    if (!y.isFinite() || !(reach > 0f)) return y
    val from = y - reach
    val to = y + reach
    val near = boxes.filter { it.bottom > from && it.top < to }
    if (near.isEmpty()) return y
    val edges = (near.flatMap { listOf(it.top, it.bottom) }.filter { it > from && it < to } + from + to).distinct().sorted()
    // the gaps between neighbouring edges, and how many boxes cross each
    val crossed = (1 until edges.size).map { i ->
        val mid = (edges[i - 1] + edges[i]) / 2f
        near.count { it.top < mid && it.bottom > mid }
    }
    val fewest = crossed.min()
    var best = y
    var width = -1f
    var i = 0
    while (i < crossed.size) {
        if (crossed[i] != fewest) { i++; continue }
        val start = edges[i]
        while (i < crossed.size && crossed[i] == fewest) i++
        val end = edges[i]
        if (end - start > width) {
            width = end - start
            best = if (y in start..end) y else (start + end) / 2f
        }
    }
    return best
}

/** Whether what is written in [box] is below the [line]: by its middle, so a tail or a tall letter reaching over it does not decide. */
internal fun inkBelow(box: InkLassoBounds, line: Float): Boolean = (box.top + box.bottom) / 2f > line

/** What a space opened at [line] moves, and how far it can: [room] is what is left under the lowest of it. */
internal class InkSpacePlan(val line: Float, val drafts: List<InkStroke>, val saved: List<CommentInfo>, val room: Float, val generation: Long) {
    val draftSet: Set<InkStroke> = drafts.toHashSet()
    val isEmpty: Boolean get() = drafts.isEmpty() && saved.isEmpty()
}

/** The box of a saved comment; null when its rectangle can't be told. */
private fun boxOf(c: CommentInfo): InkLassoBounds? = lassoRectOutline(c.rect)?.let { inkLassoBounds(listOf(it)) }

/**
 * The plan for a touch at [y] on a page [pageHeight] tall: [drafts] and [saved] are what can be
 * moved on it. The pieces of a dashed line go together, as they are saved as one annotation.
 */
internal fun inkSpacePlan(y: Float, drafts: List<InkStroke>, saved: List<CommentInfo>, pageHeight: Float, reach: Float, generation: Long): InkSpacePlan {
    val lines = drafts.groupBy { it.group ?: it }.values.mapNotNull { pieces ->
        val b = inkLassoBounds(pieces.map { it.points.toList() }) ?: return@mapNotNull null
        val half = pieces.maxOf { s -> s.appearance.width * inkStyleWidthFactor(s.appearance.style) * (s.scales.maxOrNull() ?: 1f) } / 2f
        pieces to InkLassoBounds(b.left - half, b.top - half, b.right + half, b.bottom + half)
    }
    val comments = saved.mapNotNull { c -> boxOf(c)?.let { c to it } }
    val line = inkSpaceLine(y, lines.map { it.second } + comments.map { it.second }, reach)
    val movedLines = lines.filter { inkBelow(it.second, line) }
    val movedComments = comments.filter { inkBelow(it.second, line) }
    val bottom = (movedLines.map { it.second.bottom } + movedComments.map { it.second.bottom }).maxOrNull() ?: pageHeight
    val moved = movedLines.flatMap { it.first }.toHashSet()
    return InkSpacePlan(line, drafts.filter { it in moved }, movedComments.map { it.first }, (pageHeight - bottom).coerceAtLeast(0f), generation)
}

/** One gesture of the Space tool on [page], from a touch at [startY]. */
internal class InkSpace(val page: Int, val startY: Float) {
    /** What it moves; null until the page's comments are known. */
    var plan by mutableStateOf<InkSpacePlan?>(null)
    /** How far down the finger has gone. */
    private var asked by mutableFloatStateOf(0f)
    /** The finger is up: the space is made as soon as [plan] is known. */
    var lifted = false
    /** The end of the page was reached, and said. */
    var saidFull = false
    /** The saved ink where the finger takes it, once rendered. */
    var preview by mutableStateOf<InkSpacePreview?>(null)

    val line: Float get() = plan?.line ?: startY
    /** How far the writing goes down: what was asked for, as far as the page has room. */
    val by: Float get() = plan?.let { if (it.isEmpty) 0f else minOf(asked, it.room) } ?: asked
    /** More was asked for than the page has room for. */
    val full: Boolean get() = plan?.let { !it.isEmpty && asked > it.room + INK_SPACE_MIN_PT } == true

    fun dragTo(y: Float) { if (y.isFinite()) asked = (y - startY).coerceAtLeast(0f) }
}

/**
 * The saved ink of a space being opened: [cover] is the page without it, where it was, and [ink]
 * is it alone, both the size of [region]. Shown until the edit's own page is drawn.
 */
internal class InkSpacePreview(val region: EraseRegion, private val cover: ImageBitmap, private val ink: ImageBitmap) {
    /** How far it went, once the finger lifted, and the page's generation then. */
    var by = 0f
    var liftedGen = Long.MIN_VALUE
    var liftedAt = 0L

    /** Draws it [by] points down on [page], whose top-left is at [origin] with [ppp] pixels per point. */
    fun draw(scope: DrawScope, page: androidx.compose.ui.geometry.Rect, ppp: Float, by: Float, filter: ColorFilter?) = with(scope) {
        val k = ppp / region.scale
        fun place(image: ImageBitmap, down: Float) = drawImage(
            image,
            dstOffset = IntOffset(Math.round(page.left + region.x * k), Math.round(page.top + region.y * k + down * ppp)),
            dstSize = IntSize(Math.round(region.w * k), Math.round(region.h * k)),
            colorFilter = filter,
        )
        clipRect(page.left, page.top, page.right, page.bottom) {
            place(cover, 0f)
            place(ink, by)
        }
    }
}

/** What a saved comment covers on its page, to lift it off: [path] filled, or stroked [width] wide. */
internal class InkSpaceMask(val path: Path, val width: Float?)

/** The masks of [saved]; [strokes] are the page's saved drawings' lines, when they could be read. */
internal fun inkSpaceMasks(saved: List<CommentInfo>, strokes: List<ErasableInkStroke>?): List<InkSpaceMask> {
    val byIndex = strokes.orEmpty().groupBy { it.index }
    return saved.flatMap { c ->
        val lines = if (c.subtype == "Ink") byIndex[c.index.toInt()] else null
        if (lines != null) return@flatMap lines.map { InkSpaceMask(it.line, 2f * it.reach) }
        val outline = if (c.subtype == "Ink") null else shapeOutline(c)
        val path = Path()
        (outline ?: lassoRectOutline(c.rect) ?: return@flatMap emptyList()).forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        if (outline == null) return@flatMap listOf(InkSpaceMask(path.also { it.close() }, null))
        val width = c.width ?: 1f
        // a line's arrowheads reach past it, and so do a cloud's scallops
        val past = if (c.subtype == "Line" || c.subtype == "PolyLine") 4f * width else cloudBulge(c, outline)
        listOf(InkSpaceMask(path, width + 2f * past))
    }
}

/** [image] of [region], kept only under [masks], each [rim] image pixels wider. */
internal fun inkSpaceCut(region: EraseRegion, image: ImageBitmap, masks: List<InkSpaceMask>, rim: Float): ImageBitmap {
    val out = ImageBitmap(region.w, region.h)
    val canvas = Canvas(out)
    canvas.save()
    canvas.translate(-region.x.toFloat(), -region.y.toFloat())
    canvas.scale(region.scale, region.scale)
    val paint = Paint().apply { color = Color.Black; strokeCap = StrokeCap.Square; strokeJoin = StrokeJoin.Round }
    for (m in masks) {
        if (m.width == null) {
            paint.style = PaintingStyle.Fill
            canvas.drawPath(m.path, paint)
        }
        val width = (m.width ?: 0f) + 2f * rim / region.scale
        if (width > 0f) {
            paint.style = PaintingStyle.Stroke
            paint.strokeWidth = width
            canvas.drawPath(m.path, paint)
        }
    }
    canvas.restore()
    canvas.drawImageRect(
        image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset.Zero, IntSize(region.w, region.h),
        Paint().apply { blendMode = BlendMode.SrcIn },
    )
    return out
}

/** Renders what the drag shows of [plan]'s saved comments; null when none are in view or the page can't be drawn now. */
internal suspend fun inkSpacePreview(doc: OpenDocument, page: Int, plan: InkSpacePlan, view: Size): InkSpacePreview? {
    if (plan.saved.isEmpty()) return null
    val region = eraseRegion(page, doc.viewer.pageRectOnScreen(page), androidx.compose.ui.geometry.Rect(Offset.Zero, view), doc.viewer.pixelsPerPoint(page)) ?: return null
    val tile = TileRect(region.x.toUInt(), region.y.toUInt(), region.w.toUInt(), region.h.toUInt())
    val strokes = if (plan.saved.any { it.subtype == "Ink" }) doc.images.erasableStrokes(page) else null
    val under = doc.images.renderHiding(page, region.scale, tile, plan.saved.map { it.index.toInt() }) ?: return null
    val full = doc.images.renderHiding(page, region.scale, tile, emptyList()) ?: return null
    return withContext(Dispatchers.Default) {
        val masks = inkSpaceMasks(plan.saved, strokes)
        InkSpacePreview(region, inkSpaceCut(region, under, masks, rim = 1.5f), inkSpaceCut(region, full, masks, rim = 0.5f))
    }
}

/** The space being opened: where the writing is parted, and the room made so far. */
internal fun DrawScope.drawInkSpace(space: InkSpace, page: androidx.compose.ui.geometry.Rect, ppp: Float) {
    val blue = Color(0xFF1A85CA)
    val from = page.top + space.line * ppp
    val to = from + space.by * ppp
    clipRect(page.left, page.top, page.right, page.bottom) {
        if (to > from) drawRect(blue.copy(alpha = 0.10f), Offset(page.left, from), Size(page.width, to - from))
        drawLine(blue, Offset(page.left, from), Offset(page.right, from), strokeWidth = 1.5.dp.toPx())
        if (to > from) drawLine(blue, Offset(page.left, to), Offset(page.right, to), strokeWidth = 1.5.dp.toPx())
    }
}
