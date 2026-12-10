package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.core.scanForegroundTile

/** The native adapter samples the Android bitmap; the self-contained Rust scanner chooses the sheet. */
internal object ForegroundSheet {
    private val available = try {
        System.loadLibrary("pdfcraft_foreground")
        true
    } catch (failure: UnsatisfiedLinkError) {
        android.util.Log.w("PdfCraftScan", "Foreground bitmap sampling unavailable", failure)
        false
    }

    @JvmStatic private external fun select(source: Bitmap, parent: FloatArray): FloatArray?

    // Called by the bitmap adapter. A miss keeps the caller's original proposal.
    @JvmStatic private fun selectTile(gray: ByteArray): FloatArray? =
        scanForegroundTile(gray).takeIf { it.size == 8 }?.toFloatArray()

    private fun candidate(source: Bitmap, parent: FloatArray): FloatArray? {
        if (!available || source.config != Bitmap.Config.ARGB_8888) return null
        return select(source, parent)?.takeIf(Images::valid)
    }

    @JvmStatic fun still(context: Context, source: Bitmap, parent: FloatArray): FloatArray? {
        val enabled = OverlapCrop.enabled(context)
        val front = if (enabled) candidate(source, parent) else null
        val decision = when {
            !enabled -> "disabled"
            !available || source.config != Bitmap.Config.ARGB_8888 -> "sampler-unavailable"
            front == null -> "baseline"
            else -> "recovered"
        }
        Diag.event(DiagArea.Scan, "still_border_check", "sheet_check" to enabled, "decision" to decision)
        return front
    }

    @JvmStatic fun find(context: Context, source: Bitmap, parent: FloatArray): FloatArray? {
        if (!Images.valid(parent) || !OverlapCrop.enabled(context)) return null
        return candidate(source, parent)
    }
}
