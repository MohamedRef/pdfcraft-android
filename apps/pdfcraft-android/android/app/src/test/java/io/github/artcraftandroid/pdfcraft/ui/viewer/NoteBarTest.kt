package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A note's words are kept when its bar is left without the send arrow. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoteBarTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val posted = mutableListOf<String>()
    private var cancelled = 0

    private fun show(typed: String) {
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) { InlineNoteBar("Note", onDismiss = { cancelled++ }, onPost = { posted += it }, onVoice = null) }
        }
        if (typed.isNotEmpty()) rule.onNode(hasSetTextAction()).performTextInput(typed)
        rule.waitForIdle()
    }

    private fun outside() { rule.onRoot().performTouchInput { down(Offset(20f, 20f)); up() }; rule.waitForIdle() }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }

    @Test fun aTouchOutsidePostsWhatIsTyped() { show("words"); outside(); assertEquals(listOf("words") to 0, posted to cancelled) }
    @Test fun backPostsWhatIsTyped() { show("words"); back(); assertEquals(listOf("words") to 0, posted to cancelled) }
    @Test fun anEmptyNoteIsCancelled() { show(" "); outside(); assertEquals(emptyList<String>() to 1, posted to cancelled) }
}
