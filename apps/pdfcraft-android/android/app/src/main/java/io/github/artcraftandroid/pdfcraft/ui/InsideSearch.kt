package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.engine.HitKind
import io.github.artcraftandroid.pdfcraft.engine.LibraryIndex
import io.github.artcraftandroid.pdfcraft.engine.LibraryItem
import io.github.artcraftandroid.pdfcraft.engine.SearchFold
import io.github.artcraftandroid.pdfcraft.engine.SearchHit
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive
import io.github.artcraftandroid.pdfcraft.ui.home.FileRow

/** A PDF whose inside is indexed and searched (#1230). */
internal data class IndexTarget(val uri: String, val name: String)

/**
 * Every PDF the app knows, each once: the [rows] of this device and Recent, the newest first, then
 * the library's other [items]. A file listed at another address than the library's keeps the
 * library's, which is the one its bookmarks and tags are under.
 */
internal fun indexTargets(items: List<LibraryItem>, rows: List<FileRow>): List<IndexTarget> {
    val byUri = items.associateBy { it.uri }
    val byPath = items.filter { it.path != null }.associateBy { it.path }
    val listed = rows.sortedByDescending { it.date }.map { r ->
        val item = byUri[r.key] ?: r.thumbPath?.let { byPath[it] }
        IndexTarget(item?.uri ?: r.key, r.name)
    }
    return (listed + items.map { IndexTarget(it.uri, it.name) }).distinctBy { it.uri }
}

/** The address a saved scan's hits have: scans are drafts of the scanner, not files. */
private const val SCAN = "pdfcraft-scan:"

internal fun scanUri(id: Long): String = SCAN + id

/** The saved scan a hit is in, or null when it is in a file. */
internal fun scanIdOf(uri: String): Long? = if (uri.startsWith(SCAN)) uri.removePrefix(SCAN).toLongOrNull() else null

/**
 * Hits for the folded query [q] in saved scans: a title that has it, and the first match in each
 * page's recognized text, at most [perScan] in one scan and [limit] in all. [pages] come scan by
 * scan, in page order.
 */
internal fun scanHits(pages: List<ScanArchive.PageText>, q: String, perScan: Int = 3, limit: Int = 60): List<SearchHit> {
    if (q.length < 2) return emptyList()
    val out = ArrayList<SearchHit>()
    for ((id, own) in pages.groupBy { it.document }) {
        val title = own.first().title
        val name = SearchFold.of(title).find(q)?.let { SearchHit(scanUri(id), title, -1, HitKind.Name, title, it.start, it.end - it.start) }
        out += (sequenceOf(name) + own.asSequence().map { LibraryIndex.hit(scanUri(id), title, it.index, HitKind.Text, it.text, q) })
            .filterNotNull().take(minOf(perScan, limit - out.size))
        if (out.size >= limit) break
    }
    return out
}
