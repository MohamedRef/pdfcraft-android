package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import io.github.artcraftandroid.pdfcraft.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Enhance's and Adjust's page switches stay off the page (#1401). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageOptionRoomTest {
    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun theSwitchesSitBelowThePageOnAPhone() = check()

    @Test
    @Config(qualifiers = "ar-w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun theyStillDoWithLargeArabicTextOnASmallPhone() = check()

    @Test
    @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun aPhoneOnItsSideKeepsRoomForThePage() = check()

    @Test
    @Config(qualifiers = "ar-ldrtl-w640dp-h320dp-land-xhdpi", fontScale = 1.5f)
    fun soDoesASmallArabicPhoneOnItsSide() = check()

    private fun check() {
        val app = RuntimeEnvironment.getApplication()
        val doc = Store(app).use { it.append(0, "Room", listOf("r1.jpg", "r2.jpg")) }
        val controller = Robolectric.buildActivity(
            ScanActivity::class.java,
            Intent(app, ScanActivity::class.java).setAction(ScanActivity.ACTION_EDIT_DRAFT)
                .putExtra(ScanActivity.EXTRA_DOCUMENT_ID, doc),
        )
        val a = controller.get()
        a.setTheme(R.style.PdfCraftScanTheme)
        controller.create().start().resume().visible()
        for (screen in listOf(EditorSurface.FILTER, EditorSurface.ADJUST)) {
            a.active = a.store.pages(doc)[0].id
            a.nextEditor = screen
            a.draw()
            // a page as tall as an A4 sheet, whose last lines the switches used to cover
            a.editor.photo.setImageBitmap(Bitmap.createBitmap(707, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) })
            val root = a.window.decorView
            val metrics = a.resources.displayMetrics
            root.measure(exactly(metrics.widthPixels), exactly(metrics.heightPixels))
            root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            // only this screen: the one before it may still be sliding away
            val strips = all(a.editor.layout).filterIsInstance<PageOptionStrip>()
            assertEquals(1, strips.size)
            val strip = bounds(strips.single(), root)
            val photo = bounds(a.editor.photo, root)
            assertFalse("screen $screen: switches $strip over the page $photo", Rect.intersects(strip, photo))
            for (button in all(a.editor.layout).filter { it.isClickable && it !is android.widget.CheckBox && it !== a.editor.photo && it.width > 0 }) {
                val other = bounds(button, root)
                assertFalse("screen $screen: switches $strip over $other", Rect.intersects(strip, other))
            }
            assertTrue("screen $screen: switches $strip off the screen", root.height >= strip.bottom && strip.height() > 0)
            assertTrue("screen $screen: page only ${photo.height()} px", photo.height() >= root.height * 3 / 10)
        }
        controller.destroy()
    }

    private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    private fun bounds(v: View, root: View) = Rect(0, 0, v.width, v.height).also { (root as ViewGroup).offsetDescendantRectToMyCoords(v, it) }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
}
