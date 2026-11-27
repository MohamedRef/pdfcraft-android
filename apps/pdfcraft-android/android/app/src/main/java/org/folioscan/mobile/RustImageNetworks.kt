package org.folioscan.mobile

import android.content.Context
import android.content.res.AssetManager
import io.github.artcraftandroid.pdfcraft.core.ScanImageNetwork
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Shared loader for the colour residuals and page displacement fields. */
internal object RustImageNetworks {
    private var source: AssetManager? = null
    private var fingerprints = emptyMap<String, String>()
    private val graphs = mutableMapOf<String, ScanModelAssets.Graph<ScanImageNetwork>>()

    @Synchronized
    private fun graph(context: Context, name: String): ScanModelAssets.Graph<ScanImageNetwork> {
        val assets = (context.applicationContext ?: context).assets
        if (source !== assets) {
            val pins = assets.open("scan-models.sha256").bufferedReader().useLines { rows ->
                rows.filter(String::isNotBlank).associate { row ->
                    val (digest, graph) = row.trim().split(Regex("\\s+"), limit = 2)
                    graph to digest
                }
            }
            graphs.clear()
            fingerprints = pins
            source = assets
        }
        return graphs.getOrPut(name) {
            ScanModelAssets.Graph(name, fingerprints.getValue(name)) { ScanImageNetwork(name, it) }
        }
    }

    /** The scan pack ships every graph as ONNX for the engine; MNN is no longer a fallback (#876). */
    @JvmStatic
    fun missing(name: String): IllegalStateException = IllegalStateException("The scan pack has no $name ONNX graph")

    @JvmStatic
    fun forward(context: Context, name: String, input: FloatArray, count: Int, threads: Int): FloatArray {
        val model = graph(context, name).get(context) ?: throw missing(name)
        val bytes = ByteBuffer.allocate(input.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(input)
        val result = model.infer(bytes.array())
        require(result.size == count * Float.SIZE_BYTES) { "Unexpected $name output size" }
        val output = FloatArray(count)
        ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(output)
        Diag.event(DiagArea.Scan, "scan_image_graph", "graph" to name, "engine" to "rust_rten")
        return output
    }
}
