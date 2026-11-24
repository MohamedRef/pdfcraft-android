package org.folioscan.mobile

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Interpolate an isolated corner correction over one detector interval, in display space only. */
internal class OutlineTransition {
    private var start = 0L
    private var corner = -1
    private var startX = 0f
    private var startY = 0f

    fun update(shown: FloatArray?, next: FloatArray?, width: Int, height: Int, now: Long) {
        corner = -1
        if (shown == null || next == null || width <= 0 || height <= 0) return
        val moves = FloatArray(4) { i ->
            hypot((next[2*i] - shown[2*i]) * width, (next[2*i+1] - shown[2*i+1]) * height)
        }
        val i = moves.indices.maxBy { moves[it] }
        val other = moves.indices.filter { it != i }.maxOf { moves[it] }
        val side = min(width, height)
        // Whole-page motion, a newly detected page and small corrections follow the detector immediately.
        if (moves[i] !in side * .012f..side * .09f || moves[i] < max(other*3f, 1f)) return
        corner = i
        start = now
        startX = shown[2*i]
        startY = shown[2*i+1]
    }

    fun draw(target: FloatArray, out: FloatArray, now: Long): Boolean {
        target.copyInto(out)
        if (corner < 0) return false
        val t = ((now-start)/500f).coerceIn(0f, 1f)
        val i = 2 * corner
        out[i] = startX + (target[i]-startX)*t
        out[i+1] = startY + (target[i+1]-startY)*t
        if (t == 1f) corner = -1
        return corner >= 0
    }
}
