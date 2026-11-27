package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

internal object CameraCaptureDiagnostics {
    private fun options(context: Context) =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null))

    @JvmStatic fun cardEnabled(context: Context) = options(context).captureCard
    @JvmStatic fun modelBounds(context: Context) = options(context).modelCameraBounds

    @JvmStatic fun tracking(samples: Int, found: Int, held: Int, spanMs: Long) {
        Diag.event(DiagArea.Scan, "camera_outline_window", "samples" to samples, "detected" to found,
            "held" to held, "span_ms" to spanMs)
    }

    @JvmStatic fun captured(context: Context, card: Boolean, live: Boolean, filter: Int, crop: String, batch: Boolean, modelBounds: Boolean) {
        if (!Diag.enabled()) return
        val pack = ScanModelAssets.route(context)
        Diag.event(DiagArea.Scan, "camera_capture_preview", "capture_card" to card,
            "live_filter" to live, "filter" to filter, "corners" to crop, "batch" to batch, "model_camera_bounds" to modelBounds,
            "pack_source" to pack.packSource, "pack_revision" to pack.packRevision)
    }
}
