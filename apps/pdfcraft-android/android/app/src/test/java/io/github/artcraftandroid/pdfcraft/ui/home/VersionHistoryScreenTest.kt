package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The version history with the notes the app really ships: an older release opens and links to GitHub. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class VersionHistoryScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = rule.activity.getString(id)

    private fun asset(name: String) = rule.activity.assets.open("release-notes/$name").bufferedReader().use { it.readText() }

    private fun openOlderRelease(config: String) {
        rule.setContent {
            PdfcraftTheme(ThemeChoice.Light) {
                Column(Modifier.fillMaxSize().background(pdfColors.surface).verticalScroll(rememberScrollState())) { VersionHistory("2026.12.16") }
            }
        }
        rule.waitUntilAtLeastOneExists(hasText(text(R.string.history_title)), 10_000)
        // the newest release is open with its notes from the first frame: late ones would move the rows during a tap
        val releases = parseReleaseDates(asset("dates.txt"))
        rule.onNodeWithText(updateNoteSections(asset("${releases.first().version}.md")).first().entries.first().text).assertExists()
        // the whole list, so that this release is in it however many follow
        rule.onNodeWithText(rule.activity.getString(R.string.history_show_all, releases.size)).performScrollTo().performClick()
        rule.onNodeWithText("2026.12.13 (2026120132)").performScrollTo().performClick()
        rule.waitUntilAtLeastOneExists(hasText("Two storage providers", substring = true), 10_000)
        if (System.getProperty("pdfcraft.screenshots") == "true") {
            val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "settings").apply { mkdirs() }
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(out, "version_history_$config.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.onNodeWithText(text(R.string.history_code_changes)).performScrollTo().assertIsDisplayed().performClick()
        // Settings asks before a link leaves the app
        rule.onNodeWithText(text(R.string.home_continue)).performClick()
        rule.waitForIdle()
        val started: Intent = shadowOf(rule.activity).nextStartedActivity
        assertEquals("https://github.com/MohamedRef/pdfcraft-android/compare/v2026.12.12...v2026.12.13", started.dataString)
    }

    @Test @Config(qualifiers = "en-w384dp-h1200dp-xhdpi") fun english() = openOlderRelease("en_384")
    @Test @Config(qualifiers = "ar-w384dp-h1200dp-xhdpi") fun arabic() = openOlderRelease("ar_384")
}
