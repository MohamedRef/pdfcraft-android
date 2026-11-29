package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.artcraftandroid.pdfcraft.ui.viewer.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PencilHandoffTest {
    @Test fun pictureAndDirectDraftUseSameGrainAtSameViewport() {
        val strokes = (0..2).map { row ->
            val d = PenDynamics(PenDials.default(InkStyle.Pencil), PressureSource.Pen, PressureRange(), 4f, dpPerPt = 1f)
            val a = InkAppearance(0xff000000.toInt(), 1f, 4f, null, InkStyle.Pencil)
            InkStroke(0, a, varies = true, dynamics = d, stylus = true).apply {
                for (t in 0L..200L step 4) add(Offset(30f + t * .5f, 40f + row * 25f + 3f * kotlin.math.sin(t * .03f)), t, .45f + .2f * kotlin.math.sin(t * .02f))
                catchUp(); d.finish(points, scales); widthVersion++
            }
        }
        val view = InkPictureView(256, 256, 1f, 0f, 0f, "fixture", false)
        fun androidx.compose.ui.graphics.drawscope.DrawScope.paint(s: InkStroke) {
            drawInkStroke(s.paths.runs(s), Color.Black, 1f, false, Offset.Zero, 1f, Rect(0f, 0f, 256f, 256f), 256f)
        }
        val direct = ImageBitmap(256, 256)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(direct), Size(256f, 256f)) { strokes.forEach { paint(it) } }
        val picture = InkDraftPicture()
        picture.update(view, strokes, Density(1f)) { paint(it) }
        assertEquals(0..2, picture.covers(view, strokes))
        val a = IntArray(65536); val b = IntArray(65536)
        direct.asAndroidBitmap().getPixels(a, 0, 256, 0, 0, 256, 256)
        picture.image!!.asAndroidBitmap().getPixels(b, 0, 256, 0, 0, 256, 256)
        val diff = a.indices.count { a[it] != b[it] }
        println("PENCIL_PICTURE grain_direct_picture_pixel_diff=$diff nonzero=${a.count { it ushr 24 != 0 }}")
        assertTrue(a.any { it ushr 24 != 0 })
        assertEquals(0, diff)
        val s = strokes[0]
        val command = inkSaveCommands(listOf(InkSaveStroke(0, s.appearance, s.points.toList(), s.scales.toList(), true, s.densities.toList()))) { "#000000" }.single()
        val fixture = java.io.File(System.getProperty("java.io.tmpdir"), "pdfcraft-pencil-handoff-fixture.json")
        fixture.writeText(org.json.JSONObject(command).toString())
        println("PENCIL_FIXTURE=${fixture.absolutePath}")
    }
}
