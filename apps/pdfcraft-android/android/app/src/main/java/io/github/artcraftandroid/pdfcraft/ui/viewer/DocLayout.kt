package io.github.artcraftandroid.pdfcraft.ui.viewer

import kotlin.math.max
import kotlin.math.min

/** A page's displayed size in PDF points. */
data class PageSize(val width: Float, val height: Float)

/** A rectangle in layout pixels (the document at zoom 1). */
data class LRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** How pages follow each other. */
enum class PageMode {
    /**
     * One column, scrolled vertically; every page as wide as the widest fits the screen, or each
     * page fitted to the width on its own ([DocLayout.fitEach], #524).
     */
    Continuous,

    /** One page at a time, side by side, each fitted to the screen; swipes go page to page. */
    SinglePage,

    /** One row, scrolled sideways; every page as tall as the tallest fits the screen (#152). */
    Horizontal,
}

/** How many pages sit side by side (#152). */
enum class Spread {
    /** One page per row (continuous) or per screen (single page). */
    Single,

    /** Pages two by two: 1-2, 3-4, … */
    TwoUp,

    /** The first page alone, as a book's cover, then 2-3, 4-5, … */
    TwoUpCover,
}

/** Two pages side by side need a window this wide (dp): tablets, landscape phones, foldables, desktops. */
const val SPREAD_MIN_WIDTH_DP = 600

/** Whether a window [widthDp] wide shows two pages side by side. */
fun spreadFits(widthDp: Int): Boolean = widthDp >= SPREAD_MIN_WIDTH_DP

/** The pages of each spread, in order. */
fun spreadGroups(count: Int, spread: Spread): List<IntRange> {
    if (count <= 0) return emptyList()
    return when (spread) {
        Spread.Single -> (0 until count).map { it..it }
        Spread.TwoUp -> (0 until count step 2).map { it..min(it + 1, count - 1) }
        Spread.TwoUpCover -> listOf(0..0) + (1 until count step 2).map { it..min(it + 1, count - 1) }
    }
}

/**
 * Pages are fitted to the width one by one when the narrowest is under this share of the widest
 * (#524): a scan's pages, or a PDF put together from parts. A book's equal pages stay as they are.
 */
const val FIT_EACH_AUTO_SPREAD = 0.85f

/** With each page fitted on its own, a page with little on it is never enlarged past this share of its width. */
private const val FIT_EACH_LEAST_KEPT = 0.6f

/** The narrowest page's width over the widest's: 1 when all are as wide (or there are none). */
fun widthSpread(pages: List<PageSize>): Float {
    if (pages.isEmpty()) return 1f
    var lo = Float.MAX_VALUE
    var hi = 0f
    for (p in pages) {
        val w = p.width.coerceAtLeast(1f)
        if (w < lo) lo = w
        if (w > hi) hi = w
    }
    return lo / hi
}

/**
 * Whether the continuous view fits every page to the width (#524): the reader's [choice] for the
 * document, else on by itself for a scan the app made ([madeScan]) or pages whose widths differ
 * by more than [FIT_EACH_AUTO_SPREAD] ([spread], from [widthSpread]).
 */
fun fitEachShown(choice: Boolean?, madeScan: Boolean, spread: Float): Boolean =
    choice ?: (madeScan || spread < FIT_EACH_AUTO_SPREAD)

/**
 * Where each page is at zoom 1, in layout pixels, for a viewport of [viewW] × [viewH] pixels.
 * Pure geometry, so it can be tested off the device.
 *
 * Continuous: the rows of pages ([spread]: one page, or two side by side) stack in one column
 * with [gap] between them, scaled together so the widest row fills the width less [margin] on
 * each side; [padTop] and [padBottom] keep the first and last pages clear of the bars. With
 * [fitEach] every row is scaled on its own to fill the width (#524); a row short of pages (the
 * cover, an odd last page) fills the slots it has, as it would beside its partner.
 * SinglePage: each spread is fitted into the viewport (less the margins and paddings) and
 * centred in a slot one viewport wide.
 * Horizontal: the spreads follow each other left to right with [gap] between them, scaled
 * together so the tallest fits the height less the paddings and [margin] above and below.
 * With [rightToLeft] (#1219) all of it is mirrored: the first page of a pair is on the right,
 * and the next spread is to the left.
 * [padLeft] and [padRight] keep every page clear of what stands at the sides of the screen (the
 * movable toolbar, #1384): physical sides, whichever way the pages follow each other.
 * [trims] (#1388) leaves the blank strips beside the text out of one column of pages: a page is
 * then wider than the view, its margins past the edges.
 */
class DocLayout(
    val pages: List<PageSize>,
    val mode: PageMode,
    val viewW: Float,
    val viewH: Float,
    val gap: Float,
    val margin: Float,
    val padTop: Float,
    val padBottom: Float,
    val spread: Spread = Spread.Single,
    val fitEach: Boolean = false,
    val rightToLeft: Boolean = false,
    val padLeft: Float = 0f,
    val padRight: Float = 0f,
    val trims: PageTrims? = null,
) {
    /** One page a row looks the same both ways. */
    private val mirrored = rightToLeft && !(mode == PageMode.Continuous && spread == Spread.Single)

    /** The room kept at the left and right of [ordered], which mirroring swaps. */
    private val before = if (mirrored) padRight else padLeft
    private val after = if (mirrored) padLeft else padRight

    /** The pages laid out left to right; [rects] is what is shown. */
    private val ordered: List<LRect>
    val rects: List<LRect>
    val width: Float
    val height: Float

    /** The spreads: one row (continuous) or one slot (single page) each. */
    val groups: List<IntRange> = spreadGroups(pages.size, spread)

    /** The spread each page is in. */
    private val groupOf = IntArray(pages.size).also { a -> groups.forEachIndexed { g, r -> for (i in r) a[i] = g } }

    /** Each row's top and bottom (continuous), or each column's left and right (horizontal). */
    private val rowTop = FloatArray(groups.size)
    private val rowBottom = FloatArray(groups.size)

    init {
        val out = ArrayList<LRect>(pages.size)
        when (mode) {
            PageMode.Continuous -> {
                val widestRow = groups.maxOfOrNull { r -> r.sumOf { pages[it].width.coerceAtLeast(1f).toDouble() }.toFloat() }?.coerceAtLeast(1f) ?: 1f
                val most = groups.maxOfOrNull { it.count() } ?: 1
                val avail = max(1f, viewW - before - after - 2 * margin - (most - 1) * gap)
                val shared = avail / widestRow
                var y = padTop
                groups.forEachIndexed { g, r ->
                    val trim = if (r.first == r.last) trims?.of(r.first) else null
                    if (trim != null && most == 1) {
                        val p = pages[r.first]
                        val w = p.width.coerceAtLeast(1f)
                        val kept = w * trim.kept
                        // the pages share one scale, and one with more on it is smaller rather than cut
                        val s = avail / max(kept, if (fitEach) w * FIT_EACH_LEAST_KEPT else trims!!.textWidth)
                        val left = before + (viewW - before - after - kept * s) / 2f - trim.left * w * s
                        val h = p.height.coerceAtLeast(1f) * s
                        out.add(LRect(left, y, left + w * s, y + h))
                        rowTop[g] = y
                        rowBottom[g] = y + h
                        y += h + gap
                        return@forEachIndexed
                    }
                    val scale = if (fitEach) {
                        // this row alone fills the width: its pages' share of the slots a full row has
                        val rowW = r.sumOf { pages[it].width.coerceAtLeast(1f).toDouble() }.toFloat()
                        avail * r.count() / most / rowW
                    } else shared
                    val total = r.sumOf { (pages[it].width.coerceAtLeast(1f) * scale).toDouble() }.toFloat() + (r.count() - 1) * gap
                    var x = before + (viewW - before - after - total) / 2f
                    var rowH = 0f
                    for (i in r) {
                        val p = pages[i]
                        val w = p.width.coerceAtLeast(1f) * scale
                        val h = p.height.coerceAtLeast(1f) * scale
                        out.add(LRect(x, y, x + w, y + h))
                        x += w + gap
                        rowH = max(rowH, h)
                    }
                    rowTop[g] = y
                    rowBottom[g] = y + rowH
                    y += rowH + gap
                }
                width = viewW
                height = if (pages.isEmpty()) viewH else y - gap + padBottom
            }
            PageMode.SinglePage -> {
                val availH = max(1f, viewH - padTop - padBottom - 2 * margin)
                groups.forEachIndexed { g, r ->
                    val availW = max(1f, viewW - before - after - 2 * margin - (r.count() - 1) * gap)
                    val sumW = r.sumOf { pages[it].width.coerceAtLeast(1f).toDouble() }.toFloat()
                    val maxH = r.maxOf { pages[it].height.coerceAtLeast(1f) }
                    val s = min(availW / sumW, availH / maxH)
                    var x = g * viewW + before + (viewW - before - after - (sumW * s + (r.count() - 1) * gap)) / 2f
                    for (i in r) {
                        val p = pages[i]
                        val w = p.width.coerceAtLeast(1f) * s
                        val h = p.height.coerceAtLeast(1f) * s
                        val y = padTop + margin + (availH - h) / 2f
                        out.add(LRect(x, y, x + w, y + h))
                        x += w + gap
                    }
                }
                width = max(viewW, groups.size * viewW)
                height = viewH
            }
            PageMode.Horizontal -> {
                val availH = max(1f, viewH - padTop - padBottom - 2 * margin)
                val tallest = pages.maxOfOrNull { it.height.coerceAtLeast(1f) } ?: 1f
                val scale = availH / tallest
                var x = before + margin
                groups.forEachIndexed { g, r ->
                    rowTop[g] = x
                    for (i in r) {
                        val p = pages[i]
                        val w = p.width.coerceAtLeast(1f) * scale
                        val h = p.height.coerceAtLeast(1f) * scale
                        val y = padTop + margin + (availH - h) / 2f
                        out.add(LRect(x, y, x + w, y + h))
                        x += w + gap
                    }
                    rowBottom[g] = x - gap
                }
                width = if (pages.isEmpty()) viewW else x - gap + margin + after
                height = viewH
            }
        }
        ordered = out
        rects = if (mirrored) out.map { LRect(width - it.right, it.top, width - it.left, it.bottom) } else out
    }

    /** Shown column [x] as a column of [ordered], and back. */
    private fun along(x: Float): Float = if (mirrored) width - x else x

    /** The slot (single page) spread [g] is in, counted from the left. */
    fun slotOf(g: Int): Int = if (mirrored) groups.lastIndex - g else g

    /** The spread page [i] is in. */
    fun groupOf(i: Int): Int = if (groupOf.isEmpty()) 0 else groupOf[i.coerceIn(0, groupOf.lastIndex)]

    /** Pixels per PDF point of page [i] at zoom 1. */
    fun scaleOf(i: Int): Float = rects[i].width / pages[i].width.coerceAtLeast(1f)

    /** The pages that overlap layout rows [top]..[bottom] (and columns [left]..[right]). */
    fun visible(left: Float, top: Float, right: Float, bottom: Float): IntRange {
        if (rects.isEmpty()) return IntRange.EMPTY
        val from = if (mirrored) along(right) else left
        val to = if (mirrored) along(left) else right
        return when (mode) {
            PageMode.Continuous -> {
                val first = firstRowAtOrBelow(top)
                var last = first
                while (last + 1 < groups.size && rowTop[last + 1] <= bottom) last++
                groups[first].first..groups[last].last
            }
            PageMode.Horizontal -> {
                val first = firstRowAtOrBelow(from)
                var last = first
                while (last + 1 < groups.size && rowTop[last + 1] <= to) last++
                groups[first].first..groups[last].last
            }
            PageMode.SinglePage -> {
                val first = (from / viewW).toInt().coerceIn(0, groups.lastIndex)
                val last = (to / viewW).toInt().coerceIn(0, groups.lastIndex)
                groups[first].first..groups[last].last
            }
        }
    }

    /** The first row (column, horizontally) whose far edge is at or past layout [y] (or x; binary search). */
    private fun firstRowAtOrBelow(y: Float): Int {
        var lo = 0
        var hi = groups.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (rowBottom[mid] + gap < y) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The page under layout point ([x], [y]), if any. */
    fun pageAt(x: Float, y: Float): Int? {
        val range = visible(x, y, x, y)
        return range.firstOrNull { rects[it].contains(x, y) }
    }

    /** The page of spread [g] nearest column [x] of [ordered] (the first on a tie). */
    private fun nearestIn(g: Int, x: Float): Int {
        val r = groups[g]
        if (r.first == r.last) return r.first
        fun away(i: Int): Float { val p = ordered[i]; return if (x < p.left) p.left - x else if (x > p.right) x - p.right else 0f }
        // the middle of the gap is a tie, whatever rounding makes of it
        return if (away(r.first) <= away(r.last) + 0.5f) r.first else r.last
    }

    /** The page nearest layout point ([shownX], [y]): the one under it, else the closest. */
    fun nearestPage(shownX: Float, y: Float): Int {
        if (rects.isEmpty()) return 0
        val x = along(shownX)
        return when (mode) {
            PageMode.Continuous -> {
                val g = firstRowAtOrBelow(y)
                val row = when {
                    // in the gap below row g: whichever edge is closer
                    y > rowBottom[g] && g + 1 < groups.size -> if (rowTop[g + 1] - y < y - rowBottom[g]) g + 1 else g
                    y < rowTop[g] && g > 0 -> if (rowTop[g] - y > y - rowBottom[g - 1]) g - 1 else g
                    else -> g
                }
                nearestIn(row, x)
            }
            PageMode.SinglePage -> nearestIn((x / viewW).toInt().coerceIn(0, groups.lastIndex), x)
            PageMode.Horizontal -> {
                val g = firstRowAtOrBelow(x)
                val col = when {
                    // in the gap after column g: whichever edge is closer
                    x > rowBottom[g] && g + 1 < groups.size -> if (rowTop[g + 1] - x < x - rowBottom[g]) g + 1 else g
                    x < rowTop[g] && g > 0 -> if (rowTop[g] - x > x - rowBottom[g - 1]) g - 1 else g
                    else -> g
                }
                nearestIn(col, x)
            }
        }
    }
}
