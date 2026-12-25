package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.io.InterruptedIOException

/** What the scanner does so one failure does not cost the rest of the work, and its log lines. */
internal object ScanKeep {
    /**
     * Whether [failure] leaves just its file out of an import of [files] files. Only for [picked]
     * files: a camera photo is never dropped, its import stops and the camera's record keeps it.
     * Cancel ([InterruptedIOException]) always stops the import.
     */
    @JvmStatic
    fun leaveOut(failure: Throwable, files: Int, picked: Boolean): Boolean =
        picked && files > 1 && failure !is InterruptedIOException

    @JvmStatic
    fun leftOut(files: Int, total: Int) = Diag.event(DiagArea.Scan, "import_files_left_out", "files" to files, "total" to total)

    /** Looking for page [page]'s edges failed: it is kept as the whole photo. */
    @JvmStatic
    fun wholePhoto(page: Int, failure: Throwable) =
        Diag.event(DiagArea.Scan, "import_edges_failed", "page" to page, "error" to failure.javaClass.simpleName)

    /** Markup opened again on its unsaved marks after the screen was made again. */
    @JvmStatic
    fun markupKept(chars: Int) = Diag.event(DiagArea.Scan, "markup_kept", "chars" to chars)
}
