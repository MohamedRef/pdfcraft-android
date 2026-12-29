package io.github.artcraftandroid.pdfcraft.engine

import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.InternalException
import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.core.MobileSession
import io.github.artcraftandroid.pdfcraft.core.RenderedImage
import io.github.artcraftandroid.pdfcraft.core.ToolJob
import io.github.artcraftandroid.pdfcraft.core.initLogging
import io.github.artcraftandroid.pdfcraft.appLanguage
import io.github.artcraftandroid.pdfcraft.text
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asCoroutineDispatcher
import org.json.JSONArray
import org.json.JSONObject

/**
 * The PdfCraft engine (Rust: `apps/pdfcraft-android`) as the app uses it: one [MobileSession]
 * and the threads its blocking calls run on. Never call the session from the main thread: tools
 * are quick, renders and saves are not.
 */
class Engine private constructor(val session: MobileSession) {
    /** Tools run one at a time, in the order the UI issued them. */
    val commands: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /**
     * Page renders: the view's pages and tiles. Native calls block, so every engine queue is a
     * slice of [Dispatchers.IO], never of the CPU-sized Default pool (#90, #96).
     */
    val renders: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)

    private val preparation = java.util.concurrent.ThreadPoolExecutor(
        0, 1, 15L, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue<Runnable>(),
        java.util.concurrent.ThreadFactory { task ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "PdfCraft preparation").apply { isDaemon = true }
        },
    ).asCoroutineDispatcher()

    suspend fun completeOpen(doc: ULong) = withContext(preparation) { engineFailuresAsMobile { session.completeOpen(doc) } }

    /** Thumbnails and previews (page grid, comment snippets, crop and file cards). */
    val thumbnails: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /**
     * Whole-document text passes (search, the Read Aloud word count), so they never hold up
     * thumbnails or a long press (#96).
     */
    val documentText: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /**
     * Text of the pages in view (selection, Read Aloud) and one-off small renders such as a
     * colour sample. These read the document as the last finished tool left it and need not
     * wait for queued tools (#96, #113).
     */
    val interactive: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)

    /**
     * Run [block] on the session, after the commands issued before it. A panic in the engine
     * reaches here as [InternalException]; it is turned into a [MobileException] so that every
     * caller's existing error handling shows it instead of the app crashing (#114).
     */
    suspend fun <T> command(block: MobileSession.() -> T): T = withContext(commands) { engineFailuresAsMobile { session.block() } }

    /**
     * Run the engine tool [name] (the tools of `pdfcraft-cli run` and MCP; pages are 1-based)
     * with [args], after the commands issued before it. Throws [MobileException] with a message
     * for the user when the tool refuses or fails. A [job], for the tools that report their steps
     * (`doc_optimize`), can be read for how far the tool is and can stop it (#634): the tool then
     * fails, having written nothing.
     */
    suspend fun tool(name: String, args: Map<String, Any?> = emptyMap(), job: ToolJob? = null): JSONObject = command {
        val started = System.nanoTime()
        var ok = false
        var error: Throwable? = null
        try {
            val out = if (job == null) execute(name, toJson(args).toString()) else executeWatched(name, toJson(args).toString(), job)
            (if (out.trimStart().startsWith("{")) JSONObject(out) else JSONObject().put("result", out)).also { ok = true }
        } catch (e: Throwable) {
            error = e
            throw e
        } finally {
            // the diagnostics log keeps failed and slow tools only: an edit is a tool call too.
            // A failure says its kind and a fixed reason word, never its text (#572).
            val ms = (System.nanoTime() - started) / 1_000_000
            if (!ok || ms >= SLOW_TOOL_MS) Diag.event(
                DiagArea.Tool, "tool", "name" to name, "ms" to ms, "ok" to ok,
                "error_class" to error?.let(::DiagClass), "reason" to error?.message?.let(::toolRefusalWord),
            )
        }
    }

    /**
     * Run [groups] of related edit commands on the same serial dispatcher, with no other UI
     * command between them. A group is all or nothing: when one of its commands fails, the ones
     * of that group already applied are undone again, and the groups after it are not run. The
     * groups before it stay applied. Throws [ToolBatchException] with how many groups were applied.
     */
    suspend fun toolBatch(name: String, groups: List<List<Map<String, Any?>>>): Int = command {
        // Each command maps a panic to a MobileException itself, so the refused group says it plainly.
        runToolBatch(groups, execute = { args -> engineFailuresAsMobile { execute(name, toJson(args).toString()) } }, undo = { args ->
            engineFailuresAsMobile { execute("edit_undo", toJson(mapOf("doc" to args["doc"])).toString()) }
        })
    }

    /**
     * [toolBatch] for `comment_add` as one engine call (#595): the engine's `comment_add_steps`
     * adds each comment as its own undo step, as the commands one by one do, takes back a refused
     * group's comments and keeps the groups before it, but rebuilds the document's view once
     * instead of after each comment. On a book with 28,000 links each rebuild read all of them:
     * 20 strokes took 14 s to commit. Throws [ToolBatchException] as [toolBatch] does.
     */
    suspend fun commentAddSteps(doc: Any?, groups: List<List<Map<String, Any?>>>): Int {
        val out = tool("comment_add_steps", mapOf("doc" to doc, "groups" to groups))
        val added = out.optInt("added", 0)
        if (out.has("error")) {
            throw ToolBatchException(added, out.optBoolean("rolled_back", false), MobileException.Command(out.optString("error")))
        }
        return added
    }

    /** Drop native renderers and text layers. Blocking: call off the main thread (#92). */
    fun trimMemory() = session.releaseMemory()

    /**
     * Unpack the models shipped in the app's assets (text recognition and the scanner) and point
     * the engine at them. Returns false when this build has no text-recognition models. Blocking:
     * call off the main thread. See [prepareModels].
     */
    fun prepareOcrModels(context: android.content.Context): Boolean = prepareModels(context).ocr

    /**
     * Bring `filesDir/models` up to date with the models in the app (#289): a file is copied when
     * it is new, when an update replaced it under the same name, or when the copy on disk is not
     * its size ([ModelFiles]). The check runs once per process; [force] copies every file again
     * (the scanner's testing option). Blocking: call off the main thread.
     */
    internal fun prepareModels(context: android.content.Context, force: Boolean = false): PreparedModels = synchronized(MODELS_LOCK) {
        prepared?.takeIf { !force }?.let { return it }
        val assets = context.assets
        val names = runCatching { assets.list("models")?.toList() }.getOrNull().orEmpty()
        val dir = java.io.File(context.filesDir, "models")
        if (names.none { it.endsWith(".rten") || it.endsWith(".onnx") }) return PreparedModels(false, null).also { prepared = it }
        val open = { name: String -> assets.open("models/$name") }
        val listed = runCatching { assets.open("models/${ModelFiles.INDEX}").bufferedReader().use { ModelFiles.parseIndex(it.readText()) } }.getOrNull()
        val bundled = listed?.takeIf { it.isNotEmpty() } ?: ModelFiles.indexFromFiles(names, open)
        val report = ModelFiles.install(dir, bundled, open, force)
        android.system.Os.setenv("PDFCRAFT_MODELS", dir.absolutePath, true)
        Diag.event(DiagArea.Scan, "model_files", *report.diag(), "listed" to (listed != null), "force" to force)
        if (Diag.enabled()) {
            // which models the engine will accept, read and hashed only while the log is recorded
            runCatching { io.github.artcraftandroid.pdfcraft.core.scanModelStates() }.getOrNull()?.let { states ->
                Diag.event(DiagArea.Scan, "model_states", *states.map { it.id to it.state.name.lowercase() }.toTypedArray())
            }
        }
        // a model that was loaded before it was replaced is loaded again from the new file
        if (report.copied.isNotEmpty()) runCatching { session.releaseMemory() }
        PreparedModels(bundled.any { it.name.endsWith(".rten") }, report).also { prepared = if (report.failed.isEmpty()) it else null }
    }

    /** What [prepareModels] found: whether text recognition has its models, and what was copied (null: no models in this build). */
    internal data class PreparedModels(val ocr: Boolean, val report: ModelInstallReport?)

    companion object {
        private val MODELS_LOCK = Any()

        /** What the models check found in this process; null until it ran (or when a copy failed, to try again). */
        @Volatile private var prepared: PreparedModels? = null

        fun open(context: android.content.Context): Engine {
            initLogging()
            val session = MobileSession()
            session.setPrivateInputRoot(context.filesDir.absolutePath)
            // Scan reads camera photos and writes page images only inside the cache directory
            io.github.artcraftandroid.pdfcraft.core.scanSetRoot(context.cacheDir.absolutePath)
            io.github.artcraftandroid.pdfcraft.core.scanSetPixelBackend(io.github.artcraftandroid.pdfcraft.scanner.DocumentPixels(context))
            io.github.artcraftandroid.pdfcraft.core.setPageReader(io.github.artcraftandroid.pdfcraft.scanner.DocumentText(context))
            return Engine(session)
        }

        /** Maps, lists, arrays and plain values as JSON (nulls are left out of objects). */
        fun toJson(value: Any?): Any = when (value) {
            null -> JSONObject.NULL
            is Map<*, *> -> JSONObject().apply { for ((k, v) in value) if (v != null) put(k.toString(), toJson(v)) }
            is Iterable<*> -> JSONArray().apply { value.forEach { put(toJson(it)) } }
            is IntArray -> JSONArray().apply { value.forEach { put(it) } }
            is DoubleArray -> JSONArray().apply { value.forEach { put(it) } }
            is FloatArray -> JSONArray().apply { value.forEach { put(it.toDouble()) } }
            is Array<*> -> JSONArray().apply { value.forEach { put(toJson(it)) } }
            is Float -> value.toDouble()
            is UInt -> value.toLong()
            is ULong -> value.toLong()
            else -> value
        }
    }
}

/** A [Engine.toolBatch] stopped at a failing group: [applied] groups before it were applied. */
class ToolBatchException(val applied: Int, val rolledBack: Boolean, override val cause: Throwable) : Exception(cause.message, cause)

/**
 * [Engine.toolBatch] without the engine, so the all-or-nothing rule is unit-testable: [execute]
 * applies one command (one undo step), [undo] takes back the last one of a document.
 */
internal fun runToolBatch(
    groups: List<List<Map<String, Any?>>>,
    execute: (Map<String, Any?>) -> Unit,
    undo: (Map<String, Any?>) -> Unit,
): Int {
    groups.forEachIndexed { index, group ->
        val done = ArrayList<Map<String, Any?>>()
        try {
            for (args in group) {
                execute(args)
                done.add(args)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val rolledBack = runCatching { done.asReversed().forEach(undo) }.isSuccess
            throw ToolBatchException(index, rolledBack, e)
        }
    }
    return groups.size
}

/**
 * Run [block], turning an engine panic ([InternalException], which UniFFI throws when Rust
 * panics) into [MobileException.Command] with a message for the user (#114).
 */
internal inline fun <T> engineFailuresAsMobile(block: () -> T): T = try {
    block()
} catch (e: InternalException) {
    // #114: an engine panic, caught; the log keeps only that it happened, never its message
    Diag.event(DiagArea.Error, "engine_panic", "error_class" to DiagClass(e))
    throw MobileException.Command(INTERNAL_ERROR)
}

/** The English text of a mapped engine panic; [userMessage] says it in the app's language. */
internal const val INTERNAL_ERROR = "An internal error stopped this action. If the document looks wrong, close it and open it again."

/** A tool call this slow is logged in the diagnostics log (faster ones only when they fail). */
internal const val SLOW_TOOL_MS = 100L

/** Reject invalid native buffers *before* allocating a Bitmap on the Java heap. */
internal fun expectedBitmapByteCount(width: Long, height: Long): Int? {
    if (width <= 0L || height <= 0L || width > 8192L || height > 8192L) return null
    val bytes = width * height * 4L
    return bytes.takeIf { it <= 4L * 1024L * 1024L * 4L }?.toInt()
}

/** The pixels as a bitmap: the engine's premultiplied RGBA bytes are the `ARGB_8888` memory layout. */
fun RenderedImage.toBitmap(): Bitmap {
    val expected = expectedBitmapByteCount(width.toLong(), height.toLong())
    require(expected != null && rgba.size == expected) { "Invalid native PDF raster dimensions or buffer length" }
    val bitmap = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
    return bitmap
}

/** The user-facing message of an engine failure. */
val Throwable.userMessage: String
    get() = userMessage { it }

/**
 * The user-facing message of a failure, its English detail first passed through [tidy].
 *
 * The engine words its refusals in English (#118). Outside English the message leads with a
 * translated summary of what failed, and keeps the engine's reason on the next line, so nothing
 * it says is lost. Failures from the app itself already carry text in the app's language.
 */
fun Throwable.userMessage(tidy: (String) -> String): String {
    val detail = message?.takeIf { it.isNotBlank() }?.let(tidy)
    return when {
        isStorageFull() -> text(R.string.error_storage_full)
        // Android's words for a grant that ended name the provider and the address, not what to do
        this is SecurityException -> text(R.string.msg_file_access_lost)
        else -> engineMessage(detail)
    }
}

private fun Throwable.engineMessage(detail: String?): String {
    return when (this) {
        is MobileException.NeedsPassword -> text(R.string.files_error_needs_password)
        is MobileException.WrongPassword -> text(R.string.common_wrong_password)
        is MobileException -> if (message == INTERNAL_ERROR) text(R.string.error_engine_internal) else engineFailure(
            detail,
            english = appLanguage() == "en",
        ) {
            text(
                when (this) {
                    is MobileException.Open -> R.string.error_engine_open
                    is MobileException.Render -> R.string.error_engine_render
                    is MobileException.NoDocument -> R.string.error_engine_no_document
                    else -> R.string.error_engine_command
                },
            )
        }
        else -> detail ?: text(R.string.files_error_generic)
    }
}

/**
 * An engine failure's message: its English [detail] as is in English, else after the translated
 * [summary], which is only read when it is needed.
 */
internal inline fun engineFailure(detail: String?, english: Boolean, summary: () -> String): String = when {
    detail == null -> summary()
    english -> detail
    else -> "${summary()}\n$detail"
}

/** Native compact rasters stay packed across JNI. Android may align RGB565 rows to four bytes. */
fun io.github.artcraftandroid.pdfcraft.core.CompactImage.toBitmap(): Bitmap {
    val bpp = if (rgb565) 2 else 4
    val expected = expectedBitmapByteCount(width.toLong(), height.toLong())
    require(expected != null && pixels.size == expected / 4 * bpp) { "Invalid native PDF raster" }
    val bitmap = Bitmap.createBitmap(width.toInt(), height.toInt(), if (rgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
    val packedRow = width.toInt() * bpp
    val buffer = paddedRasterRows(pixels, packedRow, bitmap.rowBytes, height.toInt())
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(buffer))
    return bitmap
}

internal fun paddedRasterRows(pixels: ByteArray, packedRow: Int, rowBytes: Int, height: Int): ByteArray {
    require(packedRow > 0 && height > 0 && rowBytes >= packedRow && pixels.size.toLong() == packedRow.toLong() * height)
    if (packedRow == rowBytes) return pixels
    require(rowBytes.toLong() * height <= 32L * 1024 * 1024)
    return ByteArray(rowBytes * height).also { out ->
        repeat(height) { row -> pixels.copyInto(out, row * rowBytes, row * packedRow, (row + 1) * packedRow) }
    }
}

/**
 * A fixed word for why the engine refused a tool, from its message (#572): the message itself
 * can name a file or quote PDF text, so only the kind of refusal reaches the log.
 */
internal fun toolRefusalWord(message: String): String {
    val m = message.lowercase()
    return when {
        "unknown argument" in m -> "unknown_argument"
        "unknown tool" in m -> "unknown_tool"
        "password" in m -> "password"
        "locked" in m -> "locked"
        "too large" in m || "more than" in m || "at most" in m || " to 4096" in m -> "too_large"
        "must be" in m || "requires" in m || "invalid" in m || "must have" in m -> "invalid_argument"
        "no such" in m || "not found" in m || "out of range" in m || "no annotation" in m -> "not_found"
        "not allowed" in m || "permission" in m || "read-only" in m || "read only" in m -> "not_allowed"
        else -> "other"
    }
}
