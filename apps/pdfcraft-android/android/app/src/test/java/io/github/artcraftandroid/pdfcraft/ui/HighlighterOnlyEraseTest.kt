package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import io.github.artcraftandroid.pdfcraft.ui.viewer.erasableInk
import io.github.artcraftandroid.pdfcraft.ui.viewer.erasableMarkups
import org.junit.Assert.assertEquals
import org.junit.Test

/** #891: the "Erase only highlighter" eraser takes the highlighter's ink and text highlights, nothing else. */
class HighlighterOnlyEraseTest {
    private var next = 0
    private fun comment(subtype: String, highlight: Boolean = false, locked: Boolean = false) = CommentInfo(
        page = 0u, index = (next++).toUInt(), subtype = subtype, kind = subtype, author = null, contents = null,
        modified = null, rect = listOf(0f, 0f, 10f, 10f), color = null, name = "c$next", replyTo = null, state = null,
        locked = locked, fillSign = false, opacity = 1f, width = null, hidden = false, points = emptyList(),
        lines = emptyList(), highlight = highlight,
    )

    private val page = listOf(
        comment("Ink"), comment("Ink", highlight = true), comment("Ink", highlight = true, locked = true),
        comment("Highlight"), comment("Underline"), comment("StrikeOut"),
    )

    @Test fun everyInkIsErasableByDefault() {
        assertEquals(listOf(0, 1), erasableInk(page, 0))
        assertEquals(listOf(3, 4, 5), erasableMarkups(page, 0).map { it.index })
    }

    @Test fun onlyTheHighlightersInkAndTextHighlightsWhenAsked() {
        assertEquals(listOf(1), erasableInk(page, 0, onlyHighlights = true))
        assertEquals(listOf(3), erasableMarkups(page, 0, onlyHighlights = true).map { it.index })
    }
}
