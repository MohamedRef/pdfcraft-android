package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.ui.undoLabel
import io.github.artcraftandroid.pdfcraft.ui.redoLabel
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.withContext

/**
 * Pages: the document's pages as a grid (two across upright, four sideways, more on a
 * wider screen). Viewing, a tap goes to the page. Organizing, pages are picked with their check boxes and turned, deleted,
 * extracted or added to. Holding a page that isn't selected and sliding selects the pages up to the
 * finger (#1290); holding a selected one and dragging moves every selected page, with a marker in
 * the gap they would drop into (#1099). Viewing, holding and dragging moves the held page.
 */
@Composable
fun PagesScreen(vm: AppViewModel, doc: OpenDocument, onClose: () -> Unit) {
    val c = pdfColors
    val organizing = vm.tools.organizing
    val selected = remember { mutableStateMapOf<Int, Boolean>() }
    val thumbs = remember(doc.info.generation) { mutableStateMapOf<Int, ImageBitmap>() }
    var insertMenu by remember { mutableStateOf(false) }
    // the page a template page goes to, while its paper is being chosen
    var templateAt by remember { mutableStateOf<Int?>(null) }
    // the page being saved as a template, while it is being named
    var savingTemplate by remember { mutableStateOf<Int?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    var labelsOpen by remember { mutableStateOf(false) }
    val customLabels = remember(doc.info.generation) { io.github.artcraftandroid.pdfcraft.ui.hasCustomLabels(doc.info.pages.map { it.label }) }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = doc.viewer.currentPage)
    // #95: keep the thumbnails of the pages near the ones in view only, not one bitmap (about
    // 465 KB) for every page ever scrolled past; pages scrolled back to render again.
    LaunchedEffect(grid, thumbs) {
        androidx.compose.runtime.snapshotFlow {
            grid.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) }
        }.collect { (first, last) ->
            val window = thumbnailWindow(first, last)
            thumbs.keys.filter { it !in window }.forEach { thumbs.remove(it) }
        }
    }
    // #1099 moving pages: the ones lifted (with their pictures), the finger in the grid's own
    // coordinates, and the gap they would drop into. Cards are where each page's card is on screen.
    var lifted by remember { mutableStateOf<List<Int>>(emptyList()) }
    var liftedThumbs by remember { mutableStateOf<List<ImageBitmap?>>(emptyList()) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var mark by remember { mutableStateOf<DropMark?>(null) }
    val cards = remember(doc.info.generation) { HashMap<Int, Rect>() } // on the screen (root coordinates)
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    var gridSize by remember { mutableStateOf(IntSize.Zero) }
    val haptics = LocalHapticFeedback.current
    val exporting = vm.tools.imageExport
    fun close() {
        vm.tools.organizing = false
        vm.docTools.splitOpen = false
        vm.tools.imageExport = null
        selected.clear()
        onClose()
    }
    // the tick leaves organizing for the grid of pages; back from the grid returns to the document
    fun back() {
        when (pagesBackStep(exporting = exporting != null, organizing = organizing)) {
            PagesBackStep.LeaveOrganizing -> {
                vm.tools.organizing = false
                selected.clear()
            }
            PagesBackStep.Close -> close()
        }
    }
    // the back swipe does what the top-left button does (#923). While Pages shows, the viewer's own
    // Back handlers stand down ([viewerBackStandsDown]), so this is the one the swipe reaches.
    BackHandler {
        logBack("pages", doc, "organizing" to organizing, "exporting" to (exporting != null))
        back()
    }
    // holding moves pages, or selects them, which nothing on screen shows: said the first few times (#199)
    LaunchedEffect(organizing) {
        val prefs = vm.settings.toolPrefs
        when {
            exporting != null || doc.pageCount < 2 -> {}
            organizing -> if (prefs.takeToolHint("pages.slide")) vm.tell(text(R.string.pages_slide_hint))
            doc.info.allowsAssembly && prefs.takeToolHint("pages.drag.several") -> vm.tell(text(R.string.pages_drag_hint))
        }
    }
    // #1274: the ticks stay on their pages as the document changes under them. [ticked] is the state
    // they belong to; pages being put in go to [insertedAt] (0-based).
    var ticked by remember { mutableStateOf(PagesState(doc.info)) }
    var insertedAt by remember { mutableStateOf<Int?>(null) }
    // #1290: the page last tapped or slid to, which "to end" and "1 to" count from, and the quick
    // choice that is on, with the pages it ticked: it is off again once the ticks are others
    var touched by remember { mutableStateOf<Int?>(null) }
    var quick by remember { mutableStateOf<Pair<QuickPick, Set<Int>>?>(null) }
    var rangeOpen by remember { mutableStateOf(false) }
    var halvesOpen by remember { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    fun tick(pages: Set<Int>) {
        selected.clear()
        pages.forEach { selected[it] = true }
        ticked = PagesState(doc.info)
    }
    LaunchedEffect(doc.info.generation) {
        val now = PagesState(doc.info)
        // only saved, as while a file to put in is being picked: the ticks and [insertedAt] stand
        if (now.copy(generation = ticked.generation) == ticked) {
            ticked = now
            return@LaunchedEffect
        }
        val was = selected.filterValues { it }.keys.toSet()
        val kept = ticksAfter(was, ticked, now, insertedAt)
        insertedAt = null
        if (kept != was) {
            tick(kept)
            touched = null
        } else {
            ticked = now
        }
    }
    // organizing starts with the page being read ticked, as the reference's does
    LaunchedEffect(organizing) { if (organizing && selected.isEmpty()) selected[doc.viewer.currentPage] = true }
    val picked = selected.filterValues { it }.keys.sorted()
    val canDrag = doc.info.allowsAssembly && doc.pageCount > 1
    val canSlide = organizing && doc.pageCount > 1
    val quickPick = quick?.takeIf { it.second == picked.toSet() }?.first
    val sideways = remember(doc.info.generation) { doc.info.pages.map { it.isLandscape } }
    val countFrom = touched?.takeIf { it < doc.pageCount } ?: picked.lastOrNull()
    fun pickQuick(pick: QuickPick, pages: Set<Int>) {
        tick(pages)
        quick = pick to pages
        PageSelect.logPicked(pick, on = true, ticked = pages.size)
    }
    // black where the camera is (the status bar stays hidden) and the viewer's band behind the
    // navigation buttons, as the reference's Pages has
    Column(
        Modifier.fillMaxSize().background(Color.Black).safeTopPadding()
            .background(c.navBand).navigationBarsPadding().background(c.surface),
    ) {
        Row(
            Modifier.fillMaxWidth().height(TopBarHeight).drawBehind {
                val line = 1.dp.toPx()
                drawRect(c.divider, androidx.compose.ui.geometry.Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line))
            }.padding(bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                if (organizing) {
                    BarIcon(LucideIcons.Check, stringResource(if (picked.isEmpty()) R.string.common_done else R.string.common_back), ::back, tint = c.toolAccent)
                } else {
                    BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), ::back, iconSize = 27.dp)
                }
            }
            // at a large font setting the bar holds only the count itself; TalkBack still says all of it
            val title = if (organizing && picked.isNotEmpty()) pluralStringResource(R.plurals.pages_selected_count, picked.size, picked.size) else if (organizing) stringResource(R.string.pages_select) else stringResource(R.string.pages_title)
            val countOnly = organizing && picked.isNotEmpty() && LocalDensity.current.fontScale > 1.3f && LocalConfiguration.current.screenWidthDp < 600
            Text(
                if (countOnly) localNumber(picked.size) else title,
                color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).then(if (countOnly) Modifier.semantics { contentDescription = title } else Modifier),
            )
            // Select starts organizing in place (#199); organizing, Select all / Select none
            if (!organizing && exporting == null && doc.info.allowsAssembly) {
                androidx.compose.material3.TextButton(onClick = { vm.tools.organizing = true }) {
                    Text(stringResource(R.string.pages_select_action), color = c.toolAccent, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(6.dp))
            }
            if (organizing || exporting != null) {
                val all = picked.size == doc.pageCount
                androidx.compose.material3.TextButton(onClick = {
                    selected.clear()
                    if (!all) for (i in 0 until doc.pageCount) selected[i] = true
                }) { Text(stringResource(if (all) R.string.pages_select_none else R.string.pages_select_all), color = c.toolAccent) }
            }
            if (organizing && exporting == null) {
                UndoMenuButton(doc.info.undo != null, doc.info.redo != null, { vm.undo(doc) }, { vm.redo(doc) }, doc.info.undoLabel, doc.info.redoLabel, ready = { doc.stepsSettled() })
                Spacer(Modifier.width(6.dp))
            }
        }
        if (canSlide) {
            QuickPickRow(sideways, countFrom, quickPick) { pick ->
                when {
                    // a second tap on the choice that is on takes it off
                    pick == quickPick -> {
                        // the page it counted from stays the one to count from
                        touched = countFrom
                        tick(emptySet())
                        quick = null
                        PageSelect.logPicked(pick, on = false, ticked = 0)
                    }
                    pick == QuickPick.Range -> rangeOpen = true
                    else -> {
                        touched = countFrom
                        pickQuick(pick, PageSelect.pages(pick, sideways, countFrom))
                    }
                }
            }
        }
        // the reference's grid: two 136 x 162 dp cards across (four sideways), 24 dp apart, each
        // holding its page fitted into 100 x 116 dp, with the page number under it
        val density = LocalDensity.current
        // the cards on screen now, in the grid's coordinates
        fun visibleCards(): Map<Int, Rect> {
            val shown = grid.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.index }
            return cards.filterKeys { it in shown }.mapValues { (_, r) -> r.translate(-gridOrigin) }
        }
        // the marker goes where the finger is; a tick as it steps to another gap
        fun aim(at: Offset) {
            finger = at
            val next = PageDrag.dropAt(visibleCards(), at)
            if (mark != null && next != null && next.slot != mark?.slot) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            mark = next
        }
        // #1290: the page a slide started on and the ticks from before it, while the finger selects
        var slide by remember { mutableStateOf<Pair<Int, Set<Int>>?>(null) }
        var slidTo by remember { mutableStateOf(0) }
        // the ticks run to the page nearest the finger; a tick of the phone as they change
        fun slideTo(at: Offset) {
            finger = at
            val (from, before) = slide ?: return
            val to = PageDrag.dropAt(visibleCards(), at)?.index ?: return
            if (to == slidTo) return
            slidTo = to
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            tick(PageSelect.slide(before, from, to))
        }
        // while pages are lifted or slid over the grid scrolls by itself with the finger near its top
        // or bottom, and the marker or the ticks follow whatever is under the finger then
        var scrubbing by remember { mutableStateOf(false) }
        var scrolled by remember { mutableStateOf(false) }
        LaunchedEffect(lifted.isNotEmpty(), slide != null) {
            if (lifted.isEmpty() && slide == null) return@LaunchedEffect
            val edge = with(density) { 72.dp.toPx() }
            val fastest = with(density) { 18.dp.toPx() }
            while (true) {
                withFrameNanos { }
                val step = PageDrag.edgeStep(finger.y, gridSize.height.toFloat(), edge, fastest)
                if (step != 0f && grid.scrollBy(step) != 0f) scrolled = true
                if (slide != null) slideTo(finger) else aim(finger)
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .onGloballyPositioned {
                    gridOrigin = it.positionInRoot()
                    gridSize = it.size
                }
                .then(
                    if (canDrag || canSlide) {
                        Modifier.pointerInput(organizing, canDrag, doc.info.generation) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // a scroll before the hold ends cancels it, so the grid still scrolls
                                val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                                val at = held.position
                                if (scrubbing) return@awaitEachGesture
                                val page = visibleCards().entries.firstOrNull { it.value.contains(at) }?.key ?: return@awaitEachGesture
                                if (organizing && selected[page] != true) {
                                    held.consume()
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val started = android.os.SystemClock.uptimeMillis()
                                    scrolled = false
                                    finger = at
                                    slidTo = page
                                    val before = selected.filterValues { it }.keys.toSet()
                                    tick(PageSelect.slide(before, page, page))
                                    slide = page to before
                                    try {
                                        while (true) {
                                            // first in line, so neither the grid scrolls nor the card takes it for a tap
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            event.changes.forEach { it.consume() }
                                            if (!change.pressed) break
                                            slideTo(change.position)
                                        }
                                    } finally {
                                        slide = null
                                        touched = slidTo
                                    }
                                    PageSelect.logSlid(page, slidTo, selected.count { it.value }, android.os.SystemClock.uptimeMillis() - started, scrolled)
                                    return@awaitEachGesture
                                }
                                if (!canDrag) return@awaitEachGesture
                                // holding a selected page lifts every selected page with it
                                val group = if (organizing && selected[page] == true) selected.filterValues { it }.keys.sorted() else listOf(page)
                                held.consume()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val started = android.os.SystemClock.uptimeMillis()
                                scrolled = false
                                liftedThumbs = (listOf(page) + group.filter { it != page }).take(3).map { thumbs[it] }
                                mark = null
                                aim(at)
                                lifted = group
                                var dropped = false
                                while (true) {
                                    // first in line, so neither the grid scrolls nor the card takes it for a tap
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    event.changes.forEach { it.consume() }
                                    if (!change.pressed) {
                                        dropped = true
                                        break
                                    }
                                    aim(change.position)
                                }
                                val slot = mark?.slot
                                lifted = emptyList()
                                liftedThumbs = emptyList()
                                mark = null
                                val to = if (dropped && slot != null) PageDrag.moveTo(group, slot, doc.pageCount) else null
                                PageDrag.logMoved(group, slot ?: -1, doc.pageCount, android.os.SystemClock.uptimeMillis() - started, scrolled, moved = to != null)
                                if (to != null) {
                                    val was = selected.filterValues { it }.keys.toSet()
                                    val order = PageDrag.moved((0 until doc.pageCount).toList(), group, to - 1)
                                    // the picked pages stay picked, where they are now
                                    vm.runTool(doc, "page_move", mapOf("pages" to group.map { it + 1 }, "to" to to)) {
                                        if (organizing) tick(ticksInOrder(was, order))
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            val side = if (landscape) 54.dp else 24.dp
            val gap = if (landscape) 22.dp else 24.dp
            val columns = pageColumns(maxWidth.value, side.value, gap.value, 136f, least = if (landscape) 4 else 2)
            val cardW = minOf(136.dp, (maxWidth - side * 2 - gap * (columns - 1)) / columns)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = grid,
                userScrollEnabled = lifted.isEmpty() && slide == null,
                contentPadding = PaddingValues(start = side, end = side, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(doc.info.pages, key = { i, _ -> "${doc.info.generation}-$i" }) { i, p ->
                    LaunchedEffect(i, doc.info.generation) {
                        if (thumbs[i] == null) {
                            val eng = vm.engine ?: return@LaunchedEffect
                            val scale = 300f / maxOf(p.width, p.height).coerceAtLeast(1f)
                            val img = runCatching { withContext(eng.thumbnails) { eng.session.renderPage(doc.id, i.toUInt(), scale, null).toBitmap().asImageBitmap() } }.getOrNull()
                            if (img != null) thumbs[i] = img
                        }
                    }
                    val isSel = selected[i] == true
                    val isCurrent = !organizing && i == doc.viewer.currentPage
                    val highlighted = isSel || isCurrent
                    val pageLabel = stringResource(R.string.pages_page, i + 1)
                    Column(
                        Modifier
                            .graphicsLayer { alpha = if (i in lifted) 0.35f else 1f }
                            .onGloballyPositioned {
                                cards[i] = Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
                            }
                            .then(
                                // TalkBack says whether the page is ticked, and what a tap does
                                if (organizing) {
                                    Modifier.toggleable(value = isSel, role = Role.Checkbox) {
                                        selected[i] = it
                                        touched = i
                                    }
                                } else {
                                    Modifier.clickable {
                                        doc.viewer.goToPage(i)
                                        close()
                                    }
                                },
                            )
                            .semantics { contentDescription = pageLabel },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(cardW, 162.dp).clip(RoundedCornerShape(5.dp)).background(c.pageCard)
                                .border(if (highlighted) 2.dp else 1.dp, if (highlighted) c.toolAccent else c.pageCard, RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            val ratio = (p.width / p.height.coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                            // fitted into 100 x 116 dp, keeping the page's shape
                            val w = if (ratio > 100f / 116f) 100.dp else 116.dp * ratio
                            Box(Modifier.size(w, w / ratio).background(Color.White)) {
                                thumbs[i]?.let { Image(it, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            }
                            if (organizing) {
                                Box(
                                    Modifier.align(Alignment.TopStart).padding(8.dp).size(18.dp).clip(RoundedCornerShape(2.dp))
                                        .background(if (isSel) c.toolAccent else Color.Transparent)
                                        .border(2.dp, if (isSel) c.toolAccent else c.textSecondary, RoundedCornerShape(2.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isSel) Icon(LucideIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(if (customLabels) p.label.ifEmpty { localNumber(i + 1) } else localNumber(i + 1), color = c.icon, maxLines = 1, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 17.sp)
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (lifted.isEmpty() && slide == null) PageGridScrubber(grid, doc.pageCount) { scrubbing = it }
            // #1099 the marker: a bar in the gap the lifted pages would drop into, as tall as a card
            val shownMark = mark
            if (lifted.isNotEmpty() && shownMark != null) {
                val accent = c.toolAccent
                Canvas(Modifier.fillMaxSize()) {
                    val shown = visibleCards()
                    val card = shown[shownMark.index] ?: return@Canvas
                    val half = gap.toPx() / 2
                    val beside = shown[if (shownMark.after) shownMark.index + 1 else shownMark.index - 1]?.takeIf { it.top == card.top }
                    val x = when {
                        shownMark.after && beside != null -> (card.right + beside.left) / 2
                        shownMark.after -> card.right + half
                        beside != null -> (beside.right + card.left) / 2
                        else -> card.left - half
                    }
                    val bar = 4.dp.toPx()
                    val top = card.top - 4.dp.toPx()
                    val bottom = card.top + 162.dp.toPx() + 4.dp.toPx()
                    drawRoundRect(accent, Offset(x - bar / 2, top), androidx.compose.ui.geometry.Size(bar, bottom - top), CornerRadius(bar / 2))
                    drawCircle(accent, 5.dp.toPx(), Offset(x, top))
                    drawCircle(accent, 5.dp.toPx(), Offset(x, bottom))
                }
            }
            // the lifted pages follow the finger as a small stack, with their count when more than one,
            // just above it so the finger and the marker stay in sight
            if (lifted.isNotEmpty()) {
                val w = 84.dp
                val h = 100.dp
                Box(
                    Modifier.atScreen {
                        IntOffset((finger.x - w.toPx() / 2).toInt(), (finger.y - h.toPx() - 28.dp.toPx()).toInt())
                    }.size(w + 16.dp, h + 16.dp),
                ) {
                    liftedThumbs.indices.reversed().forEach { k ->
                        val shift = (k * 6).dp
                        Box(
                            Modifier.offset(shift, shift).size(w, h).shadow(6.dp, RoundedCornerShape(4.dp))
                                .clip(RoundedCornerShape(4.dp)).background(Color.White)
                                .border(if (k == 0) 2.dp else 1.dp, if (k == 0) c.toolAccent else c.divider, RoundedCornerShape(4.dp)),
                        ) {
                            liftedThumbs[k]?.let { Image(it, null, modifier = Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit) }
                        }
                    }
                    if (lifted.size > 1) {
                        Box(
                            Modifier.align(Alignment.TopEnd).size(26.dp).clip(CircleShape).background(c.toolAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(localNumber(lifted.size), color = c.onAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        val enabled = picked.isNotEmpty()
        val barItems = organizeBarItems(exporting = exporting != null, organizing = organizing)
        OrganizeBar(barItems, organizing, enabled = { item ->
            when (item) {
                OrganizeBarItem.Save, OrganizeBarItem.Share, OrganizeBarItem.RotateLeft, OrganizeBarItem.RotateRight -> enabled
                OrganizeBarItem.Duplicate -> enabled && doc.info.allowsAssembly
                OrganizeBarItem.Delete -> enabled && picked.size < doc.pageCount
                OrganizeBarItem.Split -> doc.pageCount > 1
                else -> true
            }
        }) { item ->
            when (item) {
                // picking the pages to export: save them to the phone's pictures, or share them
                OrganizeBarItem.Save -> exporting?.let { vm.tools.writeImages(doc, it, picked, share = false) }
                OrganizeBarItem.Share -> exporting?.let { vm.tools.writeImages(doc, it, picked, share = true) }
                OrganizeBarItem.Insert -> insertMenu = true
                OrganizeBarItem.Duplicate -> vm.docTools.duplicatePages(doc, picked) { tick(picked.toSet()) }
                OrganizeBarItem.Delete -> {
                    // no confirmation step: the deletion says what it did and offers Undo at once (#199)
                    val count = picked.size
                    vm.runTool(doc, "page_delete", mapOf("pages" to picked.map { it + 1 })) {
                        vm.tellUndoable(plural(R.plurals.pages_deleted, count, count), doc)
                    }
                    selected.clear()
                }
                OrganizeBarItem.RotateLeft -> vm.runTool(doc, "page_rotate", mapOf("pages" to picked.map { it + 1 }, "degrees" to -90))
                OrganizeBarItem.RotateRight -> vm.runTool(doc, "page_rotate", mapOf("pages" to picked.map { it + 1 }, "degrees" to 90))
                OrganizeBarItem.More -> moreMenu = true
                OrganizeBarItem.EditPdf -> {
                    close()
                    vm.enterTool(doc, ViewerTool.Edit)
                }
                OrganizeBarItem.Crop -> {
                    close()
                    vm.runQuickTool(doc, QuickTool.Crop)
                }
                OrganizeBarItem.Split -> vm.docTools.splitOpen = true
            }
        }
    }
    if (moreMenu) {
        PdfSheet(onDismiss = { moreMenu = false }, dim = true, scrolls = true) {
            SheetTitle(stringResource(R.string.pages_more))
            SheetRow(LucideIcons.SquareSplitHorizontal, stringResource(R.string.pages_split_half), { moreMenu = false; halvesOpen = true }, enabled = doc.info.allowsAssembly && picked.isNotEmpty())
            io.github.artcraftandroid.pdfcraft.ui.SheetDivider()
            SheetRow(LucideIcons.FileUp, stringResource(R.string.pages_extract), { moreMenu = false; vm.tools.extractPages(doc, picked) }, enabled = picked.isNotEmpty())
            SheetRow(LucideIcons.FileOutput, stringResource(R.string.sheet_export_as), { moreMenu = false; exportOpen = true }, enabled = picked.isNotEmpty())
            val assemble = doc.info.allowsAssembly
            SheetRow(LucideIcons.Replace, stringResource(R.string.pages_replace_with), { moreMenu = false; vm.docTools.pickReplaceFile(doc, picked) }, enabled = assemble && picked.isNotEmpty())
            SheetRow(LucideIcons.ArrowUpDown, stringResource(R.string.pages_reverse_order), { moreMenu = false; vm.docTools.reversePages(doc, picked) {
                // the picked ones change places among themselves; else every page did
                tick(if (picked.size >= 2) picked.toSet() else ticksInOrder(picked.toSet(), (0 until doc.pageCount).reversed().toList()))
            } }, enabled = assemble && doc.pageCount > 1)
            SheetRow(LucideIcons.Tag, stringResource(R.string.pages_labels), { moreMenu = false; labelsOpen = true }, enabled = assemble)
            SheetRow(LucideIcons.Split, stringResource(R.string.pages_split), { moreMenu = false; vm.docTools.splitOpen = true }, enabled = doc.pageCount > 1)
            Spacer(Modifier.height(12.dp))
        }
    }
    if (labelsOpen) PageLabelsSheet(vm, doc, picked) { labelsOpen = false }
    if (exportOpen) ExportPagesSheet(vm, doc, picked) { exportOpen = false }
    if (halvesOpen) {
        val was = picked.toSet()
        SplitHalfSheet(vm, doc, picked, onDismiss = { halvesOpen = false }) { split -> tick(ticksAfterSplit(was, split)) }
    }
    if (rangeOpen) {
        PageRangeSheet(doc.pageCount, onDismiss = { rangeOpen = false }) { pages ->
            rangeOpen = false
            touched = null
            pickQuick(QuickPick.Range, pages)
        }
    }
    if (vm.docTools.splitOpen) SplitSheet(vm, doc, picked) { vm.docTools.splitOpen = false }
    vm.docTools.replacePrompt?.takeIf { it.doc === doc }?.let { ReplacePagesDialog(vm, it) }
    if (insertMenu) {
        // where the new pages go, as the reference asks: around the selection, or at either end
        var after by remember { mutableStateOf(true) }
        val first = picked.firstOrNull()
        val last = picked.lastOrNull()
        val at = when {
            first == null || last == null -> if (after) doc.pageCount + 1 else 1
            after -> last + 2
            else -> first + 1
        }
        PdfSheet(onDismiss = { insertMenu = false }, dim = true, scrolls = true) {
            SheetTitle(stringResource(R.string.pages_insert))
            val c = pdfColors
            for (option in listOf(false, true)) {
                val label = when {
                    first == null || last == null -> stringResource(if (option) R.string.pages_at_end else R.string.pages_at_start)
                    option -> stringResource(R.string.pages_after_page, last + 1)
                    else -> stringResource(R.string.pages_before_page, first + 1)
                }
                Row(
                    Modifier.fillMaxWidth().selectable(selected = after == option, role = Role.RadioButton) { after = option }.padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.RadioButton(
                        selected = after == option, onClick = null,
                        colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = c.toolAccent, unselectedColor = c.icon),
                    )
                    Text(label, color = c.text, fontSize = 16.sp)
                }
            }
            io.github.artcraftandroid.pdfcraft.ui.SheetDivider()
            SheetRow(LucideIcons.File, stringResource(R.string.pages_blank_page), { insertMenu = false; insertedAt = at - 1; vm.runTool(doc, "page_insert_blank", mapOf("at" to at)) })
            SheetRow(LucideIcons.LayoutTemplate, stringResource(R.string.notebook_template_page), { insertMenu = false; templateAt = at })
            SheetRow(LucideIcons.FileStack, stringResource(R.string.pages_from_file), { insertMenu = false; insertedAt = at - 1; vm.pickInsertFile(doc, at) })
            SheetRow(LucideIcons.Camera, stringResource(R.string.pages_from_scan), { insertMenu = false; insertedAt = at - 1; vm.insertScanAt = doc to at; vm.startScan() })
            if (first != null && first == last) {
                io.github.artcraftandroid.pdfcraft.ui.SheetDivider()
                SheetRow(LucideIcons.BookmarkPlus, stringResource(R.string.notebook_save_as_template, first + 1), { insertMenu = false; savingTemplate = first })
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    templateAt?.let { at ->
        io.github.artcraftandroid.pdfcraft.ui.home.TemplatePageSheet(vm, io.github.artcraftandroid.pdfcraft.engine.NotebookTemplate(), onDismiss = { templateAt = null }) { page ->
            templateAt = null
            insertedAt = at - 1
            vm.study.insertNotebookPage(doc, page, at)
        }
    }
    savingTemplate?.let { index ->
        var name by remember { mutableStateOf("") }
        io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
            onDismiss = { savingTemplate = null }, title = stringResource(R.string.notebook_save_template_title),
            confirm = stringResource(R.string.common_save),
            onConfirm = { savingTemplate = null; vm.study.savePageAsTemplate(doc, index, name.ifBlank { doc.title }) },
        ) { io.github.artcraftandroid.pdfcraft.ui.PdfField(name, { name = it.take(60) }, stringResource(R.string.notebook_name_hint)) }
    }
}

/** What Back (the swipe or the top-left button) does on the Pages screen (#923). */
internal enum class PagesBackStep { LeaveOrganizing, Close }

/** Exporting pictures closes the grid; organizing goes back to the plain grid; the plain grid closes. */
internal fun pagesBackStep(exporting: Boolean, organizing: Boolean): PagesBackStep = when {
    exporting -> PagesBackStep.Close
    organizing -> PagesBackStep.LeaveOrganizing
    else -> PagesBackStep.Close
}

/**
 * Whether a Back handler of the viewer under a full-screen page of its own (Pages, #923) stands
 * down, so the swipe reaches that page's handler whatever order the handlers were added in.
 */
internal fun viewerBackStandsDown(pagesOpen: Boolean): Boolean = pagesOpen

/** `[viewer] back handler=...`: which Back handler took the swipe or the button (#923). */
internal fun logBack(handler: String, doc: OpenDocument?, vararg fields: Pair<String, Any?>) {
    io.github.artcraftandroid.pdfcraft.engine.Diag.event(
        io.github.artcraftandroid.pdfcraft.engine.DiagArea.Viewer, "back", "handler" to handler, "doc" to doc?.diagNumber, *fields,
    )
}

/** The buttons of the Pages screen's bar ([organizeBarItems] picks which show). */
internal enum class OrganizeBarItem(val icon: ImageVector, val label: Int) {
    Save(LucideIcons.Save, R.string.common_save),
    Share(LucideIcons.Share2, R.string.common_share),
    Insert(LucideIcons.FilePlus, R.string.pages_insert_page),
    Duplicate(LucideIcons.CopyPlus, R.string.pages_duplicate),
    Delete(LucideIcons.Trash2, R.string.common_delete),
    RotateLeft(LucideIcons.RotateCcw, R.string.pages_rotate_left),
    RotateRight(LucideIcons.RotateCw, R.string.pages_rotate_right),
    More(LucideIcons.Ellipsis, R.string.pages_more),
    EditPdf(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.EditPdf, R.string.common_tool_edit_pdf),
    Crop(LucideIcons.Crop, R.string.common_tool_crop),
    Split(LucideIcons.Split, R.string.pages_split_short),
}

/** The bar while exporting pages as pictures, while organizing, or else (Edit PDF, Crop, Split). */
internal fun organizeBarItems(exporting: Boolean, organizing: Boolean): List<OrganizeBarItem> = when {
    exporting -> listOf(OrganizeBarItem.Save, OrganizeBarItem.Share)
    organizing -> listOf(
        OrganizeBarItem.Insert, OrganizeBarItem.Duplicate, OrganizeBarItem.Delete,
        OrganizeBarItem.RotateLeft, OrganizeBarItem.RotateRight, OrganizeBarItem.More,
    )
    else -> listOf(OrganizeBarItem.EditPdf, OrganizeBarItem.Crop, OrganizeBarItem.Split)
}

/**
 * The Pages screen's bar: its buttons share the width (#538), each name on up to two lines. Before
 * #538 each was as wide as its one-line name; in German or French the six of Organize came to more
 * than a 360 dp screen and More, the last, was left with no width.
 */
@Composable
internal fun OrganizeBar(
    items: List<OrganizeBarItem>,
    organizing: Boolean,
    enabled: (OrganizeBarItem) -> Boolean = { true },
    onItem: (OrganizeBarItem) -> Unit,
) {
    Row(
        // at least the bar's height, taller when a large font setting enlarges the labels (sp, as the reference's)
        Modifier.fillMaxWidth().heightIn(min = BottomBarHeight).barTopLine().background(pdfColors.surface).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(if (organizing) 0.dp else 20.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (item in items) OrganizeItem(item.icon, stringResource(item.label), enabled(item), barShare(max = 88.dp)) { onItem(item) }
    }
}

@Composable
private fun OrganizeItem(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = pdfColors
    val tint = if (enabled) c.icon else c.icon.copy(alpha = 0.35f)
    // the reference's items: a 40 dp icon box over an 11 sp label; the name wraps onto a second line when long
    Column(
        modifier.heightIn(min = BottomBarHeight).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp)) }
        io.github.artcraftandroid.pdfcraft.ui.WordWrapLabel(label, if (enabled) c.label else c.label.copy(alpha = 0.35f), size = 10.5.sp, lineHeight = 13.sp)
    }
}

/** Thumbnails kept on each side of the pages in view. */
internal const val THUMBNAIL_MARGIN = 24

/** The pages whose thumbnails the Pages grid keeps while pages [first]..[last] are in view (#95). */
internal fun thumbnailWindow(first: Int, last: Int): IntRange =
    (minOf(first, last) - THUMBNAIL_MARGIN).coerceAtLeast(0)..(maxOf(first, last) + THUMBNAIL_MARGIN)
