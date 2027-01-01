package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.flow.collectLatest
import android.content.SharedPreferences
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class ReaderPanel { Typography, Contents }

class ReaderState {
    var flow by mutableStateOf(false)
    var panel by mutableStateOf<ReaderPanel?>(null)
    var size by mutableFloatStateOf(18f)
    var spacing by mutableFloatStateOf(1.55f)
    var tracking by mutableFloatStateOf(0f)

    /** Tables as a card for each row, instead of as tables. */
    var tableCards by mutableStateOf(false)

    /** The reader's text is on the screen: a place in it is gone to by [target], not on the page. */
    var showing by mutableStateOf(false)
    var target by mutableStateOf<ReaderTarget?>(null)

    /** Where the reader was before following a link, and the page it went to; null once back or far from there. */
    var back by mutableStateOf<ReaderPlace?>(null)

    /** Where the selected text starts and ends on the screen, for its menu; null while that moves. */
    var selectionEnds by mutableStateOf<Pair<Offset, Offset>?>(null)
    var selectPage: (() -> Unit)? = null

    /** Follow a link to [to], [top] points down, and remember the way back. */
    fun follow(to: Int, top: Float?) {
        back = ReaderPlace(page.coerceAtLeast(0), offset, to)
        target = ReaderTarget(to, top = top)
    }

    var page = -1
    var offset = 0
    private var restored = false

    /** Scrolls the text by this many screens, while its list shows (a keyboard's keys, #1387). */
    var move: ((Float) -> Unit)? = null

    /** A document read for the first time starts with the type chosen last, in any document. */
    fun restore(prefs: SharedPreferences) {
        if (restored) return
        restored = true
        size = prefs.getFloat("readerSize", size).coerceIn(10f, 40f)
        spacing = prefs.getFloat("readerSpacing", spacing).coerceIn(1.15f, 2.15f)
        tracking = prefs.getFloat("readerTracking", tracking).coerceIn(0f, 2f)
        tableCards = prefs.getBoolean("readerTableCards", tableCards)
    }

    fun remember(prefs: SharedPreferences) = prefs.edit()
        .putFloat("readerSize", size).putFloat("readerSpacing", spacing).putFloat("readerTracking", tracking)
        .putBoolean("readerTableCards", tableCards).apply()

    fun reset() {
        size = 18f
        spacing = 1.55f
        tracking = 0f
    }
}

/** A place to show in the reader's text: a page, [top] points down it, or its glyph [glyph] (a search hit). */
data class ReaderTarget(val page: Int, val top: Float? = null, val glyph: UInt? = null)

/** A place of the list to come back to, and the page that was gone to from there. */
data class ReaderPlace(val page: Int, val offset: Int, val went: Int)

/** Keep even the lazy list's saved position and pending async work local to this tab. */
@Composable
fun ReadingModeContent(vm: AppViewModel, doc: OpenDocument, top: Dp, bottom: Dp, onTap: () -> Unit) {
    val engine = vm.engine ?: return
    val prefs = vm.settings.appPrefs
    remember(doc) { doc.reader.apply { restore(prefs) } }
    LaunchedEffect(doc) {
        val r = doc.reader
        snapshotFlow { listOf(r.size, r.spacing, r.tracking, r.tableCards) }.drop(1).collect { r.remember(prefs) }
    }
    // a change of the document keeps the reader where it is, unless pages came or went
    key(doc, doc.pageCount, doc.reader.flow) {
        val source = remember { ReaderSource(engine, doc) }
        ReaderPages(vm, engine, doc, source, top, bottom, onTap)
    }
}

@Composable
private fun ReaderPages(vm: AppViewModel, engine: io.github.artcraftandroid.pdfcraft.engine.Engine, doc: OpenDocument, source: ReaderSource, top: Dp, bottom: Dp, onTap: () -> Unit) {
    val c = pdfColors
    val night = doc.controller.nightMode
    val palette = doc.controller.readingColors.takeIf { it.recolorsDocument }
    val paper = palette?.let { Color(it.background) } ?: if (night) Color(0xFF1E1E1E) else Color.White
    val ink = palette?.let { Color(it.text) } ?: if (night) Color(0xFFE6E6E6) else Color(0xFF1B1B1B)
    val reader = doc.reader
    val flow = reader.flow
    val start = (doc.pendingPage ?: doc.viewer.currentPage).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
    val list = rememberLazyListState(start, if (start == reader.page) reader.offset else 0)
    val scope = rememberCoroutineScope()
    val entries = outlineOf(vm, doc)
    val pageNow = list.firstVisibleItemIndex
    val texts = remember { ReaderTexts(doc.pageCount) { page -> source.readOrPicture(doc, page, flow) } }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(texts) {
        if (doc.pageCount > 0) texts.need(start, list)
        ready = true
    }
    val down = {
        val at = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
        val height = doc.info.pages.getOrNull(list.firstVisibleItemIndex)?.height
        if (at == null || height == null) Float.MAX_VALUE
        else readDownTo(at.offset.toFloat(), (at.offset + at.size).toFloat(), 0f, list.layoutInfo.viewportEndOffset.toFloat(), height)
    }
    val section by remember(entries) {
        val pages = entries.orEmpty().map { it.page?.toInt() }
        val tops = entries.orEmpty().map { it.top }
        derivedStateOf { entries?.getOrNull(outlineCurrent(pages, list.firstVisibleItemIndex, tops, down()))?.title }
    }
    val marks = remember { ReaderInk(doc, list, texts, scope) }
    val spots = marks.spots
    LoadReaderMarks(vm, engine, marks)
    LaunchedEffect(texts) {
        snapshotFlow { doc.info.generation }.drop(1).collectLatest {
            source.renew(doc)
            texts.renew(list)
        }
    }
    DisposableEffect(marks) {
        reader.showing = true
        reader.selectPage = marks::selectPage
        onDispose {
            reader.showing = false
            reader.selectPage = null
            doc.selection.clear()
        }
    }
    val density = LocalDensity.current
    val topEdge = with(density) { top.toPx() }
    val jump: (Int, Float?) -> Unit = { page, y ->
        reader.panel = null
        scope.launch {
            if (page !in 0 until doc.pageCount) return@launch
            val parts = texts.need(page, list)
            list.scrollToItem(page)
            // to the heading itself, not only to its page
            val part = y?.let { line -> parts.indexOfFirst { !it.figure && it.box.bottom > line + 2f } } ?: -1
            if (part > 0) {
                withFrameNanos { }
                spots.yOf(page, part, 0f)?.let { list.scrollBy(it - topEdge - with(density) { 12.dp.toPx() }) }
            }
        }
    }
    LaunchedEffect(reader.target, ready) {
        val to = reader.target ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        val glyph = to.glyph
        if (glyph == null) jump(to.page, to.top)
        else showGlyph(marks, to.page, glyph, doc.pageCount, topEdge)
        reader.target = null
    }
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex }.collect { page -> reader.back?.let { if (reader.target == null && kotlin.math.abs(page - it.went) > 3) reader.back = null } }
    }
    val goBack: () -> Unit = {
        reader.back?.let {
            scope.launch {
                // a page left far behind is read again first: the place in it is known only by its text
                texts.need(it.page, list)
                list.scrollToItem(it.page, it.offset)
            }
        }
        reader.back = null
    }
    BackHandler(enabled = reader.back != null && !doc.controller.searching && doc.selection.selection == null) { goBack() }
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (page, offset) ->
            if (vm.document === doc && page < doc.pageCount) {
                if (doc.pendingPage != page) doc.viewer.goToPage(page)
                doc.pendingPage = page
                reader.page = page
                reader.offset = offset
            }
        }
    }
    DisposableEffect(list) {
        val move: (Float) -> Unit = { screens ->
            scope.launch {
                val shown = list.layoutInfo.let { it.viewportEndOffset.toFloat() }
                list.animateScrollBy(shown * screens)
            }
        }
        reader.move = move
        onDispose { if (reader.move === move) reader.move = null }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(if (flow) paper else c.desk)) {
        // A short last chapter must still be addressable by the index and the page counter.
        val footer = if (doc.controller.barsVisible) READER_FOOTER else 0.dp
        val voice = vm.sharing.readAloud
        // the player stands over the page counter, and is taller
        val under = bottom + if (voice != null) maxOf(footer, READ_ALOUD_BAR) else footer
        val lastHeight = (maxHeight - top - under).coerceAtLeast(0.dp)
        val bottomEdge = with(density) { (maxHeight - under).toPx() }
        if (voice != null) FollowVoice(voice, list, texts, spots, topEdge, bottomEdge, with(density) { (reader.size * reader.spacing).sp.toPx() })
        val waiting = @Composable { modifier: Modifier ->
            Box(modifier.fillMaxWidth().background(paper), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.accent) }
        }
        // the place to come back to is in the page's text: wait for it, or a place far down it is lost
        val tapped by rememberUpdatedState { at: Offset ->
            val mark = marks.markAt(at)
            val link = mark?.link
            val comment = mark?.comment
            when {
                vm.commenting.markupFollowUp != null -> vm.commenting.markupFollowUp = null
                doc.selection.selection != null || marks.selection != null -> { marks.clear(); doc.selection.clear() }
                link != null -> vm.followLink(doc, mark.page, link)
                comment != null -> vm.commenting.selectedComment = doc to comment
                else -> onTap()
            }
        }
        val haptics = LocalHapticFeedback.current
        if (!ready) waiting(Modifier.fillMaxSize()) else CompositionLocalProvider(LocalReaderInk provides marks) { ReaderList(
            list, texts, doc.pageCount,
            modifier = Modifier.fillMaxSize().onGloballyPositioned { spots.box = it }.padding(bottom = under).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (true) {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers == 0) break
                        if (fingers > 1) {
                            reader.size = (reader.size * event.calculateZoom()).coerceIn(10f, 40f)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapped(it) },
                    onLongPress = { if (marks.selectWord(it)) haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDoubleTap = { reader.size = if (reader.size > 30f) 14f else reader.size * 4f / 3f },
                )
            },
            padding = PaddingValues(top = top),
            spacing = Arrangement.spacedBy(if (flow) 0.dp else 4.dp),
            waiting = { waiting(Modifier.fillParentMaxHeight()) },
        ) { page, content ->
            if (content.isNotEmpty()) {
                val marked = if (voice != null && voice.page == page) remember(content, voice.blockRects) { readerSpot(content, voice.blockRects, emptyList())?.marked }.orEmpty() else emptySet()
                val perFigure = remember(content) { readerFigureBudget(content.count { it.figure }) }
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = if (page == doc.pageCount - 1) lastHeight else 0.dp).background(paper)
                    .padding(horizontal = 22.dp, vertical = if (flow) 8.dp else 18.dp)) {
                    if (page == 0 && flow) Spacer(Modifier.height(12.dp))
                    for ((i, part) in content.withIndex()) {
                        if (i > 0) Spacer(Modifier.height((reader.size * if (part.heading) 1.3f else .8f).dp))
                        val table = part.table
                        if (table != null) {
                            val spoken = if (i in marked) voice?.blockRects.orEmpty().boxes() else emptyList()
                            ReaderTableView(table, reader.size, ink, paper, spoken, Modifier.fillMaxWidth().spotOf(spots, page, i), reader.tableCards, BlockKey(page, i))
                        } else if (part.figure) {
                            ReaderFigure(doc, page, part.box, content.size == 1, perFigure, ink, vm)
                        } else {
                            val scale = if (part.heading) 1.48f else 1f
                            ReaderText(
                                BlockKey(page, i), part.text, part.glyphs,
                                TextStyle(
                                    color = ink, textDirection = TextDirection.Content,
                                    fontSize = (reader.size * scale).sp,
                                    lineHeight = (reader.size * scale * if (part.heading) 1.3f else reader.spacing).sp,
                                    letterSpacing = (if (readingRtl(part.text)) 0f else reader.tracking).sp,
                                    fontWeight = if (part.heading || part.bold) FontWeight.SemiBold else FontWeight.Normal,
                                    fontStyle = if (part.italic) FontStyle.Italic else FontStyle.Normal,
                                ),
                                Modifier.fillMaxWidth().spotOf(spots, page, i)
                                    .then(if (i in marked) Modifier.background(READING, RoundedCornerShape(4.dp)) else Modifier),
                                part.emphasis,
                            )
                        }
                    }
                }
            }
        } }
        if (ready) ReaderHandles(marks, topEdge, bottomEdge)
        reader.back?.let { ReaderBack(it.page, goBack, Modifier.align(Alignment.BottomCenter).padding(bottom = under + 12.dp)) }
        if (doc.controller.barsVisible && doc.pageCount > 0) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.surface)
                    .padding(bottom = bottom).height(footer).clickable { reader.panel = ReaderPanel.Contents }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(LucideIcons.List, stringResource(R.string.reader_contents), tint = c.accent, modifier = Modifier.size(18.dp))
                Text(section.orEmpty(), Modifier.weight(1f).padding(start = 10.dp, end = 12.dp), color = c.textSecondary, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.viewer_page_of, pageNow + 1, doc.pageCount),
                    color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
    ReaderPanels(vm, doc, pageNow, entries, down, jump)
}

/** The row with the section and the page under the text. */
internal val READER_FOOTER = 46.dp

/** The Read Aloud player's height without the system's bar under it. */
private val READ_ALOUD_BAR = 103.dp

/** The paragraph being read aloud: the page's yellow, thin enough for light and dark paper. */
internal val READING = Color(0x40F8D904)

private suspend fun ReaderSource.readOrPicture(doc: OpenDocument, page: Int, flow: Boolean): List<ReadPart> = try {
    read(page, flow)
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: Exception) {
    val info = doc.info.pages[page]
    listOf(ReadPart(ReadBox(0f, 0f, info.width, info.height)))
}

/** "‹ Page 12" after a link was followed: back to the line it was on. */
@Composable
private fun ReaderBack(page: Int, onClick: () -> Unit, modifier: Modifier) {
    val c = pdfColors
    val label = stringResource(R.string.viewer_jump_back, page + 1)
    Row(
        modifier.shadow(3.dp, RoundedCornerShape(20.dp)).background(c.surface, RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label }.heightIn(min = 48.dp).padding(start = 8.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LucideIcons.ChevronLeft, null, tint = c.accent, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.viewer_page_short, page + 1), color = c.accent, fontSize = 15.sp)
    }
}

/** Bring glyph [glyph] of [page] (a search hit) into view: a third of the way down, unless it shows already. */
private suspend fun showGlyph(ink: ReaderInk, page: Int, glyph: UInt, pageCount: Int, top: Float) {
    val list = ink.list
    // the start of a page may stand at the end of the paragraph of the page before
    val found = listOf(page, page - 1).filter { it in 0 until pageCount }.firstNotNullOfOrNull { p ->
        ink.texts.need(p, list)
        ink.blocks(p).firstNotNullOfOrNull { b -> b.glyphs?.characters(page, listOf(glyph..glyph))?.firstOrNull()?.let { ReadSpot(b.key, it.first) } }
    }
    // a header that reading mode leaves out: its page
    val to = found?.key?.page ?: page
    if (list.layoutInfo.visibleItemsInfo.none { it.index == to }) {
        list.scrollToItem(to)
        withFrameNanos { }
    }
    val line = found?.let { ink.spots.ends(it) } ?: return
    val high = list.layoutInfo.viewportEndOffset.toFloat()
    if (line.first.y < top || line.second.y > high * .85f) list.scrollBy(line.first.y - top - (high - top) / 3f)
}

private fun Modifier.spotOf(spots: ReaderSpots, page: Int, part: Int) = onGloballyPositioned { spots.parts[page to part] = it }

/** Keep what [voice] reads on the screen: reading mode has its own list, which the page view's scrolling doesn't move. */
@Composable
private fun FollowVoice(voice: ReadAloud, list: LazyListState, texts: ReaderTexts, spots: ReaderSpots, top: Float, bottom: Float, line: Float) {
    val edges by rememberUpdatedState(Triple(top, bottom, line))
    LaunchedEffect(voice, list, texts) {
        var last: List<Float>? = null
        snapshotFlow { Triple(voice.page, voice.blockRects, voice.wordRects) }.collect { (page, block, word) ->
            if (block.isEmpty()) return@collect
            val spot = readerSpot(texts.need(page, list), block, word) ?: return@collect
            val new = block !== last
            last = block
            val here = list.layoutInfo.visibleItemsInfo.any { it.index == page }
            if (!here) {
                if (!new) return@collect
                list.scrollToItem(page)
                withFrameNanos { }
            }
            val y = spots.yOf(page, spot.part, spot.down) ?: return@collect
            val by = followBy(y, edges.third, edges.first, edges.second, new) ?: return@collect
            try {
                if (here) list.animateScrollBy(by) else list.scrollBy(by)
            } catch (cancel: CancellationException) {
                // a finger on the text takes over this scroll, not the following of the voice
                currentCoroutineContext().ensureActive()
            }
        }
    }
}

@Composable
private fun ReaderFigure(doc: OpenDocument, page: Int, box: ReadBox, scan: Boolean, pixels: Int, ink: Color, vm: AppViewModel) {
    var failed by remember(page, box) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, page, box, pixels, doc.pageGenerations.of(page)) {
        val scale = minOf(4f, 1200f / box.width, sqrt(pixels / (box.width * box.height)))
        val region = TileRect(
            (box.x * scale).toUInt(), (box.y * scale).toUInt(),
            (box.width * scale).toUInt().coerceAtLeast(1u), (box.height * scale).toUInt().coerceAtLeast(1u),
        )
        value = doc.images.renderRegion(page, scale, region)
        failed = value == null
    }
    if (!failed) {
        Box(Modifier.fillMaxWidth().aspectRatio((box.width / box.height).coerceIn(.3f, 8f))) {
            bitmap?.let { Image(it, stringResource(R.string.reader_image, page + 1), Modifier.fillMaxSize()) }
        }
    }
    // a page that is only a picture: its text can be read from it, and then shows here as text
    if (scan && !failed && canEditDocument(doc)) {
        val c = pdfColors
        Row(
            Modifier.padding(top = 12.dp).clip(RoundedCornerShape(24.dp)).background(c.accent).clickable(role = Role.Button) { vm.recognizePage(doc, page) }
                .heightIn(min = 48.dp).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(LucideIcons.ScanText, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.reader_recognize), Modifier.padding(start = 10.dp), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        if (doc.pageCount > 1) Text(
            stringResource(R.string.reader_recognize_more), Modifier.fillMaxWidth().clickable(role = Role.Button) { vm.recognizeText(doc) }.padding(vertical = 12.dp),
            color = ink.copy(alpha = .75f), fontSize = 15.sp,
        )
    }
    if (scan || failed) {
        Text(
            stringResource(if (failed) R.string.reader_original else R.string.reader_scan),
            modifier = Modifier.fillMaxWidth().clickable {
                doc.viewer.goToPage(page)
                doc.pendingPage = page
                vm.settings.closeReadingMode(doc)
            }.padding(vertical = 12.dp), color = ink.copy(alpha = .75f), fontSize = 15.sp,
        )
    }
}
