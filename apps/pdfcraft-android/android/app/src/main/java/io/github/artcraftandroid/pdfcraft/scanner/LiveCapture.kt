package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * The camera's live capture (#1212): what Scanner testing turns on, and the log lines.
 *
 * - [steadyShot]: the shot waits for focus (and, with Flash Auto, for the exposure and flash
 *   metering) before the still is taken, keeps a tapped focus, and asks for optical stabilisation.
 * - [focusRelease]: a tapped focus goes back to continuous autofocus after [FOCUS_HOLD_MS].
 * - [sharpPreview]: the viewfinder's buffer is aimed at 1080p-class instead of about 1.2 MP.
 * - [outlineOnView]: the page outline is drawn where the preview shows the page, through the
 *   preview's own crop, instead of over the whole camera picture squeezed into the view.
 */
internal object LiveCapture {
    /** Whether a photo already written belongs to the scan: also when the camera has closed since, not when its screen has. */
    @JvmStatic
    fun keepShot(finishing: Boolean, destroyed: Boolean): Boolean = !finishing && !destroyed

    /** A photo that arrived after its camera session ended (phone locked, app left). */
    @JvmStatic
    fun lateShot(kept: Boolean) = Diag.event(DiagArea.Scan, "camera_late_shot", "kept" to kept)

    /** The photo under review is shown again after the app was killed (#1369). */
    @JvmStatic
    fun reviewRestored(before: Int) = Diag.event(DiagArea.Scan, "camera_review_restored", "pages_before" to before)

    /** How long a tapped focus holds before continuous autofocus takes over again. */
    const val FOCUS_HOLD_MS = 5_000L

    /** The 1080p area: the largest preview size every camera must stream beside a full-size JPEG. */
    const val SHARP_PREVIEW_AREA = 1920L * 1080L

    /** The viewfinder's old aim, about 1.2 MP. */
    const val OLD_PREVIEW_AREA = 1_228_800L

    private fun options(context: Context) =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null))

    @JvmStatic fun steadyShot(context: Context) = options(context).cameraSteadyShot
    @JvmStatic fun focusRelease(context: Context) = options(context).cameraFocusRelease
    @JvmStatic fun sharpPreview(context: Context) = options(context).cameraSharpPreview
    @JvmStatic fun onceEach(context: Context) = options(context).cameraAutoOnce
    @JvmStatic fun outlineOnView(context: Context) = options(context).cameraOutlineOnView

    /** Once per camera session: the preview buffer chosen and how the view crops it. */
    @JvmStatic
    fun previewChosen(width: Int, height: Int, sharp: Boolean, scaleX: Float, scaleY: Float, onView: Boolean) =
        Diag.event(
            DiagArea.Scan, "camera_preview", "width" to width, "height" to height, "sharp" to sharp,
            "view_crop_x" to scaleX, "view_crop_y" to scaleY, "outline_on_view" to onView,
        )

    /** Each shot taken with [steadyShot] on: what it waited for and how long. */
    @JvmStatic
    fun shotReady(readiness: ShotReadiness, waitedMs: Long, ois: Boolean) =
        Diag.event(
            DiagArea.Scan, "camera_shot_ready", "waited_ms" to waitedMs, "af_first" to readiness.firstFocus,
            "ae_first" to readiness.firstExposure, "focus_asked" to readiness.focusAsked,
            "exposure_asked" to readiness.exposureAsked, "timed_out" to readiness.timedOut, "ois" to ois,
        )

    /** A tapped focus handed back to continuous autofocus. */
    @JvmStatic
    fun focusReleased() = Diag.event(DiagArea.Scan, "camera_focus_released", "after_ms" to FOCUS_HOLD_MS)

    /**
     * The outline [quad] (shares of the camera picture as the frame copy gives it: the whole buffer
     * stretched over the view's [width] x [height]) moved to where the view shows it. [matrix] is
     * the preview's transform as `Matrix.getValues` gives it (row-major 3 x 3).
     */
    @JvmStatic
    fun onView(quad: FloatArray?, matrix: FloatArray?, width: Int, height: Int): FloatArray? {
        if (quad == null || quad.size < 8 || matrix == null || matrix.size < 9 || width <= 0 || height <= 0) return quad
        val out = FloatArray(8)
        for (i in 0 until 4) {
            val x = quad[i * 2] * width
            val y = quad[i * 2 + 1] * height
            val w = matrix[6] * x + matrix[7] * y + matrix[8]
            if (w == 0f || w.isNaN()) return quad
            out[i * 2] = (matrix[0] * x + matrix[1] * y + matrix[2]) / w / width
            out[i * 2 + 1] = (matrix[3] * x + matrix[4] * y + matrix[5]) / w / height
        }
        return out
    }

    /**
     * The opposite of [onView] for an outline drawn on the view: back to shares of the frame copy.
     * Null when [matrix] can't be undone.
     */
    @JvmStatic
    fun onFrame(quad: FloatArray?, matrix: FloatArray?, width: Int, height: Int): FloatArray? {
        if (quad == null || matrix == null || matrix.size < 9) return quad
        val inverse = invert(matrix) ?: return null
        return onView(quad, inverse, width, height)
    }

    private fun invert(m: FloatArray): FloatArray? {
        val a = m.map { it.toDouble() }
        val c00 = a[4] * a[8] - a[5] * a[7]
        val c01 = a[5] * a[6] - a[3] * a[8]
        val c02 = a[3] * a[7] - a[4] * a[6]
        val det = a[0] * c00 + a[1] * c01 + a[2] * c02
        if (kotlin.math.abs(det) < 1e-12) return null
        val inv = doubleArrayOf(
            c00, a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4],
            c01, a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5],
            c02, a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3],
        )
        return FloatArray(9) { (inv[it] / det).toFloat() }
    }

    /**
     * The preview size to stream from [sizes] (width, height pairs), for a picture of aspect
     * [wanted] (long side over short side). Scores aspect first, then closeness to [cap] pixels.
     * With [strictCap], sizes over [cap] are left out while any other fits.
     */
    @JvmStatic
    fun choosePreview(sizes: IntArray, cap: Long, wanted: Double, strictCap: Boolean): Int {
        var best = -1
        var bestScore = Double.POSITIVE_INFINITY
        val count = sizes.size / 2
        val anyUnder = strictCap && (0 until count).any { sizes[it * 2].toLong() * sizes[it * 2 + 1] <= cap }
        for (i in 0 until count) {
            val w = sizes[i * 2]
            val h = sizes[i * 2 + 1]
            if (w <= 0 || h <= 0) continue
            val area = w.toLong() * h
            if (anyUnder && area > cap) continue
            val ratio = maxOf(w, h).toDouble() / minOf(w, h)
            // Favor a matching aspect ratio and a useful resolution; degrade gracefully on small cameras.
            val score = kotlin.math.abs(kotlin.math.ln(ratio / wanted)) * 5 +
                kotlin.math.abs(kotlin.math.ln(area / cap.toDouble())) * (if (area > cap) 1.8 else .3)
            if (score < bestScore) {
                best = i
                bestScore = score
            }
        }
        return best
    }
}

/**
 * Decides, from the camera's latest results, when a shot may be taken (#1212): focus first, then
 * the exposure. Camera2's state numbers (CaptureResult.CONTROL_AF_STATE_*, CONTROL_AE_STATE_*) are
 * written out so the rules run in a plain JVM test.
 *
 * Focus: a sharp continuous focus (passive focused) or a locked one is taken as it is. Anything
 * else asks the lens to focus once ([Step.FOCUS]) and waits up to [FOCUS_LIMIT_MS] for the lock.
 * Exposure: with Flash Auto the precapture metering runs once ([Step.EXPOSE]) and is waited for;
 * without it, a still-searching exposure is waited for up to [EXPOSURE_LIMIT_MS]. Whatever
 * happens, the shot goes at [LIMIT_MS].
 *
 * [fresh] tells whether the result was made after the last trigger the camera was sent; older
 * results still show the state before the trigger and are ignored.
 */
internal class ShotReadiness(
    private val focusable: Boolean,
    private val autoFlash: Boolean,
    private val start: Long,
) {
    enum class Step { WAIT, FOCUS, EXPOSE, SHOOT }

    var focusAsked = false
        private set
    var exposureAsked = false
        private set
    var timedOut = false
        private set
    var firstFocus = -1
        private set
    var firstExposure = -1
        private set
    private var seen = false
    private var focused = !focusable
    private var exposed = false

    fun next(af: Int?, ae: Int?, fresh: Boolean, now: Long): Step {
        if (!seen) {
            seen = true
            firstFocus = af ?: -1
            firstExposure = ae ?: -1
        }
        if (now - start >= LIMIT_MS) {
            timedOut = true
            return Step.SHOOT
        }
        if (!fresh) return Step.WAIT
        if (!focused) {
            when {
                af == null -> focused = true
                af == AF_FOCUSED_LOCKED || af == AF_NOT_FOCUSED_LOCKED -> focused = true
                af == AF_PASSIVE_FOCUSED && !focusAsked -> focused = true
                focusAsked || af == AF_ACTIVE_SCAN -> if (now - start >= FOCUS_LIMIT_MS) focused = true
                else -> {
                    focusAsked = true
                    return Step.FOCUS
                }
            }
            if (!focused) return Step.WAIT
        }
        if (!exposed) {
            if (autoFlash) {
                if (!exposureAsked) {
                    exposureAsked = true
                    return Step.EXPOSE
                }
                exposed = ae == null || ae == AE_CONVERGED || ae == AE_FLASH_REQUIRED || ae == AE_LOCKED
            } else {
                exposed = ae != AE_SEARCHING || now - start >= EXPOSURE_LIMIT_MS
            }
            if (!exposed) return Step.WAIT
        }
        return Step.SHOOT
    }

    companion object {
        const val LIMIT_MS = 1_200L
        const val FOCUS_LIMIT_MS = 900L
        const val EXPOSURE_LIMIT_MS = 500L

        // CaptureResult.CONTROL_AF_STATE_*
        const val AF_INACTIVE = 0
        const val AF_PASSIVE_SCAN = 1
        const val AF_PASSIVE_FOCUSED = 2
        const val AF_ACTIVE_SCAN = 3
        const val AF_FOCUSED_LOCKED = 4
        const val AF_NOT_FOCUSED_LOCKED = 5
        const val AF_PASSIVE_UNFOCUSED = 6

        // CaptureResult.CONTROL_AE_STATE_*
        const val AE_INACTIVE = 0
        const val AE_SEARCHING = 1
        const val AE_CONVERGED = 2
        const val AE_LOCKED = 3
        const val AE_FLASH_REQUIRED = 4
        const val AE_PRECAPTURE = 5
    }
}
