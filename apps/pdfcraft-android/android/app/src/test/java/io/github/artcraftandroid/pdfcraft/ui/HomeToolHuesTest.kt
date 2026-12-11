package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool
import io.github.artcraftandroid.pdfcraft.ui.viewer.ToolHues
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every tile of Home's tool row, Open file (Crop's blue) included, has its own colour (owner, 2026-12-11). */
class HomeToolHuesTest {
    @Test
    fun homeTilesDoNotShareAColour() {
        val hues = QuickTool.HOME_START.map { it.name to it.hue } + ("OpenFile" to ToolHues.crop)
        val shared = hues.groupBy({ it.second }, { it.first }).values.filter { it.size > 1 }
        assertEquals("tiles sharing a colour: $shared", emptyList<List<String>>(), shared)
    }
}
