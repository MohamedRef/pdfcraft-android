package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Pages from which the grid has a handle to drag: fewer are a flick or two away. */
internal const val GRID_SCRUBBER_PAGES = 30

/** The first page in view with the handle [fraction] of the way down, [inView] of [count] pages fitting on screen. */
internal fun scrubbedPage(fraction: Float, count: Int, inView: Int): Int =
    (fraction.coerceIn(0f, 1f) * (count - inView).coerceAtLeast(0)).roundToInt()

/**
 * The Pages grid's handle on a long document (#1274): the viewer's page pill at the side, shown
 * while the grid scrolls, dragged to run through the pages. [onHeld] tells while a finger is on it,
 * so the grid doesn't take the same touch for a hold on the page beneath.
 */
@Composable
internal fun BoxScope.PageGridScrubber(grid: LazyGridState, count: Int, onHeld: (Boolean) -> Unit) {
    if (count < GRID_SCRUBBER_PAGES) return
    val c = pdfColors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var dragged by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(grid.isScrollInProgress, dragging) {
        shown = true
        if (!grid.isScrollInProgress && !dragging) {
            delay(1500)
            shown = false
        }
    }
    val inView by remember(grid) { derivedStateOf { grid.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1) } }
    val first by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex } }
    val atEnd by remember(grid) { derivedStateOf { !grid.canScrollForward } }
    val pages by rememberUpdatedState(count)
    val held by rememberUpdatedState(onHeld)
    AnimatedVisibility(shown, modifier = Modifier.align(Alignment.TopEnd), enter = fadeIn(tween(150)), exit = fadeOut(tween(300))) {
        BoxWithConstraints(Modifier.fillMaxHeight().padding(vertical = 8.dp)) {
            val room by rememberUpdatedState(with(density) { (maxHeight - ScrubberTouchHeight).toPx() }.coerceAtLeast(1f))
            val fraction = when {
                dragging -> dragged
                atEnd -> 1f
                else -> (first.toFloat() / (count - inView).coerceAtLeast(1)).coerceIn(0f, 1f)
            }
            val label = stringResource(R.string.viewer_page_of, first + 1, count)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, (fraction * room).roundToInt()) }
                    .height(ScrubberTouchHeight)
                    .widthIn(min = 48.dp)
                    .pointerInput(grid) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            dragged = (grid.firstVisibleItemIndex.toFloat() / (pages - inView).coerceAtLeast(1)).coerceIn(0f, 1f)
                            if (!grid.canScrollForward) dragged = 1f
                            dragging = true
                            held(true)
                            try {
                                verticalDrag(down.id) { change ->
                                    dragged = (dragged + change.positionChange().y / room).coerceIn(0f, 1f)
                                    change.consume()
                                    val to = scrubbedPage(dragged, pages, inView)
                                    scope.launch { grid.scrollToItem(to) }
                                }
                            } finally {
                                dragging = false
                                held(false)
                            }
                        }
                    }
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.CenterEnd,
            ) {
                val shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
                Box(
                    Modifier.height(ScrubberPillHeight).widthIn(min = 52.dp).shadow(2.dp, shape).background(c.surface, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(localNumber(first + 1), color = c.text, fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(start = 12.dp, end = 10.dp))
                }
            }
        }
    }
}
