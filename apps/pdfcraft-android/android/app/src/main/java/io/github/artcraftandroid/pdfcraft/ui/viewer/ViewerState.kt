package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.artcraftandroid.pdfcraft.core.TileRect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A point on a page: its 0-based index and the position in points from the page's top-left. */
data class PagePoint(val page: Int, val x: Float, val y: Float)

/**
 * The view of one document: its layout, zoom and scroll, in screen pixels. Screen = layout ×
 * [zoom] − scroll. Every tool that acts on the page maps through [screenToPage] and [pageToScreen].
 */
@Stable
class ViewerState(pages: List<PageSize>) {
    var pages by mutableStateOf(pages)
    var mode by mutableStateOf(PageMode.Continuous)

    /** Pages side by side (#152); see [showSpread]. */
    var spread by mutableStateOf(Spread.Single)
        private set

    /** What the file asks for, or its text suggests: its pages follow each other right to left (#1219). */
    var fileRightToLeft by mutableStateOf(false)
        private set

    /** The reader's choice of page direction for this document, or null to go by the file. */
    var directionChoice by mutableStateOf<Boolean?>(null)
        private set

    /** Pages follow each other right to left, as an Arabic book's do. */
    val rightToLeft: Boolean get() = directionChoice ?: fileRightToLeft

    /** Change the page direction by [choice] or by what the file says ([file]), staying on the same page. */
    fun chooseDirection(choice: Boolean? = directionChoice, file: Boolean = fileRightToLeft) {
        val before = rightToLeft
        val page = currentPage
        directionChoice = choice
        fileRightToLeft = file
        if (rightToLeft == before || viewW == 0f) return
        // rows stay where they are down the page; pages in a row or by themselves move
        if (mode == PageMode.Continuous) clamp() else goToPage(page)
    }

    /**
     * Fit every page to the width in the continuous view (#524): the reader's choice for this
     * document, or null to decide from the pages ([fitEachShown]).
     */
    var fitEachChoice by mutableStateOf<Boolean?>(null)
        private set

    /** A scan the app made: its pages fit the width one by one unless the reader says otherwise (#524). */
    var madeScan by mutableStateOf(false)
        private set

    private var spreadOf: Pair<List<PageSize>, Float>? = null

    /** The narrowest page's width over the widest's ([widthSpread]), worked out once per page list. */
    val widthSpread: Float
        get() {
            val p = pages
            spreadOf?.let { if (it.first === p) return it.second }
            return widthSpread(p).also { spreadOf = p to it }
        }

    /** The reader wants the blank strips at the sides of the pages left out, in this document (#1388). */
    var trimChoice by mutableStateOf(false)
        private set

    /** What is left out at the sides of the pages now, or null for whole pages. */
    var trims by mutableStateOf<PageTrims?>(null)
        private set

    fun chooseTrim(on: Boolean) { trimChoice = on }

    /** Leave out [to] at the sides of the pages, or nothing, staying where the reader is. */
    fun showTrims(to: PageTrims?) {
        if (to !== trims) keepingPlace { trims = to }
    }

    /** Whether the continuous view fits every page to the width now. */
    val fitEach: Boolean get() = fitEachShown(fitEachChoice, madeScan, widthSpread)

    var viewW by mutableFloatStateOf(0f)
        private set
    var viewH by mutableFloatStateOf(0f)
        private set

    /** Layout spacing, in pixels (set from dp by the canvas). */
    var gap = 0f
    var margin = 0f
    var padTop by mutableFloatStateOf(0f)
    var padBottom by mutableFloatStateOf(0f)

    /** Room kept at the sides of every page, for the movable toolbar (#1384); see [setSides]. */
    var padLeft by mutableFloatStateOf(0f)
        private set
    var padRight by mutableFloatStateOf(0f)
        private set

    var zoom by mutableFloatStateOf(1f)
        private set
    var scrollX by mutableFloatStateOf(0f)
        private set
    var scrollY by mutableFloatStateOf(0f)
        private set

    /** Whether the last scroll went to later pages: the pages rendered ahead follow it. */
    private var towardsLater = true

    private var cachedLayout: DocLayout? = null

    val layout: DocLayout
        get() {
            val c = cachedLayout
            val fit = mode == PageMode.Continuous && fitEach
            if (c != null && c.pages === pages && c.mode == mode && c.spread == spread && c.rightToLeft == rightToLeft && c.fitEach == fit && c.viewW == viewW && c.viewH == viewH && c.padTop == padTop && c.padBottom == padBottom && c.padLeft == padLeft && c.padRight == padRight && c.trims === trims) return c
            return DocLayout(pages, mode, viewW, viewH, gap, margin, padTop, padBottom, spread, fit, rightToLeft, padLeft, padRight, trims).also { cachedLayout = it }
        }

    /** Continuous pages zoom out past fit-width; single-page mode rests on one page filling the width. */
    val minZoom: Float get() = if (mode == PageMode.SinglePage) MIN_ZOOM else ZOOM_OUT_LIMIT
    val maxZoom: Float get() = MAX_ZOOM

    /**
     * Where a pinch that ended here comes to rest: fit-width when it stopped just short of it (a
     * slight two-finger touch shouldn't leave thin margins at the sides), else where it is (null).
     * A single page barely zoomed in goes back too: pages turn one by one only at fit-width.
     */
    fun pinchRest(): Float? = when (mode) {
        PageMode.Continuous -> if (zoom >= SNAP_TO_FIT && zoom < MIN_ZOOM) MIN_ZOOM else null
        PageMode.SinglePage -> if (zoom > MIN_ZOOM && zoom < SNAP_BACK_TO_FIT) MIN_ZOOM else null
        PageMode.Horizontal -> null
    }

    /**
     * Where a zoomed-in single page comes to rest when a move left the view across two pages: the
     * near edge of the one that fills more of it. Null when one page fills the view.
     */
    fun zoomedRest(): Float? {
        if (mode != PageMode.SinglePage || viewW <= 0f) return null
        val slot = viewW * zoom
        val edge = (floor(scrollX / slot) + 1f) * slot
        val beyond = scrollX + viewW - edge
        if (beyond < 1f || edge >= layout.width * zoom - 1f) return null
        return if (beyond > viewW / 2f) edge else edge - viewW
    }

    /** The middle of the room the pages have between [padLeft] and [padRight]. */
    private val middleX: Float get() = viewW / 2f + (padLeft - padRight) / 2f * zoom

    /** The page the reader is on: the one at the middle of the screen. */
    val currentPage: Int
        get() {
            val l = layout
            if (l.rects.isEmpty()) return 0
            return when (mode) {
                PageMode.Continuous -> {
                    // the page under the top third, as a reader's eye is
                    val y = (scrollY + viewH * 0.33f) / zoom
                    l.nearestPage((scrollX + middleX) / zoom, y)
                }
                PageMode.SinglePage -> l.nearestPage((scrollX + middleX) / zoom, 0f)
                // the page under the third where the eye starts along the row
                PageMode.Horizontal -> l.nearestPage((scrollX + viewW * (if (rightToLeft) 0.67f else 0.33f)) / zoom, (scrollY + viewH / 2f) / zoom)
            }
        }

    /** The viewport changed size: keep the same spot of the document in view. */
    fun setViewport(w: Float, h: Float) {
        if (w == viewW && h == viewH) return
        val first = viewW == 0f
        if (first) {
            viewW = w
            viewH = h
            // a right-to-left row starts at its right end (#1219)
            if (rightToLeft && mode != PageMode.Continuous) goToPage(0)
            clamp()
        } else resized { viewW = w; viewH = h }
    }

    /** Keep [left] and [right] pixels clear beside every page, with the same spot of the document in view (#1384). */
    fun setSides(left: Float, right: Float) {
        if (left == padLeft && right == padRight) return
        if (viewW == 0f) { padLeft = left; padRight = right } else resized { padLeft = left; padRight = right }
    }

    /** Make [change], which gives the pages another size, and keep the same spot of the document in view. */
    private fun resized(change: () -> Unit) {
        val anchorPage = currentPage
        val l0 = layout
        // measured under the bars, so a document at its start stays there
        val within = if (l0.rects.isNotEmpty()) {
            val r = l0.rects[anchorPage]
            ((scrollY + padTop) / zoom - r.top) / max(1f, r.height)
        } else 0f
        // the same across the page: the spot at the middle of the view, as a share of its width (#963)
        val acrossMiddle = if (l0.rects.isNotEmpty()) {
            val r = l0.rects[anchorPage]
            ((scrollX + viewW / 2f) / zoom - r.left) / max(1f, r.width)
        } else 0.5f
        change()
        if (layout.rects.isNotEmpty()) {
            val r = layout.rects[anchorPage]
            when (mode) {
                PageMode.Continuous -> {
                    scrollY = (r.top + within * r.height) * zoom - padTop
                    scrollX = (r.left + acrossMiddle * r.width) * zoom - viewW / 2f
                }
                PageMode.SinglePage -> { zoom = 1f; scrollX = layout.slotOf(layout.groupOf(anchorPage)) * viewW; scrollY = 0f }
                // the pages are sized to the height: a new size starts the page again from its left
                PageMode.Horizontal -> { zoom = 1f; goToPage(anchorPage) }
            }
        }
        clamp()
    }

    /** Change the layout spacing; scroll stays on the same page. */
    fun setPadding(top: Float, bottom: Float) {
        if (top == padTop && bottom == padBottom) return
        val dy = top - padTop
        padTop = top
        padBottom = bottom
        if (mode == PageMode.Continuous && scrollY > 0f) scrollY += dy * zoom
        clamp()
    }

    fun switchMode(m: PageMode) {
        if (m == mode) return
        val page = currentPage
        mode = m
        zoom = 1f
        goToPage(page)
    }

    /** Fit every page to the width ([on]), keep them to one scale, or decide from the pages (null), staying where the reader is (#524). */
    fun chooseFitEach(on: Boolean?) = keepingPlace { fitEachChoice = on }

    /** Mark the document as a scan the app made (or not), staying where the reader is. */
    fun markMadeScan(scan: Boolean) {
        if (scan != madeScan) keepingPlace { madeScan = scan }
    }

    /**
     * Make [change] to the layout, then put the spot of the page that was at the top of the
     * screen (mid-width, under the bars) back where it was.
     */
    private fun keepingPlace(change: () -> Unit) {
        if (mode != PageMode.Continuous || viewW == 0f || layout.rects.isEmpty()) {
            change()
            return
        }
        val focus = Offset(viewW / 2f, padTop)
        val l = layout
        val page = l.nearestPage((focus.x + scrollX) / zoom, (focus.y + scrollY) / zoom)
        val at = screenToPageUnclamped(page, focus)
        change()
        if (layout === l || at == null) return
        val r = layout.rects[page]
        val s = layout.scaleOf(page)
        scrollX = (r.left + at.x * s) * zoom - focus.x
        scrollY = (r.top + at.y * s) * zoom - focus.y
        clamp()
    }

    /** Show pages [s] side by side, staying on the same page. */
    fun showSpread(s: Spread) {
        if (s == spread) return
        val page = currentPage
        spread = s
        zoom = 1f
        goToPage(page)
    }

    /** Turn to the next ([dir] > 0) or previous spread: two pages at a time when they show two by two. */
    fun turnPage(dir: Int) {
        val l = layout
        if (l.groups.isEmpty()) return
        val g = (l.groupOf(currentPage) + dir).coerceIn(0, l.groups.lastIndex)
        goToPage(l.groups[g].first)
    }

    /**
     * On ([dir] > 0) or back by what a key that turns pages should (#1391): a page, or a screen less
     * a little when the page is taller than the room for it, so no line is skipped.
     */
    fun turnScreen(dir: Int) {
        val l = layout
        if (l.rects.isEmpty()) return
        val room = viewH - padTop - padBottom
        if (mode != PageMode.Continuous || l.rects[currentPage].height * zoom <= room * 1.05f) return turnPage(dir)
        setScroll(scrollX, scrollY + dir * room * 0.9f)
    }

    /** Scroll by a screen delta (a finger moving by [dx], [dy]); returns what was not consumed. */
    fun scrollBy(dx: Float, dy: Float): Offset {
        val ox = scrollX
        val oy = scrollY
        scrollX -= dx
        scrollY -= dy
        clamp()
        noteDirection(ox, oy)
        return Offset(dx + (scrollX - ox), dy + (scrollY - oy))
    }

    /**
     * Zoom in ([steps] > 0) or out by [ZOOM_STEP] a step about [focus], as the zoom buttons, Ctrl
     * and the wheel, and Ctrl and + or − do; a single page back at fit-width settles on its slot.
     */
    fun zoomStep(steps: Int, focus: Offset) {
        zoomTo(zoom + steps * ZOOM_STEP, focus)
        if (mode == PageMode.SinglePage && zoom <= MIN_ZOOM + 0.001f) goToPage(currentPage)
    }

    val canZoomIn: Boolean get() = zoom < maxZoom - 0.001f
    val canZoomOut: Boolean get() = zoom > minZoom + 0.001f

    /** Zoom by [factor] about screen point [focus]. */
    fun zoomBy(factor: Float, focus: Offset) = zoomTo(zoom * factor, focus)

    fun zoomTo(target: Float, focus: Offset) {
        val z = target.coerceIn(minZoom, maxZoom)
        val lx = (focus.x + scrollX) / zoom
        val ly = (focus.y + scrollY) / zoom
        zoom = z
        scrollX = lx * z - focus.x
        scrollY = ly * z - focus.y
        clamp()
    }

    /** Show page [index] from its top (continuous) or by itself (single page). */
    fun goToPage(index: Int, yPoints: Float? = null) {
        val l = layout
        if (l.rects.isEmpty()) return
        val i = index.coerceIn(0, l.rects.lastIndex)
        val r = l.rects[i]
        when (mode) {
            PageMode.Continuous -> {
                val within = yPoints?.let { it * l.scaleOf(i) } ?: 0f
                scrollY = (r.top + within) * zoom - (if (yPoints == null) padTop * zoom.coerceAtMost(1f) else padTop)
            }
            PageMode.SinglePage -> {
                zoom = 1f
                scrollX = l.slotOf(l.groupOf(i)) * viewW
                scrollY = 0f
            }
            PageMode.Horizontal -> {
                // the spread's first page where reading starts: at the left, a margin in, or at the right
                val first = l.rects[l.groups[l.groupOf(i)].first]
                scrollX = if (rightToLeft) (first.right + margin + padRight) * zoom - viewW else (first.left - margin - padLeft) * zoom
            }
        }
        clamp()
    }

    /** Where the reader is, to come back to with [goToPage] (page and points down it at the screen's top). */
    fun spot(): JumpSpot {
        val l = layout
        val page = currentPage
        if (mode != PageMode.Continuous || l.rects.isEmpty()) return JumpSpot(page, 0f)
        val r = l.rects[page]
        val within = (scrollY + padTop) / zoom - r.top
        return JumpSpot(page, (within / l.scaleOf(page)).coerceAtLeast(0f))
    }

    /** Return to [spot]. */
    fun goTo(spot: JumpSpot) = goToPage(spot.page, if (mode == PageMode.Continuous && spot.yPoints > 0f) spot.yPoints else null)

    /** Show the spot [x], [y] (points) of page [index] at the screen's top-left, at [level] zoom (continuous pages). */
    fun showSpot(index: Int, x: Float, y: Float, level: Float) {
        val l = layout
        if (mode != PageMode.Continuous || l.rects.isEmpty() || !x.isFinite() || !y.isFinite() || !level.isFinite()) {
            goToPage(index)
            return
        }
        val i = index.coerceIn(0, l.rects.lastIndex)
        val r = l.rects[i]
        val s = l.scaleOf(i)
        zoom = level.coerceIn(minZoom, maxZoom)
        scrollX = (r.left + x * s) * zoom
        scrollY = (r.top + y * s) * zoom - padTop
        clamp()
    }

    /**
     * Bring [rect] (x0, y0, x1, y1 in points; empty: just the page) of page [index] into view: a
     * place already on screen moves nothing, one above or below comes a third of the way down, and
     * one beside the screen (zoomed in) to its middle. Where pages lie side by side, its page comes first.
     */
    fun reveal(index: Int, rect: List<Float>) {
        if (index !in layout.rects.indices) return
        if (mode != PageMode.Continuous) {
            val page = pageRectOnScreen(index)
            val shown = page.right > 1f && page.left < viewW - 1f
            if (!shown || (mode == PageMode.SinglePage && zoom <= MIN_ZOOM + 0.001f && layout.groupOf(currentPage) != layout.groupOf(index))) goToPage(index)
        }
        if (rect.size < 4) {
            if (mode == PageMode.Continuous && index !in visiblePages()) goToPage(index)
            return
        }
        val a = pageToScreen(index, rect[0], rect[1])
        val b = pageToScreen(index, rect[2], rect[3])
        val dy = if (a.y < padTop || a.y > viewH - padBottom - 40f) a.y - viewH / 3f else 0f
        val dx = when {
            a.x >= -1f && b.x <= viewW + 1f -> 0f
            // wider than the screen: from its start
            b.x - a.x > viewW -> if (a.x < 0f || a.x > viewW / 3f) a.x - viewW / 10f else 0f
            else -> (a.x + b.x - viewW) / 2f
        }
        if (dx != 0f || dy != 0f) setScroll(scrollX + dx, scrollY + dy)
    }

    /** Where single-page mode should rest after a swipe with velocity [vx] (pixels/s). */
    fun snapTarget(vx: Float): Float {
        val page = (scrollX / max(1f, viewW))
        val target = when {
            // a swipe goes to the next (or previous) page even from exactly on a page
            vx < -SNAP_VELOCITY -> floor(page + 1e-3f) + 1f
            vx > SNAP_VELOCITY -> ceil(page - 1e-3f) - 1f
            else -> page.roundToInt().toFloat()
        }
        return target.coerceIn(0f, (layout.groups.size - 1).coerceAtLeast(0).toFloat()) * viewW
    }

    fun setScroll(x: Float, y: Float) {
        val ox = scrollX
        val oy = scrollY
        scrollX = x
        scrollY = y
        clamp()
        noteDirection(ox, oy)
    }

    /** The view scrolled from [fromX], [fromY] to where it is: towards later pages, or earlier ones? */
    private fun noteDirection(fromX: Float, fromY: Float) {
        val moved = when {
            mode == PageMode.Continuous -> scrollY - fromY
            rightToLeft -> fromX - scrollX
            else -> scrollX - fromX
        }
        if (moved != 0f) towardsLater = moved > 0f
    }

    /** Keep the document in view: centred when smaller than the screen, else within its edges. */
    fun clamp() {
        val l = layout
        val cw = l.width * zoom
        val ch = l.height * zoom
        scrollX = if (cw <= viewW) -(viewW - cw) / 2f else scrollX.coerceIn(0f, cw - viewW)
        scrollY = if (ch <= viewH) -(viewH - ch) / 2f else scrollY.coerceIn(0f, ch - viewH)
        if (mode == PageMode.SinglePage && zoom <= 1.001f) scrollY = 0f
    }

    /** Page [i]'s rectangle on screen. */
    fun pageRectOnScreen(i: Int): Rect {
        val r = layout.rects[i]
        return Rect(r.left * zoom - scrollX, r.top * zoom - scrollY, r.right * zoom - scrollX, r.bottom * zoom - scrollY)
    }

    /** The page under screen point [p], in the page's points (top-left origin). */
    fun screenToPage(p: Offset, nearest: Boolean = false): PagePoint? {
        val l = layout
        val lx = (p.x + scrollX) / zoom
        val ly = (p.y + scrollY) / zoom
        val i = l.pageAt(lx, ly) ?: if (nearest && l.rects.isNotEmpty()) l.nearestPage(lx, ly) else return null
        return screenToPageOf(i, p)
    }

    /** Screen point [p] in page [page]'s points, held to the page (a drag that leaves the page). */
    fun screenToPageOf(page: Int, p: Offset): PagePoint? {
        val at = screenToPageUnclamped(page, p) ?: return null
        val size = pages.getOrNull(page) ?: return null
        return PagePoint(page, at.x.coerceIn(0f, size.width), at.y.coerceIn(0f, size.height))
    }

    /**
     * Screen point [p] in page [page]'s points, **not** held to the page: off the page it is
     * outside `0..width` × `0..height`. Ink and the eraser use it, so a pen that leaves the page
     * keeps its real path instead of sliding along the edge.
     */
    fun screenToPageUnclamped(page: Int, p: Offset): PagePoint? {
        val l = layout
        val r = l.rects.getOrNull(page) ?: return null
        if (pages.getOrNull(page) == null) return null
        val s = l.scaleOf(page)
        if (s <= 0f) return null
        val lx = (p.x + scrollX) / zoom
        val ly = (p.y + scrollY) / zoom
        return PagePoint(page, (lx - r.left) / s, (ly - r.top) / s)
    }

    /** Screen position of a point on page [page] given in its points. */
    fun pageToScreen(page: Int, x: Float, y: Float): Offset {
        val l = layout
        val r = l.rects[page]
        val s = l.scaleOf(page)
        return Offset((r.left + x * s) * zoom - scrollX, (r.top + y * s) * zoom - scrollY)
    }

    /** Screen pixels per point on page [page] at the current zoom. */
    fun pixelsPerPoint(page: Int): Float = layout.scaleOf(page) * zoom

    /** Visible pages, plus [extra] screens' worth beyond, in reading order from the current one. */
    fun visiblePages(extra: Float = 0f): IntRange {
        val l = layout
        val mx = viewW * extra
        val my = viewH * extra
        return l.visible((scrollX - mx) / zoom, (scrollY - my) / zoom, (scrollX + viewW + mx) / zoom, (scrollY + viewH + my) / zoom)
    }

    /**
     * What to render for the current view, most wanted first: the visible pages whole, the tiles
     * of the visible area at the current zoom level when zoomed in, then the pages around: those
     * the reader is scrolling to first, nearest first, then those just left.
     */
    fun requests(gen: Long, maxScale: Float): List<ImageRequest> = requests(PageGenerations(gen), maxScale)

    /** [requests] with each page at its own generation ([PageGenerations]). */
    fun requests(gens: PageGenerations, maxScale: Float): List<ImageRequest> {
        if (viewW <= 0f || pages.isEmpty()) return emptyList()
        val out = ArrayList<ImageRequest>()
        val visible = visiblePages()
        for (i in visible) out.add(baseRequest(i, gens.of(i), maxScale))
        for (i in visible) tileLevel(i)?.let { tilesFor(i, gens.of(i), it, maxScale, out) }
        val around = visiblePages(if (zoom < LOWRES_BELOW) 0.5f else 1.5f)
        val later = visible.last + 1..around.last
        val earlier = visible.first - 1 downTo around.first
        for (side in if (towardsLater) listOf(later, earlier) else listOf(earlier, later)) {
            for (i in side) out.add(baseRequest(i, gens.of(i), maxScale).copy(prefetch = true))
        }
        return out
    }

    /** Zoomed far out, whole pages are drawn from half-scale renders ([LOWRES_LEVEL]); many fit on screen. */
    fun baseLevel(): Int = if (zoom < LOWRES_BELOW) LOWRES_LEVEL else 0

    private fun baseRequest(i: Int, gen: Long, maxScale: Float): ImageRequest {
        val level = baseLevel()
        val factor = if (level == LOWRES_LEVEL) 0.5f else 1f
        return ImageRequest(ImageKey(i, gen, level), min(layout.scaleOf(i) * factor, maxScale), null)
    }

    /** 0 at about zoom 1; then one level per half octave of zoom. */
    fun detailLevel(): Int = if (zoom < 1.2f) 0 else ceil(ln(zoom) / ln(LEVEL_STEP)).toInt().coerceAtLeast(1)

    /**
     * The level of the tiles page [i] is drawn with, or null when its whole-page image is sharp
     * enough. That image has at most [WHOLE_PAGE_PIXELS]: on a wide screen a page filling the width
     * has more, so it takes tiles (level 0, the scale it shows at) before any zoom.
     */
    fun tileLevel(i: Int): Int? {
        val level = detailLevel()
        if (level > 0) return level
        val page = pages.getOrNull(i) ?: return null
        val s = pixelsPerPoint(i)
        return if (page.width * s * page.height * s > WHOLE_PAGE_PIXELS * CAP_SLACK) 0 else null
    }

    /** The render scale (pixels per point) of tiles at [level] on page [i]. */
    fun levelScale(i: Int, level: Int, maxScale: Float): Float = min(layout.scaleOf(i) * LEVEL_STEP.pow(level), maxScale)

    private fun tilesFor(i: Int, gen: Long, level: Int, maxScale: Float, out: MutableList<ImageRequest>) {
        val s = levelScale(i, level, maxScale)
        val page = pages[i]
        val pw = ceil(page.width * s).toInt()
        val ph = ceil(page.height * s).toInt()
        val screen = pageRectOnScreen(i)
        // the visible part of the page in its own pixels at scale s
        val k = s / pixelsPerPoint(i)
        val vx0 = max(0f, (0f - screen.left) * k)
        val vy0 = max(0f, (0f - screen.top) * k)
        val vx1 = min(pw.toFloat(), (viewW - screen.left) * k)
        val vy1 = min(ph.toFloat(), (viewH - screen.top) * k)
        if (vx1 <= vx0 || vy1 <= vy0) return
        val cols = (pw + TILE - 1) / TILE
        for (ty in (vy0.toInt() / TILE)..(min(ph - 1, vy1.toInt()) / TILE)) {
            for (tx in (vx0.toInt() / TILE)..(min(pw - 1, vx1.toInt()) / TILE)) {
                val x = tx * TILE
                val y = ty * TILE
                val w = min(TILE, pw - x)
                val h = min(TILE, ph - y)
                if (w <= 0 || h <= 0) continue
                out.add(ImageRequest(ImageKey(i, gen, level, ty * cols + tx), s, TileRect(x.toUInt(), y.toUInt(), w.toUInt(), h.toUInt())))
            }
        }
    }

    companion object {
        /** Fit-width: the least single-page mode zooms to. */
        const val MIN_ZOOM = 1f

        /** How far continuous mode zooms out (a quarter of fit-width). */
        const val ZOOM_OUT_LIMIT = 0.25f

        /** A pinch ending between this and fit-width springs back to fit-width. */
        const val SNAP_TO_FIT = 0.9f

        /** A pinch ending between fit-width and this in single-page mode goes back to fit-width. */
        const val SNAP_BACK_TO_FIT = 1.1f

        /** The most pixels the engine gives a whole-page image (MAX_MOBILE_PAGE_PIXELS in lib.rs, less its 2%). */
        const val WHOLE_PAGE_PIXELS = 4f * 1024f * 1024f * 0.98f

        /** A page may be stretched by this many times its pixels (about 5% each way) before it takes tiles. */
        private const val CAP_SLACK = 1.1f
        const val LOWRES_BELOW = 0.6f
        const val LOWRES_LEVEL = -1
        const val MAX_ZOOM = 10f

        /** What a zoom step adds or takes away (fit-width is 1), as the reference's step. */
        const val ZOOM_STEP = 0.25f
        const val TILE = 512
        const val LEVEL_STEP = 1.4142135f
        private const val SNAP_VELOCITY = 400f
    }
}
