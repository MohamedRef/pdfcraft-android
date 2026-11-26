package org.folioscan.mobile

import android.content.res.AssetManager
import io.github.artcraftandroid.pdfcraft.core.ScanImageNetwork
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Shared loader for the colour residuals and page displacement fields. */
internal object RustImageNetworks {
    private var source: AssetManager? = null
    private var fingerprints = emptyMap<String, String>()
    private val models = mutableMapOf<String, ScanImageNetwork?>()

    @Synchronized
    private fun model(assets: AssetManager, name: String): ScanImageNetwork? {
        if (source !== assets) {
            val pins = assets.open("scan-models.sha256").bufferedReader().useLines { rows ->
                rows.filter(String::isNotBlank).associate { row ->
                    val (digest, graph) = row.trim().split(Regex("\\s+"), limit = 2)
                    graph to digest
                }
            }
            models.clear()
            fingerprints = pins
            source = assets
        }
        if (name in models) return models[name]
        val expected = fingerprints.getValue(name)
        val bytes = try {
            assets.open("pro-graphs/$name.onnx").use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            models[name] = null
            return null
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        check(actual == expected) { "Unrecognized local scanner graph $name" }
        return ScanImageNetwork(name, bytes).also { models[name] = it }
    }

    @JvmStatic
    fun forward(assets: AssetManager, name: String, input: FloatArray, count: Int, threads: Int): FloatArray {
        val model = model(assets, name)
        if (model == null) {
            val output = ProCpu.forwardCpu(assets, name, input, count, threads)
            Diag.event(DiagArea.Scan, "scan_image_graph", "graph" to name, "engine" to "mnn")
            return output
        }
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
