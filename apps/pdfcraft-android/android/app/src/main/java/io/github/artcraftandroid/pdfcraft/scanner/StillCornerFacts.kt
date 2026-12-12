package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** The still-photo proposal, before the editor's trim. Only for scans explicitly kept for testing. */
internal object StillCornerFacts {
    fun facts(lab: ScanLab, corners: FloatArray?, second: Boolean, fitted: Boolean, recovered: Boolean,
              extraViews: Int, chosenView: String): JSONObject =
        JSONObject().put("operation", "still_corner_model").put("options", lab.json())
            .put("inner_sheet", corners != null && recovered)
            .put("extra_views", extraViews).put("chosen_view", if (corners == null) "none" else chosenView)
            .put("found", corners != null).put("second_finder", corners != null && second)
            .put("fast_still_edges", lab.fastStillEdges)
            .put("fit_still_edges", lab.fitStillEdges).put("edges_fitted", corners != null && fitted)
            .put("corners", JSONArray(corners?.map { it.toDouble() }.orEmpty()))

    fun keep(context: Context, source: File, lab: ScanLab, corners: FloatArray?, second: Boolean, fitted: Boolean, recovered: Boolean,
              extraViews: Int, chosenView: String) {
        if (!lab.keep || !source.isFile) return
        val store = ScanTestStore(File(context.filesDir, "scan-tests"))
        val dir = store.newScan("corners-${UUID.randomUUID()}") ?: return
        store.addPage(dir, 0, source, null) { facts(lab, corners, second, fitted, recovered, extraViews, chosenView).toString() }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }
}
