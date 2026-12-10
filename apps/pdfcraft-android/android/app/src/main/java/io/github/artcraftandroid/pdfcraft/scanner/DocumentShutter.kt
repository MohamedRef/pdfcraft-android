package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.core.ScanShutterPhase
import io.github.artcraftandroid.pdfcraft.core.ScanShutterTracker

/** The camera supplies display-space points and density-scaled movement tolerances to Rust. */
internal class DocumentShutter : AutoCloseable {
    private val tracker = ScanShutterTracker()
    private var retained = FloatArray(0)

    fun reset(now: Long) {
        tracker.reset(now)
        retained = FloatArray(0)
    }

    fun update(points: FloatArray?, width: Int, height: Int, searchPx: Int, holdPx: Int, now: Long): ScanShutterPhase {
        val reading = tracker.observe(points?.asList().orEmpty(), width, height, searchPx, holdPx, now)
        retained = reading.corners.toFloatArray()
        return reading.phase
    }

    fun retainedCorners(): FloatArray = retained.copyOf()

    override fun close() = tracker.close()
}
