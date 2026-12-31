package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.ui.undoLabel
import io.github.artcraftandroid.pdfcraft.ui.redoLabel
import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.magnifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.HintToast
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfMotion
import io.github.artcraftandroid.pdfcraft.ui.SheetHost
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val warmReadingFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, .94f, 0f, 0f, 0f,
    0f, 0f, .82f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))

/**
 * The document viewer: the pages, the top bar and the bottom quick toolbar (a tap on the page
 * hides and shows them, with the system bars), the scrubber and its page pill, Find, text
 * selection, the active tool's layer and sub-toolbar, and the sheets.
 */
@Composable
fun ViewerScreen(vm: AppViewModel, doc: OpenDocument, onViewerBack: (() -> Unit)? = null) {
    val c = pdfColors
    val ctl = doc.controller
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val view = LocalView.current
    val context = LocalContext.current
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val studio = io.github.artcraftandroid.pdfcraft.ui.useSidePanels()

    // The system bars go with the viewer's bars.
    val statusBar = vm.settings.statusBarInDocuments
    DisposableEffect(ctl.barsVisible, statusBar, c.dark) {
        val window = (context as? Activity)?.window
        if (window != null) {
            val insets = WindowCompat.getInsetsController(window, view)
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // the status bar stays hidden in the viewer (a black band where the camera is), as the
            // reference's, unless Extra Features shows it with the bars; the navigation bar comes and
            // goes with the viewer's bars
            if (statusBar && ctl.barsVisible) insets.show(WindowInsetsCompat.Type.statusBars()) else insets.hide(WindowInsetsCompat.Type.statusBars())
            if (ctl.barsVisible) insets.show(WindowInsetsCompat.Type.navigationBars()) else insets.hide(WindowInsetsCompat.Type.navigationBars())
            // light status icons on the black band, as the reference has in both themes; shown, they
            // sit on the top bar's colour
            insets.isAppearanceLightStatusBars = statusBar && !c.dark
            insets.isAppearanceLightNavigationBars = !c.dark
        }
        onDispose {
            if (window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // laid out full width with the status bar in documents (#45): what isn't the page keeps clear
    // of a camera at the side
    val cutoutSides = if (statusBar) Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)) else Modifier
    // the bars on their own colour there
    val barSides = if (statusBar) Modifier.background(c.surface).then(cutoutSides) else Modifier

    // The page area starts under the top bar while it shows, and leaves room for the bottom bar.
    val statusPx = maxOf(WindowInsets.statusBars.getTop(density), WindowInsets.displayCutout.getTop(density)).toFloat()
    val navPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val topPx = with(density) { TopBarHeight.toPx() }
    // the quick toolbar grows with a large font setting: the page area leaves room for that too
    var quickExtraPx by remember { mutableIntStateOf(0) }
    val dockPrefs = vm.settings.quickToolbar
    val activeTool = when (ctl.tool) {
        ViewerTool.None -> null
        ViewerTool.Comment -> QuickTool.Comment
        ViewerTool.Markup -> QuickTool.Highlight
        ViewerTool.Draw -> QuickTool.Draw
        ViewerTool.Text -> QuickTool.Text
        ViewerTool.FillSign -> QuickTool.FillSign
        ViewerTool.Edit -> QuickTool.Edit
        ViewerTool.Measure -> QuickTool.Measure
    }
    val sheetTool = when (ctl.sheet) {
        ViewerSheet.NoteMargin -> QuickTool.NoteMargin
        ViewerSheet.ScanEnhance -> QuickTool.ScanEnhance
        ViewerSheet.Redact -> QuickTool.Redact
        ViewerSheet.Accessibility -> QuickTool.Accessibility
        ViewerSheet.OcrConfidence -> QuickTool.OcrReview
        ViewerSheet.Compare -> QuickTool.Compare
        else -> null
    }
    val short = io.github.artcraftandroid.pdfcraft.ui.shortScreen(config.screenWidthDp, config.screenHeightDp)
    val dockOn = dockPrefs.dockEnabled(config.smallestScreenWidthDp, short)
    val dockMode = dockOn && ctl.tool == ViewerTool.None
    // Scrolling puts the dock away until a tap on the page, or the bars coming back, asks for it: it
    // never comes back over the text by itself. With TalkBack, where a tap doesn't reach the page, it
    // comes back once the page rests.
    var dockScrolling by remember(doc) { mutableStateOf(false) }
    val touchExploration = remember(context) { context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    // A touch that brings back the dock hidden by scrolling must not also hide the bars when it
    // turns out to be a tap: it is spent on showing the dock.
    var dockRevealTap by remember(doc) { mutableStateOf(false) }
    LaunchedEffect(doc, dockMode) {
        dockScrolling = false
        if (dockMode && touchExploration?.isTouchExplorationEnabled == true) snapshotFlow { Offset(doc.viewer.scrollX, doc.viewer.scrollY) }.drop(1).collectLatest {
            dockScrolling = true
            dockRevealTap = false
            delay(DOCK_SCROLL_SETTLE_MS)
            dockScrolling = false
        }
    }
    LaunchedEffect(doc, ctl.barsVisible) { if (ctl.barsVisible) dockScrolling = false }
    val dockAway = {
        if (dockMode) {
            dockScrolling = true
            dockRevealTap = false
        }
    }
    val bottomPx = with(density) {
        if (dockMode) 0f else if (ctl.tool == ViewerTool.None) QuickBarHeight.toPx() + quickExtraPx else if (ctl.tool == ViewerTool.Draw) DrawToolbarHeight.toPx() else BottomBarHeight.toPx()
    }
    // keyed on the document too: one opened over another (Create, Combine) has a fresh page view
    // the tab strip under the top bar whenever a document is open (#138), searching too
    // a phone on its side has no height for a strip with one tab (#1385)
    val stripShown = showTabStrip(vm) && !(short && vm.tabs.tabs.size <= 1)
    val stripPx = if (stripShown) with(density) { TabStripHeight.toPx() } else 0f
    LaunchedEffect(doc, ctl.barsVisible, statusPx, navPx, ctl.searching, ctl.tool, vm.settings.readingMode, bottomPx, statusBar, stripPx) {
        val bottomShown = ctl.barsVisible && !ctl.searching && !vm.settings.readingMode
        doc.viewer.setPadding(
            // with the status bar in documents, the page goes up to the top edge once the bars hide
            top = if (ctl.barsVisible) statusPx + topPx + stripPx else if (statusBar) 0f else statusPx,
            bottom = if (bottomShown) bottomPx + navPx else navPx,
        )
    }

    // the pages leave room for the dock at their side; it stays while the bars or the dock hide, so
    // the text never moves sideways under the reader (#1384)
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    val cutoutLeft = if (statusBar) WindowInsets.displayCutout.getLeft(density, layoutDirection).toFloat() else 0f
    val cutoutRight = if (statusBar) WindowInsets.displayCutout.getRight(density, layoutDirection).toFloat() else 0f
    LaunchedEffect(doc, dockOn, dockPrefs.dockEdge, short, config.smallestScreenWidthDp, ctl.presenting, cutoutLeft, cutoutRight) {
        val (left, right) = with(density) {
            dockSides(dockPrefs.dockEdge, narrow = !dockOn || ctl.presenting || (config.smallestScreenWidthDp < 600 && !short)).let { it.first.toPx() to it.second.toPx() }
        }
        doc.viewer.setSides(if (left > 0f) left + cutoutLeft else 0f, if (right > 0f) right + cutoutRight else 0f)
    }

    // Reopen where the reader left off.
    // two pages side by side where the window is wide enough; one page on a narrow one (#152)
    val windowWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val windowHeightDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    LaunchedEffect(doc, vm.settings.spreadPref, vm.settings.spreadAuto, windowWidthDp, windowHeightDp, ctl.panelsWidthDp) {
        val shown = shownSpread(vm.settings.spreadPref, vm.settings.spreadAuto, windowWidthDp, windowHeightDp, windowWidthDp - ctl.panelsWidthDp)
        // the spread shown for this window: whether two pages fit, and automatic two pages (#152)
        io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Viewer, "spread_shown", "doc" to doc.diagNumber, "spread" to shown, "chosen" to vm.settings.spreadPref, "auto" to vm.settings.spreadAuto, "width_dp" to windowWidthDp, "panels_dp" to ctl.panelsWidthDp, "height_dp" to windowHeightDp)
        doc.viewer.showSpread(shown)
    }

    // the reader's saved reading colours, once the engine has the whole document
    LaunchedEffect(doc, doc.info.preparing) {
        if (!doc.info.preparing) vm.settings.applySavedReadingColors(doc)
    }
    // the way the file's pages follow each other (#1219), also once the engine has all of it
    LaunchedEffect(doc, doc.info.preparing) {
        if (!doc.info.preparing) vm.settings.findDirection(doc)
    }

    LaunchedEffect(doc) {
        snapshotFlow { doc.viewer.viewW }.collect { w ->
            if (w > 0f) vm.pendingPage?.let { p ->
                val spot = vm.pendingSpot
                if (spot != null) doc.viewer.showSpot(p, spot.first, spot.second, spot.third) else doc.viewer.goToPage(p)
                vm.pendingPage = null
                vm.pendingSpot = null
            }
            // a library search hit: its page, with the words found there highlighted
            if (w > 0f) vm.study.takePendingSearch(doc.source?.toString())?.let { (_, page, query) ->
                doc.viewer.goToPage(page.coerceIn(0, doc.pageCount - 1))
                if (query.isNotEmpty()) {
                    doc.search.run(query, doc.pageCount, page.coerceIn(0, doc.pageCount - 1)) { first -> showHit(doc, first) }
                    vm.sharing.whenSearchDone(doc)
                    doc.controller.searching = true
                }
            }
        }
    }

    LaunchedEffect(doc) {
        androidx.compose.runtime.withFrameNanos { }
        if (android.util.Log.isLoggable("PdfCraftOpen", android.util.Log.DEBUG))
            android.util.Log.d("PdfCraftOpen", "viewer_frame_ms=${doc.images.elapsedOpenMs()}")
    }

    // The first page renders without waiting for a scan of links across the whole PDF.
    // Cache only visible pages and a small neighborhood as the viewport moves.
    LaunchedEffect(doc) {
        snapshotFlow { doc.info.generation to doc.viewer.visiblePages(extra = 0.5f) }
            .collectLatest { (_, visible) -> vm.loadVisibleLinks(doc, visible) }
    }

    // Opening the document, scrolling and zooming show the scrubber and page pill for a while.
    LaunchedEffect(doc) {
        snapshotFlow { Triple(doc.viewer.scrollX, doc.viewer.scrollY, doc.viewer.zoom) }.collect {
            ctl.lastMoved = SystemClock.uptimeMillis()
        }
    }
    var indicatorVisible by remember { mutableStateOf(false) }
    // read in the effect, not in the composition: it changes with every frame of a scroll, and the
    // whole viewer would be composed again for each
    LaunchedEffect(ctl) {
        snapshotFlow { ctl.lastMoved }.collectLatest { moved ->
            if (moved == 0L) return@collectLatest
            indicatorVisible = true
            delay(ViewerController.INDICATOR_MS)
            indicatorVisible = false
            // scrolling came to a stop: offer the way back after a recent jump again
            ctl.showJumpChip()
        }
    }

    // "‹ Page N" after a jump, for a while; Back goes back through the jumps while it shows.
    var jumpChipVisible by remember { mutableStateOf(false) }
    LaunchedEffect(ctl.jumpChipUntil) {
        val left = ctl.jumpChipUntil - SystemClock.uptimeMillis()
        jumpChipVisible = left > 0
        if (left > 0) {
            delay(left)
            jumpChipVisible = false
        }
    }
    // none of the viewer's Back handlers act while the Pages screen covers it (#923)
    val pagesCover = viewerBackStandsDown(ctl.pagesOpen)
    BackHandler(enabled = !pagesCover && jumpChipVisible && ctl.jumpsVersion >= 0 && ctl.jumps.canGoBack) {
        logBack("jump", doc)
        ctl.jumpBack(doc.viewer)
    }
    // Back ends a presentation before anything else
    BackHandler(enabled = !pagesCover && ctl.presenting) {
        logBack("present", doc)
        vm.sharing.stopPresenting(doc)
    }

    // The hint a tool shows when it starts.
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ctl.tool, ctl.markup) {
        hint = toolHint(ctl.tool, ctl.markup, doc)?.takeIf { vm.settings.toolPrefs.takeToolHint("${ctl.tool}.${if (ctl.tool == ViewerTool.Markup) ctl.markup else ""}") }
        if (hint != null) {
            delay(2500)
            hint = null
        }
    }

    val search = doc.search
    val selection = doc.selection
    val startSearch: () -> Unit = {
        selection.clear()
        ctl.searching = true
        ctl.sheet = ViewerSheet.None
    }
    val shareDocument: () -> Unit = { selection.clear(); ctl.sheet = ViewerSheet.Share }
    // on a desktop, zoom buttons at the bottom right: with the bars, or for a moment when the mouse
    // comes near the corner or the wheel zooms, as the reference has them
    val desktop = remember(config) { isDesktop(context, config) }
    val zoomButtons = remember(doc) { ZoomButtonsState(scope) }
    // links drawn over handwriting get a small badge, so linked notes can be told apart (#334)
    val linkBadges = remember(doc.links, doc.comments) { linkedInkRects(doc.links, doc.comments) }
    LaunchedEffect(ctl.barsVisible) { if (!ctl.barsVisible) zoomButtons.hide() }
    val canvasLook = CanvasLook(background = c.desk, pageShadow = c.pageEdge, invert = ctl.nightMode)

    BackHandler(enabled = !pagesCover && (ctl.searching || ctl.tool != ViewerTool.None || selection.selection != null)) {
        logBack("tool", doc, "tool" to ctl.tool.name.lowercase(), "searching" to ctl.searching, "selection" to (selection.selection != null))
        when {
            selection.selection != null -> selection.clear()
            ctl.searching -> closeSearch(vm, doc)
            else -> vm.leaveTool(doc)
        }
    }

    // The display tint also covers scanned pages. The PDF and its rendered assets are untouched.
    val warmTint = if (ctl.readingColors == ReadingColors.WarmFilter) Modifier.graphicsLayer {
        colorFilter = warmReadingFilter
    } else Modifier
    // a magnifier over the text while a selection handle is dragged, as the reference shows one
    Box(
        Modifier.fillMaxSize().then(warmTint).background(c.desk).magnifier(
            sourceCenter = { selection.magnifierAt ?: Offset.Unspecified },
            magnifierCenter = { selection.magnifierAt?.let { it - Offset(0f, with(density) { 56.dp.toPx() }) } ?: Offset.Unspecified },
            zoom = 1.25f,
            size = androidx.compose.ui.unit.DpSize(120.dp, 44.dp),
            cornerRadius = 22.dp,
        ),
    ) {
        val gesturesForTool = ctl.tool == ViewerTool.None || ctl.tool == ViewerTool.Edit
        if (vm.settings.readingMode) ReadingModeContent(
            vm, doc,
            // the text stays put when the bars hide, as the pages do
            top = with(density) { (statusPx + topPx + stripPx).toDp() },
            bottom = with(density) { doc.viewer.padBottom.toDp() },
            onTap = { ctl.toggleBars() },
        ) else PageCanvas(
            state = doc.viewer,
            images = doc.images,
            generations = doc.pageGenerations,
            look = canvasLook,
            gap = with(density) { (if (c.dark) 3f else 4f).toDp() },
            gesturesEnabled = gesturesForTool,
            onGestureStart = { ctl.autoScroll?.pause(); dockAway() },
            onTap = { p, at ->
                // Fields, comments, edits and selection must remain immediate; no link
                // hydration is allowed to delay those higher-priority interactions.
                when {
                    ctl.autoScroll?.takeTap() == true -> Unit
                    vm.commenting.markupFollowUp != null -> vm.commenting.markupFollowUp = null
                    selection.selection != null -> selection.clear()
                    ctl.tool == ViewerTool.Edit -> vm.editor.editTap(doc, at)
                    // tape and quiz masks lift with a tap (#143)
                    vm.tapStudyMask(doc, at) -> Unit
                    vm.editor.tapField(doc, at) -> Unit
                    vm.commenting.tapComment(doc, at) -> Unit
                    else -> scope.launch {
                        val generation = doc.info.generation
                        // Only unresolved link taps wait for their one page's link table.
                        if (at != null && ctl.tool == ViewerTool.None && at.page !in doc.linkPagesLoaded)
                            vm.loadVisibleLinks(doc, at.page..at.page)
                        if (vm.document !== doc || doc.info.generation != generation) return@launch
                        when {
                            ctl.tool == ViewerTool.None && tapModel3d(doc, at) -> Unit
                            vm.tapLink(doc, at) -> Unit
                            // Reading aloud may jump to a tapped word.
                            vm.sharing.readAloud != null && at != null && ctl.tool == ViewerTool.None -> {
                                val slop = 12f / doc.viewer.pixelsPerPoint(at.page).coerceAtLeast(0.1f) * density.density
                                if (!vm.sharing.readAloudAt(doc, at, slop)) ctl.toggleBars()
                            }
                            doc.viewer.mode == PageMode.SinglePage && doc.viewer.zoom <= 1.01f && edgeTap(p.x, doc.viewer.viewW) != 0 -> {
                                doc.viewer.turnPage(edgeTap(p.x, doc.viewer.viewW) * if (doc.viewer.rightToLeft) -1 else 1)
                                ctl.barsVisible = false
                            }
                            // a page of a saved scan shows alone, with Edit (#513)
                            at != null && ctl.tool == ViewerTool.None && vm.viewerScanEdit.tapPage(doc, at.page) -> Unit
                            // the touch that brought the dock back is not a second tap to hide it
                            dockRevealTap -> dockRevealTap = false
                            else -> ctl.toggleBars()
                        }
                    }
                }
            },
            // the dock comes back the moment a tap lifts, not after the scroll settles and the
            // double tap wait ends (#909)
            onTapUp = {
                ctl.autoScroll?.touched()
                dockRevealTap = false
                if (dockMode && dockScrolling && ctl.barsVisible) {
                    dockScrolling = false
                    dockRevealTap = true
                }
            },
            // a double tap zooms with the bars out of the way, as the reference's does
            onDoubleTap = { if (ctl.tool == ViewerTool.None && !ctl.searching) ctl.barsVisible = false },
            // with no tool out, a mouse drag selects text, as a desktop does
            onMouseSelect = if (ctl.tool == ViewerTool.None) selection::selectSpan else null,
            onMouseHover = { p ->
                val v = doc.viewer
                val corner = with(density) { p.x > v.viewW - ZOOM_CORNER_WIDTH.toPx() && p.y > v.viewH - ZOOM_CORNER_HEIGHT.toPx() }
                if (desktop && corner) zoomButtons.poke()
            },
            onWheelZoom = { if (desktop) zoomButtons.poke() },
            // a right click: a comment's menu, else what a long press gives (a word, a picture, the page menu)
            onSecondaryClick = { p, at ->
                if (at != null && (gesturesForTool && vm.commenting.tapComment(doc, at))) Unit
                else if (at != null && doc.info.preparing) vm.tell(context.getString(R.string.document_preparing))
                else if (at != null && gesturesForTool) scope.launch {
                    val slop = 12f / doc.viewer.pixelsPerPoint(at.page).coerceAtLeast(0.1f) * density.density
                    if (!selection.selectWordAt(at, slop) && ctl.tool == ViewerTool.None && !vm.settings.readingMode) vm.editor.longPressPage(doc, at, p)
                }
            },
            onLongPress = { p, at ->
                // a large file's text can't be read in its first moments: say so
                if (at != null && doc.info.preparing) vm.tell(context.getString(R.string.document_preparing))
                else if (at != null) scope.launch {
                    if (ctl.tool == ViewerTool.None) {
                        if (at.page !in doc.linkPagesLoaded) vm.loadVisibleLinks(doc, at.page..at.page)
                        if (vm.peekLink(doc, at)) return@launch
                    }
                    val slop = 12f / doc.viewer.pixelsPerPoint(at.page).coerceAtLeast(0.1f) * density.density
                    // no word there: a picture, or the page menu, as the reference's long press
                    if (!selection.selectWordAt(at, slop) && ctl.tool == ViewerTool.None && !vm.settings.readingMode) vm.editor.longPressPage(doc, at, p)
                }
            },
            overlay = {
                if (ctl.tool == ViewerTool.None || ctl.tool == ViewerTool.FillSign) drawFieldTints(doc)
                if (!doc.info.commentsHidden) drawNotes(doc, ctl.nightMode, vm.commenting.selectedComment?.takeIf { it.first === doc }?.second)
                drawStudyMasks(doc)
                if (!doc.info.commentsHidden) drawLinkBadges(doc, linkBadges)
                drawModel3dBadges(doc)
                vm.commenting.selectedComment?.takeIf { it.first === doc }?.second?.let { drawCommentSelection(doc, it) }
                vm.sharing.readAloud?.let { drawReadAloud(doc, it) }
                drawSearchHits(doc)
                // the comment list's filters leave these out: veiled so the rest stand out (#155)
                if (!doc.info.commentsHidden && ctl.sheet != ViewerSheet.Comments && ctl.dimmedGeneration == doc.info.generation.toLong()) drawDimmedComments(doc.viewer, ctl.dimmedComments, ctl.nightMode)
                drawSelection(doc)
                vm.commenting.pendingMarkupPreview?.takeIf { it.doc === doc }?.let { drawPendingMarkup(it) }
                drawLinkFlash(doc)
            },
        )
        // a 3D model alive in its box on the page, over the page and under the bars (#1180)
        if (!vm.settings.readingMode) {
            Model3dActivation(doc)
            androidx.compose.runtime.key(doc.id, doc.model3dLive) { Model3dInPlace(vm, doc) }
        }

        // Presenting: taps turn pages and a drag is the laser pointer, over the page alone.
        if (ctl.presenting) {
            PresentationLayer(doc.viewer, ctl.laser, ctl.tempInk) { g ->
                when (g) {
                    PresentGesture.Laser -> ctl.laserStrokes++
                    PresentGesture.Ink -> ctl.inkStrokes++
                    else -> io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Viewer, "present_tap", "doc" to doc.diagNumber, "turn" to g, "page" to doc.viewer.currentPage + 1)
                }
            }
            ExternalPresentation(doc)
        }

        // Tape and quiz (#143): what covers the pages, for TalkBack, and their bars.
        // padBottom leaves the dock out: it floats, and only on the bottom edge is it in their way.
        if (!vm.settings.readingMode)
            StudyLayer(vm, doc, bottom = with(density) { doc.viewer.padBottom.toDp() } +
                if (dockMode && ctl.barsVisible && dockPrefs.dockEdge == ViewerDockEdge.Bottom) DOCK_BOTTOM_SPACE else 0.dp)

        // Ink the pages do not show yet, whatever the tool (#921).
        InkDraftsLayer(vm, doc)
        // The active tool takes the touches over the pages.
        ToolLayer(vm, doc)
        if (ctl.tool == ViewerTool.Edit) EditOverlay(vm, doc)
        if (ctl.tool == ViewerTool.Edit && vm.editor.editMode == EditMode.Link) LinkLayer(vm, doc)
        vm.linksAndMeasure.linkEdit?.takeIf { it.doc === doc }?.let { LinkSheet(vm, it) }
        vm.commenting.textPrompt?.takeIf { it.doc === doc }?.let { TextEntry(vm, it, onDone = vm.commenting::postText) }
        vm.signing.fillTextPrompt?.takeIf { it.doc === doc }?.let { TextEntry(vm, it, onDone = vm.signing::postFillText) }
        vm.editor.addTextPrompt?.takeIf { it.doc === doc }?.let { TextEntry(vm, it, onDone = vm.editor::postAddText) }
        vm.editor.fieldEdit?.takeIf { it.doc === doc }?.let { FieldEditor(vm, it) }
        // a Fill & Sign element can be dragged and, for boxes, resized (a comment's: over its panel, below)
        if (ctl.tool == ViewerTool.FillSign) vm.commenting.selectedFill?.let { c ->
            CommentDragOverlay(doc, c, onMove = { dx, dy -> vm.commenting.moveFill(doc, c, dx, dy) }, onResize = { vm.commenting.resizeFill(doc, c, it) })
        }
        if (ctl.tool == ViewerTool.FillSign) vm.commenting.selectedFill?.let { FillElementMenu(vm, doc, it) }

        // Scrubber and page pill (continuous, three pages or more).
        // the page's number stands beside a dock on its side of the screen, never under it
        val dockShown = dockMode && ctl.barsVisible && !dockScrolling
        val pillEdge = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) ViewerDockEdge.Left else ViewerDockEdge.Right
        Box(Modifier.fillMaxSize().then(cutoutSides)) {
            if (vm.settings.readingMode || ctl.presenting) {
                Unit
            } else if (doc.pageCount >= 3 && doc.viewer.mode == PageMode.SinglePage) {
                HorizontalScrubber(
                    doc = doc,
                    visible = indicatorVisible && !ctl.searching,
                    bottom = with(density) { doc.viewer.padBottom.toDp() } + if (dockShown && dockPrefs.dockEdge == ViewerDockEdge.Bottom) DOCK_BOTTOM_SPACE else 0.dp,
                    onDrag = { ctl.lastMoved = SystemClock.uptimeMillis(); dockAway() },
                    onTap = { ctl.goToPage = true },
                )
            } else if (doc.pageCount >= 3) {
                Scrubber(
                    doc = doc,
                    visible = indicatorVisible && !ctl.searching,
                    top = with(density) { (doc.viewer.padTop).toDp() },
                    bottom = with(density) { (doc.viewer.padBottom).toDp() },
                    side = if (dockShown && dockPrefs.dockEdge == pillEdge) DOCK_SIDE_SPACE else 0.dp,
                    onDrag = { ctl.lastMoved = SystemClock.uptimeMillis(); dockAway() },
                    onTap = { ctl.goToPage = true },
                )
            }

            if (!vm.settings.readingMode && !ctl.searching && ctl.tool == ViewerTool.None) JumpChip(
                doc, visible = jumpChipVisible,
                bottom = with(density) { doc.viewer.padBottom.toDp() },
            )
            if (!vm.settings.readingMode && !ctl.searching && ctl.tool == ViewerTool.None) HeadingsReviewChip(
                doc, bottom = with(density) { doc.viewer.padBottom.toDp() },
            )
            if (!vm.settings.readingMode && !ctl.searching && ctl.sheet != ViewerSheet.Comments && !ctl.commentsPane) CommentFilterChip(doc, top = with(density) { doc.viewer.padTop.toDp() })
            if (!vm.settings.readingMode) {
                AutoScrollBar(
                    vm, doc, free = ctl.tool == ViewerTool.None && ctl.sheet == ViewerSheet.None && !ctl.searching && !ctl.presenting,
                    bottom = with(density) { doc.viewer.padBottom.toDp() }, modifier = Modifier.align(Alignment.BottomCenter),
                )
                TrimMargins(vm, doc, reading = ctl.tool == ViewerTool.None)
                ctl.linkPeek?.let { LinkPeekDialog(vm, doc, it) }
            }
            LectureBar(vm, doc, bottom = with(density) { doc.viewer.padBottom.toDp() }, modifier = Modifier.align(Alignment.BottomCenter))
            if (!vm.settings.readingMode) FocusTimerPill(
                vm, top = with(density) { doc.viewer.padTop.toDp() },
                onOpen = { ctl.sheet = ViewerSheet.FocusTimer },
                modifier = Modifier.align(Alignment.TopStart),
            )

            // Draw mode on the last page: add a page with the notebook's template (blank otherwise)
            if (ctl.tool == ViewerTool.Draw && !vm.settings.readingMode && doc.writable && doc.viewer.currentPage == doc.pageCount - 1) {
                AddPageHandle(
                    bottom = maxOf(96.dp, with(density) { doc.viewer.padBottom.toDp() } + 12.dp),
                    onClick = { vm.study.insertNotebookPage(doc, null) },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            if (desktop && !vm.settings.readingMode) ZoomButtons(
                doc.viewer,
                visible = ctl.tool == ViewerTool.None && !ctl.searching && (ctl.barsVisible || zoomButtons.showing),
                // above the bottom bar when it shows
                bottom = maxOf(122.dp, with(density) { doc.viewer.padBottom.toDp() } + 12.dp),
                onHover = { if (!ctl.barsVisible) zoomButtons.poke() },
                // Left-handed: the physical right corner, away from the writing hand, in any language (#156).
                modifier = Modifier.align(if (vm.settings.toolPrefs.leftHanded) androidx.compose.ui.AbsoluteAlignment.BottomRight else Alignment.BottomEnd),
            )
        }

        // which result is on screen, of how many (still growing, with "…", while the rest of a long
        // document is searched): in the bar, and in the floating Previous / Next below
        val searchCount = when {
            search.hits.isNotEmpty() -> stringResource(
                if (search.running) R.string.viewer_search_count_running else R.string.viewer_search_count,
                (search.current + 1).coerceAtLeast(1), search.hits.size,
            )
            search.running -> stringResource(R.string.viewer_searching)
            else -> null
        }
        // Previous and Next again at the bottom, within thumb reach on a tall phone; drag it anywhere
        SearchStepPill(
            visible = ctl.searching && search.hits.isNotEmpty() && ctl.sheet == ViewerSheet.None,
            count = searchCount,
            canStep = search.hits.size > 1,
            top = with(density) { doc.viewer.padTop.toDp() },
            bottom = with(density) { doc.viewer.padBottom.toDp() },
            prefs = vm.settings.toolPrefs,
            onPrev = { search.step(false)?.let { showHit(doc, it) } },
            onNext = { search.step(true)?.let { showHit(doc, it) } },
            onShowAll = { ctl.sheet = ViewerSheet.SearchResults },
        )

        HintToast(hint)

        // the file's name in a translucent white chip under the top bar for a moment after it opens
        // (80 % white: grey over the desk, near-white over a page, as the reference's)
        // the first document opened shows the first-run tips once (#202)
        LaunchedEffect(doc) { if (vm.settings.toolPrefs.takeFirstRunTips()) vm.tipsOpen = true }
        // The bars.
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            Box(
                Modifier.fillMaxWidth().height(with(density) { statusPx.toDp() })
                    .background(if (!statusBar) Color.Black else if (ctl.barsVisible) c.surface else Color.Transparent),
            )
            AnimatedVisibility(
                ctl.barsVisible,
                enter = slideInVertically(tween(PdfMotion.BARS_MS)) { -it } + fadeIn(tween(PdfMotion.BARS_MS)),
                exit = slideOutVertically(tween(PdfMotion.BARS_MS)) { -it } + fadeOut(tween(PdfMotion.BARS_MS)),
            ) {
              Column {
                Box(barSides) {
                    if (ctl.searching) {
                        // keyed on the query, so Find from a selection (#523) fills a bar that is already open
                        var query by remember(search.query) { mutableStateOf(search.query) }
                        // Replace (#1033): its row under the bar, the replacement, and whether one is running
                        var replaceOpen by remember(doc) { mutableStateOf(false) }
                        var replacement by remember(doc) { mutableStateOf("") }
                        var replacing by remember(doc) { mutableStateOf(false) }
                        // Replace changes the letters as typed, so while it is open only those are hits (#1228),
                        // with the other spellings chosen in its bar
                        LaunchedEffect(doc, replaceOpen) { keepingHit(doc) { search.exact = replaceOpen } }
                        Column {
                        SearchBar(
                            query = query,
                            onQuery = {
                                query = it
                                if (it.isEmpty()) search.clear()
                            },
                            canStep = search.hits.size > 1,
                            onSubmit = { runSearch(vm, doc, query.trim()) },
                            onClear = {
                                query = ""
                                search.clear()
                            },
                            onClose = { closeSearch(vm, doc) },
                            onPrev = { search.step(false)?.let { showHit(doc, it) } },
                            onNext = { search.step(true)?.let { showHit(doc, it) } },
                            // which result is on screen, of how many (still growing, with "…", while
                            // the rest of a long document is searched)
                            count = searchCount,
                            onShowAll = if (search.hits.isNotEmpty()) ({ ctl.sheet = ViewerSheet.SearchResults }) else null,
                            // a tablet keeps them on top too; a phone has them only in the pill (#887)
                            stepButtons = config.smallestScreenWidthDp >= 600,
                            progress = if (search.running && doc.pageCount > 1) search.searched.toFloat() / doc.pageCount else null,
                            progressLabel = if (search.running) stringResource(R.string.viewer_search_progress, search.searched, doc.pageCount) else null,
                            // a document that can't be changed has nothing to replace
                            onReplace = if (doc.info.readOnlyReason == null && !doc.info.preparing) ({ replaceOpen = !replaceOpen }) else null,
                            replaceOpen = replaceOpen,
                        )
                        if (replaceOpen && doc.info.readOnlyReason == null && !doc.info.preparing) {
                            // only what was searched (and is still in the field) is replaced, so
                            // Replace all never rewrites matches that were never shown
                            val find = search.query
                            val run = { page: Int? ->
                                replacing = true
                                replaceText(vm, doc, find, search.spellings.filter { it.chosen }.map { it.text }, replacement, page) { replacing = false }
                            }
                            ReplaceBar(
                                replacement = replacement,
                                onReplacement = { replacement = it },
                                enabled = find.isNotEmpty() && query.trim() == find && !search.running && !replacing && search.hits.isNotEmpty(),
                                spellings = search.spellings,
                                onSpelling = { s -> if (!replacing) keepingHit(doc) { search.choose(s) } },
                                onThisPage = { run(doc.viewer.currentPage + 1) },
                                onAll = { run(null) },
                            )
                        }
                        }
                    } else {
                        val fa = vm.editor.fieldActions
                        if (fa != null) FieldTopBar(fa) else ViewerTopBar(
                            toolActive = ctl.tool != ViewerTool.None,
                            // while drawing, the strokes not yet added have their own undo and redo
                            canUndo = doc.localUndo?.canUndo?.invoke() ?: (doc.info.undo != null),
                            canRedo = doc.localUndo?.canRedo?.invoke() ?: (doc.info.redo != null),
                            onBack = {
                                if (ctl.tool != ViewerTool.None) vm.leaveTool(doc)
                                else if (onViewerBack != null) onViewerBack()
                                else vm.tabs.back()
                            },
                            onUndo = { vm.undo(doc) },
                            onRedo = { vm.redo(doc) },
                            // a held Undo or Redo repeats once the engine has done the last one (#931)
                            undoReady = { doc.stepsSettled() },
                            readingAloud = vm.sharing.readAloud != null,
                            onReadAloud = { vm.sharing.readAloud?.stop() ?: vm.sharing.startReadAloud(doc) },
                            onReader = if (ctl.tool != ViewerTool.None || ctl.presenting) null else ({
                                ctl.sheet = ViewerSheet.None
                                if (vm.settings.readingMode) vm.settings.closeReadingMode(doc)
                                else vm.settings.openReadingMode(doc, flow = true)
                            }),
                            onTypography = if (vm.settings.readingMode) ({
                                ctl.sheet = ViewerSheet.None
                                doc.reader.panel = ReaderPanel.Typography
                            }) else null,
                            onSearch = if (vm.settings.readingMode) ({
                                // Search on the source page so even hits in running headers and
                                // the geometry of each highlight remain exact.
                                doc.reader.resumeAfterSearch = true
                                vm.settings.closeReadingMode(doc)
                                startSearch()
                            }) else if (dockMode) null else startSearch,
                            onShare = if (dockMode && !vm.settings.readingMode && vm.sharing.readAloud == null) null else shareDocument,
                            onMore = { ctl.sheet = if (ctl.sheet == ViewerSheet.More) ViewerSheet.None else ViewerSheet.More },
                            moreOpen = ctl.sheet == ViewerSheet.More,
                            activeTool = activeTool,
                            activeMarkup = ctl.markup.takeIf { ctl.tool == ViewerTool.Markup },
                            undoLabel = if (doc.localUndo != null) stringResource(R.string.viewer_undo_drawing) else doc.info.undoLabel,
                            redoLabel = if (doc.localUndo != null) stringResource(R.string.viewer_undo_drawing) else doc.info.redoLabel,
                            saveState = saveState(doc),
                            onSaveState = { vm.saveNow(doc) },
                            docName = doc.title,
                            onDocName = { selection.clear(); ctl.fileDetailsBack = ViewerSheet.None; ctl.sheet = ViewerSheet.FileDetails },
                            onDocRename = { selection.clear(); ctl.sheet = ViewerSheet.None; ctl.renaming = true },
                            onContents = if (vm.settings.readingMode) ({
                                ctl.sheet = ViewerSheet.None
                                doc.reader.panel = ReaderPanel.Contents
                            }) else if (dockMode) null else ({
                                selection.clear()
                                toggleContentsFromButton(doc)
                            }),
                            contentsOpen = ctl.sheet == ViewerSheet.Bookmarks,
                            showShare = !vm.settings.readingMode && topBarHoldsShare(config.screenWidthDp),
                        )
                }
                }
                if (stripShown) Box(barSides) { TabStrip(vm, doc) }
              }
            }
        }
        // the Read Aloud player takes the bottom bar's place
        // while typing on the page, the bar (with its formatting) rides above the keyboard
        if (vm.sharing.readAloud == null && vm.editor.fieldActions == null) Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).then(if (vm.editor.editing != null) Modifier.imePadding() else Modifier)) {
            vm.tools.success?.let { SuccessBannerView(it, onClose = { vm.tools.success = null }) }
            // edits that can't reach the original: said as soon as there are any, not only on leaving (#191)
            // a chat or mail app's file is only PdfCraft's copy: Save to Downloads puts it in the phone's files (#881)
            if (showOnlyInAppNotice(doc.onlyInApp, doc.onlyInAppNoticeClosed, doc.onlyInAppNoticeSeenBefore)) {
                // shown once: the next file another app sends opens without it (#1079)
                LaunchedEffect(Unit) { vm.settings.markOnlyInAppNoticeSeen() }
                OnlyInAppNotice(onSave = { vm.sharing.saveToDownloads(doc) }, onClose = { doc.onlyInAppNoticeClosed = true })
            } else if (showReadOnlyNotice(doc.writable, doc.source != null, doc.info.dirty || doc.notWrittenBack, doc.readOnlyNoticeClosed)) {
                ReadOnlyNotice(onSaveCopy = { vm.sharing.saveCopyAs(doc) }, onClose = { doc.readOnlyNoticeClosed = true })
            }
            AnimatedVisibility(
                ctl.barsVisible && !ctl.searching && !vm.settings.readingMode && !dockMode,
                enter = slideInVertically(tween(PdfMotion.BARS_MS)) { it } + fadeIn(tween(PdfMotion.BARS_MS)),
                exit = slideOutVertically(tween(PdfMotion.BARS_MS)) { it } + fadeOut(tween(PdfMotion.BARS_MS)),
            ) {
                Column(barSides) {
                    if (ctl.tool == ViewerTool.None) {
                        QuickToolbar(
                            tools = vm.settings.quickToolbar.bar,
                            onTool = { vm.runQuickTool(doc, it) },
                            onMoreTools = { ctl.sheet = if (ctl.sheet == ViewerSheet.MoreTools) ViewerSheet.None else ViewerSheet.MoreTools },
                            moreToolsOpen = ctl.sheet == ViewerSheet.MoreTools,
                            chips = listOf(
                                QuickChip(stringResource(if (vm.settings.isStarred(doc)) R.string.viewer_unstar_file else R.string.viewer_star_file), LucideIcons.Star, ToolHues.combine) { vm.settings.toggleStar(doc) },
                                QuickChip(stringResource(R.string.common_tool_read_aloud), LucideIcons.Headphones, ToolHues.read) { vm.sharing.startReadAloud(doc) },
                                QuickChip(stringResource(R.string.common_tool_create_pdf), QuickTool.Create.icon, ToolHues.create) { vm.runQuickTool(doc, QuickTool.Create) },
                                QuickChip(stringResource(R.string.common_tool_organize), QuickTool.Organize.icon, ToolHues.organize) { vm.runQuickTool(doc, QuickTool.Organize) },
                            ),
                            onExtraHeight = { quickExtraPx = it },
                            selectedTool = sheetTool,
                        )
                    } else if (studio) {
                        // Studio (#1095): the tool's bar floats as a case over the page, not edge to edge
                        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier.widthIn(max = 760.dp)
                                    .shadow(10.dp, RoundedCornerShape(24.dp))
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(c.surface)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) { ToolSubToolbar(vm, doc) }
                        }
                    } else {
                        ToolSubToolbar(vm, doc)
                    }
                }
            }
            // the navigation bar's band stays solid while the bars show (also while searching)
            if (ctl.barsVisible) Box(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(c.navBand))
        }

        AnimatedVisibility(
            visible = dockMode && ctl.barsVisible && !dockScrolling && !ctl.searching && !vm.settings.readingMode &&
                !ctl.presenting && !ctl.pagesOpen && vm.sharing.readAloud == null && vm.editor.fieldActions == null,
            enter = fadeIn(tween(DOCK_IN_MS)),
            exit = fadeOut(tween(PdfMotion.BARS_MS)),
            modifier = Modifier.fillMaxSize().then(cutoutSides)
                .padding(start = 8.dp, end = 8.dp, top = with(density) { doc.viewer.padTop.toDp() } + 8.dp,
                    bottom = with(density) { navPx.toDp() } + 8.dp)
                .palmGuardedTaps(ctl, vm.settings.toolPrefs),
        ) {
            ViewerDock(
                edge = dockPrefs.dockEdge,
                onEdge = dockPrefs::updateDockEdge,
                tools = dockPrefs.bar,
                onTool = { vm.runQuickTool(doc, it) },
                onContents = { selection.clear(); dockContents(doc, ContentsTab.Contents) },
                onBookmarks = { selection.clear(); dockContents(doc, ContentsTab.Bookmarks) },
                onShare = shareDocument,
                onSearch = startSearch,
                onReadingColors = { ctl.sheet = ViewerSheet.ViewSettings },
                onMoreTools = { ctl.sheet = if (ctl.sheet == ViewerSheet.MoreTools) ViewerSheet.None else ViewerSheet.MoreTools },
                moreToolsOpen = ctl.sheet == ViewerSheet.MoreTools,
                contentsTab = if (ctl.overlayOpen || (ctl.contentsPlace == ContentsPlace.Docked && ctl.panelOpen) || ctl.sheet == ViewerSheet.Bookmarks) ctl.contentsTab else null,
                sharing = ctl.sheet == ViewerSheet.Share,
                readingColorsOpen = ctl.sheet == ViewerSheet.ViewSettings,
                selectedTool = sheetTool,
            )
        }

        // The active tool's sheets, over everything.
        ToolSheets(vm, doc)

        // Text selection's menu.
        selection.selection?.let { sel ->
            SelectionHandles(doc, sel)
            // out of the way while a handle is dragged; back where the selection ends
            if (selection.magnifierAt == null) SelectionMenu(vm, doc, sel)
        }
        // the markup just added from that menu: colours, Add note, Delete (#197)
        // and the markup just made with the Highlight tool, above it (#650)
        // never over Present or Read aloud (#741)
        val readingAloud = vm.sharing.readAloud != null
        if (selection.selection == null && !ctl.presenting && !readingAloud) {
            vm.commenting.markupFollowUp?.takeIf { it.doc === doc && (ctl.tool == ViewerTool.None || ctl.tool == ViewerTool.Markup) }
                ?.let { MarkupFollowUpBar(vm, it, above = ctl.tool == ViewerTool.Markup) }
        }
        // another tool, Done on the Highlight tool, Present and Read aloud end it, and it must not
        // come back by an old markup afterwards (#741)
        var followUpTool by remember { mutableStateOf<ViewerTool?>(null) }
        LaunchedEffect(ctl.tool, ctl.presenting, readingAloud) {
            if (markupFollowUpEnds(followUpTool, ctl.tool, ctl.presenting, readingAloud)) vm.commenting.markupFollowUp = null
            followUpTool = ctl.tool
        }

        // Sheets and dialogs.
        SheetHost(ctl.sheet.takeIf { it != ViewerSheet.None }) { sheet ->
            when (sheet) {
                ViewerSheet.More -> MoreSheet(vm, doc)
                ViewerSheet.FileDetails -> FileDetailsSheet(vm, doc)
                ViewerSheet.Backdrops -> BackdropsSheet(vm, doc)
                ViewerSheet.ViewSettings -> ViewSettingsSheet(vm, doc)
                ViewerSheet.Bookmarks -> BookmarksSheet(vm, doc)
                ViewerSheet.TextStyles -> TextStylesSheet(vm, doc)
                ViewerSheet.Attachments -> AttachmentsPanel(vm, doc)
                ViewerSheet.SearchResults -> SearchResultsSheet(doc, onShow = { showHit(doc, it) })
                ViewerSheet.Layers -> LayersSheet(vm, doc)
                ViewerSheet.EditContents -> EditContentsSheet(vm, doc)
                ViewerSheet.HiddenInfo -> HiddenInfoSheet(vm, doc)
                ViewerSheet.Study -> StudySheet(vm, doc)
                ViewerSheet.Comments -> Unit
                ViewerSheet.MoreTools -> MoreToolsSheet(vm, doc)
                ViewerSheet.Signatures -> SignaturesSheet(vm, doc)
                ViewerSheet.ScanEnhance -> ScanEnhanceSheet(vm, doc)
                ViewerSheet.OcrConfidence -> OcrConfidenceReviewSheet(vm, doc)
                ViewerSheet.Share -> ShareSheet(vm, doc)
                ViewerSheet.FocusTimer -> FocusTimerSheet(vm) { ctl.sheet = ViewerSheet.None }
                ViewerSheet.Backups -> VersionHistorySheet(vm, doc) { ctl.sheet = ViewerSheet.None }
                ViewerSheet.Lectures -> LecturesSheet(vm, doc) { ctl.sheet = ViewerSheet.None }
                ViewerSheet.NoteMargin -> NoteMarginSheet(vm, doc, listOf(doc.viewer.currentPage)) { ctl.sheet = ViewerSheet.None }
                ViewerSheet.Redact -> RedactSheet(vm, doc)
                ViewerSheet.Compare -> CompareSheet(vm, doc)
                ViewerSheet.Accessibility -> AccessibilitySheet(vm, doc)
                ViewerSheet.None -> Unit
            }
        }
        // beside the page on a tablet: AdaptiveViewer shows it there (#1384)
        if (ctl.sheet == ViewerSheet.Comments && !ctl.commentsBeside) CommentListScreen(vm, doc)
        if (ctl.renaming) RenameOpenDialog(vm, doc) { ctl.renaming = false }
        vm.docTools.attachPrompt?.takeIf { it.doc === doc }?.let { AttachDialog(vm, it) }
        if (vm.docTools.flattenPrompt === doc) FlattenDialog(vm, doc)
        vm.tools.redact.findings?.let { RedactionAuditDialog(vm, doc, it) }
        vm.editor.pageMenu?.takeIf { it.doc === doc }?.let { PageMenuView(vm, it) }
        if (vm.editor.imageSource?.first === doc) {
            io.github.artcraftandroid.pdfcraft.ui.PdfSheet(onDismiss = { vm.editor.imageSource = null }, dim = true) {
                io.github.artcraftandroid.pdfcraft.ui.SheetTitle(stringResource(R.string.viewer_add_image))
                io.github.artcraftandroid.pdfcraft.ui.SheetRow(LucideIcons.Images, stringResource(R.string.viewer_image_from_photos), { vm.editor.addImageFrom(camera = false) })
                io.github.artcraftandroid.pdfcraft.ui.SheetRow(LucideIcons.Camera, stringResource(R.string.viewer_image_from_camera), { vm.editor.addImageFrom(camera = true) })
                Spacer(Modifier.height(12.dp))
            }
        }
        vm.commenting.notePrompt?.takeIf { it.doc === doc }?.let { NoteSheet(vm, it) }
        vm.commenting.voicePrompt?.takeIf { it.doc === doc }?.let { VoiceSheet(vm, it) }
        if (vm.commenting.micRationale) MicRationaleDialog(vm)
        vm.commenting.selectedComment?.takeIf { it.first === doc }?.let { (_, cm) -> CommentPanel(vm, doc, cm) }
        // over the panel's tap-to-close area, but only where the comment is: drag it to move, corners to resize
        if (ctl.tool == ViewerTool.None && doc.info.allowsAnnotation) {
            vm.commenting.selectedComment?.takeIf { it.first === doc }?.second?.let { c ->
                CommentDragOverlay(doc, c, onMove = { dx, dy -> vm.commenting.moveComment(doc, c, dx, dy) }, onResize = { vm.commenting.resizeComment(doc, c, it) })
            }
        }
        vm.commenting.replyPrompt?.takeIf { it.doc === doc }?.let { ReplySheet(vm, it) }
        vm.sharing.readAloud?.let { ReadAloudBar(vm, doc, it) }
        if (ctl.goToPage) GoToPageDialog(doc, onDismiss = { ctl.goToPage = false })
        if (vm.sharing.shortcutsHelp) ShortcutsDialog(onDismiss = { vm.sharing.shortcutsHelp = false })
        doc.model3dOpen?.let { open -> Model3dScreen(vm, doc, open) { doc.model3dOpen = null } }
        io.github.artcraftandroid.pdfcraft.ui.ScreenOverWhile(ctl.pagesOpen) { PagesScreen(vm, doc, onClose = { ctl.pagesOpen = false }) }
        // a saved scan's page alone, with Edit (#513)
        io.github.artcraftandroid.pdfcraft.ui.ScreenOver(vm.viewerScanEdit.shown?.takeIf { it.first === doc }) { (_, page) -> io.github.artcraftandroid.pdfcraft.ui.ViewerScanPage(vm, doc, page) }
    }
    // which kept scan the PDF was made from, once its information is read (#513)
    LaunchedEffect(doc, doc.info.preparing, doc.info.generation, vm.scanLab.options.editFromViewer) { vm.viewerScanEdit.load(doc) }
}

/** -1 for a tap in the left edge strip, 1 in the right one, else 0 (18 % of the width, at most 150 px). */
fun edgeTap(x: Float, width: Float): Int {
    val strip = minOf(width * 0.18f, 150f)
    return when {
        x < strip -> -1
        x > width - strip -> 1
        else -> 0
    }
}

private fun toolHint(tool: ViewerTool, markup: TextMarkup, doc: OpenDocument): String? = when (tool) {
    ViewerTool.Markup -> when (markup) {
        TextMarkup.Highlight -> text(R.string.viewer_hint_highlight)
        TextMarkup.Underline -> text(R.string.viewer_hint_underline)
        TextMarkup.Strikethrough -> text(R.string.viewer_hint_strikethrough)
        TextMarkup.Squiggly -> text(R.string.viewer_hint_squiggly)
    }
    ViewerTool.Draw -> when (doc.controller.inkShapeMode) {
        InkShapeMode.Polygon -> text(R.string.viewer_hint_polygon)
        InkShapeMode.Polyline -> text(R.string.viewer_hint_polyline)
        else -> text(R.string.viewer_hint_draw)
    }
    ViewerTool.Comment -> if (doc.controller.commentMode == CommentMode.Stamp) text(R.string.viewer_hint_stamp) else text(R.string.viewer_hint_comment)
    ViewerTool.Text -> if (doc.controller.textCallout) text(R.string.viewer_hint_callout) else text(R.string.viewer_hint_text)
    ViewerTool.Measure -> text(R.string.viewer_hint_measure)
    ViewerTool.FillSign -> text(if (doc.info.fields > 0u) R.string.viewer_hint_fill_sign_form else R.string.viewer_hint_fill_sign)
    else -> null
}

/** Run [change], which may take the hit on screen away, and go to the one in its place. */
private fun keepingHit(doc: OpenDocument, change: () -> Unit) {
    val before = doc.search.currentHit
    change()
    doc.search.currentHit?.let { if (it != before) showHit(doc, it) }
}

/**
 * Replace every match of [find], and of its other spellings in [also], with [replacement] (#1033), on [page] (1-based) or in the whole
 * document, with Find's case and whole-word choices, as one undo step; then say how many were
 * replaced and search again so the hits left show. [onSettled] runs when the engine has answered.
 */
internal fun replaceText(vm: AppViewModel, doc: OpenDocument, find: String, also: List<String>, replacement: String, page: Int?, onSettled: () -> Unit) {
    if (find.isEmpty()) return onSettled()
    val search = doc.search
    val args = buildMap<String, Any?> {
        put("find", find)
        if (also.isNotEmpty()) put("also", also)
        put("replace", replacement)
        put("case_sensitive", search.caseSensitive)
        put("whole_words", search.wholeWords)
        put("all", true)
        if (page != null) put("pages", listOf(page))
    }
    vm.runTool(doc, "text_replace", args, onSettled = onSettled) { r ->
        val replaced = r.optInt("replaced")
        val skipped = r.optInt("skipped")
        if (Diag.enabled()) {
            Diag.event(DiagArea.Text, "replace", "scope" to (if (page == null) "all" else "page"), "replaced" to replaced, "skipped" to skipped, "spellings" to also.size,
                "skipped_by" to (r.optJSONObject("skipped_by")?.toString() ?: ""))
        }
        when {
            replaced == 0 -> vm.tell(text(R.string.viewer_replace_nothing))
            skipped > 0 -> vm.tellUndoable(text(R.string.viewer_replaced_skipped, replaced, skipped), doc)
            else -> vm.tellUndoable(text(R.string.viewer_replaced, replaced), doc)
        }
        runSearch(vm, doc, find)
    }
}

internal fun runSearch(vm: AppViewModel, doc: OpenDocument, query: String) {
    if (query.isEmpty()) return
    doc.search.run(query, doc.pageCount, doc.viewer.currentPage) { first -> showHit(doc, first) }
    vm.sharing.whenSearchDone(doc)
}

private fun closeSearch(vm: AppViewModel, doc: OpenDocument) {
    val hit = doc.search.currentHit?.range?.page?.toInt()
    doc.search.clear()
    doc.controller.searching = false
    if (doc.reader.resumeAfterSearch) {
        doc.reader.resumeAfterSearch = false
        doc.pendingPage = hit ?: doc.reader.page.takeIf { it >= 0 }
        vm.settings.openReadingMode(doc, doc.reader.flow)
    }
}

/** Bring a hit into view: its page, with the hit a third of the way down the screen. */
fun showHit(doc: OpenDocument, hit: io.github.artcraftandroid.pdfcraft.core.SearchHit) = doc.viewer.reveal(hit.range.page.toInt(), hit.rects.take(4))

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSearchHits(doc: OpenDocument) {
    val s = doc.search
    if (s.hits.isEmpty()) return
    val visible = doc.viewer.visiblePages()
    val current = s.currentHit
    // #98: hits are in page order, so a frame walks only those of the pages in view
    val hits = s.hits
    for (i in insertionPoint(hits, visible.first - 1) until insertionPoint(hits, visible.last)) {
        val hit = hits[i]
        val page = hit.range.page.toInt()
        val isCurrent = hit === current
        val r = hit.rects
        var k = 0
        while (k + 3 < r.size) {
            val a = doc.viewer.pageToScreen(page, r[k], r[k + 1])
            val b = doc.viewer.pageToScreen(page, r[k + 2], r[k + 3])
            drawRect(
                if (isCurrent) SearchCurrentFill else SearchHitFill,
                topLeft = Offset(a.x - 1f, a.y - 1f),
                size = Size(b.x - a.x + 2f, b.y - a.y + 2f),
            )
            k += 4
        }
    }
}

/** Visual bridge between selection dismissal and the updated native page raster. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPendingMarkup(preview: PendingMarkupPreview) {
    val doc = preview.doc
    val c = preview.color
    val alpha = preview.opacity.coerceIn(0f, 1f)
    for (r in preview.rects) {
        if (r.size != 4 || r.any { !it.isFinite() }) continue
        val a = doc.viewer.pageToScreen(preview.page, r[0], r[1])
        val b = doc.viewer.pageToScreen(preview.page, r[2], r[3])
        if (b.x <= a.x || b.y <= a.y) continue
        when (preview.markup) {
            TextMarkup.Highlight -> drawRect(c.copy(alpha = 0.4f * alpha), a, Size(b.x - a.x, b.y - a.y))
            TextMarkup.Underline -> drawLine(c.copy(alpha = alpha), Offset(a.x, b.y - 1f), Offset(b.x, b.y - 1f), 2f * density)
            TextMarkup.Strikethrough -> drawLine(c.copy(alpha = alpha), Offset(a.x, (a.y + b.y) / 2f), Offset(b.x, (a.y + b.y) / 2f), 2f * density)
            TextMarkup.Squiggly -> drawSquiggle(c.copy(alpha = alpha), a.x, b.x, b.y - 2f * density, 1.5f * density)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelection(doc: OpenDocument) {
    val sel = doc.selection.selection ?: return
    val page = sel.range.page.toInt()
    for (r in sel.rects) {
        val a = doc.viewer.pageToScreen(page, r[0], r[1])
        val b = doc.viewer.pageToScreen(page, r[2], r[3])
        // the reference's light cyan, multiplied so the text stays black
        drawRect(Color(0xFFADE1F5), topLeft = a, size = Size(b.x - a.x, b.y - a.y), blendMode = androidx.compose.ui.graphics.BlendMode.Multiply)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCommentSelection(doc: OpenDocument, c: io.github.artcraftandroid.pdfcraft.core.CommentInfo) {
    if (c.rect.size < 4) return
    val page = c.page.toInt()
    val a = doc.viewer.pageToScreen(page, c.rect[0], c.rect[1])
    val b = doc.viewer.pageToScreen(page, c.rect[2], c.rect[3])
    val dp = density
    when (c.subtype) {
        // marked text shows no frame
        "Highlight", "Underline", "StrikeOut", "Squiggly" -> Unit
        // a note's icon gets a ring: a white gap, then blue, then a thin white edge
        "Text" -> {
            // around the app's bubble, following its shape
            val cx = (a.x + b.x) / 2f
            val cy = (a.y + b.y) / 2f
            val w = NOTE_SELECTED_DP * dp
            drawPath(noteBubble(cx, cy, w + 2 * 1.4f * dp), Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * dp))
            drawPath(noteBubble(cx, cy, w + 2 * 2.8f * dp), Color(0xFF2680EB), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * dp))
            drawPath(noteBubble(cx, cy, w + 2 * 3.85f * dp), Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(0.7f * dp))
        }
        "Sound" -> {
            val center = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f)
            val r = maxOf(b.x - a.x, b.y - a.y) / 2f + 1.4f * dp
            drawCircle(Color.White, r + 1.4f * dp + 0.35f * dp, center, style = androidx.compose.ui.graphics.drawscope.Stroke(0.7f * dp))
            drawCircle(Color(0xFF2680EB), r + 0.7f * dp, center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * dp))
            drawCircle(Color.White, r - 0.7f * dp, center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * dp))
        }
        else -> drawRect(
            Color(0xFF448AFF), topLeft = Offset(a.x - 2f * dp, a.y - 2f * dp), size = Size(b.x - a.x + 4f * dp, b.y - a.y + 4f * dp),
            style = androidx.compose.ui.graphics.drawscope.Stroke(2f * dp),
        )
    }
}

/** A sticky note's icon on screen, whatever the zoom (dp); a selected one is drawn a little smaller inside its ring. */
private const val NOTE_ICON_DP = 21f
private const val NOTE_SELECTED_DP = 19f

/**
 * Sticky notes, drawn by the app at a fixed size as the reference shows them (the renderer leaves
 * them out): a speech bubble, three corners round and the lower right one tight. At rest it is a
 * pale fill in a 2 dp outline of the note's colour, edged in white over a soft shadow; selected,
 * it fills with the colour and shows two white lines of "text".
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNotes(doc: OpenDocument, night: Boolean, selected: io.github.artcraftandroid.pdfcraft.core.CommentInfo?) {
    val dp = density
    val s = NOTE_ICON_DP * dp
    // #98: only the notes of the pages in view (and a little round them, for icons on an edge)
    val visible = doc.viewer.visiblePages(0.1f)
    for (n in doc.comments) {
        val page = n.page.toInt()
        if (page !in visible) continue
        // Hidden/NoView notes are skipped, as every viewer and the page renderer do (#115).
        if (n.subtype != "Text" || n.hidden || n.replyTo != null || n.state != null || n.fillSign || n.rect.size < 4) continue
        val a = doc.viewer.pageToScreen(page, n.rect[0], n.rect[1])
        val b = doc.viewer.pageToScreen(page, n.rect[2], n.rect[3])
        val cx = (a.x + b.x) / 2f
        val cy = (a.y + b.y) / 2f
        if (cx < -s || cy < -s || cx > size.width + s || cy > size.height + s) continue
        val isSelected = selected != null && selected.page == n.page && selected.index == n.index
        fun bubble(inset: Float) = noteBubble(cx, cy, s - 2 * inset)
        val colour = if (night) Color(0xFF212121) else n.color?.let { Color(0xFF000000 or it.toLong()) } ?: Color(0xFFFAD900)
        if (isSelected) {
            val sel = noteBubble(cx, cy, NOTE_SELECTED_DP * dp)
            drawPath(sel, colour)
            for (f in listOf(0.40f, 0.60f)) {
                val y = cy - s / 2f + s * f
                drawLine(Color.White, Offset(cx - s * 0.24f, y), Offset(cx + s * (if (f < 0.5f) 0.22f else 0.02f), y), strokeWidth = 1.5f * dp, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        } else {
            // a soft shadow, the white edge, then the outlined pale bubble
            translate(0.6f * dp, 1.2f * dp) { drawPath(bubble(-0.5f * dp), Color(0x33000000)) }
            drawPath(bubble(-1.5f * dp), Color.White)
            val pale = Color(colour.red * 0.45f + 0.55f, colour.green * 0.45f + 0.55f, colour.blue * 0.45f + 0.55f)
            drawPath(bubble(0f), pale)
            drawPath(bubble(1f * dp), colour, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * dp))
        }
    }
}

/** The note bubble [w] wide centred on ([cx], [cy]): three corners round, the lower right tight. */
private fun noteBubble(cx: Float, cy: Float, w: Float): androidx.compose.ui.graphics.Path {
    val l = cx - w / 2f
    val t = cy - w / 2f
    val round = androidx.compose.ui.geometry.CornerRadius(w / 2f)
    val tight = androidx.compose.ui.geometry.CornerRadius(w * 0.21f)
    return androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(l, t, l + w, t + w, round, round, tight, round)) }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLinkFlash(doc: OpenDocument) {
    val f = doc.linkFlash ?: return
    val a = doc.viewer.pageToScreen(f.page, f.rect[0], f.rect[1])
    val b = doc.viewer.pageToScreen(f.page, f.rect[2], f.rect[3])
    drawRect(Color(0x66B36B2E), topLeft = a, size = Size(b.x - a.x, b.y - a.y))
}

/** A link's area flashing after a tap. */
data class LinkFlash(val page: Int, val rect: FloatArray)

/** The green banner a finished job leaves over the bar: a tick, the message, close, and Undo. */
@Composable
private fun SuccessBannerView(b: io.github.artcraftandroid.pdfcraft.ui.SuccessBanner, onClose: () -> Unit) {
    LaunchedEffect(b) {
        delay(8000)
        onClose()
    }
    Column(Modifier.fillMaxWidth().background(Color(0xFF12805C)).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(LucideIcons.CircleCheck, null, tint = Color.White, modifier = Modifier.padding(top = 2.dp).size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(b.text, color = Color.White, fontSize = 17.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
            BarIcon(LucideIcons.X, stringResource(R.string.viewer_close), onClose, tint = Color.White, size = 40.dp)
        }
        b.undo?.let { undo ->
            Text(
                stringResource(R.string.common_undo), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.End).clickable { onClose(); undo() }.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

/** Whether the viewer says that changes can't be saved to the original (#191). */
internal fun showReadOnlyNotice(writable: Boolean, hasSource: Boolean, edited: Boolean, closed: Boolean): Boolean =
    !writable && hasSource && edited && !closed

/**
 * Whether the viewer says that a chat or mail app's file is in no folder of the phone yet (#881):
 * only for the first such file, until closed (#1079); later ones keep Save to Downloads in the File menu.
 */
internal fun showOnlyInAppNotice(onlyInApp: Boolean, closed: Boolean, seenBefore: Boolean): Boolean = onlyInApp && !closed && !seenBefore

/** Over the bar: the file another app sent is only PdfCraft's copy; Save to Downloads keeps it in the phone's files (#881). */
@Composable
private fun OnlyInAppNotice(onSave: () -> Unit, onClose: () -> Unit) =
    FileNotice(LucideIcons.FileDown, stringResource(R.string.viewer_only_in_app_notice), stringResource(R.string.common_save_downloads), onSave, onClose)

/** Over the bar: changes stay in PdfCraft because the original can't be written; Save a copy keeps them. */
@Composable
private fun ReadOnlyNotice(onSaveCopy: () -> Unit, onClose: () -> Unit) =
    FileNotice(LucideIcons.TriangleAlert, stringResource(R.string.viewer_read_only_notice), stringResource(R.string.common_save_copy), onSaveCopy, onClose)

/** A notice over the bar about where the file is: [message], its [action] and a close button. */
@Composable
private fun FileNotice(icon: androidx.compose.ui.graphics.vector.ImageVector, message: String, action: String, onAction: () -> Unit, onClose: () -> Unit) {
    val c = pdfColors
    Column(Modifier.fillMaxWidth().background(c.surfaceRaised).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(icon, null, tint = c.icon, modifier = Modifier.padding(top = 2.dp).size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(message, color = c.text, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
            BarIcon(LucideIcons.X, stringResource(R.string.viewer_close), onClose, size = 40.dp)
        }
        Text(
            action, color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.End).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onAction).padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }
}

/** The pill under the last page in Draw mode that appends a page like it. */
@Composable
private fun AddPageHandle(bottom: androidx.compose.ui.unit.Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = pdfColors
    val label = stringResource(R.string.notebook_add_page)
    Row(
        modifier.padding(bottom = bottom).height(40.dp)
            .shadow(3.dp, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LucideIcons.Plus, null, tint = c.icon, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = c.label, fontSize = 14.sp)
    }
}
