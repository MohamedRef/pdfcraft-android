package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.content.Intent
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Where the scanner goes after Enhance, and one-tap Save to Gallery (#1042). */
internal object ScanFlowFacts {
    /** Whether the scan came from another app's Share (one picture or several). */
    @JvmStatic
    fun sharedIn(action: String?): Boolean = Intent.ACTION_SEND == action || Intent.ACTION_SEND_MULTIPLE == action

    /** Whether Enhance's tick opens the document rather than the page review screen. */
    @JvmStatic
    fun straightToDocument(shared: Boolean, optionOn: Boolean): Boolean = shared && optionOn

    /** Scanner testing's "Shared pictures: open the document right after Enhance" (on by default). */
    @JvmStatic
    fun optionOn(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).sharedToDocument

    @JvmStatic
    fun afterEnhance(toDocument: Boolean, shared: Boolean) =
        Diag.event(DiagArea.Scan, "scan_after_enhance", "next" to if (toDocument) "document" else "review", "shared" to shared)

    @JvmStatic
    fun galleryAll(pages: Int, saved: Int) = Diag.event(DiagArea.Scan, "scan_gallery_all", "pages" to pages, "saved" to saved)
}
