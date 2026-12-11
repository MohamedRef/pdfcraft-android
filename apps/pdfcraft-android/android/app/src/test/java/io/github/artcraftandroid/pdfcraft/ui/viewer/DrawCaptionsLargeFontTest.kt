package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1100: with the phone's font at 150%, every caption of the Draw bar on a 384 dp phone is whole,
 * on one line, and all of them show at one size, no larger than 10 sp at 115%.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DrawCaptionsLargeFontTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun captions(): List<TextLayoutResult> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().map { node ->
                val found = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
                found.single()
            }

    private fun check() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = ToolPrefs(context)
        prefs.useFavourites(3)
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Box(Modifier.requiredWidth(384.dp)) { DrawToolbarBar(ViewerController(), prefs, onMarkup = {}) }
            }
        }
        rule.waitForIdle()
        val texts = captions()
        assertTrue("no captions", texts.size > 8)
        for (t in texts) {
            val what = "\"${t.layoutInput.text}\""
            assertEquals("$what: lines", 1, t.lineCount)
            assertFalse("$what is cut", t.isLineEllipsized(0))
        }
        val sizes = texts.map { it.layoutInput.style.fontSize.value }.toSet()
        assertEquals("captions at one size: $sizes", 1, sizes.size)
        // on screen, no larger than 10 sp at the 115% cap
        val onScreen = sizes.single() * 1.5f
        assertTrue("caption grows past the cap: $onScreen", onScreen <= 10f * DrawCaptionMaxFontScale + 0.01f)
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi", fontScale = 1.5f) fun englishAt150() = check()

    @Test @Config(qualifiers = "ar-w384dp-h832dp-xhdpi", fontScale = 1.5f) fun arabicAt150() = check()
}
