package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Markup's colours come from the viewer's swatches and the earlier scanner's eyedropper (#857). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MarkupColoursTest {
    @Test
    fun theViewersEighteenNamedSwatchesAreOffered() {
        val swatches = MarkupColours.swatches()
        assertEquals(18, swatches.size)
        assertEquals(18, MarkupColours.swatchNames().size)
        assertEquals(0xFF0000FF.toInt(), swatches[0])
        assertEquals(0xFF000000.toInt(), swatches.last())
    }

    /** TalkBack said "Color #F1F1F1" for the eraser's dots. */
    @Test
    @Config(qualifiers = "ar")
    fun coloursAreCalledByTheirNames() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        fun name(argb: Long) = MarkupColours.nameOf(context, argb.toInt())
        assertEquals(context.getString(io.github.artcraftandroid.pdfcraft.R.string.prefs_color_white), name(0xFFFFFFFF))
        val eraser = listOf(0xFFFFFFFF, 0xFFF7F7F7, 0xFFF1F1F1, 0xFFDCDCDC, 0xFFCCCCCC, 0xFF9C9C9C, 0xFF5A5A5A, 0xFF000000).map(::name)
        assertEquals(eraser.toString(), 8, eraser.toSet().size)
        assertEquals(eraser.toString(), emptyList<String>(), eraser.filter { '#' in it || Regex("[A-Za-z]").containsMatchIn(it) })
        assertEquals(true, "#112233" in name(0xFF112233))
    }

    @Test
    fun recentColoursAreNewestFirstWithoutRepeats() {
        val prefs = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("markup_colours_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertEquals(0, MarkupColours.recent(prefs).size)
        MarkupColours.remember(prefs, 0xFF112233.toInt())
        MarkupColours.remember(prefs, 0x00445566)
        MarkupColours.remember(prefs, 0xFF112233.toInt())
        assertArrayEquals(intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt()), MarkupColours.recent(prefs))
        for (i in 0 until 20) MarkupColours.remember(prefs, 0xFF000000.toInt() or i)
        assertEquals(MarkupColours.MAX_RECENT, MarkupColours.recent(prefs).size)
        assertEquals(0xFF000013.toInt(), MarkupColours.recent(prefs)[0])
    }

    @Test
    fun theEyedropperAveragesADisc() {
        val w = 10
        val h = 10
        val px = IntArray(w * h) { if (it % w < 5) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        assertEquals(0xFF000000.toInt(), MarkupColours.discMean(px, w, h, 2f, 5f, 1.5f))
        assertEquals(0xFFFFFFFF.toInt(), MarkupColours.discMean(px, w, h, 8f, 5f, 1.5f))
        assertNull(MarkupColours.discMean(px, w, h, Float.NaN, 5f, 1.5f))
        val hsv = MarkupColours.toHsv(0xFFFF0000.toInt())
        assertEquals(0f, hsv[0], 1e-3f)
        assertEquals(0xFFFF0000.toInt(), MarkupColours.fromHsv(hsv[0], hsv[1], hsv[2]))
    }

    @Test
    fun pickerReusesGradientsUntilTheHueOrSizeChanges() {
        val picker = MarkupColourSheet.HsvPicker(ApplicationProvider.getApplicationContext<Application>())
        val shaders = mutableListOf<Shader>()
        val canvas = object : Canvas() {
            override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
                shaders.add(requireNotNull(paint.shader))
            }
        }
        fun draw(): Pair<Shader, Shader> {
            shaders.clear()
            picker.draw(canvas)
            assertEquals(2, shaders.size)
            return shaders[0] to shaders[1]
        }

        picker.set(0xFFFF0000.toInt())
        picker.layout(0, 0, 500, 440)
        val red = draw()
        picker.set(0xFF802020.toInt())
        val darker = draw()
        assertSame(red.first, darker.first)
        assertSame(red.second, darker.second)

        picker.set(0xFF0000FF.toInt())
        val blue = draw()
        assertNotSame(red.first, blue.first)
        assertSame(red.second, blue.second)

        picker.layout(0, 0, 640, 480)
        val resized = draw()
        assertNotSame(blue.first, resized.first)
        assertNotSame(blue.second, resized.second)
    }
}
