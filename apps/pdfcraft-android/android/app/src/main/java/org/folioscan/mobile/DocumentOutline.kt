package org.folioscan.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import io.github.artcraftandroid.pdfcraft.core.ScanLiveQuad
import java.nio.ByteBuffer

/** A per-camera tracker. Coordinates and luminance use the upright CameraX analysis frame. */
internal class DocumentOutline(private val context: Context) {
    private val tracker = PreviewCorners()

    fun detect(rgba: ByteArray, w: Int, h: Int, rotation: Int): ScanLiveQuad? {
        if (!LearnedCorners.available(context)) return null
        val started = SystemClock.elapsedRealtime()
        val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bounds = try {
            source.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
            val upright = if (rotation == 0) source else Bitmap.createBitmap(
                source, 0, 0, w, h, Matrix().apply { setRotate(rotation.toFloat()) }, false,
            )
            try { tracker.detect(context, upright, upright.width, upright.height) }
            finally { if (upright !== source) upright.recycle() }
        } finally { source.recycle() }
        var total = 0L
        var count = 0
        for (i in rgba.indices step 64) {
            total += 77 * (rgba[i].toInt() and 255) + 150 * (rgba[i + 1].toInt() and 255) + 29 * (rgba[i + 2].toInt() and 255)
            count++
        }
        val points = bounds?.toList() ?: listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        // The preview mask supplies a binary decision after its own acceptance checks.
        return ScanLiveQuad(points, if (bounds == null) 0f else 1f, total.toFloat() / (count * 256f),
            bounds != null, bounds?.any { it < 0.015f || it > 0.985f } == true,
            (SystemClock.elapsedRealtime() - started).toUInt(), false)
    }
}
