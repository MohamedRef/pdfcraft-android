package io.github.artcraftandroid.pdfcraft.ui.scan

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.SystemClock
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanPage
import io.github.artcraftandroid.pdfcraft.ui.ToolScaffold
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The camera file's size as stored and its EXIF orientation. */
internal data class ScanPhotoInfo(val storedW: Int, val storedH: Int, val exif: Int) {
    val turned get() = exif == 6 || exif == 8
    val uprightW get() = if (turned) storedH else storedW
    val uprightH get() = if (turned) storedW else storedH

    companion object {
        /** Blocking: reads the file's header and EXIF block, not its pixels. */
        fun read(file: File): ScanPhotoInfo? = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, o)
            val exif = runCatching {
                androidx.exifinterface.media.ExifInterface(file.absolutePath)
                    .getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)
            }.getOrDefault(1)
            ScanPhotoInfo(o.outWidth, o.outHeight, exif).takeIf { it.storedW > 0 && it.storedH > 0 }
        }.getOrNull()
    }
}

/** A region of the full photo for the magnifier, already turned upright. */
private class LoupeImage(val image: ImageBitmap, val rect: PixelRect, val cx: Float, val cy: Float, val side: Int)

/** Decodes regions of one camera file; one at a time, from a background thread. */
private class LoupeSource(file: File, private val info: ScanPhotoInfo) {
    @Suppress("DEPRECATION") // newInstance(String) needs API 31
    private val decoder: BitmapRegionDecoder? = runCatching { BitmapRegionDecoder.newInstance(file.absolutePath, false) }.getOrNull()

    /** The region of about [side] pixels around the upright share point ([x], [y]). Blocking. */
    @Synchronized
    fun region(x: Float, y: Float, side: Int, sample: Int): LoupeImage? {
        val d = decoder ?: return null
        val stored = loupeRegion(x, y, info.exif, info.storedW, info.storedH, side) ?: return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = runCatching { d.decodeRegion(Rect(stored.left, stored.top, stored.right, stored.bottom), opts) }.getOrNull() ?: return null
        val deg = exifDegrees(info.exif)
        val upright = if (deg == 0) {
            raw
        } else {
            android.graphics.Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, android.graphics.Matrix().apply { postRotate(deg.toFloat()) }, true)
                .also { if (it !== raw) raw.recycle() }
        }
        return LoupeImage(upright.asImageBitmap(), storedToUprightRect(stored, info.exif, info.storedW, info.storedH), x * info.uprightW, y * info.uprightH, side)
    }

    @Synchronized
    fun close() {
        decoder?.recycle()
    }
}

/** The Snap switch, remembered between scans. */
private const val SNAP_PREF = "scanCropSnap"

private fun snapSetting(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

/**
 * Crop one scanned page (#292): drag a corner, or the middle of a side to move the whole side,
 * with a magnifier showing the photo's real pixels under the finger. When a handle is let go its
 * sides are moved onto the paper's edge, if one is found close by (`scan_refine_quad`, #291).
 * Auto-detect looks for the page again, No crop takes the whole photo and Reset goes back to the
 * corners the screen opened with. Every handle can be moved with TalkBack and with a keyboard.
 *
 * [onDone] gets the corners and what happened here, for the diagnostics log and kept scans.
 */
@Composable
internal fun ScanCropScreen(page: ScanPage, index: Int, lab: ScanLab, onDone: (FloatArray, ScanCropStats) -> Unit, onCancel: () -> Unit, steps: ScanBordersStep? = null) {
    val c = pdfColors
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    var opened by remember(page.key) { mutableStateOf(page.corners.copyOf()) }
    val openedAt = remember(page.key) { SystemClock.elapsedRealtime() }
    var corners by remember(page.key) { mutableStateOf(page.corners) }
    // sides placed by hand without a snap are drawn dashed
    var byHand by remember(page.key) { mutableStateOf(List(4) { false }) }
    var stats by remember(page.key) { mutableStateOf(ScanCropStats()) }
    var snapOn by remember { mutableStateOf(snapSetting(context).getBoolean(SNAP_PREF, true)) }
    var held by remember { mutableStateOf<QuadHandle?>(null) }
    // what the view shows stays put while a finger is down, so the photo does not slide under it
    var heldSpan by remember { mutableStateOf<FloatArray?>(null) }
    var selected by remember { mutableStateOf<QuadHandle?>(null) }
    var detecting by remember { mutableStateOf(false) }
    // what the last Auto-detect press came to, said on screen and to TalkBack (#443)
    var detectNote by remember(page.key) { mutableStateOf<ScanCropDetectNote?>(null) }
    // searches that found nothing on this photo, starting with the import's own (#443)
    var detectEmpty by remember(page.key) { mutableStateOf(scanCropDetectEmptyAtOpen(page.found, page.finding?.asked)) }
    // the corners the last Auto found, for the Whole photo ⇄ Auto button (#458)
    var lastFound by remember(page.key) { mutableStateOf<FloatArray?>(null) }
    // Adjust borders opens right after the photo (#458), before the page's outline is found: the
    // corners follow the search's answer until they are touched
    LaunchedEffect(page.key, page.corners, page.finding) {
        if (scanSameCorners(corners, opened) && !scanSameCorners(page.corners, opened)) {
            opened = page.corners.copyOf()
            corners = page.corners
        }
        if (stats.detects == 0) detectEmpty = scanCropDetectEmptyAtOpen(page.found, page.finding?.asked)
    }
    // a drag started after a snap was asked for makes that snap's answer stale
    var dragSerial by remember { mutableStateOf(0) }
    // the pull during a drag (#514): where the finger has the handle, the edge holding it, a shape
    // that can't be a page, which sides ended on an edge, and the latest search asked for
    val pulling = lab.snapWhileDragging
    var free by remember { mutableStateOf<FloatArray?>(null) }
    var caught by remember { mutableStateOf<ScanPullCaught?>(null) }
    var badShape by remember(page.key) { mutableStateOf(false) }
    var badThisDrag by remember { mutableStateOf(false) }
    var onEdge by remember(page.key) { mutableStateOf(List(4) { false }) }
    val pullWanted = remember(page.file) { MutableStateFlow<ScanPullAsk?>(null) }
    DisposableEffect(page.file) { onDispose { runCatching { io.github.artcraftandroid.pdfcraft.core.scanReleaseCatch() } } }
    var info by remember(page.file) { mutableStateOf<ScanPhotoInfo?>(null) }
    var loupe by remember(page.file) { mutableStateOf<LoupeImage?>(null) }
    val loupeWanted = remember(page.file) { MutableStateFlow<Triple<Float, Float, Int>?>(null) }
    var source by remember(page.file) { mutableStateOf<LoupeSource?>(null) }

    LaunchedEffect(page.file) {
        val i = withContext(Dispatchers.IO) { ScanPhotoInfo.read(page.file) }
        info = i
        if (i != null) source = withContext(Dispatchers.IO) { LoupeSource(page.file, i) }
    }
    DisposableEffect(page.file) { onDispose { source?.close() } }
    LaunchedEffect(source) {
        val s = source ?: return@LaunchedEffect
        // the latest request wins; one already decoding finishes and is dropped if no longer wanted
        loupeWanted.collectLatest { want ->
            val (x, y, side) = want ?: return@collectLatest
            val zoomedOut = side / LOUPE_MIN_SIDE
            val sample = Integer.highestOneBit(max(1, zoomedOut / 2))
            val made = withContext(Dispatchers.IO) { s.region(x, y, side, sample) }
            if (made != null && loupeWanted.value == want) {
                loupe = made
                stats = stats.copy(loupeDecodes = stats.loupeDecodes + 1)
            }
        }
    }

    val aspect = info?.let { it.uprightW.toFloat() / it.uprightH } ?: (page.thumb.width.toFloat() / page.thumb.height)

    // the pull's searches (#514): the latest move wins; an answer comes back only while the same
    // drag still holds the same handle and nothing has caught it yet
    LaunchedEffect(page.file, pulling) {
        if (!pulling) return@LaunchedEffect
        pullWanted.collectLatest { ask ->
            ask ?: return@collectLatest
            val started = SystemClock.elapsedRealtime()
            val asked = sidesToSnap(ask.handle)
            val quad = withContext(Dispatchers.Default) {
                runCatching { io.github.artcraftandroid.pdfcraft.core.scanCatchQuad(page.file.absolutePath, ask.free.toList(), asked, ask.searchPx) }
                    .onFailure { e -> Diag.failure(DiagArea.Scan, "scan_catch_quad", e) }.getOrNull()
            }
            val ms = SystemClock.elapsedRealtime() - started
            val now = free
            if (quad == null || ask.serial != dragSerial || held != ask.handle || caught != null || now == null || !snapOn) return@collectLatest
            val candidate = snapped(asked, quad.refined, quad.corners.toFloatArray())?.takeIf { convexQuad(it) } ?: return@collectLatest
            val d = pullCatches(now, candidate, ask.handle, ask.catchPx, ask.viewW, ask.viewH) ?: return@collectLatest
            val (fx, fy) = handlePoint(now, ask.handle)
            val target = pullTarget(ask.handle, quad.refined)
            caught = ScanPullCaught(candidate, fx, fy, target, d, SystemClock.elapsedRealtime())
            corners = candidate
            onEdge = List(4) { k -> if (asked[k]) quad.refined.getOrElse(k) { false } else onEdge[k] }
            byHand = List(4) { k -> if (asked[k] && quad.refined.getOrElse(k) { false }) false else byHand[k] }
            stats = stats.copy(catches = stats.catches + 1)
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            Diag.event(DiagArea.Scan, "crop_snap", "index" to scanLogPageNumber(index), "handle" to if (ask.handle is QuadHandle.Corner) "corner" else "side", *pullDiag("drag", target, d / density.density, 0L, "none", ms))
        }
    }

    /** A caught handle let go: by the finger pulling past the release distance, or lifting. */
    fun letGo(how: String) {
        val k = caught ?: return
        caught = null
        if (how == "pulled") stats = stats.copy(pulledFree = stats.pulledFree + 1)
        Diag.event(DiagArea.Scan, "crop_snap", "index" to scanLogPageNumber(index), *pullDiag("drag", k.target, k.distancePx / density.density, SystemClock.elapsedRealtime() - k.since, how, 0L))
    }

    fun animateTo(target: FloatArray) {
        val from = corners.copyOf()
        scope.launch {
            animate(0f, 1f, animationSpec = tween(120)) { v, _ ->
                corners = FloatArray(8) { k -> from[k] + (target[k] - from[k]) * v }
            }
            corners = target
        }
    }

    fun snap(handle: QuadHandle, stillMs: Long, caughtAtLift: Boolean = false) {
        // with the pull (#514) placing by hand is pulling past the release distance, or Snap off;
        // with the gentle snap (#773) a handle off every edge at the lift stays where the finger put it
        if (!snapOnRelease(snapOn, stillMs, pulling, lab.gentleSnap, caughtAtLift)) {
            if (snapOn) stats = if (pulling && lab.gentleSnap) stats.copy(snapsFree = stats.snapsFree + 1) else stats.copy(snapsHeld = stats.snapsHeld + 1)
            return
        }
        val asked = sidesToSnap(handle)
        val serial = dragSerial
        val before = corners.copyOf()
        stats = stats.copy(snapsAsked = stats.snapsAsked + 1)
        scope.launch {
            val started = SystemClock.elapsedRealtime()
            val quad = withContext(Dispatchers.Default) {
                runCatching { io.github.artcraftandroid.pdfcraft.core.scanRefineQuad(page.file.absolutePath, before.toList(), asked, SNAP_SEARCH_SHARE) }
                    .onFailure { e -> Diag.failure(DiagArea.Scan, "scan_refine_quad", e) }.getOrNull()
            }
            val ms = SystemClock.elapsedRealtime() - started
            val result = quad?.let { snapped(asked, it.refined, it.corners.toFloatArray()) }
            val stale = serial != dragSerial
            Diag.event(
                DiagArea.Scan, "crop_snap", "index" to scanLogPageNumber(index), "handle" to if (handle is QuadHandle.Corner) "corner" else "side",
                "sides" to asked.count { it }, "refined" to (quad?.refined?.withIndex()?.count { (k, r) -> r && asked[k] } ?: 0),
                "curved" to (quad?.curved?.withIndex()?.count { (k, r) -> r && asked[k] } ?: 0),
                "taken" to (result != null && !stale), "stale" to stale, "failed" to (quad == null), "ms" to ms, "when" to "release",
            )
            stats = stats.copy(
                snapsTaken = stats.snapsTaken + if (result != null && !stale) 1 else 0,
                snapsFailed = stats.snapsFailed + if (quad == null) 1 else 0,
                snapMsMax = max(stats.snapMsMax, ms),
            )
            if (result == null || stale) return@launch
            val refined = quad?.refined.orEmpty()
            byHand = List(4) { k -> if (asked[k] && refined.getOrElse(k) { false }) false else byHand[k] }
            onEdge = List(4) { k -> if (asked[k] && refined.getOrElse(k) { false }) true else onEdge[k] }
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            animateTo(result)
        }
    }

    fun nudgeBy(h: QuadHandle, sx: Int, sy: Int, large: Boolean) {
        corners = nudge(corners, h, sx, sy, if (large) NUDGE_SHARE_LARGE else NUDGE_SHARE, aspect)
        byHand = List(4) { k -> byHand[k] || sidesToSnap(h)[k] }
        stats = stats.copy(nudges = stats.nudges + 1)
    }

    val sourceShortSide = info?.let { scanCropShortSide(corners, it.uprightW, it.uprightH) } ?: 0

    /**
     * Leave with [done] (Done) or not; in a pass over several pages (#515) towards [dir] (-1, +1, 0 for the tick).
     * [backEdit] is what Back's question about moved corners was answered (#783): `kept`, `dropped`, or `none` when it was not asked.
     */
    fun finish(done: Boolean, dir: Int = 0, backEdit: String = "none") {
        val batch = steps?.batch
        val s = stats.copy(
            visits = if (done) 1 else 0, snapOn = snapOn, ms = SystemClock.elapsedRealtime() - openedAt,
            movedPct = if (done) maxCornerMovePct(opened, corners, aspect) else 0.0,
            cornersOff = if (done) cornersOffPhoto(corners) else 0,
            sidesOnEdge = if (done) onEdge else stats.sidesOnEdge,
            sourceShortSidePx = sourceShortSide,
            batchVisits = if (done && batch != null) 1 else 0,
        )
        Diag.event(
            DiagArea.Scan, "crop", "index" to scanLogPageNumber(index), "done" to done, "opened_by" to (steps?.opener?.id ?: "crop_button"), *s.diag(),
            // #515: in a pass over several pages, the page's place in it and where the person went
            "batch" to (batch != null), "batch_at" to (batch?.at ?: 0), "batch_pages" to (batch?.count ?: 0), "batch_go" to dir,
            // #783: whether the pass is a review of flagged pages, what the page was, and Back's question about moved corners
            "review" to (batch?.review?.id ?: "none"), "back_edit" to backEdit,
            // #773: the gentle snap, and the pull's distances in use
            "gentle_snap" to lab.gentleSnap, "catch_dp" to lab.pullCatchInUse, "release_dp" to lab.pullReleaseInUse,
        )
        when {
            // Back answered Keep (#783): the page keeps its corners and the pass ends there
            batch != null && done && backEdit == "kept" -> {
                val keep = batch.onBackKeep
                if (keep != null) keep(corners, s) else batch.onLeave(0, corners, s)
            }
            batch != null && done -> batch.onLeave(dir, corners, s)
            // Back answered Discard: the page stays as it was
            batch != null && backEdit == "dropped" -> {
                val drop = batch.onBackDrop
                if (drop != null) drop() else batch.onBack()
            }
            batch != null -> batch.onBack()
            done -> onDone(corners, s)
            else -> onCancel()
        }
    }

    /** Auto-detect: the page searched for again, and the corners moved onto it when found. */
    fun detect() {
        detecting = true
        stats = stats.copy(detects = stats.detects + 1)
        // the line is emptied first, so the same words said again are announced again
        detectNote = null
        val asked = lab.findOptions()
        val plan = scanCropDetectPlan(asked, detectEmpty, lab.cropDetectNote)
        scope.launch {
            if (plan !is ScanCropDetectPlan.Search) {
                Diag.event(
                    DiagArea.Scan, "crop_detect", "index" to scanLogPageNumber(index), "found" to false, "book_half" to (page.book?.side ?: "none"),
                    "source" to "skipped", "ms" to 0L, "finder" to "none", "other" to false, "skipped" to true,
                    "note" to ScanCropDetectNote.AlreadySearched.id, "detect_note" to lab.cropDetectNote,
                )
                stats = stats.copy(detectsSkipped = stats.detectsSkipped + 1)
                withFrameNanos { }
                detectNote = ScanCropDetectNote.AlreadySearched
                detecting = false
                return@launch
            }
            val started = SystemClock.elapsedRealtime()
            val doc = withContext(Dispatchers.Default) {
                runCatching { io.github.artcraftandroid.pdfcraft.core.scanFindDocumentWith(page.file.absolutePath, plan.options) }
                    .onFailure { e -> Diag.failure(DiagArea.Scan, "scan_find_document", e) }.getOrNull()
            }
            val spread = doc?.takeIf { it.found }?.corners?.takeIf { it.size == 8 }?.toFloatArray()?.takeIf { convexQuad(it) }
            // a half of a book spread (#303): the spread found is cut again and this half kept
            val half = page.book
            val found = if (half == null || spread == null) spread else withContext(Dispatchers.Default) {
                runCatching { io.github.artcraftandroid.pdfcraft.core.scanSplitSpread(page.file.absolutePath, spread.toList(), lab.bookGutter) }
                    .onFailure { e -> Diag.failure(DiagArea.Scan, "scan_split_spread", e) }.getOrNull()
            }?.let { ScanBookCut(it.split, it.left.toFloatArray(), it.right.toFloatArray(), it.gutterFound, it.gutterTop, it.gutterBottom, it.confidence) }
                .let { cut -> scanBookRecut(half, cut)?.takeIf { convexQuad(it) } }
            val note = if (lab.cropDetectNote) scanCropDetectNote(found != null, doc == null, plan.other) else null
            Diag.event(
                DiagArea.Scan, "crop_detect", "index" to scanLogPageNumber(index), "found" to (found != null), "book_half" to (half?.side ?: "none"),
                "source" to (doc?.source?.name?.lowercase() ?: "failed"), "ms" to SystemClock.elapsedRealtime() - started,
                "finder" to ScanLab.finderId(plan.options.finder), "other" to plan.other, "skipped" to false,
                "note" to (note?.id ?: "none_shown"), "detect_note" to lab.cropDetectNote,
            )
            // a search that ran and found nothing would find nothing again (a failed call might not)
            if (found == null && doc != null) detectEmpty = detectEmpty + plan.options
            if (plan.other) stats = stats.copy(detectsOther = stats.detectsOther + 1)
            detectNote = note
            detecting = false
            if (found != null) {
                stats = stats.copy(detectsFound = stats.detectsFound + 1)
                byHand = List(4) { false }
                lastFound = found
                animateTo(found)
            }
        }
    }

    /** No crop / Whole photo: the corners at the photo's edges. */
    fun wholePhoto() {
        stats = stats.copy(wholePhoto = stats.wholePhoto + 1)
        detectNote = null
        byHand = List(4) { false }
        corners = ScanPage.WHOLE
    }

    // Back on Adjust borders right after a photo asks before the photo is dropped (#458, #456)
    var askDiscard by remember { mutableStateOf(false) }
    // Back on a page of a borders pass whose corners were moved asks what to do with them (#783)
    var askLeave by remember(page.key) { mutableStateOf(false) }
    val back = {
        when {
            steps?.opener?.afterPhoto == true -> askDiscard = true
            scanBatchBackAsks(steps?.batch?.onBackKeep != null, opened, corners) -> askLeave = true
            else -> finish(false)
        }
    }
    if (askLeave) {
        ScanReviewLeaveDialog(
            onKeep = {
                askLeave = false
                finish(true, 0, "kept")
            },
            onDiscard = {
                askLeave = false
                finish(false, 0, "dropped")
            },
            onStay = { askLeave = false },
        )
    }
    if (askDiscard && steps != null) {
        ScanBordersDiscardDialog(
            steps.opener,
            onKeep = { askDiscard = false },
            onDiscard = {
                askDiscard = false
                Diag.event(DiagArea.Scan, "crop", "index" to scanLogPageNumber(index), "done" to false, "discarded" to true, "opened_by" to steps.opener.id, *stats.diag())
                steps.onDiscard()
            },
        )
    }

    val title = if (steps != null) stringResource(R.string.scan_borders_title) else stringResource(R.string.tools_crop)
    val action = if (steps?.opener?.afterPhoto == true) stringResource(R.string.scan_borders_next) else stringResource(R.string.common_done)
    // the corners are final only once the search has answered: its answer would replace them
    val actionEnabled = steps == null || steps.finding != ScanBordersFinding.Searching
    ToolScaffold(title, back, action, actionEnabled, { finish(true) }) {
        val focus = remember { FocusRequester() }
        val names = QuadHandle.ALL.associateWith { handleName(it) }
        val moveLabels = listOf(R.string.comments_move_up, R.string.comments_move_down, R.string.comments_move_left, R.string.comments_move_right).map { stringResource(it) }
        // a half of a book spread (#303): one of its sides is the cut along the gutter, not the paper's edge
        page.book?.let { half ->
            Text(
                stringResource(if (half.left) R.string.scan_crop_book_left else R.string.scan_crop_book_right), color = c.textSecondary, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (steps != null) ScanBordersHeader(steps, index)
        // a pass over several pages (#515): Previous, "Page N of M" and Next (Done on the last)
        steps?.batch?.let { nav -> ScanBatchNavRow(nav) { d -> finish(true, d) } }
        // the photo turned as the page will be saved (#458): Rotate here turns it with its corners
        ScanTurnedBox(steps?.turns ?: 0, Modifier.weight(1f).fillMaxWidth().background(c.desk)) { turned ->
        BoxWithConstraints(
            turned.background(c.desk).focusRequester(focus).focusable().onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.Tab -> {
                        val all = QuadHandle.ALL
                        val at = all.indexOf(selected)
                        selected = all[((if (at < 0) -1 else at) + (if (e.isShiftPressed) -1 else 1) + all.size) % all.size]
                        true
                    }
                    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> {
                        val h = selected ?: return@onKeyEvent false
                        val (sx, sy) = when (e.key) {
                            Key.DirectionUp -> 0 to -1
                            Key.DirectionDown -> 0 to 1
                            Key.DirectionLeft -> -1 to 0
                            else -> 1 to 0
                        }
                        nudgeBy(h, sx, sy, e.isShiftPressed)
                        true
                    }
                    Key.Escape -> {
                        val had = selected != null
                        selected = null
                        had
                    }
                    else -> false
                }
            },
        ) {
            val thumb = page.thumb
            // room around the photo for the handles
            val pad = with(density) { 24.dp.toPx() }
            val viewW = constraints.maxWidth.toFloat()
            val viewH = constraints.maxHeight.toFloat()
            // a corner off the photo (#291) widens the view to show it
            val fit = fitSpan(heldSpan ?: quadSpan(corners), thumb.width.toFloat(), thumb.height.toFloat(), viewW, viewH, pad)
            val (iw, ih) = fit.width to fit.height
            val latest = rememberUpdatedState(corners)
            val latestFit = rememberUpdatedState(fit)
            val latestAspect = rememberUpdatedState(aspect)
            val loupePx = with(density) { LOUPE_SIZE.toPx() }
            // the full photo's pixels per view pixel, and so the region a magnifier at 3x needs
            val photoPerView = (info?.uprightW?.toFloat() ?: thumb.width.toFloat()) / iw
            val regionSide = ceil(loupePx * photoPerView / LOUPE_ZOOM * 1.5f).toInt().coerceIn(LOUPE_MIN_SIDE, LOUPE_MAX_SIDE)

            fun wantLoupe(h: QuadHandle) {
                val (x, y) = handlePoint(latest.value, h)
                val i = info ?: return
                val l = loupe
                if (l == null || l.side != regionSide || !loupeRegionFresh(l.cx, l.cy, x * i.uprightW, y * i.uprightH, regionSide)) {
                    loupeWanted.value = Triple(x, y, regionSide)
                }
            }

            val gestures = Modifier.pointerInput(page.file, iw, ih) {
                var lastMove = 0L
                // a drag that took no handle, in a pass over several pages (#515): a swipe to the next or previous page
                var swipeX = 0f
                var swipeY = 0f
                detectDragGestures(
                    onDragStart = { p ->
                        val h = hitTest(p.x, p.y, latest.value, latestFit.value, 48.dp.toPx(), 40.dp.toPx())
                        swipeX = 0f
                        swipeY = 0f
                        held = h
                        if (h != null) {
                            heldSpan = quadSpan(latest.value)
                            dragSerial++
                            free = latest.value.copyOf()
                            caught = null
                            badThisDrag = false
                            selected = h
                            lastMove = SystemClock.uptimeMillis()
                            stats = if (h is QuadHandle.Corner) stats.copy(cornerDrags = stats.cornerDrags + 1) else stats.copy(sideDrags = stats.sideDrags + 1)
                            detectNote = null
                            wantLoupe(h)
                        }
                    },
                    onDragEnd = {
                        val h = held
                        if (h == null && steps?.batch != null) {
                            val go = scanBatchSwipe(swipeX, swipeY, steps.turns, 64.dp.toPx(), rtl)
                            if (go != 0 && (go > 0 || steps.batch.at > 1)) finish(true, go)
                        }
                        held = null
                        heldSpan = null
                        // on an edge when the finger lifts (#773): with the gentle snap only such a handle snaps again
                        val onEdgeAtLift = caught != null
                        letGo("lifted")
                        free = null
                        badShape = false
                        pullWanted.value = null
                        if (h != null) snap(h, SystemClock.uptimeMillis() - lastMove, onEdgeAtLift)
                    },
                    onDragCancel = {
                        held = null
                        heldSpan = null
                        letGo("lifted")
                        free = null
                        badShape = false
                        pullWanted.value = null
                    },
                ) { change, d ->
                    val h = held ?: run {
                        swipeX += d.x
                        swipeY += d.y
                        return@detectDragGestures
                    }
                    change.consume()
                    val f = latestFit.value
                    if (pulling) {
                        // the pull (#514): the finger moves its own copy of the corners; an edge near
                        // it holds the handle until the finger has gone past the release distance
                        val from = free ?: latest.value
                        val dx = d.x / f.width
                        val dy = d.y / f.height
                        val whole = moveHandle(from, h, dx, dy, latestAspect.value, slide = true)
                        val moved = whole ?: moveTowards(from, h, dx, dy, latestAspect.value, slide = true)
                        // a shape that can't be a page is said so; the outline stays at the last good one
                        badShape = whole == null && d.getDistance() > 0.5f
                        if (badShape && !badThisDrag) {
                            badThisDrag = true
                            stats = stats.copy(badShapes = stats.badShapes + 1)
                        }
                        if (d.getDistance() > 0.5f) lastMove = SystemClock.uptimeMillis()
                        free = moved
                        val k = caught
                        val releasePx = max(lab.pullReleaseInUse, lab.pullCatchInUse).dp.toPx()
                        if (k != null && pullLetsGo(moved, k, h, releasePx, f.width, f.height)) letGo("pulled")
                        if (caught == null) {
                            if (!moved.contentEquals(latest.value)) {
                                corners = moved
                                byHand = List(4) { s -> byHand[s] || sidesToSnap(h)[s] }
                                onEdge = List(4) { s -> onEdge[s] && !sidesToSnap(h)[s] }
                            }
                            if (snapOn) {
                                val catchPx = lab.pullCatchInUse.dp.toPx()
                                val photoW = (info?.uprightW ?: thumb.width).toFloat()
                                pullWanted.value = ScanPullAsk(dragSerial, moved.copyOf(), h, catchPx, catchPx * photoW / f.width, f.width, f.height)
                            }
                        }
                        wantLoupe(h)
                        return@detectDragGestures
                    }
                    val moved = moveTowards(latest.value, h, d.x / f.width, d.y / f.height, latestAspect.value)
                    if (!moved.contentEquals(latest.value)) {
                        // a finger resting on the glass still reports tiny moves
                        if (d.getDistance() > 0.5f) lastMove = SystemClock.uptimeMillis()
                        corners = moved
                        byHand = List(4) { s -> byHand[s] || sidesToSnap(h)[s] }
                    }
                    wantLoupe(h)
                }
            }
            // Photo coordinates have their origin on the left in every interface language.
            Box(Modifier.fillMaxSize().then(gestures), contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft) {
                Canvas(Modifier.fillMaxSize()) {
                    drawImage(thumb, dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()), dstSize = IntSize(iw.roundToInt().coerceAtLeast(1), ih.roundToInt().coerceAtLeast(1)))
                    val q = corners
                    val pt = { i: Int -> Offset(fit.x(q[2 * i]), fit.y(q[2 * i + 1])) }
                    val quad = Path().apply {
                        (0..3).forEach { i -> pt(i).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                        close()
                    }
                    clipPath(quad, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.5f), Offset(fit.left, fit.top), Size(iw, ih)) }
                    val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
                    for (s in 0..3) {
                        // a shape that can't be a page shows in the warning colour while the finger tries it (#514)
                        drawLine(if (badShape) c.red else c.accent, pt(s), pt((s + 1) % 4), 2.dp.toPx(), pathEffect = if (byHand[s]) dash else null)
                    }
                    for (h in QuadHandle.ALL) {
                        val (sx, sy) = handlePoint(q, h)
                        val p = Offset(fit.x(sx), fit.y(sy))
                        val r = if (h is QuadHandle.Corner) 11.dp.toPx() else 8.dp.toPx()
                        drawCircle(Color.White, r, p)
                        drawCircle(c.accent, r, p, style = Stroke(if (h == selected) 4.dp.toPx() else 2.5.dp.toPx()))
                    }
                }
                // one node per handle for TalkBack, at the handle, 48 dp across
                val half = with(density) { 24.dp.toPx() }
                for (h in QuadHandle.ALL) {
                    val (sx, sy) = handlePoint(corners, h)
                    val name = names.getValue(h)
                    Box(
                        Modifier.absoluteOffset { IntOffset((fit.x(sx) - half).roundToInt(), (fit.y(sy) - half).roundToInt()) }.size(48.dp).semantics {
                            contentDescription = name
                            customActions = listOf(0 to -1, 0 to 1, -1 to 0, 1 to 0).mapIndexed { i, (dx, dy) ->
                                CustomAccessibilityAction(moveLabels[i]) {
                                    nudgeBy(h, dx, dy, large = false)
                                    true
                                }
                            }
                        },
                    )
                }
                val h = held
                if (h != null) {
                    val (sx, sy) = handlePoint(corners, h)
                    val hx = fit.x(sx)
                    val hy = fit.y(sy)
                    val (lx, ly) = loupePlacement(hx, hy, viewW, viewH, loupePx, with(density) { 36.dp.toPx() })
                    Canvas(Modifier.absoluteOffset { IntOffset(lx.roundToInt(), ly.roundToInt()) }.size(LOUPE_SIZE).clip(androidx.compose.foundation.shape.CircleShape)) {
                        drawLoupe(thumb, loupe, info, corners, h, sx, sy, fit, c.desk, c.accent)
                    }
                }
            }
        }
        }
        // what Auto-detect came to (#443): always in place and a polite live region, so TalkBack reads each new line
        val noteText = when {
            badShape -> stringResource(R.string.scan_crop_bad_shape)
            detectNote != null -> detectNote?.let { stringResource(it.text) }.orEmpty()
            held == null && lab.cropResolutionHint && scanSuggestCloser(sourceShortSide) -> stringResource(R.string.scan_crop_resolution_hint, sourceShortSide)
            else -> ""
        }
        Text(
            noteText, color = c.textSecondary, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (noteText.isEmpty()) 0.dp else 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (steps != null) {
            ScanBordersBar(
                steps, toggle = scanBordersToggle(corners, page.found ?: lastFound), detecting = detecting,
                snapOn = snapOn,
                onSnap = { on ->
                    snapOn = on
                    snapSetting(context).edit().putBoolean(SNAP_PREF, on).apply()
                },
                onWhole = { wholePhoto() },
                onAuto = { detect() },
            )
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { detect() },
                enabled = !detecting,
            ) { Text(stringResource(R.string.tools_auto_detect), color = if (detecting) c.textSecondary else c.accent) }
            TextButton(onClick = { wholePhoto() }) { Text(stringResource(R.string.tools_no_crop), color = c.accent) }
            TextButton(onClick = {
                stats = stats.copy(resets = stats.resets + 1)
                detectNote = null
                byHand = List(4) { false }
                corners = opened.copyOf()
            }) { Text(stringResource(R.string.tools_reset), color = c.accent) }
            val snapLabel = stringResource(R.string.tools_crop_snap)
            Row(Modifier.wrapContentWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(snapLabel, color = c.text, modifier = Modifier.padding(end = 6.dp))
                io.github.artcraftandroid.pdfcraft.ui.PdfSwitch(
                    snapOn,
                    { on ->
                        snapOn = on
                        snapSetting(context).edit().putBoolean(SNAP_PREF, on).apply()
                    },
                    Modifier.semantics { contentDescription = snapLabel },
                )
            }
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

private val LOUPE_SIZE = 120.dp

/** The magnifier shows the photo at three times the scale it has on screen. */
private const val LOUPE_ZOOM = 3f

/** The smallest and largest region decoded for it, in photo pixels. */
private const val LOUPE_MIN_SIDE = 512
private const val LOUPE_MAX_SIDE = 2048

@Composable
private fun handleName(h: QuadHandle): String = stringResource(
    when (h) {
        is QuadHandle.Corner -> listOf(R.string.tools_crop_top_left, R.string.tools_crop_top_right, R.string.tools_crop_bottom_right, R.string.tools_crop_bottom_left)[h.index]
        is QuadHandle.Side -> listOf(R.string.tools_crop_top_side, R.string.tools_crop_right_side, R.string.tools_crop_bottom_side, R.string.tools_crop_left_side)[h.index]
    },
)

/**
 * The magnifier: the photo around the handle at ([sx], [sy]) shares, at three times its on-screen
 * scale, with a crosshair and the page's outline. The thumbnail first, and the full photo's
 * pixels over it once its region is decoded.
 */
private fun DrawScope.drawLoupe(
    thumb: ImageBitmap,
    loupe: LoupeImage?,
    info: ScanPhotoInfo?,
    q: FloatArray,
    h: QuadHandle,
    sx: Float,
    sy: Float,
    fit: QuadFit,
    desk: Color,
    accent: Color,
) {
    val centre = Offset(size.width / 2, size.height / 2)
    drawRect(desk)
    // view pixels in the loupe per share of the photo
    val zw = fit.width * LOUPE_ZOOM
    val zh = fit.height * LOUPE_ZOOM
    val origin = Offset(centre.x - sx * zw, centre.y - sy * zh)
    drawImage(thumb, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()), dstSize = IntSize(zw.roundToInt().coerceAtLeast(1), zh.roundToInt().coerceAtLeast(1)))
    if (loupe != null && info != null) {
        val px = zw / info.uprightW
        val py = zh / info.uprightH
        drawImage(
            loupe.image,
            dstOffset = IntOffset((origin.x + loupe.rect.left * px).roundToInt(), (origin.y + loupe.rect.top * py).roundToInt()),
            dstSize = IntSize((loupe.rect.width * px).roundToInt().coerceAtLeast(1), (loupe.rect.height * py).roundToInt().coerceAtLeast(1)),
        )
    }
    val at = { i: Int -> Offset(origin.x + q[2 * i] * zw, origin.y + q[2 * i + 1] * zh) }
    val sides = when (h) {
        is QuadHandle.Corner -> listOf((h.index + 3) % 4, h.index)
        is QuadHandle.Side -> listOf(h.index)
    }
    for (s in sides) drawLine(accent, at(s), at((s + 1) % 4), 1.5.dp.toPx())
    val arm = 10.dp.toPx()
    drawLine(Color.White, Offset(centre.x - arm, centre.y), Offset(centre.x + arm, centre.y), 1.dp.toPx())
    drawLine(Color.White, Offset(centre.x, centre.y - arm), Offset(centre.x, centre.y + arm), 1.dp.toPx())
    drawCircle(accent, min(size.width, size.height) / 2 - 1.dp.toPx(), centre, style = Stroke(2.dp.toPx()))
}
