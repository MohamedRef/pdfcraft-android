package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #963: a zoomed Continuous view keeps the same spot across the page when the view changes size. */
class ContinuousResizeTest {
    private val letter = PageSize(612f, 792f)

    private fun zoomed(w: Float, h: Float) = ViewerState(List(5) { letter }).apply {
        gap = 20f
        setViewport(w, h)
        assertEquals(PageMode.Continuous, mode)
        zoomTo(2.5f, Offset(w / 2f, h / 2f))
    }

    /** The middle of the view as a share of the current page's width. */
    private fun ViewerState.acrossPage(): Float {
        val r = layout.rects[currentPage]
        return ((scrollX + viewW / 2f) / zoom - r.left) / r.width
    }

    private fun ViewerState.inRange() {
        val cw = layout.width * zoom
        assertTrue("scrollX $scrollX past the content ($cw wide, view $viewW)", scrollX >= 0f && scrollX <= cw - viewW + 0.01f)
    }

    @Test fun aNarrowerViewKeepsTheSpotAcrossThePage() {
        val s = zoomed(2000f, 1200f)
        s.setScroll(s.layout.width * s.zoom * 0.7f - s.viewW / 2f, 1500f)
        val before = s.acrossPage()
        s.setViewport(1080f, 2000f)
        s.inRange()
        assertEquals(before, s.acrossPage(), 0.01f)
    }

    @Test fun theRightEdgeStaysInRangeAfterNarrowing() {
        val s = zoomed(2000f, 1200f)
        s.setScroll(Float.MAX_VALUE, s.scrollY)
        s.setViewport(900f, 1600f)
        s.inRange()
        assertEquals(s.layout.width * s.zoom - s.viewW, s.scrollX, 0.5f)
    }

    @Test fun aWiderViewKeepsTheSpotAcrossThePage() {
        val s = zoomed(1080f, 2000f)
        s.setScroll(s.layout.width * s.zoom * 0.3f - s.viewW / 2f, s.scrollY)
        val before = s.acrossPage()
        s.setViewport(1600f, 1200f)
        s.inRange()
        assertEquals(before, s.acrossPage(), 0.01f)
    }
}
