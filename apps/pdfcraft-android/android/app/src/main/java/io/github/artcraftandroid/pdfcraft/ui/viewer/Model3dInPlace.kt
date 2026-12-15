package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLSurfaceView
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlin.math.roundToInt

/**
 * Brings to life by themselves the 3D models whose file asks for it when their page opens or
 * shows (`/3DA /A /PO` or `/PV`, rich media `/Condition`), and puts a live model back to its
 * picture once its page is off the screen (#1180). A model the reader closed stays closed until
 * its page has left the screen.
 */
@Composable
fun Model3dActivation(doc: OpenDocument) {
    LaunchedEffect(doc) {
        snapshotFlow { Triple(doc.viewer.visiblePages(), doc.models3d, doc.model3dLive) }.collect { (visible, models, live) ->
            if (live != null && live.page !in visible) {
                Diag.event(DiagArea.Model3d, "model_3d_put_away", "page" to live.page, "index" to live.spot.index.toInt(), "why" to live.spot.deactivate)
                doc.model3dLive = null
            }
            doc.model3dClosed.removeAll { it.first !in visible }
            if (doc.model3dLive != null || doc.model3dOpen != null) return@collect
            for (page in visible) {
                val spot = models[page]?.firstOrNull { (it.activate == "page_open" || it.activate == "page_visible") && !it.windowed && (page to it.index) !in doc.model3dClosed }
                if (spot != null) {
                    Diag.event(DiagArea.Model3d, "model_3d_came_alive", "page" to page, "index" to spot.index.toInt(), "why" to spot.activate)
                    doc.model3dLive = Model3dOpen(page, spot)
                    break
                }
            }
        }
    }
}

/**
 * The live model in its box on the page (#1180): drawn with OpenGL ES into a [TextureView], so
 * it scrolls, zooms and is clipped with the page; turned there with the fingers when the file
 * lets the reader (`/3DI`), with a small toolbar (`/TB`) for full screen and closing.
 */
@Composable
fun Model3dInPlace(vm: AppViewModel, doc: OpenDocument) {
    val live = doc.model3dLive ?: return
    val box = live.spot.viewBox.takeIf { it.size == 4 } ?: return
    var model by remember(live) { mutableStateOf<Model3dView?>(null) }
    var error by remember(live) { mutableStateOf<String?>(null) }
    val u3dText = stringResource(R.string.model3d_u3d)
    val failedText = stringResource(R.string.model3d_failed, "%s")
    LaunchedEffect(live) {
        if (live.spot.format == "U3D") {
            error = u3dText
            return@LaunchedEffect
        }
        val eng = vm.engine ?: return@LaunchedEffect
        val started = System.nanoTime()
        try {
            model = eng.command { openModel3d(doc.id, live.page.toUInt(), live.spot.index) }
            Diag.event(DiagArea.Model3d, "model_3d_in_place", "page" to live.page, "index" to live.spot.index.toInt(), "ms" to (System.nanoTime() - started) / 1_000_000)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.event(DiagArea.Model3d, "model_3d_failed", "error" to e.javaClass.simpleName.lowercase())
            error = failedText.replace("%s", e.message ?: e.javaClass.simpleName)
        }
    }
    DisposableEffect(live) { onDispose { model?.close() } }
    val close = {
        if (live.spot.activate != "click") doc.model3dClosed.add(live.page to live.spot.index)
        doc.model3dLive = null
    }
    val fullScreen = {
        Diag.event(DiagArea.Model3d, "model_3d_full_screen", "page" to live.page, "index" to live.spot.index.toInt())
        doc.model3dClosed.add(live.page to live.spot.index)
        doc.model3dLive = null
        doc.model3dOpen = Model3dOpen(live.page, live.spot, live.spot.partsPane)
    }
    val v = doc.viewer
    val topLeft = v.pageToScreen(live.page, box[0], box[1])
    val bottomRight = v.pageToScreen(live.page, box[2], box[3])
    val density = LocalDensity.current
    val w = with(density) { (bottomRight.x - topLeft.x).coerceAtLeast(1f).toDp() }
    val h = with(density) { (bottomRight.y - topLeft.y).coerceAtLeast(1f).toDp() }
    val bg = model?.info()?.background?.takeIf { it.size == 3 }?.let { Color(it[0], it[1], it[2]) } ?: Color.White
    Box(
        Modifier.offset { IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()) }.size(w, h).clipToBounds()
            .then(if (live.spot.transparent) Modifier else Modifier.background(bg)),
    ) {
        val m = model
        if (m != null) LiveCanvas(m, bg, live.spot.transparent, live.spot.interactive)
        error?.let { Text(it, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).background(Color(0xCC202124), RoundedCornerShape(8.dp)).padding(8.dp)) }
        // the toolbar the file asks for; without it a small close button stays, so the model
        // can always be put back to its picture
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (live.spot.toolbar && m != null) {
                if (live.spot.interactive) LiveButton(stringResource(R.string.model3d_view_home)) { if (m.showView("home")) Model3dLiveBus.reload() else Model3dLiveBus.redraw() }
                LiveButton(stringResource(R.string.model3d_full_screen), fullScreen)
            }
            LiveButton(stringResource(R.string.viewer_close), close)
        }
    }
}

@Composable
private fun LiveButton(label: String, onClick: () -> Unit) {
    Box(Modifier.background(Color(0xCC202124), RoundedCornerShape(50))) {
        TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 2.dp)) { Text(label, color = Color.White, fontSize = 12.sp) }
    }
}

/** Redraws the live model's view after a toolbar button. */
private object Model3dLiveBus {
    var view: Model3dTextureView? = null
    var renderer: Model3dRenderer? = null
    fun redraw() { view?.requestRender() }
    fun reload() { renderer?.meshChanged = true; view?.requestRender() }
}

@Composable
private fun LiveCanvas(model: Model3dView, background: Color, transparent: Boolean, interactive: Boolean) {
    val gl = remember(model) { mutableStateOf<Model3dTextureView?>(null) }
    val gestures = if (interactive) Modifier.pointerInput(model) { orbitGestures(model, Model3dLiveBus::reload) { gl.value?.requestRender() } } else Modifier
    AndroidView(
        modifier = Modifier.fillMaxSize().then(gestures),
        factory = { context ->
            val renderer = Model3dRenderer(model, background, transparent = transparent)
            Model3dTextureView(context, renderer, transparent).also {
                gl.value = it
                Model3dLiveBus.view = it
                Model3dLiveBus.renderer = renderer
            }
        },
    )
    DisposableEffect(model) {
        onDispose {
            if (Model3dLiveBus.view === gl.value) {
                Model3dLiveBus.view = null
                Model3dLiveBus.renderer = null
            }
        }
    }
}

/**
 * OpenGL ES 2 drawing into a [TextureView]: unlike a `GLSurfaceView`'s own window, it moves,
 * clips and blends with the page like any other view. Frames are drawn on request on a thread
 * of its own, with the same renderer the full-screen viewer uses.
 */
internal class Model3dTextureView(context: Context, private val renderer: GLSurfaceView.Renderer, translucent: Boolean) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var thread: GlThread? = null

    init {
        surfaceTextureListener = this
        isOpaque = !translucent
    }

    fun requestRender() { thread?.request() }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        thread = GlThread(surface, renderer, width, height).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { thread?.resize(width, height) }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        thread?.finish()
        thread = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private class GlThread(private val texture: SurfaceTexture, private val renderer: GLSurfaceView.Renderer, private var width: Int, private var height: Int) :
        Thread("model3d-in-place") {
        private val lock = Object()
        private var dirty = true
        private var resized = true
        private var done = false

        fun request() = synchronized(lock) { dirty = true; lock.notifyAll() }

        fun resize(w: Int, h: Int) = synchronized(lock) { width = w; height = h; resized = true; dirty = true; lock.notifyAll() }

        fun finish() {
            synchronized(lock) { done = true; lock.notifyAll() }
            join(1000)
        }

        override fun run() {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val found = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, found, 0) || found[0] == 0) return
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreateWindowSurface(display, configs[0], texture, intArrayOf(EGL14.EGL_NONE), 0)
            try {
                if (context == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) return
                renderer.onSurfaceCreated(null, null)
                while (true) {
                    var w = 1
                    var h = 1
                    var sized = false
                    synchronized(lock) {
                        while (!dirty && !done) lock.wait()
                        if (done) return
                        dirty = false
                        sized = resized
                        resized = false
                        w = width
                        h = height
                    }
                    if (sized) renderer.onSurfaceChanged(null, w, h)
                    renderer.onDrawFrame(null)
                    EGL14.eglSwapBuffers(display, surface)
                }
            } catch (_: InterruptedException) {
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            }
        }
    }
}
