package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.opengl.GLES20
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dAnimationStyle
import io.github.artcraftandroid.pdfcraft.core.Model3dCut
import io.github.artcraftandroid.pdfcraft.core.Model3dMeasure
import io.github.artcraftandroid.pdfcraft.core.Model3dPick
import io.github.artcraftandroid.pdfcraft.core.Model3dSection
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToInt

/** Which tool the 3D viewer's taps go to (#1165). */
enum class Model3dTool { None, Section, Measure }

/** What a measuring tap measures. */
enum class Model3dMeasureKind(val token: String) { Distance("distance"), Edge("edge"), Radius("radius") }

/**
 * The 3D viewer's tools (#1165): the cut, the measurements and spinning. The GL renderer reads it
 * on its own thread, so what it reads is set as whole values.
 */
class Model3dTools(val model: Model3dView) {
    var tool by mutableStateOf(Model3dTool.None)
    var measureKind by mutableStateOf(Model3dMeasureKind.Distance)
    var section by mutableStateOf<Model3dSection?>(null)
    var axis by mutableStateOf("x")
    var flip by mutableStateOf(false)
    var spinning by mutableStateOf(false)
    /** The file's own animation style, when its 3D stream names one; read for the log and for U3D motion (#1166). */
    var animation by mutableStateOf<Model3dAnimationStyle?>(null)
    /** A first distance point waiting for its second. */
    var firstPoint by mutableStateOf<Model3dPick?>(null)
    val measures = mutableStateListOf<Model3dMeasure>()
    var message by mutableStateOf<Int?>(null)
    /** Bumped on every camera move so labels follow the model. */
    var frame by mutableStateOf(0)

    @Volatile var cut: Model3dCut? = null
        private set
    @Volatile var measureLines: FloatArray = FloatArray(0)
        private set

    suspend fun setSection(s: Model3dSection?) {
        section = s
        cut = if (s == null) null else withContext(Dispatchers.Default) { runCatching { model.sectionCut(s) }.getOrNull() }
    }

    fun removeSection() {
        section = null
        cut = null
    }

    suspend fun cutAlong(axis: String, position: Float, w: Int, h: Int) {
        this.axis = axis
        setSection(model.sectionAlong(axis, position, flip, w.toUInt(), h.toUInt()))
        Diag.event(DiagArea.Model3d, "model_3d_section", "axis" to axis, "flip" to flip, "position" to (position * 100).roundToInt())
    }

    /** A tap at ([x], [y]) on a [w] by [h] picture while measuring; returns whether it measured. */
    suspend fun measureTap(x: Float, y: Float, w: Int, h: Int): Boolean {
        val started = System.nanoTime()
        val pick = withContext(Dispatchers.Default) { model.pick(x, y, w.toUInt(), h.toUInt(), section) }
        if (pick == null) {
            message = R.string.model3d_measure_missed
            return false
        }
        val result: Model3dMeasure? = withContext(Dispatchers.Default) {
            when (measureKind) {
                Model3dMeasureKind.Distance -> {
                    val first = firstPoint
                    if (first == null) null else model.measureDistance(first.point, pick.point)
                }
                Model3dMeasureKind.Edge -> model.measureEdge(pick)
                Model3dMeasureKind.Radius -> model.measureRadius(pick)
            }
        }
        if (measureKind == Model3dMeasureKind.Distance && firstPoint == null) {
            firstPoint = pick
            message = R.string.model3d_measure_second
            return true
        }
        firstPoint = null
        if (result == null) {
            message = if (measureKind == Model3dMeasureKind.Radius) R.string.model3d_measure_not_round else R.string.model3d_measure_no_edge
            Diag.event(DiagArea.Model3d, "model_3d_measure_failed", "kind" to measureKind.token)
            return false
        }
        message = null
        measures.add(result)
        rebuildLines()
        Diag.event(
            DiagArea.Model3d, "model_3d_measured", "kind" to result.kind, "closed" to result.closed,
            "unit_known" to (result.mmPerUnit != null), "ms" to (System.nanoTime() - started) / 1_000_000,
        )
        return true
    }

    fun clearMeasures() {
        measures.clear()
        firstPoint = null
        rebuildLines()
    }

    private fun rebuildLines() {
        val out = ArrayList<Float>()
        for (m in measures) {
            val p = m.points
            for (i in 0 until p.size / 3 - 1) for (k in 0 until 6) out.add(p[i * 3 + k])
        }
        measureLines = out.toFloatArray()
    }
}

/** The label of a measurement, in millimetres when the file gives its unit. */
fun model3dMeasureLabel(m: Model3dMeasure): String {
    val mm = m.mmPerUnit
    val (value, unit) = if (mm != null) Pair(m.value * mm, "mm") else Pair(m.value, "")
    val number = String.format(Locale.getDefault(), if (value >= 100) "%.1f" else "%.2f", value)
    val prefix = when (m.kind) {
        "radius" -> "R "
        else -> ""
    }
    val approx = if (m.unitAssumed && mm != null) "≈" else ""
    val diameter = if (m.kind == "radius" && m.closed) "  ⌀ " + String.format(Locale.getDefault(), "%.2f", value * 2) else ""
    return (prefix + approx + number + (if (unit.isEmpty()) "" else " $unit") + diameter).trim()
}

/** The cut's plane and outline and the measurement lines, drawn with GL after the model. */
class Model3dToolsGl {
    private var program = 0

    /** The program belongs to a lost context once the surface is made again. */
    fun forget() {
        program = 0
    }

    fun clipUniforms(program: Int, tools: Model3dTools?) {
        val s = tools?.section
        val n = s?.normal
        if (s != null && n != null && n.size == 3) {
            GLES20.glUniform4f(GLES20.glGetUniformLocation(program, "uClip"), n[0], n[1], n[2], s.offset)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uClipOn"), 1f)
        } else {
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uClipOn"), 0f)
        }
    }

    fun draw(mvp: FloatArray, tools: Model3dTools?) {
        tools ?: return
        if (program == 0) program = link()
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val colour = GLES20.glGetUniformLocation(program, "uColor")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnableVertexAttribArray(pos)
        val s = tools.section
        val cut = tools.cut
        if (s != null && cut != null) {
            if (s.intersectionVisible && cut.lineCorners.toInt() > 0) {
                val c = s.intersectionColour
                GLES20.glUniform4f(colour, c.getOrElse(0) { 0f }, c.getOrElse(1) { 0.6f }, c.getOrElse(2) { 0.2f }, 1f)
                val buf = ByteBuffer.allocateDirect(cut.lines.size).order(ByteOrder.nativeOrder())
                buf.put(cut.lines).position(0)
                GLES20.glLineWidth(3f)
                GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 12, buf)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, cut.lineCorners.toInt())
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            }
            if (s.planeOpacity > 0f && cut.quad.size == 12) {
                val c = s.planeColour
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
                GLES20.glUniform4f(colour, c.getOrElse(0) { 1f }, c.getOrElse(1) { 1f }, c.getOrElse(2) { 1f }, s.planeOpacity.coerceIn(0f, 1f))
                GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 12, floats(cut.quad.toFloatArray()))
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 4)
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }
        val lines = tools.measureLines
        if (lines.isNotEmpty()) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glLineWidth(4f)
            GLES20.glUniform4f(colour, 0.85f, 0.11f, 0.38f, 1f)
            GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 12, floats(lines))
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines.size / 3)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        }
        GLES20.glDisableVertexAttribArray(pos)
    }

    private fun floats(a: FloatArray) = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private fun link(): Int {
        fun shader(type: Int, src: String): Int = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
            GLES20.glLinkProgram(it)
        }
    }

    companion object {
        const val VERTEX = """
            uniform mat4 uMvp;
            attribute vec3 aPos;
            void main() { gl_Position = uMvp * vec4(aPos, 1.0); }
        """
        const val FRAGMENT = """
            precision mediump float;
            uniform vec4 uColor;
            void main() { gl_FragColor = uColor; }
        """
    }
}

/** The tools' buttons under the view buttons, and the cut's slider. */
@Composable
fun Model3dToolBar(tools: Model3dTools, size: () -> Pair<Int, Int>, redraw: () -> Unit) {
    var position by androidx.compose.runtime.remember(tools) { mutableStateOf(0.5f) }
    var pending by androidx.compose.runtime.remember(tools) { mutableStateOf(0) }
    LaunchedEffect(pending) {
        if (pending == 0) return@LaunchedEffect
        val (w, h) = size()
        val s = tools.section
        if (s == null || tools.axis == "view") tools.cutAlong(tools.axis, position, w, h)
        else tools.setSection(tools.model.moveSection(s, position))
        redraw()
    }
    LaunchedEffect(tools.spinning) {
        // a whole turn every 12 seconds (720 frames) while Spin is on: a drag of the picture's
        // height turns half a turn, so each frame drags 1/360 of it
        while (tools.spinning) {
            tools.model.turn(size().second / 360f, 0f, size().second.toUInt().coerceAtLeast(1u))
            tools.frame++
            redraw()
            delay(16)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        tools.message?.let { Pill3d { Text(stringResource(it), color = Color.White, modifier = Modifier.padding(8.dp)) } }
        if (tools.tool == Model3dTool.Section) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((axis, label) in listOf("x" to R.string.model3d_section_x, "y" to R.string.model3d_section_y, "z" to R.string.model3d_section_z, "view" to R.string.model3d_section_view)) {
                    Chip3d(stringResource(label), tools.section != null && tools.axis == axis) { tools.axis = axis; pending++ }
                }
                Chip3d(stringResource(R.string.model3d_section_flip), tools.flip) { tools.flip = !tools.flip; tools.section = null; pending++ }
                Chip3d(stringResource(R.string.model3d_section_off), false) { tools.removeSection(); position = 0.5f; redraw() }
            }
            if (tools.section != null) {
                Slider(value = position, onValueChange = { position = it; pending++ }, modifier = Modifier.width(280.dp))
            }
        }
        if (tools.tool == Model3dTool.Measure) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((kind, label) in listOf(
                    Model3dMeasureKind.Distance to R.string.model3d_measure_distance,
                    Model3dMeasureKind.Edge to R.string.model3d_measure_edge,
                    Model3dMeasureKind.Radius to R.string.model3d_measure_radius,
                )) Chip3d(stringResource(label), tools.measureKind == kind) {
                    tools.measureKind = kind
                    tools.firstPoint = null
                    tools.message = if (kind == Model3dMeasureKind.Distance) R.string.model3d_measure_first else R.string.model3d_measure_tap_edge
                }
                Chip3d(stringResource(R.string.model3d_measure_clear), false) { tools.clearMeasures(); tools.message = null; redraw() }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip3d(stringResource(R.string.model3d_tool_section), tools.tool == Model3dTool.Section) {
                tools.tool = if (tools.tool == Model3dTool.Section) Model3dTool.None else Model3dTool.Section
                tools.message = null
                if (tools.tool == Model3dTool.Section && tools.section == null) pending++
            }
            Chip3d(stringResource(R.string.model3d_tool_measure), tools.tool == Model3dTool.Measure) {
                tools.tool = if (tools.tool == Model3dTool.Measure) Model3dTool.None else Model3dTool.Measure
                tools.message = if (tools.tool == Model3dTool.Measure) {
                    if (tools.measureKind == Model3dMeasureKind.Distance) R.string.model3d_measure_first else R.string.model3d_measure_tap_edge
                } else null
            }
            Chip3d(stringResource(R.string.model3d_tool_spin), tools.spinning) {
                tools.spinning = !tools.spinning
                Diag.event(DiagArea.Model3d, "model_3d_spin", "on" to tools.spinning)
            }
        }
    }
}

/** Labels of the measurements, at their anchors on the picture. */
@Composable
fun Model3dMeasureLabels(tools: Model3dTools, size: () -> Pair<Int, Int>) {
    @Suppress("UNUSED_VARIABLE") val frame = tools.frame
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        val (w, h) = size()
        for (m in tools.measures) {
            val at = tools.model.project(m.anchor, w.toUInt(), h.toUInt()) ?: continue
            Box(
                model3dAnchor { IntOffset(at[0].roundToInt() - with(density) { 20.dp.roundToPx() }, at[1].roundToInt() - with(density) { 28.dp.roundToPx() }) }
                    .background(Color(0xE6D81B60), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            ) { Text(model3dMeasureLabel(m), color = Color.White) }
        }
    }
}

@Composable
private fun Pill3d(content: @Composable () -> Unit) {
    Box(Modifier.background(Color(0xCC202124), RoundedCornerShape(50)).padding(horizontal = 6.dp)) { content() }
}

@Composable
private fun Chip3d(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.background(if (on) Color(0xE62680EB) else Color(0xCC202124), RoundedCornerShape(50)).padding(horizontal = 6.dp)) {
        TextButton(onClick = onClick) { Text(label, color = Color.White) }
    }
}
