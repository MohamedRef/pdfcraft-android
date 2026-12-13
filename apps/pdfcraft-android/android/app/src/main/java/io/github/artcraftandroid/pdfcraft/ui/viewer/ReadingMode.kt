package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class ReaderPanel { Typography, Contents }

class ReaderState {
    var flow by mutableStateOf(false)
    var panel by mutableStateOf<ReaderPanel?>(null)
    var size by mutableFloatStateOf(18f)
    var spacing by mutableFloatStateOf(1.55f)
    var tracking by mutableFloatStateOf(0f)
    var resumeAfterSearch = false
    var page = -1
    var offset = 0
    fun reset() {
        size = 18f
        spacing = 1.55f
        tracking = 0f
    }
}

/** Keep even the lazy list's saved position and pending async work local to this tab. */
@Composable
fun ReadingModeContent(vm: AppViewModel, doc: OpenDocument, top: Dp, bottom: Dp, onTap: () -> Unit) {
    val engine = vm.engine ?: return
    key(doc, doc.info.generation, doc.reader.flow) {
        val source = remember { ReaderSource(engine, doc) }
        ReaderPages(vm, doc, source, top, bottom, onTap)
    }
}

@Composable
private fun ReaderPages(vm: AppViewModel, doc: OpenDocument, source: ReaderSource, top: Dp, bottom: Dp, onTap: () -> Unit) {
    val c = pdfColors
    val night = doc.controller.nightMode
    val palette = doc.controller.readingColors.takeIf { it.recolorsDocument }
    val paper = palette?.let { Color(it.background) } ?: if (night) Color(0xFF1E1E1E) else Color.White
    val ink = palette?.let { Color(it.text) } ?: if (night) Color(0xFFE6E6E6) else Color(0xFF1B1B1B)
    val reader = doc.reader
    val flow = reader.flow
    val start = (doc.pendingPage ?: doc.viewer.currentPage).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
    val list = rememberLazyListState(start, if (start == reader.page) reader.offset else 0)
    val scope = rememberCoroutineScope()
    val entries = outlineOf(vm, doc)
    val pageNow = list.firstVisibleItemIndex
    val section = remember(entries, pageNow) {
        entries?.let { it.getOrNull(outlineCurrent(it.map { entry -> entry.page?.toInt() }, pageNow))?.title }
    }
    val jump: (Int) -> Unit = { page ->
        reader.panel = null
        scope.launch { if (page in 0 until doc.pageCount) list.scrollToItem(page) }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (page, offset) ->
            if (vm.document === doc && page < doc.pageCount) {
                if (doc.pendingPage != page) doc.viewer.goToPage(page)
                doc.pendingPage = page
                reader.page = page
                reader.offset = offset
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(if (flow) paper else c.desk)) {
        // A short last chapter must still be addressable by the index and the page counter.
        val footer = if (doc.controller.barsVisible) 46.dp else 0.dp
        val lastHeight = (maxHeight - top - bottom - footer).coerceAtLeast(0.dp)
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().padding(bottom = bottom + footer).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (true) {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers == 0) break
                        if (fingers > 1) {
                            reader.size = (reader.size * event.calculateZoom()).coerceIn(10f, 40f)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { reader.size = if (reader.size > 30f) 14f else reader.size * 4f / 3f },
                )
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(top = top),
            verticalArrangement = Arrangement.spacedBy(if (flow) 0.dp else 4.dp),
        ) {
            items(doc.pageCount) { page ->
                val parts by produceState<List<ReadPart>?>(null, source, page) {
                    value = try {
                        source.read(page, flow)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        val info = doc.info.pages[page]
                        listOf(ReadPart(ReadBox(0f, 0f, info.width, info.height)))
                    }
                }
                val content = parts
                if (content == null) {
                    Box(Modifier.fillParentMaxHeight().fillMaxWidth().background(paper), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = c.accent)
                    }
                } else if (content.isNotEmpty()) {
                    val perFigure = remember(content) { readerFigureBudget(content.count { it.figure }) }
                    Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = if (page == doc.pageCount - 1) lastHeight else 0.dp).background(paper)
                        .padding(horizontal = 22.dp, vertical = if (flow) 8.dp else 18.dp)) {
                        if (page == 0 && flow) Spacer(Modifier.height(12.dp))
                        for ((i, part) in content.withIndex()) {
                            if (i > 0) Spacer(Modifier.height((reader.size * if (part.heading) 1.3f else .8f).dp))
                            if (part.figure) {
                                ReaderFigure(doc, page, part.box, content.size == 1, perFigure, ink, vm)
                            } else {
                                val scale = if (part.heading) 1.48f else 1f
                                Text(
                                    part.text, modifier = Modifier.fillMaxWidth(), color = ink,
                                    style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Content),
                                    fontSize = (reader.size * scale).sp,
                                    lineHeight = (reader.size * scale * if (part.heading) 1.3f else reader.spacing).sp,
                                    letterSpacing = (if (readingRtl(part.text)) 0f else reader.tracking).sp,
                                    fontWeight = if (part.heading || part.bold) FontWeight.SemiBold else FontWeight.Normal,
                                    fontStyle = if (part.italic) FontStyle.Italic else FontStyle.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (doc.controller.barsVisible && doc.pageCount > 0) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.surface)
                    .padding(bottom = bottom).height(footer).clickable { reader.panel = ReaderPanel.Contents }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(LucideIcons.List, stringResource(R.string.reader_contents), tint = c.accent, modifier = Modifier.size(18.dp))
                Text(section.orEmpty(), Modifier.weight(1f).padding(start = 10.dp, end = 12.dp), color = c.textSecondary, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.viewer_page_of, pageNow + 1, doc.pageCount),
                    color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
    ReaderPanels(vm, doc, pageNow, entries, jump)
}

@Composable
private fun ReaderFigure(doc: OpenDocument, page: Int, box: ReadBox, scan: Boolean, pixels: Int, ink: Color, vm: AppViewModel) {
    var failed by remember(page, box) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, page, box, pixels) {
        val scale = minOf(4f, 1200f / box.width, sqrt(pixels / (box.width * box.height)))
        val region = TileRect(
            (box.x * scale).toUInt(), (box.y * scale).toUInt(),
            (box.width * scale).toUInt().coerceAtLeast(1u), (box.height * scale).toUInt().coerceAtLeast(1u),
        )
        value = doc.images.renderRegion(page, scale, region)
        failed = value == null
    }
    if (!failed) {
        Box(Modifier.fillMaxWidth().aspectRatio((box.width / box.height).coerceIn(.3f, 8f))) {
            bitmap?.let { Image(it, stringResource(R.string.reader_image, page + 1), Modifier.fillMaxSize()) }
        }
    }
    if (scan || failed) {
        Text(
            stringResource(if (failed) R.string.reader_original else R.string.reader_scan),
            modifier = Modifier.fillMaxWidth().clickable {
                doc.viewer.goToPage(page)
                doc.pendingPage = page
                vm.settings.closeReadingMode(doc)
            }.padding(vertical = 12.dp), color = ink.copy(alpha = .75f), fontSize = 15.sp,
        )
    }
}
