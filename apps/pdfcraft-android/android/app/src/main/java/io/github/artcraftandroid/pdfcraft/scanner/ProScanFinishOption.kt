package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Pro Scan: white paper and darker print" (#1041), "sharper text edges" (#1052), "grey paper in shadow" (#1054), "printed grey fills" and "flash glare" (#1112), and the log line. */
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

    /** Whether Pro Scan's light step keeps printed fills grey (#1112). */
    @JvmStatic
    fun printedFills(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).proScanFills

    /** Whether Pro Scan's light step takes a flash's glare away (#1112). */
    @JvmStatic
    fun flashGlare(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).proScanGlare

    /** Whether the Pro Scan trim is straightened with bicubic sampling instead of bilinear (text sharpness, after #1212). */
    @JvmStatic
    fun sharpTrim(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).sharpTrim

    /** The Pro Scan master's JPEG quality over 2 MP (it is the PDF's page image): 75 with "Pro Scan: save pages at quality 75" on, 60 off. */
    @JvmStatic
    fun masterQuality(context: Context): Int =
        if (ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).masterQuality75) 75 else 60

    /** Part of every rendered result's cache key, so turning any option over remakes the pages. */
    @JvmStatic
    fun recipe(context: Context): String = FingerPrintGuard.recipe(BookScanFacts.options(context)) + RemoveShadowsOption.recipe(context) + when {
        !on(context) -> ""
        sharpen(context) -> "|pro-scan-finish-v1|pro-scan-sharp-v1"
        else -> "|pro-scan-finish-v1"
    } + (if (shadowGrey(context)) "|pro-scan-shadow-grey-v1" else "") +
        (if (printedFills(context)) "" else "|pro-scan-fills-off") + (if (flashGlare(context)) "" else "|pro-scan-glare-off") +
        (if (sharpTrim(context)) "|trim-sharp-v1" else "") + (if (masterQuality(context) != 60) "|master-q${masterQuality(context)}" else "")

    @JvmStatic
    fun applied(ms: Long, width: Int, height: Int, sharpenRadius: Int) =
        Diag.event(DiagArea.Scan, "pro_scan_finish", "ms" to ms, "width" to width, "height" to height,
            "white" to ProScanFinish.WHITE, "black" to ProScanFinish.BLACK, "sharpen_radius" to sharpenRadius)
}
