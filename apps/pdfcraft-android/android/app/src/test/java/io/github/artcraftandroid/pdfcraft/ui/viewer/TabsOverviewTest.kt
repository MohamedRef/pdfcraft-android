package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.core.DocumentInfo
import io.github.artcraftandroid.pdfcraft.core.PageInfo
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.MessageHost
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.TabPolicy
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import io.github.artcraftandroid.pdfcraft.ui.home.HomeRoot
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
 * Every open document as a card (#669): the layer lists them all, two to a row on a phone and
 * more on a tablet, ✕ closes one document only, a tap on a card or Back takes the layer away,
 * closing the last document closes it, and the count on Home's bar opens it. The documents here
 * are tabs a restart brought back (closed to save memory), which need no engine: a card's
 * picture of an open document's page and the strip in the viewer are not drawn here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TabsOverviewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var vm: AppViewModel

    /** The cards over [under] (nothing, or Home), as the app's root lays them: [titles] are the open documents. */
    private fun show(vararg titles: String, open: Boolean = true, under: @Composable (AppViewModel) -> Unit = {}) {
        context.getSharedPreferences("app", Context.MODE_PRIVATE).edit()
            .putString("openTabs", TabPolicy.encode(titles.mapIndexed { i, t -> "content://t/doc$i" to t }))
            .commit()
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                vm = viewModel()
                Box(Modifier.fillMaxSize()) {
                    under(vm)
                    if (vm.tabs.overviewOpen) TabsOverview(vm)
                }
            }
        }
        rule.waitForIdle()
        assertEquals(titles.size, vm.tabs.tabs.size)
        if (open) {
            rule.runOnUiThread { vm.tabs.showOverview("home") }
            rule.waitForIdle()
        }
    }

    private fun cards(): List<Rect> {
        val d = rule.density.density
        return rule.onAllNodesWithTag(TAB_CARD_TAG).fetchSemanticsNodes().map { it.boundsInRoot }.map { Rect(it.left / d, it.top / d, it.right / d, it.bottom / d) }
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun onAPhoneEveryDocumentIsACardTwoToARow() {
        show("Anatomy.pdf", "Invoice.pdf", "Novel.pdf")
        rule.onNodeWithTag(TABS_OVERVIEW_TAG).assertExists()
        rule.onNodeWithText("3 open documents").assertExists()
        for (title in listOf("Anatomy.pdf", "Invoice.pdf", "Novel.pdf")) rule.onNodeWithText(title, useUnmergedTree = true).assertExists()
        val cards = cards()
        assertEquals(3, cards.size)
        assertEquals("the first two share a row", cards[0].top, cards[1].top, 0.5f)
        assertTrue("the third starts the next row: $cards", cards[2].top >= cards[0].bottom)
        assertTrue("a card is ${cards[0].width} dp wide", cards[0].width >= TabCardMinWidth.value)
        assertEquals(2, tabOverviewColumns(384))
        // from Home nothing is in front: all of them can be closed, after a question
        rule.onNodeWithText("Close all").assertExists()
    }

    @Test @Config(qualifiers = "en-w1280dp-h800dp-mdpi")
    fun onATabletMoreCardsShareARow() {
        show("One.pdf", "Two.pdf", "Three.pdf", "Four.pdf", "Five.pdf")
        val cards = cards()
        assertEquals(5, cards.size)
        assertTrue("all five on one row: $cards", cards.all { kotlin.math.abs(it.top - cards[0].top) < 0.5f })
        assertEquals(7, tabOverviewColumns(1280))
        assertEquals(4, tabOverviewColumns(800))
        assertEquals(1, tabOverviewColumns(200))
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun closingACardClosesThatDocumentOnlyAndTheLastOneClosesTheLayer() {
        show("Anatomy.pdf", "Invoice.pdf")
        rule.onNodeWithContentDescription("Close Invoice.pdf").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Anatomy.pdf"), vm.tabs.tabs.map { it.title })
        assertTrue(vm.tabs.overviewOpen)
        rule.onNodeWithText("1 open document").assertExists()
        rule.onAllNodesWithTag(TAB_CARD_TAG).assertCountEquals(1)
        rule.onNodeWithContentDescription("Close Anatomy.pdf").performClick()
        rule.waitForIdle()
        assertTrue(vm.tabs.tabs.isEmpty())
        assertFalse("nothing is left to choose", vm.tabs.overviewOpen)
        rule.onAllNodesWithTag(TABS_OVERVIEW_TAG).assertCountEquals(0)
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun backAndACardBothTakeTheLayerAway() {
        show("Anatomy.pdf", "Invoice.pdf")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertFalse(vm.tabs.overviewOpen)
        assertEquals("Back closes nothing", 2, vm.tabs.tabs.size)
        rule.runOnUiThread { vm.tabs.showOverview("strip") }
        rule.waitForIdle()
        rule.onNodeWithTag(TABS_OVERVIEW_TAG).assertExists()
        rule.onAllNodesWithTag(TAB_CARD_TAG)[1].performClick()
        rule.waitForIdle()
        assertFalse("a chosen card takes the layer away", vm.tabs.overviewOpen)
        rule.onAllNodesWithTag(TABS_OVERVIEW_TAG).assertCountEquals(0)
    }

    /** Nothing closes until the person says so (#636), and the button says what it will do. */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun closeAllAsksFirst() {
        show("Anatomy.pdf", "Invoice.pdf", "Novel.pdf")
        rule.onNodeWithText("Close all").performClick()
        rule.waitForIdle()
        assertEquals("nothing closed by the tap", 3, vm.tabs.tabs.size)
        rule.onNodeWithText("Close 3 open documents?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals("Cancel keeps them open", 3, vm.tabs.tabs.size)
        assertTrue(vm.tabs.overviewOpen)
    }

    private fun names() = vm.tabs.tabs.map { it.title }

    /** A tab closed by mistake comes back where it was, from the message's button (#1421). */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun reopenBringsTheTabBackWhereItWas() {
        show("Anatomy.pdf", "Invoice.pdf", "Novel.pdf") { MessageHost(it) }
        rule.onNodeWithContentDescription("Close Invoice.pdf").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Anatomy.pdf", "Novel.pdf"), names())
        assertTrue("its access and copy are kept meanwhile", "content://t/doc1" in vm.tabs.sourcesToKeep())
        rule.runOnUiThread { vm.tabs.closeOverview() }
        rule.onNodeWithText("Closed Invoice.pdf").assertExists()
        rule.onNodeWithText("Reopen").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Anatomy.pdf", "Invoice.pdf", "Novel.pdf"), names())
        assertEquals("kept for the next start", names(), TabPolicy.decode(vm.settings.appPrefs.getString("openTabs", null)).map { it.second })
        rule.onNodeWithText("Reopen").assertDoesNotExist()
        assertNull("what is being read stays in front", vm.document)
    }

    /** An object of a class whose constructor needs the native library: only passed along here. */
    private inline fun <reified T> hollow(): T {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, T::class.java) as T
    }

    private fun document(uri: String?) = OpenDocument(
        1uL,
        DocumentInfo(
            id = 1uL, name = "Invoice.pdf", path = null, pages = listOf(PageInfo(600f, 800f, "1", 0u)), title = null, author = null, subject = null,
            keywords = null, creator = null, producer = null, pdfVersion = "1.7", fileSize = 1uL, encrypted = false, tagged = false,
            readOnlyReason = null, preparing = false, allowsPrinting = true, allowsCopying = true, allowsAnnotation = true,
            allowsFormFilling = true, allowsAssembly = true, dirty = false, undo = null, redo = null, undoWording = null, undoValue = null,
            redoWording = null, redoValue = null, fields = 0u, hasOutline = false, attachments = 0u, layers = 0u, signed = false,
            commentsHidden = false, generation = 1uL,
        ),
        uri?.let(android.net.Uri::parse), File("book.pdf"), hollow<PageImages>(), null, hollow<Engine>(), CoroutineScope(Dispatchers.Unconfined),
    )

    /** The document in front, once saved and closed, gets its tab back in its place too (#1421). */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun theDocumentInFrontComesBackToItsPlace() {
        show("Anatomy.pdf", "Invoice.pdf", "Novel.pdf", open = false)
        rule.runOnUiThread {
            val doc = document("content://t/doc1")
            vm.tabs.opened(doc, "Invoice.pdf")
            val next = vm.tabs.closed(doc, reopen = true)
            assertEquals("Novel.pdf", next?.title)
            vm.tabs.offerReopen()
            assertEquals("Closed Invoice.pdf", vm.message?.text)
            // the next tab, or Home, comes to the front under the message
            vm.messageBoard.frontChanged(null)
            assertTrue(vm.messageBoard.press())
            assertEquals(listOf("Anatomy.pdf", "Invoice.pdf", "Novel.pdf"), names())
            assertTrue("its closed document is let go", vm.tabs.tabs[1].parked)
        }
    }

    /** Opened again some other way, or never a file: there is nothing to reopen (#1421). */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun noReopenForADocumentThatIsOpenOrHasNoFile() {
        show("Anatomy.pdf", "Invoice.pdf", open = false)
        rule.runOnUiThread {
            vm.tabs.close(vm.tabs.tabs[1])
            assertEquals("Closed Invoice.pdf", vm.message?.text)
            vm.tabs.opened(document("content://t/doc1"), "Invoice.pdf")
            assertNull("opened from Recent meanwhile", vm.message)
            val made = document(null)
            vm.tabs.opened(made, "New.pdf")
            vm.tabs.closed(made, reopen = true)
            vm.tabs.offerReopen()
            assertNull(vm.message)
        }
    }

    /** Close all asked first, so nothing offers the documents back one by one (#1421). */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun closeAllOffersNoReopen() {
        show("Anatomy.pdf", "Invoice.pdf", open = false)
        rule.runOnUiThread { vm.tabs.closeAll() }
        rule.waitForIdle()
        assertTrue(vm.tabs.tabs.isEmpty())
        assertNull(vm.message)
    }

    /** Reopen goes when it would open a file that is gone, or has another name now (#1421). */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun reopenGoesWithItsFile() {
        show("Anatomy.pdf", "Invoice.pdf", "Novel.pdf", open = false)
        rule.runOnUiThread { vm.tabs.close(vm.tabs.tabs[1]) }
        rule.waitForIdle()
        assertEquals("Closed Invoice.pdf", vm.message?.text)
        rule.runOnUiThread { vm.tabs.renamed("content://t/doc0", "content://t/other", "Other.pdf") }
        assertEquals("another file's rename leaves it", "Closed Invoice.pdf", vm.message?.text)
        rule.runOnUiThread { vm.tabs.renamed("content://t/doc1", "content://t/new", "New.pdf") }
        assertNull(vm.message)
        assertFalse("content://t/doc1" in vm.tabs.sourcesToKeep())
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun theCountOnHomesBarShowsTheCards() {
        show("Anatomy.pdf", "Invoice.pdf", open = false) { HomeRoot(it) {} }
        rule.onAllNodesWithTag(TABS_OVERVIEW_TAG).assertCountEquals(0)
        rule.onNodeWithText("2 open documents").performClick()
        rule.waitForIdle()
        assertTrue(vm.tabs.overviewOpen)
        rule.onNodeWithTag(TABS_OVERVIEW_TAG).assertExists()
        rule.onAllNodesWithTag(TAB_CARD_TAG).assertCountEquals(2)
    }

    /** The strip's button: a 40 dp target named for TalkBack, with the number on it. */
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun theCountButtonIsATargetWithAName() {
        var taps = 0
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) { TabCountButton(3, "Show all open documents", Modifier.testTag(TAB_COUNT_TAG), size = 40.dp) { taps++ } }
        }
        rule.waitForIdle()
        val d = rule.density.density
        val bounds = rule.onNodeWithContentDescription("Show all open documents").fetchSemanticsNode().boundsInRoot
        assertEquals(40f, bounds.width / d, 0.5f)
        assertEquals(40f, bounds.height / d, 0.5f)
        rule.onNodeWithText("3", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(TAB_COUNT_TAG).performClick()
        rule.waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun theCountButtonSaysHowManyAndStaysInItsFrame() {
        assertEquals("2", tabCountText(2))
        assertEquals("12", tabCountText(12))
        assertEquals("99", tabCountText(99))
        assertEquals("99+", tabCountText(100))
        assertEquals("0", tabCountText(-3))
    }
}
