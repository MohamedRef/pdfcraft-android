package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opening Adjust marks the chosen channel's symbol, whatever view draws it (#1039). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AdjustSymbolTest {
    private val teal = 0xff19bc9c.toInt()

    @Test
    fun contrastGlyphIsALineIconSoTheMarkMustNotCastToText() {
        // The Contrast glyph is drawn as a line icon (an ImageView), which crashed the old cast.
        assertNotNull(LineIcon.forGlyph("◐"))
        val context = ApplicationProvider.getApplicationContext<Application>()
        val icon = ImageView(context)
        icon.setImageDrawable(LineIcon(LineIcon.forGlyph("◐"), 0xfff4f4f4.toInt()))
        assertNull(icon.colorFilter)
        EditorSurface.tintSymbol(icon, teal)
        assertNotNull(icon.colorFilter)
    }

    @Test
    fun textGlyphsTakeTheAccentColour() {
        // Brightness and Details are line icons now (#1089); a text glyph still takes the accent.
        assertNotNull(LineIcon.forGlyph("☀"))
        assertNotNull(LineIcon.forGlyph("◇"))
        val context = ApplicationProvider.getApplicationContext<Application>()
        val glyph = TextView(context)
        EditorSurface.tintSymbol(glyph, teal)
        assertEquals(teal, glyph.currentTextColor)
    }

    @Test
    fun otherViewsAreLeftAlone() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        EditorSurface.tintSymbol(android.view.View(context), teal)
        EditorSurface.tintSymbol(null, teal)
    }
}
