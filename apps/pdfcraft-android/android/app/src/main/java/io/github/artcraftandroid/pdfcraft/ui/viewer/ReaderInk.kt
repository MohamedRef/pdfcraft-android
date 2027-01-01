package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import io.github.artcraftandroid.pdfcraft.core.LinkInfo
import io.github.artcraftandroid.pdfcraft.core.SearchHit
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** A link or a marked text of [page] that shows on reading mode's text too, by the glyphs it covers. */
internal data class ReadMark(val page: Int, val spans: List<UIntRange>, val link: LinkInfo? = null, val comment: CommentInfo? = null)

/** The comments that mark text: what reading mode can show on the words themselves. */
private val MARKS_TEXT = setOf("Highlight", "Underline", "StrikeOut", "Squiggly")

/** The links and the marked text of [page], with the glyphs [glyphsIn] finds in their rectangles. */
internal fun readMarks(page: Int, links: List<LinkInfo>, comments: List<CommentInfo>, glyphsIn: (List<Float>) -> List<Pair<Int, UIntRange>>): List<ReadMark> {
    val marked = comments.filter { it.page.toInt() == page && it.subtype in MARKS_TEXT && !it.hidden && it.replyTo == null && it.state == null }
    val linked = links.filter { it.rect.size == 4 }
    val rects = ArrayList<Float>()
    // which mark each rectangle asked about belongs to
    val owner = ArrayList<Int>()
    for ((i, l) in linked.withIndex()) { rects += l.rect; owner += i }
    for ((i, c) in marked.withIndex()) for (r in c.lines.ifEmpty { c.rect }.chunked(4)) if (r.size == 4) { rects += r; owner += linked.size + i }
    if (rects.isEmpty()) return emptyList()
    val spans = glyphsIn(rects).groupBy({ owner[it.first] }, { it.second })
    return linked.mapIndexedNotNull { i, l -> spans[i]?.let { ReadMark(page, it, link = l) } } +
        marked.mapIndexedNotNull { i, c -> spans[linked.size + i]?.let { ReadMark(page, it, comment = c) } }
}

/** What reading mode draws on its text and takes from a finger on it: links, marks, search hits and the selection (#1404). */
@Stable
internal class ReaderInk(val doc: OpenDocument, val list: LazyListState, val texts: ReaderTexts, private val scope: CoroutineScope) {
    val spots = ReaderSpots()
    val marks = mutableStateMapOf<Int, List<ReadMark>>()

    var selection by mutableStateOf<ReadSelection?>(null)
        private set

    private var job: Job? = null

    /** Select [sel], for the menu and everything in it too: as the page's own text. */
    fun select(sel: ReadSelection) {
        if (sel == selection) return
        selection = sel
        job?.cancel()
        job = scope.launch {
            val (text, runs) = sel.text((sel.from.key.page..sel.to.key.page).flatMap(::blocks))
            if (runs.isNotEmpty()) doc.selection.selectRead(runs, text)
            if (runs.isEmpty() || doc.selection.selection == null) selection = null
        }
    }

    fun clear() {
        job?.cancel()
        selection = null
    }

    fun blocks(page: Int): List<ReadBlock> = texts[page]?.let { readBlocks(page, it) }.orEmpty()

    /** Select the word at [at] in the reader's box; false when no text is there. */
    fun selectWord(at: Offset): Boolean {
        val (key, offset) = spots.textAt(at) ?: return false
        val layout = spots.blocks[key]?.layout ?: return false
        val word = layout.getWordBoundary(offset)
        if (word.collapsed || layout.layoutInput.text.text.substring(word.start, word.end).isBlank()) return false
        select(ReadSelection(ReadSpot(key, word.start), ReadSpot(key, word.end)))
        return true
    }

    /** Everything on the page the selection starts on. */
    fun selectPage() {
        val all = blocks(selection?.from?.key?.page ?: return)
        if (all.isNotEmpty()) select(ReadSelection(ReadSpot(all.first().key, 0), ReadSpot(all.last().key, all.last().text.length)))
    }

    /** The hits of the search that are in [glyphs]. */
    fun hits(glyphs: ReadGlyphs): List<Pair<SearchHit, List<IntRange>>> {
        val hits = doc.search.hits
        if (hits.isEmpty()) return emptyList()
        return glyphs.pages.flatMap { page ->
            (insertionPoint(hits, page - 1) until insertionPoint(hits, page)).mapNotNull { i ->
                val hit = hits[i]
                glyphs.characters(page, listOf(hit.range.start until hit.range.end)).takeIf { it.isNotEmpty() }?.let { hit to it }
            }
        }
    }

    /** The link or the marked text at [at] in the reader's box. */
    fun markAt(at: Offset): ReadMark? {
        val (key, offset) = spots.textAt(at) ?: return null
        val block = spots.blocks[key] ?: return null
        val spot = block.glyphs?.takeIf { it.size > 0 }?.let { it[offset.coerceIn(0, it.size - 1)] } ?: return null
        val here = marks[spot.page.toInt()].orEmpty().filter { m -> m.spans.any { spot.glyph in it } }
        return here.firstOrNull { it.link != null } ?: here.lastOrNull()
    }
}

/** Keep [ink]'s links and marks those of the pages on the screen, as the document changes too. */
@Composable
internal fun LoadReaderMarks(vm: AppViewModel, engine: Engine, ink: ReaderInk) {
    val doc = ink.doc
    LaunchedEffect(ink) {
        snapshotFlow {
            val shown = ink.list.layoutInfo.visibleItemsInfo
            val first = shown.firstOrNull()?.index ?: ink.list.firstVisibleItemIndex
            // a paragraph may go on from the page after
            val last = ((shown.lastOrNull()?.index ?: first) + 1).coerceAtMost(doc.pageCount - 1)
            listOf(first..last, doc.info.generation, doc.comments, doc.links, doc.info.commentsHidden)
        }.collectLatest { key ->
            val pages = key[0] as IntRange
            vm.loadVisibleLinks(doc, pages)
            for (page in pages) {
                val comments = if (doc.info.commentsHidden) emptyList() else doc.comments
                val made = textOrNull("reader_marks") {
                    withContext(engine.interactive) {
                        readMarks(page, doc.links[page].orEmpty(), comments) { rects ->
                            engine.session.glyphsIn(doc.id, page.toUInt(), rects).map { it.rect.toInt() to (it.start until it.end) }
                        }
                    }
                } ?: continue
                if (ink.marks[page] != made) ink.marks[page] = made
            }
        }
    }
    // the menu's actions end the selection on the document
    LaunchedEffect(ink) { snapshotFlow { doc.selection.selection == null }.collect { if (it) ink.clear() } }
}

/** Where the pieces of text on the screen are drawn. */
internal class ReaderSpots {
    class Placed(val text: String, val glyphs: ReadGlyphs?) {
        var at: LayoutCoordinates? = null
        var layout: TextLayoutResult? = null
    }

    var box: LayoutCoordinates? = null
    val parts = HashMap<Pair<Int, Int>, LayoutCoordinates>()
    val blocks = HashMap<BlockKey, Placed>()

    /** How far down the reader's box the text of [part] of [page] is, [down] (0..1) into it. */
    fun yOf(page: Int, part: Int, down: Float): Float? {
        val all = box?.takeIf { it.isAttached } ?: return null
        val at = parts[page to part]?.takeIf { it.isAttached } ?: return null
        return all.localPositionOf(at, Offset(0f, down * at.size.height)).y
    }

    /** The piece of text at [p] in the reader's box and the character there; with [nearest], the closest one. */
    fun textAt(p: Offset, nearest: Boolean = false): ReadSpot? {
        val all = box?.takeIf { it.isAttached } ?: return null
        var best: ReadSpot? = null
        var least = Float.MAX_VALUE
        for ((key, b) in blocks) {
            val at = b.at?.takeIf { it.isAttached } ?: continue
            val layout = b.layout ?: continue
            val own = at.localPositionOf(all, p)
            val dx = maxOf(-own.x, own.x - at.size.width, 0f)
            val dy = maxOf(-own.y, own.y - at.size.height, 0f)
            if (!nearest && (dx > 0f || dy > 0f)) continue
            // the line a finger is on counts before how far along it is
            val far = dy * 1000f + dx
            if (far >= least) continue
            least = far
            best = ReadSpot(key, layout.getOffsetForPosition(own).coerceIn(0, b.text.length))
        }
        return best
    }

    /** The left or right end of character [spot] ends or starts at, in the reader's box: the line's top and bottom there. */
    fun ends(spot: ReadSpot): Pair<Offset, Offset>? {
        val all = box?.takeIf { it.isAttached } ?: return null
        val b = blocks[spot.key] ?: return null
        val at = b.at?.takeIf { it.isAttached } ?: return null
        val layout = b.layout ?: return null
        if (spot.offset > layout.layoutInput.text.length) return null
        val line = layout.getCursorRect(spot.offset)
        return all.localPositionOf(at, line.topLeft) to all.localPositionOf(at, line.bottomLeft)
    }
}

/** Reading mode's marks and places for its text; none where the text is drawn on its own. */
internal val LocalReaderInk = staticCompositionLocalOf<ReaderInk?> { null }

private val SELECTED = Color(0x594285F4)

/** [text] with what is on it: bold and italic words, links, marks, search hits and the selection. */
@Composable
internal fun ReaderText(key: BlockKey, text: String, glyphs: ReadGlyphs?, style: TextStyle, modifier: Modifier = Modifier, emphasis: List<ReadSpan> = emptyList()) {
    val ink = LocalReaderInk.current
    val accent = pdfColors.accent
    val marks = glyphs?.pages?.flatMap { ink?.marks?.get(it).orEmpty() }.orEmpty()
    val placed = remember(glyphs, marks) { marks.map { it to glyphs?.characters(it.page, it.spans).orEmpty() }.filter { it.second.isNotEmpty() } }
    val styled = remember(text, emphasis, placed, accent) { styledText(text, emphasis, placed, accent) }
    if (ink == null) {
        Text(styled, modifier, style = style)
        return
    }
    val spot = remember(key, text, glyphs) { ReaderSpots.Placed(text, glyphs) }
    DisposableEffect(ink, key, spot) {
        ink.spots.blocks[key] = spot
        onDispose { if (ink.spots.blocks[key] === spot) ink.spots.blocks.remove(key) }
    }
    val hits by remember(ink, glyphs) { derivedStateOf { glyphs?.let(ink::hits).orEmpty() } }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        styled,
        modifier.onGloballyPositioned { spot.at = it }.drawBehind {
            val l = layout?.takeIf { it.layoutInput.text.length == text.length } ?: return@drawBehind
            for ((mark, ranges) in placed) mark.comment?.let { c -> for (r in ranges) drawMark(l, r, c, style.fontSize.toPx()) }
            val current = ink.doc.search.currentHit
            for ((hit, ranges) in hits) for (r in ranges) drawPath(l.getPathForRange(r.first, r.last + 1), if (hit === current) SearchCurrentFill else SearchHitFill)
            ink.selection?.of(key, text.length)?.let { drawPath(l.getPathForRange(it.first, it.last + 1), SELECTED) }
        },
        style = style,
        onTextLayout = { layout = it; spot.layout = it },
    )
}

private fun styledText(text: String, emphasis: List<ReadSpan>, marks: List<Pair<ReadMark, List<IntRange>>>, accent: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    for (e in emphasis) if (e.end > e.start) addStyle(
        SpanStyle(fontWeight = if (e.bold) FontWeight.SemiBold else null, fontStyle = if (e.italic) FontStyle.Italic else null), e.start, e.end.coerceAtMost(text.length),
    )
    for ((mark, ranges) in marks) if (mark.link != null) for (r in ranges) addStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline), r.first, r.last + 1)
}

/** A highlight, underline, strikethrough or squiggly underline over characters [r] of [l], in its own colour. */
private fun DrawScope.drawMark(l: TextLayoutResult, r: IntRange, c: CommentInfo, fontSize: Float) {
    val color = c.color?.let { Color(0xFF000000 or it.toLong()) } ?: Color(0xFFFAD900)
    val alpha = c.opacity.coerceIn(0f, 1f)
    if (c.subtype == "Highlight") {
        drawPath(l.getPathForRange(r.first, r.last + 1), color.copy(alpha = .4f * alpha))
        return
    }
    for (line in l.getLineForOffset(r.first)..l.getLineForOffset(r.last)) {
        val from = maxOf(r.first, l.getLineStart(line))
        val to = minOf(r.last + 1, l.getLineEnd(line, visibleEnd = true))
        if (to <= from) continue
        val box = l.getPathForRange(from, to).getBounds()
        val base = l.getLineBaseline(line)
        when (c.subtype) {
            "StrikeOut" -> (base - .3f * fontSize).let { y -> drawLine(color.copy(alpha = alpha), Offset(box.left, y), Offset(box.right, y), 2.dp.toPx()) }
            "Squiggly" -> drawSquiggle(color.copy(alpha = alpha), box.left, box.right, base + 3.dp.toPx(), 1.5.dp.toPx())
            else -> (base + 3.dp.toPx()).let { y -> drawLine(color.copy(alpha = alpha), Offset(box.left, y), Offset(box.right, y), 2.dp.toPx()) }
        }
    }
}

/** The selection's two handles, which go on over paragraphs and pages and scroll the text at its edges; [top] and [bottom] are where it shows. */
@Composable
internal fun ReaderHandles(ink: ReaderInk, top: Float, bottom: Float) {
    val sel = ink.selection
    val doc = ink.doc
    val density = LocalDensity.current
    val size = with(density) { 20.dp.toPx() }
    var dragged by remember { mutableStateOf<ReadSpot?>(null) }
    fun drag(at: Offset) {
        val fixed = dragged ?: return
        val to = ink.spots.textAt(at, nearest = true) ?: return
        if (to != fixed) ink.select(ReadSelection.between(fixed, to))
    }
    // where the selection is, for the menu: not while it moves
    LaunchedEffect(ink, top, bottom) {
        snapshotFlow { Triple(ink.selection, ink.list.isScrollInProgress || dragged != null, ink.list.firstVisibleItemScrollOffset to ink.list.firstVisibleItemIndex) }.collectLatest { (now, moving, _) ->
            doc.reader.selectionEnds = null
            if (now == null || moving) return@collectLatest
            withFrameNanos { }
            val box = ink.spots.box?.size ?: return@collectLatest
            val from = ink.spots.ends(now.from)?.first ?: Offset(box.width / 2f, top)
            val to = ink.spots.ends(now.to)?.second ?: Offset(box.width / 2f, bottom)
            doc.reader.selectionEnds = from.copy(y = from.y.coerceIn(top, bottom)) to to.copy(y = to.y.coerceIn(top, bottom))
        }
    }
    DisposableEffect(ink) { onDispose { doc.reader.selectionEnds = null } }
    LaunchedEffect(ink, dragged != null) {
        if (dragged == null) return@LaunchedEffect
        val zone = with(density) { 56.dp.toPx() }
        while (true) {
            withFrameNanos { }
            val at = doc.selection.magnifierAt ?: continue
            val by = edgeScroll(at.y, top, bottom, zone) * with(density) { 10.dp.toPx() }
            if (by != 0f && abs(ink.list.scrollBy(by)) > 0f) drag(at)
        }
    }
    if (sel == null) return
    val labels = stringResource(R.string.viewer_selection_start) to stringResource(R.string.viewer_selection_end)
    for (start in listOf(true, false)) {
        Box(
            Modifier.atScreen {
                // read here so the handle goes along with the text
                ink.list.firstVisibleItemScrollOffset + ink.list.firstVisibleItemIndex
                val now = ink.selection
                val at = now?.let { ink.spots.ends(if (start) it.from else it.to)?.second }?.takeIf { it.y in top..bottom + size }
                if (at == null) IntOffset(-10_000, -10_000) else IntOffset((at.x - size / 2f).roundToInt(), at.y.roundToInt())
            }.size(20.dp).pointerInput(ink, start) {
                var target = Offset.Unspecified
                val end = {
                    dragged = null
                    doc.selection.magnifierAt = null
                }
                detectDragGestures(
                    onDragStart = {
                        val now = ink.selection
                        val line = now?.let { ink.spots.ends(if (start) it.from else it.to) }
                        target = line?.let { (a, b) -> (a + b) / 2f } ?: Offset.Unspecified
                        if (now != null && line != null) {
                            dragged = if (start) now.to else now.from
                            doc.selection.magnifierAt = target
                        }
                    },
                    onDragEnd = end, onDragCancel = end,
                ) { change, delta ->
                    change.consume()
                    if (dragged != null) {
                        target += delta
                        doc.selection.magnifierAt = target
                        drag(target)
                    }
                }
            }.semantics { contentDescription = if (start) labels.first else labels.second },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val blue = Color(0xFF4285F4)
                val rad = this.size.width / 2f
                drawCircle(blue, rad, Offset(rad, rad * 1.1f))
                drawRect(blue, topLeft = Offset(if (start) rad else 0f, 0f), size = Size(rad, rad))
            }
        }
    }
}
