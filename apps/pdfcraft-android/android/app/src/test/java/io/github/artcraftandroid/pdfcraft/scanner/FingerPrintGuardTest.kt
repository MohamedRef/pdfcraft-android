package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.core.PhotoFingerDecision
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerPrintGuardTest {
    @Test
    fun olderSettingsGetProtectionAndThePreviousRecipeIsStillAvailable() {
        val old = ScanLab.decode("keep=1;fingers=0")
        assertTrue(old.fingerPrintGuard)
        assertFalse(old.removeFingers)
        assertEquals("|finger-print-guard-v3", FingerPrintGuard.recipe(old))
        val disabled = old.copy(fingerPrintGuard = false)
        assertEquals(disabled, ScanLab.decode(disabled.encode()))
        assertFalse(disabled.json().getBoolean("finger_print_guard"))
        assertEquals("", FingerPrintGuard.recipe(disabled))
    }

    @Test
    fun skippedPrintShowsUpEvenWithoutAFilledRegion() {
        val result = PhotoFingerDecision(found = 2u, overPrint = 0u, filled = 0u, protectedRegions = 1u, ms = 17u)
        val facts = FingerPrintGuard.facts(ScanLab(keep = true), result, 800, 1000, true)
        assertTrue(facts.getJSONObject("options").getBoolean("finger_print_guard"))
        assertTrue(facts.getBoolean("pro_scan"))
        assertEquals(3, facts.getInt("finger_print_guard_version"))
        val off = FingerPrintGuard.facts(ScanLab(fingerPrintGuard = false), result, 800, 1000, false)
        assertEquals(0, off.getInt("finger_print_guard_version"))
        assertEquals(2, facts.getInt("found"))
        assertEquals(1, facts.getInt("protected_regions"))
        assertEquals(0, facts.getInt("filled"))
        assertEquals(17L, facts.getLong("ms"))
    }
}
