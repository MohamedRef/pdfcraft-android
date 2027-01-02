package io.github.artcraftandroid.pdfcraft.ui.viewer


import androidx.compose.foundation.selection.selectable
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collect

import io.github.artcraftandroid.pdfcraft.engine.userMessage

import io.github.artcraftandroid.pdfcraft.engine.Engine

import io.github.artcraftandroid.pdfcraft.core.MobileException

import androidx.lifecycle.viewModelScope

import androidx.compose.runtime.snapshotFlow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.artcraftandroid.pdfcraft.ui.LocalUndo
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetHost
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.Job
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.minimumInteractiveComponentSize

/** A lasso selection as it was at document [generation]: its page, drafts and saved comments. */
private class LassoSelection(val page: Int, val drafts: List<InkStroke>, val saved: List<io.github.artcraftandroid.pdfcraft.core.CommentInfo>, val generation: Long)

/** A lasso that stays within this of where it started is a tap (#1218). */
private const val PASTE_TAP_DP = 8f

@Composable
internal fun DrawLayer(vm: AppViewModel, doc: OpenDocument) {
    // counted per stroke in the diagnostics log: a recomposition per pen move would be costly (#128)
    androidx.compose.runtime.SideEffect { InkLatency.stroke.recomposed() }
    // Drafts live with the document (#73): a save refused after Draw was left keeps them there.
    val drafts = doc.ink
    val strokes = drafts.strokes
    val edits = drafts.edits
    val undone = drafts.undone
    // Which of the document's undo steps this Draw session made (#78).
    val steps = remember(doc) { DrawUndoSteps() }
    var current by remember { mutableStateOf<InkStroke?>(null) }
    // a polygon or connected lines being placed point by point (#133), on one page
    val polyPoints = remember(doc) { mutableStateListOf<Offset>() }
    var polyPage by remember(doc) { mutableStateOf<Int?>(null) }
    LaunchedEffect(doc.controller.inkShapeMode) {
        polyPoints.clear()
        polyPage = null
    }
    var lassoPage by remember { mutableStateOf<Int?>(null) }
    val lassoPoints = remember { mutableStateListOf<Offset>() }
    val selected = remember { mutableStateListOf<InkStroke>() }
    // Saved drawings and shapes the lasso selected on lassoPage (moved, recoloured or deleted natively).
    val savedSelected = remember { mutableStateListOf<io.github.artcraftandroid.pdfcraft.core.CommentInfo>() }
    var moveAnchor by remember { mutableStateOf<Offset?>(null) }
    var moveOffset by remember { mutableStateOf(Offset.Zero) }
    val lassoDrag = remember { LassoDragDiag() }
    var moving by remember { mutableStateOf(false) }
    // The selection's resize or turn handle being dragged (#689): about [transformPivot] (page
    // points), from [transformFrom], by [transformScale] or [transformAngle] (degrees, clockwise as seen).
    var transformHandle by remember { mutableStateOf<LassoHandle?>(null) }
    var transformPivot by remember { mutableStateOf(Offset.Zero) }
    var transformFrom by remember { mutableStateOf(Offset.Zero) }
    var transformScale by remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    var transformAngle by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    // which side of the box the turn handle was taken on (#709), for the log
    var transformSide by remember { mutableStateOf(LassoTurnSide.Above) }
    // an empty spot the lasso tapped with something copied (#1218): Paste is offered there
    var pasteAt by remember(doc) { mutableStateOf<PagePoint?>(null) }
    fun endTransform() { transformHandle = null; transformScale = 1f; transformAngle = 0f }
    // the space being opened between written lines (#1422), and the one just opened until its page is drawn
    var space by remember(doc) { mutableStateOf<InkSpace?>(null) }
    var spaceLanding by remember(doc) { mutableStateOf<Pair<Int, InkSpacePreview>?>(null) }
    fun clearSelection() { space = null; selected.clear(); savedSelected.clear(); lassoPage = null; lassoPoints.clear(); moving = false; moveAnchor = null; moveOffset = Offset.Zero; pasteAt = null; endTransform() }
    /** Every selected outline in page points: draft stroke points and saved comments' rectangles. */
    fun selectionPaths(): List<List<Offset>> = selected.map { it.points.toList() } + savedSelected.mapNotNull { lassoRectOutline(it.rect) }
    // Worked out once per selection, not on every frame of a drag (#85): the points do not change
    // while the selection follows the pen, only moveOffset does.
    val selectionBounds by remember { androidx.compose.runtime.derivedStateOf { inkLassoBounds(selectionPaths()) } }
    val selectedSet by remember { androidx.compose.runtime.derivedStateOf { selected.toHashSet() } }
    /**
     * A Draw edit of the document; [steps] learns whether it became an undo step, and the drafts'
     * history where it belongs among theirs. [with] is what the same gesture did to the drafts.
     */
    fun documentEdit(name: String, args: Map<String, Any?>, with: DraftInkEdit? = null, settled: (Boolean) -> Unit = {}) {
        steps.started()
        var made = 0
        val below = edits.lastOrNull()
        // A refused edit or a no-op (an eraser that met no ink) answers without the document summary.
        vm.runTool(doc, name, args, onSettled = {
            steps.finished(made)
            if (made > 0) drafts.documentTook(with, below)
            settled(made > 0)
        }) { r -> if (r.has("doc")) made = 1 }
    }
    /** A change to the drafts is a step of their own history. */
    fun drafted(edit: DraftInkEdit): DraftInkEdit {
        edits.add(edit)
        undone.clear()
        steps.drafted()
        return edit
    }
    /**
     * An edit of the selected saved comments. [journal] makes the same change to the strokes the
     * crash journal keeps for them (#703); null when it changes nothing the journal keeps.
     */
    fun savedEdit(page: Int, extra: Map<String, Any?>, with: DraftInkEdit? = null, journal: ((InkSaveStroke) -> InkSaveStroke?)? = null) {
        val indices = savedSelected.map { it.index.toInt() + 1 }
        if (indices.isEmpty()) return
        val inkRects = savedSelected.filter { it.subtype == "Ink" }.map { it.rect }
        documentEdit("comments_edit_many", mapOf("page" to page + 1, "comments" to indices) + extra, with) { made ->
            if (made && journal != null && inkRects.isNotEmpty()) doc.inkJournal?.savedInkChanged(page, inkRects, journal)
        }
    }
    val prefs = vm.settings.toolPrefs
    // The finished drafts as one picture (#609), so a frame of writing does not fill every draft again.
    val draftPicture = remember(doc) { InkDraftPicture() }
    var canvasSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    fun pictureView() = InkPictureView(canvasSize.width, canvasSize.height, doc.viewer.zoom, doc.viewer.scrollX, doc.viewer.scrollY, doc.viewer.layout, doc.controller.nightMode)
    // not while the lasso holds strokes: a selection is drawn where it is being moved to
    fun pictureWanted() = prefs.penTuning.draftPicture && !moving && !doc.controller.lassoMode
    val pictureDensity = LocalDensity.current
    LaunchedEffect(doc) {
        // What the picture is of. A stroke being written, here or on the zoom pad, is left out, so
        // its samples ask for nothing.
        snapshotFlow {
            if (!pictureWanted()) null else {
                val writing = current
                Triple(pictureView(), (drafts.saving + strokes).filter { it !== writing && (it.dynamics == null || it.lifted) }.map(::inkDraftKey), writing != null)
            }
        }.collectLatest { wanted ->
            if (wanted == null) {
                draftPicture.clear()
                return@collectLatest
            }
            // never while the pen is down, and only once the page and the drafts have stood still
            if (wanted.third) return@collectLatest
            delay(INK_PICTURE_SETTLE_MS)
            draftPicture.update(wanted.first, wanted.second.map { it.stroke }, pictureDensity) { drawDraft(doc, it) }
        }
    }
    /** Drops a just-drawn draft stroke that turned out to be a gesture, without an undo step of its own. */
    fun dropGestureStroke(s: InkStroke) {
        strokes.remove(s)
        edits.removeAll { it is DraftInkEdit.Added && s in it.strokes }
    }
    /**
     * Smart pen gestures (#148), after lift only: a zig-zag deletes the ink under it, a straight
     * marker stroke over a text line highlights its words, a straight pen stroke just under a
     * line underlines them. Anything else stays the ink it was drawn as.
     */
    fun penGestureAfterLift(s: InkStroke) {
        val pts = s.points.toList()
        when (classifyPenGesture(pts)) {
            PenGesture.ScratchOut -> {
                if (!doc.commentsCurrent(s.page)) {
                    // an edit just before this is still under way: what is under the zig-zag is known after it
                    vm.viewModelScope.launch {
                        if (doc.awaitComments(s.page) && vm.document === doc && s in strokes) penGestureAfterLift(s)
                    }
                    return
                }
                val area = strokeBounds(pts).inflate(2f)
                val victims = strokes.filter { it !== s && it.page == s.page && scratchCovers(area, it.points.toList()) }
                val saved = doc.comments.filter {
                    it.page.toInt() == s.page && it.subtype == "Ink" && !it.locked && scratchCoversRect(area, it.rect)
                }
                PenDiag.gesture("scratch_out", if (victims.isEmpty() && saved.isEmpty()) "nothing_under" else "erased", victims.size, saved.size)
                if (victims.isEmpty() && saved.isEmpty()) return
                dropGestureStroke(s)
                val removed = if (victims.isEmpty()) null else {
                    val edit = DraftInkEdit.Removed(victims.map { strokes.indexOf(it) to it }.filter { it.first >= 0 })
                    applyDraftInkEdit(strokes, edit, forward = true)
                    drafted(edit)
                }
                if (saved.isNotEmpty()) {
                    documentEdit("comments_edit_many", mapOf("page" to s.page + 1, "comments" to saved.map { it.index.toInt() + 1 }, "delete" to true), removed) { made ->
                        // the crash journal drops the strokes it kept for them (#703)
                        if (made) doc.inkJournal?.savedInkChanged(s.page, saved.map { it.rect }) { null }
                    }
                }
                vm.tell(text(R.string.pen_gesture_scratched, victims.size + saved.size))
            }
            PenGesture.Line -> {
                val eng = vm.engine ?: return
                if (!doc.info.allowsAnnotation) {
                    PenDiag.gesture("line", "not_allowed")
                    return
                }
                val marker = s.appearance.style == InkStyle.Highlighter
                val y = pts.map { it.y }.average().toFloat()
                // An underline sits below its line: look for words a few points higher up.
                val probe = if (marker) 0f else 4f
                val start = PagePoint(s.page, pts.first().x, pts.first().y - probe)
                val end = PagePoint(s.page, pts.last().x, pts.last().y - probe)
                val color = Color(s.appearance.argb)
                val opacity = s.appearance.opacity
                vm.viewModelScope.launch {
                    val found = try { resolveMarkup(eng, doc, start, end, 3f, tap = false) } catch (_: MobileException) { null }
                    val line = found?.rects?.firstOrNull { r -> lineGestureMarkup(marker, y, minOf(r[1], r[3]), maxOf(r[1], r[3])) != null }
                    if (found == null || line == null) {
                        PenDiag.gesture("line", "no_text")
                        return@launch
                    }
                    val markup = lineGestureMarkup(marker, y, minOf(line[1], line[3]), maxOf(line[1], line[3])) ?: return@launch
                    // Committed meanwhile (Done): it is ink now, so leave it as drawn.
                    if (vm.document !== doc || s !in strokes) return@launch
                    val rects = found.rects.filter { r -> kotlin.math.abs((minOf(r[1], r[3]) + maxOf(r[1], r[3])) / 2f - (minOf(line[1], line[3]) + maxOf(line[1], line[3])) / 2f) < 1f }
                    // The stroke steps aside while the markup is made; it stays in the history,
                    // so Undo first brings the raw stroke back and a second Undo removes it.
                    val index = strokes.indexOf(s)
                    strokes.remove(s)
                    steps.started()
                    var made = 0
                    vm.runTool(doc, "comment_add", markupArgs(markup, s.page, rects, color, if (marker) opacity.coerceAtLeast(0.25f) else opacity, vm.settings.toolPrefs.author.ifBlank { null }),
                        onSettled = {
                            steps.finished(made)
                            PenDiag.gesture(if (marker) "line_highlight" else "line_underline", if (made > 0) "markup" else "failed")
                            if (made > 0) {
                                edits.add(DraftInkEdit.BecameMarkup(index, s, steps.own))
                                undone.clear()
                            } else if (s !in strokes) {
                                strokes.add(index.coerceIn(0, strokes.size), s)
                            }
                        }) { r -> if (r.has("doc")) made = 1 }
                }
            }
            PenGesture.None -> Unit
        }
    }
    // Capture appearance at pointer down. Every stroke is saved as its own annotation (#72).
    DisposableEffect(doc) {
        doc.commitTool = {
            val taken = drafts.takeForSaving()
            clearSelection()
            if (taken.isNotEmpty()) {
                // the pieces of a dashed or dotted line are one annotation, one group (#682)
                val strokeGroups = inkSaveStrokeGroups(
                    taken.map { s -> InkSaveStroke(s.page, s.appearance, s.points.toList(), s.scales.toList(), s.pressureSensitive, s.densities.toList(), s.group) },
                )
                val groups = strokeGroups.map { group -> inkSaveCommands(group) { argb -> Color(argb).hex() } }
                steps.started()
                val savedAt = android.os.SystemClock.uptimeMillis()
                // when each annotation was written in a lecture, not when it is saved: a group's by its first stroke
                val firsts = strokeGroups.runningFold(0) { n, group -> n + group.size }
                val written = groups.mapIndexed { i, commands -> taken[firsts[i]].let { s -> commands.map { WrittenInk(s.page, s.lecture) } } }
                // The drafts stay drawn until the engine has them; the ones it refuses stay drafts (#73).
                vm.runToolBatch(doc, "comment_add", groups, written) { applied ->
                    PenDiag.draftsSaved(taken.size, taken.sumOf { it.points.size }, groups.sumOf { it.size }, applied, android.os.SystemClock.uptimeMillis() - savedAt)
                    // the engine took the first [applied] groups: a dashed line is one group of many strokes (#682)
                    val savedStrokes = strokeGroups.take(applied).sumOf { it.size }
                    val kept = drafts.settle(taken, savedStrokes, { doc.pageGenerations.of(it) }, android.os.SystemClock.uptimeMillis())
                    // in the engine now, but not in the file until the next save (#680)
                    doc.inkJournal?.committed(taken.take(savedStrokes))
                    steps.finished(groups.take(applied).sumOf { it.size })
                    if (kept > 0) vm.inkKept(doc, kept)
                }
            }
        }
        doc.localUndo = LocalUndo(
            // Draw edits are local until committed. Then Undo goes on to the document's steps,
            // quietly for this session's own and announced for an older one (#78). A Draw edit
            // still running holds both until it is known whether it became a step.
            canUndo = { steps.idle && (edits.isNotEmpty() || doc.info.undo != null) },
            // with a Draw edit of its own on top, Undo takes that back, not the document's newest step (#635)
            ownSteps = { edits.lastOrNull().let { it != null && it !is DraftInkEdit.OfDocument } },
            canRedo = {
                steps.idle && (undone.isNotEmpty() || steps.canRedoDocument(doc.info.redo != null))
            },
            undo = undo@{
                if (!steps.idle) return@undo
                if (edits.isNotEmpty()) {
                    val edit = edits.removeAt(edits.lastIndex)
                    clearSelection()
                    if (edit is DraftInkEdit.BecameMarkup) {
                        // The markup must still be this session's newest step; otherwise only forget it.
                        val markupUndone = edit.ownStep == steps.own && doc.info.undo != null
                        PenDiag.gestureUndo(markupUndone)
                        if (!markupUndone) return@undo
                        steps.releaseOwn()
                        vm.undoDocument(doc, announce = false)
                    }
                    if (edit is DraftInkEdit.OfDocument) repeat(edit.steps) {
                        steps.releaseOwn()
                        vm.undoDocument(doc, announce = false)
                    }
                    applyDraftInkEdit(strokes, edit, forward = false)
                    undone.add(edit)
                } else if (doc.info.undo != null) {
                    clearSelection()
                    vm.undoDocument(doc, announce = steps.undo() == DrawUndoSteps.Route.Announced)
                }
            },
            redo = redo@{
                if (!steps.idle) return@redo
                if (!steps.redoesDocumentFirst() && undone.isNotEmpty()) {
                    val edit = undone.removeAt(undone.lastIndex)
                    clearSelection()
                    if (edit is DraftInkEdit.BecameMarkup) {
                        if (doc.info.redo == null) return@redo
                        steps.reclaimOwn()
                        vm.redoDocument(doc, announce = false)
                    }
                    if (edit is DraftInkEdit.OfDocument) {
                        if (doc.info.redo == null) return@redo
                        repeat(edit.steps) {
                            steps.reclaimOwn()
                            vm.redoDocument(doc, announce = false)
                        }
                    }
                    applyDraftInkEdit(strokes, edit, forward = true)
                    edits.add(edit)
                } else if (steps.canRedoDocument(doc.info.redo != null)) {
                    clearSelection()
                    vm.redoDocument(doc, announce = steps.redo() == DrawUndoSteps.Route.Announced)
                }
            },
        )
        onDispose {
            doc.localUndo = null
            vm.savedMarks.choosing = null
        }
    }
    // press and hold: where the finger has been still since, and when it last moved further
    var stillAt by remember { mutableStateOf(Offset.Zero) }
    var movedAt by remember { mutableStateOf(0L) }
    val slop = with(LocalDensity.current) { SNAP_SLOP.toPx() }
    // A stroke that follows the ruler or protractor is already straight or an arc: holding at
    // its end does not turn it into another shape (#150).
    var strokeGuided by remember(doc) { mutableStateOf(false) }
    // Smart pen gestures (#148): a closed loop held still at its end becomes a lasso on lift.
    var heldLoop by remember(doc) { mutableStateOf<InkStroke?>(null) }
    val loopHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(current) {
        val s = current ?: return@LaunchedEffect
        if (s.shapeMode != InkShapeMode.Freehand || s.appearance.style == InkStyle.Highlighter) return@LaunchedEffect
        while (true) {
            delay(50)
            val held = System.currentTimeMillis() - movedAt >= SNAP_HOLD_MS
            if (prefs.penGestures && !strokeGuided && held && heldLoop !== s && isClosedLoop(s.points.toList())) {
                heldLoop = s
                s.preview = null
                loopHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            }
            if (prefs.snapToShape && !strokeGuided && heldLoop !== s && s.preview == null && held) {
                s.preview = ShapeSnap.recognise(s.points.toList())?.outline()
            }
        }
    }
    var eraserPage by remember { mutableStateOf<Int?>(null) }
    val eraserPoints = remember { mutableStateListOf<Offset>() }
    /** Chunks of the current eraser gesture sent before lift, for the diagnostics log (#76). */
    val eraserChunks = remember { intArrayOf(0) }
    var eraserScreen by remember { mutableStateOf<Offset?>(null) }
    // Snapshot for the duration of a gesture: slider changes never resize an in-flight erase.
    var activeEraserRadius by remember { mutableFloatStateOf(prefs.eraserRadius) }
    var activeEraseWhole by remember { mutableStateOf(prefs.eraseWholeStrokes) }
    var activeEraseOnlyHighlights by remember { mutableStateOf(prefs.eraseOnlyHighlighter) }
    // Preview only: hovering never inserts annotation points or touches document history.
    var hoverPosition by remember(doc) { mutableStateOf<Offset?>(null) }
    var hoverEraser by remember(doc) { mutableStateOf(false) }
    var buttonHighlighter by remember(doc) { mutableStateOf(false) }
    val penTracker = remember(doc) { PenTracker() }
    var layerOrigin by remember(doc) { mutableStateOf(Offset.Zero) }
    // Ink latency (#128): the newest pen sample a Compose draw has not shown yet.
    val pendingInput = remember(doc) { PendingInput() }
    // The ruler (#150): screen-space, kept per document while it is open, never saved.
    val density = LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val rulerReach = with(density) { 24.dp.toPx() }
    var rulerEdge by remember(doc) { mutableStateOf<Int?>(null) }
    var layerSize by remember(doc) { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    // The live eraser (#521): the page without its erasable ink, shown along the eraser's path.
    var liveErase by remember(doc) { mutableStateOf<LiveErase?>(null) }
    // The gesture before's live view when a new gesture starts before that one's edit's page is
    // drawn: kept until then, so what it erased does not come back meanwhile (#655).
    var liveErasePrev by remember(doc) { mutableStateOf<LiveErase?>(null) }
    // The text markups on the eraser's page and those it has touched so far (#660): each goes
    // whole on lift, one undo step, whatever "Erase whole strokes" says (a markup has no part).
    var eraseMarkups by remember(doc) { mutableStateOf<List<ErasableMarkup>>(emptyList()) }
    val eraseMarkupHits = remember(doc) { mutableSetOf<List<Any?>>() }
    /**
     * The eraser touched down while the page's comments were still being read after the edit before
     * it: its live view and the text markups under it start once they are in.
     */
    var eraseUnread by remember(doc) { mutableStateOf(false) }
    fun touchMarkups(a: Offset, b: Offset) {
        for (m in eraseMarkups) if (m.key !in eraseMarkupHits && m.touched(a, b, activeEraserRadius)) eraseMarkupHits += m.key
    }
    /** Where the lasso's action buttons are, in this layer; touches there are theirs, not the page's. */
    var lassoMenuBounds by remember(doc) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val liveEraseScope = rememberCoroutineScope()
    LaunchedEffect(liveErase) {
        // gone once the edit's own page is drawn (or the edit changed nothing), at the latest after a few seconds
        val le = liveErase ?: return@LaunchedEffect
        untilEditDrawn(doc, le) { if (liveErase === le) liveErase = null }
    }
    LaunchedEffect(liveErasePrev) {
        val le = liveErasePrev ?: return@LaunchedEffect
        untilEditDrawn(doc, le) { if (liveErasePrev === le) liveErasePrev = null }
    }
    if (doc.controller.rulerOn && doc.controller.ruler == null && layerSize.width > 0f) {
        doc.controller.ruler = Ruler(
            Offset(layerSize.width / 2f, layerSize.height / 2f), 0f,
            halfWidth = with(density) { 34.dp.toPx() }, halfLength = maxOf(layerSize.width, layerSize.height) * 1.5f,
        )
    }
    val rulerTextMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    // The protractor (#150): arcs along its edge, whole-degree rays from its centre.
    if (doc.controller.protractorOn && doc.controller.protractor == null && layerSize.width > 0f) {
        doc.controller.protractor = Protractor(
            Offset(layerSize.width / 2f, layerSize.height * 0.6f), 0f,
            radius = minOf(with(density) { 150.dp.toPx() }, minOf(layerSize.width, layerSize.height) * 0.38f),
        )
    }
    var protractorSnap by remember(doc) { mutableStateOf<ProtractorSnap?>(null) }
    var rayDeg by remember(doc) { mutableStateOf<Float?>(null) }
    var arcStartDeg by remember(doc) { mutableStateOf(0f) }
    var protractorReadout by remember(doc) { mutableStateOf<Float?>(null) }
    // The zoom writing box (#130): a frame on the page, written in through a magnified pad.
    var padSize by remember(doc) { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    var overlayTarget by remember(doc) { mutableStateOf(0) }
    val padHeightPx = with(density) { ZOOM_PAD_HEIGHT.toPx() }
    val appRightToLeft = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    if (doc.controller.zoomBoxOn && doc.controller.zoomBox == null && padSize.width > 0f) {
        doc.viewer.screenToPage(Offset(layerSize.width / 2f, layerSize.height / 4f), nearest = true)?.let { at ->
            doc.viewer.pages.getOrNull(at.page)?.let { pg ->
                doc.controller.zoomBox = ZoomBox.start(at.page, pg.width, pg.height, at.y, padSize, prefs.zoomBoxRightToLeft ?: (doc.viewer.rightToLeft || appRightToLeft))
            }
        }
    }
    /**
     * A freehand stroke that starts beside the ruler follows its edge for the whole stroke; one
     * that starts on the protractor's arc follows the circle, and one from its centre is a ray.
     */
    fun rulerPoint(p: Offset): Offset {
        val outset = prefs.inkWidth * doc.viewer.pixelsPerPoint(current?.page ?: 0) / 2f
        rulerEdge?.let { edge -> return activeRuler(doc)?.project(p, edge, outset) ?: p }
        val pr = activeProtractor(doc) ?: return p
        return when (protractorSnap) {
            ProtractorSnap.Arc -> {
                protractorReadout = sweptAngle(arcStartDeg, pr.angleOf(p), protractorReadout ?: 0f)
                pr.projectArc(p, outset)
            }
            ProtractorSnap.Ray -> {
                // The ray's direction is fixed once the pen is clear of the centre.
                val deg = rayDeg ?: if ((p - pr.center).getDistance() > rulerReach) protractorRayAngle(pr.angleOf(p)).also { rayDeg = it } else null
                protractorReadout = deg
                if (deg == null) pr.center else pr.projectRay(p, deg)
            }
            null -> p
        }
    }
    val guardSizePx = with(LocalDensity.current) { prefs.palmGuardSizeDp.dp.toPx() }
    val buttonClick = remember(doc) { PenButtonClickDetector() }

    /**
     * Renders the page under its erasable ink for the gesture starting at [first] (#521); for the
     * whole-stroke eraser it also reads the page's saved strokes, to hide each one it touches (#655).
     */
    fun startLiveErase(page: Int, first: Offset) {
        // the gesture before, lifted, stays shown until its own edit's page is drawn (#655)
        liveErase?.takeIf { it.liftedGen != null }?.let { before ->
            liveErasePrev?.log("replaced", android.os.SystemClock.uptimeMillis())
            liveErasePrev = before
        }
        liveErase = null
        val hidden = erasableInk(doc.comments, page, activeEraseOnlyHighlights)
        if (hidden.isEmpty()) return
        val view = androidx.compose.ui.geometry.Rect(Offset.Zero, layerSize)
        val region = eraseRegion(page, doc.viewer.pageRectOnScreen(page), view, doc.viewer.pixelsPerPoint(page)) ?: return
        val startedAt = android.os.SystemClock.uptimeMillis()
        val le = LiveErase(region, activeEraserRadius, startedAt, activeEraseWhole)
        le.add(first)
        le.passed(first, startedAt)
        liveErase = le
        liveEraseScope.launch {
            val img = doc.images.renderHiding(page, region.scale, io.github.artcraftandroid.pdfcraft.core.TileRect(region.x.toUInt(), region.y.toUInt(), region.w.toUInt(), region.h.toUInt()), hidden)
            le.rendered(img, android.os.SystemClock.uptimeMillis())
        }
        if (le.whole) liveEraseScope.launch {
            // only the strokes this eraser may take are hidden as it touches them (#891)
            val strokes = doc.images.erasableStrokes(page)?.filter { it.index in hidden }
            le.strokesRead(strokes, android.os.SystemClock.uptimeMillis())
        }
    }

    /** Straighten lines (#569): the lifted highlighter [s] goes from where it began to where it ended. */
    fun straighten(s: InkStroke) {
        if (!inkStraightened(s, prefs.highlighterStraight)) return
        val line = listOf(s.points.first(), s.points.last())
        val scale = s.scales.firstOrNull() ?: 1f
        s.preview = null
        s.points.clear()
        s.points.addAll(line)
        s.pressureSensitive = false
        s.scales.clear()
        s.scales.addAll(listOf(scale, scale))
        s.matchDensities()
    }

    fun beginErase(p: Offset) {
        clearSelection()
        val at = doc.viewer.screenToPage(p) ?: return
        // Drafts are not saved first: the eraser cuts them here, at once, and the engine erases
        // only the saved ink. Saving first made the first erase after writing wait for every
        // stroke to be saved, seconds on a big document, with nothing erased meanwhile.
        current = null
        drafts.eraseBefore = strokes.toList()
        activeEraserRadius = prefs.eraserRadius
        activeEraseWhole = prefs.eraseWholeStrokes
        activeEraseOnlyHighlights = prefs.eraseOnlyHighlighter
        eraseDrafts(strokes, at.page, Offset(at.x, at.y), Offset(at.x, at.y), activeEraserRadius, activeEraseWhole, activeEraseOnlyHighlights)
        eraseMarkupHits.clear()
        eraseMarkups = erasableMarkups(doc.comments, at.page, activeEraseOnlyHighlights)
        touchMarkups(Offset(at.x, at.y), Offset(at.x, at.y))
        eraserPage = at.page
        activeEraserRadius = prefs.eraserRadius
        eraserScreen = p
        eraserPoints.clear()
        eraserPoints.add(Offset(at.x, at.y))
        eraserChunks[0] = 0
        eraseUnread = !doc.commentsCurrent(at.page)
        // the live view rubs out what is under the eraser, or hides each saved stroke it touches (#655)
        startLiveErase(at.page, Offset(at.x, at.y))
    }

    fun moveErase(p: Offset) {
        val page = eraserPage ?: return
        // Unclamped: an eraser that leaves the page is not dragged along its edge (#75).
        val at = doc.viewer.screenToPageUnclamped(page, p) ?: return
        eraserScreen = p
        if (eraseUnread && doc.commentsCurrent(page)) {
            // they are in now: take up the gesture's path so far
            eraseUnread = false
            val path = eraserPoints.toList()
            eraseMarkups = erasableMarkups(doc.comments, page, activeEraseOnlyHighlights)
            for (i in path.indices) touchMarkups(path[maxOf(i - 1, 0)], path[i])
            if (path.isNotEmpty() && liveErase?.takeIf { it.liftedGen == null } == null) {
                startLiveErase(page, path.first())
                val now = android.os.SystemClock.uptimeMillis()
                liveErase?.takeIf { it.region.page == page && it.liftedGen == null }?.let { le -> path.drop(1).forEach { le.add(it); le.passed(it, now) } }
            }
        }
        eraserPoints.lastOrNull()?.let { from ->
            eraseDrafts(strokes, page, from, Offset(at.x, at.y), activeEraserRadius, activeEraseWhole, activeEraseOnlyHighlights)
            touchMarkups(from, Offset(at.x, at.y))
        }
        val live = liveErase?.takeIf { it.region.page == page && it.liftedGen == null }
        live?.add(Offset(at.x, at.y))
        val before = eraserPoints.lastOrNull()
        appendEraserPoint(eraserPoints, Offset(at.x, at.y), activeEraserRadius)?.let { chunk ->
            // A very long gesture erases its finished part now; the rest follows on lift (#76).
            eraserChunks[0]++
            val radius = activeEraserRadius
            documentEdit("comment_erase", inkEraseCommand(page, chunk, radius.toDouble(), activeEraseWhole, activeEraseOnlyHighlights)) { made ->
                if (made) eraseTouchesJournal(doc, page, chunk, radius)
            }
        }
        // the whole-stroke eraser tests each step of the path the edit gets, as the edit will (#655)
        eraserPoints.lastOrNull()?.takeIf { it != before }?.let { live?.passed(it, android.os.SystemClock.uptimeMillis()) }
    }

    fun cancelErase() {
        // a cancelled gesture erases nothing: the page under the ink must not stay shown, and the drafts come back
        drafts.cancelErase()
        liveErase?.takeIf { it.liftedGen == null }?.let { it.log("cancelled", android.os.SystemClock.uptimeMillis()); liveErase = null }
        eraserPage = null
        eraserScreen = null
        eraserPoints.clear()
        eraseMarkupHits.clear()
        eraseMarkups = emptyList()
        eraseUnread = false
    }

    /** Deletes the text markups with [keys] on [page], as they are placed there now (#660). */
    fun eraseMarkupsAt(page: Int, keys: Set<List<Any?>>, cut: DraftInkEdit?) {
        val markups = markupIndicesNow(doc.comments, page, keys).sortedDescending()
        if (markups.isEmpty()) return
        MarkupDiag.markupsErased(doc, markups.size)
        documentEdit("comments_edit_many", mapOf("page" to page + 1, "comments" to markups.map { it + 1 }, "delete" to true), cut)
    }

    fun finishErase(p: Offset) {
        val page = eraserPage ?: return
        moveErase(p)
        val path = eraserPoints.toList()
        val radius = activeEraserRadius
        // the drafts the eraser cut and the saved ink under the same path are one undo step
        val cut = drafts.eraseBefore?.let { before ->
            val after = strokes.toList()
            if (after != before) drafted(DraftInkEdit.Erased(before, after)) else null
        }
        drafts.eraseBefore = null
        // the text markups it touched go whole, before the ink: removing them first keeps the
        // ink's indices, and the ink eraser finds its own (#660)
        val hits = eraseMarkupHits.toSet()
        val known = doc.commentsCurrent(page)
        if (known) eraseMarkupsAt(page, hits, cut)
        else {
            // An edit before this one is still under way, so a markup's place on the page may be
            // another comment's by the time this reaches the engine: found again once it is done.
            val unread = eraseUnread
            val onlyHighlights = activeEraseOnlyHighlights
            if (hits.isNotEmpty() || unread) {
                steps.started()
                vm.viewModelScope.launch {
                    try {
                        if (doc.awaitComments(page) && vm.document === doc) {
                            eraseMarkupsAt(page, if (unread) hits + markupsOnPath(erasableMarkups(doc.comments, page, onlyHighlights), path, radius) else hits, cut)
                        }
                    } finally { steps.finished(0) }
                }
            }
        }
        // the engine only has saved ink to erase, and ink still being saved; when the page's
        // comments are not read yet it is asked all the same, and answers "nothing" at no cost
        val savedInk = !known || erasableInk(doc.comments, page, activeEraseOnlyHighlights).isNotEmpty() || drafts.saving.any { it.page == page }
        // the live view stays until the edit's page is drawn (#521)
        val le = liveErase?.takeIf { it.region.page == page }?.also {
            it.liftedGen = doc.pageGenerations.of(page)
            it.liftedAt = android.os.SystemClock.uptimeMillis()
        }
        if (le != null) liveErase = null
        cancelErase()
        if (le != null) liveErase = le
        logEraseGesture(path.size, eraserChunks[0], radius)
        if (path.isNotEmpty() && savedInk) {
            // One native Edit::Batch per gesture, including freehand marker Ink.
            val radius = activeEraserRadius
            documentEdit("comment_erase", inkEraseCommand(page, path, radius.toDouble(), activeEraseWhole, activeEraseOnlyHighlights), cut) { made ->
                if (made) eraseTouchesJournal(doc, page, path, radius)
                // nothing erased (or the edit failed): nothing changes on the page, so the live
                // view goes now, also when a newer gesture has started meanwhile (#655)
                if (!made && le != null && (liveErase === le || liveErasePrev === le)) {
                    le.log("nothing_erased", android.os.SystemClock.uptimeMillis())
                    if (liveErase === le) liveErase = null else liveErasePrev = null
                }
            }
        } else if (le != null) liveErase = null
    }

    // what was selected when a new loop began: a second finger makes the touch a zoom, and it comes back
    val lassoBefore = remember(doc) { arrayOfNulls<LassoSelection>(1) }
    fun beginLasso(p: Offset) {
        lassoBefore[0] = null
        val at = doc.viewer.screenToPage(p) ?: run { clearSelection(); return }
        val existing = lassoPage
        if (existing == at.page && (selected.isNotEmpty() || savedSelected.isNotEmpty())) {
            val b = selectionBounds
            // a handle first (#689): the resize handle is a corner of the box, which a move would take
            val perPt = doc.viewer.pixelsPerPoint(at.page).takeIf { it > 0f } ?: 1f
            val turnOffset = LASSO_TURN_HANDLE_DP * density.density / perPt
            // the turn handle where it is drawn: beside or below the box where above is hidden (#709)
            val room = lassoTurnRoom(doc, at.page, layerSize, padHeightPx, lassoMenuBounds, density.density)
            val handle = b?.let { lassoHandleAt(it, Offset(at.x, at.y), LASSO_HANDLE_SLOP_DP * density.density / perPt, turnOffset, room) }
            if (b != null && handle != null) {
                transformHandle = handle
                transformPivot = lassoPivot(b, handle)
                transformFrom = lassoHandlePosition(b, handle, turnOffset, room)
                transformSide = lassoTurnSpot(b, turnOffset, room).side
                transformScale = 1f
                transformAngle = 0f
                return
            }
            if (b?.contains(Offset(at.x, at.y), 6f) == true) {
                moving = true
                moveAnchor = Offset(at.x, at.y)
                moveOffset = Offset.Zero
                return
            }
        }
        if (existing != null && (selected.isNotEmpty() || savedSelected.isNotEmpty())) {
            lassoBefore[0] = LassoSelection(existing, selected.toList(), savedSelected.toList(), doc.info.generation.toLong())
        }
        clearSelection()
        lassoPage = at.page
        addInkLassoPoint(lassoPoints, Offset(at.x, at.y))
    }

    fun moveLasso(p: Offset) {
        val page = lassoPage ?: return
        val at = doc.viewer.screenToPageOf(page, p) ?: return
        val point = Offset(at.x, at.y)
        when (transformHandle) {
            LassoHandle.Resize -> { transformScale = lassoResizeScale(transformPivot, transformFrom, point); return }
            LassoHandle.Turn -> { transformAngle = lassoTurnAngle(transformPivot, transformFrom, point); return }
            null -> Unit
        }
        if (moving) {
            val anchor = moveAnchor ?: return
            val pageSize = doc.viewer.pages.getOrNull(page) ?: return
            moveOffset = lassoDrag.time {
                boundedInkLassoMove(
                    selectionBounds,
                    point - anchor,
                    pageSize.width,
                    pageSize.height,
                )
            }
        } else {
            addInkLassoPoint(lassoPoints, point)
        }
    }

    /** The saved comments of [page] that the lasso can take. */
    fun lassoTargets(page: Int): List<io.github.artcraftandroid.pdfcraft.core.CommentInfo> =
        doc.comments.filter { it.page.toInt() == page && !it.hidden && savedLassoTarget(it.subtype, it.locked, it.fillSign, it.replyTo) }

    /**
     * Selects the drafts and saved comments [polygon] (page points on [page]) encloses or crosses;
     * [inkLines] are the page's saved drawings' lines, when they were needed and could be read.
     */
    fun selectInLoop(page: Int, polygon: List<Offset>, inkLines: List<ErasableInkStroke>?) {
        selected.clear()
        savedSelected.clear()
        if (polygon.size >= 3) {
            selected.addAll(strokes.filter { it.page == page && inkLassoHitsStroke(polygon, it.points.toList()) })
            savedSelected.addAll(
                lassoTargets(page).filter { inkLassoHitsSaved(polygon, it, inkLines) },
            )
        }
        if (selected.isEmpty() && savedSelected.isEmpty()) clearSelection()
        else lassoPoints.clear()
    }

    /** Selects every draft and saved comment on [page] that the lasso can take (#1271). */
    fun selectAllOnPage(page: Int) {
        if (!doc.commentsCurrent(page)) {
            // an edit just before this is still under way: what is on the page is known after it (#1250)
            vm.viewModelScope.launch {
                if (doc.awaitComments(page) && vm.document === doc && doc.controller.lassoMode) selectAllOnPage(page)
            }
            return
        }
        clearSelection()
        selected.addAll(strokes.filter { it.page == page })
        savedSelected.addAll(lassoTargets(page))
        if (selected.isNotEmpty() || savedSelected.isNotEmpty()) lassoPage = page
        PenDiag.lassoClip("select_all", selected.size, savedSelected.size)
    }

    /**
     * The handle was let go (#689): drafts are replaced by turned and scaled copies (one Undo step),
     * saved comments are turned and scaled by the engine (one undo step); rectangles, ovals, text
     * and stamps are scaled but not turned.
     */
    fun finishTransform(page: Int, handle: LassoHandle) {
        val scale = if (handle == LassoHandle.Resize) transformScale else 1f
        val angle = if (handle == LassoHandle.Turn) transformAngle else 0f
        val pivot = transformPivot
        val side = if (handle == LassoHandle.Turn) transformSide.name.lowercase() else null
        endTransform()
        if (kotlin.math.abs(scale - 1f) < 1e-3f && kotlin.math.abs(angle) < 0.05f) return
        val draftCount = selected.size
        val savedCount = savedSelected.size
        val turned = if (selected.isEmpty()) null else {
            val before = strokes.toList()
            val changed = selected.associateWith { lassoTransformedDraft(it, pivot, scale, angle) }
            // the eraser's edit: every draft before and after, so Undo puts the old ones back
            val edit = DraftInkEdit.Erased(before, before.map { changed[it] ?: it })
            applyDraftInkEdit(strokes, edit, forward = true)
            selected.clear()
            selected.addAll(changed.values)
            drafted(edit)
        }
        var notTurned = 0
        if (savedSelected.isNotEmpty()) {
            val targets = if (angle != 0f) savedSelected.filter { it.subtype in LASSO_TURNABLE_SUBTYPES } else savedSelected.toList()
            notTurned = savedSelected.size - targets.size
            if (targets.isNotEmpty()) {
                val inkRects = targets.filter { it.subtype == "Ink" }.map { it.rect }
                documentEdit("comments_edit_many", mapOf(
                    "page" to page + 1, "comments" to targets.map { it.index.toInt() + 1 },
                    "transform" to listOf(pivot.x.toDouble(), pivot.y.toDouble(), scale.toDouble(), angle.toDouble()),
                ), turned) { made ->
                    // the crash journal turns and scales the strokes it keeps for them the same way (#703)
                    if (made && inkRects.isNotEmpty()) doc.inkJournal?.savedInkChanged(page, inkRects) { s -> lassoTransformedSaved(s, pivot, scale, angle) }
                }
            }
            // their rectangles refresh with the document, so the saved part of the selection ends here
            savedSelected.clear()
            if (selected.isEmpty()) lassoPage = null
            if (notTurned > 0) vm.tell(text(R.string.ink_lasso_not_turned))
        }
        PenDiag.lassoTransform(handle.name.lowercase(), scale, angle, draftCount, savedCount, notTurned, side)
    }

    /** The lasso's selection as a clip (#1218); null when a saved comment can't be copied. */
    suspend fun clipOf(page: Int, drafts: List<InkStroke>, saved: List<io.github.artcraftandroid.pdfcraft.core.CommentInfo>): InkClip? {
        val copies = copiedDrafts(drafts, page)
        val savedPaths = saved.mapNotNull { lassoRectOutline(it.rect) }
        val bounds = inkLassoBounds(copies.map { it.points.toList() } + savedPaths) ?: return null
        val savedBounds = inkLassoBounds(savedPaths)
        val xfdf = if (saved.isEmpty()) null else try {
            val eng = vm.engine ?: return null
            eng.tool("comments_copy", mapOf("doc" to doc.id, "comments" to saved.map { listOf(page + 1, it.index.toInt() + 1) })).optString("xfdf").ifEmpty { return null }
        } catch (e: MobileException) {
            vm.fail(e.userMessage)
            return null
        }
        return InkClip(copies, xfdf, bounds, savedBounds?.let { Offset((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }, saved.size)
    }

    /** Puts [clip] on [page] with its middle at [at]: the drafts and the saved comments are one Undo step. */
    fun placeClip(clip: InkClip, page: Int, at: Offset) {
        val size = doc.viewer.pages.getOrNull(page) ?: return
        clearSelection()
        val by = inkPasteOffset(clip.bounds, at, size.width, size.height)
        val pasted = if (clip.strokes.isEmpty()) null else {
            val added = copiedDrafts(clip.strokes, page, by)
            val now = vm.noteTaking.lectureNow(doc)
            added.forEach { it.lecture = now }
            val edit = DraftInkEdit.Added(added)
            applyDraftInkEdit(strokes, edit, forward = true)
            // selected, so they can be dragged into place at once
            if (clip.xfdf == null) {
                lassoPage = page
                selected.addAll(added)
            }
            drafted(edit)
        }
        val center = clip.savedCenter
        if (clip.xfdf != null && center != null) {
            documentEdit("comments_paste", mapOf("page" to page + 1, "xfdf" to clip.xfdf, "at" to listOf((center.x + by.x).toDouble(), (center.y + by.y).toDouble())), pasted)
        }
    }

    fun copySelection(duplicate: Boolean) {
        val page = lassoPage ?: return
        val picked = selected.toList()
        val saved = savedSelected.toList()
        vm.viewModelScope.launch {
            val clip = clipOf(page, picked, saved) ?: return@launch
            PenDiag.lassoClip(if (duplicate) "duplicate" else "copy", picked.size, saved.size)
            if (duplicate) {
                // the document may have been left while the engine copied
                if (vm.document === doc && doc.controller.lassoMode) placeClip(clip, page, clip.center + Offset(INK_DUPLICATE_STEP_PT, INK_DUPLICATE_STEP_PT))
            } else {
                vm.commenting.inkClip = clip
                clearSelection()
                vm.tell(text(R.string.ink_lasso_copied))
            }
        }
    }

    /** Keeps the lasso's selection for every file (#1424). */
    fun saveSelection() {
        val page = lassoPage ?: return
        val picked = selected.toList()
        val saved = savedSelected.toList()
        vm.viewModelScope.launch {
            val clip = clipOf(page, picked, saved) ?: return@launch
            if (vm.document === doc) clearSelection()
            vm.savedMarks.saveDrawing(doc, page, clip)
        }
    }

    /** Puts a saved drawing or stamp where the lasso tapped, as one undo step. */
    fun placeSaved(mark: io.github.artcraftandroid.pdfcraft.engine.SavedMark, spot: PagePoint) {
        clearSelection()
        vm.viewModelScope.launch {
            val edit = vm.savedMarks.edit(doc, mark, spot.page, spot.x, spot.y) ?: return@launch
            if (vm.document === doc) documentEdit(edit.tool, edit.args)
        }
    }

    /** Selects what the finished [loop] on [page] encloses; a tap on nothing offers Paste and Select all. */
    fun selectLoop(page: Int, loop: List<Offset>, inkLines: List<ErasableInkStroke>?) {
        // How long finding what a loop encloses takes on the phone (#85).
        io.github.artcraftandroid.pdfcraft.engine.Diag.measure(
            io.github.artcraftandroid.pdfcraft.engine.DiagArea.Ink, "lasso_select",
            "points" to loop.size, "drafts" to strokes.size, "saved_comments" to doc.comments.size,
        ) { selectInLoop(page, loop, inkLines) }
        // a tap on an empty spot offers Paste there (#1218), and Select all of the page (#1271)
        val tapped = loop.firstOrNull()
        if ((vm.commenting.inkClip != null || vm.savedMarks.marks.isNotEmpty() || strokes.any { it.page == page } || lassoTargets(page).isNotEmpty()) && selected.isEmpty() && savedSelected.isEmpty() && tapped != null) {
            val reach = PASTE_TAP_DP * density.density / (doc.viewer.pixelsPerPoint(page).takeIf { it > 0f } ?: 1f)
            if (loop.all { (it - tapped).getDistance() <= reach }) pasteAt = PagePoint(page, tapped.x, tapped.y)
        }
        if (io.github.artcraftandroid.pdfcraft.engine.Diag.enabled()) {
            io.github.artcraftandroid.pdfcraft.engine.Diag.event(
                io.github.artcraftandroid.pdfcraft.engine.DiagArea.Ink, "lasso_selected",
                "strokes" to selected.size, "saved" to savedSelected.size,
            )
        }
    }

    /**
     * Calls [select] once what the finished [loop] on [page] encloses can be told: after an edit
     * still under way, when the page's comments are read again (never by places on the page that may
     * have changed), and with the lines of the saved drawings the loop reaches. At once when there
     * is nothing to wait for; not at all when the loop is given up meanwhile.
     */
    fun whenLoopKnown(page: Int, loop: List<Offset>, select: (List<ErasableInkStroke>?) -> Unit) {
        fun reachesInk() = lassoTargets(page).any { it.subtype == "Ink" && inkLassoHitsRect(loop, it.rect) }
        if (doc.commentsCurrent(page) && !reachesInk()) return select(null)
        vm.viewModelScope.launch {
            fun wanted() = vm.document === doc && doc.controller.lassoMode && lassoPage == page && lassoPoints.toList() == loop
            while (doc.awaitComments(page) && wanted()) {
                val read = doc.info.generation
                val lines = if (reachesInk()) doc.images.erasableStrokes(page) else null
                if (!wanted()) return@launch
                // an edit that ended while they were read moved them: read again
                if (doc.info.generation == read && doc.commentsCurrent(page)) return@launch select(lines)
            }
        }
    }

    fun finishLasso(p: Offset) {
        lassoBefore[0] = null
        val page = lassoPage ?: return
        moveLasso(p)
        transformHandle?.let { handle ->
            finishTransform(page, handle)
            return
        }
        if (moving) {
            lassoDrag.end(selected.size, savedSelected.size, moveOffset != Offset.Zero)
            if (moveOffset != Offset.Zero) {
                val moved = if (selected.isEmpty()) null else {
                    val edit = DraftInkEdit.Moved(selected.toList(), moveOffset)
                    applyDraftInkEdit(strokes, edit, forward = true)
                    drafted(edit)
                }
                // Saved comments move natively, all in one undo step; their rectangles refresh
                // with the document, so the saved part of the selection ends here.
                if (savedSelected.isNotEmpty()) {
                    val by = moveOffset
                    savedEdit(page, mapOf("move" to listOf(by.x.toDouble(), by.y.toDouble())), moved) { s -> s.copy(points = s.points.map { it + by }) }
                    savedSelected.clear()
                    if (selected.isEmpty()) lassoPage = null
                }
            }
            moving = false
            moveAnchor = null
            moveOffset = Offset.Zero
            return
        }
        val loop = lassoPoints.toList()
        whenLoopKnown(page, loop) { selectLoop(page, loop, it) }
    }


    val spaceScope = rememberCoroutineScope()
    LaunchedEffect(doc.controller.spaceMode) {
        clearSelection()
        if (doc.controller.spaceMode) vm.tell(text(R.string.ink_space_hint))
    }
    LaunchedEffect(spaceLanding) {
        val (page, shown) = spaceLanding ?: return@LaunchedEffect
        // gone once the edit's own page is drawn, at the latest after a few seconds
        while ((doc.images.latestBase(page)?.key?.gen ?: Long.MIN_VALUE) <= shown.liftedGen && android.os.SystemClock.uptimeMillis() - shown.liftedAt < 5_000) delay(32)
        spaceLanding = null
    }

    /** What [s] moves as the page is now; null when it can't be read. */
    suspend fun planSpace(s: InkSpace): InkSpacePlan? {
        if (!doc.awaitComments(s.page) || vm.document !== doc) return null
        val size = doc.viewer.pages.getOrNull(s.page) ?: return null
        val reach = INK_SPACE_REACH_DP * density.density / (doc.viewer.pixelsPerPoint(s.page).takeIf { it > 0f } ?: 1f)
        return inkSpacePlan(s.startY, strokes.filter { it.page == s.page }, lassoTargets(s.page), size.height, reach, doc.info.generation.toLong())
    }

    /** Says once that the page has no more room. */
    fun sayFull(s: InkSpace) {
        if (!s.full || s.saidFull) return
        s.saidFull = true
        vm.tell(text(R.string.ink_space_full))
    }

    /** The finger is up and [plan] is what is on the page: drafts and saved comments move as one Undo step. */
    fun openSpace(s: InkSpace, plan: InkSpacePlan) {
        s.plan = plan
        sayFull(s)
        val by = s.by
        if (by < INK_SPACE_MIN_PT || plan.isEmpty) return
        PenDiag.space(by, plan.drafts.size, plan.saved.size, s.full, s.preview != null)
        val down = Offset(0f, by)
        val moved = if (plan.drafts.isEmpty()) null else {
            val edit = DraftInkEdit.Moved(plan.drafts, down)
            applyDraftInkEdit(strokes, edit, forward = true)
            drafted(edit)
        }
        if (plan.saved.isEmpty()) return
        val landing = s.preview?.let { shown ->
            shown.by = by
            shown.liftedGen = doc.pageGenerations.of(s.page)
            shown.liftedAt = android.os.SystemClock.uptimeMillis()
            s.page to shown
        }
        spaceLanding = landing
        val inkRects = plan.saved.filter { it.subtype == "Ink" }.map { it.rect }
        documentEdit("comments_edit_many", mapOf(
            "page" to s.page + 1, "comments" to plan.saved.map { it.index.toInt() + 1 }, "move" to listOf(0.0, by.toDouble()),
        ), moved) { made ->
            if (made && inkRects.isNotEmpty()) doc.inkJournal?.savedInkChanged(s.page, inkRects) { k -> k.copy(points = k.points.map { it + down }) }
            if (!made && spaceLanding === landing) spaceLanding = null
        }
    }

    fun beginSpace(p: Offset) {
        clearSelection()
        val at = doc.viewer.screenToPage(p) ?: return
        val s = InkSpace(at.page, at.y)
        space = s
        // at once when the page's comments are known, else after the edit under way
        spaceScope.launch {
            val plan = planSpace(s)
            if (space !== s || s.lifted) return@launch
            if (plan == null || plan.isEmpty) {
                space = null
                if (plan != null) vm.tell(text(R.string.ink_space_nothing_below))
                return@launch
            }
            s.plan = plan
            sayFull(s)
            val shown = inkSpacePreview(doc, s.page, plan, layerSize)
            if (space === s && s.plan === plan) s.preview = shown
        }
    }

    fun moveSpace(p: Offset) {
        val s = space ?: return
        s.dragTo((doc.viewer.screenToPageOf(s.page, p) ?: return).y)
        sayFull(s)
    }

    fun finishSpace(p: Offset) {
        moveSpace(p)
        val s = space ?: return
        s.lifted = true
        space = null
        val plan = s.plan
        if (plan != null && plan.generation == doc.info.generation.toLong() && doc.commentsCurrent(s.page) && strokes.containsAll(plan.drafts)) {
            openSpace(s, plan)
            return
        }
        // an edit just before this is still under way, or changed the page: what is below is known after it
        s.preview = null
        steps.started()
        vm.viewModelScope.launch {
            try {
                planSpace(s)?.let { openSpace(s, it) }
            } finally { steps.finished(0) }
        }
    }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { layerSize = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }
            .onGloballyPositioned { layerOrigin = it.positionInRoot() }
            .pointerInput(doc) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.firstOrNull { it.type == PointerType.Stylus || it.type == PointerType.Eraser }
                            ?.let {
                                penTracker.seen(it.position, it.uptimeMillis)
                                doc.controller.penInRoot.seen(layerOrigin + it.position, it.uptimeMillis)
                            }
                        val hoverPen = event.changes.firstOrNull { !it.pressed && it.type == PointerType.Stylus }
                        if (event.type == PointerEventType.Press || event.type == PointerEventType.Exit || hoverPen == null) {
                            buttonClick.reset()
                        } else if (buttonClick.hover(event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed, hoverPen.uptimeMillis)) {
                            // A side-button click while hovering, with no stroke (#144).
                            PenDiag.penButtonClick(prefs.penButtonClick)
                            when (prefs.penButtonClick) {
                                PenButtonClick.Undo -> vm.undo(doc)
                                PenButtonClick.TogglePens -> {
                                    prefs.togglePreviousPen()
                                    doc.controller.eraserMode = false
                                    doc.controller.lassoMode = false
                                }
                                PenButtonClick.None -> Unit
                            }
                        }
                        when (event.type) {
                            PointerEventType.Exit, PointerEventType.Press, PointerEventType.Release -> hoverPosition = null
                            PointerEventType.Enter, PointerEventType.Move -> {
                                val pen = event.changes.firstOrNull {
                                    !it.pressed && (it.type == PointerType.Stylus || it.type == PointerType.Eraser)
                                }
                                // Do not treat finger motion or a pressed stylus as a hover event.
                                hoverPosition = pen?.position?.takeIf { it.x.isFinite() && it.y.isFinite() }
                                hoverEraser = pen?.type == PointerType.Eraser
                            }
                        }
                    }
                }
            }
            .toolGestures(
            doc,
            penOnly = prefs.stylusOnly,
            onMultiFingerTap = if (prefs.multiFingerUndo) ({ fingers ->
                if (fingers == 2) vm.undo(doc) else if (fingers == 3) vm.redo(doc)
            }) else null,
            onDown = { p, pressure, isStylus ->
                pendingInput.clear()
                if (doc.controller.inkEyedropper) {
                    doc.controller.inkEyedropper = false
                    val at = doc.viewer.screenToPage(p) ?: return@toolGestures
                    val scale = doc.viewer.pixelsPerPoint(at.page).takeIf { it.isFinite() && it > 0f } ?: 1f
                    val picked = eyedropperColor(
                        strokes.filter { it.page == at.page }.map { EyedropperStroke(it.points.toList(), it.appearance.width / 2f, it.appearance.argb or 0xFF000000.toInt()) },
                        doc.comments.filter { it.page.toInt() == at.page && it.color != null }
                            .map { EyedropperTarget(it.rect, it.color!!.toInt(), it.subtype == "Ink") },
                        Offset(at.x, at.y),
                        tolerance = 12f / scale,
                    )
                    PenDiag.eyedropper(picked != null)
                    if (picked != null) {
                        prefs.setColor(StyledTool.Ink, Color(picked))
                        vm.tell(text(R.string.ink_eyedropper_picked, "#%06X".format(picked and 0xFFFFFF)))
                    } else vm.tell(text(R.string.ink_eyedropper_none))
                    return@toolGestures
                }
                if (doc.controller.spaceMode) {
                    beginSpace(p)
                    return@toolGestures
                }
                if (doc.controller.lassoMode) {
                    beginLasso(p)
                    return@toolGestures
                }
                if (doc.controller.eraserMode) {
                    beginErase(p)
                    return@toolGestures
                }
                clearSelection()
                // a polygon's points are placed on lift, one tap each
                if (doc.controller.inkShapeMode.isTapped) return@toolGestures
                rulerEdge = if (doc.controller.inkShapeMode == InkShapeMode.Freehand) activeRuler(doc)?.snapEdge(p, rulerReach) else null
                protractorSnap = if (rulerEdge == null && doc.controller.inkShapeMode == InkShapeMode.Freehand) activeProtractor(doc)?.snapAt(p, rulerReach) else null
                rayDeg = null
                protractorReadout = null
                activeProtractor(doc)?.let { arcStartDeg = it.angleOf(p) }
                strokeGuided = rulerEdge != null || protractorSnap != null
                val at = doc.viewer.screenToPage(rulerPoint(p)) ?: return@toolGestures
                stillAt = p
                movedAt = System.currentTimeMillis()
                // Holding the side button can draw with the highlighter for this stroke only (#144).
                val inkStyle = if (buttonHighlighter) InkStyle.Highlighter else prefs.inkStyle
                val pen = prefs.penSettings(inkStyle)
                val appearance = InkAppearance(
                    inkColorOnPaper(pen.argb, inkStyle, doc.controller.darkPaper),
                    inkStyleOpacity(pen.opacity, inkStyle),
                    pen.width, prefs.author.ifBlank { null }, inkStyle, onDark = doc.controller.darkPaper,
                )
                current = newInkStroke(
                    at.page, appearance, isStylus, doc.controller.inkShapeMode, prefs.penTuning,
                    dpPerPt = doc.viewer.pixelsPerPoint(at.page) / density.density,
                    pressureSetting = prefs.penPressure(inkStyle),
                    tipSetting = prefs.penTip(inkStyle), stabilisation = prefs.penStabilisation,
                ).also {
                    if (doc.controller.inkShapeMode == InkShapeMode.Freehand) it.pattern = prefs.penPattern(inkStyle)
                    it.dynamics?.stats?.let { stats ->
                        stats.draftsBefore = strokes.size + drafts.saving.size
                        stats.draftPointsBefore = strokes.sumOf { d -> d.points.size } + drafts.saving.sumOf { d -> d.points.size }
                    }
                    it.add(Offset(at.x, at.y), inkSampleTimeMs, pressure)
                    it.lecture = vm.noteTaking.lectureNow(doc)
                    strokes.add(it)
                }
            },
            onMove = { raw, pressure, _ ->
                val p = if (current != null) rulerPoint(raw) else raw
                if (doc.controller.spaceMode) {
                    moveSpace(p)
                    return@toolGestures
                }
                if (doc.controller.lassoMode) {
                    moveLasso(p)
                    return@toolGestures
                }
                if (eraserPage != null) {
                    moveErase(p)
                    return@toolGestures
                }
                val s = current ?: return@toolGestures
                if (s.shapeMode == InkShapeMode.Freehand && (p - stillAt).getDistance() > slop) {
                    stillAt = p
                    movedAt = System.currentTimeMillis()
                    s.preview = null
                    if (heldLoop === s) heldLoop = null
                }
                if (s.shapeMode == InkShapeMode.Freehand) {
                    // Unclamped: ink that leaves the page keeps its real path and is cut at the
                    // page edge on lift, never pinned along the border (#75).
                    val at = doc.viewer.screenToPageUnclamped(s.page, p) ?: return@toolGestures
                    s.add(Offset(at.x, at.y), inkSampleTimeMs, pressure)
                    // Straighten lines (#569): the highlighter is shown as the straight line it will be
                    if (inkStraightened(s, prefs.highlighterStraight)) s.preview = listOf(s.points.first(), s.points.last())
                    // the newest pen sample a draw has not shown yet (#128)
                    pendingInput.at = if (s.stylus) inkSampleTimeMs else 0L
                    return@toolGestures
                }
                val at = doc.viewer.screenToPage(p, nearest = true) ?: return@toolGestures
                if (at.page == s.page) {
                    val pos = Offset(at.x, at.y)
                    // Keep only endpoints in Compose state while dragging; native ink gets a
                    // densified outline after lift. A temporary preview never reaches the engine.
                    if (s.points.size == 1) s.points.add(pos) else s.points[1] = pos
                    s.preview = doc.viewer.pages.getOrNull(s.page)?.let { page ->
                        inkShapeOutline(s.shapeMode, s.points.first(), pos, page.width, page.height)
                    }
                }
            },
            onUp = { p, _ ->
                pendingInput.clear()
                if (doc.controller.spaceMode) {
                    finishSpace(p)
                    return@toolGestures
                }
                if (doc.controller.lassoMode) {
                    finishLasso(p)
                    return@toolGestures
                }
                if (eraserPage != null) {
                    finishErase(p)
                    return@toolGestures
                }
                val mode = doc.controller.inkShapeMode
                if (mode.isTapped) {
                    val at = doc.viewer.screenToPage(p) ?: return@toolGestures
                    if (polyPage != null && polyPage != at.page) return@toolGestures
                    val point = Offset(at.x, at.y)
                    val radius = slop / doc.viewer.pixelsPerPoint(at.page).coerceAtLeast(0.1f) * 2f
                    when (polyTap(polyPoints, point, radius, closed = mode == InkShapeMode.Polygon)) {
                        PolyTap.Add -> {
                            polyPage = at.page
                            polyPoints.add(point)
                        }
                        PolyTap.Ignore -> Unit
                        PolyTap.Finish -> {
                            val args = polyAnnotationArgs(
                                mode == InkShapeMode.Polygon, polyPoints.toList(), at.page,
                                prefs.color(StyledTool.Ink).hex(), prefs.opacity(StyledTool.Ink), prefs.inkWidth.coerceAtLeast(0.5f), prefs.author.ifBlank { null },
                            )
                            polyPoints.clear()
                            polyPage = null
                            if (args != null) {
                                doc.commitTool?.invoke()
                                // one of this session's steps, as the other shapes are: Undo takes it back quietly (#78)
                                documentEdit("comment_add", args)
                            }
                        }
                    }
                    return@toolGestures
                }
                val s = current
                current = null
                if (s != null && (rulerEdge != null || protractorSnap != null)) {
                    // A ruler or protractor stroke (#150) and the angle it settled on.
                    when (protractorSnap) {
                        ProtractorSnap.Arc -> PenDiag.guideStroke("protractor_arc", protractorReadout, s.points.size)
                        ProtractorSnap.Ray -> PenDiag.guideStroke("protractor_ray", rayDeg, s.points.size)
                        null -> PenDiag.guideStroke("ruler", activeRuler(doc)?.angleDeg, s.points.size)
                    }
                }
                if (s != null && heldLoop === s) {
                    // Circle-then-hold (#148): the loop selects what it encloses, as the lasso would.
                    heldLoop = null
                    strokes.remove(s)
                    s.preview = null
                    clearSelection()
                    lassoPage = s.page
                    s.points.forEach { addInkLassoPoint(lassoPoints, it) }
                    doc.controller.lassoMode = true
                    val loop = lassoPoints.toList()
                    whenLoopKnown(s.page, loop) { lines ->
                        selectInLoop(s.page, loop, lines)
                        val found = selected.isNotEmpty() || savedSelected.isNotEmpty()
                        PenDiag.gesture("loop_lasso", if (found) "selected" else "nothing_inside", selected.size, savedSelected.size)
                        if (!found) {
                            doc.controller.lassoMode = false
                            vm.tell(text(R.string.pen_gesture_lasso_empty))
                        }
                    }
                    return@toolGestures
                }
                if (s != null) {
                    finishInkStroke(s, prefs.penTuning)
                    // A palm/cancelled gesture must not discard a user's redo history.
                    // A tap is an actual dot, not a discarded stroke. Native PDF Ink needs
                    // two points, so represent the dot by a microscopic round-capped segment.
                    if (s.shapeMode == InkShapeMode.Freehand && s.points.size == 1) {
                        val persisted = persistedInkTapPoints(s.points.toList())
                        if (persisted.size == 2) {
                            s.points.add(persisted.last())
                            s.scales.add(s.scales.firstOrNull() ?: 1f)
                            s.matchDensities()
                        }
                    }
                    if (s.shapeMode.isCatalog) {
                        // More shapes (#693): a flat one is one annotation, a solid its visible and
                        // its dashed hidden edges, added together as one undo step
                        strokes.remove(s)
                        s.preview = null
                        val pageSize = doc.viewer.pages.getOrNull(s.page)
                        val geometry = if (pageSize != null && s.points.size >= 2) {
                            inkShapeGeometry(s.shapeMode, s.points.first(), s.points.last(), pageSize.width, pageSize.height)
                        } else null
                        val commands = geometry?.let {
                            catalogShapeCommands(s.shapeMode, it, s.page, Color(s.appearance.argb).hex(), s.appearance.opacity, s.appearance.width.coerceAtLeast(0.5f), s.appearance.author)
                        }
                        if (!commands.isNullOrEmpty()) {
                            doc.commitTool?.invoke()
                            if (commands.size == 1) documentEdit("comment_add", commands[0]) else documentEdit("comments_add", mapOf("comments" to commands))
                            MarkupDiag.shape(doc, s.shapeMode.name.lowercase(), s.points.size)
                        }
                        return@toolGestures
                    }
                    if (s.shapeMode.isAnnotation) {
                        // An arrow or cloud is its own PDF annotation, not ink: add the pending
                        // drafts first so the document's history keeps the drawing order.
                        strokes.remove(s)
                        s.preview = null
                        val pageSize = doc.viewer.pages.getOrNull(s.page)
                        val geometry = if (pageSize != null && s.points.size >= 2) {
                            inkShapeGeometry(s.shapeMode, s.points.first(), s.points.last(), pageSize.width, pageSize.height)
                        } else null
                        val args = geometry?.let {
                            shapeAnnotationArgs(s.shapeMode, it, s.page, Color(s.appearance.argb).hex(), s.appearance.opacity, s.appearance.width.coerceAtLeast(0.5f), s.appearance.author)
                        }
                        if (args != null) {
                            doc.commitTool?.invoke()
                            documentEdit("comment_add", args)
                            MarkupDiag.shape(doc, s.shapeMode.name.lowercase(), s.points.size)
                        }
                        return@toolGestures
                    }
                    straighten(s)
                    // a held shape always snaps; with Snap to shape on, any stroke that is one does
                    val shape = if (s.shapeMode != InkShapeMode.Freehand) {
                        val page = doc.viewer.pages.getOrNull(s.page)
                        if (page != null && s.points.size >= 2) inkShapeOutline(s.shapeMode, s.points.first(), s.points.last(), page.width, page.height) else null
                    } else if (s.appearance.style == InkStyle.Highlighter) null else s.preview // only a held stroke snaps: handwriting (l, 1, o, 0) is never turned into a shape on lift
                    s.preview = null
                    if (s.points.size < 2 || (s.shapeMode != InkShapeMode.Freehand && shape == null)) {
                        strokes.remove(s)
                        return@toolGestures
                    }
                    if (shape != null) {
                        s.points.clear()
                        s.points.addAll(shape)
                        // Shape snapping deliberately uses the selected, constant pen width.
                        s.pressureSensitive = false
                        s.scales.clear()
                        s.scales.addAll(List(shape.size) { 1f })
                        s.densities.clear()
                    }
                    // Cut at the page edge: what is off the page is dropped (#75).
                    val pointsIn = s.points.size
                    val clipped = clipStrokeToPage(doc, strokes, s)
                    if (clipped.singleOrNull() !== s) logStrokeClip(pointsIn, clipped)
                    val pieces = layPattern(strokes, clipped)
                    if (pieces.isNotEmpty()) drafted(DraftInkEdit.Added(pieces))
                    // A pen gesture is a stroke that stayed on its page (it may drop it again).
                    if (shape == null && pieces.singleOrNull() === s && prefs.penGestures && s.shapeMode == InkShapeMode.Freehand &&
                        rulerEdge == null && protractorSnap == null && s.points.size >= 2) {
                        penGestureAfterLift(s)
                    }
                }
            },
            onCancel = {
                pendingInput.clear()
                space = null
                if (doc.controller.lassoMode) {
                    // a handle let go of by a cancel changes nothing (#689)
                    endTransform()
                    if (moving) {
                        lassoDrag.end(selected.size, savedSelected.size, moved = false)
                        moving = false
                        moveAnchor = null
                        moveOffset = Offset.Zero
                    } else {
                        lassoPoints.clear()
                        lassoBefore[0]?.takeIf { it.generation == doc.info.generation.toLong() && strokes.containsAll(it.drafts) }?.let {
                            lassoPage = it.page
                            selected.addAll(it.drafts)
                            savedSelected.addAll(it.saved)
                        }
                        lassoBefore[0] = null
                        if (selected.isEmpty() && savedSelected.isEmpty()) lassoPage = null
                    }
                }
                if (eraserPage != null) cancelErase()
                current?.let { strokes.remove(it) }
                current = null
            },
            onEraserDown = { p -> beginErase(p) },
            onEraserMove = { p -> moveErase(p) },
            onEraserUp = { p -> finishErase(p) },
            onEraserCancel = { cancelErase() },
            penButtonHold = prefs.penButtonHold,
            // A touch on the lasso's Delete / Link / Recolour is the button's own: drawn on the
            // page under it, it started a new lasso first and the selection was gone before Delete.
            ignoreAt = { p -> (doc.controller.zoomBoxOn && p.y >= layerSize.height - padHeightPx) || lassoMenuBounds?.contains(p) == true },
            overlayHit = if (doc.controller.rulerOn || doc.controller.zoomBoxOn || doc.controller.protractorOn) ({ p ->
                when {
                    doc.controller.protractorOn && doc.controller.protractor?.contains(p) == true -> { overlayTarget = 2; true }
                    doc.controller.rulerOn && doc.controller.ruler?.contains(p) == true -> { overlayTarget = 0; true }
                    zoomFrameOnScreen(doc)?.contains(p) == true -> { overlayTarget = 1; true }
                    else -> false
                }
            }) else null,
            onOverlayTransform = { pan, rotation, pivot ->
                if (overlayTarget == 1) {
                    // Dragging the frame moves where the pad writes on the page.
                    val zb = doc.controller.zoomBox ?: return@toolGestures
                    val pg = doc.viewer.pages.getOrNull(zb.page) ?: return@toolGestures
                    val ppp = doc.viewer.pixelsPerPoint(zb.page).takeIf { it > 0f } ?: return@toolGestures
                    val moved = zb.movedBy(pan.x / ppp, pan.y / ppp, pg.width, pg.height)
                    doc.controller.zoomBox = moved.copy(lineStart = if (pan.x != 0f) moved.x else moved.lineStart)
                    return@toolGestures
                }
                if (overlayTarget == 2) {
                    val was = doc.controller.protractor ?: return@toolGestures
                    val now = was.transformed(pan, rotation, pivot)
                    val snapped = rulerDisplayAngle(now.angleDeg)
                    if (snapped != now.angleDeg && rulerDisplayAngle(was.angleDeg) != snapped) {
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    }
                    doc.controller.protractor = now
                    return@toolGestures
                }
                val before = doc.controller.ruler ?: return@toolGestures
                val after = before.transformed(pan, rotation, pivot)
                // A haptic tick each time the angle settles on a 15° step.
                val wasSnapped = rulerDisplayAngle(before.angleDeg) != before.angleDeg
                val snapped = rulerDisplayAngle(after.angleDeg)
                if (snapped != after.angleDeg && (!wasSnapped || rulerDisplayAngle(before.angleDeg) != snapped)) {
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                }
                doc.controller.ruler = after
            },
            rejectTouch = if (prefs.palmGuard) ({ p, t ->
                // the size now, not the one when Draw was opened: a new one works from the next touch
                palmGuardRejects(penTracker.position, penTracker.timeMs, p, t, prefs.leftHanded, prefs.palmGuardSizeDp * density.density)
                    .also { if (it) PenDiag.palmRejected(PalmSpot.Page, prefs.palmGuardSizeDp, prefs.leftHanded) }
            }) else null,
            onPenDownMode = { mode ->
                buttonHighlighter = mode == PenDownMode.Highlight
                PenDiag.penDown(mode)
            },
        ),
    ) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { canvasSize = it }) {
            if (current != null) pendingInput.drawn(android.os.SystemClock.uptimeMillis(), InkLatency.normal)
            val drawStart = if (current != null) System.nanoTime() else 0L
            // The whole-stroke eraser (#655): each saved stroke it touched is hidden at once, under
            // the drafts, until the edit's own page is drawn.
            for (le in listOfNotNull(liveErasePrev, liveErase)) {
                if (!le.whole) continue
                val erased = le.region.page
                drawWholeStrokeErase(le, doc.viewer.pageToScreen(erased, 0f, 0f), doc.viewer.pixelsPerPoint(erased), if (doc.controller.nightMode) nightInvertFilter else null)
            }
            // The saved ink below an opened space, where it goes (#1422), under the drafts.
            val opening = space
            for ((onPage, shown, by) in listOfNotNull(spaceLanding?.let { Triple(it.first, it.second, it.second.by) }, opening?.preview?.let { Triple(opening.page, it, opening.by) })) {
                shown.draw(this, doc.viewer.pageRectOnScreen(onPage), doc.viewer.pixelsPerPoint(onPage), by, if (doc.controller.nightMode) nightInvertFilter else null)
            }
            // Strokes the engine has stay drawn until their page is drawn with them (#921).
            for (l in drafts.landing) for (s in l.strokes) drawDraft(doc, s)
            // Strokes being saved stay drawn until the document has them, under the newer drafts.
            val all = drafts.saving + strokes
            // Finished drafts are shown from their picture when it stands for exactly what is on
            // the page at this view (#609); the stroke being written and anything newer than the
            // picture are drawn on top, stroke by stroke.
            draftPicture.generation
            val pictured = if (pictureWanted()) draftPicture.covers(pictureView(), all) else null
            current?.dynamics?.stats?.let { it.draftsPictured = maxOf(it.draftsPictured, pictured?.count() ?: 0) }
            var i = 0
            while (i < all.size) {
                val image = draftPicture.image
                if (pictured != null && image != null && i == pictured.first) {
                    drawImage(image)
                    i = pictured.last + 1
                    continue
                }
                val s = all[i]
                val handle = transformHandle
                if (handle != null && s in selectedSet) {
                    // the selection where the handle takes it (#689): its line widths scale with it, as on lift
                    val pivot = doc.viewer.pageToScreen(s.page, transformPivot.x, transformPivot.y)
                    withTransform({
                        rotate(transformAngle, pivot)
                        scale(transformScale, transformScale, pivot)
                    }) { drawDraft(doc, s) }
                } else {
                    drawDraft(doc, s, if (moving && s in selectedSet) moveOffset else if (opening?.plan?.draftSet?.contains(s) == true) Offset(0f, opening.by) else Offset.Zero)
                }
                i++
            }
            // The live eraser (#521): along the eraser's path, the page without its erasable ink
            // covers the ink there (and drafts being saved), until the edit's own page is drawn.
            for (le in listOfNotNull(liveErasePrev, liveErase)) {
                if (le.whole) continue
                val img = le.image ?: continue
                val r = le.region
                val pts = le.path.toList()
                if (pts.isEmpty()) continue
                val ppp = doc.viewer.pixelsPerPoint(r.page)
                val topLeft = doc.viewer.pageToScreen(r.page, r.x / r.scale, r.y / r.scale)
                val size = androidx.compose.ui.unit.IntSize(Math.round(r.w / r.scale * ppp), Math.round(r.h / r.scale * ppp))
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, this.size), androidx.compose.ui.graphics.Paint())
                    drawPath(
                        erasePathOnScreen(pts) { doc.viewer.pageToScreen(r.page, it.x, it.y) }, Color.Black,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 2f * le.radius * ppp,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        ),
                    )
                    drawImage(
                        img, dstOffset = androidx.compose.ui.unit.IntOffset(Math.round(topLeft.x), Math.round(topLeft.y)), dstSize = size, blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn,
                        // the page under the eraser is shown as the page around it: inverted in Night Mode (#610)
                        colorFilter = if (doc.controller.nightMode) nightInvertFilter else null,
                    )
                    canvas.restore()
                }
            }
            // how long the drafts took to draw this frame, and the time since the last frame (#128)
            if (drawStart != 0L) System.nanoTime().let { now -> InkLatency.stroke.drawn(now, (now - drawStart) / 1000) }
            // The tail of the stroke being drawn: from the line's last point on to the pen, which
            // smoothing keeps a little ahead of it (#569), and for a pen on to where it will be
            // about one frame from now, from its real speed. Drawn only, never saved; the next
            // real sample replaces it.
            current?.takeIf { it.shapeMode == InkShapeMode.Freehand && it.preview == null }?.let { s ->
                val diagnostic = s.stylus && s.appearance.style == InkStyle.Fountain && io.github.artcraftandroid.pdfcraft.engine.Diag.enabled()
                val start = inkTailStart(s)
                if (start == null) {
                    if (diagnostic) {
                        val down = StylusLog.pen.down
                        InkLatency.tip.record(android.os.SystemClock.uptimeMillis(), s.penTipTimeMs, StylusLog.pen.latestTime(), down, false, true, 0f)
                        if (!down) InkLatency.tip.flush()
                    }
                    return@let
                }
                val (last, tip, scale) = start
                val screenLast = doc.viewer.pageToScreen(s.page, last.x, last.y)
                val screenTip = tip?.let { doc.viewer.pageToScreen(s.page, it.x, it.y) }
                val prediction = if (s.stylus) StylusLog.pen.predictedOffset(android.os.SystemClock.uptimeMillis()) else null
                if (diagnostic) {
                    val down = StylusLog.pen.down
                    InkLatency.tip.record(android.os.SystemClock.uptimeMillis(), s.penTipTimeMs, StylusLog.pen.latestTime(), down,
                        prediction != null && (prediction.first != 0f || prediction.second != 0f), (tip ?: last) == s.penTip,
                        prediction?.let { kotlin.math.hypot(it.first, it.second) } ?: 0f)
                    if (!down) InkLatency.tip.flush()
                }
                val tail = inkTailPoints(
                    screenLast,
                    screenTip,
                    prediction,
                )
                if (tail.isEmpty()) return@let
                val width = inkStylePointWidths(listOf(scale), s.appearance.width, s.appearance.style).first()
                val pageRect = doc.viewer.pageRectOnScreen(s.page)
                clipRect(pageRect.left, pageRect.top, pageRect.right, pageRect.bottom) {
                    drawInkTail(tail, Color(s.appearance.argb), inkTailOpacity(s), width * doc.viewer.pixelsPerPoint(s.page), s.appearance.style == InkStyle.Highlighter, InkLook(doc.controller.nightMode, s.appearance.onDark))
                }
            }
            // the polygon or connected lines placed so far, with a dot on each point
            polyPage?.let { page ->
                val pts = polyPoints.map { doc.viewer.pageToScreen(page, it.x, it.y) }
                val ink = prefs.color(StyledTool.Ink)
                for (i in 1 until pts.size) drawLine(ink, pts[i - 1], pts[i], strokeWidth = (prefs.inkWidth * doc.viewer.pixelsPerPoint(page)).coerceAtLeast(1.dp.toPx()))
                pts.forEachIndexed { i, o ->
                    drawCircle(Color.White, (if (i == 0) 6 else 4).dp.toPx(), o)
                    drawCircle(Color(0xFF1A85CA), (if (i == 0) 6 else 4).dp.toPx(), o, style = Stroke(width = 1.5.dp.toPx()))
                }
            }
            opening?.let { drawInkSpace(it, doc.viewer.pageRectOnScreen(it.page), doc.viewer.pixelsPerPoint(it.page)) }
            if (doc.controller.lassoMode) {
                val page = lassoPage
                if (page != null) {
                    val polygon = lassoPoints.toList()
                    if (polygon.size >= 2) {
                        val path = Path()
                        polygon.forEachIndexed { i, pt ->
                            val o = doc.viewer.pageToScreen(page, pt.x, pt.y)
                            if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                        }
                        drawPath(path, Color(0xFF1A85CA), style = Stroke(width = 1.5.dp.toPx()))
                    }
                    // Saved comments do not move until the finger lifts: their frames follow it.
                    val handle = transformHandle
                    // where a page point is shown while a handle is dragged (#689): turned and scaled about the pivot
                    fun shown(p: Offset): Offset {
                        val q = if (handle != null) {
                            lassoTransformPoint(p, transformPivot, if (handle == LassoHandle.Resize) transformScale else 1f, if (handle == LassoHandle.Turn) transformAngle else 0f)
                        } else p + moveOffset
                        return doc.viewer.pageToScreen(page, q.x, q.y)
                    }
                    fun frame(outline: List<Offset>, fill: Color?, stroke: Color, width: Float, still: Boolean = false) {
                        val path = Path()
                        outline.forEachIndexed { i, pt ->
                            val o = if (still) doc.viewer.pageToScreen(page, pt.x, pt.y) else shown(pt)
                            if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                        }
                        path.close()
                        if (fill != null) drawPath(path, fill)
                        drawPath(path, stroke, style = Stroke(width = width))
                    }
                    for (c in savedSelected) {
                        val o = lassoRectOutline(c.rect) ?: continue
                        // a rectangle, oval, text box or stamp is not turned: its frame only scales
                        if (handle == LassoHandle.Turn && c.subtype !in LASSO_TURNABLE_SUBTYPES) {
                            frame(o, null, Color(0xFF1A85CA).copy(alpha = 0.3f), 1.dp.toPx(), still = true)
                            continue
                        }
                        frame(o, null, Color(0xFF1A85CA).copy(alpha = 0.6f), 1.dp.toPx())
                    }
                    val bounds = selectionBounds
                    if (bounds != null && handle != null) {
                        val outline = lassoRectOutline(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        if (outline != null) frame(outline, Color(0xFF1A85CA).copy(alpha = 0.12f), Color(0xFF1A85CA), 1.5.dp.toPx())
                    } else if (bounds != null) {
                        val a = doc.viewer.pageToScreen(page, bounds.left + moveOffset.x, bounds.top + moveOffset.y)
                        val b = doc.viewer.pageToScreen(page, bounds.right + moveOffset.x, bounds.bottom + moveOffset.y)
                        drawRect(Color(0xFF1A85CA).copy(alpha = 0.12f), a, Size(b.x - a.x, b.y - a.y))
                        drawRect(Color(0xFF1A85CA), a, Size(b.x - a.x, b.y - a.y), style = Stroke(width = 1.5.dp.toPx()))
                        // the resize handle at the corner and the turn handle above (#689), or beside or below
                        // the box where above is hidden (#709), while the selection stands still
                        if (!moving && lassoPoints.isEmpty()) {
                            val perPt = doc.viewer.pixelsPerPoint(page).takeIf { it > 0f } ?: 1f
                            val turnOffset = LASSO_TURN_HANDLE_DP * density.density / perPt
                            val corner = lassoHandlePosition(bounds, LassoHandle.Resize, turnOffset).let { doc.viewer.pageToScreen(page, it.x, it.y) }
                            // the same spot the touch looks for it at (beginLasso)
                            val spot = lassoTurnSpot(bounds, turnOffset, lassoTurnRoom(doc, page, layerSize, padHeightPx, lassoMenuBounds, density.density))
                            val turn = doc.viewer.pageToScreen(page, spot.knob.x, spot.knob.y)
                            // its stalk from the box's edge nearest it
                            drawLine(Color(0xFF1A85CA), doc.viewer.pageToScreen(page, spot.root.x, spot.root.y), turn, strokeWidth = 1.5.dp.toPx())
                            for (o in listOf(corner, turn)) {
                                drawCircle(Color.White, LASSO_KNOB_DP.dp.toPx(), o)
                                drawCircle(Color(0xFF1A85CA), LASSO_KNOB_DP.dp.toPx(), o, style = Stroke(width = 2.dp.toPx()))
                            }
                            drawCircle(Color(0xFF1A85CA), 2.5.dp.toPx(), turn)
                        }
                    }
                }
            }
            val page = eraserPage
            val screen = eraserScreen
            if (page != null && screen != null) {
                drawCircle(
                    Color.DarkGray.copy(alpha = 0.75f),
                    radius = activeEraserRadius * doc.viewer.pixelsPerPoint(page),
                    center = screen,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            zoomFrameOnScreen(doc)?.let { f ->
                drawRect(Color(0xFF2E7DFF).copy(alpha = 0.08f), f.topLeft, f.size)
                drawRect(Color(0xFF2E7DFF), f.topLeft, f.size, style = Stroke(width = 1.5f * density.density))
            }
            activeRuler(doc)?.let { r -> drawRuler(r, rulerTextMeasurer, density.density) }
            activeProtractor(doc)?.let { pr ->
                drawProtractor(pr, rulerTextMeasurer, density.density)
                // The angle of the ray, or the angle the arc has swept, beside the pen while drawing.
                val readout = protractorReadout
                val pen = current?.points?.lastOrNull()?.let { doc.viewer.pageToScreen(current!!.page, it.x, it.y) }
                if (readout != null && pen != null && protractorSnap != null) {
                    val label = rulerTextMeasurer.measure("${"%.0f".format(java.util.Locale.ROOT, kotlin.math.abs(readout))}°",
                        style = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp)))
                    val at = pen + Offset(14f * density.density, -14f * density.density - label.size.height)
                    drawRoundRect(Color(0xE61F2430), at - Offset(6f * density.density, 3f * density.density),
                        androidx.compose.ui.geometry.Size(label.size.width + 12f * density.density, label.size.height + 6f * density.density),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * density.density))
                    drawText(label, topLeft = at)
                }
            }
            val hovering = hoverPosition
            if (hovering != null && prefs.palmGuard) {
                // The guard region is visible while the pen hovers, so its size can be judged.
                val r = palmGuardRegion(hovering, prefs.leftHanded, guardSizePx)
                drawRect(Color(0xFF2E7DFF).copy(alpha = 0.06f), r.topLeft, r.size)
                drawRect(Color(0xFF2E7DFF).copy(alpha = 0.35f), r.topLeft, r.size, style = Stroke(width = 1.dp.toPx()))
            }
            if (hovering != null && current == null && eraserPage == null) {
                val onPage = doc.viewer.screenToPage(hovering)
                if (onPage != null) {
                    val diameter = if (doc.controller.eraserMode || hoverEraser) prefs.eraserRadius * 2f else inkStyleWidthRuns(listOf(1f, 1f), prefs.inkWidth, false, prefs.inkStyle).firstOrNull()?.width ?: prefs.inkWidth
                    drawCircle(
                        Color.DarkGray.copy(alpha = 0.6f),
                        radius = maxOf(2f, diameter * doc.viewer.pixelsPerPoint(onPage.page) / 2f),
                        center = hovering,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        }
        // Lasso actions under the selection: Delete (drafts and saved), and Recolour saved
        // comments with the current pen colour. Saved edits are one native undo step each.
        val selPage = lassoPage
        if (doc.controller.lassoMode && selPage != null && !moving && transformHandle == null && (selected.isNotEmpty() || savedSelected.isNotEmpty())) {
            val b = selectionBounds
            if (b != null) {
                val anchor = doc.viewer.pageToScreen(selPage, b.left, b.bottom)
                val density = LocalDensity.current
                DisposableEffect(Unit) { onDispose { lassoMenuBounds = null } }
                Row(
                    Modifier
                        .menuAtScreen { androidx.compose.ui.unit.IntOffset(anchor.x.toInt(), (anchor.y + with(density) { 8.dp.toPx() }).toInt()) }
                        .onGloballyPositioned { lassoMenuBounds = it.boundsInParent() }
                        .background(pdfColors.menu, RoundedCornerShape(8.dp))
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SubTool(LucideIcons.Trash2, stringResource(R.string.common_delete), false, {
                        val removed = if (selected.isEmpty()) null else {
                            val edit = DraftInkEdit.Removed(selected.map { s -> strokes.indexOf(s) to s }.filter { it.first >= 0 })
                            applyDraftInkEdit(strokes, edit, forward = true)
                            drafted(edit)
                        }
                        savedEdit(selPage, mapOf("delete" to true), removed) { null }
                        clearSelection()
                    })
                    if (doc.info.allowsAnnotation) {
                        SubTool(LucideIcons.Copy, stringResource(R.string.ink_lasso_copy), false, { copySelection(duplicate = false) })
                        SubTool(LucideIcons.CopyPlus, stringResource(R.string.ink_lasso_duplicate), false, { copySelection(duplicate = true) })
                        SubTool(LucideIcons.BookmarkPlus, stringResource(R.string.saved_marks_save), false, { saveSelection() })
                    }
                    // link the selected handwriting to a page or web address (#159)
                    if (doc.info.allowsAnnotation) SubTool(LucideIcons.Link, stringResource(R.string.ink_lasso_link), false, {
                        doc.commitTool?.invoke()
                        vm.linksAndMeasure.linkEdit = LinkEdit(doc, selPage, floatArrayOf(b.left - 2f, b.top - 2f, b.right + 2f, b.bottom + 2f), from = "lasso")
                        clearSelection()
                    })
                    SubTool(LucideIcons.Palette, stringResource(R.string.ink_lasso_recolor), false, {
                        val colour = prefs.color(StyledTool.Ink)
                        val recoloured = if (selected.isEmpty()) null else {
                            val before = strokes.toList()
                            val changed = selected.associateWith { lassoRecolouredDraft(it, inkColorOnPaper(colour.toArgb(), it.appearance.style, it.appearance.onDark)) }
                            val edit = DraftInkEdit.Erased(before, before.map { changed[it] ?: it })
                            applyDraftInkEdit(strokes, edit, forward = true)
                            drafted(edit)
                        }
                        savedEdit(selPage, mapOf("color" to colour.hex()), recoloured) { s -> s.copy(appearance = s.appearance.copy(argb = colour.toArgb())) }
                        clearSelection()
                    })
                }
            }
        }
        val spot = pasteAt
        val clip = vm.commenting.inkClip
        if (doc.controller.lassoMode && spot != null && doc.info.allowsAnnotation) {
            val anchor = doc.viewer.pageToScreen(spot.page, spot.x, spot.y)
            DisposableEffect(Unit) { onDispose { lassoMenuBounds = null } }
            Row(
                Modifier
                    .menuAtScreen { androidx.compose.ui.unit.IntOffset(anchor.x.toInt(), anchor.y.toInt().coerceAtLeast(0)) }
                    .onGloballyPositioned { lassoMenuBounds = it.boundsInParent() }
                    .background(pdfColors.menu, RoundedCornerShape(8.dp))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (strokes.any { it.page == spot.page } || lassoTargets(spot.page).isNotEmpty()) {
                    SubTool(LucideIcons.ListChecks, stringResource(R.string.pages_select_all), false, { selectAllOnPage(spot.page) })
                }
                if (clip != null) SubTool(LucideIcons.ClipboardPaste, stringResource(R.string.ink_lasso_paste), false, {
                    PenDiag.lassoClip("paste", clip.strokes.size, clip.savedCount, otherPage = clip.strokes.firstOrNull()?.page != spot.page)
                    placeClip(clip, spot.page, Offset(spot.x, spot.y))
                })
                if (vm.savedMarks.marks.isNotEmpty()) SubTool(LucideIcons.Bookmark, stringResource(R.string.saved_marks_title), false, {
                    vm.savedMarks.choosing = io.github.artcraftandroid.pdfcraft.ui.SavedMarksController.Choosing(doc) { placeSaved(it, spot) }
                })
            }
        }
        if (doc.controller.zoomBoxOn) {
            ZoomWritingPad(
                doc, prefs,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(ZOOM_PAD_HEIGHT)
                    .onSizeChanged { padSize = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) },
                padSize = padSize,
                drafts = { drafts.shown() },
                newStroke = { page, pressure, isStylus, at, dpPerPt, mode ->
                    val style = if (mode == PenDownMode.Highlight) InkStyle.Highlighter else prefs.inkStyle
                    val pen = prefs.penSettings(style)
                    val appearance = InkAppearance(
                        inkColorOnPaper(pen.argb, style, doc.controller.darkPaper), inkStyleOpacity(pen.opacity, style),
                        pen.width, prefs.author.ifBlank { null }, style, onDark = doc.controller.darkPaper,
                    )
                    newInkStroke(page, appearance, isStylus, InkShapeMode.Freehand, prefs.penTuning, dpPerPt, prefs.penPressure(style), prefs.penTip(style), prefs.penStabilisation).also {
                        it.pattern = prefs.penPattern(style)
                        it.add(at, inkSampleTimeMs, pressure)
                        it.lecture = vm.noteTaking.lectureNow(doc)
                        strokes.add(it)
                    }
                },
                finishStroke = { s ->
                    finishInkStroke(s, prefs.penTuning)
                    if (s.points.size == 1) {
                        val persisted = persistedInkTapPoints(s.points.toList())
                        if (persisted.size == 2) {
                            s.points.add(persisted.last())
                            s.scales.add(s.scales.firstOrNull() ?: 1f)
                            s.matchDensities()
                        }
                    }
                    straighten(s)
                    val pieces = if (s.points.size >= 2) layPattern(strokes, clipStrokeToPage(doc, strokes, s)) else emptyList<InkStroke>().also { strokes.remove(s) }
                    if (pieces.isNotEmpty()) drafted(DraftInkEdit.Added(pieces))
                },
                eraser = PadEraser(
                    down = { page, at -> beginErase(doc.viewer.pageToScreen(page, at.x, at.y)) },
                    move = { page, at -> moveErase(doc.viewer.pageToScreen(page, at.x, at.y)) },
                    up = { page, at -> finishErase(doc.viewer.pageToScreen(page, at.x, at.y)) },
                    cancel = { cancelErase() },
                ),
            )
        }
    }
}
