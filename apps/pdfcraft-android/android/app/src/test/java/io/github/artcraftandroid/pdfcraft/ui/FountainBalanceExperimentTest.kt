package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.ui.viewer.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.*

/** Model-only comparison; it does not stand in for an S Pen or Android raster replay. */
class FountainBalanceExperimentTest {
    private val candidate = PenDials.default(InkStyle.Fountain)
    private val baseline = candidate.copy(minScale = .85f, maxScale = 2.5f, oval = .35f)

    private fun samples(dials: PenDials, variable: Boolean, steps: Int, angle: Float): List<Float> {
        val model = PenDynamics(dials, PressureSource.Pen, PressureRange(), 3.5f)
        val nib = dials.inkNib!!
        val across = sqrt(sin(angle - Math.toRadians(nib.angleDeg.toDouble())).pow(2) + nib.roundness.toDouble().pow(2) * cos(angle - Math.toRadians(nib.angleDeg.toDouble())).pow(2)).toFloat()
        val result = mutableListOf<Float>()
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            val pressure = if (variable) .25f + .56f * sin(2f * PI.toFloat() * f).let { it * it } else .52f
            val p = Offset(400f * f * cos(angle), 400f * f * sin(angle))
            val width = model.next(p, i * 12L, pressure) * 3.5f * across
            if (f in .15f.. .85f) result += width
        }
        return result
    }

    @Test fun compareAngularAndPressureSpreadWithMeanWeight() {
        for (variable in listOf(false, true)) for (steps in listOf(49, 115)) {
            val old = (0 until 12).flatMap { samples(baseline, variable, steps, it * PI.toFloat() / 12f) }.sorted()
            val new = (0 until 12).flatMap { samples(candidate, variable, steps, it * PI.toFloat() / 12f) }.sorted()
            fun p(v: List<Float>, q: Float) = v[((v.size - 1) * q).toInt()]
            println("FOUNTAIN_BALANCE variable=$variable steps=$steps old=${listOf(p(old,.1f),p(old,.5f),p(old,.9f))} candidate=${listOf(p(new,.1f),p(new,.5f),p(new,.9f))} means=${old.average()},${new.average()}")
            assertTrue("mean weight", new.average() / old.average() in .85..1.15)
            assertTrue("width spread", p(new,.9f) / p(new,.1f) < p(old,.9f) / p(old,.1f))
        }
    }
}
