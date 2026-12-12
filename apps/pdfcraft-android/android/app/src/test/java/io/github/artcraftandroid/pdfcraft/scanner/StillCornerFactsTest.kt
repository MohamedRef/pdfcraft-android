package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillCornerFactsTest {
    @Test
    fun keptFactsDistinguishThePreferenceFromUseOnImportedPhotos() {
        val lab = ScanLab(smallSheets = true)
        fun page(settings: ScanLab, imported: Boolean) =
            StillCornerFacts.facts(settings, null, false, false, false, 1, "none", imported)
        val camera = page(lab, false)
        assertTrue(camera.getJSONObject("options").getBoolean("small_sheets"))
        assertFalse(camera.getBoolean("small_sheets"))
        assertTrue(page(lab, true).getBoolean("small_sheets"))
        assertFalse(page(lab.copy(fitStillEdges = false), true).getBoolean("small_sheets"))
        assertFalse(page(lab.copy(secondFinder = false), true).getBoolean("small_sheets"))
    }

    @Test
    fun theKeptPageDistinguishesTheSettingFromTheDecision() {
        val corners = floatArrayOf(.2f, .1f, .8f, .1f, .8f, .9f, .2f, .9f)
        val facts = StillCornerFacts.facts(ScanLab(), corners, second = true, fitted = true, recovered = true, extraViews = 3, chosenView = "left")
        assertEquals(3, facts.getInt("extra_views"))
        assertEquals("left", facts.getString("chosen_view"))
        assertTrue(facts.getBoolean("edges_fitted"))
        assertTrue(facts.getBoolean("second_finder"))
        assertTrue(facts.getBoolean("inner_sheet"))
        assertEquals(8, facts.getJSONArray("corners").length())
        val missed = StillCornerFacts.facts(ScanLab(), null, second = true, fitted = true, recovered = true, extraViews = 3, chosenView = "left")
        assertTrue(missed.getJSONObject("options").getBoolean("fit_still_edges"))
        assertEquals(3, missed.getInt("extra_views"))
        assertEquals("none", missed.getString("chosen_view"))
        assertFalse(missed.getBoolean("found"))
        assertFalse(missed.getBoolean("inner_sheet"))
        assertFalse(missed.getBoolean("edges_fitted"))
        assertFalse(missed.getBoolean("second_finder"))
        assertEquals(0, missed.getJSONArray("corners").length())
    }
}
