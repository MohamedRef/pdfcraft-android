package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Log lines for the document grid's tiles (#828): how soon each one shows something, and failures. */
internal object ScanTileFacts {
    /** A tile's quick picture is on screen after [ms]; [look] says whether it already has the page's look (#1207). */
    @JvmStatic
    fun draft(ms: Long, look: Boolean) = Diag.event(DiagArea.Scan, "tile_draft", "ms" to ms, "look" to look)

    /** Scanner testing's "Document grid: show each page's look at once from a small copy" (#1207, on by default). */
    @JvmStatic
    fun lookDrafts(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).gridLookDraft

    @JvmStatic
    fun made(ms: Long, filter: Int) = Diag.event(DiagArea.Scan, "tile_made", "ms" to ms, "filter" to filter)

    @JvmStatic
    fun masterStages(trimMs: Long, decodeMs: Long, lookMs: Long, saveMs: Long, totalMs: Long, width: Int, height: Int, sharpTrim: Boolean, quality: Int) =
        Diag.event(DiagArea.Scan, "pro_master_stages", "trim_ms" to trimMs, "decode_ms" to decodeMs, "look_ms" to lookMs,
            "save_ms" to saveMs, "total_ms" to totalMs, "width" to width, "height" to height, "sharp_trim" to sharpTrim, "jpeg_quality" to quality)

    @JvmStatic
    fun importedToGrid(pages: Int) = Diag.event(DiagArea.Scan, "import_opened_grid", "pages" to pages)

    @JvmStatic
    fun gridReady(pages: Int, ms: Long) = Diag.event(DiagArea.Scan, "grid_ready", "pages" to pages, "ms" to ms)

    /** #1123: the grid found [pages] of [total] tiles not made for their latest result and makes them again. */
    @JvmStatic
    fun remade(pages: Int, total: Int) = Diag.event(DiagArea.Scan, "tiles_remade", "pages" to pages, "total" to total)

    @JvmStatic
    fun failed(failure: Throwable) =
        Diag.event(DiagArea.Scan, "tile_failed", "error" to failure.javaClass.simpleName)
}
