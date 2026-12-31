package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** One failure does not cost the rest of the work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanKeepTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun oneUnreadableFileIsLeftOutOfSeveralPickedOnes() {
        assertTrue(ScanKeep.leaveOut(IOException("bad"), 5, true))
        assertTrue(ScanKeep.leaveOut(SecurityException("gone"), 2, true))
        assertFalse("a single file says why", ScanKeep.leaveOut(IOException("bad"), 1, true))
        assertFalse("camera photos are never dropped", ScanKeep.leaveOut(IOException("bad"), 5, false))
        assertFalse("Cancel stops", ScanKeep.leaveOut(InterruptedIOException(), 5, true))
    }

    @Test
    fun aPhotoIsKeptWhenOnlyTheCameraClosed() {
        assertTrue(LiveCapture.keepShot(false, false))
        assertFalse(LiveCapture.keepShot(true, false))
        assertFalse(LiveCapture.keepShot(false, true))
    }

    @Test
    fun aPageWithMoreMarksThanARowHoldsStillOpens() {
        Store(app).use { store ->
            val doc = store.append(0, "long", listOf("a.jpg", "b.jpg"))
            val page = store.pages(doc)[0]
            page.ink = "[" + "0.123456,".repeat(400_000) + "0]"
            page.ocr = "نص 😀 ".repeat(60_000)
            page.ocrLayout = "{" + "x".repeat(Store.ROW_TEXT) + "}"
            store.edit(page)
            val read = store.pages(doc)
            assertEquals(2, read.size)
            assertEquals(page.ink, read[0].ink)
            assertEquals(page.ocr, read[0].ocr)
            assertEquals(page.ocrLayout, read[0].ocrLayout)
            assertEquals("[]", read[1].ink)
        }
    }

    @Test
    fun theOldestWorkingCopiesGoAndTheNewOneStays() {
        val root = File(app.cacheDir, "prune").apply { mkdirs() }
        val files = (1..4).map { n ->
            File(root, "p$n.jpg-9-9.jpg").apply { writeBytes(ByteArray(100)); setLastModified(n * 10_000L) }
        }
        val writing = File(root, "creating-1.jpg").apply { writeBytes(ByteArray(100)); setLastModified(1000) }
        PageJpeg.prune(root, files[0], 250)
        assertEquals(listOf(true, false, false, true), files.map { it.exists() })
        assertTrue(writing.exists())
    }

    @Test
    fun aRemovedPageTakesItsWorkingCopyAlong() {
        Store(app).use { store ->
            val root = File(app.cacheDir, "gallery-jpeg-v3").apply { mkdirs() }
            val gone = File(root, "a.jpg-12-34.jpg").apply { writeText("x") }
            val other = File(root, "aa.jpg-12-34.jpg").apply { writeText("x") }
            val doc = store.append(0, "copies", listOf("a.jpg", "aa.jpg"))
            store.remove(store.pages(doc)[0])
            assertFalse(gone.exists())
            assertTrue(other.exists())
            store.removeDoc(doc)
            assertFalse(other.exists())
        }
    }

    @Test
    fun unsavedMarksComeBackWhenTheScreenIsMadeAgain() {
        val first = screen()
        val doc = first.store.append(0, "marks", listOf("marks.jpg"))
        val page = first.store.pages(doc)[0]
        val before = markup(first, page, null)
        val stroke = PageInk.Stroke(0xff112233.toInt(), .01f)
        stroke.points.add(floatArrayOf(.25f, .5f))
        marks().add(stroke)
        PageInk.keepOpen(first)
        PageInk.closeOpen(first)
        assertFalse(before.isShowing)
        assertNull(field("open"))

        val second = screen()
        val after = markup(second, second.store.pages(doc)[0], field("kept")!!)
        assertNotSame(before, after)
        assertEquals(1, marks().size)
        assertEquals(.25f, marks()[0].points[0][0], 1e-6f)
        after.dismiss()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(field("open"))
        assertNull(field("kept"))
    }

    private fun screen(): ScanActivity {
        val a = Robolectric.buildActivity(ScanActivity::class.java).get()
        a.theme = ScanTheme.of(a)
        a.store = Store(a)
        return a
    }

    private fun field(name: String): Any? = PageInk::class.java.getDeclaredField(name).apply { isAccessible = true }.get(null)

    private fun value(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)

    @Suppress("UNCHECKED_CAST")
    private fun marks(): MutableList<PageInk.Stroke> {
        val open = field("open")!!
        val sheet = value(open, "sheet")!!
        return value(sheet, "strokes") as MutableList<PageInk.Stroke>
    }

    /** Markup on a drawn page picture: Robolectric has no ImageDecoder to cut one out of a photo. */
    private fun markup(a: ScanActivity, page: Store.Page, kept: Any?): android.app.Dialog {
        val show = PageInk::class.java.declaredMethods.single { it.name == "show" && it.parameterCount == 6 }
        show.isAccessible = true
        val picture = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888)
        // what PageInk makes off the UI thread: the picture, and the marks where they are on it
        val type = PageInk::class.java.declaredClasses.single { it.simpleName == "Ready" }
        val ready = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        fun set(name: String, to: Any?) = type.getDeclaredField(name).apply { isAccessible = true }.set(ready, to)
        set("picture", picture)
        set("place", MarkPlace.key(page))
        set("saved", page.ink)
        set("ink", kept?.let { value(it, "ink") } ?: page.ink)
        show.invoke(null, a, page, false, Runnable {}, kept, ready)
        assertNotNull(field("open"))
        return ShadowDialog.getLatestDialog()
    }
}
