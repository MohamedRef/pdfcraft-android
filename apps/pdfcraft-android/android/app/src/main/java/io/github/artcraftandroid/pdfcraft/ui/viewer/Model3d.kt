package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.Model3dMarkup
import io.github.artcraftandroid.pdfcraft.core.Model3dNode
import io.github.artcraftandroid.pdfcraft.core.Model3dSpot
import io.github.artcraftandroid.pdfcraft.core.Model3dView
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot
import kotlinx.coroutines.launch

/**
 * Write the shown parts of [model] as [format] (`glb`, `obj` or `stl`) to [uri] (#1181): the
 * engine writes a file in the cache, which is then copied where the person chose. Returns the
 * triangles written.
 */
private fun exportModel3d(context: Context, model: Model3dView, format: String, uri: android.net.Uri): Long {
    val tmp = java.io.File.createTempFile("model3d-", ".$format", context.cacheDir)
    try {
        val n = model.exportTo(format, tmp.path).toLong()
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("no output stream")
        out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        return n
    } finally {
        tmp.delete()
    }
}

/**
 * A 3D model the viewer was asked to open (#1161): which annotation of which page. [partsOpen]
 * opens the parts list with it, as a file's `/NP` asks (#1180).
 */
data class Model3dOpen(val page: Int, val spot: Model3dSpot, val partsOpen: Boolean = false)

/** The 3D model whose box holds [at], if any. */
fun model3dAt(doc: OpenDocument, at: PagePoint?): Model3dSpot? {
    if (at == null) return null
    return doc.models3d[at.page]?.lastOrNull { m -> m.rect.size == 4 && at.x in m.rect[0]..m.rect[2] && at.y in m.rect[1]..m.rect[3] }
}

/**
 * A tap on a 3D model's box brings it alive there on the page (#1180), or full screen when the
 * file asks for its own window; returns whether there was one.
 */
fun tapModel3d(doc: OpenDocument, at: PagePoint?): Boolean {
    val spot = model3dAt(doc, at) ?: return false
    Diag.event(DiagArea.Model3d, "model_3d_tapped", "page" to at!!.page, "index" to spot.index.toInt(), "format" to spot.format.lowercase(), "windowed" to spot.windowed)
    if (spot.windowed) doc.model3dOpen = Model3dOpen(at.page, spot, spot.partsPane)
    else doc.model3dLive = Model3dOpen(at.page, spot)
    return true
}

/** A badge at the top right of every 3D model's box: a cube, so the model can be found and tapped. */
fun DrawScope.drawModel3dBadges(doc: OpenDocument) {
    if (doc.models3d.isEmpty()) return
    val w = 30.dp.toPx()
    val h = 22.dp.toPx()
    val pad = 6.dp.toPx()
    val line = Stroke(1.6.dp.toPx())
    val live = doc.model3dLive
    for ((page, spots) in doc.models3d) for (m in spots) {
        if (m.rect.size != 4) continue
        if (live != null && live.page == page && live.spot.index == m.index) continue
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
    val noGpuText = stringResource(R.string.model3d_no_gpu)
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(open) {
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
                "geometry_incomplete" to info.geometryIncomplete, "read_ms" to info.readMs.toInt(), "assemble_ms" to info.assembleMs.toInt(), "file_view" to info.fileView,
                "ms" to (System.nanoTime() - started) / 1_000_000,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.event(DiagArea.Model3d, "model_3d_failed", "error" to e.javaClass.simpleName.lowercase())
            error = failedText.replace("%s", e.userMessage)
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
    var partsOpen by remember(open) { mutableStateOf(open.partsOpen) }
    // the markup (PMI: dimensions, notes, tolerances) drawn over the model (#1177)
    var markups by remember(open) { mutableStateOf<List<Model3dMarkup>>(emptyList()) }
    var markupsOpen by remember(open) { mutableStateOf(false) }
    LaunchedEffect(model) {
        val m = model ?: return@LaunchedEffect
        parts = m.nodes()
        savedViews = m.savedViews()
        markups = m.markups()
        Diag.event(DiagArea.Model3d, "model_3d_parts", "parts" to parts.size, "views" to savedViews.size, "hidden" to parts.count { !it.shown })
        if (markups.isNotEmpty()) Diag.event(DiagArea.Model3d, "model_3d_markups", "markups" to markups.size)
    }
    // export (#1181): the format picked, then the place the person chose
    var exportMenu by remember(open) { mutableStateOf(false) }
    var exportNote by remember(open) { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val exportedText = stringResource(R.string.model3d_exported, "%s")
    val exportFailedText = stringResource(R.string.model3d_export_failed, "%s")
    val exportTo: (String, android.net.Uri?) -> Unit = { format, uri ->
        val m = model
        if (uri != null && m != null) scope.launch {
            exportNote = null
            val started = System.nanoTime()
            try {
                val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { exportModel3d(context, m, format, uri) }
                Diag.event(DiagArea.Model3d, "model_3d_exported", "format" to format, "triangles" to n, "ms" to (System.nanoTime() - started) / 1_000_000)
                exportNote = exportedText.replace("%s", "%,d".format(n))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.event(DiagArea.Model3d, "model_3d_export_failed", "format" to format, "error" to e.javaClass.simpleName.lowercase())
                exportNote = exportFailedText.replace("%s", e.userMessage)
            }
        }
    }
    val exportGlb = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { exportTo("glb", it) }
    val exportObj = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/obj")) { exportTo("obj", it) }
    val exportStl = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { exportTo("stl", it) }
    var lookRevision by remember(model) { mutableIntStateOf(0) }
    val dropped by Model3dCanvasBus.dropped
    val partsChanged: (Model3dView) -> Unit = { m ->
        parts = m.nodes()
        Model3dCanvasBus.reload()
    }
    val viewChanged: (Model3dView, Boolean) -> Unit = { m, changedParts ->
        // The view can change light and style even if all the same parts stay visible.
        lookRevision++
        if (markups.isNotEmpty()) markups = m.markups()
        if (changedParts) partsChanged(m) else Model3dCanvasBus.redraw()
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val bg = model?.info()?.background?.takeIf { it.size == 3 }?.let { Color(it[0], it[1], it[2]) } ?: Color.White
        Box(Modifier.fillMaxSize().background(bg)) {
            val m = model
            if (m != null) Model3dCanvas(m, bg, tools) { viewChanged(m, m.showView("home")) }
            if (tools != null) Model3dMeasureLabels(tools) { Model3dCanvasBus.size() }
            if (m != null && markups.any { it.shown }) Model3dMarkupOverlay(m, Model3dCanvasBus.tick.intValue)
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(8.dp)) {
                Model3dHeader(onClose) {
                    if (m == null) Pill { Text(stringResource(R.string.model3d_title), color = Color.White) }
                    if (m != null && markups.isNotEmpty()) {
                        Pill { TextButton(onClick = { markupsOpen = !markupsOpen; partsOpen = false }) { Text(stringResource(R.string.model3d_pmi), color = Color.White) } }
                    }
                    if (m != null && parts.isNotEmpty()) {
                        Pill { TextButton(onClick = { partsOpen = !partsOpen; markupsOpen = false }) { Text(stringResource(R.string.model3d_parts), color = Color.White) } }
                    }
                    if (m != null) {
                        Box {
                            Pill { TextButton(onClick = { exportMenu = true }) { Text(stringResource(R.string.model3d_export), color = Color.White) } }
                            DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.model3d_export_glb)) }, onClick = { exportMenu = false; exportGlb.launch("3d-model.glb") })
                                DropdownMenuItem(text = { Text(stringResource(R.string.model3d_export_obj)) }, onClick = { exportMenu = false; exportObj.launch("3d-model.obj") })
                                DropdownMenuItem(text = { Text(stringResource(R.string.model3d_export_stl)) }, onClick = { exportMenu = false; exportStl.launch("3d-model.stl") })
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (m != null && partsOpen) {
                        Model3dParts(
                            parts, Modifier.align(Alignment.CenterEnd),
                            onShown = { i, shown -> if (m.setNodeShown(i.toUInt(), shown)) partsChanged(m) },
                            onShowAll = { if (m.showAllNodes()) partsChanged(m) },
                        )
                    }
                    if (m != null && markupsOpen) {
                        Model3dMarkupList(markups, Modifier.align(Alignment.CenterEnd)) { i, shown ->
                            if (m.setMarkupShown(i?.toUInt(), shown)) {
                                markups = m.markups()
                                Model3dCanvasBus.redraw()
                            }
                        }
                    }
                    when {
                        error != null -> Pill { Text(error!!, color = Color.White, modifier = Modifier.padding(12.dp)) }
                        m == null -> Pill { Text(stringResource(R.string.model3d_opening), color = Color.White, modifier = Modifier.padding(12.dp)) }
                    }
                }
                Model3dControlPanel {
                    if (m != null && dropped > 0) {
                        Pill { Text(stringResource(R.string.model3d_over_budget, "%,d".format(dropped)), color = Color.White, modifier = Modifier.padding(8.dp)) }
                    }
                    exportNote?.let { note ->
                        Pill { TextButton(onClick = { exportNote = null }) { Text(note, color = Color.White) } }
                    }
                    if (m != null) {
                        val info = remember(m) { m.info() }
                        val note = when {
                            info.geometryIncomplete -> R.string.model3d_geometry_partial
                            info.script?.error != null -> R.string.model3d_script_partial
                            else -> R.string.model3d_hint
                        }
                        Text(
                            stringResource(note),
                            color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp)
                                .background(Color(0xCC202124), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                        if (savedViews.isNotEmpty()) {
                            Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                savedViews.forEachIndexed { i, name ->
                                    Pill {
                                        TextButton(onClick = {
                                            Diag.event(DiagArea.Model3d, "model_3d_saved_view", "index" to i)
                                            viewChanged(m, m.showSavedView(i.toUInt()))
                                        }) { Text(name, color = Color.White) }
                                    }
                                }
                            }
                        }
                        Row(Modifier.align(Alignment.CenterHorizontally).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            // a U3D model whose parts move gets a play button (#1183)
                            if (m.animationSeconds() > 0.0) Model3dPlayButton(m) { Model3dCanvasBus.reload() }
                            for ((name, label) in listOf(
                                "home" to R.string.model3d_view_home, "front" to R.string.model3d_view_front, "top" to R.string.model3d_view_top,
                                "right" to R.string.model3d_view_right, "iso" to R.string.model3d_view_iso,
                            )) Pill { TextButton(onClick = { viewChanged(m, m.showView(name)) }) { Text(stringResource(label), color = Color.White) } }
                        }
                        Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            key(lookRevision) { Model3dLookMenus(m, { Pill(it) }) { Model3dCanvasBus.redraw() } }
                        }
                        if (tools != null) Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) {
                            Model3dToolBar(tools, { Model3dCanvasBus.size() }) { Model3dCanvasBus.redraw() }
                        }
                    }
                }
            }
        }
    }
}

/** On a short display leave room to turn the model. Start at the tool buttons and
 * scroll to earlier rows, keeping the header and Close outside this panel. */
@Composable
internal fun Model3dControlPanel(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.52f)
                .verticalScroll(rememberScrollState(), reverseScrolling = true),
            content = content,
        )
    }
}

/** Keep Close outside the scrollable controls, including with larger fonts or translated labels. */
@Composable
internal fun Model3dHeader(onClose: () -> Unit, actions: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions()
        }
        Box(Modifier.background(Color(0xCC202124), RoundedCornerShape(50))) {
            BarIcon(LucideIcons.X, stringResource(R.string.viewer_close), onClose, tint = Color.White, size = 48.dp)
        }
    }
}

@Composable
private fun Pill(content: @Composable () -> Unit) {
    Box(Modifier.background(Color(0xCC202124), RoundedCornerShape(50)).padding(horizontal = 6.dp)) { content() }
}

/** [Pill], for the viewer's other files. */
@Composable
internal fun Model3dPill(content: @Composable () -> Unit) = Pill(content)

/** Asks the canvas on screen to draw again after a change from a button. */
private object Model3dCanvasBus {
    var view: GLSurfaceView? = null
    var renderer: Model3dRenderer? = null
    var tools: Model3dTools? = null
    /** Counts camera and parts changes, so the markup over the picture (#1177) draws again. */
    val tick = androidx.compose.runtime.mutableIntStateOf(0)
    /** A finger is turning, zooming or moving the model: a slow model draws coarser (#1182). */
    @Volatile var moving = false
    /** Triangles left out because the model is over this device's budget (#1182). */
    val dropped = mutableStateOf(0L)
    fun redraw() {
        tools?.let { it.frame++ }
        tick.intValue++
        view?.requestRender()
    }
    fun size(): Pair<Int, Int> = Pair(view?.width?.coerceAtLeast(1) ?: 1, view?.height?.coerceAtLeast(1) ?: 1)
    /** The parts shown changed: build the triangles again and draw. */
    fun reload() { renderer?.meshChanged = true; tick.intValue++; view?.requestRender() }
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
                    if (opens) Icon(if (i in open) LucideIcons.ChevronDown else LucideIcons.ChevronRight, null, tint = Color.White, modifier = Modifier.padding(horizontal = 8.dp).size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun Model3dCanvas(model: Model3dView, background: Color, tools: Model3dTools?, onHome: () -> Unit) {
    val gl = remember(model) { mutableStateOf<GLSurfaceView?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    AndroidView(
        modifier = Modifier.fillMaxSize().pointerInput(model, tools) {
            orbitGestures(model, onHome, onTap = { at ->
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
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.orbitGestures(model: Model3dView, onHome: () -> Unit, onTap: (Offset) -> Boolean = { false }, redraw: () -> Unit) {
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
                    if (moved) { Model3dCanvasBus.moving = true; model.turn(d.x, d.y, h); redraw() }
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
                    Model3dCanvasBus.moving = true
                    redraw()
                }
                prevCentre = centre
                prevSpread = spread
            }
            prevCount = pressed.size
            event.changes.forEach { it.consume() }
        }
        // the finger is up: draw the whole model again
        if (Model3dCanvasBus.moving) {
            Model3dCanvasBus.moving = false
            redraw()
        }
        if (!moved && onTap(first.position)) {
            lastTapUp = 0L
        } else if (!moved) {
            val now = System.currentTimeMillis()
            if (now - lastTapUp < viewConfiguration.doubleTapTimeoutMillis && downAt > 0) {
                onHome()
                lastTapUp = 0L
            } else lastTapUp = now
        }
    }
}

/**
 * How many triangles this device can hold for a model (#1182): the packed corners (48 bytes a
 * triangle) pass through the app's Java heap once and then live in GPU memory, so the budget is
 * a quarter of the heap and a sixteenth of the device's memory, whichever is smaller.
 */
fun model3dTriangleBudget(context: Context): ULong {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
    val total = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem.takeIf { it > 0 } ?: (2L shl 30)
    val bytes = minOf(Runtime.getRuntime().maxMemory() / 4, total / 16)
    return (bytes / 48).coerceIn(200_000L, 20_000_000L).toULong()
}

private fun model3dSurface(context: Context, model: Model3dView, background: Color, tools: Model3dTools? = null): GLSurfaceView =
    GLSurfaceView(context).apply {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(Model3dRenderer(model, background, model3dTriangleBudget(context), tools).also { Model3dCanvasBus.renderer = it })
        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

/** Draws [model]'s triangles as its look says (#1164): lit as the engine's CPU renderer lights them. */
internal class Model3dRenderer(private val model: Model3dView, private val background: Color, private val budget: ULong, private val tools: Model3dTools? = null, private val transparent: Boolean = false) : GLSurfaceView.Renderer {
    private val toolsGl = Model3dToolsGl()
    /** Set when parts were shown or hidden: the next frame uploads the triangles again. */
    @Volatile var meshChanged = false
    private var program = 0
    private var buffer = 0
    private var corners = 0
    private var opaqueCorners = 0
    /** Where the packed positions sit: position = origin + q × extent (#1182). */
    private var origin = FloatArray(3)
    private var extent = floatArrayOf(1f, 1f, 1f)
    /** While turning, how many of the opaque corners (largest triangles first) a frame draws. */
    private var coarseCorners = Int.MAX_VALUE
    private var coarseLogged = false
    private var width = 1
    private var height = 1
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)
    private val wires = Model3dWirePainter(model)
    private val painter = Model3dLookPainter(model)

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        program = link(Model3dLookPainter.VERTEX, Model3dLookPainter.FRAGMENT)
        painter.forget()
        toolsGl.forget()
        buffer = 0
        upload()
        wires.create()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        // a see-through model (#1180) clears to nothing, so the page shows behind it
        if (transparent) GLES20.glClearColor(0f, 0f, 0f, 0f) else GLES20.glClearColor(background.red, background.green, background.blue, 1f)
    }

    /** The drawn triangles into the GPU buffer, replacing what it held. */
    private fun upload() {
        val started = System.nanoTime()
        val mesh = try { model.packedMesh(budget) } catch (_: Exception) { return }
        val bytes = mesh.vertices
        origin = mesh.origin.toFloatArray()
        extent = mesh.size.toFloatArray()
        Model3dCanvasBus.dropped.value = mesh.droppedTriangles.toLong()
        coarseCorners = Int.MAX_VALUE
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
        Diag.event(
            DiagArea.Model3d, "model_3d_uploaded", "corners" to corners, "bytes" to bytes.size, "budget" to budget.toLong(),
            "dropped" to mesh.droppedTriangles.toLong(), "ms" to (System.nanoTime() - started) / 1_000_000,
        )
    }

    override fun onSurfaceChanged(unused: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(unused: GL10?) {
        val frameStarted = System.nanoTime()
        val moving = Model3dCanvasBus.moving
        if (meshChanged) {
            meshChanged = false
            upload()
            wires.upload()
            // lines, boxes, pictures and the glow layer follow the shown parts too
            painter.release()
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
        // while turning, a slow model draws only its largest triangles (#1182)
        val coarse = moving && coarseCorners < opaqueCorners
        painter.packed(origin, extent)
        if (coarse) painter.draw(program, width, height, buffer, coarseCorners, coarseCorners, background)
        else painter.draw(program, width, height, buffer, corners, opaqueCorners, background)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        wires.draw(mvp) { toolsGl.clipUniforms(it, tools) }
        toolsGl.draw(mvp, tools)
        if (moving) fitFrameTime(frameStarted)
    }

    /**
     * While turning, keep frames near 30 per second: wait for the GPU, then draw fewer of the
     * largest triangles when the frame was slow, or more again when it was quick.
     */
    private fun fitFrameTime(started: Long) {
        GLES20.glFinish()
        val ms = (System.nanoTime() - started) / 1_000_000.0
        val drawn = minOf(coarseCorners, opaqueCorners)
        val next = when {
            ms > SLOW_FRAME_MS -> (drawn * (TARGET_FRAME_MS / ms)).toInt()
            ms < QUICK_FRAME_MS && coarseCorners < opaqueCorners -> (drawn * 1.5).toInt()
            else -> return
        }
        coarseCorners = (next.coerceAtLeast(MIN_COARSE_CORNERS) / 3) * 3
        if (coarseCorners >= opaqueCorners) coarseCorners = Int.MAX_VALUE
        if (!coarseLogged && coarseCorners < opaqueCorners) {
            coarseLogged = true
            Diag.event(DiagArea.Model3d, "model_3d_coarse", "frame_ms" to ms.toInt(), "corners" to coarseCorners, "of" to opaqueCorners)
        }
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
        const val TARGET_FRAME_MS = 30.0
        const val SLOW_FRAME_MS = 45.0
        const val QUICK_FRAME_MS = 15.0
        /** The coarsest a turning model gets: 20,000 triangles. */
        const val MIN_COARSE_CORNERS = 60_000
    }
}
