package io.github.artcraftandroid.pdfcraft.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No two tools in the viewer's bars share an icon (#526): the tools you choose in the rows of
 * Highlight, Comment, Text, Draw, Measure and Fill & Sign, and the markups of the selection menu.
 * Squiggly was Lucide's spline, which is also Draw's connected lines. One tool shown in two places
 * (Highlight in its row and in the selection menu) keeps its icon: the same English name is the
 * same tool. Buttons that do something rather than choose a tool (Done, Undo point) are left out.
 */
class ViewerToolIconsTest {
    private val viewer = File("src/main/java/io/github/artcraftandroid/pdfcraft/ui/viewer")
    private val icon = """((?:io\.github\.artcraftandroid\.pdfcraft\.ui\.)?(?:LucideIcons|PdfIcons)\.\w+)"""

    /** The body of the top-level function [name] in [file]: from its `fun` to the next closing brace at column 0. */
    private fun body(file: String, name: String): String {
        val text = File(viewer, file).readText()
        val start = Regex("""\bfun (?:BoxScope\.)?$name\(""").find(text)?.range?.first ?: error("no $name in $file")
        val end = text.indexOf("\n}\n", start).takeIf { it > 0 } ?: text.length
        return text.substring(start, end)
    }

    private fun english(): Map<String, String> {
        val text = File("src/main/res/values/strings.xml").readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        return Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** Each tool as (icon, string key). */
    private fun tools(): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        val subTool = Regex("""SubTool\(\s*$icon,\s*stringResource\(R\.string\.(\w+)\),\s*([^,]+),""")
        for ((file, fn) in listOf(
            "ToolPickers.kt" to "MarkupSubTools", "ToolPickers.kt" to "CommentSubTools", "ToolPickers.kt" to "TextSubTools",
            "Measure.kt" to "MeasureToolbar", "FillSign.kt" to "FillSignToolbar",
        )) {
            subTool.findAll(body(file, fn)).filter { it.groupValues[3].trim() != "false" }.forEach { found += it.groupValues[1] to it.groupValues[2] }
        }
        val draw = File(viewer, "DrawToolbar.kt").readText()
        Regex("""DrawShape\(InkShapeMode\.\w+, $icon, R\.string\.(\w+)""").findAll(draw)
            .forEach { found += it.groupValues[1] to it.groupValues[2] }
        // a Draw button's label, then the icon drawn in its content, before the next button; a
        // button that opens a sheet of tools (Shapes, Guides, Pen settings) is not a tool itself
        for (chunk in draw.split("DrawToolbarButton(").drop(1)) {
            if ("ctl.picker = if (" in chunk.substringBefore(") {")) continue
            val label = Regex("""label = stringResource\(R\.string\.(\w+)\)""").find(chunk) ?: continue
            val drawn = Regex("""\bIcon\($icon,""").find(chunk) ?: continue
            found += drawn.groupValues[1] to label.groupValues[1]
        }
        body("ViewerOverlays.kt", "SelectionMenu").lines().filter { "markup(TextMarkup" in it }.forEach { line ->
            Regex("""MenuIcon\($icon, stringResource\(R\.string\.(\w+)\)""").find(line)?.let { found += it.groupValues[1] to it.groupValues[2] }
        }
        return found.map { (i, key) -> i.substringAfterLast("ui.") to key }
    }

    @Test
    fun noTwoToolsShareAnIcon() {
        val names = english()
        val tools = tools()
        // the reading found the rows (a changed call would otherwise pass by finding nothing)
        assertTrue("found ${tools.size}", tools.size >= 25)
        assertTrue(tools.any { it.second == "toolbar_squiggly" })
        assertTrue(tools.any { it.second == "measure_perimeter" })
        assertTrue(tools.any { it.second == "ink_ruler" })
        val shared = tools.groupBy({ it.first }, { names[it.second] ?: error("no English text for ${it.second}") })
            .mapValues { it.value.toSortedSet() }
            .filterValues { it.size > 1 }
        assertEquals(emptyMap<String, Set<String>>(), shared)
    }

    @Test
    fun squigglyHasItsOwnIcon() {
        val squiggly = tools().filter { it.second == "toolbar_squiggly" }.map { it.first }.toSet()
        assertEquals(setOf("PdfIcons.SquigglyUnderline"), squiggly)
    }

    /** Every tool of Tools and More tools has an icon of its own (2026-12-11). */
    @Test
    fun noTwoQuickToolsShareAnIcon() {
        val text = File(viewer, "QuickTools.kt").readText()
        val entries = Regex("""^\s{4}(\w+)\("\w+", R\.string\.\w+, R\.string\.\w+, $icon,""", RegexOption.MULTILINE)
            .findAll(text).map { it.groupValues[1] to it.groupValues[2].substringAfterLast("ui.") }.toList()
        assertTrue("found ${entries.size}", entries.size >= 30)
        val shared = entries.groupBy({ it.second }, { it.first }).filterValues { it.size > 1 }
        assertEquals(emptyMap<String, List<String>>(), shared)
        // More tools is not Organize's grid
        assertTrue("PdfIcons.MoreTools" in text)
    }

    /**
     * Features across the whole app that used to share one icon each keep an icon of their own
     * (#1089); one action (copy, duplicate) keeps one icon everywhere. Each key is read from the
     * line that sets its icon.
     */
    @Test
    fun appFeaturesDoNotShareIcons() {
        val keys = listOf(
            "common_tool_draw", "common_rename", "backup_history", "pages_rotate_left", "home_refresh", "updater_title",
            "pages_rotate_right", "library_add_to", "backdrops_title", "edit_image_arrange", "sheet_layers",
            "flatten_title", "toolbar_stamp", "settings_diagnostics_recording", "a11y_check_again",
            "study_quiz_document", "tips_title", "focus_timer", "notebook_new", "notebook_template_page",
            "properties_opens_with", "sheet_two_pages_cover", "document_keep_awake", "home_on_this_device",
            "a11y_autotag", "pages_labels", "tabs_open_another", "pages_insert_page", "viewer_insert_text",
            "form_prepare", "common_save_copy", "viewer_copy_text",
            "pages_duplicate", "pages_extract", "sheet_contents_backup", "sheet_export_as", "pages_split",
            "objects_cut_label", "tabs_snip", "measure_scale", "scanner_settings", "toolbar_stamp_choose",
        )
        val line = Regex("""((?:LucideIcons|PdfIcons)\.\w+).*?R\.string\.(\w+)""")
        val seen = mutableMapOf<String, MutableSet<String>>()
        File("src/main/java/io/github/artcraftandroid/pdfcraft/ui").walk().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEach { l ->
                line.find(l)?.let { m -> if (m.groupValues[2] in keys) seen.getOrPut(m.groupValues[1]) { mutableSetOf() } += m.groupValues[2] }
            }
        }
        assertTrue("found ${seen.values.sumOf { it.size }}", seen.values.sumOf { it.size } >= 35)
        assertEquals(emptyMap<String, Set<String>>(), seen.filterValues { it.size > 1 })
    }
}
