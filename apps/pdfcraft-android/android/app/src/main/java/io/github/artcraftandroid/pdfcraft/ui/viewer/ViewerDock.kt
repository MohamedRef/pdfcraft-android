package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class ViewerDockEdge(
    @param:StringRes @get:StringRes val title: Int,
    val alignment: Alignment,
    val vertical: Boolean,
) {
    Left(R.string.viewer_dock_left, AbsoluteAlignment.CenterLeft, true),
    Right(R.string.viewer_dock_right, AbsoluteAlignment.CenterRight, true),
    Top(R.string.viewer_dock_top, Alignment.TopCenter, false),
    Bottom(R.string.viewer_dock_bottom, Alignment.BottomCenter, false),
}

/** Uses physical screen sides, including when the app reads right to left. */
internal fun nearestViewerDockEdge(point: Offset, width: Float, height: Float): ViewerDockEdge {
    val x = point.x.coerceIn(0f, width)
    val y = point.y.coerceIn(0f, height)
    return ViewerDockEdge.entries.minBy { edge ->
        when (edge) {
            ViewerDockEdge.Left -> x
            ViewerDockEdge.Right -> width - x
            ViewerDockEdge.Top -> y
            ViewerDockEdge.Bottom -> height - y
        }
    }
}

/** A button of the dock, the 2 dp after it and the 3 dp around them all; the Search button's room at the bottom right. */
private const val DOCK_BUTTON_DP = 48f
private const val DOCK_GAP_DP = 2f
private const val DOCK_EDGE_DP = 3f
internal const val DOCK_SEARCH_ROOM_DP = 56f

/**
 * Where a dock of [buttons] stands on [edge] of a [width] × [height] dp space (left, top, right,
 * bottom): in the middle of its edge, short of the Search button at the bottom right. The box shown
 * while it is dragged is this place, and it is where the dock then lands.
 */
internal fun dockRect(edge: ViewerDockEdge, buttons: Int, width: Float, height: Float): Rect {
    val thick = DOCK_BUTTON_DP + 2 * DOCK_EDGE_DP
    // the handle is as long as a button
    val full = 2 * DOCK_EDGE_DP + (buttons + 1) * DOCK_BUTTON_DP + buttons * DOCK_GAP_DP
    val long = full.coerceAtMost(dockLength(edge, width, height))
    return when (edge) {
        ViewerDockEdge.Left -> Rect(0f, (height - long) / 2f, thick, (height + long) / 2f)
        ViewerDockEdge.Right -> ((height - DOCK_SEARCH_ROOM_DP - long) / 2f).let { Rect(width - thick, it, width, it + long) }
        ViewerDockEdge.Top -> Rect((width - long) / 2f, 0f, (width + long) / 2f, thick)
        ViewerDockEdge.Bottom -> Rect((width - long) / 2f, height - thick, (width + long) / 2f, height)
    }
}

/** The longest a dock on [edge] may be (dp); its buttons scroll past that. */
internal fun dockLength(edge: ViewerDockEdge, width: Float, height: Float): Float = when (edge) {
    ViewerDockEdge.Left, ViewerDockEdge.Right -> height - DOCK_SEARCH_ROOM_DP
    ViewerDockEdge.Top -> width
    ViewerDockEdge.Bottom -> width - 104f
}.coerceAtLeast(0f)

@Composable
internal fun ViewerDock(
    edge: ViewerDockEdge,
    onEdge: (ViewerDockEdge) -> Unit,
    tools: List<QuickTool>,
    onTool: (QuickTool) -> Unit,
    onContents: () -> Unit,
    onBookmarks: () -> Unit,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onReadingColors: () -> Unit,
    onMoreTools: () -> Unit,
    moreToolsOpen: Boolean,
    modifier: Modifier = Modifier,
    contentsTab: ContentsTab? = null,
    sharing: Boolean = false,
    readingColorsOpen: Boolean = false,
    selectedTool: QuickTool? = null,
) {
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    // the edge it would land on if let go now, null while it isn't dragged
    var landing by remember { mutableStateOf<ViewerDockEdge?>(null) }
    val scope = rememberCoroutineScope()
    val settling = remember { arrayOfNulls<Job>(1) }
    val density = LocalDensity.current
    val host = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val colors = pdfColors
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { host[0] = it }) {
        val buttonCount = tools.distinct().size + 5
        val wide = maxWidth.value
        val tall = maxHeight.value
        // the dock on the right stops above the Search button
        val position = Modifier.align(edge.alignment)
            .padding(bottom = if (edge == ViewerDockEdge.Right) DOCK_SEARCH_ROOM_DP.dp else 0.dp)
            .absoluteOffset { IntOffset(dragOffset.x.roundToInt(), dragOffset.y.roundToInt()) }
        landing?.let { target ->
            val at = dockRect(target, buttonCount, wide, tall)
            Box(
                Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(at.left.dp, at.top.dp).size(at.width.dp, at.height.dp)
                    .background(colors.accent.copy(alpha = 0.18f), shape).border(2.dp, colors.accent, shape)
                    .testTag("viewer_dock_landing"),
            )
        }
        fun edgeAt(root: Offset): ViewerDockEdge? = host[0]?.takeIf { it.isAttached }?.let {
            nearestViewerDockEdge(root - it.positionInRoot(), it.size.width.toFloat(), it.size.height.toFloat())
        }
        val surface = position.clip(shape).background(colors.surface).border(1.dp, colors.divider, shape)
        val handle: @Composable () -> Unit = {
            DockHandle(
                vertical = edge.vertical,
                edge = edge,
                onEdge = onEdge,
                onMove = { by, at ->
                    settling[0]?.cancel()
                    dragOffset = by
                    landing = edgeAt(at)
                },
                onRelease = { drop ->
                    val target = edgeAt(drop) ?: edge
                    // from where it was let go to its place on that edge
                    val left = with(density) {
                        (dockRect(edge, buttonCount, wide, tall).topLeft - dockRect(target, buttonCount, wide, tall).topLeft) * this.density
                    } + dragOffset
                    landing = null
                    dragOffset = left
                    onEdge(target)
                    settling[0] = scope.launch {
                        Animatable(left, Offset.VectorConverter).animateTo(Offset.Zero, tween(DOCK_LAND_MS)) { dragOffset = value }
                    }
                },
                onCancel = { dragOffset = Offset.Zero; landing = null },
            )
        }
        val buttons: @Composable () -> Unit = {
            DockButton(LucideIcons.List, R.string.sheet_tab_contents, onContents, contentsTab == ContentsTab.Contents)
            DockButton(LucideIcons.Bookmark, R.string.sheet_tab_bookmarks, onBookmarks, contentsTab == ContentsTab.Bookmarks)
            for (tool in tools.distinct()) DockButton(tool.icon, tool.title, { onTool(tool) }, tool == selectedTool)
            DockButton(LucideIcons.Share2, R.string.common_share, onShare, sharing)
            DockButton(LucideIcons.Glasses, R.string.sheet_view_settings, onReadingColors, readingColorsOpen)
            DockButton(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.MoreTools, R.string.common_tool_more_tools, onMoreTools, moreToolsOpen)
        }
        if (edge.vertical) {
            Column(
                surface.heightIn(max = dockLength(edge, wide, tall).dp).padding(3.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                handle()
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) { buttons() }
            }
        } else {
            Row(
                surface.widthIn(max = dockLength(edge, wide, tall).dp).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                handle()
                Row(
                    Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) { buttons() }
            }
        }

        DockButton(
            LucideIcons.Search, R.string.viewer_find_in_document, onSearch,
            modifier = Modifier.align(AbsoluteAlignment.BottomRight)
                .clip(shape).background(colors.surface).border(1.dp, colors.divider, shape)
                .testTag("viewer_dock_search"),
        )
    }
}

@Composable
private fun DockHandle(
    vertical: Boolean,
    edge: ViewerDockEdge,
    onEdge: (ViewerDockEdge) -> Unit,
    onMove: (by: Offset, at: Offset) -> Unit,
    onRelease: (Offset) -> Unit,
    onCancel: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val move by rememberUpdatedState(onMove)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val label = stringResource(R.string.toolbar_drag_handle)
    val colors = pdfColors
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(48.dp)
                .onGloballyPositioned { coordinates[0] = it }
                .pointerInput(Unit) {
                    var start: Offset? = null
                    var current: Offset? = null
                    detectDragGestures(
                        onDragStart = { at ->
                            start = coordinates[0]?.takeIf { it.isAttached }?.localToRoot(at)
                            current = start
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val point = coordinates[0]?.takeIf { it.isAttached }?.localToRoot(change.position)
                            current = point
                            val origin = start
                            if (point != null && origin != null) move(point - origin, point)
                        },
                        onDragEnd = { current?.let(release) ?: cancel() },
                        onDragCancel = { cancel() },
                    )
                }
                .clickable(role = Role.Button) { menu = true }
                .semantics { contentDescription = label }
                .testTag("viewer_dock_handle"),
            contentAlignment = Alignment.Center,
        ) {
            val width = if (vertical) 24.dp else 4.dp
            val height = if (vertical) 4.dp else 24.dp
            Box(Modifier.size(width, height).background(colors.divider, RoundedCornerShape(2.dp)))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (side in ViewerDockEdge.entries) {
                DropdownMenuItem(
                    text = { Text(stringResource(side.title)) },
                    onClick = { onEdge(side); menu = false },
                    enabled = side != edge,
                )
            }
        }
    }
}

@Composable
private fun DockButton(
    icon: ImageVector,
    @StringRes title: Int,
    onClick: () -> Unit,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = pdfColors
    val label = stringResource(title)
    Box(
        modifier.size(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .viewerToolSelection(selected, RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) colors.toolAccent else colors.icon, modifier = Modifier.size(23.dp))
    }
}

/** With TalkBack: how long the page must rest after a scroll or fling before the dock shows again (#909). */
internal const val DOCK_SCROLL_SETTLE_MS = 200L

/** The dock fades in this fast: it is wanted at once, unlike the slower fade away (#909). */
internal const val DOCK_IN_MS = 120

/** How long the dock takes to its place once it is let go. */
private const val DOCK_LAND_MS = 180

/** What a dock at the left or right edge takes of the page's width: its 8 dp margin, 54 dp of buttons and 4 dp of air (#1384). */
internal val DOCK_SIDE_SPACE = 66.dp

/**
 * The room (dp) the pages leave at the left and right for a dock on [edge] (#1384), so it never
 * covers the start of the lines. A phone held upright ([narrow]) has too little width to give up.
 */
internal fun dockSides(edge: ViewerDockEdge, narrow: Boolean): Pair<androidx.compose.ui.unit.Dp, androidx.compose.ui.unit.Dp> = when {
    narrow -> 0.dp to 0.dp
    edge == ViewerDockEdge.Left -> DOCK_SIDE_SPACE to 0.dp
    edge == ViewerDockEdge.Right -> 0.dp to DOCK_SIDE_SPACE
    else -> 0.dp to 0.dp
}

/** What a dock on the bottom edge covers above the navigation bar: its 8 dp margin and 54 dp of buttons. */
internal val DOCK_BOTTOM_SPACE = 62.dp
