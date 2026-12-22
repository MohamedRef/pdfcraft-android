package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.PhotoFingerSettings
import io.github.artcraftandroid.pdfcraft.core.scanDetectRgb
import io.github.artcraftandroid.pdfcraft.core.scanFilterRgb
import io.github.artcraftandroid.pdfcraft.core.scanRemoveFingersRgb
import io.github.artcraftandroid.pdfcraft.core.scanUprightTurn

/** Bridge Android's packed ARGB pixels to the Rust scanner's interleaved, opaque RGB input. */
internal object ScanRust {
    private fun pack(row: IntArray, rgb: ByteArray, offset: Int) {
        var pos = offset
        for (p in row) {
            rgb[pos++] = (p ushr 16).toByte()
            rgb[pos++] = (p ushr 8).toByte()
            rgb[pos++] = p.toByte()
        }
    }

    @JvmStatic fun autoUprightEnabled(context: Context): Boolean =
        io.github.artcraftandroid.pdfcraft.ui.scan.ScanUprightSetting.get(context.getSharedPreferences("app", Context.MODE_PRIVATE))

    /** Classify an already cropped page, leaving its source pixels and corners unchanged. */
    @JvmStatic fun uprightTurn(context: Context, bitmap: Bitmap): Int {
        if (bitmap.width < 16 || bitmap.height < 16) return -1
        return try {
            val app = context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication ?: return -1
            val engine = kotlinx.coroutines.runBlocking { app.engine.await() }.getOrNull() ?: return -1
            engine.prepareModels(app)
            val scale = minOf(1f, 1120f / maxOf(bitmap.width, bitmap.height))
            val w = Math.max(1, Math.round(bitmap.width * scale))
            val h = Math.max(1, Math.round(bitmap.height * scale))
            val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
            val pixels = IntArray(w * h)
            try { small.getPixels(pixels, 0, w, 0, 0, w, h) }
            finally { if (small !== bitmap) small.recycle() }
            val rgb = ByteArray(pixels.size * 3)
            pack(pixels, rgb, 0)
            scanUprightTurn(rgb, w.toUInt(), h.toUInt()).takeIf { it in 0..3 } ?: -1
        } catch (e: Exception) {
            android.util.Log.w("PdfCraftScan", "Could not classify page reading orientation", e)
            -1
        } catch (e: LinkageError) {
            android.util.Log.w("PdfCraftScan", "Could not classify page reading orientation", e)
            -1
        }
    }

    @JvmStatic fun corners(pixels: IntArray, width: Int, height: Int): FloatArray? {
        if (width !in 12..224 || height !in 12..224 || pixels.size != width * height) return null
        val rgb = ByteArray(pixels.size * 3)
        pack(pixels, rgb, 0)
        return scanDetectRgb(rgb, width.toUInt(), height.toUInt()).takeIf { it.size == 8 }?.toFloatArray()
    }

    class SheetPixels(private val rgb: ByteArray, private val width: UInt, private val height: UInt) {
        fun outerSheet(): FloatArray? = io.github.artcraftandroid.pdfcraft.core.scanOuterSheet(rgb, width, height)
            .takeIf { it.size == 8 }?.toFloatArray()?.takeIf(Images::valid)

        fun isAperture(corners: FloatArray): Boolean =
            io.github.artcraftandroid.pdfcraft.core.scanPreviewAperture(rgb, width, height, corners.asList())
    }

    @JvmStatic fun sheetPixels(frame: Bitmap): SheetPixels? {
        val w = frame.width
        val h = frame.height
        if (minOf(w, h) < 16 || maxOf(w, h) > 2048) return null
        val pixels = IntArray(w * h)
        frame.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgb = ByteArray(pixels.size * 3)
        pack(pixels, rgb, 0)
        return SheetPixels(rgb, w.toUInt(), h.toUInt())
    }

    @JvmStatic fun outerSheet(frame: Bitmap): FloatArray? = sheetPixels(frame)?.outerSheet()

    @JvmStatic fun foregroundPage(frame: Bitmap, parent: FloatArray?, live: Boolean): FloatArray? {
        val scale = minOf(1f, 224f / maxOf(frame.width, frame.height))
        val w = Math.round(frame.width * scale)
        val h = Math.round(frame.height * scale)
        if (minOf(w, h) < 12) return null
        val small = Bitmap.createScaledBitmap(frame, w, h, true)
        val pixels = IntArray(w * h)
        try {
            small.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            if (small !== frame) small.recycle()
        }
        val rgb = ByteArray(w * h * 3)
        pack(pixels, rgb, 0)
        return io.github.artcraftandroid.pdfcraft.core.scanForegroundPage(rgb, w.toUInt(), h.toUInt(),
            parent?.asList().orEmpty(), live).takeIf { it.size == 8 }?.toFloatArray()?.takeIf(Images::valid)
    }

    @JvmStatic fun previewModelReady(context: android.content.Context): Boolean {
        val app = context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication ?: return false
        return app.cameraModelPreparation.isCompleted
    }

    /** Coordinates are shares of the upright input. Still images may retry rotated looks.
     * The viewfinder spends at most one network pass per frame. Both run on scanner workers. */
    @JvmStatic @JvmOverloads
    fun modelCorners(context: Context, bitmap: Bitmap, preview: Boolean, source: java.io.File? = null,
                     frame: PhotoFrameCheck? = null, imported: Boolean = false): FloatArray? {
        val scale = minOf(1f, 350f / maxOf(bitmap.width, bitmap.height))
        val w = Math.round(bitmap.width * scale)
        val h = Math.round(bitmap.height * scale)
        if (minOf(w, h) < 16) return null
        return try {
            val app = context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication ?: return null
            val engine = kotlinx.coroutines.runBlocking { app.engine.await() }.getOrNull() ?: return null
            engine.prepareModels(app)
            val start = android.os.SystemClock.elapsedRealtime()
            val pixels = IntArray(w * h)
            val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
            try {
                small.getPixels(pixels, 0, w, 0, 0, w, h)
            } finally {
                if (small !== bitmap) small.recycle()
            }
            var second = false
            var fitted = false
            var recovered = false
            var extraViews = 0
            var chosenView = "none"
            val lab = if (preview) null else BookScanFacts.options(context)
            val points = if (preview) {
                val rgba = ByteArray(pixels.size * 4)
                for ((i, color) in pixels.withIndex()) {
                    rgba[4*i] = (color ushr 16).toByte()
                    rgba[4*i+1] = (color ushr 8).toByte()
                    rgba[4*i+2] = color.toByte()
                    rgba[4*i+3] = -1
                }
                val result = io.github.artcraftandroid.pdfcraft.core.scanDetectFrame(rgba, w.toUInt(), h.toUInt(), 0u)
                result.points.takeIf { result.found }
            } else {
                val rgb = ByteArray(pixels.size * 3)
                pack(pixels, rgb, 0)
                val options = requireNotNull(lab)
                val found = io.github.artcraftandroid.pdfcraft.core.scanGalleryCorners(
                    rgb, w.toUInt(), h.toUInt(), options.secondFinder, options.fitStillEdges, options.fastStillEdges, imported && options.smallSheets)
                second = found.second
                fitted = found.fitted
                recovered = found.recovered
                extraViews = found.extraViews.toInt()
                chosenView = found.chosenView
                found.points
            }
            val corners = points?.takeIf { it.size == 8 }?.toFloatArray()?.takeIf(Images::valid)
            if (lab != null) {
                io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Scan,
                    "still_corner_model", "found" to (corners != null), "second_finder" to (corners != null && second),
                    "inner_sheet" to (corners != null && recovered),
                    "extra_views" to extraViews, "chosen_view" to if (corners == null) "none" else chosenView,
                    "small_sheets" to (imported && lab.smallSheets && lab.fitStillEdges && lab.secondFinder),
                    "fast_still_edges" to lab.fastStillEdges, "fit_still_edges" to lab.fitStillEdges, "edges_fitted" to (corners != null && fitted),
                    "ms" to (android.os.SystemClock.elapsedRealtime() - start))
                if (lab.keep && source != null) runCatching {
                    val facts = StillCornerFacts.facts(lab, corners, second, fitted, recovered, extraViews, chosenView, imported)
                    if (frame == null) StillCornerFacts.keep(context, source, facts) else frame.model = facts
                }
            }
            corners
        } catch (e: Exception) {
            android.util.Log.w("PdfCraftScan", "Page corner model unavailable", e)
            null
        } catch (e: LinkageError) {
            android.util.Log.w("PdfCraftScan", "Page corner model unavailable", e)
            null
        }
    }

    @JvmStatic fun apply(bitmap: Bitmap, preset: Int) {
        transform(bitmap) { rgb -> scanFilterRgb(rgb, bitmap.width.toUInt(), bitmap.height.toUInt(), preset) }
    }

    /** Remove Watermark (#1043): Color Boost with a light watermark taken off; a full page's decisions go to the log. */
    @JvmStatic fun applyRemoveWatermark(bitmap: Bitmap) {
        val started = android.os.SystemClock.uptimeMillis()
        var white = 0
        var toneFound = false
        var cleared = 0f
        var photo = 0f
        transform(bitmap) { rgb ->
            val result = io.github.artcraftandroid.pdfcraft.core.scanRemoveWatermarkRgb(rgb, bitmap.width.toUInt(), bitmap.height.toUInt())
            white = result.white.toInt()
            toneFound = result.toneFound
            cleared = result.cleared
            photo = result.photo
            result.rgb
        }
        // thumbnails of the filter strip are not logged
        if (minOf(bitmap.width, bitmap.height) >= 600) {
            io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Scan, "remove_watermark",
                "width" to bitmap.width, "height" to bitmap.height, "white" to white, "tone_found" to toneFound,
                "cleared_pct" to Math.round(cleared * 1000f) / 10f, "photo_pct" to Math.round(photo * 1000f) / 10f,
                "ms" to android.os.SystemClock.uptimeMillis() - started)
        }
    }

    /** Remove Shadows; [softWhite]: a softer white where the page was lit (#1114). A full page's decisions go to the log. */
    @JvmStatic fun applyRemoveShadows(bitmap: Bitmap, softWhite: Boolean, speckles: Boolean): Long {
        val started = android.os.SystemClock.uptimeMillis()
        var deep = 0f
        var whiteLit = 0f
        var reduced = 0L
        transform(bitmap) { rgb ->
            val result = io.github.artcraftandroid.pdfcraft.core.scanRemoveShadowsRgb(rgb, bitmap.width.toUInt(), bitmap.height.toUInt(), softWhite, speckles)
            deep = result.deep
            whiteLit = result.whiteLit
            reduced = result.speckles.toLong()
            result.rgb
        }
        // thumbnails of the filter strip are not logged
        if (minOf(bitmap.width, bitmap.height) >= 600) {
            io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Scan, "remove_shadows",
                "width" to bitmap.width, "height" to bitmap.height, "soft_white" to softWhite,
                "shadows_speckles" to speckles, "speckles_reduced" to reduced,
                "white_lit_pct" to Math.round(whiteLit * 100f), "deep_pct" to Math.round(deep * 1000f) / 10f,
                "ms" to android.os.SystemClock.uptimeMillis() - started)
        }
        return reduced
    }

    /** True once this process has unpacked the bundled models and told Rust where they are. */
    @Volatile private var modelsPrepared = false

    /**
     * Unpack the bundled models and point Rust at them ([Engine.prepareModels], once per process)
     * before anything here uses a model. Rust finds its models only through `PDFCRAFT_MODELS`,
     * which that call sets: a scan opened again in a new process (Edit, a saved draft) reached the
     * Curved crop and Pro Scan before the camera or an import had prepared them, so the flatten
     * network was missing and the page came out "flat" or only turned (#1080). Blocks while the
     * engine opens, so on the main thread it only reports whether this was done already.
     */
    @JvmStatic fun prepareModels(context: Context): Boolean {
        if (modelsPrepared) return true
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
        val app = context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication ?: return false
        val engine = runCatching { kotlinx.coroutines.runBlocking { app.engine.await() }.getOrNull() }.getOrNull() ?: return false
        if (runCatching { engine.prepareModels(app) }.isFailure) return false
        modelsPrepared = true
        return true
    }

    /** Start [prepareModels]'s work in the background without waiting for it. */
    @JvmStatic fun startPreparingModels(context: Context) {
        (context.applicationContext as? io.github.artcraftandroid.pdfcraft.PdfcraftApplication)?.cameraModelPreparation?.start()
    }

    /** Whether models were prepared (see [prepareModels]); a checked answer made before is not kept. */
    @JvmStatic fun modelsPrepared(): Boolean = modelsPrepared

    private var proScanNet: Boolean? = null
    private var colorBoostNet: Boolean? = null

    /** Whether Pro Scan runs PdfCraft's own network, which needs no finish after it. Kept once models are prepared. */
    @JvmStatic val proScanNetwork: Boolean get() = proScanNet ?: checked { io.github.artcraftandroid.pdfcraft.core.scanProScanNetwork() }.also { if (modelsPrepared) proScanNet = it }

    /** Whether Color Boost runs PdfCraft's own network. Kept once models are prepared. */
    @JvmStatic val colorBoostNetwork: Boolean get() = colorBoostNet ?: checked { io.github.artcraftandroid.pdfcraft.core.scanColorBoostNetwork() }.also { if (modelsPrepared) colorBoostNet = it }

    private inline fun checked(ask: () -> Boolean): Boolean {
        ScanFilters.context()?.let { prepareModels(it) }
        return runCatching { ask() }.getOrDefault(false)
    }

    /**
     * Pro Scan; [shadowGrey]: shadowed paper loses its colour noise on the fitted route (#1054);
     * [printedFills] and [flashGlare]: the network route's light step keeps printed fills and takes a
     * flash's glare away (#1112). A full page's light-step decisions go to the log.
     */
    @JvmStatic fun applyProScan(bitmap: Bitmap, removeFingers: Boolean, shadowGrey: Boolean, printedFills: Boolean, flashGlare: Boolean, preview: Boolean) {
        val guard = FingerPrintGuard(ScanFilters.context())
        val settings = PhotoFingerSettings(removeFingers, guard.lab.fingerPrintGuard)
        val started = android.os.SystemClock.uptimeMillis()
        var found: io.github.artcraftandroid.pdfcraft.core.ProScanPixels? = null
        transform(bitmap) { rgb ->
            io.github.artcraftandroid.pdfcraft.core.scanProScanRgb(rgb, bitmap.width.toUInt(), bitmap.height.toUInt(), settings, shadowGrey, printedFills, flashGlare)
                .also { found = it }.rgb
        }
        // thumbnails of the filter strip are not logged
        val light = found ?: return
        if (removeFingers) guard.record(light.fingers, bitmap.width, bitmap.height, preview, proScan = true)
        if (minOf(bitmap.width, bitmap.height) >= 600) {
            io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Scan, "pro_scan_light",
                "width" to bitmap.width, "height" to bitmap.height, "network" to light.network,
                "printed_fills" to printedFills, "fills_pct" to Math.round(light.fills * 1000f) / 10f,
                "flash_glare" to flashGlare, "flash_pct" to Math.round(light.flash * 1000f) / 10f, "glare_taken" to light.glareTaken,
                "ms" to android.os.SystemClock.uptimeMillis() - started)
        }
    }

    /** Return a private, cleaned copy only when the core's finger/raggedness policy filled one. */
    @JvmStatic fun removeFingersCopy(bitmap: Bitmap, preview: Boolean): Bitmap? {
        if (bitmap.config != Bitmap.Config.ARGB_8888 || bitmap.width < 1 || bitmap.height < 1) return null
        return try {
            val guard = FingerPrintGuard(ScanFilters.context())
            val result = scanRemoveFingersRgb(rgbPixels(bitmap), bitmap.width.toUInt(), bitmap.height.toUInt(), guard.lab.fingerPrintGuard)
            guard.record(result.fingers, bitmap.width, bitmap.height, preview, proScan = false)
            if (result.fingers.filled == 0u || result.rgb.size != Math.multiplyExact(Math.multiplyExact(bitmap.width, bitmap.height), 3)) return null
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: throw OutOfMemoryError("Unable to allocate finger-cleaned page")
            try {
                writeRgb(copy, result.rgb)
                copy
            } catch (failure: RuntimeException) {
                copy.recycle()
                throw failure
            } catch (failure: Error) {
                copy.recycle()
                throw failure
            }
        } catch (failure: Exception) {
            android.util.Log.w("PdfCraftScan", "Safe page-finger removal unavailable", failure)
            null
        } catch (failure: LinkageError) {
            android.util.Log.w("PdfCraftScan", "Safe page-finger removal unavailable", failure)
            null
        } catch (failure: OutOfMemoryError) {
            // This optional cleanup must never make a page fail to save under memory pressure.
            android.util.Log.w("PdfCraftScan", "Skipping page-finger removal under memory pressure")
            null
        }
    }

    @JvmStatic fun adjust(bitmap: Bitmap, brightness: Int, contrast: Int, detail: Int, packed: Boolean, quantizeOnly: Boolean) {
        transform(bitmap) { rgb -> io.github.artcraftandroid.pdfcraft.core.scanAdjustRgb(rgb, brightness, contrast, detail, packed, quantizeOnly) }
    }

    @JvmStatic fun encodeTrimJpeg(bitmap: Bitmap, geometry: IntArray, sharp: Boolean): ByteArray =
        io.github.artcraftandroid.pdfcraft.core.scanEncodeTrimJpeg(rgbPixels(bitmap), bitmap.width.toUInt(), bitmap.height.toUInt(), geometry.toList(), sharp)

    @JvmStatic fun encodePageJpeg(bitmap: Bitmap, quality: Int, saved: Boolean): ByteArray =
        io.github.artcraftandroid.pdfcraft.core.scanEncodePageJpeg(rgbPixels(bitmap), bitmap.width.toUInt(), bitmap.height.toUInt(), quality.toUByte(), saved)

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

    private fun writeRgb(bitmap: Bitmap, rgb: ByteArray) {
        val w = bitmap.width
        val h = bitmap.height
        if (rgb.size != Math.multiplyExact(Math.multiplyExact(w, h), 3)) throw IllegalArgumentException("Invalid cleaned RGB size")
        val row = IntArray(w)
        var p = 0
        for (y in 0 until h) {
            for (x in row.indices) {
                val r = rgb[p++].toInt() and 255
                val g = rgb[p++].toInt() and 255
                val b = rgb[p++].toInt() and 255
                row[x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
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

    @JvmStatic fun bookLeaves(image: Bitmap, w: Int, h: Int, gutter: Boolean, avoidPrint: Boolean): BookSpread? {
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
        val guides = io.github.artcraftandroid.pdfcraft.core.scanBookGuidesRgb(rgb, w.toUInt(), h.toUInt(), gutter, avoidPrint)
        val q = guides.corners
        if (q.size != 16) return null
        return BookSpread(arrayOf(q.subList(0, 8).toFloatArray(), q.subList(8, 16).toFloatArray()), guides.movedFromPrint)
    }

    /** Fingers taken out of a cut leaf when Scan testing asks; `geometry` is what straightened it. */
    @JvmStatic fun finishBookLeaf(image: Bitmap, facts: BookScanFacts, geometry: String) {
        if (!facts.lab.removeFingers) {
            facts.processed(geometry, 0)
            return
        }
        transform(image) { rgb ->
            val result = io.github.artcraftandroid.pdfcraft.core.scanBookFinishRgb(
                rgb, image.width.toUInt(), image.height.toUInt(), facts.lab.fingerPrintGuard
            )
            facts.processed(geometry, result.fingersFilled.toInt(), result.protectedRegions.toInt())
            result.rgb
        }
    }

    @JvmStatic fun offsetBorder(points: IntArray, distance: Float) {
        io.github.artcraftandroid.pdfcraft.core.scanOffsetBorder(points.toList(), distance).forEachIndexed { i, value -> points[i] = value }
    }

}
