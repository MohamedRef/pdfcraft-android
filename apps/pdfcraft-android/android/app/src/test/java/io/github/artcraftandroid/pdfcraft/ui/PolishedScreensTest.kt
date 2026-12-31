package io.github.artcraftandroid.pdfcraft.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.Flashcard
import io.github.artcraftandroid.pdfcraft.ui.home.HomeRoot
import io.github.artcraftandroid.pdfcraft.ui.viewer.CreateIdScreen
import io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize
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
 * What every screen owes a reader who uses TalkBack, a large font, Arabic or a tablet: a choice is
 * announced with its state and as one control, a page keeps a readable width on a wide window, and a
 * row grows with the font instead of cutting its second line. Pictures with
 * -Ppdfcraft.screenshots=true (folder "polish").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PolishedScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File(System.getProperty("pdfcraft.screenshots.dir") ?: "build/screenshots", "polish")
    private lateinit var vm: AppViewModel

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private fun dp(px: Float) = px / rule.density.density

    private fun show(fontScale: Float = 1f, theme: ThemeChoice = ThemeChoice.Light, content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                PdfcraftTheme(theme) {
                    vm = viewModel()
                    Box(Modifier.fillMaxSize().background(pdfColors.surface)) { content() }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        if (System.getProperty("pdfcraft.screenshots") != "true") return
        out.mkdirs()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun aSwitchRowOfASheetIsOneControlWithItsState() {
        var on by mutableStateOf(false)
        show { Column { SheetRow(null, "Keep awake", { on = !on }, switched = on) } }
        assertEquals("one switch, not the row and its switch", 1, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        rule.onNodeWithText("Keep awake").assertIsOff().performClick()
        rule.onNodeWithText("Keep awake").assertIsOn()
    }

    @Test
    fun theChosenRowTabAndChoiceSaySo() {
        var tab by mutableStateOf(0)
        show {
            Column {
                SheetRow(null, "Continuous", {}, checked = true)
                UnderlineTab("Document", tab == 0) { tab = 0 }
                UnderlineTab("Image", tab == 1) { tab = 1 }
                ToolChoice(true, "Medium", null) {}
            }
        }
        rule.onNodeWithText("Continuous").assertIsSelected()
        rule.onNodeWithText("Medium").assertIsSelected()
        rule.onNodeWithText("Document").assertIsSelected()
        rule.onNodeWithText("Image").performClick()
        rule.onNodeWithText("Image").assertIsSelected()
    }

    /** Radio buttons, tabs, checkboxes and switches of a screen that say nothing about their state. */
    private fun silent(): List<String> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role)).fetchSemanticsNodes().filter { n ->
        val said = SemanticsProperties.Selected in n.config || SemanticsProperties.ToggleableState in n.config
        n.config.getOrNull(SemanticsProperties.Role) in listOf(Role.RadioButton, Role.Tab, Role.Checkbox, Role.Switch) && !said
    }.map { it.config.toString() }

    @Test @Config(qualifiers = "ar-w384dp-h832dp-xhdpi")
    fun homeTabsSayWhichIsOpen() {
        show { HomeRoot(vm) {} }
        assertEquals(emptyList<String>(), silent())
        capture("home_ar_384x832")
    }

    /** #1335: a phone on its side is shorter than six tabs of 64 dp, and Search was cut off with no way to it. */
    @Test @Config(qualifiers = "ar-w800dp-h360dp-land-xhdpi")
    fun everyTabIsInViewOnAPhoneOnItsSide() {
        show { HomeRoot(vm) {} }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val tabs = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()
            .filter { dp(it.size.width.toFloat()) in 79f..81f }
        assertEquals(6, tabs.size)
        for (t in tabs) {
            assertTrue("a tab is cut off", dp(t.boundsInRoot.bottom) <= dp(root.bottom) && dp(t.boundsInRoot.height) >= 48f)
        }
        capture("home_ar_800x360")
    }

    /** The full Read aloud player was taller than a phone on its side: its title and last row were out of view. */
    private fun fullPlayer(scale: Float = 1f) = show {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            io.github.artcraftandroid.pdfcraft.ui.viewer.PlayerBody("Cell Biology", null, 0.4f, 600_000, false, {}, {}, {}, {}) { androidx.compose.material3.Text("1.0x") }
        }
    }

    @Test @Config(qualifiers = "ar-w800dp-h330dp-land-xhdpi")
    fun theFullPlayerFitsAPhoneOnItsSide() {
        fullPlayer()
        for (t in listOf("Cell Biology", "1.0x")) rule.onNodeWithText(t).assertIsDisplayed()
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val last = rule.onNodeWithText("1.0x").fetchSemanticsNode().boundsInRoot
        assertTrue("$last is inside $screen", last.bottom <= screen.bottom && last.height > 0)
    }

    @Test @Config(qualifiers = "ar-w800dp-h250dp-land-xhdpi")
    fun theFullPlayerScrollsWithALargeFont() {
        fullPlayer(1.6f)
        rule.onNodeWithText("1.0x").performScrollTo().assertIsDisplayed()
    }

    /** #1335: More tools, View settings, Share and other sheets were cut at the bottom on a phone on its side. */
    @Test @Config(qualifiers = "ar-w800dp-h360dp-land-xhdpi")
    fun aTallSheetScrollsToItsLastRow() {
        show { PdfSheet(onDismiss = {}, scrolls = true) { for (i in 1..12) SheetRow(null, "Row $i", {}) } }
        rule.onNodeWithText("Row 12").performScrollTo().assertIsDisplayed()
    }

    /** #1335: tighter letters made Arabic words measure narrower than they are drawn, so رسم was split in two. */
    @Test @Config(qualifiers = "ar-w360dp-h760dp-xhdpi")
    fun anArabicToolbarNameIsNotSplit() {
        val names = listOf("رسم", "تعليق", "تظليل", "تصدير")
        show(fontScale = 1.6f) {
            Column { for (n in names) Box(Modifier.width(47.dp)) { WordWrapLabel(n, pdfColors.text, 10.5.sp, 13.sp, letterSpacing = (-0.5).sp) } }
        }
        for (n in names) {
            val laid = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.onNodeWithText(n).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laid)
            assertEquals(n, 1, laid.single().lineCount)
        }
    }

    private fun widest(vararg labels: String) = labels.maxOf { dp(rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.width) }

    private fun assertCentred(label: String) {
        val b = rule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals("$label is centred", dp(root.width) / 2, dp(b.left + b.right) / 2, 2f)
    }

    private fun files() {
        rule.runOnUiThread {
            vm.combineFiles.clear()
            for (i in 1..3) vm.combineFiles.add(PickedFile(Uri.parse("content://t/$i"), "Lecture $i.pdf", 1_500_000L))
        }
        rule.waitForIdle()
    }

    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi")
    fun aToolKeepsAReadableWidthOnATablet() {
        show { CombineScreen(vm) }
        files()
        val go = text(R.string.tools_combine_as_pdf)
        assertTrue("the button is ${widest(go)} dp wide", widest(go) <= ReadableMaxWidth.value)
        assertCentred(go)
        capture("combine_ar_1280x800")
    }

    private fun cards() = ReviewSession("d", "Anatomy.pdf").apply {
        all = listOf(Flashcard("1", "d", "Anatomy.pdf", "What carries blood from the heart?", "Arteries", 3))
        queue.addAll(all)
    }

    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi")
    fun aFlashcardKeepsAReadableWidthOnATablet() {
        val session = cards()
        show { ReviewScreen(vm, session) }
        val answer = text(R.string.cards_show_answer)
        assertTrue("the button is ${widest(answer)} dp wide", widest(answer) <= ReadableMaxWidth.value)
        assertCentred(answer)
        rule.onNodeWithText(answer).performClick()
        capture("card_ar_1280x800")
    }

    /** At the largest font a phone offers, a file's second line still fits in its row. */
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun aFileRowGrowsWithTheFont() {
        show(fontScale = 2f) { CombineScreen(vm) }
        files()
        val sizes = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("PDF • " + formatSize(1_500_000L))))).fetchSemanticsNodes()
        assertEquals(3, sizes.size)
        val names = (1..3).map { rule.onNodeWithText("Lecture $it").fetchSemanticsNode().boundsInRoot }
        for (i in 0..1) assertTrue("file ${i + 1}'s size ends at ${sizes[i].boundsInRoot.bottom}, the next name starts at ${names[i + 1].top}", sizes[i].boundsInRoot.bottom <= names[i + 1].top)
        for (s in sizes) assertTrue("the size line is whole", s.boundsInRoot.height >= s.size.height)
        capture("combine_en_360x800_font2")
    }

    // for a person to look at
    private fun shot(name: String, fontScale: Float = 1f, theme: ThemeChoice = ThemeChoice.Light, content: @Composable () -> Unit) {
        org.junit.Assume.assumeTrue(System.getProperty("pdfcraft.screenshots") == "true")
        show(fontScale, theme, content)
        capture(name)
    }

    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotCreateTablet() = shot("create_ar_1280x800") { CreateSourcesScreen(vm) }
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotBatesTablet() = shot("bates_ar_1280x800") { BatesScreen(vm) }
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotUnlockTablet() = shot("unlock_ar_1280x800") { UnlockScreen(vm) }
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotIdTablet() = shot("id_ar_1280x800") { CreateIdScreen(vm) }
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotHomeTablet() = shot("home_ar_1280x800_dark", theme = ThemeChoice.Dark) { HomeRoot(vm) {} }
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotHomeLarge() = shot("home_ar_360x800_font2", 2f) { HomeRoot(vm) {} }
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotCreateLarge() = shot("create_ar_360x800_font2", 2f) { CreateSourcesScreen(vm) }
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotUnlockDark() = shot("unlock_ar_360x800_dark_font15", 1.5f, ThemeChoice.Dark) { UnlockScreen(vm) }
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotCardLarge() {
        val session = cards()
        org.junit.Assume.assumeTrue(System.getProperty("pdfcraft.screenshots") == "true")
        show(2f) { ReviewScreen(vm, session) }
        rule.onNodeWithText(text(R.string.cards_show_answer)).performClick()
        capture("card_ar_360x800_font2")
    }
    private fun homeTab(name: String, tab: Int, fontScale: Float, theme: ThemeChoice = ThemeChoice.Light) {
        org.junit.Assume.assumeTrue(System.getProperty("pdfcraft.screenshots") == "true")
        show(fontScale, theme) { HomeRoot(vm) {} }
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(text(tab)))).performClick()
        rule.waitForIdle()
        capture(name)
    }
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotToolsLarge() = homeTab("tools_ar_360x800_font2", R.string.home_tab_tools, 2f)
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotFilesLarge() = homeTab("files_ar_360x800_font2", R.string.home_tab_files, 2f)
    @Test @Config(qualifiers = "ar-w360dp-h800dp-xhdpi") fun shotSearchLarge() = homeTab("search_ar_360x800_font2", R.string.home_tab_search, 2f, ThemeChoice.Dark)
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotToolsTablet() = homeTab("tools_ar_1280x800", R.string.home_tab_tools, 1f)
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotFilesTablet() = homeTab("files_ar_1280x800", R.string.home_tab_files, 1f)
    @Test @Config(qualifiers = "ar-w1280dp-h800dp-mdpi") fun shotScannerTablet() = homeTab("scanner_ar_1280x800", R.string.home_tab_scanner, 1f)
}
