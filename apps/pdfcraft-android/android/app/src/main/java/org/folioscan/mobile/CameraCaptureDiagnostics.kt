package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

internal object CameraCaptureDiagnostics {
    @JvmStatic fun cardEnabled(context: Context) =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).captureCard

    @JvmStatic fun captured(card: Boolean, live: Boolean, filter: Int, crop: String, batch: Boolean) {
        Diag.event(DiagArea.Scan, "camera_capture_preview", "capture_card" to card,
            "live_filter" to live, "filter" to filter, "corners" to crop, "batch" to batch)
    }
}
