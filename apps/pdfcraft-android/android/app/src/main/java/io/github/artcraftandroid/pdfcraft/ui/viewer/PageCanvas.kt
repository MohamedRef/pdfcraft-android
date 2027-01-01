package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How the canvas draws pages: their surround and paper, and the page colour mode. */
data class CanvasLook(
    val background: Color,
    val pageShadow: Color,
    /** Draw pages inverted (night mode): white paper becomes black. */
    val invert: Boolean = false,
)

/** Screen pixels a mouse wheel's notch scrolls (the reference's step). */
private const val WHEEL_STEP = 100f

/** How soon after one the wheel may turn another single page. */
private const val WHEEL_TURN_MS = 800L

/**
 * The document view: pages laid out by [state], pinch to zoom, drag and fling to scroll, double
 * tap to zoom in or back out (and [onDoubleTap]), tap for [onTap] (bars), long press for [onLongPress]. [overlay]
 * draws over the pages in screen space (selection, search hits, comments being made). When
 * [gesturesEnabled] is false a tool above takes the touches itself. A mouse wheel scrolls (zooms
 * with Ctrl, then [onWheelZoom]), a mouse drag goes to [onMouseSelect] when there is one, and a
 * hovering mouse to [onMouseHover].
 */
@Composable
fun PageCanvas(
    state: ViewerState,
    images: PageImages,
    generations: PageGenerations,
    look: CanvasLook,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    margin: Dp = 0.dp,
    gesturesEnabled: Boolean = true,
    onTap: (Offset, PagePoint?) -> Unit = { _, _ -> },
    onLongPress: (Offset, PagePoint?) -> Unit = { _, _ -> },
    onDoubleTap: () -> Unit = {},
    /**
     * A finger or pen lifted after a short touch that did not move: called at once, before [onTap],
     * which waits to rule out a double tap. Not called for drags, pinches or long presses.
     */
    onTapUp: () -> Unit = {},
    onGestureStart: () -> Unit = {},
    /** A drag with the mouse's main button: from and to, which may be on another page (text selection). */
    onMouseSelect: ((PagePoint, PagePoint) -> Unit)? = null,
    /** The mouse moved over the pages with no button down (screen position). */
    onMouseHover: (Offset) -> Unit = {},
    /** Ctrl and the wheel zoomed. */
    onWheelZoom: () -> Unit = {},
    /** A right click (the mouse's secondary button pressed and let go without dragging). */
    onSecondaryClick: (Offset, PagePoint?) -> Unit = { _, _ -> },
    overlay: DrawScope.() -> Unit = {},
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    state.gap = with(density) { gap.toPx() }
    state.margin = with(density) { margin.toPx() }
    // device pixels per point beyond which a whole page isn't worth more pixels (tiles take over)
    val maxScale = with(density) { 4.dp.toPx() }
    val flinger = remember { arrayOfNulls<Job>(1) }
    // how fast a fling moves the pages now (pixels/s; 0 at rest), and whether the last touch stopped one
    val flingSpeed = remember { floatArrayOf(0f) }
    val stoppedFling = remember { booleanArrayOf(false) }
    val mouseSelect by rememberUpdatedState(onMouseSelect)
    val mouseHover by rememberUpdatedState(onMouseHover)
    val wheelZoom by rememberUpdatedState(onWheelZoom)
    val secondaryClick by rememberUpdatedState(onSecondaryClick)
    val tapUp by rememberUpdatedState(onTapUp)
    val gestureStart by rememberUpdatedState(onGestureStart)

    // keep the renderers working on what is in view
    LaunchedEffect(state, images, generations) {
        snapshotFlow { Triple(state.zoom, state.scrollX to state.scrollY, state.layout) }.collect {
            images.want(state.requests(generations, maxScale * 4f))
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { s: IntSize -> state.setViewport(s.width.toFloat(), s.height.toFloat()) }
            .pointerInput(state, gesturesEnabled) {
                if (!gesturesEnabled) return@pointerInput
                detectTapGestures(
                    onDoubleTap = { p ->
                        onDoubleTap()
                        flinger[0]?.cancel()
                        val from = state.zoom
                        // zoomed out: back to fit-width; fit-width: in; zoomed in: back to fit-width
                        val to = if (from < 0.99f) 1f else if (from < 1.6f) 2.5f else 1f
                        flinger[0] = scope.launch {
                            val anim = Animatable(from)
                            anim.animateTo(to, tween(DOUBLE_TAP_MS)) { state.zoomTo(value, p) }
                            if (state.mode == PageMode.SinglePage && to <= 1f) state.goToPage(state.currentPage)
                        }
                    },
                    // a touch that stopped a fling only stops it, as in any list
                    onTap = { p -> if (!stoppedFling[0]) onTap(p, state.screenToPage(p)) },
                    onLongPress = { p -> onLongPress(p, state.screenToPage(p)) },
                    onPress = { flinger[0]?.cancel() },
                )
            }
            // a quick lift that did not move, seen without waiting for the double tap timeout and
            // without taking the touch from the gestures above (#909)
            .pointerInput(state, gesturesEnabled) {
                if (!gesturesEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // seen first here, before the gestures below stop the fling
                    stoppedFling[0] = flingSpeed[0] > with(density) { FLING_STOP_SPEED.toPx() }
                    val slop = viewConfiguration.touchSlop
                    val limit = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.size > 1) break
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if ((change.position - down.position).getDistance() > slop) break
                        if (!change.pressed) {
                            if (change.uptimeMillis <= limit) tapUp()
                            break
                        }
                    }
                }
            }
            // a mouse wheel scrolls, a single page turning at its edge, and with Ctrl zooms about
            // the pointer, as the reference's viewer does
            .pointerInput(state) {
                var lastTurn = 0L
                // where the right button went down, for a right click (a drag with it still pans)
                var secondaryAt: Offset? = null
                val slop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        if (event.type == PointerEventType.Move && change.type == PointerType.Mouse && !change.pressed) mouseHover(change.position)
                        if (change.type == PointerType.Mouse) {
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) secondaryAt = change.position
                            else if (event.type == PointerEventType.Move && secondaryAt?.let { (change.position - it).getDistance() > slop } == true) secondaryAt = null
                            else if (event.type == PointerEventType.Release && secondaryAt != null && !event.buttons.isSecondaryPressed) {
                                val at = secondaryAt!!
                                secondaryAt = null
                                secondaryClick(at, state.screenToPage(at))
                            }
                        }
                        if (event.type != PointerEventType.Scroll) continue
                        val d = change.scrollDelta
                        if (d == Offset.Zero) continue
                        flinger[0]?.cancel()
                        gestureStart()
                        when {
                            event.keyboardModifiers.isCtrlPressed -> {
                                state.zoomStep(if (d.y < 0f) 1 else -1, change.position)
                                wheelZoom()
                            }
                            state.mode == PageMode.SinglePage -> {
                                val rest = state.scrollBy(0f, -d.y * WHEEL_STEP)
                                if (rest.y != 0f && change.uptimeMillis - lastTurn > WHEEL_TURN_MS) {
                                    lastTurn = change.uptimeMillis
                                    state.turnPage(if (d.y > 0f) 1 else -1)
                                }
                            }
                            // a row of pages: an up-and-down wheel moves along it
                            state.mode == PageMode.Horizontal && d.x == 0f -> state.scrollBy((if (state.rightToLeft) d.y else -d.y) * WHEEL_STEP, 0f)
                            else -> state.scrollBy(-d.x * WHEEL_STEP, -d.y * WHEEL_STEP)
                        }
                        change.consume()
                    }
                }
            }
            .pointerInput(state, gesturesEnabled) {
                if (!gesturesEnabled) return@pointerInput
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    flinger[0]?.cancel()
                    // a drag with the mouse's main button selects text instead of moving the page; the
                    // right and middle buttons still move it
                    val buttons = currentEvent.buttons
                    val select = mouseSelect
                        ?.takeIf { down.type == PointerType.Mouse && !buttons.isSecondaryPressed && !buttons.isTertiaryPressed }
                        ?.let { f -> state.screenToPage(down.position)?.let { from -> from to f } }
                    if (select != null) {
                        val (from, report) = select
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if ((change.position - down.position).getDistance() > touchSlop) {
                                (state.screenToPage(change.position) ?: state.screenToPageOf(from.page, change.position))?.let { report(from, it) }
                                change.consume()
                            }
                        }
                        return@awaitEachGesture
                    }
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var moved = Offset.Zero
                    var zoomed = 1f
                    var started = false
                    var pinched = false
                    var centroid = down.position
                    var lastChange: PointerInputChange = down
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val zoomChange = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (!started) {
                            moved += pan
                            zoomed *= zoomChange
                            if (moved.getDistance() > touchSlop || abs(1f - zoomed) * size.width / 2f > touchSlop) {
                                started = true
                                gestureStart()
                            }
                        }
                        if (started) {
                            if (pressed.size > 1) {
                                pinched = true
                                val c = event.calculateCentroid()
                                centroid = c
                                if (zoomChange != 1f) state.zoomBy(zoomChange, c)
                            }
                            if (pan != Offset.Zero) state.scrollBy(pan.x, pan.y)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        lastChange = pressed.first()
                        tracker.addPosition(lastChange.uptimeMillis, lastChange.position)
                    }
                    if (!started) return@awaitEachGesture
                    val v = tracker.calculateVelocity()
                    val velocity = if (pinched) Offset.Zero else Offset(v.x, v.y)
                    val rest = if (pinched) state.pinchRest() else null
                    flinger[0] = scope.launch {
                        if (rest != null) {
                            val anim = Animatable(state.zoom)
                            anim.animateTo(rest, tween(DOUBLE_TAP_MS)) { state.zoomTo(value, centroid) }
                            // a single page back at fit-width comes to rest on its own slot
                            if (state.mode == PageMode.SinglePage) settle(state, Offset.Zero, density.density) {}
                        } else {
                            try {
                                settle(state, velocity, density.density) { flingSpeed[0] = it }
                            } finally {
                                flingSpeed[0] = 0f
                            }
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // read the image version so arrivals redraw
            images.version
            drawRect(look.background)
            drawPages(state, images, generations, look, maxScale * 4f)
            overlay()
        }
    }
}

/** After a gesture: fling (with decay, its [speed] reported), or in single-page mode come to rest on a page. */
internal suspend fun settle(state: ViewerState, velocity: Offset, density: Float, speed: (Float) -> Unit) {
    if (state.mode == PageMode.SinglePage && state.zoom <= 1.01f) {
        val target = state.snapTarget(velocity.x)
        val anim = Animatable(state.scrollX)
        anim.animateTo(target, spring(stiffness = 600f), initialVelocity = -velocity.x) { state.setScroll(value, 0f) }
        return
    }
    if (velocity.getDistance() >= 50f) fling(state, velocity, density, speed)
    // zoomed in, a move past the page's edge doesn't stop between two pages
    state.zoomedRest()?.let { target ->
        Animatable(state.scrollX).animateTo(target, spring(stiffness = 600f)) { state.setScroll(value, state.scrollY) }
    }
}

private suspend fun fling(state: ViewerState, velocity: Offset, density: Float, speed: (Float) -> Unit) {
    val anim: Animatable<Offset, AnimationVector2D> = Animatable(Offset.Zero, Offset.VectorConverter)
    var last = Offset.Zero
    try {
        anim.animateDecay(velocity, splineBasedDecay(androidx.compose.ui.unit.Density(density))) {
            val d = value - last
            last = value
            val left = state.scrollBy(d.x, d.y)
            // the decay gives NaN for an axis that was flung at exactly 0
            val now = this.velocity
            speed(maxOf(if (now.x.isNaN()) 0f else abs(now.x), if (now.y.isNaN()) 0f else abs(now.y)))
            // stop at the ends instead of decaying against them
            if (d.getDistance() > 0.5f && (d - left).getDistance() < 0.01f) throw FlingEnded()
        }
    } catch (_: FlingEnded) {
        // nothing left to scroll that way
    }
    speed(0f)
}

/** Ends a fling's animation from inside its frame. */
private class FlingEnded : CancellationException("at the edge")

/** A touch on pages moving faster than this stops them and is not a tap; slower, they look at rest. */
private val FLING_STOP_SPEED = 60.dp

private fun DrawScope.drawPages(state: ViewerState, images: PageImages, gens: PageGenerations, look: CanvasLook, maxScale: Float) {
    for (i in state.visiblePages()) {
        val r = state.pageRectOnScreen(i)
        // a thin shadow line around the paper, as a printed page on a grey desk
        drawRect(look.pageShadow, topLeft = Offset(r.left - 1f, r.top - 1f), size = Size(r.width + 2f, r.height + 2f))
        drawRect(if (look.invert) Color.Black else Color.White, topLeft = r.topLeft, size = r.size)
        val gen = gens.of(i)
        val base = images.get(ImageKey(i, gen, state.baseLevel())) ?: images.get(ImageKey(i, gen, 0)) ?: images.latestBase(i)
        if (base != null) {
            drawImageIn(base, r, look.invert)
            images.reportFirstDraw()
        }
        val level = state.tileLevel(i)
        if (level != null) {
            val s = state.levelScale(i, level, maxScale)
            val k = state.pixelsPerPoint(i) / s
            // every tile of this page at this level that is ready
            val page = state.pages[i]
            val cols = (kotlin.math.ceil(page.width * s).toInt() + ViewerState.TILE - 1) / ViewerState.TILE
            val rows = (kotlin.math.ceil(page.height * s).toInt() + ViewerState.TILE - 1) / ViewerState.TILE
            val vx0 = ((0f - r.left) / k).coerceAtLeast(0f).toInt() / ViewerState.TILE
            val vy0 = ((0f - r.top) / k).coerceAtLeast(0f).toInt() / ViewerState.TILE
            val vx1 = ((size.width - r.left) / k).toInt() / ViewerState.TILE
            val vy1 = ((size.height - r.top) / k).toInt() / ViewerState.TILE
            // While a tile of this level is missing, the sharp tiles of the levels the zoom came from
            // stand in under it. Each is placed by its own scale, so it lies where it was cut from.
            val missing = (vy0..minOf(vy1, rows - 1)).any { ty ->
                (vx0..minOf(vx1, cols - 1)).any { tx -> images.get(ImageKey(i, gen, level, ty * cols + tx)) == null }
            }
            if (missing) {
                for (t in images.otherLevelTiles(i, gen, level)) {
                    val dst = tileRectOnScreen(r, state.pixelsPerPoint(i) / t.scale, t.x, t.y, t.bitmap.width, t.bitmap.height)
                    if (dst.right > 0f && dst.bottom > 0f && dst.left < size.width && dst.top < size.height) drawImageIn(t, dst, look.invert)
                }
            }
            for (ty in vy0..minOf(vy1, rows - 1)) for (tx in vx0..minOf(vx1, cols - 1)) {
                // An older generation's tile stands in while this one renders, as the page does,
                // rather than dropping to the blurry whole-page image after every edit.
                val t = images.get(ImageKey(i, gen, level, ty * cols + tx)) ?: images.latestTile(i, level, ty * cols + tx) ?: continue
                // a tile cut at another scale (the layout changed, #524) covers another part of the page
                if (!sameScale(t.scale, s)) continue
                val dst = tileRectOnScreen(r, k, t.x, t.y, t.bitmap.width, t.bitmap.height)
                drawImageIn(t, dst, look.invert)
            }
        }
    }
}

/** Where a tile cut at [x], [y] of a page lies on screen: the page at [page], [k] screen pixels per tile pixel. */
internal fun tileRectOnScreen(page: Rect, k: Float, x: Int, y: Int, width: Int, height: Int): Rect =
    Rect(page.left + x * k, page.top + y * k, page.left + (x + width) * k, page.top + (y + height) * k)

/** Night Mode: each pixel becomes inverted grey (255 − the mean of R, G and B), as the reference draws pages. */
private const val THIRD = -1f / 3f

/** Night Mode's colour matrix (rows R, G, B, A; the fifth column in 0…255). [nightColor] is the same for one colour. */
internal val NIGHT_INVERT_MATRIX = floatArrayOf(
    THIRD, THIRD, THIRD, 0f, 255f,
    THIRD, THIRD, THIRD, 0f, 255f,
    THIRD, THIRD, THIRD, 0f, 255f,
    0f, 0f, 0f, 1f, 0f,
)

/** Night Mode for a page image, and for everything else that shows a page's image (the zoom pad, the live eraser). */
internal val nightInvertFilter by lazy {
    androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(NIGHT_INVERT_MATRIX))
}

private fun DrawScope.drawImageIn(img: PageImage, dst: Rect, invert: Boolean) {
    val l = dst.left.roundToInt()
    val t = dst.top.roundToInt()
    drawImage(
        img.bitmap,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(img.bitmap.width, img.bitmap.height),
        dstOffset = IntOffset(l, t),
        dstSize = IntSize((dst.right.roundToInt() - l).coerceAtLeast(1), (dst.bottom.roundToInt() - t).coerceAtLeast(1)),
        filterQuality = FilterQuality.Medium,
        colorFilter = if (invert) nightInvertFilter else null,
    )
}

private const val DOUBLE_TAP_MS = 250
