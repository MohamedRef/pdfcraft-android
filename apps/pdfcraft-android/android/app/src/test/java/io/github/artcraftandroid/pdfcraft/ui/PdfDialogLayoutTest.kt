package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A dialog's two buttons on a narrow phone: the read-only dialog showed "Sa" for "Save a copy" on a 720 px wide one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class PdfDialogLayoutTest {
    @get:Rule val rule = createComposeRule()

    private fun show(dismiss: String, confirm: String) {
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) { PdfDialog(onDismiss = {}, title = "File is read-only", confirm = confirm, dismiss = dismiss) }
        }
        rule.waitForIdle()
    }

    private fun layout(label: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun top(label: String) = rule.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot().top

    @Test fun longLabelsAreShownWhole() {
        show("Keep editing", "Save a copy")
        for (label in listOf("Keep editing", "Save a copy")) {
            assertEquals(label, 1, layout(label).lineCount)
            // the pill gives the label at least the width its text needs
            assertTrue(label, layout(label).size.width >= layout(label).multiParagraph.maxIntrinsicWidth)
        }
        assertTrue("the second button goes under the first", top("Save a copy") > top("Keep editing"))
    }

    @Test fun shortLabelsStaySideBySide() {
        show("No", "OK")
        assertEquals(top("No"), top("OK"))
    }
}
