package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.pdfcraft.core.SearchHit
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.SearchFold
import io.github.artcraftandroid.pdfcraft.ui.DisplayText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Find in the document: the hits of the current query, found page by page from the page the
 * reader is on and wrapping round, so the first hit shows quickly in a long document. The hits
 * are kept in page order whatever order they were found in.
 */
@Stable
class SearchState(private val engine: Engine, private val doc: ULong, private val scope: CoroutineScope) {
    var query by mutableStateOf("")
        private set
    var caseSensitive by mutableStateOf(false)
    var wholeWords by mutableStateOf(false)

    /**
     * Only the letters as typed match, not other accents or Arabic written another way (#1228): on while Replace is
     * open, which changes exactly what it is asked to, so what shows is what it would change.
     */
    var exact by mutableStateOf(false)

    /** Hits in reading order. */
    val hits = mutableStateListOf<SearchHit>()

    /** The hit the view shows (an index into [hits]), or -1. */
    var current by mutableIntStateOf(-1)
        private set

    /** Pages searched so far, and whether the search is still going. */
    var searched by mutableIntStateOf(0)
        private set
    var running by mutableStateOf(false)
        private set

    private var job: Job? = null

    /**
     * Search for [text] over [pageCount] pages starting at [fromPage]; [onFirst] is called with
     * the first hit found (so the view can go there).
     */
    fun run(text: String, pageCount: Int, fromPage: Int, onFirst: (SearchHit) -> Unit) = start(text, pageCount, fromPage, null, onFirst)

    /**
     * The document's text changed (pages deleted or moved, an undo, text recognized): search it
     * again from [fromPage], so no hit points at a page or a word that is gone. The view stays
     * where it is, and so does the hit on screen when it is still there.
     */
    fun again(pageCount: Int, fromPage: Int) {
        if (query.isNotEmpty()) start(query, pageCount, fromPage, currentHit?.range) {}
    }

    private fun start(text: String, pageCount: Int, fromPage: Int, keep: TextRange?, onFirst: (SearchHit) -> Unit) {
        job?.cancel()
        query = text
        hits.clear()
        current = -1
        searched = 0
        if (text.isBlank() || pageCount <= 0) {
            running = false
            return
        }
        running = true
        val case = caseSensitive
        val whole = wholeWords
        val asTyped = exact
        job = scope.launch {
            var announced = false
            // #87 #88: one summary line per search, also when a new search or clear() stops it
            val started = android.os.SystemClock.elapsedRealtime()
            var firstHitMs = -1L
            var finished = false
            var pagesRead = 0
            var hitCount = 0
            try {
                // #812: a few pages a call, which the engine reads on several cores; between calls
                // the hits found so far show and a new search can stop this one
                for (batch in searchBatches(pageCount, fromPage)) {
                    if (!isActive) return@launch
                    val found = runCatching {
                        withContext(engine.documentText) {
                            engine.session.findInPages(doc, batch.map { it.toUInt() }, text, case, whole, asTyped)
                        }
                    }.getOrDefault(emptyList())
                    // stopped meanwhile: the pages counted from here on are the new search's
                    ensureActive()
                    for (pageHits in found.groupBy { it.range.page.toInt() }.values) {
                        // keep reading order: insert this page's hits where they belong
                        val at = insertionPoint(hits, pageHits.first().range.page.toInt())
                        hits.addAll(at, pageHits)
                        hitCount += pageHits.size
                        if (current >= at) current += pageHits.size
                        val kept = if (keep == null) -1 else pageHits.indexOfFirst { it.range == keep }
                        if (kept >= 0) current = at + kept
                        if (!announced) {
                            announced = true
                            firstHitMs = android.os.SystemClock.elapsedRealtime() - started
                            if (kept < 0) current = at
                            onFirst(pageHits.first())
                        }
                    }
                    searched += batch.size
                    pagesRead += batch.size
                }
                finished = true
                running = false
            } finally {
                if (Diag.enabled()) {
                    Diag.event(
                        DiagArea.Text, "search", "pages" to pageCount, "searched" to pagesRead, "hits" to hitCount,
                        "ms" to android.os.SystemClock.elapsedRealtime() - started, "first_hit_ms" to firstHitMs, "finished" to finished, "exact" to asTyped,
                    )
                }
            }
        }
    }

    /** Step to the next (or previous) hit, wrapping round; the hit to show. */
    fun step(forward: Boolean): SearchHit? {
        if (hits.isEmpty()) return null
        current = if (current < 0) 0 else (current + if (forward) 1 else -1).mod(hits.size)
        return hits[current]
    }

    fun select(index: Int): SearchHit? {
        if (index !in hits.indices) return null
        current = index
        return hits[index]
    }

    fun clear() {
        job?.cancel()
        query = ""
        hits.clear()
        current = -1
        searched = 0
        running = false
    }

    val currentHit: SearchHit? get() = hits.getOrNull(current)
}

/** How many pages one engine call searches (#812). */
internal const val SEARCH_BATCH = 16

/**
 * The pages a search reads, in calls of [batch]: from [fromPage] to the last page, then from the
 * first page round to the one before [fromPage] (#812).
 */
internal fun searchBatches(pageCount: Int, fromPage: Int, batch: Int = SEARCH_BATCH): List<List<Int>> {
    if (pageCount <= 0) return emptyList()
    val start = fromPage.coerceIn(0, pageCount - 1)
    return (0 until pageCount).map { (start + it) % pageCount }.chunked(batch.coerceAtLeast(1))
}

/**
 * The pages checked for text when a search finds nothing: every page of a short document, else
 * [max] pages spread evenly from the first to the last.
 */
fun searchTextSample(pageCount: Int, max: Int = 40): List<Int> {
    if (pageCount <= 0) return emptyList()
    if (pageCount <= max) return (0 until pageCount).toList()
    return (0 until max).map { i -> (i.toLong() * (pageCount - 1) / (max - 1)).toInt() }.distinct()
}

/** The results list's rows: a page heading before the first hit of each page, then the hits, their text cleaned for the UI font (#816). */
sealed interface SearchRow {
    data class Page(val page: Int, val count: Int) : SearchRow
    data class Hit(val index: Int, val page: Int, val context: String) : SearchRow
}

fun searchRows(hits: List<SearchHit>): List<SearchRow> = buildList {
    var i = 0
    while (i < hits.size) {
        val page = hits[i].range.page.toInt()
        var j = i
        while (j < hits.size && hits[j].range.page.toInt() == page) j++
        add(SearchRow.Page(page, j - i))
        for (k in i until j) add(SearchRow.Hit(k, page, DisplayText.clean(hits[k].context).trim()))
        i = j
    }
}

/** Where hits of [page] go in [hits], which are in page order: after every hit of an earlier or the same page (#98). */
internal fun insertionPoint(hits: List<SearchHit>, page: Int): Int {
    var lo = 0
    var hi = hits.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (hits[mid].range.page.toInt() > page) hi = mid else lo = mid + 1
    }
    return lo
}

/** The row of [rows] that shows hit [current], for opening the results list there (#810); 0 when none does. */
internal fun searchRowOf(rows: List<SearchRow>, current: Int): Int =
    rows.indexOfFirst { it is SearchRow.Hit && it.index == current }.coerceAtLeast(0)

/**
 * Where [query] occurs in [line], as the search reads them ([SearchFold]), as start..end-exclusive
 * pairs (#810). With [caseSensitive] or [wholeWords], only what that search would find.
 */
internal fun matchRanges(line: String, query: String, caseSensitive: Boolean = false, wholeWords: Boolean = false): List<IntRange> {
    val q = SearchFold.query(query)
    if (q.isEmpty()) return emptyList()
    val folded = SearchFold.of(line)
    val typed = query.trim().replace(Regex("\\s+"), " ")
    // the capitals are compared without their accents, as the search does
    fun capitals(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).filter(Char::isUpperCase)
    fun part(i: Int) = line.getOrNull(i)?.isLetterOrDigit() == true
    return generateSequence(folded.find(q)) { folded.find(q, it.next) }.map { it.start until it.end }.filter { r ->
        (!caseSensitive || capitals(line.substring(r.first, r.last + 1)) == capitals(typed)) &&
            (!wholeWords || (!part(r.first - 1) && !part(r.last + 1)))
    }.toList()
}

/** A hit's colour on the page, and in the results list (#810); the hit on screen is [SearchCurrentFill]. */
internal val SearchHitFill = androidx.compose.ui.graphics.Color(0x66FFE24D)
internal val SearchCurrentFill = androidx.compose.ui.graphics.Color(0x99E8461E)
