package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.a11yRuleDescription
import io.github.artcraftandroid.pdfcraft.ui.viewer.a11yRuleTitle
import io.github.artcraftandroid.pdfcraft.ui.viewer.spaceCategoryTitle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every name the engine gives in English has one in the app's own text (#1334), also after an engine update. */
class EngineNamesTest {
    private fun crate(path: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "crates/$path") }.first { it.isFile }.readText()

    @Test
    fun everyAccessibilityRuleIsNamed() {
        val ids = Regex(""""([a-z-]+)",\s*C::""").findAll(crate("a11y/src/lib.rs")).map { it.groupValues[1] }.toSet()
        assertEquals(32, ids.size)
        assertEquals(emptyList<String>(), ids.filter { a11yRuleTitle(it) == null })
        assertEquals(emptyList<String>(), ids.filter { a11yRuleDescription(it) == null })
    }

    @Test
    fun everyUseOfSpaceIsNamed() {
        val names = Regex("""SpaceCategory::\w+ => "([^"]+)"""").findAll(crate("optimize/src/audit.rs")).map { it.groupValues[1] }.toList()
        assertTrue(names.size >= 16)
        assertEquals(emptyList<String>(), names.filter { spaceCategoryTitle(it) == null })
    }
}
