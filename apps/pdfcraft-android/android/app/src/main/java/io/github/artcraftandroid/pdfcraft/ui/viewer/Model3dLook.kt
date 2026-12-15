package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.opengl.GLES20
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dMesh
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * How a 3D model looks (#1164): the file view's lighting scheme and render mode, which the person
 * can change from two menus. The engine says what each mode draws (`Model3dLook`); this file only
 * follows it on the GPU.
 */

/** The label of a lighting scheme (ISO 32000-2 Table 320 name), or the name itself. */
@Composable
private fun lightingLabel(name: String): String = when (name) {
    "Artwork" -> stringResource(R.string.model3d_light_artwork)
    "None" -> stringResource(R.string.model3d_light_none)
    "White" -> stringResource(R.string.model3d_light_white)
    "Day" -> stringResource(R.string.model3d_light_day)
    "Night" -> stringResource(R.string.model3d_light_night)
    "Hard" -> stringResource(R.string.model3d_light_hard)
    "Primary" -> stringResource(R.string.model3d_light_primary)
    "Blue" -> stringResource(R.string.model3d_light_blue)
    "Red" -> stringResource(R.string.model3d_light_red)
    "Cube" -> stringResource(R.string.model3d_light_cube)
    "CAD" -> stringResource(R.string.model3d_light_cad)
    "Headlamp" -> stringResource(R.string.model3d_light_headlamp)
    else -> name
}

/** The label of a render mode (ISO 32000-2 Table 319 name), or the name itself. */
@Composable
private fun renderModeLabel(name: String): String = when (name) {
    "Solid" -> stringResource(R.string.model3d_mode_solid)
    "SolidWireframe" -> stringResource(R.string.model3d_mode_solid_wireframe)
    "Transparent" -> stringResource(R.string.model3d_mode_transparent)
    "TransparentWireframe" -> stringResource(R.string.model3d_mode_transparent_wireframe)
    "BoundingBox" -> stringResource(R.string.model3d_mode_bounding_box)
    "TransparentBoundingBox" -> stringResource(R.string.model3d_mode_transparent_bounding_box)
    "TransparentBoundingBoxOutline" -> stringResource(R.string.model3d_mode_transparent_bounding_box_outline)
    "Wireframe" -> stringResource(R.string.model3d_mode_wireframe)
    "ShadedWireframe" -> stringResource(R.string.model3d_mode_shaded_wireframe)
    "HiddenWireframe" -> stringResource(R.string.model3d_mode_hidden_wireframe)
    "Vertices" -> stringResource(R.string.model3d_mode_vertices)
    "ShadedVertices" -> stringResource(R.string.model3d_mode_shaded_vertices)
    "Illustration" -> stringResource(R.string.model3d_mode_illustration)
    "SolidOutline" -> stringResource(R.string.model3d_mode_solid_outline)
    "ShadedIllustration" -> stringResource(R.string.model3d_mode_shaded_illustration)
    else -> name
}

/** The "Light" and "Style" buttons of the 3D viewer, each opening its list. */
@Composable
fun Model3dLookMenus(model: Model3dView, pill: @Composable (@Composable () -> Unit) -> Unit, redraw: () -> Unit) {
    fun now() = runCatching { model.look(1u, 1u) }.getOrNull()
    var current by remember(model) { mutableStateOf(now()) }
    val shown = current ?: return
    fun changed(event: String, name: String) {
        current = now()
        Diag.event(DiagArea.Model3d, event, "name" to name)
        redraw()
    }
    LookMenu(pill, stringResource(R.string.model3d_light_button), shown.lighting, model.lightingNames(), { lightingLabel(it) }) {
        if (model.setLighting(it)) changed("model_3d_lighting", it)
    }
    LookMenu(pill, stringResource(R.string.model3d_mode_button), shown.renderMode, model.renderModeNames(), { renderModeLabel(it) }) {
        if (model.setRenderMode(it)) changed("model_3d_render_mode", it)
    }
}

@Composable
private fun LookMenu(
    pill: @Composable (@Composable () -> Unit) -> Unit,
    title: String,
    current: String,
    names: List<String>,
    label: @Composable (String) -> String,
    pick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    pill {
        Box {
            TextButton(onClick = { open = true }) { Text("$title: ${label(current)}", color = Color.White) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (name in names) DropdownMenuItem(
                    text = { Text((if (name == current) "✓ " else "") + label(name)) },
                    onClick = { open = false; pick(name) },
                )
            }
        }
    }
}

/**
 * Draws the model the way its `Model3dLook` says, on the GL thread: lights, faces, lines, points
 * and part boxes. Lines and boxes are asked of the engine the first time a mode needs them.
 */
internal class Model3dLookPainter(private val model: Model3dView) {
    private val extra = HashMap<String, Pair<Int, Int>>()

    /** The buffer and corner count of `lines` kind (`edges`, `outline`, `box`) or `box_faces`. */
    private fun buffer(kind: String): Pair<Int, Int> = extra.getOrPut(kind) {
        val started = System.nanoTime()
        val mesh: Model3dMesh = try {
            if (kind == "box_faces") model.boxFaces() else model.lines(kind)
        } catch (e: Exception) {
            Diag.event(DiagArea.Model3d, "model_3d_lines_failed", "kind" to kind, "error" to e.javaClass.simpleName.lowercase())
            return@getOrPut 0 to 0
        }
        val bytes = mesh.vertices
        if (bytes.isEmpty()) return@getOrPut 0 to 0
        val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        direct.put(bytes).position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes.size, direct, GLES20.GL_STATIC_DRAW)
        Diag.event(DiagArea.Model3d, "model_3d_lines_uploaded", "kind" to kind, "corners" to mesh.vertexCount.toInt(), "bytes" to bytes.size, "ms" to (System.nanoTime() - started) / 1_000_000)
        ids[0] to mesh.vertexCount.toInt()
    }

    /** The GL objects belong to a lost context once the surface is made again. */
    fun forget() = extra.clear()

    fun draw(program: Int, width: Int, height: Int, mesh: Int, corners: Int, opaqueCorners: Int, background: Color) {
        val look = try { model.look(width.toUInt(), height.toUInt()) } catch (_: Exception) { return }
        fun loc(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glUniform1f(loc("uModel"), when (look.lightModel) { "unlit" -> 1f; "scheme" -> 2f; else -> 0f })
        GLES20.glUniform3f(loc("uAmbient"), look.ambient.getOrElse(0) { 0f }, look.ambient.getOrElse(1) { 0f }, look.ambient.getOrElse(2) { 0f })
        val count = minOf(look.lightColours.size / 3, MAX_LIGHTS)
        GLES20.glUniform1f(loc("uLightCount"), count.toFloat())
        if (count > 0) {
            GLES20.glUniform3fv(loc("uLightColor"), count, look.lightColours.toFloatArray(), 0)
            GLES20.glUniform3fv(loc("uLightDir"), count, look.lightDirections.toFloatArray(), 0)
        }
        val overrideAt = loc("uOverride")
        val opacityAt = loc("uOpacity")
        fun plain() = GLES20.glUniform4f(overrideAt, 0f, 0f, 0f, 0f)
        fun paint(c: List<Float>) = GLES20.glUniform4f(overrideAt, c.getOrElse(0) { 0f }, c.getOrElse(1) { 0f }, c.getOrElse(2) { 0f }, 1f)
        val aux = look.auxColour
        GLES20.glUniform1f(loc("uPointSize"), POINT_SIZE)
        GLES20.glUniform1f(opacityAt, 1f)
        plain()

        // the surfaces, pushed back a little so lines on them win the depth test
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glPolygonOffset(1f, 1f)
        bind(program, mesh)
        when (look.faces) {
            "shaded" -> if (look.faceOpacity >= 1f) {
                solid(opaqueCorners, corners)
            } else {
                GLES20.glUniform1f(opacityAt, look.faceOpacity)
                seeThrough { GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, corners) }
                GLES20.glUniform1f(opacityAt, 1f)
            }
            "face" -> {
                paint(look.faceColour.takeIf { it.size == 3 } ?: listOf(background.red, background.green, background.blue))
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, corners)
                plain()
            }
        }
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)

        if (look.points != "none") {
            if (look.points == "aux") paint(aux) else plain()
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, corners)
            plain()
        }
        if (look.boxFaces) {
            val (box, n) = buffer("box_faces")
            if (n > 0) {
                bind(program, box)
                GLES20.glUniform1f(opacityAt, look.faceOpacity)
                seeThrough { GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, n) }
                GLES20.glUniform1f(opacityAt, 1f)
            }
        }
        if (look.lines != "none") {
            val (lines, n) = buffer(look.lines)
            if (n > 0) {
                bind(program, lines)
                if (look.linesShaded) plain() else paint(aux)
                GLES20.glLineWidth(LINE_WIDTH)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, n)
                plain()
            }
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh)
    }

    private fun solid(opaqueCorners: Int, corners: Int) {
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        if (opaqueCorners > 0) GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, opaqueCorners)
        if (corners > opaqueCorners) seeThrough { GLES20.glDrawArrays(GLES20.GL_TRIANGLES, opaqueCorners, corners - opaqueCorners) }
    }

    private inline fun seeThrough(draw: () -> Unit) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        draw()
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun bind(program: Int, buffer: Int) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val nor = GLES20.glGetAttribLocation(program, "aNormal")
        val col = GLES20.glGetAttribLocation(program, "aColor")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(nor)
        GLES20.glEnableVertexAttribArray(col)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
        GLES20.glVertexAttribPointer(nor, 3, GLES20.GL_FLOAT, false, STRIDE, 12)
        GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, STRIDE, 24)
    }

    companion object {
        /** Position (3 floats), normal (3 floats), colour (4 bytes): `Model3dMesh`'s layout. */
        const val STRIDE = 28
        /** The most lights a scheme has (Cube: six). */
        const val MAX_LIGHTS = 8
        const val POINT_SIZE = 4f
        const val LINE_WIDTH = 1.5f

        const val VERTEX = """
            uniform mat4 uMvp;
            uniform float uPointSize;
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                vPos = aPos;
                vNormal = aNormal;
                vColor = aColor;
                gl_PointSize = uPointSize;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        // As the engine's CPU renderer lights: the headlight is colour × (0.3 + 0.7·|n·v|), v towards
        // the eye; a scheme sums colour × light × |n·d| over its lights (d = v for the light at the
        // eye, given as 0,0,0) and adds its ambient term. uOverride (a = 1) paints one colour unlit.
        const val FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec3 uEye;
            uniform vec3 uDir;
            uniform float uOrtho;
            uniform float uModel;
            uniform vec3 uAmbient;
            uniform float uLightCount;
            uniform vec3 uLightColor[8];
            uniform vec3 uLightDir[8];
            uniform vec4 uOverride;
            uniform float uOpacity;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                if (uOverride.a > 0.5) {
                    gl_FragColor = vec4(uOverride.rgb, uOpacity);
                    return;
                }
                vec3 n = normalize(vNormal);
                vec3 toEye = normalize(uOrtho > 0.5 ? -uDir : uEye - vPos);
                vec3 shade = vec3(1.0);
                vec3 ambient = vec3(0.0);
                if (uModel < 0.5) {
                    shade = vec3(0.3 + 0.7 * min(abs(dot(n, toEye)), 1.0));
                } else if (uModel > 1.5) {
                    shade = vec3(0.0);
                    ambient = uAmbient;
                    for (int i = 0; i < 8; i++) {
                        if (float(i) >= uLightCount) break;
                        vec3 d = uLightDir[i];
                        if (dot(d, d) < 0.25) d = toEye;
                        shade += uLightColor[i] * min(abs(dot(n, d)), 1.0);
                    }
                }
                gl_FragColor = vec4(min(vColor.rgb * shade + ambient, vec3(1.0)), vColor.a * uOpacity);
            }
        """
    }
}
