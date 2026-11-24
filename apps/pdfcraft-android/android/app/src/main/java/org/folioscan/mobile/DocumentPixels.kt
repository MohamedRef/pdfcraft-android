package org.folioscan.mobile

import android.content.Context
import android.util.Log
import io.github.artcraftandroid.pdfcraft.core.ScanPixelBackend
import java.io.File

/** Android codecs and the optional on-device inference runtime for PDF Craft's scanner. */
internal class DocumentPixels(ctx: Context) : ScanPixelBackend {
    private val context = ctx.applicationContext
    init { PageJpeg.configure(context); ScanFilters.initialize(context) }

    override fun render(path: String, corners: List<Float>, preset: Int, amount: Int,
        adjustments: io.github.artcraftandroid.pdfcraft.core.DocumentAdjustments?): String? =
        runCatching { MagicProPageCache.render(context, File(path), corners.toFloatArray(), preset, amount, adjustments?.brightness ?: 0, adjustments?.contrast ?: 0, adjustments?.detail ?: 100).absolutePath }
            .onFailure { Log.e("PdfCraftScan", "Could not render scan preset $preset", it) }.getOrNull()

    override fun borders(path: String): List<Float>? {
        if (!LearnedCorners.available(context)) return null
        return runCatching {
            val header = PageJpeg.describe(context, File(path))
            val bitmap = header.read(Int.MAX_VALUE)
            try { LearnedCorners.detect(context, bitmap, header.displayWidth, header.displayHeight)?.toList().orEmpty() }
            finally { bitmap.recycle() }
        }.onFailure { Log.w("PdfCraftScan", "Could not read page border", it) }.getOrNull()
    }
}
