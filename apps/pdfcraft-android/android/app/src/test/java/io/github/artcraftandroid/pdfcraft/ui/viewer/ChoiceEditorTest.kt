package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.WidgetInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Choosing in a form's combo boxes and lists (#1276). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChoiceEditorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var picked: Any? = null

    private fun show(kind: String, value: String?, values: List<String> = emptyList(), editable: Boolean = false, several: Boolean = false) {
        val w = WidgetInfo(
            field = "f", kind = kind, page = 0u, rect = listOf(0f, 0f, 1f, 1f), export = null, on = false, value = value, values = values,
            options = listOf("eg", "Egypt", "sa", "Saudi Arabia", "ae", ""), readOnly = false, multiline = false, password = false,
            maxLength = null, editable = editable, multiSelect = several,
        )
        rule.setContent { ChoiceEditor(w, onDismiss = {}) { picked = it } }
    }

    private fun done() = rule.onNodeWithText(rule.activity.getString(R.string.common_done)).performClick()

    @Test fun oneChoiceIsMadeWithATap() {
        show("combo", "eg")
        rule.onNodeWithText("Egypt").assertIsSelected()
        rule.onNodeWithText("ae").performClick()
        rule.runOnIdle { assertEquals("ae", picked) }
    }

    @Test fun aListOfSeveralKeepsThemAllInItsOrder() {
        show("list", "sa", values = listOf("sa"), several = true)
        rule.onNodeWithText("Saudi Arabia").assertIsOn()
        rule.onNodeWithText("Egypt").performClick()
        done()
        rule.runOnIdle { assertEquals(listOf("eg", "sa"), picked) }
    }

    @Test fun anEditableBoxTakesTypedWords() {
        show("combo", "sa", editable = true)
        rule.onNode(hasSetTextAction()).performTextReplacement("Morocco")
        done()
        rule.runOnIdle { assertEquals("Morocco", picked) }
        rule.onNode(hasSetTextAction()).performTextReplacement("Egypt")
        done()
        rule.runOnIdle { assertEquals("an option typed by its name", "eg", picked) }
    }
}
