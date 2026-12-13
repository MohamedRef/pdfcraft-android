package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import org.json.JSONObject
import java.io.File

/** Per-spread measurements for portable Book mode, stored only when scan keeping is enabled. */
internal class BookScanFacts(private val context: Context) {
    val lab = options(context)
    var splitTurns: Int = 0
    private val decisions = mutableListOf<Pair<String, Int>>()

    fun reset() = decisions.clear()
    fun processed(geometry: String, fingers: Int) {
        decisions.add(geometry to fingers)
        Diag.event(DiagArea.Scan, "book_leaf", "geometry" to geometry, "fingers_filled" to fingers,
            "gutter" to lab.bookGutter, "book_turn_auto" to lab.bookTurnAuto,
            "book_edge_drag" to lab.bookEdgeDrag, "split_turns" to splitTurns)
    }

    fun keep(source: File, photos: File, outputs: List<String>, recipe: String) {
        if (!lab.keep || decisions.size != outputs.size || outputs.isEmpty()) return
        val store = ScanTestStore(File(context.filesDir, "scan-tests"))
        val dir = store.newScan("book-" + System.currentTimeMillis()) ?: return
        outputs.forEachIndexed { i, output ->
            store.addPage(dir, i, source, File(photos, output)) { kept ->
                JSONObject().put("geometry", decisions[i].first).put("fingers_filled", decisions[i].second)
                    .put("book_gutter", lab.bookGutter)
                    .put("book_edge_drag", lab.bookEdgeDrag)
                    .put("book_turn_auto", lab.bookTurnAuto).put("split_turns", splitTurns)
                    .put("remove_fingers", lab.removeFingers).put("reviewed_spread", recipe)
                    .put("output", kept).toString()
            }
        }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }

    companion object {
        @JvmStatic fun options(context: Context) =
            ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null))
    }
}
