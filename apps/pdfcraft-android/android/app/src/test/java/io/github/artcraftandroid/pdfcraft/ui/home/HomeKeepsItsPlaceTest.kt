package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.RecentFile
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home while a document is open over it, and files ticked outside Home's own tab (#1247). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HomeKeepsItsPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var vm: AppViewModel

    /** Home leaves the composition while this is true, as it does behind a document. */
    private var documentOpen by mutableStateOf(false)

    private fun show(tab: HomeTab) {
        rule.setContent {
            PdfcraftTheme {
                vm = viewModel()
                val holder = rememberSaveableStateHolder()
                if (!documentOpen) holder.SaveableStateProvider("home") { HomeRoot(vm) {} }
            }
        }
        rule.waitForIdle()
        vm.recents.clear()
        for (i in 3 downTo 1) vm.recents.touch(RecentFile("content://t/r$i", "Report $i.pdf", i * 60_000L, 12, 1_000L + i, starred = i == 2))
        rule.runOnUiThread { vm.home.homeTab = tab }
        val until = System.currentTimeMillis() + 20_000
        var next = 0L
        while (vm.recentList.size != 3) {
            check(System.currentTimeMillis() < until) { "recents=${vm.recentList.size}" }
            if (System.currentTimeMillis() >= next) {
                rule.runOnUiThread { vm.refreshRecents() }
                next = System.currentTimeMillis() + 2_000
            }
            Thread.sleep(20)
            rule.waitForIdle()
        }
    }

    private fun openAndCloseADocument() {
        rule.runOnUiThread { documentOpen = true }
        rule.waitForIdle()
        rule.runOnUiThread { documentOpen = false }
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.waitUntil(20_000) {
        rule.onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun aSearchIsStillThereAfterADocument() {
        show(HomeTab.Search)
        rule.onNode(hasSetTextAction()).performTextInput("report 2")
        shown("Report 2")
        openAndCloseADocument()
        rule.onNode(hasSetTextAction()).assertTextContains("report 2")
        shown("Report 2")
    }

    @Test
    fun homeComesBackToTheListItWasOn() {
        show(HomeTab.Home)
        rule.onNodeWithText(context.getString(R.string.home_list_starred)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Report 1").assertDoesNotExist()
        openAndCloseADocument()
        rule.onNodeWithText("Report 1").assertDoesNotExist()
        rule.onNodeWithText("Report 2").assertExists()
    }

    /** The Files tab's order is there again after the app restarts (#1421). */
    @Test
    fun theFilesTabRemembersItsOrder() {
        show(HomeTab.Files)
        assertEquals("by date at first", 0, vm.home.filesSort)
        rule.onNodeWithContentDescription(context.getString(R.string.common_more_options)).performClick()
        rule.onNodeWithText(context.getString(R.string.home_sort_by_name)).performClick()
        rule.waitForIdle()
        assertEquals(1, vm.home.filesSort)
        rule.runOnUiThread {
            val restarted = AppViewModel(context as android.app.Application, androidx.lifecycle.SavedStateHandle())
            assertEquals(1, restarted.home.filesSort)
        }
    }

    @Test
    fun filesTickedInSearchHaveTheirBarAndKeepTheirOrder() {
        show(HomeTab.Search)
        rule.onNode(hasSetTextAction()).performTextInput("report")
        shown("Report 3")
        rule.onNodeWithText("Report 3").performTouchInput { longClick() }
        rule.onNodeWithText("Report 1").performClick()
        rule.onNodeWithText("Report 2").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Report 3.pdf", "Report 1.pdf", "Report 2.pdf"), vm.home.selectedFiles.values.map { it.name })
        rule.onNodeWithText(context.getString(R.string.common_share)).assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertTrue(vm.home.selectedFiles.isEmpty())
        rule.onNode(hasSetTextAction()).assertTextContains("report")
    }
}
