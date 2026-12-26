package io.github.artcraftandroid.pdfcraft.ui.home

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.RecentFile
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive
import io.github.artcraftandroid.pdfcraft.scanner.savedScans
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.PdfcraftTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Select all and the actions under the list on Home, Search, the Scanner tab and the Library
 * (#1271). Pictures with -Ppdfcraft.screenshots=true (folder "polish").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-xhdpi")
class SelectAllScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var vm: AppViewModel

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun show(tab: HomeTab) {
        rule.setContent { PdfcraftTheme { vm = viewModel(); HomeRoot(vm) {} } }
        rule.waitForIdle()
        vm.recents.clear()
        for (i in 3 downTo 1) vm.recents.touch(RecentFile("content://t/r$i", "Report $i.pdf", i * 60_000L, 12, 1_000L + i))
        rule.runOnUiThread { vm.home.homeTab = tab }
        settled(ask = { vm.refreshRecents() }) { vm.recentList.size == 3 }
        rule.waitForIdle()
    }

    /**
     * Waits for [done], asked on the main thread, while the app's own work goes on there and off it.
     * [ask] starts a read; it is asked again only now and then, because a newer read of Recent
     * replaces the one under way: asked at every look, on a slow machine none would ever land.
     */
    private fun settled(ask: () -> Unit = {}, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        var next = 0L
        while (!rule.runOnUiThread(done)) {
            val now = System.currentTimeMillis()
            check(now < until) { "still waiting" }
            if (now >= next) {
                rule.runOnUiThread(ask)
                next = now + 2_000
            }
            rule.waitForIdle()
            Thread.sleep(50)
        }
    }

    private fun shown(text: String) = rule.waitUntil(20_000) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun capture(name: String) {
        if (System.getProperty("pdfcraft.screenshots") != "true") return
        val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "polish").apply { mkdirs() }
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun holdFirstReportThenSelectAll() {
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText("Report 1"))
        rule.onNodeWithText("Report 1").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(1, vm.home.selectedFiles.size)
        for (label in listOf(R.string.common_share, R.string.common_tool_combine, R.string.home_star, R.string.home_remove_from_recent, R.string.common_delete)) {
            // a tool of the row at the top can have the same name: the action is the last of them
            rule.onAllNodes(hasText(text(label))).let { it[it.fetchSemanticsNodes().size - 1] }.assertIsDisplayed()
        }
        rule.onNodeWithText(text(R.string.pages_select_all)).performClick()
        rule.waitForIdle()
        assertEquals(setOf("Report 1.pdf", "Report 2.pdf", "Report 3.pdf"), vm.home.selectedFiles.values.map { it.name }.toSet())
        rule.onNodeWithText("Report 1").assertIsSelected()
    }

    @Test
    fun recentFilesAreAllTickedAndTakenOffRecentTogether() {
        show(HomeTab.Home)
        holdFirstReportThenSelectAll()
        capture("select_home")
        rule.onNodeWithText(text(R.string.pages_select_none)).performClick()
        rule.waitForIdle()
        assertTrue(vm.home.selectedFiles.isEmpty())
        rule.runOnUiThread { vm.home.toggleAll(vm.home.recentRows()) }
        rule.onNodeWithText(text(R.string.home_remove_from_recent)).performClick()
        settled { vm.recentList.isEmpty() }
        assertTrue(vm.home.selectedFiles.isEmpty())
    }

    @Test
    fun theGridTicksFilesToo() {
        show(HomeTab.Home)
        rule.runOnUiThread { vm.home.gridView = true }
        rule.waitForIdle()
        holdFirstReportThenSelectAll()
        capture("select_home_grid")
    }

    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi")
    fun theActionsFitInArabic() {
        show(HomeTab.Home)
        holdFirstReportThenSelectAll()
        capture("select_home_ar")
    }

    @Test
    fun aSearchSelectsAllItFound() {
        show(HomeTab.Search)
        rule.onNode(hasSetTextAction()).performTextInput("report")
        shown("Report 3")
        rule.onNodeWithContentDescription(text(R.string.pages_select_all)).performClick()
        rule.waitForIdle()
        assertEquals(3, vm.home.selectedFiles.size)
        capture("select_search")
    }

    @Test
    fun savedScansAreAllTickedAndDeletedAfterAsking() {
        savedScans(rule.activity, "Passport", "Invoice", "Lease")
        show(HomeTab.Scanner)
        val list = rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
        rule.waitUntil(20_000) { runCatching { list.performScrollToNode(hasText("Passport")) }.isSuccess }
        rule.onNodeWithText("Passport").performTouchInput { longClick() }
        rule.waitForIdle()
        // the bar's own, a button; the list's header has one too
        rule.onNode(hasText(text(R.string.pages_select_all)) and androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button)).performClick()
        rule.onNodeWithText(text(R.string.selection_count, 3)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.selection_move_to_folder)).assertIsDisplayed()
        capture("select_scans")
        rule.onNodeWithText(text(R.string.common_delete)).performClick()
        rule.onNodeWithText(rule.activity.resources.getQuantityString(R.plurals.selection_delete_scans_title, 3, 3)).assertIsDisplayed()
        assertEquals("nothing goes before the answer", 3, ScanArchive.entries(rule.activity).size)
        rule.onAllNodes(hasText(text(R.string.common_delete))).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitUntil(20_000) { ScanArchive.entries(rule.activity).isEmpty() }
    }

    @Test
    fun libraryFilesAreAllTickedAndRemovedAfterAsking() {
        show(HomeTab.Library)
        rule.runOnUiThread { for (i in 1..3) vm.study.addToLibrary("content://t/r$i", "Report $i.pdf") }
        settled(ask = { vm.study.refreshLibrary() }) { vm.study.libraryData.items.size == 3 }
        rule.waitForIdle()
        rule.onNodeWithText("Report 2").performTouchInput { longClick() }
        rule.onNodeWithText(text(R.string.pages_select_all)).performClick()
        rule.waitForIdle()
        capture("select_library")
        rule.onNodeWithText(text(R.string.library_remove)).performClick()
        assertEquals(3, vm.study.libraryData.items.size)
        rule.onAllNodes(hasText(text(R.string.library_remove))).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        settled { vm.study.libraryData.items.isEmpty() }
    }
}
