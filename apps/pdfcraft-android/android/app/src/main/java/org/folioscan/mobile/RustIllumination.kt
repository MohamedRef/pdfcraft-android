package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanIlluminationNetwork
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Background estimate using the optional, digest-pinned RTen graph. */
internal object RustIllumination {
    private const val MODEL_SHA256 = "fa6c08d7e0bcb817432c5d64ce044b22b465262db0f59d1ad619371dfe0dedef"
    private val graph = ScanModelAssets.Graph("background", MODEL_SHA256, ::ScanIlluminationNetwork)

    @JvmStatic
    fun fieldIfAvailable(context: Context, input: FloatArray, pipeline: String): FloatArray? {
        val illumination = graph.get(context)
        if (illumination == null) {
            // no other engine runs it any more (#886): the page is not processed (#1010)
            Diag.event(DiagArea.Scan, "pro_illumination_field", "engine" to "missing", "pipeline" to pipeline)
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
