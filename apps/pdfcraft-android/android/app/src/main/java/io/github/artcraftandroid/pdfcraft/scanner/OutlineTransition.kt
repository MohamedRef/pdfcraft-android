package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.core.ScanOutlineTween
import io.github.artcraftandroid.pdfcraft.core.ScanOutlineTweenInterface

/** Paint Rust's current interpolation sample into the camera view's reusable coordinate buffer. */
internal class OutlineTransition(
    private val tween: ScanOutlineTweenInterface = ScanOutlineTween(),
) : AutoCloseable {
    private var animating = false

    fun update(shown: FloatArray?, next: FloatArray?, width: Int, height: Int, now: Long, easePanJitter: Boolean = true) {
        animating = tween.retarget(shown?.asList().orEmpty(), next?.asList().orEmpty(), width, height, now, easePanJitter)
    }

    fun draw(target: FloatArray, out: FloatArray, now: Long): Boolean {
        if (animating) {
            val frame = tween.sample(target.asList(), now)
            if (frame.isNotEmpty()) {
                for (i in out.indices) out[i] = frame[i]
                return true
            }
            animating = false
        }
        target.copyInto(out)
        return false
    }

    override fun close() {
        animating = false
        (tween as? AutoCloseable)?.close()
    }
}
