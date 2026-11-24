package org.folioscan.mobile

import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.folioDetectRgb
import io.github.artcraftandroid.pdfcraft.core.folioFilterRgb

/** Bridge Android's packed ARGB pixels to the Rust scanner's interleaved, opaque RGB input. */
internal object FolioRust {
    private fun pack(row: IntArray, rgb: ByteArray, offset: Int) {
        var pos = offset
        for (p in row) {
            rgb[pos++] = (p ushr 16).toByte()
            rgb[pos++] = (p ushr 8).toByte()
            rgb[pos++] = p.toByte()
        }
    }

    @JvmStatic fun corners(pixels: IntArray, width: Int, height: Int): FloatArray? {
        if (width !in 12..224 || height !in 12..224 || pixels.size != width * height) return null
        val rgb = ByteArray(pixels.size * 3)
        pack(pixels, rgb, 0)
        return folioDetectRgb(rgb, width.toUInt(), height.toUInt()).takeIf { it.size == 8 }?.toFloatArray()
    }

    /** Runs on the gallery import worker. Use the application's normal asset preparation so
     * opening the scanner before the main screen has prepared its models works too. */
    @JvmStatic fun galleryCorners(context: android.content.Context, bitmap: Bitmap): FloatArray? {
        val w = bitmap.width
        val h = bitmap.height
        if (minOf(w, h) < 16 || maxOf(w, h) > 350) return null
        return try {
            val app = context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication ?: return null
            val engine = kotlinx.coroutines.runBlocking { app.engine.await() }.getOrNull() ?: return null
            engine.prepareModels(app)
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val rgb = ByteArray(pixels.size * 3)
            pack(pixels, rgb, 0)
            val start = android.os.SystemClock.elapsedRealtime()
            val corners = io.github.artcraftandroid.pdfcraft.core.folioGalleryCorners(rgb, w.toUInt(), h.toUInt())
                .takeIf { it.size == 8 }?.toFloatArray()?.takeIf(Images::valid)
            io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Scan,
                "gallery_corner_model", "found" to (corners != null), "ms" to (android.os.SystemClock.elapsedRealtime() - start))
            corners
        } catch (e: Exception) {
            android.util.Log.w("PdfCraftScan", "Gallery corner model unavailable", e)
            null
        } catch (e: LinkageError) {
            android.util.Log.w("PdfCraftScan", "Gallery corner model unavailable", e)
            null
        }
    }

    private var shadowModel: Pair<ByteArray, ByteArray>? = null

    @Synchronized private fun shadowParameters(assets: android.content.res.AssetManager): Pair<ByteArray, ByteArray> {
        shadowModel?.let { return it }
        val graph = assets.open("pro-graphs/no-shadow.param.bin").use { it.readBytes() }
        val weights = assets.open("pro-graphs/no-shadow.weights.bin").use { it.readBytes() }
        return (graph to weights).also { shadowModel = it }
    }

    @JvmStatic fun shadowScores(assets: android.content.res.AssetManager, planarBgr: FloatArray): FloatArray {
        val (graph, weights) = shadowParameters(assets)
        val bytes = ByteArray(planarBgr.size) { planarBgr[it].toInt().toByte() }
        return io.github.artcraftandroid.pdfcraft.core.folioShadowScores(graph, weights, bytes).toFloatArray()
    }

    @JvmStatic fun apply(bitmap: Bitmap, preset: Int) {
        transform(bitmap) { rgb -> folioFilterRgb(rgb, bitmap.width.toUInt(), bitmap.height.toUInt(), preset) }
    }

    @JvmStatic fun adjust(bitmap: Bitmap, brightness: Int, contrast: Int, detail: Int, packed: Boolean, quantizeOnly: Boolean) {
        transform(bitmap) { rgb -> io.github.artcraftandroid.pdfcraft.core.folioAdjustRgb(rgb, brightness, contrast, detail, packed, quantizeOnly) }
    }

    @JvmStatic fun encodeTrimJpeg(bitmap: Bitmap, geometry: IntArray): ByteArray =
        io.github.artcraftandroid.pdfcraft.core.folioEncodeTrimJpeg(rgbPixels(bitmap), bitmap.width.toUInt(), bitmap.height.toUInt(), geometry.toList())

    @JvmStatic fun encodePageJpeg(bitmap: Bitmap, quality: Int, saved: Boolean): ByteArray =
        io.github.artcraftandroid.pdfcraft.core.folioEncodePageJpeg(rgbPixels(bitmap), bitmap.width.toUInt(), bitmap.height.toUInt(), quality.toUByte(), saved)

    private fun rgbPixels(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        val rgb = ByteArray(Math.multiplyExact(Math.multiplyExact(w, h), 3))
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            pack(row, rgb, y * w * 3)
        }
        return rgb
    }

    private inline fun transform(bitmap: Bitmap, process: (ByteArray) -> ByteArray) {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        val out = process(rgbPixels(bitmap))
        var p = 0
        for (y in 0 until h) {
            for (x in row.indices) {
                val r = out[p++].toInt() and 255
                val g = out[p++].toInt() and 255
                val b = out[p++].toInt() and 255
                row[x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    @JvmStatic fun bookLeaves(image: Bitmap, w: Int, h: Int, gutter: Boolean): Array<FloatArray>? {
        val sample = Bitmap.createScaledBitmap(image, w, h, true)
        val rgb = ByteArray(w * h * 3)
        val row = IntArray(w)
        try {
            for (y in 0 until h) {
                sample.getPixels(row, 0, w, 0, y, w, 1)
                pack(row, rgb, y * w * 3)
            }
        } finally {
            if (sample !== image) sample.recycle()
        }
        val q = io.github.artcraftandroid.pdfcraft.core.folioBookLeavesRgb(rgb, w.toUInt(), h.toUInt(), gutter)
        return if (q.size == 16) arrayOf(q.subList(0, 8).toFloatArray(), q.subList(8, 16).toFloatArray()) else null
    }

    @JvmStatic fun finishBookLeaf(image: Bitmap, facts: BookScanFacts) {
        transform(image) { rgb ->
            val result = io.github.artcraftandroid.pdfcraft.core.folioBookFinishRgb(
                rgb, image.width.toUInt(), image.height.toUInt(), facts.lab.lineFlatten, facts.lab.removeFingers)
            facts.processed(result.geometry, result.fingersFilled.toInt())
            result.rgb
        }
    }

    @JvmStatic fun offsetBorder(points: IntArray, distance: Float) {
        io.github.artcraftandroid.pdfcraft.core.folioOffsetBorder(points.toList(), distance).forEachIndexed { i, value -> points[i] = value }
    }

}
