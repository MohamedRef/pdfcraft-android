package org.folioscan.mobile

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanRadarNetwork
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.nio.ByteBuffer

/** Classifies a page only when the scanner can open the verified radar graph. */
internal object RustRadar {
    private const val SHA256 = "fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f"
    private val graph = ScanModelAssets.Graph("radar", SHA256, ::ScanRadarNetwork)

    @JvmStatic
    fun classifyIfAvailable(context: Context, source: Bitmap): Int? {
        val radar = graph.get(context) ?: return null
        require(source.config == Bitmap.Config.ARGB_8888)
        val pixels = ByteBuffer.allocate(source.byteCount)
        source.copyPixelsToBuffer(pixels)
        val kind = radar.classify(pixels.array(), source.width.toUInt(), source.height.toUInt(), source.rowBytes.toUInt())
        check(kind in 0..8) { "Radar model returned an invalid document class" }
        Diag.event(DiagArea.Scan, "radar_class", "engine" to "rust_rten", "class" to kind)
        return kind
    }
}
