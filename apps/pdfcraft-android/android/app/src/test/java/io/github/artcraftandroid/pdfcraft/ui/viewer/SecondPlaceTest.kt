package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.DocumentInfo
import io.github.artcraftandroid.pdfcraft.core.PageInfo
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The open document beside itself at another page (#1420), on a tablet's screen. There is no
 * engine behind it, so its pages stay blank.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w1280dp-h800dp-land-mdpi")
class SecondPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var vm: AppViewModel
    private lateinit var doc: OpenDocument

    /** An object of a class whose constructor needs the native library: only passed along here. */
    private inline fun <reified T> hollow(): T {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, T::class.java) as T
    }

    private fun info(count: Int, generation: ULong = 1uL) = DocumentInfo(
        id = 1uL, name = "book.pdf", path = null, pages = (1..count).map { PageInfo(600f, 800f, "$it", 0u) }, title = null, author = null, subject = null, keywords = null,
        creator = null, producer = null, pdfVersion = "1.7", fileSize = 1uL, encrypted = false, tagged = false, readOnlyReason = null,
        preparing = false, allowsPrinting = true, allowsCopying = true, allowsAnnotation = true, allowsFormFilling = true,
        allowsAssembly = true, dirty = false, undo = null, redo = null, undoWording = null, undoValue = null, redoWording = null,
        redoValue = null, fields = 0u, hasOutline = false, attachments = 0u, layers = 0u, signed = false, commentsHidden = false,
        generation = generation,
    )

    private fun images(scope: CoroutineScope) = PageImages(hollow<Engine>(), 1uL, scope, 1, workers = 0)

    /** A book of 100 pages at page 10, beside itself. */
    private fun show() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        doc = OpenDocument(1uL, info(100), null, File("book.pdf"), images(scope), null, hollow<Engine>(), scope)
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                vm = viewModel()
                vm.document = doc
                SplitLayout(vm, doc) {
                    Box(Modifier.fillMaxSize()) { PageCanvas(doc.viewer, doc.images, doc.pageGenerations, CanvasLook(androidx.compose.ui.graphics.Color.Gray, androidx.compose.ui.graphics.Color.Black)) }
                }
            }
        }
        rule.runOnIdle { doc.viewer.goToPage(9) }
        rule.runOnIdle { doc.openSecond(images(scope)) }
        rule.waitForIdle()
    }

    private val second get() = doc.second!!.viewer
    private fun string(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    @Test fun itStartsWhereTheReaderIsAndEachHalfMovesAlone() {
        show()
        assertEquals(9, second.currentPage)
        assertEquals(9, doc.viewer.currentPage)
        assertTrue("the halves share the window", second.viewW < 800f && doc.viewer.viewW < 800f)

        rule.runOnIdle { second.scrollBy(0f, -5000f) }
        assertEquals(9, doc.viewer.currentPage)
        val there = second.currentPage
        assertTrue(there > 9)
        rule.runOnIdle { doc.viewer.goToPage(0) }
        assertEquals(there, second.currentPage)
    }

    @Test fun goToPageMovesTheSecondHalfOnly() {
        show()
        rule.onNodeWithText(string(R.string.viewer_go_to_page)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("77")
        rule.onNodeWithText(string(R.string.common_ok)).performClick()
        rule.waitForIdle()
        assertEquals(76, second.currentPage)
        assertEquals(9, doc.viewer.currentPage)
        rule.onNodeWithText(string(R.string.viewer_page_of, 77, 100)).assertExists()
        // the way back from a jump is the first half's
        assertFalse(doc.controller.jumps.canGoBack)
    }

    @Test fun theSecondHalfIsForReading() {
        show()
        rule.onNodeWithText(string(R.string.tabs_split_edit_here)).assertDoesNotExist()
        rule.onNodeWithContentDescription(string(R.string.tabs_snip)).assertDoesNotExist()
    }

    @Test fun closingItLetsItGoAndOpeningAgainReturnsThere() {
        show()
        rule.runOnIdle { second.goToPage(50) }
        rule.onNodeWithContentDescription(string(R.string.tabs_split_close)).performClick()
        rule.waitForIdle()
        assertNull(doc.second)
        assertEquals(9, doc.viewer.currentPage)
        assertTrue("the first half has the whole window", doc.viewer.viewW > 1200f)

        rule.runOnIdle { doc.openSecond(images(CoroutineScope(Dispatchers.Unconfined))) }
        rule.waitForIdle()
        assertEquals(50, second.currentPage)
    }

    @Test fun itFollowsThePageModeAndThePagesOfTheDocument() {
        show()
        rule.runOnIdle { doc.viewer.switchMode(PageMode.SinglePage); doc.viewer.chooseDirection(choice = true) }
        rule.waitForIdle()
        assertEquals(PageMode.SinglePage, second.mode)
        assertTrue(second.rightToLeft)
        assertEquals(9, second.currentPage)

        // pages deleted while it stands at the end of the book
        rule.runOnIdle { second.goToPage(99) }
        rule.runOnIdle { doc.update(info(40, generation = 2uL)) }
        rule.waitForIdle()
        assertEquals(40, second.pages.size)
        assertTrue(second.currentPage in 0..39)
    }
}
