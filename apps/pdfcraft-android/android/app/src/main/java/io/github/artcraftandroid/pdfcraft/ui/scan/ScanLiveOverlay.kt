package io.github.artcraftandroid.pdfcraft.ui.scan

import android.graphics.Matrix
import androidx.camera.view.PreviewView
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.util.concurrent.atomic.AtomicInteger

/**
 * The analysis frames for the live outline (#295): about 640 × 480, RGBA, only the latest kept,
 * so a slow detection drops frames instead of holding the preview back.
 */
internal fun scanLiveAnalysis(): ImageAnalysis = ImageAnalysis.Builder()
    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
    .setResolutionSelector(
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build(),
    )
    .build()

/**
 * Finds the page on each analysis frame with the native single-look detector, on the analysis
 * executor. The frame is copied (rows packed) and closed before the detector runs. One frame in
 * [SAMPLE] is written to the diagnostics log; the screen gets every answer through [onResult].
 */
internal class ScanLiveAnalyzer(context: android.content.Context, private val documentMode: () -> Boolean, turnedLooks: Boolean = true, private val sheetCheck: Boolean = true, private val onResult: (ScanLiveDetection, ScanFrameGeometry) -> Unit) : ImageAnalysis.Analyzer {
    private val pageOutline = org.folioscan.mobile.DocumentOutline(context.applicationContext)
    private var buffer = ByteArray(0)
    private val frames = AtomicInteger(0)
    private val found = AtomicInteger(0)
    /** Frames that found the page at a turned look (#295). */
    private val foundTurned = AtomicInteger(0)
    /** Frames whose four surest corners the sheet check refused: no one sheet of paper has that shape. */
    private val shapesRefused = AtomicInteger(0)
    /** Each frame's turn (#295), changed on the analysis thread only. */
    private val looks = ScanLiveLooks(turnedLooks)
    private var totalMs = 0L
    private var maxMs = 0L

    override fun analyze(image: ImageProxy) {
        val w = image.width
        val h = image.height
        val rotation = image.imageInfo.rotationDegrees
        val plane = image.planes.firstOrNull()
        if (buffer.size != w * h * 4) buffer = ByteArray(w * h * 4)
        val copied = plane != null && scanCopyRgbaRows(plane.buffer, plane.rowStride, w, h, buffer)
        val bufferToSensor = Matrix()
        val mapped = image.imageInfo.sensorToBufferTransformMatrix.invert(bufferToSensor)
        image.close()
        if (!copied || !mapped) return
        val started = SystemClock.elapsedRealtime()
        val angle = looks.angle
        val learned = if (documentMode()) runCatching { pageOutline.detect(buffer, w, h, rotation) }.getOrNull() else null
        val quad = learned ?: runCatching { io.github.artcraftandroid.pdfcraft.core.scanDetectFrameBy(buffer, w.toUInt(), h.toUInt(), rotation.toUInt(), angle.toShort(), sheetCheck) }.getOrNull() ?: return
        val ms = SystemClock.elapsedRealtime() - started
        val n = frames.incrementAndGet()
        if (quad.found) found.incrementAndGet()
        if (learned == null && quad.found && angle != 0) foundTurned.incrementAndGet()
        if (quad.shapeRefused) shapesRefused.incrementAndGet()
        looks.next(quad.found)
        totalMs += ms
        if (ms > maxMs) maxMs = ms
        if (n % SAMPLE == 1) {
            Diag.event(
                DiagArea.Scan, "live_frame", "frame" to n, "ms" to ms, "native_ms" to quad.ms.toLong(), "width" to w, "height" to h, "rotation" to rotation,
                "found" to quad.found, "confidence" to quad.confidence.toDouble(), "luma" to quad.meanLuma.toDouble(), "cut_off" to quad.cutOff,
                // the turn the frame was looked at (#295)
                "angle" to (if (learned == null) angle else 0), "detector" to (if (learned == null) "frame" else "page_border"),
                // the sheet check: this frame's surest corners were refused for their shape
                "shape_refused" to quad.shapeRefused, "sheet_check" to sheetCheck,
            )
        }
        val points = quad.points.toFloatArray()
        val signature = if (quad.found) scanPageSignature(buffer, w, h, rotation, points) else null
        // the averaged signature (#781): only measured, so a phone run can say whether it tells pages apart better
        val signatureMean = if (quad.found) scanPageSignature(buffer, w, h, rotation, points, SCAN_SIGNATURE_MEAN_PX) else null
        onResult(ScanLiveDetection(points, quad.confidence, quad.meanLuma, quad.found, quad.cutOff, SystemClock.elapsedRealtime(), signature, signatureMean), ScanFrameGeometry(w, h, rotation, bufferToSensor))
    }

    /** One line for the whole time the camera showed: frames looked at, how many found the page, the average and longest call. */
    fun logSummary(shownMs: Long) {
        val n = frames.get()
        if (n == 0) return
        Diag.event(DiagArea.Scan, "live_summary", "frames" to n, "found" to found.get(), "found_turned" to foundTurned.get(), "avg_ms" to totalMs / n, "max_ms" to maxMs, "shown_ms" to shownMs, "shapes_refused" to shapesRefused.get())
    }

    private companion object {
        const val SAMPLE = 10
    }
}

/** The detector reports fractions of the rotated analysis image. CameraX maps raw sensor pixels to the displayed preview. */
internal class ScanFrameGeometry(val width: Int, val height: Int, val rotation: Int, private val bufferToSensor: Matrix) {
    val aspect = if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width

    fun inView(points: FloatArray, sensorToView: Matrix): FloatArray {
        val xy = points.copyOf()
        for (i in xy.indices step 2) {
            val x = points[i]
            val y = points[i + 1]
            xy[i] = width * when (rotation) { 90 -> y; 180 -> 1f - x; 270 -> 1f - y; else -> x }
            xy[i + 1] = height * when (rotation) { 90 -> 1f - x; 180 -> 1f - y; 270 -> x; else -> y }
        }
        bufferToSensor.mapPoints(xy)
        sensorToView.mapPoints(xy)
        return xy
    }
}

/** The outline over the viewfinder: filled lightly, outlined, corners marked; green once steady, faint while fading. */
@Composable
internal fun ScanLiveOverlay(outline: ScanLiveOutline?, frame: ScanFrameGeometry?, finder: PreviewView, modifier: Modifier = Modifier) {
    val points = outline?.points?.takeIf { it.size == 8 } ?: return
    val color = if (outline.stable) READY else Color(0xFF00CCBD)
    val alpha = if (outline.fading) 0.4f else 1f
    Canvas(modifier) {
        val transform = finder.sensorToViewTransform ?: return@Canvas
        val xy = frame?.inView(points, transform) ?: return@Canvas
        val corners = (0 until 4).map { i -> Offset(xy[2 * i], xy[2 * i + 1]) }
        val path = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            for (i in 1 until 4) lineTo(corners[i].x, corners[i].y)
            close()
        }
        drawPath(path, color.copy(alpha = 0.18f * alpha))
        drawPath(path, color.copy(alpha = alpha), style = Stroke(width = 3.dp.toPx()))
        for (c in corners) drawCircle(color.copy(alpha = alpha), radius = 5.dp.toPx(), center = c)
    }
}

/** The text of each hint. */
internal fun scanLiveHintText(hint: ScanLiveHint): Int = when (hint) {
    ScanLiveHint.PointAtDocument -> R.string.scan_live_point
    ScanLiveHint.MoreLight -> R.string.scan_live_light
    ScanLiveHint.FitPage -> R.string.scan_live_fit
    ScanLiveHint.MoveCloser -> R.string.scan_live_closer
    ScanLiveHint.HoldFlatter -> R.string.scan_live_flatter
    ScanLiveHint.HoldStill -> R.string.scan_live_still
    ScanLiveHint.Ready -> R.string.scan_live_ready
}

private val READY = Color(0xFF4CAF50)
