package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Going to a contents entry or a suggested heading (#948): the page at once, as before, then the
 * heading's own words found on that page brought into view and flashed, as a tapped link's area
 * is. A title not found as text there (a scan without OCR, an entry named otherwise) leaves the
 * plain jump.
 */
fun AppViewModel.goToHeading(doc: OpenDocument, page: Int, title: String?, top: Float?) {
    val v = doc.viewer
    v.goToPage(page, top)
    // where the jump left the view: if it moves before the words are found, the reader moved on
    val landed = Triple(v.scrollX, v.scrollY, v.zoom)
    val queries = headingQueries(title)
    if (queries.isEmpty()) return
    val eng = engine ?: return
    viewModelScope.launch {
        val rects = runCatching {
            withContext(eng.documentText) {
                for (q in queries) {
                    val hits = eng.session.findInPage(doc.id, page.toUInt(), q, false, false, false)
                    if (hits.isNotEmpty()) return@withContext hits.map { it.rects.toFloatArray() }
                }
                emptyList()
            }
        }.getOrDefault(emptyList())
        val pick = nearestHeadingHit(rects, top)
        // The lookup can wait behind a running search on the text thread: by then the reader may
        // have switched documents, scrolled or gone back from the jump, and a late flash must not
        // pull them back. The view's own position tells, not the current page, which for a
        // heading low on its page or in a spread can be the page beside it.
        if (pick < 0 || document !== doc || !viewStayed(landed, Triple(v.scrollX, v.scrollY, v.zoom))) return@launch
        val box = boundingRect(rects[pick]) ?: return@launch
        flashRegion(doc, page, box)
    }
}

/** The view is where the jump left it, give or take a pixel of rounding. */
internal fun viewStayed(landed: Triple<Float, Float, Float>, now: Triple<Float, Float, Float>): Boolean =
    kotlin.math.abs(landed.first - now.first) < 1f && kotlin.math.abs(landed.second - now.second) < 1f && landed.third == now.third

/**
 * What to look for on the page (#948): the title with its spaces tidied, then its first five
 * words when the title runs on (a long heading can break differently in the page's text).
 */
internal fun headingQueries(title: String?): List<String> {
    val t = title?.trim()?.replace(Regex("\\s+"), " ")?.take(200).orEmpty()
    if (t.isEmpty() || t == "…") return emptyList()
    val words = t.split(' ')
    return if (words.size > 5) listOf(t, words.take(5).joinToString(" ")) else listOf(t)
}

/** The hit (each the flattened line rectangles of one match) nearest [top] points down the page; the first without it; -1 for none. */
internal fun nearestHeadingHit(hits: List<FloatArray>, top: Float?): Int {
    if (hits.isEmpty()) return -1
    if (top == null || !top.isFinite()) return 0
    var best = -1
    var bestGap = Float.MAX_VALUE
    for ((i, r) in hits.withIndex()) {
        if (r.size < 4) continue
        val gap = kotlin.math.abs(r[1] - top)
        if (gap < bestGap) { best = i; bestGap = gap }
    }
    return best
}

/** The rectangle around flattened `x0, y0, x1, y1` line rectangles; null when there are none. */
internal fun boundingRect(rects: FloatArray): FloatArray? {
    if (rects.size < 4) return null
    var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
    var k = 0
    while (k + 3 < rects.size) {
        x0 = minOf(x0, rects[k]); y0 = minOf(y0, rects[k + 1]); x1 = maxOf(x1, rects[k + 2]); y1 = maxOf(y1, rects[k + 3])
        k += 4
    }
    return floatArrayOf(x0, y0, x1, y1)
}
