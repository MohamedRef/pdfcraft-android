package org.folioscan.mobile

import android.content.Context
import android.graphics.BitmapFactory
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Record the actual trim and saved JPEG sizes from the Pro file path. */
internal object ProMasterFacts {
    @JvmStatic fun record(context: Context, source: File, corners: FloatArray, trim: File, master: File, route: ScanModelAssets.Route) {
        val lab = BookScanFacts.options(context)
        if (!lab.keep && !Diag.enabled()) return
        fun size(file: File): BitmapFactory.Options = BitmapFactory.Options().also {
            it.inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.path, it)
        }
        val input = size(trim)
        val output = size(master)
        val quality = if (output.outWidth.toLong() * output.outHeight <= 2_000_000) 70 else 60
        Diag.event(DiagArea.Scan, "pro_jpeg_master", "trim_width" to input.outWidth,
            "trim_height" to input.outHeight, "width" to output.outWidth, "height" to output.outHeight, "quality" to quality,
            "use_imported_scan_pack" to lab.useImportedScanPack, "pack_source" to route.packSource,
            "pack_revision" to route.packRevision)
        if (!lab.keep) return
        val store = ScanTestStore(File(context.filesDir, "scan-tests"))
        val dir = store.newScan("pro-master-" + System.currentTimeMillis()) ?: return
        store.addPage(dir, 0, source, master) { kept ->
            JSONObject().put("preset", 3).put("trim_quality", 95).put("quality", quality)
                .put("trim_width", input.outWidth).put("trim_height", input.outHeight)
                .put("width", output.outWidth).put("height", output.outHeight)
                .put("use_imported_scan_pack", lab.useImportedScanPack).put("pack_source", route.packSource)
                .put("pack_revision", route.packRevision ?: JSONObject.NULL)
                .put("corners", JSONArray(corners.map { it.toDouble() })).put("output", kept).toString()
        }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }
}
