package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dNode
import io.github.artcraftandroid.pdfcraft.core.Model3dSpot
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot
import kotlinx.coroutines.launch

/** A 3D model the viewer was asked to open (#1161): which annotation of which page. */
data class Model3dOpen(val page: Int, val spot: Model3dSpot)

/** The 3D model whose box holds [at], if any. */
fun model3dAt(doc: OpenDocument, at: PagePoint?): Model3dSpot? {
    if (at == null) return null
    return doc.models3d[at.page]?.lastOrNull { m -> m.rect.size == 4 && at.x in m.rect[0]..m.rect[2] && at.y in m.rect[1]..m.rect[3] }
}

/** A tap on a 3D model's box opens it; returns whether there was one. */
fun tapModel3d(doc: OpenDocument, at: PagePoint?): Boolean {
    val spot = model3dAt(doc, at) ?: return false
    Diag.event(DiagArea.Model3d, "model_3d_tapped", "page" to at!!.page, "index" to spot.index.toInt(), "format" to spot.format.lowercase())
    doc.model3dOpen = Model3dOpen(at.page, spot)
    return true
}

/** A badge at the top right of every 3D model's box: a cube, so the model can be found and tapped. */
fun DrawScope.drawModel3dBadges(doc: OpenDocument) {
    if (doc.models3d.isEmpty()) return
    val w = 30.dp.toPx()
    val h = 22.dp.toPx()
    val pad = 6.dp.toPx()
    val line = Stroke(1.6.dp.toPx())
    for ((page, spots) in doc.models3d) for (m in spots) {
        if (m.rect.size != 4) continue
        val corner = doc.viewer.pageToScreen(page, m.rect[2], m.rect[1])
        val topLeft = Offset(corner.x - w - pad, corner.y + pad)
        if (topLeft.x > size.width || topLeft.y > size.height || topLeft.x + w < 0 || topLeft.y + h < 0) continue
        drawRoundRect(Color(0xE62680EB), topLeft, Size(w, h), CornerRadius(h / 2f))
        // a small cube: front square and the top and side it leans back to
        val s = h * 0.42f
        val d = s * 0.45f
        val x = topLeft.x + (w - s - d) / 2f
        val y = topLeft.y + (h - s - d) / 2f + d
        drawRect(Color.White, Offset(x, y), Size(s, s), style = line)
        drawLine(Color.White, Offset(x, y), Offset(x + d, y - d), line.width)
        drawLine(Color.White, Offset(x + s, y), Offset(x + s + d, y - d), line.width)
        drawLine(Color.White, Offset(x + s, y + s), Offset(x + s + d, y + s - d), line.width)
        drawLine(Color.White, Offset(x + d, y - d), Offset(x + s + d, y - d), line.width)
        drawLine(Color.White, Offset(x + s + d, y - d), Offset(x + s + d, y + s - d), line.width)
    }
}

/** The 3D viewer over the document: the model drawn with OpenGL ES, turned with the fingers. */
@Composable
fun Model3dScreen(vm: AppViewModel, doc: OpenDocument, open: Model3dOpen, onClose: () -> Unit) {
    var model by remember(open) { mutableStateOf<Model3dView?>(null) }
    var error by remember(open) { mutableStateOf<String?>(null) }
    val failedText = stringResource(R.string.model3d_failed, "%s")
    val u3dText = stringResource(R.string.model3d_u3d)
    val noGpuText = stringResource(R.string.model3d_no_gpu)
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(open) {
        if (open.spot.format == "U3D") {
            error = u3dText
            return@LaunchedEffect
        }
        val glEs = (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
        if (glEs < 0x20000) {
            error = noGpuText
            return@LaunchedEffect
        }
        val eng = vm.engine ?: return@LaunchedEffect
        val started = System.nanoTime()
        try {
            model = eng.command { openModel3d(doc.id, open.page.toUInt(), open.spot.index) }
            val info = model!!.info()
            Diag.event(
                DiagArea.Model3d, "model_3d_opened",
                "format" to info.format.lowercase(), "bytes" to info.modelBytes.toLong(), "meshes" to info.meshes.toInt(), "triangles" to info.triangles.toLong(),
                "read_ms" to info.readMs.toInt(), "assemble_ms" to info.assembleMs.toInt(), "file_view" to info.fileView,
                "ms" to (System.nanoTime() - started) / 1_000_000,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.event(DiagArea.Model3d, "model_3d_failed", "error" to e.javaClass.simpleName.lowercase())
            error = failedText.replace("%s", e.message ?: e.javaClass.simpleName)
        }
    }
    DisposableEffect(open) { onDispose { model?.close() } }
    // cross sections, measuring and spinning (#1165)
    val tools = remember(model) { model?.let { Model3dTools(it) } }
    LaunchedEffect(tools) {
        val t = tools ?: return@LaunchedEffect
        val eng = vm.engine ?: return@LaunchedEffect
        val look = try { eng.command { model3dFileLook(doc.id, open.page.toUInt(), open.spot.index) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } ?: return@LaunchedEffect
        t.animation = look.animation
        Diag.event(DiagArea.Model3d, "model_3d_file_look", "sections" to look.sections.size, "animation" to (look.animation?.kind ?: "absent"))
        look.sections.firstOrNull()?.let { fs -> t.model.fitFileSection(fs)?.let { t.setSection(it); Model3dCanvasBus.redraw() } }
    }
    // the parts list (#1163) and the file's saved views, read once the model is open
    var parts by remember(open) { mutableStateOf<List<Model3dNode>>(emptyList()) }
    var savedViews by remember(open) { mutableStateOf<List<String>>(emptyList()) }
    var partsOpen by remember(open) { mutableStateOf(false) }
    LaunchedEffect(model) {
        val m = model ?: return@LaunchedEffect
        parts = m.nodes()
        savedViews = m.savedViews()
        Diag.event(DiagArea.Model3d, "model_3d_parts", "parts" to parts.size, "views" to savedViews.size, "hidden" to parts.count { !it.shown })
    }
    val partsChanged: (Model3dView) -> Unit = { m ->
        parts = m.nodes()
        Model3dCanvasBus.reload()
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val bg = model?.info()?.background?.takeIf { it.size == 3 }?.let { Color(it[0], it[1], it[2]) } ?: Color.White
        Box(Modifier.fillMaxSize().background(bg)) {
            val m = model
            if (m != null) Model3dCanvas(m, bg, tools)
            if (tools != null) Model3dMeasureLabels(tools) { Model3dCanvasBus.size() }
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Pill { Text(stringResource(R.string.model3d_title), color = Color.White) }
                    Box(Modifier.weight(1f))
                    if (m != null && parts.isNotEmpty()) {
                        Pill { TextButton(onClick = { partsOpen = !partsOpen }) { Text(stringResource(R.string.model3d_parts), color = Color.White) } }
                        Box(Modifier.padding(start = 6.dp))
                    }
                    Pill { TextButton(onClick = onClose) { Text(stringResource(R.string.viewer_close), color = Color.White) } }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (m != null && partsOpen) {
                        Model3dParts(
                            parts, Modifier.align(Alignment.CenterEnd),
                            onShown = { i, shown -> if (m.setNodeShown(i.toUInt(), shown)) partsChanged(m) },
                            onShowAll = { if (m.showAllNodes()) partsChanged(m) },
                        )
                    }
                    when {
                        error != null -> Pill { Text(error!!, color = Color.White, modifier = Modifier.padding(12.dp)) }
                        m == null -> Pill { Text(stringResource(R.string.model3d_opening), color = Color.White, modifier = Modifier.padding(12.dp)) }
                    }
                }
                if (m != null) {
                    Text(stringResource(R.string.model3d_hint), color = Color(0xFF5F6368), modifier = Modifier.align(Alignment.CenterHorizontally).padding(4.dp))
                    if (savedViews.isNotEmpty()) {
                        Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            savedViews.forEachIndexed { i, name ->
                                Pill {
                                    TextButton(onClick = {
                                        Diag.event(DiagArea.Model3d, "model_3d_saved_view", "index" to i)
                                        if (m.showSavedView(i.toUInt())) partsChanged(m) else Model3dCanvasBus.redraw()
                                    }) { Text(name, color = Color.White) }
                                }
                            }
                        }
                    }
                    Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((name, label) in listOf(
                            "home" to R.string.model3d_view_home, "front" to R.string.model3d_view_front, "top" to R.string.model3d_view_top,
                            "right" to R.string.model3d_view_right, "iso" to R.string.model3d_view_iso,
                        )) Pill { TextButton(onClick = { if (m.showView(name)) partsChanged(m) else Model3dCanvasBus.redraw() }) { Text(stringResource(label), color = Color.White) } }
                    }
                    if (tools != null) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) {
                        Model3dToolBar(tools, { Model3dCanvasBus.size() }) { Model3dCanvasBus.redraw() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Pill(content: @Composable () -> Unit) {
    Box(Modifier.background(Color(0xCC202124), RoundedCornerShape(50)).padding(horizontal = 6.dp)) { content() }
}

/** Asks the canvas on screen to draw again after a change from a button. */
private object Model3dCanvasBus {
    var view: GLSurfaceView? = null
    var renderer: Model3dRenderer? = null
    var tools: Model3dTools? = null
    fun redraw() {
        tools?.let { it.frame++ }
        view?.requestRender()
    }
    fun size(): Pair<Int, Int> = Pair(view?.width?.coerceAtLeast(1) ?: 1, view?.height?.coerceAtLeast(1) ?: 1)
    /** The parts shown changed: build the triangles again and draw. */
    fun reload() { renderer?.meshChanged = true; view?.requestRender() }
}

/**
 * The parts list: each name a row with a switch, opened to list its instances when it has more
 * than one. Hiding a row hides everything under it.
 */
@Composable
private fun Model3dParts(parts: List<Model3dNode>, modifier: Modifier, onShown: (Int, Boolean) -> Unit, onShowAll: () -> Unit) {
    // the model's only root starts open, so the names under it show
    var open by remember { mutableStateOf(parts.indices.filter { parts[it].parent == null }.let { if (it.size == 1) it.toSet() else emptySet() }) }
    val children = remember(parts) {
        val map = HashMap<Int, MutableList<Int>>()
        parts.forEachIndexed { i, n -> n.parent?.let { p -> map.getOrPut(p.toInt()) { mutableListOf() }.add(i) } }
        map
    }
    // rows to list: a row is listed when every parent above it is open; an only instance is
    // its group's own row, so it is not listed again
    val rows = remember(parts, open) {
        val out = ArrayList<Int>()
        fun walk(i: Int) {
            out.add(i)
            if (i !in open) return
            val kids = children[i].orEmpty()
            if (kids.size == 1 && parts[kids[0]].instance) return
            kids.forEach { walk(it) }
        }
        parts.indices.filter { parts[it].parent == null }.forEach { walk(it) }
        out
    }
    Column(modifier.fillMaxHeight().widthIn(max = 320.dp).background(Color(0xE6202124), RoundedCornerShape(12.dp)).padding(6.dp)) {
        TextButton(onClick = onShowAll) { Text(stringResource(R.string.model3d_show_all), color = Color.White) }
        LazyColumn {
            items(rows, key = { it }) { i ->
                val n = parts[i]
                val kids = children[i].orEmpty()
                val opens = kids.isNotEmpty() && !(kids.size == 1 && parts[kids[0]].instance)
                val label = if (n.instance) "#" + (children[n.parent!!.toInt()]!!.indexOf(i) + 1) else n.name
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = opens) { open = if (i in open) open - i else open + i }.padding(start = (n.depth.toInt() * 12).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = n.shown, enabled = n.draws, onCheckedChange = { onShown(i, it) },
                        colors = CheckboxDefaults.colors(uncheckedColor = Color.White, checkmarkColor = Color.Black, checkedColor = Color.White),
                    )
                    Text(label, color = if (n.draws) Color.White else Color.Gray, modifier = Modifier.weight(1f), maxLines = 2)
                    if (opens) Text(if (i in open) "▾" else "▸", color = Color.White, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun Model3dCanvas(model: Model3dView, background: Color, tools: Model3dTools?) {
    val gl = remember(model) { mutableStateOf<GLSurfaceView?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    AndroidView(
        modifier = Modifier.fillMaxSize().pointerInput(model, tools) {
            orbitGestures(model, onTap = { at ->
                // a tap measures while the Measure tool is on (#1165)
                if (tools?.tool == Model3dTool.Measure) {
                    scope.launch { tools.measureTap(at.x, at.y, size.width, size.height); Model3dCanvasBus.redraw() }
                    true
                } else false
            }) { Model3dCanvasBus.redraw() }
        },
        factory = { context -> model3dSurface(context, model, background, tools).also { gl.value = it; Model3dCanvasBus.view = it; Model3dCanvasBus.tools = tools } },
    )
    DisposableEffect(model) {
        onDispose {
            if (Model3dCanvasBus.view === gl.value) {
                Model3dCanvasBus.view = null
                Model3dCanvasBus.renderer = null
                Model3dCanvasBus.tools = null
            }
        }
    }
}

/** One finger turns, two or more pan by their centre and zoom by their spread, a double tap goes home. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.orbitGestures(model: Model3dView, onTap: (Offset) -> Boolean = { false }, redraw: () -> Unit) {
    var lastTapUp = 0L
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        val downAt = first.uptimeMillis
        var moved = false
        var prevCentre: Offset? = null
        var prevSpread = 0f
        var prevCount = 1
        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            val w = size.width.toUInt().coerceAtLeast(1u)
            val h = size.height.toUInt().coerceAtLeast(1u)
            if (pressed.size == 1) {
                val c = pressed[0]
                val d = c.position - c.previousPosition
                if (prevCount == 1 && (d.x != 0f || d.y != 0f)) {
                    if (hypot(c.position.x - first.position.x, c.position.y - first.position.y) > viewConfiguration.touchSlop) moved = true
                    if (moved) { model.turn(d.x, d.y, h); redraw() }
                }
                prevCentre = null
            } else {
                moved = true
                val centre = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                val spread = pressed.map { hypot(it.position.x - centre.x, it.position.y - centre.y) }.average().toFloat()
                val pc = prevCentre
                if (pc != null && prevCount == pressed.size) {
                    if (prevSpread > 1f && spread > 1f) model.zoom(spread / prevSpread, centre.x, centre.y, w, h)
                    model.pan(centre.x - pc.x, centre.y - pc.y, w, h)
                    redraw()
                }
                prevCentre = centre
                prevSpread = spread
            }
            prevCount = pressed.size
            event.changes.forEach { it.consume() }
        }
        if (!moved && onTap(first.position)) {
            lastTapUp = 0L
        } else if (!moved) {
            val now = System.currentTimeMillis()
            if (now - lastTapUp < viewConfiguration.doubleTapTimeoutMillis && downAt > 0) {
                if (model.showView("home")) Model3dCanvasBus.reload() else redraw()
                lastTapUp = 0L
            } else lastTapUp = now
        }
    }
}

private fun model3dSurface(context: Context, model: Model3dView, background: Color, tools: Model3dTools? = null): GLSurfaceView =
    GLSurfaceView(context).apply {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(Model3dRenderer(model, background, tools).also { Model3dCanvasBus.renderer = it })
        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

/** Draws [model]'s triangles lit by a light at the eye, as the engine's CPU renderer lights them. */
private class Model3dRenderer(private val model: Model3dView, private val background: Color, private val tools: Model3dTools? = null) : GLSurfaceView.Renderer {
    private val toolsGl = Model3dToolsGl()
    /** Set when parts were shown or hidden: the next frame uploads the triangles again. */
    @Volatile var meshChanged = false
    private var program = 0
    private var buffer = 0
    /** The model's wires (#1176): their own unlit program and buffer, drawn as `GL_LINES`. */
    private var lineProgram = 0
    private var lineBuffer = 0
    private var lineCorners = 0
    private var corners = 0
    private var opaqueCorners = 0
    private var width = 1
    private var height = 1
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        program = link(VERTEX, FRAGMENT)
        lineProgram = link(LINE_VERTEX, LINE_FRAGMENT)
        buffer = 0
        lineBuffer = 0
        upload()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glClearColor(background.red, background.green, background.blue, 1f)
    }

    /** The drawn triangles into the GPU buffer, replacing what it held. */
    private fun upload() {
        val started = System.nanoTime()
        val mesh = try { model.mesh() } catch (_: Exception) { return }
        val bytes = mesh.vertices
        val direct = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        direct.put(bytes).position(0)
        if (buffer == 0) {
            val ids = IntArray(1)
            GLES20.glGenBuffers(1, ids, 0)
            buffer = ids[0]
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes.size, direct, GLES20.GL_STATIC_DRAW)
        corners = mesh.vertexCount.toInt()
        opaqueCorners = mesh.opaqueVertexCount.toInt()
        val lines = try { model.wireLines() } catch (_: Exception) { null }
        lineCorners = 0
        if (lines != null && lines.vertexCount > 0u) {
            val lb = lines.vertices
            val ld = ByteBuffer.allocateDirect(lb.size).order(ByteOrder.nativeOrder())
            ld.put(lb).position(0)
            if (lineBuffer == 0) {
                val ids = IntArray(1)
                GLES20.glGenBuffers(1, ids, 0)
                lineBuffer = ids[0]
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBuffer)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, lb.size, ld, GLES20.GL_STATIC_DRAW)
            lineCorners = lines.vertexCount.toInt()
        }
        Diag.event(
            DiagArea.Model3d, "model_3d_uploaded",
            "corners" to corners, "line_corners" to lineCorners, "bytes" to bytes.size, "ms" to (System.nanoTime() - started) / 1_000_000,
        )
    }

    /** The wires over the surfaces, in their own colours, unlit. */
    private fun drawLines() {
        if (lineCorners <= 0 || lineBuffer == 0) return
        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lineProgram, "uMvp"), 1, false, mvp, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBuffer)
        val pos = GLES20.glGetAttribLocation(lineProgram, "aPos")
        val col = GLES20.glGetAttribLocation(lineProgram, "aColor")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(col)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
        GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, STRIDE, 24)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glLineWidth(2f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, lineCorners)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(program)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
    }

    override fun onSurfaceChanged(unused: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(unused: GL10?) {
        if (meshChanged) {
            meshChanged = false
            upload()
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val cam = try { model.camera(width.toUInt(), height.toUInt()) } catch (_: Exception) { return }
        val aspect = width.toFloat() / height
        if (cam.orthoHeight > 0f) {
            val hh = cam.orthoHeight / 2f
            Matrix.orthoM(proj, 0, -hh * aspect, hh * aspect, -hh, hh, cam.near, cam.far)
        } else {
            Matrix.perspectiveM(proj, 0, cam.fovY, aspect, cam.near, cam.far)
        }
        Matrix.setLookAtM(view, 0, cam.eye[0], cam.eye[1], cam.eye[2], cam.target[0], cam.target[1], cam.target[2], cam.up[0], cam.up[1], cam.up[2])
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uEye"), cam.eye[0], cam.eye[1], cam.eye[2])
        val dir = floatArrayOf(cam.target[0] - cam.eye[0], cam.target[1] - cam.eye[1], cam.target[2] - cam.eye[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uDir"), dir[0], dir[1], dir[2])
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uOrtho"), if (cam.orthoHeight > 0f) 1f else 0f)
        toolsGl.clipUniforms(program, tools)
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
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        if (opaqueCorners > 0) GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, opaqueCorners)
        if (lineCorners > 0) {
            drawLines()
            GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
            GLES20.glVertexAttribPointer(nor, 3, GLES20.GL_FLOAT, false, STRIDE, 12)
            GLES20.glVertexAttribPointer(col, 4, GLES20.GL_UNSIGNED_BYTE, true, STRIDE, 24)
        }
        if (corners > opaqueCorners) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, opaqueCorners, corners - opaqueCorners)
            GLES20.glDepthMask(true)
        }
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(nor)
        GLES20.glDisableVertexAttribArray(col)
        toolsGl.draw(mvp, tools)
    }

    private fun link(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(it)
        }
    }

    companion object {
        /** Position (3 floats), normal (3 floats), colour (4 bytes): `Model3dMesh`'s layout. */
        const val STRIDE = 28

        const val VERTEX = """
            uniform mat4 uMvp;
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
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        const val LINE_VERTEX = """
            uniform mat4 uMvp;
            attribute vec3 aPos;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                vColor = aColor;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        const val LINE_FRAGMENT = """
            precision mediump float;
            varying vec4 vColor;
            void main() {
                gl_FragColor = vColor;
            }
        """

        // the engine's headlight: colour times 0.3 + 0.7·|n·v|, v towards the eye
        const val FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform vec3 uEye;
            uniform vec3 uDir;
            uniform float uOrtho;
            uniform vec4 uClip;
            uniform float uClipOn;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                // a cross section (#1165) drops what lies past its plane
                if (uClipOn > 0.5 && dot(uClip.xyz, vPos) > uClip.w) discard;
                vec3 toEye = uOrtho > 0.5 ? -uDir : uEye - vPos;
                float l = 0.3 + 0.7 * min(abs(dot(normalize(vNormal), normalize(toEye))), 1.0);
                gl_FragColor = vec4(vColor.rgb * l, vColor.a);
            }
        """
    }
}
