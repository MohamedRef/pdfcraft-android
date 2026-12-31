package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.selection.toggleable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.material3.minimumInteractiveComponentSize

/** Held this long, a repeating button starts repeating (#931). */
internal const val HOLD_REPEAT_START_MS = 400L
/** The first gap between repeats; each next one is shorter, down to [HOLD_REPEAT_FASTEST_MS]. */
internal const val HOLD_REPEAT_FIRST_GAP_MS = 180L
internal const val HOLD_REPEAT_FASTEST_MS = 60L

/** The gap before repeat number [n] (0 = the first repeat after the start), getting faster as the button stays held. */
internal fun holdRepeatGap(n: Int): Long =
    (HOLD_REPEAT_FIRST_GAP_MS * Math.pow(0.85, n.toDouble())).toLong().coerceAtLeast(HOLD_REPEAT_FASTEST_MS)

/**
 * A button that acts once when pressed and, held, again and again (#931): after
 * [HOLD_REPEAT_START_MS], each repeat waits until [ready] (the previous step is done) and stops
 * when the button is no longer [enabled] (nothing is left), the finger or pen lifts, or it slides
 * off the button. TalkBack and a keyboard get a single click.
 *
 * The hold ends only when the pointer lifts or leaves (#942). The first version waited with
 * `waitForUpOrCancellation`, which also gives up when anything else marks an event of the hold as
 * consumed; on the owner's phone a held Undo then acted once only, with the pen and with a finger.
 * [log] (when set) gets how many steps a hold made and why it ended.
 */
/** Enter, the D-pad's centre or Space lifted on a focused [repeatWhileHeld] button presses it once (#1016). */
internal fun pressKey(e: androidx.compose.ui.input.key.KeyEvent, enabled: Boolean, press: () -> Unit): Boolean {
    val k = e.key
    val pressKey = k == androidx.compose.ui.input.key.Key.Enter || k == androidx.compose.ui.input.key.Key.NumPadEnter ||
        k == androidx.compose.ui.input.key.Key.DirectionCenter || k == androidx.compose.ui.input.key.Key.Spacebar
    if (!pressKey || !enabled) return false
    if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) press()
    return true
}

internal fun Modifier.repeatWhileHeld(
    enabled: Boolean,
    ready: () -> Boolean,
    onHeld: (Boolean) -> Unit,
    log: ((steps: Int, ended: String, pointer: String) -> Unit)? = null,
    /** Whether a held press goes on repeating (default: while [enabled]); a press itself only needs [enabled] (#945). */
    repeats: (() -> Boolean)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val repeatsNow = androidx.compose.runtime.rememberUpdatedState(repeats)
    val enabledNow = androidx.compose.runtime.rememberUpdatedState(enabled)
    val readyNow = androidx.compose.runtime.rememberUpdatedState(ready)
    val clickNow = androidx.compose.runtime.rememberUpdatedState(onClick)
    val heldNow = androidx.compose.runtime.rememberUpdatedState(onHeld)
    val logNow = androidx.compose.runtime.rememberUpdatedState(log)
    this
        .semantics {
            role = Role.Button
            if (!enabled) disabled()
            onClick { if (enabledNow.value) clickNow.value(); enabledNow.value }
        }
        // a keyboard or D-pad presses it as a click would (#1016): the pointer handler below replaces clickable
        .onKeyEvent { e -> pressKey(e, enabledNow.value) { clickNow.value() } }
        .focusable(enabled)
        .pointerInput(Unit) {
            kotlinx.coroutines.coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!enabledNow.value) return@awaitEachGesture
                    down.consume()
                    heldNow.value(true)
                    clickNow.value()
                    var steps = 1
                    var ended = "up"
                    val repeating = launch {
                        kotlinx.coroutines.delay(HOLD_REPEAT_START_MS)
                        var n = 0
                        while (true) {
                            // the step before (an engine undo) must be done, and the bar must show its result
                            while (!readyNow.value()) kotlinx.coroutines.delay(16)
                            kotlinx.coroutines.delay(holdRepeatGap(n++))
                            if (!readyNow.value()) continue
                            if (!enabledNow.value || repeatsNow.value?.invoke() == false) {
                                ended = "end"
                                break
                            }
                            clickNow.value()
                            steps++
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) break
                            if (change.isOutOfBounds(size, extendedTouchPadding)) {
                                ended = "left"
                                break
                            }
                            // a held button keeps its pointer: nothing under it takes the hold over
                            change.consume()
                        }
                    } finally {
                        repeating.cancel()
                        heldNow.value(false)
                        logNow.value?.invoke(steps, ended, down.type.toString().lowercase())
                    }
                }
            }
        }
}

/** Motion for sheets: in rising from below, out dropping away. */
object PdfMotion {
    const val SHEET_IN_MS = 250
    const val SHEET_OUT_MS = 200
    const val BARS_MS = 300
    /** A whole screen coming in or going back (#1061). */
    const val SCREEN_IN_MS = 240
    const val SCREEN_OUT_MS = 200
}

/** +1 when screens further in come from the right, -1 in a right-to-left language (Arabic). */
@Composable
private fun screenEndSide(): Int =
    if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1

/**
 * A full screen over another, shown while [value] is not null (#1061): it slides a little in from
 * the end side and fades in, and on closing slides back and fades out, showing the last value it had.
 * Before this such screens popped in and out at once.
 */
@Composable
fun <T : Any> ScreenOver(value: T?, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    val end = screenEndSide()
    androidx.compose.animation.AnimatedVisibility(
        visible = value != null,
        enter = androidx.compose.animation.slideInHorizontally(tween(PdfMotion.SCREEN_IN_MS, easing = LinearOutSlowInEasing)) { end * it / 10 } +
            fadeIn(tween(PdfMotion.SCREEN_IN_MS, easing = LinearOutSlowInEasing)),
        exit = androidx.compose.animation.slideOutHorizontally(tween(PdfMotion.SCREEN_OUT_MS, easing = FastOutLinearInEasing)) { end * it / 10 } +
            fadeOut(tween(PdfMotion.SCREEN_OUT_MS, easing = FastOutLinearInEasing)),
    ) {
        @Suppress("UNCHECKED_CAST")
        (last[0] as T?)?.let { content(it) }
    }
}

/** [ScreenOver] for a screen open while [open] is true. */
@Composable
fun ScreenOverWhile(open: Boolean, content: @Composable () -> Unit) = ScreenOver(if (open) Unit else null) { content() }

/**
 * A screen that takes the place of another (Home and a document, #1061) fades and slides a little
 * in when it first appears. Only the coming screen moves: the one it replaces is gone already, so
 * no two documents (or a closed one) are ever drawn together.
 */
fun Modifier.screenEntrance(): Modifier = composed {
    val shown = remember { androidx.compose.animation.core.Animatable(0f) }
    val end = screenEndSide()
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(PdfMotion.SCREEN_IN_MS, easing = LinearOutSlowInEasing)) }
    graphicsLayer {
        val t = shown.value
        alpha = t
        translationX = (1f - t) * end * size.width * 0.05f
    }
}

/** An icon button of the bars: a 46 dp target with a 24 dp icon (smaller ones get a 48 dp target), a pressed background when [selected]. */
@Composable
fun BarIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = pdfColors.icon,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 46.dp,
    iconSize: Dp = 24.dp,
    /**
     * Non-null: holding the button repeats [onClick] until it is let go or becomes disabled (#931),
     * each repeat once this says the previous one is done.
     */
    repeatWhenReady: (() -> Boolean)? = null,
    /** With [repeatWhenReady]: told how many steps each hold made and why it ended (#942). */
    onHoldEnded: ((steps: Int, ended: String, pointer: String) -> Unit)? = null,
) {
    var held by remember { mutableStateOf(false) }
    Box(
        modifier
            // a button drawn smaller than the bars' 46 dp still gets a 48 dp target (#124); the bars'
            // own buttons keep their size so a full toolbar still fits a 360 dp phone
            .then(if (size < 46.dp) Modifier.minimumInteractiveComponentSize() else Modifier)
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected || held) pdfColors.pressed else Color.Transparent)
            .then(
                if (repeatWhenReady == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                else Modifier.repeatWhileHeld(enabled, repeatWhenReady, onHeld = { held = it }, log = onHoldEnded, onClick = onClick)
            )
            .semantics {
                contentDescription = description
                // Toggles and the active tool are announced as selected, not only shown by the background.
                if (selected) this.selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.38f), modifier = Modifier.size(iconSize))
    }
}

/** The thin vertical line between groups of a bar. */
@Composable
fun BarDivider(height: Dp = 26.dp) {
    Box(Modifier.width(1.dp).height(height).background(pdfColors.divider))
}

/** Whether the sheet being shown is coming in or going ([SheetHost] sets it). */
private val LocalSheetVisible = staticCompositionLocalOf<MutableTransitionState<Boolean>?> { null }

private class Last<T>(var value: T? = null)

/**
 * Shows [key]'s sheet ([content]; nothing while [key] is null), keeping the last one composed
 * while it animates out, so a sheet closed from anywhere leaves smoothly.
 */
@Composable
fun <T : Any> SheetHost(key: T?, content: @Composable (T) -> Unit) {
    val visible = remember { MutableTransitionState(false) }
    val last = remember { Last<T>() }
    if (key != null) last.value = key
    SideEffect { visible.targetState = key != null }
    val shown = last.value
    if (shown != null && (visible.currentState || visible.targetState)) {
        CompositionLocalProvider(LocalSheetVisible provides visible) { content(shown) }
    }
}

/**
 * A bottom sheet as the reference's viewer uses them: the page stays undimmed behind it (a tap
 * there closes it, as does Back), a drag handle at the top, and it can be pulled down to close.
 * [maxHeightFraction] caps its height as a fraction of the screen.
 */
@Composable
fun PdfSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dim: Boolean = false,
    maxHeightFraction: Float = 0.9f,
    /** Room kept free above the sheet however tall it grows (the viewer's top bar). */
    topReserve: Dp = 0.dp,
    /** Whether the sheet paints the band behind the navigation buttons (not when it sits on a bar). */
    bottomBand: Boolean = true,
    /** The sheet's colour, when not the usual surface (the comment panel's). */
    background: Color? = null,
    /** The strip holding the drag handle (the comment panel's is shorter). */
    handleHeight: Dp = 24.dp,
    /** Whether the sheet is [maxHeightFraction] of the screen tall above the navigation buttons' band. */
    aboveNavBar: Boolean = false,
    /** Whether the sheet always takes its full height (its band then stays at the bottom). */
    fill: Boolean = false,
    /** Whether, on a wide tablet, it opens as a panel down the side rather than from the bottom (Studio layout). */
    sidePanel: Boolean = true,
    /**
     * Whether the sheet scrolls its content when it is taller than the room: a phone on its side or a
     * large font (#1335). A sheet with a list or a scroll of its own leaves this off.
     */
    scrolls: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (sidePanel && useSidePanels()) {
        SidePanel(onDismiss, dim, topReserve, background, scrolls, content)
        return
    }
    val own = remember { MutableTransitionState(false) }
    LaunchedEffect(own) { own.targetState = true }
    val visible = LocalSheetVisible.current ?: own
    BackHandler(enabled = visible.targetState, onBack = onDismiss)
    val scope = rememberCoroutineScope()
    var drag by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val closeLabel = stringResource(R.string.ui_close_sheet)
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(PdfMotion.SHEET_IN_MS)), exit = fadeOut(tween(PdfMotion.SHEET_OUT_MS))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(sheetScrim(dim, androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp, pdfColors.scrim))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                    .semantics { contentDescription = closeLabel },
            )
        }
        val density = LocalDensity.current
        val divider = pdfColors.divider
        val navBand = pdfColors.navBand
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val navBar = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            val maxH = minOf(if (aboveNavBar) maxHeight * maxHeightFraction + navBar else maxHeight * maxHeightFraction, maxHeight - topReserve)
            AnimatedVisibility(
                visible,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(PdfMotion.SHEET_IN_MS, easing = LinearOutSlowInEasing)) { it },
                exit = slideOutVertically(tween(PdfMotion.SHEET_OUT_MS, easing = FastOutLinearInEasing)) { it },
            ) {
                Column(
                    // on a tablet a sheet keeps a readable width, centred (#613)
                    Modifier.widthIn(max = SheetMaxWidth).then(modifier)
                        .fillMaxWidth()
                        .heightIn(max = maxH)
                        .offset { IntOffset(0, drag.roundToInt()) }
                        .onSizeChanged { height = it.height }
                        .background(background ?: pdfColors.surface)
                        .drawBehind { drawRect(divider, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx())) }
                        .pointerInput(Unit) { detectTapGestures() },
                ) {
                    // the handle: drag it (or the sheet's top) down to close
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(handleHeight)
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            if (drag > height / 4f) {
                                                onDismiss()
                                            }
                                            animate(drag, 0f, animationSpec = tween(150)) { v, _ -> drag = v }
                                        }
                                    },
                                    onVerticalDrag = { _, dy -> drag = (drag + dy).coerceAtLeast(0f) },
                                )
                            },
                        contentAlignment = if (handleHeight < 24.dp) Alignment.TopCenter else Alignment.Center,
                    ) {
                        // 8 dp down in a short strip, as the comment panel has it
                        Box(Modifier.padding(top = if (handleHeight < 24.dp) 8.dp else 0.dp).width(42.dp).height(4.dp).clip(CircleShape).background(pdfColors.handle))
                    }
                    Column(Modifier.weight(1f, fill = fill).then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)) { content() }
                    // the band behind the navigation buttons, in the viewer's colour
                    if (bottomBand) Box(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(navBand))
                }
            }
            with(density) { Unit }
        }
    }
}

/**
 * A sheet as the Studio tablet layout opens it (#1095): a panel down the screen's end side, the
 * page beside it still in view and lightly dimmed (a tap there closes it, as do Back and the
 * cross), sliding in from that side. [topReserve] keeps the viewer's top bar clear above it.
 */
@Composable
private fun SidePanel(
    onDismiss: () -> Unit,
    dim: Boolean,
    topReserve: Dp,
    background: Color?,
    scrolls: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val own = remember { MutableTransitionState(false) }
    LaunchedEffect(own) { own.targetState = true }
    val visible = LocalSheetVisible.current ?: own
    BackHandler(enabled = visible.targetState, onBack = onDismiss)
    val closeLabel = stringResource(R.string.ui_close_sheet)
    val c = pdfColors
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(PdfMotion.SHEET_IN_MS)), exit = fadeOut(tween(PdfMotion.SHEET_OUT_MS))) {
            Box(
                Modifier.fillMaxSize()
                    .background(sheetScrim(dim, androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp, c.scrim))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                    .semantics { contentDescription = closeLabel },
            )
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = topReserve),
            enter = androidx.compose.animation.slideInHorizontally(tween(PdfMotion.SHEET_IN_MS, easing = LinearOutSlowInEasing)) { if (rtl) -it else it },
            exit = androidx.compose.animation.slideOutHorizontally(tween(PdfMotion.SHEET_OUT_MS, easing = FastOutLinearInEasing)) { if (rtl) -it else it },
        ) {
            // the panel's width is the person's: its edge drags (#1095)
            val panelMax = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp * 0.6f
            val panelWidth = rememberPaneWidth("side_panel", SidePanelWidth, 320.dp, panelMax)
            Row(Modifier.fillMaxHeight()) {
            PaneDivider(panelWidth, "side_panel", SidePanelWidth, 320.dp, panelMax, fromEnd = true)
            Column(
                Modifier.width(panelWidth.value).fillMaxHeight()
                    .background(background ?: c.surface)
                    .pointerInput(Unit) { detectTapGestures() }
                    .then(if (topReserve == 0.dp) Modifier.safeTopPadding() else Modifier)
                    // the bottom sheet's [modifier] lifts it over a bottom bar; a side panel runs past
                    // that bar, so only the keyboard's room is kept
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    BarIcon(LucideIcons.X, closeLabel, onDismiss)
                }
                Column(Modifier.weight(1f, fill = false).then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)) { content() }
            }
            }
        }
    }
}

/**
 * A tab named by its text, underlined across its own label while chosen; TalkBack hears which one is
 * chosen. For the rows of tabs inside a page.
 */
@Composable
fun UnderlineTab(label: String, chosen: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    Column(Modifier.selectable(selected = chosen, role = Role.Tab, onClick = onClick).padding(horizontal = 8.dp).width(IntrinsicSize.Max)) {
        Text(label, color = if (chosen) c.label else c.text, fontSize = 16.sp, modifier = Modifier.padding(vertical = 12.dp))
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen) c.label else Color.Transparent))
    }
}

/**
 * A row of a sheet: icon, label, then [trailing] (a chevron for drill-in rows). 48 dp tall. With
 * [switched] the whole row is one switch, drawn at the end and announced on or off.
 */
@Composable
fun SheetRow(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    chevron: Boolean = false,
    checked: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    switched: Boolean? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = pdfColors
    val color = tint ?: if (checked) c.accent else c.text
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(
                if (switched != null) Modifier.toggleable(value = switched, enabled = enabled, role = Role.Switch) { onClick() }
                // the tick is only drawn: TalkBack is told too
                else Modifier.clickable(enabled = enabled, onClick = onClick).then(if (checked) Modifier.semantics { selected = true } else Modifier),
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) (tint ?: if (checked) c.accent else c.icon) else c.icon.copy(alpha = 0.38f), modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(9.dp))
        }
        Text(
            label,
            color = if (enabled) color else color.copy(alpha = 0.38f),
            // the reference sets these at 17 sp in a narrower face; 16 sp of Inter matches their width
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 12.5.dp),
        )
        if (switched != null) PdfSwitch(switched, null)
        if (trailing != null) trailing()
        if (checked) Icon(LucideIcons.Check, null, tint = c.accent, modifier = Modifier.size(24.dp))
        if (chevron) Icon(LucideIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(24.dp))
    }
}

/** A sub-sheet's header: a back chevron and a bold title. */
@Composable
fun SheetBackHeader(title: String, onBack: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon(LucideIcons.ChevronLeft, stringResource(R.string.common_back), onBack)
        Spacer(Modifier.width(6.dp))
        Text(title, color = pdfColors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing != null) trailing()
    }
}

/** A sheet's title line. */
@Composable
fun SheetTitle(title: String) {
    Text(title, color = pdfColors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 12.dp))
}

/** A full-width divider line. */
@Composable
fun SheetDivider(inset: Dp = 16.dp, vertical: Dp = 0.dp) {
    Box(Modifier.padding(horizontal = inset, vertical = vertical).fillMaxWidth().height(1.dp).background(pdfColors.divider))
}

/** A divider between groups of rows: the reference leaves 4 dp more either side than a row's own padding. */
@Composable
fun GroupDivider() = SheetDivider(vertical = 4.dp)

/** The hint the reference shows over the page when a tool starts ("Drag across the text to highlight it"). */
@Composable
fun BoxScope.HintToast(text: String?, modifier: Modifier = Modifier, alignment: Alignment = Alignment.Center, corner: androidx.compose.ui.unit.Dp = 4.dp) {
    androidx.compose.animation.AnimatedVisibility(
        visible = text != null,
        modifier = modifier.align(alignment),
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(250)),
    ) {
        val last = remember { Last<String>() }
        if (text != null) last.value = text
        Text(
            last.value ?: "",
            color = pdfColors.onToast,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            // the reference's box: 32 dp tall, 11 dp either side of the text
            modifier = Modifier.clip(RoundedCornerShape(corner)).background(pdfColors.toast).padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

/**
 * A switch drawn as the reference's: a pill track with a round thumb. It announces its on/off state
 * to TalkBack. Pass a null [onChange] when the whole row around it is the toggle, so the row is one
 * focus stop instead of two.
 */
@Composable
fun PdfSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val c = pdfColors
    val track = if (checked) c.accent else if (c.dark) Color(0xFF959595) else Color(0xFFB0B0B0)
    Box(
        modifier
            .size(width = 36.dp, height = 18.dp)
            .clip(CircleShape)
            .background(if (checked) track else Color.Transparent)
            .then(if (checked) Modifier else Modifier.background(Color.Transparent))
            .then(if (onChange != null) Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange) else Modifier),
    ) {
        if (!checked) {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(track.copy(alpha = 0.0f)))
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
        }
        Box(
            Modifier
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 4.dp)
                .size(10.dp)
                .clip(CircleShape)
                .background(if (checked) c.surface else track),
        )
    }
}

/**
 * Top padding for a full screen: the status bar, or the camera cutout while the viewer keeps the
 * status bar hidden.
 */
fun Modifier.safeTopPadding(): Modifier = composed {
    windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))
}

/**
 * A dialog as the reference draws them: a card 51 dp in from the sides with a bold title, the
 * content, then an outlined pill (Cancel) and a filled blue pill (OK) at the right. The screen
 * behind is veiled (lighter in dark mode, darker in light mode).
 */
@Composable
fun PdfDialog(
    onDismiss: () -> Unit,
    title: String?,
    confirm: String?,
    onConfirm: () -> Unit = {},
    confirmEnabled: Boolean = true,
    dismiss: String? = stringResource(R.string.common_cancel),
    onDismissButton: () -> Unit = onDismiss,
    destructive: Boolean = false,
    /** A choice list's card: lighter grey, narrower, no padding of its own. */
    list: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = pdfColors
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // the screen behind is shaded 60 % black, as the reference's dialogs leave it
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        androidx.compose.runtime.SideEffect { window?.setDimAmount(0.6f) }
        Box(Modifier.fillMaxWidth().padding(horizontal = if (list) 68.dp else 51.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (list) (if (c.dark) Color(0xFF424242) else Color.White) else c.surface)
                    .padding(if (list) PaddingValues(vertical = 8.dp) else PaddingValues(24.dp)),
            ) {
                if (title != null) {
                    Text(title, color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                }
                content?.invoke(this)
                if (confirm != null || dismiss != null) {
                    Spacer(Modifier.height(20.dp))
                    // two long labels don't fit side by side on a narrow phone: the second goes under the first
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (dismiss != null) DialogPill(dismiss, filled = false, enabled = true, onClick = onDismissButton)
                        if (confirm != null) DialogPill(confirm, filled = true, enabled = confirmEnabled, red = destructive, onClick = onConfirm)
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogPill(label: String, filled: Boolean, enabled: Boolean, red: Boolean = false, onClick: () -> Unit) {
    val c = pdfColors
    val fill = if (red) c.red else Color(0xFF1473E6)
    Box(
        Modifier.heightIn(min = 42.dp).widthIn(min = 88.dp).clip(RoundedCornerShape(21.dp))
            .then(if (filled) Modifier.background(if (enabled) fill else c.pressed) else Modifier.border(2.dp, c.textSecondary, RoundedCornerShape(21.dp)))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = if (filled) (if (enabled) Color.White else c.textSecondary) else c.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** A dialog's text field: 48 dp tall, outlined (2 dp blue while focused, red when wrong), its hint in italics. */
@Composable
fun PdfField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    password: Boolean = false,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    focus: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val c = pdfColors
    var focused by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(4.dp))
            .border(if (focused || error) 2.dp else 1.dp, if (error) c.red else if (focused) Color(0xFF378EF0) else c.textSecondary, RoundedCornerShape(4.dp))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, color = c.textSecondary, fontSize = 16.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            androidx.compose.foundation.text.BasicTextField(
                value = value, onValueChange = onValue, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = c.text, fontSize = 16.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF378EF0)),
                visualTransformation = if (password && !visible) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                    .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = placeholder },
            )
        }
        if (password) BarIcon(if (visible) LucideIcons.Eye else LucideIcons.EyeOff, stringResource(if (visible) R.string.ui_hide_password else R.string.ui_show_password), { visible = !visible }, size = 48.dp)
        else Spacer(Modifier.width(12.dp))
    }
}

/**
 * A short label under an icon (toolbars, tool tiles), centred, on up to [maxLines] lines that
 * break only between words. A word too wide for the room (a large font size setting) makes the
 * whole label a little smaller, down to [minSize], rather than being split: "Organize pages"
 * read "Organi / ze pa…" at the largest setting.
 */
@Composable
fun WordWrapLabel(
    text: String,
    color: Color,
    size: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    minSize: androidx.compose.ui.unit.TextUnit = 7.sp,
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = androidx.compose.material3.LocalTextStyle.current.merge(
        androidx.compose.ui.text.TextStyle(
            color = color, fontSize = size, lineHeight = lineHeight,
            // joined letters can't be set tighter: Arabic measured with the spacing came out narrower than it is drawn
            letterSpacing = if (joinedLetters(text)) androidx.compose.ui.unit.TextUnit.Unspecified else letterSpacing,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        ),
    )
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val room = constraints.maxWidth
        val scale = remember(text, style, room) {
            val widest = text.split(' ').filter { it.isNotBlank() }
                .maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
            // a little under the exact ratio, so the narrowed word doesn't land a pixel too wide
            if (room == androidx.compose.ui.unit.Constraints.Infinity || widest <= room || widest == 0) 1f
            else (room.toFloat() / widest * 0.97f).coerceAtLeast(minSize.value / size.value)
        }
        Text(
            text, style = style.copy(fontSize = size * scale, lineHeight = lineHeight * scale), maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            // the whole width it has, so a word that fits is never broken by rounding
            modifier = if (constraints.hasBoundedWidth) Modifier.fillMaxWidth() else Modifier,
        )
    }
}


/** Whether [text] is in a script whose letters join, which letter spacing would pull apart or squeeze. */
internal fun joinedLetters(text: String): Boolean =
    text.any { Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }

/**
 * Wide screens (#613): a tablet, or a phone on its side wider than this, gets the side rail and
 * the widths below instead of the phone's layout stretched.
 */
val WideScreenMinWidth = 600.dp

/** The widest a sheet grows (#613): centred over the screen on a tablet. */
val SheetMaxWidth = 560.dp

/**
 * What is drawn behind a sheet (#719): the full scrim when [dim], else nothing on a phone, where the
 * sheet spans the screen and the page stays undimmed behind it. Where the screen is wider than the
 * sheet (a tablet, #613) the bars beside it stay in view but a tap there only closes the sheet, so
 * they are dimmed lightly (half the scrim) instead of looking ready to use: the owner's tablet showed
 * Read aloud's "1.0x" twice and the scan's Save PDF beside its own sheet's.
 */
internal fun sheetScrim(dim: Boolean, screenWidth: androidx.compose.ui.unit.Dp, scrim: Color): Color = when {
    dim -> scrim
    screenWidth > SheetMaxWidth + 32.dp -> scrim.copy(alpha = scrim.alpha * 0.5f)
    else -> Color.Transparent
}

/** The widest a form, a settings page or a tool screen's content grows (#613): a readable column. */
val ReadableMaxWidth = 720.dp

/** The widest Home's lists grow (#613): rows stop stretching across a tablet. */
val ListMaxWidth = 840.dp

/**
 * The Studio tablet layout (#1095): from this width sheets open as a side panel, Home shows a
 * preview pane beside its list and the pens float in a case, rather than the phone's layout
 * stretched. A phone on its side (under 840 dp on most) keeps the phone's sheets.
 */
val StudioMinWidth = 840.dp

/**
 * The width of a resizable Studio column (#1095), [default] until the person drags its divider,
 * then theirs, kept across launches under [key] and held between [min] and [max].
 */
@Composable
fun rememberPaneWidth(key: String, default: Dp, min: Dp, max: Dp): androidx.compose.runtime.MutableState<Dp> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("studio_panes", android.content.Context.MODE_PRIVATE) }
    val state = remember(key) { mutableStateOf(prefs.getFloat(key, default.value).dp) }
    // a narrower window (split screen, rotation) still leaves the other column its room
    val upper = if (max < min) min else max
    if (state.value > upper || state.value < min) state.value = state.value.coerceIn(min, upper)
    return state
}

/**
 * The line between two Studio columns (#1095), with a grip in its middle: drag it to make the
 * column on its start side ([fromEnd] false) or end side ([fromEnd] true, a side panel's edge)
 * wider or narrower, between [min] and [max]; the other column takes the rest as it moves. The
 * width is kept under [key]. A double tap puts it back to [default].
 */
@Composable
fun PaneDivider(width: androidx.compose.runtime.MutableState<Dp>, key: String, default: Dp, min: Dp, max: Dp, fromEnd: Boolean = false) {
    val c = pdfColors
    val density = LocalDensity.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    var dragging by remember { mutableStateOf(false) }
    val upper = if (max < min) min else max
    // the gestures outlive a window resize (rotation, split screen): they read today's bounds
    val upperNow = androidx.compose.runtime.rememberUpdatedState(upper)
    val defaultNow = androidx.compose.runtime.rememberUpdatedState(default)
    fun save() = context.getSharedPreferences("studio_panes", android.content.Context.MODE_PRIVATE).edit().putFloat(key, width.value.value).apply()
    val label = stringResource(R.string.ui_resize_columns)
    Box(
        Modifier.width(PaneDividerTouch).fillMaxHeight()
            .pointerInput(key, fromEnd, rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false; save() },
                    onDragCancel = { dragging = false; save() },
                ) { change, dx ->
                    change.consume()
                    // towards the end widens a start column; a panel on the end side grows the other way
                    val toward = (if (rtl) -dx else dx) * (if (fromEnd) -1 else 1)
                    width.value = (width.value + with(density) { toward.toDp() }).coerceIn(min, upperNow.value)
                }
            }
            .pointerInput(key) { detectTapGestures(onDoubleTap = { width.value = defaultNow.value.coerceIn(min, upperNow.value); save() }) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(if (dragging) 2.dp else 1.dp).fillMaxHeight().background(if (dragging) c.accent else c.divider))
        Box(Modifier.size(width = if (dragging) 6.dp else 4.dp, height = 40.dp).clip(CircleShape).background(if (dragging) c.accent else c.handle))
    }
}

/** How wide a column divider's touch area is (#1095): wide enough for a finger, drawn as a line. */
val PaneDividerTouch = 12.dp

/** How wide a side panel is (#1095). */
val SidePanelWidth = 400.dp

/** Whether the window is wide enough for the Studio tablet layout (#1095). */
@Composable
fun useSidePanels(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp >= StudioMinWidth

/** Whether a window of [widthDp] × [heightDp] is wide but short, as a phone on its side is: height is what it lacks (#1385). */
internal fun shortScreen(widthDp: Int, heightDp: Int): Boolean = heightDp < 480 && widthDp >= 600

/** [shortScreen] for this window. */
@Composable
internal fun isShortScreen(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.let { shortScreen(it.screenWidthDp, it.screenHeightDp) }

/** Whether the window is wide enough for the tablet layout (#613). */
@Composable
fun isWideScreen(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp >= WideScreenMinWidth

/** Cells in a row of Home's grid view (#613): two on a phone, as many 180 dp cells as fit on a wider list. */
fun gridColumns(widthDp: Int): Int = (widthDp / 180).coerceAtLeast(2)
