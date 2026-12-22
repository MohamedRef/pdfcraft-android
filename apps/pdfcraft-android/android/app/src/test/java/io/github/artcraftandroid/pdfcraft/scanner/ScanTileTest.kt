package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The grid's quick first picture (#828) never throws: a page it cannot draw keeps its tile empty. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanTileTest {
    @Test
    fun aMissingPhotoGivesNoDraftInsteadOfAFailure() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "Tiles", listOf("missing.jpg"))
            assertNull(Images.draftPreview(store, store.pages(doc).single(), 256))
        }
    }

    @Test
    fun aMissingPhotoGivesNoLookDraftEither() {
        // #1207: the quick picture with its look falls back to nothing, never a failure
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "Tiles", listOf("missing.jpg"))
            assertNull(Images.lookDraft(store, store.pages(doc).single(), 256))
        }
    }

    @Test
    fun aQuickPictureDecodesOnlyAsLargeAsItsPageNeeds() {
        // #1207: the whole photo as the page decodes at the tile's size
        assertEquals(512, Images.draftDecodeLimit(null, 4000, 3000, 512))
        assertEquals(512, Images.draftDecodeLimit(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), 4000, 3000, 512))
        // a page half as wide as the photo needs twice the decode for the same tile
        assertEquals(1024, Images.draftDecodeLimit(floatArrayOf(.25f, .2f, .75f, .2f, .75f, .5f, .25f, .5f), 4000, 3000, 512))
        // the long side counts in pixels: half of a 3000 px height is 1500 px of a 4000 px photo
        assertEquals(1366, Images.draftDecodeLimit(floatArrayOf(0f, 0f, .2f, 0f, .2f, .5f, 0f, .5f), 4000, 3000, 512))
        // a tiny crop never asks for more than four times the tile, nor more than the photo
        assertEquals(2048, Images.draftDecodeLimit(floatArrayOf(.5f, .5f, .51f, .5f, .51f, .51f, .5f, .51f), 4000, 3000, 512))
        assertEquals(800, Images.draftDecodeLimit(floatArrayOf(.25f, .25f, .5f, .25f, .5f, .5f, .25f, .5f), 800, 600, 512))
    }

    @Test
    fun severalPickedPhotosOpenTheGridButACameraBatchOrOnePhotoDoNot() {
        assertTrue(ScanActivity.galleryBatch(null, 3))
        assertFalse(ScanActivity.galleryBatch(null, 1))
        assertFalse(ScanActivity.galleryBatch(Intent(), 3))
    }
}
