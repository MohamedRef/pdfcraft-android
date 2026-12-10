package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Intent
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
    fun severalPickedPhotosOpenTheGridButACameraBatchOrOnePhotoDoNot() {
        assertTrue(ScanActivity.galleryBatch(null, 3))
        assertFalse(ScanActivity.galleryBatch(null, 1))
        assertFalse(ScanActivity.galleryBatch(Intent(), 3))
    }
}
