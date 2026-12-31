package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.artcraftandroid.pdfcraft.core.SearchHit
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** While Replace is open only what it would change shows: the text as typed and the spellings chosen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplaceSpellingsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun hit(page: Int, at: Int, spelling: String = "") =
        SearchHit(TextRange(page.toUInt(), at.toUInt(), at.toUInt() + 6u), emptyList(), "", spelling)

    private val typed = listOf(hit(0, 0), hit(2, 5))
    private val accents = listOf(hit(0, 20, "résumé"), hit(1, 0, "Résumé"))
    private val one = hit(1, 30, "resumé")

    private fun search() = SearchState(CoroutineScope(Dispatchers.Unconfined)) { pages, _, _, _ ->
        (typed + accents + one).filter { it.range.page.toInt() in pages }.sortedWith(compareBy({ it.range.page }, { it.range.start }))
    }

    @Test fun findShowsEveryHitAndReplaceOnlyWhatItChanges() {
        val s = search()
        s.run("resume", 3, 0) {}
        assertEquals(5, s.hits.size)
        assertTrue(s.spellings.isEmpty())
        s.select(1)
        s.exact = true
        assertEquals(typed, s.hits.toList())
        // the hit on screen went: the next one that shows takes its place
        assertEquals(hit(2, 5), s.currentHit)
        assertEquals(listOf(Spelling("résumé", 2, false), Spelling("resumé", 1, false)), s.spellings)

        s.choose(s.spellings[0])
        assertEquals(listOf(typed[0], accents[0], accents[1], typed[1]), s.hits.toList())
        assertEquals(hit(2, 5), s.currentHit)
        assertTrue(s.spellings[0].chosen && !s.spellings[1].chosen)
        // searched again after a replacement, the choice stays; for another text it goes
        s.run("resume", 3, 0) {}
        assertEquals(4, s.hits.size)
        s.choose(s.spellings[0])
        assertEquals(typed, s.hits.toList())
        s.choose(s.spellings[0])
        s.run("resum", 3, 0) {}
        assertFalse(s.spellings.any { it.chosen })
        s.exact = false
        assertEquals(5, s.hits.size)
    }

    @Test fun onlyOtherSpellingsFoundIsNotNothingFound() {
        val s = SearchState(CoroutineScope(Dispatchers.Unconfined)) { _, _, _, _ -> accents.take(1) }
        s.exact = true
        s.run("resume", 1, 0) {}
        assertTrue(s.hits.isEmpty())
        assertFalse(s.foundNothing)
        s.choose(s.spellings.single())
        assertEquals(1, s.hits.size)
        assertEquals(0, s.current)
    }

    @Test fun capitalsCountOnlyWhenTheSearchMindsThem() {
        assertEquals(listOf(2), spellingsOf(accents, false, emptyList()).map { it.count })
        assertEquals(listOf(1, 1), spellingsOf(accents, true, emptyList()).map { it.count })
    }

    @Test fun theBarListsTheSpellingsToChoose() {
        var spellings by mutableStateOf(listOf(Spelling("résumé", 3, false)))
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                ReplaceBar("CV", {}, enabled = true, onThisPage = {}, onAll = {}, spellings = spellings, onSpelling = { s ->
                    spellings = spellings.map { if (it == s) it.copy(chosen = !it.chosen) else it }
                })
            }
        }
        rule.onNodeWithText("Also replace").assertExists()
        rule.onNodeWithText("résumé (3)").assertIsOff().performClick()
        rule.onNodeWithText("résumé (3)").assertIsOn()
        spellings = emptyList()
        rule.waitForIdle()
        rule.onNodeWithText("Also replace").assertDoesNotExist()
    }
}
