package org.folioscan.mobile

import android.content.Context
import io.github.artcraftandroid.pdfcraft.core.ScanBookNetwork
import io.github.artcraftandroid.pdfcraft.core.ScanBookStage
import io.github.artcraftandroid.pdfcraft.core.ScanBookTurnObservation
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Optional, digest-pinned Rust inference for the two learned book stages. */
internal object RustBookNetwork {
    private const val OUTLINE_SIDE = 240
    private val turn = AssetModel(
        "book-turn", "4ed8b10f8986bd38a025395a86ea3b5328b91d4b6111aa77f7e30a0b5a8a6c3f",
        ScanBookStage.TURN,
    )
    private val curve = AssetModel(
        "book-curve-outline", "dc57c7224db2a5e29d0abb8a1564e8403760cdefe26f779f11ec7ceaa1ee3535",
        ScanBookStage.CURVE_OUTLINE,
    )

    /** Missing graph and successful inference without a book must remain distinct. */
    data class TurnResult(val observation: ScanBookTurnObservation?)

    @JvmStatic
    fun observeTurnIfAvailable(context: Context, input: FloatArray, width: Int, height: Int): TurnResult? {
        val model = turn.model(context) ?: return null
        val observation = model.observeTurn(packed(input), width, height)
        turn.inferred(model)
        return TurnResult(observation)
    }

    @JvmStatic
    fun curveOutlineIfAvailable(context: Context, input: FloatArray): FloatArray? {
        val model = curve.model(context) ?: return null
        val data = model.curveOutline(packed(input))
        val count = OUTLINE_SIDE * OUTLINE_SIDE
        check(data.size == count * Float.SIZE_BYTES) { "Unexpected Rust book outline shape" }
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        curve.inferred(model)
        return FloatArray(count).also(buffer::get)
    }

    private fun packed(input: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(input.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(input)
        return buffer.array()
    }

    private class AssetModel(private val name: String, private val sha: String, private val stage: ScanBookStage) {
        private val graph = ScanModelAssets.Graph(name, sha) { ScanBookNetwork(stage, it) }
        private var lastReported: ScanBookNetwork? = null

        fun model(context: Context): ScanBookNetwork? = graph.get(context)

        @Synchronized
        fun inferred(model: ScanBookNetwork) {
            if (lastReported === model || !Diag.enabled()) return
            Diag.event(DiagArea.Scan, "book_graph", "graph" to name, "engine" to "rust_rten")
            lastReported = model
        }
    }
}
