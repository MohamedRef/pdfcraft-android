package org.folioscan.mobile

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/** Log lines for the document grid's tiles (#828): how soon each one shows something, and failures. */
internal object ScanTileFacts {
    @JvmStatic
    fun draft(ms: Long) = Diag.event(DiagArea.Scan, "tile_draft", "ms" to ms)

    @JvmStatic
    fun made(ms: Long, filter: Int) = Diag.event(DiagArea.Scan, "tile_made", "ms" to ms, "filter" to filter)

    @JvmStatic
    fun masterStages(trimMs: Long, decodeMs: Long, lookMs: Long, saveMs: Long, totalMs: Long, learned: Boolean, width: Int, height: Int) =
        Diag.event(DiagArea.Scan, "pro_master_stages", "trim_ms" to trimMs, "decode_ms" to decodeMs, "look_ms" to lookMs,
            "save_ms" to saveMs, "total_ms" to totalMs, "learned" to learned, "width" to width, "height" to height)

    @JvmStatic
    fun importedToGrid(pages: Int) = Diag.event(DiagArea.Scan, "import_opened_grid", "pages" to pages)

    @JvmStatic
    fun gridReady(pages: Int, ms: Long) = Diag.event(DiagArea.Scan, "grid_ready", "pages" to pages, "ms" to ms)

    @JvmStatic
    fun failed(failure: Throwable) =
        Diag.event(DiagArea.Scan, "tile_failed", "error" to failure.javaClass.simpleName)
}
