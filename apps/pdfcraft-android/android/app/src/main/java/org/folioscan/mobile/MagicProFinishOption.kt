package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Magic Pro: white paper and darker print" (#1041), "sharper text edges" (#1052) and the log line. */
internal object MagicProFinishOption {
    @JvmStatic
    fun on(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).magicProCrisp

    /** Whether the finish first sharpens the lightness its curve reads (#1052). */
    @JvmStatic
    fun sharpen(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).magicProSharp

    /** Part of every rendered result's cache key, so turning either option over remakes the pages. */
    @JvmStatic
    fun recipe(context: Context): String = when {
        !on(context) -> ""
        sharpen(context) -> "|magic-pro-finish-v1|magic-pro-sharp-v1"
        else -> "|magic-pro-finish-v1"
    }

    @JvmStatic
    fun applied(ms: Long, width: Int, height: Int, sharpenRadius: Int) =
        Diag.event(DiagArea.Scan, "magic_pro_finish", "ms" to ms, "width" to width, "height" to height,
            "white" to MagicProFinish.WHITE, "black" to MagicProFinish.BLACK, "sharpen_radius" to sharpenRadius)
}
