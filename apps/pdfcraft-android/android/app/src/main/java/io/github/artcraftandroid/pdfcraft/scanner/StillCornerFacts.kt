package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** The still-photo proposal, before the editor's trim. Only for scans explicitly kept for testing. */
internal object StillCornerFacts {
    fun facts(lab: ScanLab, corners: FloatArray?, second: Boolean, fitted: Boolean, recovered: Boolean,
              extraViews: Int, chosenView: String, imported: Boolean = false): JSONObject =
        JSONObject().put("operation", "still_corner_model").put("options", lab.json())
            .put("inner_sheet", corners != null && recovered)
            .put("extra_views", extraViews).put("chosen_view", if (corners == null) "none" else chosenView)
            .put("found", corners != null).put("second_finder", corners != null && second)
            .put("small_sheets", imported && lab.smallSheets && lab.fitStillEdges && lab.secondFinder)
            .put("fast_still_edges", lab.fastStillEdges)
            .put("fit_still_edges", lab.fitStillEdges).put("edges_fitted", corners != null && fitted)
            .put("corners", JSONArray(corners?.map { it.toDouble() }.orEmpty()))

    fun keep(context: Context, source: File, facts: JSONObject) {
        if (!source.isFile) return
        val store = ScanTestStore(File(context.filesDir, "scan-tests"))
        val dir = store.newScan("corners-${UUID.randomUUID()}") ?: return
        store.addPage(dir, 0, source, null) { facts.toString() }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }
}

/** A quick import knows the final crop only after trimming. Keep one record and one source
 * per page, including pages where the model was bypassed or no outline was found. */
internal class PhotoFrameCheck(private val page: Int, private val pages: Int) {
    var model: JSONObject? = null

    fun finish(context: Context, source: File, crop: String): String {
        val checked = ScanFlowFacts.flagFrame(crop)
        val flagged = checked != crop
        Diag.event(DiagArea.Scan, "photo_frame_check", "page" to page, "pages" to pages, "flagged" to flagged)
        runCatching {
            val lab = BookScanFacts.options(context)
            if (!lab.keep) return@runCatching
            val facts = model ?: JSONObject().put("operation", "photo_frame_check").put("options", lab.json())
            facts.put("page", page).put("pages", pages).put("check_frame", flagged)
            StillCornerFacts.keep(context, source, facts)
        }
        return checked
    }
}
