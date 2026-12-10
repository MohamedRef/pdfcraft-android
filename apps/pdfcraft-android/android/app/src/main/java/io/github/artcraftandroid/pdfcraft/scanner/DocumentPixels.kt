package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.util.Log
import io.github.artcraftandroid.pdfcraft.core.ScanPixelBackend
import java.io.File

/** Android codecs for PDF Craft's scanner. */
internal class DocumentPixels(ctx: Context) : ScanPixelBackend {
    private val context = ctx.applicationContext
    init { PageJpeg.configure(context); ScanFilters.initialize(context) }

    override fun render(path: String, corners: List<Float>, preset: Int, amount: Int,
        adjustments: io.github.artcraftandroid.pdfcraft.core.DocumentAdjustments?): String? =
        runCatching { ProScanPageCache.render(context, File(path), corners.toFloatArray(), preset, amount, adjustments?.brightness ?: 0, adjustments?.contrast ?: 0, adjustments?.detail ?: 100).absolutePath }
            .onFailure { Log.e("PdfCraftScan", "Could not render scan preset $preset", it) }.getOrNull()
}
