package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.net.Uri
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * A PDF imported into the scanner (#1206). Its pages are already flat and upright, so they come in
 * as they are: kept whole ([CaptureScenes.PRESERVE_SOURCE]), not turned, in the Original look.
 * Running them through the photo path let the edge finder cut a page down to a table or a framed
 * box and Magic Pro re-draw clean print. Crop, turn and looks stay available by hand.
 * Testing option `pdfPagesAsIs` (Scanner testing); log `pdf_import`.
 */
internal object PdfImportFacts {
    /** The look a page from a PDF starts in: Original. */
    const val PAGE_LOOK = 0

    /** How far into a file the `%PDF-` header may start (the format allows junk before it). */
    private const val HEADER_WINDOW = 1024

    private val HEADER = "%PDF-".toByteArray(Charsets.US_ASCII)

    /** Scanner testing: PDF pages as they are (on), or through the photo path as before (off). */
    @JvmStatic
    fun asIs(context: Context): Boolean = BookScanFacts.options(context).pdfPagesAsIs

    /** Whether [head] (the first [length] bytes of a file) holds a PDF header near its start. */
    @JvmStatic
    fun looksLikePdf(head: ByteArray, length: Int): Boolean {
        val end = minOf(length, head.size, HEADER_WINDOW) - HEADER.size
        for (start in 0..end) {
            var match = true
            for (k in HEADER.indices) if (head[start + k] != HEADER[k]) { match = false; break }
            if (match) return true
        }
        return false
    }

    /**
     * Whether a provider's type alone can't settle that a file is a picture, so its first bytes
     * are read: no type, a generic one, or anything that is neither a picture nor a PDF.
     */
    @JvmStatic
    fun needsSniff(mime: String?): Boolean {
        val type = mime?.lowercase()?.trim().orEmpty()
        return !type.startsWith("image/") && type != "application/pdf"
    }

    /** Whether [uri] is a PDF: by its type, or by its first bytes when the type doesn't say. */
    @JvmStatic
    fun isPdf(context: Context, uri: Uri): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if ("application/pdf".equals(mime, ignoreCase = true)) return true
        if (!needsSniff(mime)) return false
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val head = ByteArray(HEADER_WINDOW)
                var read = 0
                while (read < head.size) {
                    val n = input.read(head, read, head.size - read)
                    if (n < 0) break
                    read += n
                }
                looksLikePdf(head, read)
            } ?: false
        }.getOrDefault(false)
    }

    /** The crop a page starts with: kept whole for a PDF page taken as it is, else [found]. */
    @JvmStatic
    fun startCrop(asIs: Boolean, found: String): String = if (asIs) CaptureScenes.PRESERVE_SOURCE else found

    /** The look a page starts in: Original for a PDF page taken as it is, else [preferred]. */
    @JvmStatic
    fun startLook(asIs: Boolean, preferred: Int): Int = if (asIs) PAGE_LOOK else preferred

    @JvmStatic
    fun logged(pages: Int, files: Int, asIs: Boolean, millis: Long) = Diag.event(
        DiagArea.Scan, "pdf_import", "pages" to pages, "files" to files, "as_is" to asIs, "ms" to millis,
    )
}
