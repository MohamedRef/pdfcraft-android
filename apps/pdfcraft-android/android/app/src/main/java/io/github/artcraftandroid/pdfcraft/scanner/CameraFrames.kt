package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.view.PixelCopy
import android.view.Surface
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * The camera's live outline reads its preview frames off the UI thread (#1207). It used to copy
 * the TextureView's picture on the UI thread every 160 ms, up to 960 px, a GPU readback that held
 * up drawing while the person aimed. The frame now comes from the camera's preview output with
 * PixelCopy, asked for and answered on the camera's own worker; the copy is the same picture
 * (the buffer turned upright by its transform and scaled into the requested size, as
 * TextureView.getBitmap gives it, without the view's own matrix).
 */
internal object CameraFrames {
    /** After this many failed copies in a row the camera goes back to the TextureView copy. */
    const val MAX_FAILURES = 3

    /** Scanner testing's "Camera: read the live outline's frames off the screen thread" (on by default). */
    @JvmStatic
    fun offUi(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).cameraFramesOffUi

    /**
     * Copies the latest frame of [source] into a new [width] x [height] bitmap and gives it to
     * [done] on [handler]'s thread, or null when it could not be copied. Call it on that thread.
     */
    @JvmStatic
    fun copy(source: Surface, width: Int, height: Int, handler: Handler, done: (Bitmap?, Int) -> Unit) {
        val frame = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (memory: OutOfMemoryError) {
            done(null, PixelCopy.ERROR_DESTINATION_INVALID)
            return
        }
        try {
            if (!source.isValid) throw IllegalArgumentException("surface released")
            PixelCopy.request(source, frame, { result ->
                if (result == PixelCopy.SUCCESS) done(frame, result)
                else {
                    frame.recycle()
                    done(null, result)
                }
            }, handler)
        } catch (gone: RuntimeException) {
            // the session closed and released its surface between asking and copying
            frame.recycle()
            done(null, PixelCopy.ERROR_SOURCE_INVALID)
        }
    }

    /** Once per camera session: which route its frames took, and how many copies failed. */
    @JvmStatic
    fun route(offUi: Boolean, failures: Int, lastError: Int) =
        Diag.event(DiagArea.Scan, "camera_frames", "off_ui" to offUi, "failures" to failures, "error" to lastError)
}
