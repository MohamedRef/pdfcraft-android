package io.github.artcraftandroid.pdfcraft.scanner

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scanner follows Preferences ▸ Theme, and with System the phone's dark mode (#844). */
class ScanThemeTest {
    private val night = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES
    private val day = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO

    @Test
    fun systemFollowsThePhonesDarkMode() {
        assertTrue(ScanTheme.dark("System", night))
        assertFalse(ScanTheme.dark("System", day))
    }

    @Test
    fun anExplicitChoiceWinsOverThePhone() {
        assertTrue(ScanTheme.dark("Dark", day))
        assertFalse(ScanTheme.dark("Light", night))
        assertEquals(ScanTheme.dark("System", night), ScanTheme.dark("anything else", night))
    }
}
