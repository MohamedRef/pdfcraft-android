package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** The testing option and log of swiping between pages in the page editor (#1208). */
object PageSwipes {
    /** Whether the page follows the finger and the next one slides in (ScanLab `pageDrag`). */
    @JvmStatic
    fun follows(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).pageDrag

    /** A swipe moved from page [from] to page [to] (0-based) in a right-to-left layout or not. */
    @JvmStatic
    fun logMoved(from: Int, to: Int, rtl: Boolean, follow: Boolean) =
        Diag.event(DiagArea.Scan, "editor_page_swipe", "from" to from, "to" to to, "rtl" to rtl, "follow" to follow)
}
