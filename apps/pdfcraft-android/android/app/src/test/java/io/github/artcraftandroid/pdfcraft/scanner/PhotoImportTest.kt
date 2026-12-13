package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import java.io.InterruptedIOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhotoImportTest {
    private fun activity(): ScanActivity {
        val a = Robolectric.buildActivity(ScanActivity::class.java).get()
        a.theme = ScanTheme.of(a)
        return a
    }

    @Test
    fun aPreviewOwnsItsPixelsAndFollowsItsFile() {
        val a = activity()
        val stage = PhotoImport(a, 2)
        a.importing = stage
        val small = Bitmap.createBitmap(80, 64, Bitmap.Config.ARGB_8888)
        stage.preview(1, small)
        small.recycle()
        shadowOf(Looper.getMainLooper()).idle()
        val result = stage.placeholders(listOf("first", "second"))
        assertEquals(setOf("second"), result.keys)
        val preview = result.getValue("second")
        assertNotSame(small, preview)
        assertFalse(preview.isRecycled)
        assertEquals(80, preview.width)
    }

    @Test
    fun oneFileCanSupplySeveralPagesBeforeTheUiCatchesUp() {
        val a = activity()
        val stage = PhotoImport(a, 1)
        a.importing = stage
        stage.pages(3)
        val files = listOf("front", "middle", "back")
        for (index in files.indices) {
            val sample = Bitmap.createBitmap(300, 100, Bitmap.Config.ARGB_8888)
            stage.preview(index, sample)
            sample.recycle()
        }
        shadowOf(Looper.getMainLooper()).idle()
        val result = stage.placeholders(files)
        assertEquals(files.toSet(), result.keys)
        assertTrue(result.values.all { it.width == 192 && !it.isRecycled })
    }

    @Test
    fun aLatePreviewNeverReplacesAnotherImport() {
        val a = activity()
        val stage = PhotoImport(a, 1)
        a.importing = stage
        stage.preview(0, Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888))
        a.importing = null
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(stage.placeholders(listOf("first")).isEmpty())
    }

    @Test
    fun cancellingBeforeSavePreventsTheTransaction() {
        val a = activity()
        val stage = PhotoImport(a, 1)
        stage.cancel()
        assertTrue(a.isFinishing)
        assertThrows(InterruptedIOException::class.java) { stage.saving() }
    }

    @Test
    fun cancellationCannotRaceACommittedBatch() {
        val a = activity()
        val stage = PhotoImport(a, 2)
        stage.saving()
        stage.cancel()
        assertFalse(a.isFinishing)
    }

    @Test
    fun recreatedScreenGetsTheResultOnceWithoutKeepingTheOldViews() {
        val first = activity()
        val stage = PhotoImport(first, 2)
        first.importing = stage
        first.busy = true
        stage.show()
        val pending = first.onRetainNonConfigurationInstance() as PhotoImport
        val second = activity()
        pending.resume(second)
        val seen = mutableListOf<ScanActivity>()
        stage.complete { seen.add(it) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(second), seen)
        assertFalse(second.busy)
        assertTrue(second.importing == null)
        assertTrue(second.onRetainNonConfigurationInstance() == null)
    }

    @Test
    fun pageExpansionAndCompletionWhileDetachedAreDeliveredInOrder() {
        val first = activity()
        val stage = PhotoImport(first, 1)
        first.importing = stage
        first.onRetainNonConfigurationInstance()
        stage.pages(3)
        stage.preview(2, Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
        shadowOf(Looper.getMainLooper()).idle()
        var delivered: ScanActivity? = null
        stage.complete { delivered = it }
        assertTrue(delivered == null)
        val second = activity()
        stage.resume(second)
        assertTrue(delivered === second)
        assertEquals(setOf("third"), stage.placeholders(listOf("one","two","third")).keys)
        assertFalse(second.busy)
    }

    @Test
    fun recreatedScreenCanCancelBeforeSaving() {
        val first = activity()
        val stage = PhotoImport(first, 2)
        first.importing = stage
        first.onRetainNonConfigurationInstance()
        val second = activity()
        stage.resume(second)
        second.onBackPressed()
        assertTrue(second.isFinishing)
        assertFalse(first.isFinishing)
        assertThrows(InterruptedIOException::class.java) { stage.saving() }
    }

    @Test
    fun reattachmentDoesNotReenableCancelDuringCommit() {
        val first = activity()
        val stage = PhotoImport(first, 2)
        first.importing = stage
        stage.saving()
        first.onRetainNonConfigurationInstance()
        val second = activity()
        stage.resume(second)
        stage.detach(first)
        second.onBackPressed()
        assertFalse(second.isFinishing)
        var finished = false
        stage.complete { finished = it === second }
        assertTrue(finished)
        assertFalse(second.busy)
    }
}
