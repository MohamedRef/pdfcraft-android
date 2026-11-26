package org.folioscan.mobile

import android.content.res.AssetManager
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanRadarNetwork
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Classifies a page only when the private comparison build supplies the verified radar graph. */
internal object RustRadar {
    private const val SHA256 = "fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f"
    private var checkedAssets: AssetManager? = null
    private var network: ScanRadarNetwork? = null

    @Synchronized
    private fun model(assets: AssetManager): ScanRadarNetwork? {
        if (checkedAssets === assets) return network
        val bytes = try {
            assets.open("pro-graphs/radar.onnx").use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            null
        }
        network = bytes?.let {
            val digest = MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { byte -> "%02x".format(byte) }
            check(digest == SHA256) { "Unrecognized local radar model" }
            ScanRadarNetwork(it)
        }
        checkedAssets = assets
        return network
    }

    @JvmStatic
    fun classifyIfAvailable(assets: AssetManager, source: Bitmap): Int? {
        val radar = model(assets) ?: return null
        require(source.config == Bitmap.Config.ARGB_8888)
        val pixels = ByteBuffer.allocate(source.byteCount)
        source.copyPixelsToBuffer(pixels)
        val kind = radar.classify(pixels.array(), source.width.toUInt(), source.height.toUInt(), source.rowBytes.toUInt())
        check(kind in 0..8) { "Radar model returned an invalid document class" }
        Diag.event(DiagArea.Scan, "radar_class", "engine" to "rust_rten", "class" to kind)
        return kind
    }
}
