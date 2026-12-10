package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.core.ScanOutlineDecision
import io.github.artcraftandroid.pdfcraft.core.ScanPageTracker
import io.github.artcraftandroid.pdfcraft.core.ScanPageTrackerInterface

/** Preserve the accepted detector array's identity for the camera's shutter and expiry checks. */
internal class TrackedPageOutline(
    private val tracker: ScanPageTrackerInterface = ScanPageTracker(),
) : AutoCloseable {
    private var confirmed: FloatArray? = null

    fun accepted(points: FloatArray): Boolean = confirmed === points

    fun observe(points: FloatArray?, width: Int, height: Int, now: Long): FloatArray? {
        when (tracker.observe(points?.asList().orEmpty(), width, height, now)) {
            ScanOutlineDecision.ACCEPTED -> confirmed = points
            ScanOutlineDecision.CLEARED -> confirmed = null
            ScanOutlineDecision.HELD -> Unit
        }
        return confirmed
    }

    fun reset() {
        tracker.reset()
        confirmed = null
    }

    override fun close() {
        confirmed = null
        (tracker as? AutoCloseable)?.close()
    }
}
