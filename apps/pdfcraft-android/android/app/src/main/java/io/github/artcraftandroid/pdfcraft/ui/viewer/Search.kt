package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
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
class SearchState internal constructor(
    private val scope: CoroutineScope,
    /** The hits on some pages for a text, with the case and whole-word options, however it is written. */
    private val find: suspend (pages: List<Int>, text: String, case: Boolean, whole: Boolean) -> List<SearchHit>,
) {
    constructor(engine: Engine, doc: ULong, scope: CoroutineScope) : this(scope, { pages, text, case, whole ->
        withContext(engine.documentText) { engine.session.findInPages(doc, pages.map { it.toUInt() }, text, case, whole, false) }
    })

    var query by mutableStateOf("")
        private set
    var caseSensitive by mutableStateOf(false)
    var wholeWords by mutableStateOf(false)

    /**
     * Only the letters as typed show, with the other [spellings] the reader chose (#1228, #1377): on
     * while Replace is open, which changes exactly what it is asked to, so what shows is what it
     * would change.
     */
    var exact: Boolean
        get() = exactOnly
        set(value) {
            if (exactOnly == value) return
            exactOnly = value
            sift()
        }
    private var exactOnly by mutableStateOf(false)

    /** The hits that show, in reading order. */
    val hits = mutableStateListOf<SearchHit>()

    /** Every hit, however it is written, in reading order; [hits] are of them. */
    private val found = mutableStateListOf<SearchHit>()

    /** Whether the search has no hit at all, also none that [exact] leaves out. */
    val foundNothing: Boolean get() = found.isEmpty()

    /** The spellings to replace too, as [spellingKey] has them. */
    private val chosen = mutableStateListOf<String>()

    /** The other ways the text looked for is written in the document, while [exact], the most frequent first. */
    val spellings: List<Spelling> by derivedStateOf { if (exactOnly) spellingsOf(found, caseSensitive, chosen) else emptyList() }

    /** Show, and replace, the hits written as [s] too, or leave them out again. */
    fun choose(s: Spelling) {
        val key = spellingKey(s.text, caseSensitive)
        if (!chosen.remove(key)) chosen.add(key)
        sift()
    }

    private fun shows(hit: SearchHit) = !exactOnly || hit.spelling.isEmpty() || spellingKey(hit.spelling, caseSensitive) in chosen

    /** Make [hits] of [found] again; the hit on screen stays, or the next one that shows takes its place. */
    private fun sift() {
        val at = currentHit?.let { found.indexOf(it) } ?: 0
        val before = found.subList(0, at.coerceAtLeast(0)).count(::shows)
        val shown = found.filter(::shows)
        hits.clear()
        hits.addAll(shown)
        current = if (shown.isEmpty()) -1 else before.coerceAtMost(shown.lastIndex)
    }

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
        if (text != query) chosen.clear()
        query = text
        hits.clear()
        found.clear()
        current = -1
        searched = 0
        if (text.isBlank() || pageCount <= 0) {
            running = false
            return
        }
        running = true
        val case = caseSensitive
        val whole = wholeWords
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
                    val read = runCatching { find(batch, text, case, whole) }.getOrDefault(emptyList())
                    // stopped meanwhile: the pages counted from here on are the new search's
                    ensureActive()
                    for (all in read.groupBy { it.range.page.toInt() }.values) {
                        found.addAll(insertionPoint(found, all.first().range.page.toInt()), all)
                        val pageHits = all.filter(::shows)
                        if (pageHits.isEmpty()) continue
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
                        "ms" to android.os.SystemClock.elapsedRealtime() - started, "first_hit_ms" to firstHitMs, "finished" to finished, "exact" to exactOnly,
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
        found.clear()
        chosen.clear()
        current = -1
        searched = 0
        running = false
    }

    val currentHit: SearchHit? get() = hits.getOrNull(current)
}

/** A way the text looked for is written, other than as typed: [count] hits have it; [chosen] to be replaced too. */
data class Spelling(val text: String, val count: Int, val chosen: Boolean)

/** Hits with the same key are one [Spelling]: capitals count only in a search that minds them. */
internal fun spellingKey(text: String, caseSensitive: Boolean): String = if (caseSensitive) text else text.lowercase()

internal fun spellingsOf(hits: List<SearchHit>, caseSensitive: Boolean, chosen: Collection<String>): List<Spelling> =
    hits.filter { it.spelling.isNotEmpty() }.groupBy { spellingKey(it.spelling, caseSensitive) }
        .map { (key, same) -> Spelling(same.first().spelling, same.size, key in chosen) }.sortedByDescending { it.count }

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
