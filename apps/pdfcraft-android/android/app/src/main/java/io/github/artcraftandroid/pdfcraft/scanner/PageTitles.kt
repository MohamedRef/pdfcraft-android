package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * A page's own title (#1043): shown on its tile in the document, and written as the saved PDF's
 * bookmark for that page, so the viewer's contents list them.
 */
internal object PageTitles {
    /** The longest title kept, in characters. */
    const val LONGEST = 80

    /** [text] on one line, spaces evened out, at most [LONGEST] characters; blank is no title. */
    @JvmStatic fun clean(text: String?): String {
        val one = text.orEmpty().replace(Regex("\\s+"), " ").trim()
        if (one.length <= LONGEST) return one
        // never cut a pair of UTF-16 halves apart
        val end = if (Character.isHighSurrogate(one[LONGEST - 1])) LONGEST - 1 else LONGEST
        return one.substring(0, end).trim()
    }

    /** [text] as a PDF text string: UTF-16BE with its byte order mark, in hex, so any script reads right. */
    @JvmStatic fun pdfString(text: String): String {
        val out = StringBuilder("<FEFF")
        for (c in text) out.append(String.format(java.util.Locale.ROOT, "%04X", c.code))
        return out.append('>').toString()
    }

    /**
     * The PDF's outline for [titles] (one per page, empty for none), numbered from [first]: the
     * outline root, then one bookmark per titled page in page order, each going to the top of its
     * page. [pageObject] gives a page's object number. Empty when no page has a title.
     */
    @JvmStatic fun outline(titles: List<String>, first: Int, pageObject: (Int) -> Int): List<String> {
        val titled = titles.indices.filter { titles[it].isNotEmpty() }
        if (titled.isEmpty()) return emptyList()
        val objects = ArrayList<String>()
        val root = first
        objects += "<< /Type /Outlines /First ${root + 1} 0 R /Last ${root + titled.size} 0 R /Count ${titled.size} >>"
        titled.forEachIndexed { k, page ->
            val id = root + 1 + k
            val links = StringBuilder()
            if (k > 0) links.append(" /Prev ${id - 1} 0 R")
            if (k < titled.size - 1) links.append(" /Next ${id + 1} 0 R")
            objects += "<< /Title ${pdfString(titles[page])} /Parent $root 0 R$links /Dest [${pageObject(page)} 0 R /XYZ null null null] >>"
        }
        return objects
    }

    /** Whether Scanner testing's "Page title" is on. */
    @JvmStatic fun offered(context: android.content.Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", android.content.Context.MODE_PRIVATE).getString("scanLab", null)).pageTitle

    /** A title set or removed, without its words. */
    @JvmStatic fun logged(characters: Int) {
        Diag.event(DiagArea.Scan, "page_title", "change" to if (characters == 0) "removed" else "set", "chars" to characters)
    }

    /** A PDF saved with bookmarks from page titles. */
    @JvmStatic fun saved(pages: Int, titled: Int) {
        if (titled > 0) Diag.event(DiagArea.Scan, "page_titles_saved", "pages" to pages, "titled" to titled)
    }
}
