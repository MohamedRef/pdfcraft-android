package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's switch for the Remove Watermark filter (#1043). */
object RemoveWatermarkOption {
    /** Whether the filter strip offers Remove Watermark. */
    @JvmStatic fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).removeWatermark
}
