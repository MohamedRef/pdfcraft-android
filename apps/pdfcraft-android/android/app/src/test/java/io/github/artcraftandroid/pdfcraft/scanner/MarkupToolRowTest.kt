package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Markup's tools are named icons, and only the tool chosen last is shown as on (#855). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MarkupToolRowTest {
    @Test
    fun choosingAToolTurnsTheOthersOffAndActionsStayPlain() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val line = LinearLayout(context)
        val row = PageInk.ToolRow(context, line)
        var chosen = ""
        val pen = row.tool("pen-line", 0xff202020.toInt(), "Pen") { chosen = "pen" }
        row.tool("eraser", 0, "Whiteout") { chosen = "whiteout" }
        var settings = 0
        row.action("sliders-horizontal", "Erase settings") { settings++ }
        row.select(pen)
        val buttons = (0 until line.childCount).map { line.getChildAt(it) as ImageButton }
        assertEquals(listOf("Pen", "Whiteout", "Erase settings"), buttons.map { it.contentDescription.toString() })
        assertEquals(listOf("Pen", "Whiteout", "Erase settings"), buttons.map { it.tooltipText.toString() })
        assertTrue(buttons[0].isSelected)
        assertNotNull(buttons[0].background)

        buttons[1].performClick()
        assertEquals("whiteout", chosen)
        assertFalse(buttons[0].isSelected)
        assertNull(buttons[0].background)
        assertTrue(buttons[1].isSelected)

        buttons[2].performClick()
        assertEquals(1, settings)
        assertTrue("an action leaves the tool on", buttons[1].isSelected)
        assertFalse(buttons[2].isSelected)
    }
}
