package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Magic Pro: white paper and darker print" (#1041) and its log line. */
internal object MagicProFinishOption {
    @JvmStatic
    fun on(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).magicProCrisp

    /** Part of every rendered result's cache key, so turning the option over remakes the pages. */
    @JvmStatic
    fun recipe(context: Context): String = if (on(context)) "|magic-pro-finish-v1" else ""

    @JvmStatic
    fun applied(ms: Long, width: Int, height: Int) =
        Diag.event(DiagArea.Scan, "magic_pro_finish", "ms" to ms, "width" to width, "height" to height,
            "white" to MagicProFinish.WHITE, "black" to MagicProFinish.BLACK)
}
