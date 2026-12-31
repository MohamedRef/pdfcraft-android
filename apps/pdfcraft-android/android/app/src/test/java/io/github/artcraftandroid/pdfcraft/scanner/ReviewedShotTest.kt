package io.github.artcraftandroid.pdfcraft.scanner

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A photo under review outlives the app being killed (#1369). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewedShotTest {
    @get:Rule val folder = TemporaryFolder()

    private fun photo(name: String) = File(folder.root, name).apply { writeBytes(byteArrayOf(1, 2, 3)) }

    @Test
    fun itComesBackWithItsCropUnlessThePhotoIsGone() {
        val shot = ReviewedShot(photo("page-1.jpg"), "crop")
        val state = Bundle().also(shot::save)
        assertEquals(shot, ReviewedShot.from(state))
        shot.photo.delete()
        assertNull(ReviewedShot.from(state))
        assertNull(ReviewedShot.from(Bundle()))
    }

    @Test
    fun itIsOfferedBackWithTheBatchItBelongsTo() {
        val batch = CameraBatch.open(folder.root, null)
        val taken = CameraBatch.Page(photo("page-1.jpg"), "one", "")
        val shot = ReviewedShot(photo("page-2.jpg"), "two")
        batch.write(CameraBatch.Contents(CaptureScenes.BATCH, "portrait", false, listOf(taken, shot.page())))
        batch.close()
        assertEquals(listOf("one", "two"), CameraBatch.unfinished(folder.root)!!.read()!!.pages.map { it.crop })
    }

    @Test
    fun aFirstPhotoTurnedDownLeavesNothingToOffer() {
        val batch = CameraBatch.open(folder.root, null)
        batch.write(CameraBatch.Contents(CaptureScenes.BATCH, "portrait", false, emptyList()))
        batch.close()
        assertNull(CameraBatch.unfinished(folder.root))
        assertEquals(0, folder.root.list()!!.size)
    }
}
