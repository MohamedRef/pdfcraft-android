package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * Several imported pages open the grid as soon as their files are copied (#1207); each page's
 * edges and upright turn are found afterwards, one page after another, page 1 first, and its tile
 * switches to the cut-out page when they are. Until then the page is stored as the whole photo
 * with [MARK] after its corners: anything reading the corners sees a whole-photo crop (the first
 * eight numbers), and the mark says the edges are still to be found, also after the app was
 * closed in between.
 */
internal object GridFirst {
    const val MARK = ",edges_pending"

    /** The corners a page is stored with until its edges are found. */
    @JvmField
    val PENDING: String = Store.FULL + MARK

    @JvmStatic
    fun pending(corners: String?): Boolean = corners != null && corners.endsWith(MARK)

    /** Whether an import of [pages] pages from the live import screen opens the grid first. */
    @JvmStatic
    fun applies(onScreen: Boolean, fresh: Boolean, scene: Int, pages: Int, enabled: Boolean): Boolean =
        enabled && onScreen && fresh && pages > 1 && (scene == CaptureScenes.SINGLE || scene == CaptureScenes.BATCH)

    /** Scanner testing's "Several imported pages: open the grid at once, find edges after" (on by default). */
    @JvmStatic
    fun enabled(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).importGridFirst

    @JvmStatic
    fun opened(pages: Int, pending: Int, ms: Long) =
        Diag.event(DiagArea.Scan, "import_grid_first", "pages" to pages, "pending" to pending, "ms" to ms)

    @JvmStatic
    fun found(page: Int, pages: Int, ms: Long, turned: Boolean, failed: Boolean) =
        Diag.event(DiagArea.Scan, "page_edges_found", "page" to page, "pages" to pages, "ms" to ms,
            "turned" to turned, "failed" to failed)

    @JvmStatic
    fun allFound(pages: Int, ms: Long) = Diag.event(DiagArea.Scan, "edges_all_found", "pages" to pages, "ms" to ms)
}
