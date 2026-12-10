package io.github.artcraftandroid.pdfcraft.scanner

import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.core.ScanPageAppearance
import kotlin.math.roundToInt

/** Supply a bounded RGB sample to the same appearance tracker for the lifetime of a preview. */
internal class PartialPage {
    private val tracker = ScanPageAppearance()
    var captureEvidence = false
        private set

    @JvmOverloads
    fun observe(source: Bitmap, proposal: FloatArray?, checkAperture: Boolean = false): FloatArray? {
        val ratio = minOf(1f, 224f / maxOf(source.width, source.height))
        val w = maxOf(1, (source.width * ratio).roundToInt())
        val h = maxOf(1, (source.height * ratio).roundToInt())
        val small = Bitmap.createScaledBitmap(source, w, h, true)
        val pixels = IntArray(w * h)
        try {
            small.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            if (small !== source) small.recycle()
        }
        val rgb = ByteArray(3 * pixels.size)
        for ((i, pixel) in pixels.withIndex()) {
            rgb[i*3] = (pixel ushr 16).toByte()
            rgb[i*3+1] = (pixel ushr 8).toByte()
            rgb[i*3+2] = pixel.toByte()
        }
        val points = proposal?.asList().orEmpty()
        val opening = checkAperture && points.size == 8 &&
            io.github.artcraftandroid.pdfcraft.core.scanPreviewAperture(rgb, w.toUInt(), h.toUInt(), points)
        val observation = tracker.observe(rgb, w, h, if (opening) emptyList() else points)
        captureEvidence = observation.captureEvidence
        return observation.corners.takeIf { it.size == 8 }?.toFloatArray()
    }
}
