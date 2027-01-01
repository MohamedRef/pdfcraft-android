package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.engine.ArabicForms
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Selected text of one page: a run of its glyphs, and the rectangles that cover it (points). */
data class SelectedRun(val range: TextRange, val rects: List<FloatArray>) {
    val page get() = range.page.toInt()
}

/**
 * The selected text: one run on a page, one for each page it goes over (#1406), or what reading mode
 * selected (#1404), with the text as it shows there in [read]; and the glyphs its two handles sit on.
 */
data class Selection(val runs: List<SelectedRun>, val startRect: FloatArray?, val endRect: FloatArray?, val read: String? = null) {
    /** Where the selection starts, and the rectangles of that first run. */
    val range get() = runs.first().range
    val rects get() = runs.first().rects
    val last get() = runs.last()

    /** The rectangles to mark on each page. */
    val byPage: Map<Int, List<FloatArray>> = runs.groupBy { it.page }.mapValues { (_, own) -> own.flatMap { it.rects } }
    val chars get() = runs.sumOf { (it.range.end - it.range.start).toInt() }
}

/** A glyph of a page; they compare in reading order. */
internal data class GlyphSpot(val page: UInt, val glyph: UInt) : Comparable<GlyphSpot> {
    override fun compareTo(other: GlyphSpot) = compareValuesBy(this, other, { it.page }, { it.glyph })
}

/** The run on each page from [a] to [b], both selected, whichever comes first; [glyphs] is how many a page has. */
internal fun runsBetween(a: GlyphSpot, b: GlyphSpot, glyphs: (UInt) -> UInt): List<TextRange> {
    val from = minOf(a, b)
    val to = maxOf(a, b)
    return (from.page..to.page).mapNotNull { page ->
        val start = if (page == from.page) from.glyph else 0u
        val end = if (page == to.page) to.glyph + 1u else glyphs(page)
        if (end > start) TextRange(page, start, end) else null
    }
}

/**
 * Selected text. Long-press chooses a word, drag handles refine its bounds, onto the next pages
 * too, and a desktop mouse can select a span.
 */
@Stable
class TextSelectionState(private val engine: Engine, private val doc: ULong, private val scope: CoroutineScope) {
    var selection by mutableStateOf<Selection?>(null)
        private set

    var magnifierAt by mutableStateOf<androidx.compose.ui.geometry.Offset?>(null)

    // Increment whenever a selection is cleared or superseded, so slow native
    // responses cannot bring an old selection back after dismissal/navigation.
    private var revision = 0

    /** Select the word at [p]; false if no text lies within [slopPoints]. */
    suspend fun selectWordAt(p: PagePoint, slopPoints: Float): Boolean {
        val id = ++revision
        val range = query("word_at") {
            engine.session.wordAt(doc, p.page.toUInt(), p.x, p.y, slopPoints)
        } ?: return false
        if (id != revision) return false
        show(listOf(range), id)
        return id == revision && selection?.range == range
    }

    private var span: Pair<PagePoint, PagePoint>? = null
    private var spanJob: Job? = null

    /** Multiple mouse events are conflated to the newest endpoint. */
    fun selectSpan(from: PagePoint, to: PagePoint) {
        span = from to to
        if (spanJob?.isActive == true) return
        val id = ++revision
        spanJob = scope.launch {
            while (true) {
                val (a, b) = span ?: break
                span = null
                val runs = query("drag") { between(spotAt(a) ?: return@query null, spotAt(b) ?: return@query null) }
                if (id != revision) break
                if (span != null || runs == null) continue
                show(runs, id)
            }
        }
    }

    fun selectPage(page: Int) {
        val id = ++revision
        scope.launch {
            val n = query("select_all") { engine.session.glyphCount(doc, page.toUInt()) } ?: return@launch
            if (n == 0u || id != revision) return@launch
            show(listOf(TextRange(page.toUInt(), 0u, n)), id)
        }
    }

    /** The glyph nearest [p]; on the interactive queue. */
    private fun spotAt(p: PagePoint): GlyphSpot? = engine.session.nearestGlyph(doc, p.page.toUInt(), p.x, p.y)?.let { GlyphSpot(p.page.toUInt(), it) }

    private fun between(a: GlyphSpot, b: GlyphSpot) = runsBetween(a, b) { engine.session.glyphCount(doc, it) }

    private data class HandleMove(val start: Boolean, val point: PagePoint, val fixed: GlyphSpot)
    private var handlePending: HandleMove? = null
    private var handleJob: Job? = null
    private var handleStart: Boolean? = null
    private var fixedGlyph: GlyphSpot? = null

    /** The end that stays where it is while the other handle is dragged. */
    private fun Selection.fixedEnd(start: Boolean) = if (start) last.range.let { GlyphSpot(it.page, it.end - 1u) } else GlyphSpot(range.page, range.start)

    /** Capture the stationary end ONCE. It must not change when handles cross. */
    fun beginHandleDrag(start: Boolean) {
        val sel = selection ?: return
        handleJob?.cancel()
        handlePending = null
        handleStart = start
        fixedGlyph = sel.fixedEnd(start)
        ++revision
    }

    /** Leave the last requested endpoint to finish, but reset the next gesture's anchor. */
    fun endHandleDrag() {
        handleStart = null
        fixedGlyph = null
        magnifierAt = null
    }

    /** Only one native query at a time; retain the latest finger position. */
    fun dragHandle(start: Boolean, p: PagePoint) {
        val sel = selection ?: return
        val fixed = if (handleStart == start) fixedGlyph else null
        handlePending = HandleMove(start, p, fixed ?: sel.fixedEnd(start))
        if (handleJob?.isActive == true) return
        val id = revision
        handleJob = scope.launch {
            while (true) {
                val request = handlePending ?: break
                handlePending = null
                // nothing when the finger is over a page with no text (a picture between two pages)
                val runs = query("handle") { between(request.fixed, spotAt(request.point) ?: return@query null) } ?: continue
                if (id != revision) break
                if (handlePending != null) continue
                show(runs, id)
            }
        }
    }

    /** Select [ranges], which reading mode shows as [read]; its own list draws the marks and the handles. */
    suspend fun selectRead(ranges: List<TextRange>, read: String) = show(ranges, ++revision, read)

    /** Native text/geometry is validated before it becomes visible on screen. */
    private suspend fun show(ranges: List<TextRange>, id: Int, read: String? = null) {
        val first = ranges.firstOrNull() ?: return
        val last = ranges.last()
        val (rects, start, end) = query("show") {
            Triple(
                ranges.map { engine.session.textRects(doc, it) },
                engine.session.glyphRect(doc, first.page, first.start),
                engine.session.glyphRect(doc, last.page, last.end - 1u),
            )
        } ?: return
        if (id != revision) return
        val runs = ranges.zip(rects) { range, own -> SelectedRun(range, markupLineRects(own.toList())) }
        if (runs.any { it.rects.isEmpty() } || start.size != 4 || end.size != 4) return
        selection = Selection(runs, start.toFloatArray(), end.toFloatArray(), read)
    }

    /** The selected text for use outside the page: Arabic presentation forms as their letters. */
    suspend fun text(): String? = pageText()?.let(ArabicForms::toLetters)

    /** The selected text exactly as the page holds it, or as reading mode shows it. */
    suspend fun pageText(): String? {
        val sel = selection ?: return null
        sel.read?.let { return it }
        return query("copy") { sel.runs.joinToString("\n") { engine.session.textOf(doc, it.range) } }
    }

    fun clear() {
        ++revision
        selection = null
        magnifierAt = null
        span = null
        spanJob?.cancel()
        spanJob = null
        handlePending = null
        handleJob?.cancel()
        handleJob = null
        handleStart = null
        fixedGlyph = null
    }

    /**
     * A text query on the interactive queue. One taking 100 ms or more, waiting included, is
     * logged (#88): a long press or a handle drag that waits behind other work shows up there.
     * Null when the page's text can't be read: a large document still being prepared, or a damaged
     * page. There is then nothing to select, and it must not stop the app.
     */
    private suspend fun <T : Any> query(kind: String, block: suspend kotlinx.coroutines.CoroutineScope.() -> T?): T? {
        val started = android.os.SystemClock.elapsedRealtime()
        val result = textOrNull(kind) { withContext(engine.interactive, block) }
        val ms = android.os.SystemClock.elapsedRealtime() - started
        if (ms >= SLOW_QUERY_MS) Diag.event(DiagArea.Text, "slow_selection", "kind" to kind, "ms" to ms)
        return result
    }

    private companion object {
        const val SLOW_QUERY_MS = 100L
    }
}

/** [read]'s result, or null when the engine can't read the page's text; the log says which query it was. */
internal suspend fun <T> textOrNull(kind: String, read: suspend () -> T?): T? = try {
    read()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    Diag.failure(DiagArea.Text, kind, e)
    null
}
