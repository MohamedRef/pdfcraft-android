package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoveShadowsOptionTest {
    @Test
    fun cachedPagesAreRemadeOnlyWhenTheRecipeChanges() {
        val old = ScanLab.decode("keep=1;shadows_soft_white=0")
        assertEquals("", RemoveShadowsOption.recipe(ScanLab()))
        assertEquals("|shadows-soft-white-off", RemoveShadowsOption.recipe(old))
        assertEquals("|shadows-soft-white-off|shadows-speckles-v1", RemoveShadowsOption.recipe(old.copy(shadowsSpeckles = true)))
        assertEquals("|shadows-speckles-v1", RemoveShadowsOption.recipe(ScanLab(shadowsSpeckles = true)))
    }

    @Test
    fun onlyFullSizeOptedInRendersKeepTheActualCount() {
        val lab = ScanLab(keep = true, shadowsSpeckles = true)
        assertTrue(RemoveShadowsOption.shouldKeep(lab, false, 600, 900))
        assertFalse(RemoveShadowsOption.shouldKeep(lab.copy(keep = false), false, 600, 900))
        assertFalse(RemoveShadowsOption.shouldKeep(lab.copy(shadowsSpeckles = false), false, 600, 900))
        assertFalse(RemoveShadowsOption.shouldKeep(lab, true, 600, 900))
        assertFalse(RemoveShadowsOption.shouldKeep(lab, false, 900, 599))
        val facts = RemoveShadowsOption.facts(lab, 700, 900, 312L)
        assertEquals(312L, facts.getLong("speckles_reduced"))
        assertTrue(facts.getJSONObject("options").getBoolean("shadows_speckles"))
    }
}
