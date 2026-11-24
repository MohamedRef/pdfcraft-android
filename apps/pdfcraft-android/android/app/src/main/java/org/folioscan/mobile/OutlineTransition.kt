package org.folioscan.mobile

import kotlin.math.hypot
import kotlin.math.min

/** Animate residual corner corrections while following coherent page motion immediately. */
internal class OutlineTransition {
    private val remaining = FloatArray(8)
    private var start = 0L
    private var duration = 0L

    fun update(shown: FloatArray?, next: FloatArray?, width: Int, height: Int, now: Long) {
        duration = 0
        if (shown == null || next == null || width <= 0 || height <= 0) return
        // The median resists one loose corner while preserving a pan shared by all four.
        fun common(axis: Int): Float {
            val shift = FloatArray(4) { next[2 * it + axis] - shown[2 * it + axis] }.sorted()
            return (shift[1] + shift[2]) / 2
        }
        val dx = common(0)
        val dy = common(1)
        for (i in 0 until 4) {
            remaining[2*i] = shown[2*i] + dx - next[2*i]
            remaining[2*i+1] = shown[2*i+1] + dy - next[2*i+1]
        }
        val largest = (0 until 4).maxOf { hypot(remaining[2*it] * width, remaining[2*it+1] * height) }
        val side = min(width, height)
        if (largest < .75f || largest > side * .09f) return
        duration = if (largest >= side * .012f) 500L else 230L
        start = now
    }

    fun draw(target: FloatArray, out: FloatArray, now: Long): Boolean {
        target.copyInto(out)
        if (duration == 0L) return false
        val t = ((now - start).toFloat() / duration).coerceIn(0f, 1f)
        if (t == 1f) { duration = 0; return false }
        val weight = 1f - t*t*(3f - 2f*t)
        for (i in out.indices) out[i] += remaining[i] * weight
        return true
    }
}
