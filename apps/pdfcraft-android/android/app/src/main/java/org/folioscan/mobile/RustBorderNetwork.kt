package org.folioscan.mobile

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanBorderNetwork
import java.nio.ByteBuffer

/** Process-wide model from the optional, locally prepared scanner pack. */
internal object RustBorderNetwork {
    private val graph = ScanModelAssets.Graph(
        "page-border", "0a7a4157d0569a1dcb00dfee89636599ecfabd6d786d50c8044a2997a44b61a0",
        ::ScanBorderNetwork,
    )

    @JvmStatic fun get(context: Context): ScanBorderNetwork? = graph.get(context)

    @JvmStatic fun bookOuterMask(model: ScanBorderNetwork, source: Bitmap, w: Int, h: Int): ByteArray {
        require(source.config == Bitmap.Config.ARGB_8888)
        val buffer = ByteBuffer.allocate(source.byteCount)
        source.copyPixelsToBuffer(buffer)
        return model.bookOuterMask(buffer.array(), source.width.toUInt(), source.height.toUInt(),
            source.rowBytes.toUInt(), w.toUInt(), h.toUInt())
    }

    @JvmStatic fun geometry(model: ScanBorderNetwork, source: Bitmap, w: Int, h: Int, mode: Int): FloatArray? {
        require(source.config == Bitmap.Config.ARGB_8888)
        val buffer = ByteBuffer.allocate(source.byteCount)
        source.copyPixelsToBuffer(buffer)
        return model.geometry(buffer.array(), source.width.toUInt(), source.height.toUInt(), source.rowBytes.toUInt(),
            w.toUInt(), h.toUInt(), mode).takeIf { it.isNotEmpty() }?.toFloatArray()
    }
}
