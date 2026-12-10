package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * The page editor's tools in three tabs (#1043): Images (the filters and the picture's own tools),
 * Markup (what is drawn on the page) and Page (the page as a page of the document).
 */
internal object EditorTabs {
    const val IMAGES = 0
    const val MARKUP = 1
    const val PAGE = 2
    /** The tabs' captions, in order (localized through ScanCaption). */
    @JvmField val NAMES = arrayOf("Images", "Markup", "Page")

    const val RETAKE = "retake"
    const val ROTATE = "rotate"
    const val CROP = "crop"
    const val EXTRACT_TEXT = "extract_text"
    const val SIGN = "sign"
    const val MARKUP_PEN = "markup"
    const val PAGE_TITLE = "page_title"
    const val EDIT_TEXT = "edit_text"

    /** The tools [tab] shows, in order; with the tabs switched off, every tool in one row as before. */
    @JvmStatic fun tools(tab: Int, tabs: Boolean, pageTitle: Boolean): List<String> = tools(tab, tabs, pageTitle, false)

    /** As above, with Edit Text (#1043) after Extract Text when [editText]. */
    @JvmStatic fun tools(tab: Int, tabs: Boolean, pageTitle: Boolean, editText: Boolean): List<String> {
        val text = if (editText) listOf(EXTRACT_TEXT, EDIT_TEXT) else listOf(EXTRACT_TEXT)
        val all = listOf(RETAKE, ROTATE, CROP) + text + listOf(SIGN, MARKUP_PEN) + if (pageTitle) listOf(PAGE_TITLE) else emptyList()
        if (!tabs) return all
        return when (tab) {
            MARKUP -> listOf(SIGN, MARKUP_PEN)
            PAGE -> listOf(ROTATE) + if (pageTitle) listOf(PAGE_TITLE) else emptyList()
            else -> listOf(RETAKE, CROP) + text
        }
    }

    /** Whether [tab] shows the filter strip: Images only, or always with the tabs off. */
    @JvmStatic fun showsFilters(tab: Int, tabs: Boolean): Boolean = !tabs || tab == IMAGES

    /** Whether Scanner testing's "Editor: tools in tabs" is on. */
    @JvmStatic fun offered(context: android.content.Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", android.content.Context.MODE_PRIVATE).getString("scanLab", null)).editorTabs

    /** A tab chosen. */
    @JvmStatic fun chosen(tab: Int) {
        Diag.event(DiagArea.Scan, "editor_tab", "tab" to NAMES.getOrElse(tab) { "?" }.lowercase())
    }
}
