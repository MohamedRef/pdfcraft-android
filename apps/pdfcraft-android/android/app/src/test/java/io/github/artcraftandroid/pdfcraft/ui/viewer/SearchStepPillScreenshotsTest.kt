package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Find with its floating Previous / Next at the bottom, within thumb reach, on a tall phone and a
 * tablet, light and dark. Nothing is compared; the files are for a person to look at
 * (docs/ANDROID_SCREENSHOTS.md). Off unless Gradle gets -Ppdfcraft.screenshots=true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SearchStepPillScreenshotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("pdfcraft.screenshots") == "true")

    private val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "viewer").apply { mkdirs() }

    private fun draw(config: String, theme: ThemeChoice = ThemeChoice.Light, tablet: Boolean = false) {
        rule.setContent {
            val prefs = ToolPrefs(LocalContext.current)
            PdfcraftTheme(theme) {
                Box(Modifier.fillMaxSize().background(pdfColors.desk)) {
                    // a page under the bars, so the pill is seen over paper as in the app
                    Box(Modifier.fillMaxSize().padding(top = 64.dp, start = 16.dp, end = 16.dp, bottom = 0.dp).background(androidx.compose.ui.graphics.Color.White))
                    Box(Modifier.align(Alignment.TopCenter)) {
                        SearchBar(
                            query = "tool", onQuery = {}, canStep = true, onSubmit = {}, onClear = {}, onClose = {},
                            onPrev = {}, onNext = {}, count = "5 of 35", onShowAll = {}, stepButtons = tablet,
                        )
                    }
                    SearchStepPill(
                        visible = true, count = "5 of 35", canStep = true, top = 56.dp, bottom = 24.dp,
                        prefs = prefs, onPrev = {}, onNext = {}, onShowAll = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "search_pill_${config}_${theme.name.lowercase()}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi") fun phone() = draw("en_384x832")
    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi") fun phoneDark() = draw("en_384x832", ThemeChoice.Dark)
    @Test @Config(qualifiers = "ar-w384dp-h832dp-xhdpi") fun phoneArabic() = draw("ar_384x832")
    @Test @Config(qualifiers = "en-w800dp-h1280dp-mdpi") fun tablet() = draw("en_800x1280", tablet = true)
}
