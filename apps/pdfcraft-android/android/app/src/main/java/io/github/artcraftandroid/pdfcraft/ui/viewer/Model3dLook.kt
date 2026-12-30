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
    /**
     * The box that packed positions sit in (#1182): position = origin + q × extent, see
     * `Model3dPackedMesh`. The layers over the main mesh are packed the same way, so they land on
     * its exact depth (#1330).
     */
    private class PackedBox(val origin: FloatArray, val extent: FloatArray)
    private var mainBox = PackedBox(FloatArray(3), floatArrayOf(1f, 1f, 1f))

    /** Where the main mesh's packed positions sit, for the next [draw]. */
    fun packed(origin: FloatArray, extent: FloatArray) {
        mainBox = PackedBox(origin, extent)
    }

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

    /** A picture on the GPU and the triangles it covers (`Model3dTexture`). */
    private class Picture(val texture: Int, val buffer: Int, val corners: Int, val box: PackedBox)
    private var pictures: List<Picture>? = null
    private class Finish(val buffer: Int, val corners: Int, val box: PackedBox)
    private var finish: Finish? = null

    /** The GL objects belong to a lost context once the surface is made again. */
    fun forget() {
        extra.clear()
        pictures = null
        finish = null
    }

    /** Deletes the cached GL objects (on the GL thread, context alive) so they are built again. */
    fun release() {
        val buffers = (extra.values.map { it.first } + (pictures ?: emptyList()).map { it.buffer } + listOfNotNull(finish?.buffer)).filter { it != 0 }
        if (buffers.isNotEmpty()) GLES20.glDeleteBuffers(buffers.size, buffers.toIntArray(), 0)
        val textures = (pictures ?: emptyList()).map { it.texture }
        if (textures.isNotEmpty()) GLES20.glDeleteTextures(textures.size, textures.toIntArray(), 0)
        forget()
    }

    private fun upload(bytes: ByteArray): Int {
        val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        direct.put(bytes).position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes.size, direct, GLES20.GL_STATIC_DRAW)
        return ids[0]
    }

    /** The model's pictures, uploaded the first time a frame draws shaded faces. */
    private fun pictures(): List<Picture> = pictures ?: run {
        val started = System.nanoTime()
        val list = try { model.textures() } catch (e: Exception) {
            Diag.event(DiagArea.Model3d, "model_3d_textures_failed", "error" to e.javaClass.simpleName.lowercase())
            emptyList()
        }
        fun wrap(w: String) = when (w) { "clamp" -> GLES20.GL_CLAMP_TO_EDGE; "mirror" -> GLES20.GL_MIRRORED_REPEAT; else -> GLES20.GL_REPEAT }
        val out = list.filter { it.vertexCount > 0u }.map { t ->
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            val px = ByteBuffer.allocateDirect(t.rgba.size).order(ByteOrder.nativeOrder())
            px.put(t.rgba).position(0)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, t.width.toInt(), t.height.toInt(), 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap(t.wrapU))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap(t.wrapV))
            Picture(ids[0], upload(t.vertices), t.vertexCount.toInt(), PackedBox(t.origin.toFloatArray(), t.size.toFloatArray()))
        }
        Diag.event(DiagArea.Model3d, "model_3d_textures_uploaded", "count" to out.size, "ms" to (System.nanoTime() - started) / 1_000_000)
        out.also { pictures = it }
    }

    /** The glow-and-shine layer (`Model3dFinishMesh`), uploaded the first time it is drawn. */
    private fun finishLayer(): Finish = finish ?: run {
        val mesh = try { model.finishMesh() } catch (_: Exception) { null }
        val n = mesh?.vertexCount?.toInt() ?: 0
        val layer = if (mesh != null && n > 0) Finish(upload(mesh.vertices), n, PackedBox(mesh.origin.toFloatArray(), mesh.size.toFloatArray())) else Finish(0, 0, mainBox)
        if (n > 0) Diag.event(DiagArea.Model3d, "model_3d_finish_uploaded", "corners" to n)
        layer.also { finish = it }
    }

    /** The PRC materials over the shaded faces, at the faces' own depth: pictures, then glow and shine. */
    private fun materials(program: Int, unlit: Boolean) {
        fun loc(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        val uv = GLES20.glGetAttribLocation(program, "aUv")
        val pics = pictures()
        if (pics.isNotEmpty() && uv >= 0) {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glUniform1i(loc("uTexture"), 0)
            GLES20.glUniform1f(loc("uTextured"), 1f)
            for (p in pics) {
                bind(program, p.buffer, TEXTURED_STRIDE, p.box)
                GLES20.glEnableVertexAttribArray(uv)
                GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, TEXTURED_STRIDE, 16)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, p.corners)
            }
            GLES20.glDisableVertexAttribArray(uv)
            GLES20.glUniform1f(loc("uTextured"), 0f)
        }
        val layer = if (unlit) null else finishLayer()
        val spec = GLES20.glGetAttribLocation(program, "aSpec")
        val glow = GLES20.glGetAttribLocation(program, "aGlow")
        if (layer != null && layer.corners > 0 && spec >= 0 && glow >= 0) {
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
            bind(program, layer.buffer, FINISH_STRIDE, layer.box)
            val col = GLES20.glGetAttribLocation(program, "aColor")
            GLES20.glDisableVertexAttribArray(col)
            GLES20.glVertexAttrib4f(col, 1f, 1f, 1f, 1f)
            GLES20.glEnableVertexAttribArray(spec)
            GLES20.glEnableVertexAttribArray(glow)
            GLES20.glVertexAttribPointer(spec, 4, GLES20.GL_UNSIGNED_BYTE, true, FINISH_STRIDE, 12)
            GLES20.glVertexAttribPointer(glow, 4, GLES20.GL_UNSIGNED_BYTE, true, FINISH_STRIDE, 16)
            GLES20.glUniform1f(loc("uFinish"), 1f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, layer.corners)
            GLES20.glUniform1f(loc("uFinish"), 0f)
            GLES20.glDisableVertexAttribArray(spec)
            GLES20.glDisableVertexAttribArray(glow)
        }
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glDepthFunc(GLES20.GL_LESS)
    }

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
        bind(program, mesh, PACKED_STRIDE, mainBox)
        when (look.faces) {
            "shaded" -> if (look.faceOpacity >= 1f) {
                solid(opaqueCorners, corners)
                materials(program, look.lightModel == "unlit")
                bind(program, mesh, PACKED_STRIDE, mainBox)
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
        // leave no array on for the next program (the cross-section tools draw with their own)
        for (name in listOf("aPos", "aNormal", "aColor")) GLES20.glDisableVertexAttribArray(GLES20.glGetAttribLocation(program, name))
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

    /** Position, normal and colour from [buffer]: packed in [box], or floats laid out as [STRIDE]. */
    private fun bind(program: Int, buffer: Int, stride: Int = STRIDE, box: PackedBox? = null) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val nor = GLES20.glGetAttribLocation(program, "aNormal")
        val col = GLES20.glGetAttribLocation(program, "aColor")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(nor)
        GLES20.glEnableVertexAttribArray(col)
        if (box != null) {
            GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uOrigin"), box.origin[0], box.origin[1], box.origin[2])
            GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uExtent"), box.extent[0], box.extent[1], box.extent[2])
            GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_UNSIGNED_SHORT, true, stride, 0)
            GLES20.glVertexAttribPointer(nor, 3, GLES20.GL_BYTE, true, stride, 8)
            GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 12)
            return
        }
        GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uOrigin"), 0f, 0f, 0f)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uExtent"), 1f, 1f, 1f)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glVertexAttribPointer(nor, 3, GLES20.GL_FLOAT, false, stride, 12)
        GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, stride, 24)
    }

    companion object {
        /** Position (3 floats), normal (3 floats), colour (4 bytes): `Model3dMesh`'s layout. */
        const val STRIDE = 28
        /** `Model3dPackedMesh` corners (the main mesh, #1182): 3 × u16 position + pad, 3 × i8 normal + pad, colour. */
        const val PACKED_STRIDE = 16
        /** `Model3dTexture` corners: [PACKED_STRIDE]'s layout, then texture coordinates (2 floats). */
        const val TEXTURED_STRIDE = 24
        /** `Model3dFinishMesh` corners: packed position and normal, specular RGB + shininess, emissive RGBA. */
        const val FINISH_STRIDE = 20
        /** The most lights a scheme has (Cube: six). */
        const val MAX_LIGHTS = 8
        const val POINT_SIZE = 4f
        const val LINE_WIDTH = 1.5f

        const val VERTEX = """
            uniform mat4 uMvp;
            uniform float uPointSize;
            uniform vec3 uOrigin;
            uniform vec3 uExtent;
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            attribute vec2 aUv;
            attribute vec4 aSpec;
            attribute vec4 aGlow;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec4 vColor;
            varying vec2 vUv;
            varying vec4 vSpec;
            varying vec4 vGlow;
            void main() {
                vec3 p = uOrigin + aPos * uExtent;
                vPos = p;
                vNormal = aNormal;
                vColor = aColor;
                vUv = aUv;
                vSpec = aSpec;
                vGlow = aGlow;
                gl_PointSize = uPointSize;
                gl_Position = uMvp * vec4(p, 1.0);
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
            uniform float uTextured;
            uniform sampler2D uTexture;
            uniform float uFinish;
            uniform vec4 uClip;
            uniform float uClipOn;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec4 vColor;
            varying vec2 vUv;
            varying vec4 vSpec;
            varying vec4 vGlow;
            void main() {
                // a cross section (#1165) drops what lies past its plane
                if (uClipOn > 0.5 && dot(uClip.xyz, vPos) > uClip.w) discard;
                if (uOverride.a > 0.5) {
                    gl_FragColor = vec4(uOverride.rgb, uOpacity);
                    return;
                }
                vec3 n = normalize(vNormal);
                vec3 toEye = normalize(uOrtho > 0.5 ? -uDir : uEye - vPos);
                if (uFinish > 0.5) {
                    // added over the lit surface: its glow, and Phong highlights of each light
                    if (dot(n, toEye) < 0.0) n = -n;
                    float e = max(vSpec.a * 128.0, 1.0);
                    vec3 shine = vec3(0.0);
                    if (uModel < 0.5) {
                        shine = vec3(0.7) * pow(max(dot(n, toEye), 0.0), e);
                    } else {
                        for (int i = 0; i < 8; i++) {
                            if (float(i) >= uLightCount) break;
                            vec3 d = uLightDir[i];
                            if (dot(d, d) < 0.25) d = toEye;
                            if (dot(n, d) < 0.0) d = -d;
                            shine += uLightColor[i] * pow(max(dot(n, normalize(d + toEye)), 0.0), e);
                        }
                    }
                    gl_FragColor = vec4(vSpec.rgb * shine + vGlow.rgb, 1.0);
                    return;
                }
                vec4 base = uTextured > 0.5 ? vColor * texture2D(uTexture, vUv) : vColor;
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
                gl_FragColor = vec4(min(base.rgb * shade + ambient, vec3(1.0)), base.a * uOpacity);
            }
        """
    }
}
