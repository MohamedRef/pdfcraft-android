package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.TabPolicy
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Keep the existing reader, gestures, selection overlays and tool sheets inside one viewport.
 * On a tablet the side panel (Pages, Contents, Bookmarks) is docked beside the page, never over
 * it, or slides over the page in a window too narrow to dock it; folded, a strip at the side
 * opens it on one of its tabs (#659). Where it goes is [contentsPlace]. Split view, Reading Mode
 * and the full Pages organizer keep the plain viewer; a phone keeps the sheet.
 */
@Composable
fun AdaptiveViewer(vm: AppViewModel, doc: OpenDocument, onViewerBack: (() -> Unit)? = null) {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val place = contentsPlace(
        configuration.screenWidthDp,
        configuration.smallestScreenWidthDp,
        isDesktop(context, configuration),
    )
    val ctl = doc.controller
    // Present is the page alone: no strip or panel beside it on a tablet (#742)
    val dockEnabled = vm.settings.quickToolbar.dockEnabled(configuration.smallestScreenWidthDp)
    val pageAlone = vm.tabs.splitting || vm.settings.readingMode || ctl.pagesOpen || ctl.presenting
    // side by side in split view each document has about half the window: automatic two pages go by that (#1420)
    val halved = vm.tabs.splitting && !vm.settings.readingMode && !ctl.presenting && TabPolicy.sideBySide(configuration.screenWidthDp, configuration.screenHeightDp)
    // the comments' list beside the page (#1384); the contents come over it where all three don't fit
    val beside = !pageAlone && commentsFitBeside(configuration.screenWidthDp, configuration.smallestScreenWidthDp, isDesktop(context, configuration))
    val comments = beside && ctl.commentsPane
    val shown = when {
        pageAlone -> ContentsPlace.Sheet
        comments && place == ContentsPlace.Docked && !contentsFitWithComments(configuration.screenWidthDp) -> ContentsPlace.Overlay
        else -> place
    }
    val docked = shown == ContentsPlace.Docked && ctl.panelOpen
    // with the movable toolbar on, its own buttons open the panel: no strip
    val strip = !docked && !dockEnabled && shown != ContentsPlace.Sheet
    // More > Comments opens the list beside the page where it fits, and over it where it stops fitting
    LaunchedEffect(beside, ctl.sheet) {
        if (beside && ctl.sheet == ViewerSheet.Comments) { ctl.sheet = ViewerSheet.None; ctl.commentsPane = true }
        else if (!beside && !pageAlone && ctl.commentsPane) { ctl.commentsPane = false; ctl.sheet = ViewerSheet.Comments }
    }
    // the top bar's Contents button opens the panel where there is one, the sheet where there is not (#647, #659)
    SideEffect {
        ctl.contentsPlace = shown
        ctl.commentsBeside = beside
        ctl.panelsWidthDp = (if (docked) SidePanelContentsWidth.value.toInt() else if (strip) CONTENTS_STRIP_WIDTH_DP else 0) + (if (comments) COMMENTS_PANE_WIDTH_DP else 0) +
            (if (halved) configuration.screenWidthDp / 2 else 0)
        ctl.windowWidthDp = configuration.screenWidthDp
        ctl.windowSmallestWidthDp = configuration.smallestScreenWidthDp
    }
    LaunchedEffect(shown) { if (shown != ContentsPlace.Overlay) ctl.overlayOpen = false }
    val closeOverlay = { ctl.overlayOpen = false }
    Box(Modifier.fillMaxSize()) {
        // Keep ViewerScreen at one composition call site across breakpoint changes. Moving it
        // between compact/expanded branches discards remembered uncommitted ink and tool state.
        Row(Modifier.fillMaxSize()) {
            if (docked || strip) {
                if (docked) {
                    SidePanel(vm, doc, onCollapse = { ctl.panelOpen = false }, onChosen = null)
                } else {
                    ContentsStrip(onOpen = { tab -> openContents(doc, "strip", tab) })
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(pdfColors.divider))
            }
            // split view (#139) keeps ViewerScreen at the same call site, the second pane beside it
            Box(Modifier.weight(1f).fillMaxHeight()) { SplitLayout(vm, doc) { ViewerScreen(vm, doc, onViewerBack) } }
            if (comments) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(pdfColors.divider))
                Box(Modifier.width(COMMENTS_PANE_WIDTH_DP.dp).fillMaxHeight()) { CommentListScreen(vm, doc, beside = true) }
            }
        }
        if (shown == ContentsPlace.Overlay) {
            BackHandler(enabled = ctl.overlayOpen && !viewerBackStandsDown(ctl.pagesOpen)) { logBack("overlay", doc); closeOverlay() }
            // a tap on the page around the panel closes it, and goes no further (#659)
            AnimatedVisibility(ctl.overlayOpen, enter = fadeIn(), exit = fadeOut()) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = closeOverlay),
                )
            }
            val fromStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1 else -1
            AnimatedVisibility(
                ctl.overlayOpen,
                enter = slideInHorizontally { fromStart * it },
                exit = slideOutHorizontally { fromStart * it },
            ) {
                SidePanel(vm, doc, onCollapse = closeOverlay, onChosen = closeOverlay)
            }
        }
    }
}

/** The tag of the folded panel's strip icon for [tab], for layout tests (#659). */
internal fun contentsStripTag(tab: ContentsTab) = "contents_strip_" + tab.name.lowercase()

/**
 * The folded side panel (#659): a strip at the side of the page with one icon for each of the
 * panel's tabs, so one tap at the side opens it where the reader wants it. The icons sit at the
 * middle of the side, where a hand holding the tablet reaches.
 */
@Composable
internal fun ContentsStrip(onOpen: (ContentsTab) -> Unit) {
    Column(
        Modifier.width(CONTENTS_STRIP_WIDTH_DP.dp).fillMaxHeight().background(pdfColors.surface),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        for (t in listOf(ContentsTab.Pages, ContentsTab.Contents, ContentsTab.Bookmarks)) {
            val label = stringResource(
                when (t) {
                    ContentsTab.Contents -> R.string.sheet_tab_contents
                    ContentsTab.Bookmarks -> R.string.sheet_tab_bookmarks
                    ContentsTab.Pages -> R.string.pages_title
                },
            )
            BarIcon(contentsTabIcon(t), label, onClick = { onOpen(t) }, modifier = Modifier.testTag(contentsStripTag(t)), size = 48.dp)
        }
    }
}

/** The side panel's width with the pages' short rows, and with the contents' or bookmarks' titles (#647). */
internal val SidePanelPagesWidth = 204.dp
internal val SidePanelContentsWidth = 300.dp

/**
 * The tablet's side panel (#647): the page in view over three tabs, Pages (the page navigator it
 * always was), Contents and Bookmarks, the same lists as the phone's sheet. It stays open while
 * reading; choosing an entry goes to its page and leaves the panel as it is.
 */
@Composable
private fun SidePanel(
    vm: AppViewModel,
    doc: OpenDocument,
    onCollapse: () -> Unit,
    onChosen: (() -> Unit)?,
) {
    val c = pdfColors
    val ctl = doc.controller
    // worked out from the scroll position: the panel composes again when the page changes, not on every frame
    val current by remember(doc) { derivedStateOf { doc.viewer.currentPage.coerceIn(0, doc.pageCount - 1) } }
    val tabs = listOf(ContentsTab.Pages, ContentsTab.Contents, ContentsTab.Bookmarks)
    val tab = ctl.contentsTab?.takeIf { it in tabs } ?: tabs.first()
    val go: (Int, Float?, String?) -> Unit = { page, top, title ->
        ctl.rememberJump(doc.viewer)
        // the heading's words flash once they are found on the page (#948)
        vm.goToHeading(doc, page, title, top)
        // over the page, the panel goes once an entry is chosen; docked, it stays (#659)
        onChosen?.invoke()
    }
    Column(Modifier.width(if (tab == ContentsTab.Pages) SidePanelPagesWidth else SidePanelContentsWidth).fillMaxHeight().background(c.surface)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.viewer_page_of, current + 1, doc.pageCount),
                modifier = Modifier.weight(1f),
                color = c.text,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
            )
            if (tab == ContentsTab.Contents) ContentsManageMenu(vm, doc)
            BarIcon(
                LucideIcons.ChevronLeft,
                stringResource(R.string.viewer_hide_page_navigator),
                onClick = onCollapse,
            )
        }
        ContentsTabs(tabs, tab, icons = true) { ctl.contentsTab = it }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        Column(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                ContentsTab.Pages -> PanelPages(vm, doc, current, Modifier.weight(1f).fillMaxWidth(), onChosen)
                ContentsTab.Contents -> ContentsTabBody(vm, doc, outlineOf(vm, doc), Modifier.weight(1f), go)
                ContentsTab.Bookmarks -> BookmarksTabBody(vm, doc, Modifier.weight(1f)) { go(it, null, null) }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val viewer = doc.viewer
            val focus = Offset(viewer.viewW / 2f, viewer.viewH / 2f)
            BarIcon(
                LucideIcons.Minus,
                stringResource(R.string.viewer_zoom_out),
                onClick = { viewer.zoomStep(-1, focus) },
                enabled = viewer.canZoomOut,
                size = 42.dp,
            )
            TextButton(onClick = {
                val page = viewer.currentPage
                viewer.zoomTo(1f, focus)
                if (viewer.mode == PageMode.SinglePage) viewer.goToPage(page)
            }) {
                Text(stringResource(R.string.viewer_fit_width), fontSize = 12.sp, color = c.text)
            }
            BarIcon(
                LucideIcons.Plus,
                stringResource(R.string.viewer_zoom_in),
                onClick = { viewer.zoomStep(1, focus) },
                enabled = viewer.canZoomIn,
                size = 42.dp,
            )
        }
    }
}

/** The Pages tab: every page as a small picture over its number, the one in view marked (#1384). */
@Composable
private fun PanelPages(vm: AppViewModel, doc: OpenDocument, current: Int, modifier: Modifier, onChosen: (() -> Unit)?) {
    val c = pdfColors
    val list = rememberLazyListState()
    LaunchedEffect(current, doc.pageCount) {
        if (list.layoutInfo.visibleItemsInfo.none { it.index == current }) list.scrollToItem(current)
    }
    // only the rows on screen are made, and a row's picture goes with it: a long book holds a few
    LazyColumn(
        modifier = modifier,
        state = list,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
    ) {
        items(doc.pageCount) { index ->
            val selected = index == current
            val label = stringResource(R.string.pages_page, index + 1)
            Column(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button) { doc.viewer.goToPage(index); onChosen?.invoke() }
                    .semantics { contentDescription = label; this.selected = selected }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PanelPagePicture(vm, doc, index, selected)
                Text(
                    localNumber(index + 1),
                    color = if (selected) c.toolAccent else c.text,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

/** Page [index] of [doc] at the side panel's size, drawn again only when that page changes. */
@Composable
private fun PanelPagePicture(vm: AppViewModel, doc: OpenDocument, index: Int, selected: Boolean) {
    val c = pdfColors
    val page = doc.info.pages.getOrNull(index) ?: return
    val picture by produceState<ImageBitmap?>(null, doc.id, index, doc.pageGenerations.of(index)) {
        val eng = vm.engine ?: return@produceState
        // a row that only passes by in a fast scroll isn't drawn
        delay(PANEL_PICTURE_WAIT_MS)
        val scale = PANEL_PICTURE_PX / maxOf(page.width, page.height).coerceAtLeast(1f)
        val made = try {
            withContext(eng.thumbnails) { eng.session.renderPage(doc.id, index.toUInt(), scale, null).toBitmap().asImageBitmap() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (made != null) value = made
    }
    val shape = RoundedCornerShape(4.dp)
    val ratio = (page.width / page.height.coerceAtLeast(1f)).coerceIn(0.4f, 2.5f)
    Box(
        Modifier.width(if (ratio > 1f) 156.dp else 116.dp).aspectRatio(ratio).clip(shape).background(Color.White)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.toolAccent else c.divider, shape),
    ) { picture?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

private const val PANEL_PICTURE_WAIT_MS = 60L
private const val PANEL_PICTURE_PX = 420f
