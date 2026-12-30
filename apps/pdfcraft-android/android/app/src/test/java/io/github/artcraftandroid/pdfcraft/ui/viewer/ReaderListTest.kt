package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reading mode's place: it holds while pages come in, follows the voice, and its type is remembered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-mdpi")
class ReaderListTest {
    @get:Rule val rule = createComposeRule()

    private fun part(text: String, y: Float, height: Float = 20f, x: Float = 40f) = ReadPart(ReadBox(x, y, x + 200f, y + height), text)

    private fun show(list: LazyListState, texts: ReaderTexts) = rule.setContent {
        ReaderList(
            list, texts, 20, Modifier.size(400.dp, 400.dp), PaddingValues(), Arrangement.spacedBy(0.dp),
            waiting = { Box(Modifier.fillParentMaxHeight().fillMaxWidth()) },
        ) { _, _ -> Box(Modifier.fillMaxWidth().height(1200.dp)) }
    }

    @Test fun goingBackToAPageThatComesInLateShowsItsEnd() {
        val late = CompletableDeferred<Unit>()
        val list = LazyListState(5, 0)
        val texts = ReaderTexts(20) { page -> if (page < 5) late.await(); listOf(part("p$page", 100f)) }
        show(list, texts)
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { list.scrollBy(-20f) } }
        rule.runOnIdle { assertEquals(4, list.firstVisibleItemIndex) }
        late.complete(Unit)
        rule.runOnIdle { }
        rule.runOnIdle {
            // 20 px of the end of the page before, as the reader had scrolled, not its middle
            assertEquals(4, list.firstVisibleItemIndex)
            assertEquals(1180, list.firstVisibleItemScrollOffset)
        }
    }

    @Test fun thePageBeforeIsReadBeforeItIsScrolledTo() {
        val list = LazyListState(5, 0)
        val asked = mutableListOf<Int>()
        val texts = ReaderTexts(20) { page -> asked += page; listOf(part("p$page", 100f)) }
        show(list, texts)
        rule.runOnIdle {
            assertEquals(5, asked.first())
            assertTrue(texts[4] != null && texts[6] != null)
            assertEquals(5, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
        }
    }

    @Test fun theVoicesParagraphIsFoundByItsPlaceOnThePage() {
        val parts = listOf(part("Title", 20f), part("First", 60f, 100f), ReadPart(ReadBox(0f, 170f, 400f, 300f)), part("Second", 310f, 60f))
        val block = listOf(40f, 60f, 240f, 80f, 40f, 80f, 240f, 160f)
        assertEquals(ReaderSpot(1, 0f, setOf(1)), readerSpot(parts, block, emptyList()))
        val word = readerSpot(parts, block, listOf(50f, 130f, 90f, 150f))!!
        assertEquals(1, word.part)
        assertEquals(.8f, word.down, .001f)
        // one block that reading mode shows as two paragraphs: both marked, followed where the word is
        val two = readerSpot(listOf(part("a", 60f, 40f), part("b", 110f, 50f)), block, listOf(50f, 130f, 90f, 150f))!!
        assertEquals(setOf(0, 1), two.marked)
        assertEquals(1, two.part)
        assertNull(readerSpot(parts, listOf(40f, 600f, 240f, 620f), emptyList()))
        assertNull(readerSpot(parts, emptyList(), emptyList()))
    }

    @Test fun theTextFollowsTheVoiceButNotAReaderWhoWentElsewhere() {
        assertNull(followBy(300f, 30f, 100f, 700f, newParagraph = true))
        assertEquals(670f, followBy(800f, 30f, 100f, 700f, newParagraph = true)!!, 0f)
        assertEquals(-180f, followBy(-50f, 30f, 100f, 700f, newParagraph = true)!!, 0f)
        assertEquals(580f, followBy(710f, 30f, 100f, 700f, newParagraph = false)!!, 0f)
        assertNull(followBy(1500f, 30f, 100f, 700f, newParagraph = false))
        assertNull(followBy(-50f, 30f, 100f, 700f, newParagraph = false))
    }

    @Test fun theTypeChosenInOneFileIsTheNextOnesToo() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("app", Context.MODE_PRIVATE)
        ReaderState().apply { restore(prefs); size = 26f; spacing = 1.85f; tracking = .4f; remember(prefs) }
        val next = ReaderState().apply { restore(prefs) }
        assertEquals(26f, next.size, 0f)
        assertEquals(1.85f, next.spacing, 0f)
        assertEquals(.4f, next.tracking, 0f)
        // a file already open keeps its own
        next.size = 14f
        next.restore(prefs)
        assertEquals(14f, next.size, 0f)
    }
}
