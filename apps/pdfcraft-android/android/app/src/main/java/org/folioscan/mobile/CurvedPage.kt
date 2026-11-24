package org.folioscan.mobile

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import io.github.artcraftandroid.pdfcraft.core.folioEditorCurveGrid
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import org.json.JSONObject

/** Geometry for an explicit regular-page curve edit in builds using the Rust scanner. */
internal object CurvedPage {
    private data class Fit(val reason: String, val grid: ClassicRectifier.CurveGrid? = null)
    private val cache = LruCache<String, Fit>(24)
    private const val VERSION = "editor-line-grid-v1"
    private const val LIMIT = 768

    @JvmStatic fun recipe(context: Context) = "|$VERSION|${BookScanFacts.options(context).lineFlatten}"

    @JvmStatic fun fit(context: Context, file: File, corners: String?, source: Bitmap, quad: FloatArray?, master: Boolean): ClassicRectifier.CurveGrid? {
        val lab = BookScanFacts.options(context)
        val key = "$VERSION|${file.absolutePath}|${file.length()}|${file.lastModified()}|$corners|${lab.lineFlatten}"
        val result = cache.get(key) ?: run {
            val fit = if (lab.lineFlatten) measure(source, quad) else Fit("disabled")
            cache.put(key, fit)
            Diag.event(DiagArea.Scan, "editor_curve", "geometry" to fit.reason, "line_flatten" to lab.lineFlatten)
            fit
        }
        if (master && lab.keep) keep(context, file, key, corners, result.reason, lab.lineFlatten)
        return result.grid
    }

    private fun measure(source: Bitmap, quad: FloatArray?): Fit {
        val probe = if (quad != null) {
            try {
                ClassicRectifier.render(source, quad, LIMIT)
            } catch (_: IllegalArgumentException) {
                // A very narrow but valid full-resolution selection can have a zero-width probe.
                return Fit("unsupported_probe")
            }
        } else {
            val scale = (LIMIT.toDouble() / maxOf(source.width, source.height)).coerceAtMost(1.0)
            Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1), true)
        }
        try {
            val w = probe.width
            val h = probe.height
            if (minOf(w, h) < 48) return Fit("unsupported_probe")
            val rgb = ByteArray(w * h * 3)
            val row = IntArray(w)
            var offset = 0
            for (y in 0 until h) {
                probe.getPixels(row, 0, w, 0, y, w, 1)
                for (p in row) {
                    rgb[offset++] = (p ushr 16).toByte()
                    rgb[offset++] = (p ushr 8).toByte()
                    rgb[offset++] = p.toByte()
                }
            }
            val found = folioEditorCurveGrid(rgb, w.toUInt(), h.toUInt())
            val grid = if (found.xy.isEmpty()) null else ClassicRectifier.CurveGrid(found.cols.toInt(), found.rows.toInt(), found.xy.toFloatArray())
            return Fit(found.reason, grid)
        } finally {
            if (probe !== source) probe.recycle()
        }
    }

    @Synchronized private fun keep(context: Context, file: File, key: String, corners: String?, reason: String, lineFlatten: Boolean) {
        val root = File(context.filesDir, "scan-tests")
        val stamp = "curve-" + UUID.nameUUIDFromBytes(key.toByteArray())
        if (File(root, "$stamp/page-01.json").isFile) return
        val store = ScanTestStore(root)
        val dir = store.newScan(stamp) ?: return
        store.addPage(dir, 0, file, null) {
            JSONObject().put("operation", "editor_curved_crop").put("geometry", reason)
                .put("line_flatten", lineFlatten).put("corners", corners).toString()
        }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }
}
