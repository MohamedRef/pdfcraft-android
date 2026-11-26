package org.folioscan.mobile

import android.content.res.AssetManager
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanIlluminationNetwork
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Background estimate using the optional, digest-pinned RTen graph. */
internal object RustIllumination {
    private const val MODEL_SHA256 = "fa6c08d7e0bcb817432c5d64ce044b22b465262db0f59d1ad619371dfe0dedef"
    private var checkedAssets: AssetManager? = null
    private var network: ScanIlluminationNetwork? = null

    @Synchronized
    private fun model(assets: AssetManager): ScanIlluminationNetwork? {
        if (checkedAssets === assets) return network
        val bytes = try {
            assets.open("pro-graphs/background.onnx").use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            null
        }
        network = bytes?.let {
            val digest = MessageDigest.getInstance("SHA-256").digest(it)
                .joinToString("") { value -> "%02x".format(value) }
            check(digest == MODEL_SHA256) { "Unrecognized local background model" }
            ScanIlluminationNetwork(it)
        }
        checkedAssets = assets
        return network
    }

    @JvmStatic
    fun fieldIfAvailable(assets: AssetManager, input: FloatArray, pipeline: String): FloatArray? {
        val illumination = model(assets)
        if (illumination == null) {
            Diag.event(DiagArea.Scan, "pro_illumination_field", "engine" to "mnn", "pipeline" to pipeline)
            return null
        }
        require(input.size == 3 * SIDE * SIDE) { "Expected a 480 × 480 RGB illumination tensor" }
        val bytes = ByteBuffer.allocate(input.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(input)
        val result = illumination.field(bytes.array())
        require(result.size == input.size * Float.SIZE_BYTES) { "Unexpected Rust illumination field shape" }
        val values = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val field = FloatArray(input.size).also(values::get)
        Diag.event(DiagArea.Scan, "pro_illumination_field", "engine" to "rust_rten", "pipeline" to pipeline)
        return field
    }

    private const val SIDE = 480
}
