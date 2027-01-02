package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.pdfcraft.core.RenderCancel
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.OpenTiming
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * What to draw: a whole page at the zoom-1 scale ([tile] null), or one tile of it at a deeper
 * zoom level. [gen] is the document's edit generation, so an edit asks for new pixels.
 */
data class ImageKey(val page: Int, val gen: Long, val level: Int, val tile: Int = -1) {
    val isBase get() = tile < 0
}

/** A rendered image and where it goes: a page, or a tile's rectangle in device pixels at its scale. */
class PageImage(val key: ImageKey, val bitmap: ImageBitmap, val scale: Float, val x: Int, val y: Int, val allocationBytes: Int = bitmap.width * bitmap.height * 4) {
    val bytes: Int get() = allocationBytes
}

/** Whether an image rendered at [had] pixels per point serves a request for [wanted] (within half a percent). */
internal fun sameScale(had: Float, wanted: Float): Boolean = kotlin.math.abs(had - wanted) <= 0.005f * kotlin.math.max(had, wanted)

/** A request: the key, and how to render it (page, scale, tile). */
data class ImageRequest(val key: ImageKey, val scale: Float, val tile: TileRect?, val prefetch: Boolean = false)

/** A stand-in image no longer in the cache (#685): its slot, its bytes, whether it is a tile and whether its slot is in view. */
internal data class StandIn<K>(val slot: K, val bytes: Long, val tile: Boolean, val inView: Boolean)

/**
 * Which stand-ins to let go when the images held are [over] the budget by that many bytes (#685):
 * those not in view, tiles first (each a small part of a page, rendered again when it is wanted),
 * then whole pages, until enough is freed; never one in view, which stands in until its new image
 * comes.
 */
internal fun <K> standInsToDrop(standIns: List<StandIn<K>>, over: Long): List<StandIn<K>> {
    if (over <= 0L) return emptyList()
    val out = ArrayList<StandIn<K>>()
    var freed = 0L
    for (s in standIns.filter { !it.inView }.sortedBy { if (it.tile) 0 else 1 }) {
        if (freed >= over) break
        out += s
        freed += s.bytes
    }
    return out
}

/** The tiles among [held] that stand in for [page]'s tiles of [level]: see [PageImages.otherLevelTiles]. */
internal fun standInTiles(held: Collection<PageImage>, page: Int, gen: Long, level: Int): List<PageImage> =
    held.filter { val k = it.key; !k.isBase && k.page == page && k.gen == gen && k.level != level }.sortedBy { it.scale }

/** Renders at least this long also report their size in the open timings (#236). */
internal const val SLOW_RENDER_MS = 250L

/**
 * The fields of a `slow_render` line (#236): which page, what kind of render, its size and scale, so
 * a page that is slow on every open can be found in the file and inspected on a computer. The page
 * is counted from 1, as the viewer shows it. Numbers and fixed words only: nothing from the document.
 */
internal fun slowRenderFields(r: ImageRequest, width: Int, height: Int, ms: Long): Array<Pair<String, Any?>> = arrayOf(
    "stage" to renderStage(r),
    "page_number" to r.key.page + 1,
    "ms" to ms,
    "width" to width,
    "height" to height,
    "scale_milli" to (r.scale * 1000f).roundToInt(),
    "level" to r.key.level,
    "tile" to (r.tile != null),
)

/** The open-timings stage of a render: whole page or tile, zoom-1 or low-resolution base, prefetch. */
internal fun renderStage(r: ImageRequest): String {
    val kind = when {
        r.tile != null -> "tile_render"
        r.key.level != 0 -> "page_render_lowres"
        else -> "page_render"
    }
    return if (r.prefetch) "${kind}_prefetch" else kind
}

/**
 * The rendered pages and tiles of one document, and the workers that render what the view asks
 * for, most wanted first. The view calls [want] with every frame's list; whatever is no longer
 * wanted when a worker gets to it is skipped. Images are kept up to [budgetBytes] (least
 * recently used go first), and a page's latest whole-page image is kept as a stand-in while its
 * pixels for a newer generation render.
 */
class PageImages(
    private val engine: Engine,
    private val doc: ULong,
    private val scope: CoroutineScope,
    private val budgetBytes: Int,
    workers: Int = 2,
    private val openedAt: Long = android.os.SystemClock.elapsedRealtime(),
    private val compact: Boolean = false,
    /** False for a second view of a document already open (#1420): its first page is no part of how long opening took. */
    opening: Boolean = true,
) {
    fun elapsedOpenMs(): Long = android.os.SystemClock.elapsedRealtime() - openedAt
    private val firstCanvas = CompletableDeferred<Unit>()
    suspend fun awaitFirstCanvas() { withTimeoutOrNull(1000L) { firstCanvas.await() } }

    private var firstDrawReported = false
    private var firstRequestReported = !opening
    private var firstRasterReported = !opening

    /** First whole-page raster submitted to Canvas; GPU presentation still needs a trace. */
    fun reportFirstDraw() {
        if (!firstDrawReported) {
            firstDrawReported = true
            firstCanvas.complete(Unit)
            scope.launch(job) {
                kotlinx.coroutines.delay(120L)
                synchronized(lock) { allowPrefetch = true }
                signal.trySend(Unit)
            }
            if (Log.isLoggable("PdfCraftOpen", Log.DEBUG)) Log.d("PdfCraftOpen", "first_page_canvas_ms=${android.os.SystemClock.elapsedRealtime() - openedAt}")
        }
    }

    private val lock = Any()
    private val cache = LinkedHashMap<ImageKey, PageImage>(64, 0.75f, true)
    private val fallback = HashMap<Int, PageImage>()
    /** The newest cached tile at each (page, level, tile), whatever its generation. */
    private val tileFallback = HashMap<Triple<Int, Int, Int>, PageImage>()
    private var allowPrefetch = false
    private var wanted: List<ImageRequest> = emptyList()
    private val inFlight = HashSet<ImageKey>()
    private val failures = RenderFailures()
    /** The stop switches of the tiles rendering now (#91), cancelled once the view stops wanting them. */
    private val stops = HashMap<ImageKey, RenderCancel>()
    private var bytes = 0
    /** Bumped by [invalidate]: a render started before it is of the old view and is dropped. */
    private var viewEpoch = 0
    private val signal = Channel<Unit>(Channel.CONFLATED)

    /** Bumped whenever an image arrives: the canvas reads it to redraw. */
    var version by mutableIntStateOf(0)
        private set

    /** The workers' job: cancelled when the document closes. */
    private val job = SupervisorJob(scope.coroutineContext[Job])

    init {
        repeat(workers) { scope.launch(job) { work() } }
        synchronized(live) { live.add(this) }
    }

    /** Stop the workers and drop the images (the document closed). */
    fun close() {
        synchronized(live) { live.remove(this) }
        firstCanvas.cancel()
        job.cancel()
        clear()
    }

    /** Drop every image the view does not want now (the app went to the background, #92). */
    fun trimToWanted() {
        val keep = synchronized(lock) { wanted.mapTo(HashSet()) { it.key } }
        val before = synchronized(lock) { bytes }
        trim(keep)
        // #92: what going to the background freed
        val after = synchronized(lock) { bytes }
        Diag.event(DiagArea.Memory, "page_images_trim", "kept" to keep.size, "freed_mb" to (before - after) / (1024 * 1024), "kept_mb" to after / (1024 * 1024))
    }

    companion object {
        /** The documents' image caches, for memory trims. */
        private val live = java.util.Collections.newSetFromMap(java.util.WeakHashMap<PageImages, Boolean>())

        /** [trimToWanted] on every open document. */
        fun trimAll() {
            val all = synchronized(live) { live.toList() }
            all.forEach { it.trimToWanted() }
        }
    }

    /** The images the view wants now, most wanted first. */
    fun want(requests: List<ImageRequest>) {
        // Distinguish waiting for Compose layout from waiting for the engine's first image.
        if (!firstRequestReported && requests.isNotEmpty()) {
            firstRequestReported = true
            OpenTiming.milestone("first_page_requested", openedAt)
        }
        synchronized(lock) {
            wanted = requests
            // The layout changed under a cached image (fit each page to the width, #524; another
            // page mode or window size): its key is the same, its scale is not. It goes, so the page
            // renders sharp again; the old pixels stay as the fallback until then.
            var dropped = false
            for (r in requests) {
                val have = cache[r.key] ?: continue
                if (!sameScale(have.scale, r.scale)) {
                    cache.remove(r.key)
                    bytes -= have.bytes
                    dropped = true
                }
            }
            // what stood in for pages no longer in view counts now, and goes when over budget (#685)
            if (dropped) evict()
            requests.maxOfOrNull { it.key.gen }?.let(failures::generationWanted)
            if (failures.size > 0) failures.forgetGivenUp(requests.mapTo(HashSet()) { it.key })
            // #91: a tile the view stopped wanting stops drawing, so the workers get to the ones in
            // view sooner. Whole pages finish: they stand in while their page scrolls back.
            for ((key, stop) in stops) {
                if (requests.none { it.key == key }) stop.cancel()
            }
        }
        signal.trySend(Unit)
    }

    fun get(key: ImageKey): PageImage? = synchronized(lock) { cache[key] }

    /**
     * The same generation now draws differently (a layer was shown or hidden): render what is in
     * view again. The old pixels stay as the fallback until the new ones replace them.
     */
    fun invalidate() {
        synchronized(lock) {
            viewEpoch++
            cache.clear()
            failures.clear()
            bytes = 0
            // the stand-ins are all that is held now; those out of view go when over budget (#685)
            evict()
        }
        signal.trySend(Unit)
    }

    /** The newest whole-page image of [page], whatever its generation. */
    fun latestBase(page: Int): PageImage? = synchronized(lock) { fallback[page] }

    /**
     * The oldest generation [page] is drawn at now (#1015): its whole-page image, and the older
     * tiles standing in, over it, for wanted tiles of the new generation that are still rendering.
     * Ink that landed in a generation stays drawn on top until this reaches it.
     */
    fun drawnGen(page: Int): Long = synchronized(lock) {
        var gen = fallback[page]?.key?.gen ?: return@synchronized Long.MIN_VALUE
        for (r in wanted) {
            val k = r.key
            // a slot's stand-in is its newest rendered tile, so an older one means the new is not drawn yet
            if (k.page != page || k.isBase || r.prefetch) continue
            tileFallback[Triple(page, k.level, k.tile)]?.let { if (it.key.gen < gen) gen = it.key.gen }
        }
        gen
    }

    /** The newest cached tile [tile] of [page] at [level], whatever its generation. */
    fun latestTile(page: Int, level: Int, tile: Int): PageImage? = synchronized(lock) { tileFallback[Triple(page, level, tile)] }

    /**
     * The cached tiles of [page] at generation [gen] cut for other zoom levels than [level], the
     * coarsest first. They stand in while the tiles of [level] render, so a pinch that crosses into
     * the next level keeps the page sharp instead of dropping to the whole-page image. Only cached
     * ones of this very generation: an older one would cover newer pixels of the page.
     */
    fun otherLevelTiles(page: Int, gen: Long, level: Int): List<PageImage> = synchronized(lock) {
        // values, not get: standing in does not count as a use in the cache's order
        standInTiles(cache.values, page, gen, level)
    }

    /**
     * One region of a page rendered now and not cached (the zoom box's sharp background, #130).
     * Null when the render fails or the document closed.
     */
    suspend fun renderRegion(page: Int, scale: Float, region: TileRect): ImageBitmap? = try {
        withContext(engine.renders + job) {
            engine.session.renderPageCompact(doc, page.toUInt(), scale, region, compact).toBitmap().asImageBitmap()
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("PdfCraft", "zoom box render of page $page failed: ${e.message}")
        null
    }

    /**
     * [region] of [page] at [scale], drawn without the comments at [hidden] (their positions on
     * the page): the live eraser's view of what lies under the ink it erases (#521). Not cached.
     */
    suspend fun renderHiding(page: Int, scale: Float, region: TileRect, hidden: List<Int>): ImageBitmap? = try {
        withContext(engine.renders + job) {
            engine.session.renderPageHiding(doc, page.toUInt(), scale, region, hidden.map { it.toUInt() }).toBitmap().asImageBitmap()
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        io.github.artcraftandroid.pdfcraft.engine.Diag.failure(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Ink, "erase_under_render", e)
        null
    }

    /**
     * [region] of [page] at [scale] as it is under form field [field], which is typed over it
     * (#1418). Null when typed text needs a plain box instead, or the render failed. Not cached.
     */
    suspend fun renderUnderField(page: Int, scale: Float, region: TileRect, field: String): ImageBitmap? = try {
        withContext(engine.renders + job) {
            engine.session.renderUnderField(doc, page.toUInt(), scale, region, field)?.toBitmap()?.asImageBitmap()
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        io.github.artcraftandroid.pdfcraft.engine.Diag.failure(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Render, "under_field_render", e)
        null
    }

    /**
     * The saved strokes the Draw eraser can take on [page], as the engine's whole-stroke eraser
     * measures them (#655); null when they cannot be read. Read beside the view's text, not
     * behind queued tools, so they are in while the eraser is still down.
     */
    internal suspend fun erasableStrokes(page: Int): List<ErasableInkStroke>? = try {
        withContext(engine.interactive + job) {
            engine.session.erasableStrokes(doc, page.toUInt()).mapNotNull { erasableInkStroke(it.index.toInt(), it.stroke.toInt(), it.points, it.halfWidths) }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        io.github.artcraftandroid.pdfcraft.engine.Diag.failure(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Ink, "erase_strokes_read", e)
        null
    }

    /** Forget everything (the document was replaced). */
    fun clear() = synchronized(lock) {
        cache.clear()
        fallback.clear()
        tileFallback.clear()
        failures.clear()
        bytes = 0
    }

    /** Drop everything but what is on screen (the system is short of memory). */
    fun trim(keep: Set<ImageKey>) = synchronized(lock) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in keep) {
                bytes -= e.value.bytes
                it.remove()
            }
        }
        fallback.values.retainAll { it.key in keep }
        tileFallback.values.retainAll { it.key in keep }
        version++
    }

    private fun next(): ImageRequest? = synchronized(lock) {
        val r = nextRenderRequest(wanted, cache.keys, inFlight, failures.blocked(android.os.SystemClock.elapsedRealtime()), allowPrefetch) ?: return null
        inFlight.add(r.key)
        r
    }

    private suspend fun work() {
        while (true) {
            val r = next()
            if (r == null) {
                signal.receive()
                continue
            }
            val stop = if (r.key.isBase) null else RenderCancel()
            val epoch = synchronized(lock) {
                if (stop != null) stops[r.key] = stop
                viewEpoch
            }
            val image = try {
                withContext(engine.renders) {
                    // #236: name what was drawn, and how many pixels a slow render had, so a report
                    // tells a deep-zoom tile from a page or a prefetch.
                    val stage = renderStage(r)
                    val started = android.os.SystemClock.elapsedRealtime()
                    val img = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure(stage) {
                        if (stop == null) engine.session.renderPageCompact(doc, r.key.page.toUInt(), r.scale, r.tile, compact)
                        else engine.session.renderPageCompactCancellable(doc, r.key.page.toUInt(), r.scale, r.tile, compact, stop)
                    }
                    val took = android.os.SystemClock.elapsedRealtime() - started
                    if (took >= SLOW_RENDER_MS) {
                        io.github.artcraftandroid.pdfcraft.engine.OpenTiming.count("slow_render_pixels", img.width.toLong() * img.height.toLong())
                        // #236: the page itself, so the one slow page near the reading position can be found.
                        io.github.artcraftandroid.pdfcraft.engine.Diag.event(
                            io.github.artcraftandroid.pdfcraft.engine.DiagArea.Render, "slow_render",
                            *slowRenderFields(r, img.width.toInt(), img.height.toInt(), took),
                        )
                    }
                    val bitmap = img.toBitmap()
                    PageImage(r.key, bitmap.asImageBitmap(), r.scale, r.tile?.x?.toInt() ?: 0, r.tile?.y?.toInt() ?: 0, bitmap.allocationByteCount)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Exceptions and bitmap OutOfMemoryError alike: retried after a back-off (#99).
                if (e !is Exception && e !is OutOfMemoryError) throw e
                if (stop?.isCancelled() == true) {
                    // not a failure: asked for again, it renders again
                    OpenTiming.count("tile_render_cancelled", 1L)
                } else {
                    Log.w("PdfCraft", "render of ${r.key} failed: ${e.message}")
                    io.github.artcraftandroid.pdfcraft.engine.Diag.failure(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Render, "page_render", e)
                    val wait = synchronized(lock) { failures.record(r.key, android.os.SystemClock.elapsedRealtime()) }
                    // Retried after wait_ms, or left out until the next edit when gave_up (#99).
                    io.github.artcraftandroid.pdfcraft.engine.Diag.event(
                        io.github.artcraftandroid.pdfcraft.engine.DiagArea.Render, "render_retry",
                        "page" to r.key.page, "base" to r.key.isBase, "level" to r.key.level,
                        "oom" to (e is OutOfMemoryError), "wait_ms" to wait, "gave_up" to (wait == null),
                    )
                    if (wait != null) {
                        scope.launch(job) {
                            kotlinx.coroutines.delay(wait)
                            signal.trySend(Unit)
                        }
                    }
                }
                null
            } finally {
                synchronized(lock) {
                    inFlight.remove(r.key)
                    stops.remove(r.key)
                }
                // out of the map first, so want() never cancels a destroyed switch
                stop?.destroy()
            }
            if (image != null && synchronized(lock) { epoch != viewEpoch }) {
                // drawn with the view before invalidate(): ask for it again
                signal.trySend(Unit)
                continue
            }
            // #91: a tile finished after the view moved on (a fling, a pinch through several detail
            // levels) is not cached, so it cannot push out images about to be needed. Whole pages
            // are kept: they stand in while their page scrolls back.
            if (image != null && !r.key.isBase && synchronized(lock) { wanted.none { it.key == r.key } }) {
                OpenTiming.count("stale_tile_dropped", 1L)
            } else if (image != null) {
                synchronized(lock) {
                    val failedBefore = failures.succeeded(r.key)
                    if (failedBefore > 0) {
                        io.github.artcraftandroid.pdfcraft.engine.Diag.event(
                            io.github.artcraftandroid.pdfcraft.engine.DiagArea.Render, "render_recovered",
                            "page" to r.key.page, "base" to r.key.isBase, "failed_tries" to failedBefore,
                        )
                    }
                    cache.put(r.key, image)?.let { bytes -= it.bytes }
                    bytes += image.bytes
                    if (r.key.isBase) {
                        val old = fallback[r.key.page]
                        if (old == null || old.key.gen <= r.key.gen) fallback[r.key.page] = image
                    } else {
                        val slot = Triple(r.key.page, r.key.level, r.key.tile)
                        val old = tileFallback[slot]
                        if (old == null || old.key.gen <= r.key.gen) tileFallback[slot] = image
                    }
                    evict()
                }
                if (r.key.isBase && !firstRasterReported) {
                    firstRasterReported = true
                    OpenTiming.milestone("first_page_raster_ready", openedAt, bytes = image.bytes.toLong())
                }
                version++
            }
            // let the other workers and the next frame's wishes in
            signal.trySend(Unit)
        }
    }

    /**
     * The stand-ins whose image is no longer in the cache (#685): after [invalidate] or a rescale
     * dropped it there, it is held for the stand-in alone, outside [bytes].
     */
    private fun orphanStandIns(): List<StandIn<Any>> {
        val pages = wanted.filter { it.key.isBase }.mapTo(HashSet()) { it.key.page }
        val tiles = wanted.filter { !it.key.isBase }.mapTo(HashSet()) { Triple(it.key.page, it.key.level, it.key.tile) }
        val out = ArrayList<StandIn<Any>>()
        // containsKey: a get would count as a use in the cache's order
        for ((page, image) in fallback) if (!cache.containsKey(image.key)) out += StandIn<Any>(page, image.bytes.toLong(), false, page in pages)
        for ((slot, image) in tileFallback) if (!cache.containsKey(image.key)) out += StandIn<Any>(slot, image.bytes.toLong(), true, slot in tiles)
        return out
    }

    /**
     * Drop images over budget: first the stand-ins no longer in the cache and not in view (#685),
     * then the least recently used cached images, never the ones wanted now. The stand-ins left
     * count in the budget too.
     */
    private fun evict() {
        val orphans = orphanStandIns()
        var held = bytes.toLong() + orphans.sumOf { it.bytes }
        if (held <= budgetBytes) return
        for (s in standInsToDrop(orphans, held - budgetBytes)) {
            @Suppress("UNCHECKED_CAST")
            if (s.tile) tileFallback.remove(s.slot as Triple<Int, Int, Int>) else fallback.remove(s.slot as Int)
            held -= s.bytes
        }
        if (held <= budgetBytes) return
        val keep = wanted.mapTo(HashSet()) { it.key }
        val it = cache.entries.iterator()
        while (held > budgetBytes && it.hasNext()) {
            val e = it.next()
            if (e.key in keep) continue
            bytes -= e.value.bytes
            held -= e.value.bytes
            it.remove()
            if (fallback[e.key.page]?.key == e.key) fallback.remove(e.key.page)
            val slot = Triple(e.key.page, e.key.level, e.key.tile)
            if (tileFallback[slot]?.key == e.key) tileFallback.remove(slot)
        }
    }
}
