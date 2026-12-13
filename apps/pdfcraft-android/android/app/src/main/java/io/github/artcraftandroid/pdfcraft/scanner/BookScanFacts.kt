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
    var movedFromPrint: Boolean = false
    private data class Decision(val geometry: String, val filled: Int, val protectedRegions: Int)
    private val decisions = mutableListOf<Decision>()

    fun reset() {
        decisions.clear()
        movedFromPrint = false
    }
    @JvmOverloads
    fun processed(geometry: String, fingers: Int, protectedRegions: Int = 0) {
        decisions.add(Decision(geometry, fingers, protectedRegions))
        Diag.event(DiagArea.Scan, "book_leaf", "geometry" to geometry, "fingers_filled" to fingers,
            "finger_print_guard" to lab.fingerPrintGuard, "protected_regions" to protectedRegions,
            "gutter" to lab.bookGutter, "book_turn_auto" to lab.bookTurnAuto,
            "book_edge_drag" to lab.bookEdgeDrag, "split_turns" to splitTurns,
            "book_avoid_print" to lab.bookAvoidPrint, "moved_from_print" to movedFromPrint)
    }

    fun keep(source: File, photos: File, outputs: List<String>, recipe: String) {
        if (!lab.keep || decisions.size != outputs.size || outputs.isEmpty()) return
        val store = ScanTestStore(File(context.filesDir, "scan-tests"))
        val dir = store.newScan("book-" + System.currentTimeMillis()) ?: return
        outputs.forEachIndexed { i, output ->
            store.addPage(dir, i, source, File(photos, output)) { kept ->
                val decision = decisions[i]
                JSONObject().put("geometry", decision.geometry).put("fingers_filled", decision.filled)
                    .put("finger_print_guard", lab.fingerPrintGuard).put("protected_regions", decision.protectedRegions)
                    .put("book_gutter", lab.bookGutter)
                    .put("book_avoid_print", lab.bookAvoidPrint).put("moved_from_print", movedFromPrint)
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
