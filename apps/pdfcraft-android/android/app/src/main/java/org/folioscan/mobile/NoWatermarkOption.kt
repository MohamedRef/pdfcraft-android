package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's switch for the No Watermark filter (#1043). */
object NoWatermarkOption {
    /** Whether the filter strip offers No Watermark. */
    @JvmStatic fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).noWatermark
}
