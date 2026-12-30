package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * Auto capture takes a page once. In a batch the shutter went off again every few seconds while the
 * same page lay under a steady camera. After a shot it now waits until that page has left the view
 * or the view has changed (a hand turning or swapping the sheet does both). The shutter button is
 * not held back. Book has its own check for a turned page. UI thread only.
 */
internal class AutoOnce {
    private var last: ByteArray? = null
    private var taken: ByteArray? = null
    private var waiting = false
    private var goneSince = -1L

    /** A photo is being taken of what [saw] was last given. */
    fun taken() {
        taken = last
        waiting = true
        goneSince = -1
    }

    /** The photo came to nothing: the same page may be taken again. */
    fun clear() {
        waiting = false
    }

    fun ready() = !waiting

    /** One look at the view, its 16 × 16 grey [sample] and whether a [page] was found. True when the wait has just ended. */
    fun saw(sample: ByteArray?, page: Boolean, now: Long): Boolean {
        if (sample != null) last = sample
        if (!waiting) return false
        if (page) goneSince = -1 else if (goneSince < 0) goneSince = now
        val gone = goneSince >= 0 && now - goneSince >= GONE_MS
        // with no sample from before the shot, the first one after it stands in
        if (taken == null) taken = sample
        val change = difference(taken, sample)
        if (!gone && change <= CHANGE) return false
        waiting = false
        Diag.event(DiagArea.Scan, "camera_auto_next", "page_left" to gone, "change" to change)
        return true
    }

    companion object {
        /** The outline can be missed for a frame or two while the page lies still. */
        const val GONE_MS = 1_500L

        /** The mean difference that tells a turned page in Book mode (`PortableBookShutter::CHANGE`). */
        const val CHANGE = 4.0

        /** Mean difference of two samples, each less its own mean, so a change of exposure alone counts for nothing. */
        fun difference(a: ByteArray?, b: ByteArray?): Double {
            if (a == null || b == null || a.size != b.size || a.isEmpty()) return 0.0
            val meanA = a.sumOf { it.toInt() and 255 } / a.size
            val meanB = b.sumOf { it.toInt() and 255 } / b.size
            var sum = 0L
            for (i in a.indices) sum += kotlin.math.abs((a[i].toInt() and 255) - meanA - (b[i].toInt() and 255) + meanB)
            return sum.toDouble() / a.size
        }
    }
}
