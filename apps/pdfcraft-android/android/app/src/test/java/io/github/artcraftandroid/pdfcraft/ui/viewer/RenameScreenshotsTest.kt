package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.PdfField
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
 * Renaming the open file and editing its properties in place (#912), for review: the ⋮ sheet's
 * heading as a field, File details' Full filename and Title as fields, the properties' fields
 * with a value and empty, and what a file that can't be renamed says. Phone and tablet widths,
 * English and Arabic. Off unless Gradle gets -Ppdfcraft.screenshots=true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RenameScreenshotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getProperty("pdfcraft.screenshots") == "true")

    private val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "rename-912").apply { mkdirs() }

    @Composable
    private fun Caption(text: String) =
        Text(text, color = pdfColors.accent, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))

    @Composable
    private fun Label(text: String) =
        Text(text, color = pdfColors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 18.dp, bottom = 4.dp))

    private fun draw(config: String, theme: ThemeChoice = ThemeChoice.Dark) {
        rule.setContent {
            PdfcraftTheme(theme) {
                Column(Modifier.fillMaxWidth().background(pdfColors.surface).padding(bottom = 12.dp)) {
                    Caption("⋮ sheet: the name after a tap")
                    RenameField("1000601301", {}, ok = false, onSave = {}, onCancel = {}, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp))
                    Caption("File details: Full filename, a new name typed")
                    Label(stringResource(R.string.file_details_name))
                    RenameField("Turing coding challenge", {}, ok = true, onSave = {}, onCancel = {}, modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 7.dp))
                    Caption("Edit properties: a value, and one the file doesn't have")
                    Label(stringResource(R.string.file_details_pdf_title))
                    PdfField("Turing deck", {}, stringResource(R.string.properties_not_set), modifier = Modifier.padding(horizontal = 18.dp))
                    Label(stringResource(R.string.file_details_author))
                    PdfField("", {}, stringResource(R.string.properties_not_set), modifier = Modifier.padding(horizontal = 18.dp))
                    Caption("A chat app's file")
                    Text(stringResource(R.string.rename_open_only_in_app), color = pdfColors.text, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 18.dp))
                    Caption("The note under the rename box")
                    Text(stringResource(R.string.rename_open_reopens), color = pdfColors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 18.dp))
                }
            }
        }
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "rename_${config}_${theme.name.lowercase()}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi") fun phoneEnglishDark() = draw("en_phone")
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi") fun phoneEnglishLight() = draw("en_phone", ThemeChoice.Light)
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun phoneArabicDark() = draw("ar_phone")
    @Test @Config(qualifiers = "en-w800dp-h1280dp-xhdpi") fun tabletEnglishDark() = draw("en_tablet")
}
