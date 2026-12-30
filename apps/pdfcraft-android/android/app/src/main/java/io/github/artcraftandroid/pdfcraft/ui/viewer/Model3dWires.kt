package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.opengl.GLES20
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A U3D model's line sets and point sets (#1183), drawn over its triangles as GL lines and
 * points in their own colours, unlit. Lives on the GL thread with [Model3dRenderer].
 */
internal class Model3dWirePainter(private val model: Model3dView) {
    private var program = 0
    private var buffer = 0
    private var lines = 0
    private var points = 0

    fun create() {
        program = 0
        buffer = 0
        upload()
    }

    /** The lines and points, where the model's animation has them now, into the GPU buffer. */
    fun upload() {
        val wires = try { model.wires() } catch (_: Exception) { return }
        lines = wires.lineVertexCount.toInt()
        points = wires.pointVertexCount.toInt()
        if (lines + points == 0) return
        if (program == 0) program = link()
        val bytes = wires.vertices
        val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        direct.put(bytes).position(0)
        if (buffer == 0) {
            val ids = IntArray(1)
            GLES20.glGenBuffers(1, ids, 0)
            buffer = ids[0]
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes.size, direct, GLES20.GL_DYNAMIC_DRAW)
    }

    /**
     * Draws them with the frame's camera, depth-tested against the triangles; [clip] sets a cross
     * section's uniforms, which cut the lines and points with the rest of the model (#1330).
     */
    fun draw(mvp: FloatArray, clip: (program: Int) -> Unit) {
        if (lines + points == 0 || program == 0) return
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        clip(program)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val col = GLES20.glGetAttribLocation(program, "aColor")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(col)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, Model3dLookPainter.STRIDE, 0)
        GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, Model3dLookPainter.STRIDE, 24)
        GLES20.glLineWidth(2f)
        if (lines > 0) GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines)
        if (points > 0) GLES20.glDrawArrays(GLES20.GL_POINTS, lines, points)
    }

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
            attribute vec4 aColor;
            varying vec4 vColor;
            varying vec3 vPos;
            void main() {
                vColor = aColor;
                vPos = aPos;
                gl_Position = uMvp * vec4(aPos, 1.0);
                gl_PointSize = 6.0;
            }
        """

        const val FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec4 uClip;
            uniform float uClipOn;
            varying vec4 vColor;
            varying vec3 vPos;
            void main() {
                if (uClipOn > 0.5 && dot(uClip.xyz, vPos) > uClip.w) discard;
                gl_FragColor = vColor;
            }
        """
    }
}

/**
 * Play or pause a U3D model's animation (#1183): while it plays, each frame moves the model to
 * where its motions have it and [reload] builds and draws it there.
 */
@Composable
internal fun Model3dPlayButton(model: Model3dView, reload: () -> Unit) {
    var playing by remember(model) { mutableStateOf(false) }
    var shown by remember(model) { mutableStateOf(0.0) }
    LaunchedEffect(model, playing) {
        if (!playing) return@LaunchedEffect
        Diag.event(DiagArea.Model3d, "model_3d_animation_play", "seconds" to model.animationSeconds(), "from" to shown)
        val from = shown
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                shown = from + (now - start) / 1e9
                if (model.setAnimationTime(shown)) reload()
            }
        }
    }
    Model3dPill {
        TextButton(onClick = { playing = !playing }) {
            Text(stringResource(if (playing) R.string.model3d_pause else R.string.model3d_play), color = Color.White)
        }
    }
}
