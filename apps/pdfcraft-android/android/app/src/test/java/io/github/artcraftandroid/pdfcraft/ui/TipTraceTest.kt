package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.TipTrace
import org.junit.Assert.assertEquals
import org.junit.Test

class TipTraceTest {
    @Test fun aggregatesMismatchedSamplesAndPostUpWithoutStrokeData() {
        val trace = TipTrace()
        trace.record(48, 32, 40, true, true, true, 9.6f)
        trace.record(55, 40, 40, true, true, false, 4.2f)
        trace.record(57, 40, 48, false, false, true, 0f)
        assertEquals(3, trace.frames)
        assertEquals(2, trace.predicted)
        assertEquals(1, trace.mismatched)
        assertEquals(1, trace.differentBase)
        assertEquals(1, trace.afterUp)
        assertEquals(13L, trace.predictionPxTotal)
        trace.reset()
        assertEquals(0, trace.frames)
    }
}
