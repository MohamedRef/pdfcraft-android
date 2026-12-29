package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The bundled recognition models on disk (#1312). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OcrModelsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun bundled(language: String) = context.assets.open("$language.traineddata").use { it.readBytes() }

    private fun updateApp(at: Long) {
        val info = shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName)
        info.lastUpdateTime = at
    }

    @Test fun anAppUpdateBringsItsModelsAndKeepsAddedOnes() {
        updateApp(1)
        val data = File(OfflineOcr.prepareModels(context), "tessdata")
        val arabic = File(data, "ara.traineddata")
        assertArrayEquals(bundled("ara"), arabic.readBytes())

        // as an earlier version left them: another Arabic model, and one the person added
        arabic.writeText("old")
        val added = File(data, "fra.traineddata").apply { writeText("mine") }
        OfflineOcr.prepareModels(context)
        assertEquals("not copied on every run", "old", arabic.readText())

        updateApp(2)
        OfflineOcr.prepareModels(context)
        assertArrayEquals(bundled("ara"), arabic.readBytes())
        assertEquals("mine", added.readText())
        assertEquals(1, data.parentFile!!.list()!!.count { it.startsWith("bundled-") })
    }

    @Test fun theArabicModelKnowsEveryArabicDigit() {
        val text = String(bundled("ara"), Charsets.UTF_8)
        // one line of the model's alphabet per character: the character, then its properties
        for (digit in '٠'..'٩') assertEquals("$digit", true, text.contains("\n$digit 8 "))
    }
}
