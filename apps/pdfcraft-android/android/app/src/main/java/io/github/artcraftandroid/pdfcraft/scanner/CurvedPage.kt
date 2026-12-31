package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import io.github.artcraftandroid.pdfcraft.core.scanEditorPageGrid
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * The Curved crop's grid from PdfCraft's page route (`scan_editor_page_grid`), for a page with
 * the Curved crop on and for each leaf of an open book.
 */
internal object CurvedPage {
    /** The route's grid (null: keep the planar crop) and what it did, or why there is none. */
    class Fit(val reason: String, val grid: ClassicRectifier.CurveGrid? = null)
    private val cache = LruCache<String, Fit>(24)
    /** v2: v1's pages could be made before the models were prepared, without the network (#1080). */
    private const val VERSION = "page-grid-v2"
    /** The photo's long side for the route, which draws the page at most 2048 pixels long. */
    private const val ROUTE_SIDE = 2560

    @JvmStatic fun recipe() = "|$VERSION"

    @JvmStatic fun fit(context: Context, file: File, corners: String?, source: Bitmap, quad: FloatArray?, master: Boolean): ClassicRectifier.CurveGrid? {
        val lab = BookScanFacts.options(context)
        val key = key(file, corners)
        // a cached grid was made with the models; a new one says whether it was
        var madeWithModels = true
        val result = cache.get(key) ?: run {
            // the network is found only once the models are prepared (#1080)
            val models = ScanRust.prepareModels(context)
            madeWithModels = models
            // the corners as ClassicRectifier draws the crop: source pixels; the whole photo without them
            val points = if (quad == null) intArrayOf(source.width, 0, 0, 0, 0, source.height, source.width, source.height)
                else IntArray(8) { i -> (quad[i] * if (i % 2 == 0) source.width else source.height).roundToInt() }
            val fit = measure(source, points, false)
            // a grid made without the models is not kept: the next drawing asks again
            if (models) cache.put(key, fit)
            Diag.event(DiagArea.Scan, "editor_curve", "geometry" to fit.reason, "models" to models)
            fit
        }
        // a kept scan records only a grid made with the models, which a later drawing would not redo
        if (master && lab.keep && madeWithModels) keep(context, file, key, corners, result.reason)
        return result.grid
    }

    /** The grid [file] cut at [corners] is flattened with, null when it stays flat; reads the photo only when it was not worked out yet. */
    @JvmStatic fun of(context: Context, file: File, corners: String): ClassicRectifier.CurveGrid? {
        cache.get(key(file, corners))?.let { return it.grid }
        val source = Images.readPage(file, Int.MAX_VALUE)
        try {
            return fit(context, file, corners, source, if (CaptureScenes.preserveSource(corners)) null else Images.corners(corners), false)
        } finally {
            source.recycle()
        }
    }

    private fun key(file: File, corners: String?) = "$VERSION|${file.absolutePath}|${file.length()}|${file.lastModified()}|$corners"

    /** The grid for a book's leaf at `corners` (source pixels, any order of the four). */
    @JvmStatic fun leaf(context: Context, source: Bitmap, corners: IntArray): Fit {
        ScanRust.prepareModels(context)
        return measure(source, corners, true)
    }

    private fun measure(source: Bitmap, points: IntArray, bookLeaf: Boolean): Fit {
        val ordered = try {
            ClassicRectifier.canonical(points)
        } catch (_: IllegalArgumentException) {
            return Fit("unsupported_corners")
        }
        val scale = (ROUTE_SIDE.toDouble() / maxOf(source.width, source.height)).coerceAtMost(1.0)
        val small = if (scale < 1.0) Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1), true) else source
        try {
            val sx = small.width.toFloat() / source.width
            val sy = small.height.toFloat() / source.height
            val corners = List(8) { i -> ordered[i] * if (i % 2 == 0) sx else sy }
            val found = scanEditorPageGrid(rgbOf(small), small.width.toUInt(), small.height.toUInt(), corners, bookLeaf)
            val grid = if (found.xy.isEmpty()) null else ClassicRectifier.CurveGrid(found.cols.toInt(), found.rows.toInt(), found.xy.toFloatArray())
            return Fit(found.reason, grid)
        } finally {
            if (small !== source) small.recycle()
        }
    }

    private fun rgbOf(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val rgb = ByteArray(w * bitmap.height * 3)
        val row = IntArray(w)
        var offset = 0
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (p in row) {
                rgb[offset++] = (p ushr 16).toByte()
                rgb[offset++] = (p ushr 8).toByte()
                rgb[offset++] = p.toByte()
            }
        }
        return rgb
    }

    @Synchronized private fun keep(context: Context, file: File, key: String, corners: String?, reason: String) {
        val root = File(context.filesDir, "scan-tests")
        val stamp = "curve-" + UUID.nameUUIDFromBytes(key.toByteArray())
        if (File(root, "$stamp/page-01.json").isFile) return
        val store = ScanTestStore(root)
        val dir = store.newScan(stamp) ?: return
        store.addPage(dir, 0, file, null) {
            JSONObject().put("operation", "editor_curved_crop").put("geometry", reason).put("models", true)
                .put("corners", corners).toString()
        }
        store.finish(dir)
        store.trim(ScanTestStore.MAX_BYTES)
    }
}
