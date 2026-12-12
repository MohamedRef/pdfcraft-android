package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Pro Scan: white paper and darker print" (#1041), "sharper text edges" (#1052), "grey paper in shadow" (#1054) and the log line. */
internal object ProScanFinishOption {
    @JvmStatic
    fun on(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).proScanCrisp

    /** Whether the finish first sharpens the lightness its curve reads (#1052). */
    @JvmStatic
    fun sharpen(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).proScanSharp

    /** Whether the portable Pro Scan greys the amplified colour noise of shadowed paper (#1054). */
    @JvmStatic
    fun shadowGrey(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).proScanShadowGrey

    /** Part of every rendered result's cache key, so turning any option over remakes the pages. */
    @JvmStatic
    fun recipe(context: Context): String = RemoveShadowsOption.recipe(context) + when {
        !on(context) -> ""
        sharpen(context) -> "|pro-scan-finish-v1|pro-scan-sharp-v1"
        else -> "|pro-scan-finish-v1"
    } + if (shadowGrey(context)) "|pro-scan-shadow-grey-v1" else ""

    @JvmStatic
    fun applied(ms: Long, width: Int, height: Int, sharpenRadius: Int) =
        Diag.event(DiagArea.Scan, "pro_scan_finish", "ms" to ms, "width" to width, "height" to height,
            "white" to ProScanFinish.WHITE, "black" to ProScanFinish.BLACK, "sharpen_radius" to sharpenRadius)
}
