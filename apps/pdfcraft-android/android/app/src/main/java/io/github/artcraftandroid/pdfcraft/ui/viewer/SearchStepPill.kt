package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.roundToInt

/**
 * Find's Previous and Next again, in a floating pill that starts at the bottom of the page, within
 * thumb reach on a tall phone, with "5 of 35" between them (a tap shows every result). Dragged by
 * its grip or anywhere off a button, it stays where it is let go, for the next search too
 * ([ToolPrefs.searchPillX], [ToolPrefs.searchPillY]). It keeps above the keyboard while one is up.
 */
@Composable
fun BoxScope.SearchStepPill(
    visible: Boolean,
    count: String?,
    canStep: Boolean,
    top: Dp,
    bottom: Dp,
    prefs: ToolPrefs,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onShowAll: (() -> Unit)?,
) {
    val c = pdfColors
    val density = LocalDensity.current
    val moveLabel = stringResource(R.string.viewer_search_pill_move)
    AnimatedVisibility(
        visible,
        modifier = Modifier.matchParentSize(),
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(150)),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(start = 12.dp, end = 12.dp, top = top + 12.dp, bottom = bottom + 16.dp)) {
            val areaW = with(density) { maxWidth.toPx() }
            val areaH = with(density) { maxHeight.toPx() }
            var pill by remember { mutableStateOf(IntSize.Zero) }
            // while a finger moves it, the pill follows the finger; else it sits at the kept fractions
            var dragAt by remember { mutableStateOf<Offset?>(null) }
            val freeW = (areaW - pill.width).coerceAtLeast(0f)
            val freeH = (areaH - pill.height).coerceAtLeast(0f)
            val at = dragAt ?: Offset(prefs.searchPillX * freeW, prefs.searchPillY * freeH)
            Row(
                Modifier
                    // physical, as the drag's deltas are: offset {} mirrors in Arabic and the pill ran from the finger (#1016)
                    .absoluteOffset { IntOffset(at.x.coerceIn(0f, freeW).roundToInt(), at.y.coerceIn(0f, freeH).roundToInt()) }
                    .onSizeChanged { pill = it }
                    .height(48.dp)
                    .shadow(4.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .background(c.surfaceRaised)
                    .pointerInput(freeW, freeH) {
                        detectDragGestures(
                            onDragStart = { dragAt = Offset(prefs.searchPillX * freeW, prefs.searchPillY * freeH) },
                            onDragEnd = {
                                dragAt?.let { prefs.updateSearchPill(if (freeW > 0f) it.x / freeW else 0.5f, if (freeH > 0f) it.y / freeH else 1f) }
                                dragAt = null
                            },
                            onDragCancel = { dragAt = null },
                        ) { change, d ->
                            change.consume()
                            val now = (dragAt ?: Offset.Zero) + d
                            dragAt = Offset(now.x.coerceIn(0f, freeW), now.y.coerceIn(0f, freeH))
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp, 48.dp).semantics { contentDescription = moveLabel }, contentAlignment = Alignment.CenterEnd) {
                    Icon(LucideIcons.GripVertical, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                }
                BarIcon(LucideIcons.ChevronLeft, stringResource(R.string.viewer_find_previous), onPrev, enabled = canStep, size = 48.dp, iconSize = 26.dp)
                if (count != null) {
                    val showAll = stringResource(R.string.viewer_search_show_all)
                    Text(
                        count, color = c.text, fontSize = 15.sp, maxLines = 1, textAlign = TextAlign.Center,
                        modifier = (if (onShowAll != null) Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = showAll, role = Role.Button, onClick = onShowAll) else Modifier)
                            .widthIn(min = 56.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 4.dp),
                    )
                }
                BarIcon(LucideIcons.ChevronRight, stringResource(R.string.viewer_find_next), onNext, enabled = canStep, size = 48.dp, iconSize = 26.dp)
                Box(Modifier.size(8.dp, 48.dp))
            }
        }
    }
}
