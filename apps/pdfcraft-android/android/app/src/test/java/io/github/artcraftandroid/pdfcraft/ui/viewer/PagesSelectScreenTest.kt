package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.lifecycle.viewmodel.compose.viewModel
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Selecting pages in Pages (#1290) on the screen itself, with real touches. The document has no
 * engine behind it, so its pages are blank and nothing is edited.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w384dp-h832dp-xhdpi")
class PagesSelectScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var vm: AppViewModel

    /** An object of a class whose constructor needs the native library: only passed along here. */
    private inline fun <reified T> hollow(): T {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, T::class.java) as T
    }

    private fun info(pages: List<PageInfo>) = DocumentInfo(
        id = 1uL, name = "book.pdf", path = null, pages = pages, title = null, author = null, subject = null, keywords = null,
        creator = null, producer = null, pdfVersion = "1.7", fileSize = 1uL, encrypted = false, tagged = false, readOnlyReason = null,
        preparing = false, allowsPrinting = true, allowsCopying = true, allowsAnnotation = true, allowsFormFilling = true,
        allowsAssembly = true, dirty = false, undo = null, redo = null, undoWording = null, undoValue = null, redoWording = null,
        redoValue = null, fields = 0u, hasOutline = false, attachments = 0u, layers = 0u, signed = false, commentsHidden = false,
        generation = 1uL,
    )

    /** Organizing [count] pages, of which the first three are landscape. */
    private fun show(count: Int) {
        val pages = (0 until count).map { if (it < 3) PageInfo(800f, 600f, "${it + 1}", 0u) else PageInfo(600f, 800f, "${it + 1}", 0u) }
        val doc = OpenDocument(1uL, info(pages), null, File("book.pdf"), hollow<PageImages>(), null, hollow<Engine>(), CoroutineScope(Dispatchers.Unconfined))
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                vm = viewModel()
                vm.tools.organizing = true
                Box(Modifier.fillMaxSize()) { PagesScreen(vm, doc) {} }
            }
        }
        rule.waitForIdle()
    }

    private fun title(count: Int) = rule.activity.resources.getQuantityString(io.github.artcraftandroid.pdfcraft.R.plurals.pages_selected_count, count, count)

    private fun assertSelected(count: Int) {
        rule.waitForIdle()
        rule.onNodeWithText(title(count)).assertExists()
    }

    private fun page(n: Int) = rule.onNodeWithContentDescription("Page $n")

    private fun picture(name: String) {
        val dir = System.getProperty("pdfcraft.pictures") ?: System.getenv("PDFCRAFT_PICTURES") ?: return
        File(dir, "$name.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun holdingAPageAndSlidingSelectsTheRange() {
        show(6)
        assertSelected(1)
        val start = page(2).fetchSemanticsNode().boundsInRoot.center
        val far = page(5).fetchSemanticsNode().boundsInRoot.center
        val near = page(3).fetchSemanticsNode().boundsInRoot.center
        // the grid looks every frame whether to scroll while the finger is down, so time is moved by hand
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        rule.mainClock.advanceTimeBy(700)
        rule.onRoot().performTouchInput { moveTo(far) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText(title(5)).assertExists()
        rule.onRoot().performTouchInput { moveTo(near) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText(title(3)).assertExists()
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        assertSelected(3)
        picture("slide")
        // the page let go of is the one the quick choices count from
        rule.onNodeWithText("3 to end").performClick()
        assertSelected(4)
    }

    @Test fun nearTheBottomTheGridScrollsAndTheSelectionGrows() {
        show(60)
        val start = page(2).fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        rule.mainClock.advanceTimeBy(700)
        // just above the bar under the grid
        val bar = rule.onNodeWithContentDescription("Delete").fetchSemanticsNode().boundsInRoot.top
        rule.onRoot().performTouchInput { moveTo(Offset(start.x, bar - 8f)) }
        rule.mainClock.advanceTimeBy(8_000)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        assertSelected(60)
    }

    @Test fun aScrollSelectsNothing() {
        show(60)
        val from = page(5).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput {
            down(from)
            repeat(10) { moveBy(Offset(0f, -40f)) }
            up()
        }
        assertSelected(1)
    }

    @Test fun aSecondTapOnAQuickChoiceTakesItOff() {
        show(8)
        rule.onNodeWithText("Landscape").performClick()
        assertSelected(3)
        picture("quick")
        rule.onNodeWithText("Landscape").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Select pages").assertExists()
        rule.onNodeWithText("Odd").performClick()
        assertSelected(4)
        // another choice takes over at once
        rule.onNodeWithText("Landscape").performClick()
        assertSelected(3)
        // changed by hand, it is no longer that choice: a tap turns it on again
        page(1).performClick()
        assertSelected(2)
        rule.onNodeWithText("Landscape").performClick()
        assertSelected(3)
    }

    @Test fun aTypedRange() {
        show(12)
        rule.onNodeWithText("Range…").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("1-3, 6, 9-")
        rule.waitForIdle()
        rule.onNodeWithText("8 pages of 12").assertExists()
        picture("range")
        rule.onNodeWithText("Select").assertIsEnabled().performClick()
        assertSelected(8)
    }

    @Test fun exportOffersPdfsPicturesAndDocuments() {
        show(6)
        page(4).performClick()
        assertSelected(2)
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        picture("export-more")
        rule.onNodeWithText("Export as…").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Export 2 pages").assertExists()
        rule.onNodeWithText("One new PDF").assertExists()
        rule.onNodeWithText("Save").assertIsEnabled()
        // a file for each page goes to a folder
        rule.onNodeWithText("A PDF for each page").performClick()
        rule.waitForIdle()
        picture("export-pdf")
        rule.onNodeWithText("Save to folder").assertIsEnabled()
        rule.onNodeWithText("Image").performClick()
        rule.waitForIdle()
        for (name in listOf("JPEG (jpeg)", "PNG (png)", "WebP (webp)", "TIFF", "72 dpi", "600 dpi")) rule.onNodeWithText(name).assertExists()
        rule.onNodeWithText("Image quality: 85").assertExists()
        picture("export-image")
        // a PNG loses nothing, so there is no quality to choose
        rule.onNodeWithText("PNG (png)").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Image quality: 85").assertDoesNotExist()
        rule.onNodeWithText("Document").performClick()
        rule.waitForIdle()
        for (name in listOf("Word (docx)", "Excel (xlsx)", "PowerPoint (pptx)", "Markdown", "Plain text")) rule.onNodeWithText(name).assertExists()
        rule.onNodeWithText("Share").assertIsEnabled()
        picture("export-document")
    }

    @Test fun splitInHalfSaysWhatItWillDo() {
        show(6)
        rule.onNodeWithText("Select all").performClick()
        assertSelected(6)
        rule.onNodeWithContentDescription("More").performClick()
        rule.waitForIdle()
        picture("more")
        rule.onNodeWithText("Split pages in half…").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Split 3 pages into 6").assertIsEnabled()
        rule.onNodeWithText("3 selected pages are already portrait and stay as they are.").assertExists()
        picture("split")
    }
}
