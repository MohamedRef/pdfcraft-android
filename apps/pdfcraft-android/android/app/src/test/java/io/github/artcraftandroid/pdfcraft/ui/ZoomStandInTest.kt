package io.github.artcraftandroid.pdfcraft.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.pdfcraft.ui.viewer.ImageKey
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageImage
import io.github.artcraftandroid.pdfcraft.ui.viewer.standInTiles
import io.github.artcraftandroid.pdfcraft.ui.viewer.tileRectOnScreen
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sharp tiles that stand in while a pinch crosses into another zoom level. */
@RunWith(RobolectricTestRunner::class)
class ZoomStandInTest {
    private val pixels = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()

    private fun image(page: Int, gen: Long, level: Int, tile: Int, scale: Float) = PageImage(ImageKey(page, gen, level, tile), pixels, scale, 0, 0)

    @Test
    fun onlyThisPagesTilesOfThisGenerationAndAnotherLevelStandIn() {
        val finer = image(3, 7, 4, 0, 8f)
        val coarser = image(3, 7, 2, 0, 4f)
        val held = listOf(
            finer,
            image(3, 7, 3, 0, 5.6f), // the level being drawn
            image(3, 7, 0, -1, 2f), // the whole page
            image(4, 7, 2, 0, 4f), // another page
            image(3, 6, 2, 0, 4f), // before an edit
            coarser,
        )
        // the coarsest first, so the sharpest is drawn on top
        assertEquals(listOf(coarser, finer), standInTiles(held, page = 3, gen = 7, level = 3))
    }

    @Test
    fun aTileLiesOnTheSamePartOfThePageAtAnyZoom() {
        val page = Rect(-100f, 50f, 1100f, 1650f)
        // the same quarter of the page cut at two scales
        val coarse = tileRectOnScreen(page, 2f, 300, 400, 300, 400)
        val fine = tileRectOnScreen(page, 1f, 600, 800, 600, 800)
        assertEquals(Rect(500f, 850f, 1100f, 1650f), coarse)
        assertEquals(coarse, fine)
    }
}
