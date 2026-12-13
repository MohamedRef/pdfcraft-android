package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.core.PhotoFingerDecision
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** Use the same settings snapshot for a render and its diagnostics, including a no-fill result. */
internal class FingerPrintGuard(private val context: Context?) {
    val lab = context?.let { BookScanFacts.options(it) } ?: ScanLab()

    fun record(result: PhotoFingerDecision, width: Int, height: Int, preview: Boolean, proScan: Boolean) {
        if (proScan && (preview || minOf(width, height) < 600)) return
        Diag.event(DiagArea.Scan, "finger_removal", "width" to width, "height" to height,
            "pro_scan" to proScan, "finger_print_guard" to lab.fingerPrintGuard,
            "finger_print_guard_version" to version(lab),
            "found" to result.found.toInt(), "filled" to result.filled.toInt(),
            "protected_regions" to result.protectedRegions.toInt(), "over_print" to result.overPrint.toInt(),
            "ms" to result.ms.toLong())
        val app = context ?: return
        if (!lab.keep || preview || minOf(width, height) < 600) return
        // A filter render has no source file attached. Keep only the decision, never a second copy of the bitmap.
        runCatching {
            val store = ScanTestStore(File(app.filesDir, "scan-tests"))
            val dir = store.newScan("fingers-${System.currentTimeMillis()}-${UUID.randomUUID()}") ?: return
            try {
                File(dir, "page-01.json").writeText(facts(lab, result, width, height, proScan).toString())
            } finally {
                store.finish(dir)
                store.trim(ScanTestStore.MAX_BYTES)
            }
        }
    }

    companion object {
        private const val VERSION = 3
        private fun version(lab: ScanLab) = if (lab.fingerPrintGuard) VERSION else 0

        fun recipe(lab: ScanLab) = if (lab.fingerPrintGuard) "|finger-print-guard-v$VERSION" else ""

        fun facts(lab: ScanLab, result: PhotoFingerDecision, width: Int, height: Int, proScan: Boolean): JSONObject =
            JSONObject().put("operation", "finger_removal").put("options", lab.json())
                .put("width", width).put("height", height).put("pro_scan", proScan)
                .put("finger_print_guard", lab.fingerPrintGuard).put("finger_print_guard_version", version(lab))
                .put("protected_regions", result.protectedRegions.toInt())
                .put("found", result.found.toInt()).put("filled", result.filled.toInt())
                .put("over_print", result.overPrint.toInt()).put("ms", result.ms.toLong())
    }
}
