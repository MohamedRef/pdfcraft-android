package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import io.github.artcraftandroid.pdfcraft.ui.ThemeChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings > Backup: choosing the folder is a button in both states. Pictures only with -Ppdfcraft.screenshots=true. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BackupPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun choosing(label: Int, picture: String, folder: String? = null, theme: ThemeChoice = ThemeChoice.Dark): AppViewModel {
        rule.activity.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("backupTree", folder).commit()
        lateinit var vm: AppViewModel
        rule.setContent {
            PdfcraftTheme(theme) {
                vm = viewModel()
                vm.home.openSettings(SettingsPage.Backup, show = false)
                SettingsScreen(vm)
            }
        }
        rule.waitForIdle()
        if (System.getProperty("pdfcraft.screenshots") == "true") {
            val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "backup").apply { mkdirs() }
            File(out, "$picture.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.onNodeWithText(rule.activity.getString(label)).assert(isButton).assertHeightIsAtLeast(48.dp).performClick()
        assertTrue("the folder picker is asked for", vm.backups.backupFolderRequests.tryReceive().isSuccess)
        return vm
    }

    private val tree = "content://com.android.externalstorage.documents/tree/primary%3APdfCraft%20backups"

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun noFolderYet() { choosing(R.string.backup_choose_folder, "off_en") }

    @Test @Config(qualifiers = "ar-w384dp-h832dp-xhdpi")
    fun noFolderYetInArabic() { choosing(R.string.backup_choose_folder, "off_ar", theme = ThemeChoice.Light) }

    @Test @Config(qualifiers = "en-w384dp-h832dp-xhdpi")
    fun folderChosen() {
        val vm = choosing(R.string.scan_sync_change_folder, "on_en", tree)
        // two versions are the fewest offered
        rule.onNodeWithText("2").performClick()
        assertEquals(2, vm.backups.backupKeep)
        rule.onNodeWithText("1").assertDoesNotExist()
        rule.onNodeWithText("50").assertDoesNotExist()
        // deleting asks first
        rule.onNodeWithText(rule.activity.getString(R.string.backup_delete_all)).performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.backup_delete_all_confirm)).assertExists()
    }

    @Test @Config(qualifiers = "ar-w360dp-h640dp-xhdpi")
    fun folderChosenInArabic() { choosing(R.string.scan_sync_change_folder, "on_ar", tree) }
}
