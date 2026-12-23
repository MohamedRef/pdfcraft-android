package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.content.Intent
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.UUID

/**
 * A record of the pages taken in the camera and not yet in a scan (#1221), kept beside the photos
 * in `cache/capture`. It goes when the pages are saved in a scan or discarded; one that is still
 * there when the scanner next opens is from a crash or a swiped-away app, and is offered back.
 */
internal class CameraBatch private constructor(private val file: File) {
    /** A photo with its trim and book shape: together, so a missing photo never shifts the others' trims. */
    data class Page(val photo: File, val crop: String, val book: String)

    /** What was being scanned; the camera's names for these are in [CaptureScenes]. */
    data class Contents(val scene: Int, val cardLayout: String, val extractText: Boolean, val pages: List<Page>)

    val name: String get() = file.name

    fun write(contents: Contents) {
        val pages = JSONArray()
        contents.pages.forEach { pages.put(JSONObject().put("photo", it.photo.name).put("crop", it.crop).put("book", it.book)) }
        val json = JSONObject().put("scene", contents.scene).put("card_layout", contents.cardLayout)
            .put("extract_text", contents.extractText).put("pages", pages)
        val pending = File(file.path + ".tmp")
        runCatching {
            pending.writeText(json.toString())
            if (!pending.renameTo(file)) error("rename")
        }.onFailure {
            pending.delete()
            Diag.event(DiagArea.Scan, "camera_batch_unwritten", "error" to it.javaClass.simpleName)
        }
    }

    /** The recorded pages whose photos are still there, or null when none is or the record can't be read. */
    fun read(): Contents? = runCatching {
        val json = JSONObject(file.readText())
        val list = json.getJSONArray("pages")
        val pages = (0 until list.length()).map { list.getJSONObject(it) }.mapNotNull {
            // only the name is kept: the photo is always beside the record
            val photo = File(file.parentFile, File(it.getString("photo")).name)
            if (photo.isFile && photo.length() > 0) Page(photo, it.optString("crop"), it.optString("book")) else null
        }
        if (pages.isEmpty()) null
        else Contents(json.optInt("scene", CaptureScenes.BATCH), json.optString("card_layout", "portrait"), json.optBoolean("extract_text"), pages)
    }.getOrNull()

    /** The pages are in a scan now: the record and what is left of the photos go. */
    fun saved() {
        read()?.pages?.forEach { it.photo.delete() }
        close()
        file.delete()
    }

    /** The person let the pages go. */
    fun discarded() {
        val pages = read()?.pages.orEmpty()
        saved()
        Diag.event(DiagArea.Scan, "camera_batch_discarded", "pages" to pages.size)
    }

    /** No camera is adding to this record any more. */
    fun close() {
        open.remove(file.path)
    }

    companion object {
        /** The extra naming the record whose pages an intent carries. */
        const val EXTRA_RECORD = "pdfcraft.scan.BATCH_RECORD"
        private const val PREFIX = "batch-"
        private const val SUFFIX = ".json"

        /** Photos no record names are old after this long: a camera may be about to record a newer one. */
        private const val ORPHAN_MS = 24L * 3600 * 1000

        /** Records a camera in this process is adding to. */
        private val open: MutableSet<String> = Collections.synchronizedSet(HashSet())

        /** Whether Scanner testing's "Offer pages the camera didn't finish" is on. */
        @JvmStatic fun offered(context: Context): Boolean =
            ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).batchRecovery

        private fun folder(context: Context) = File(context.cacheDir, "capture")

        /** A new record in [folder], or the one called [name]. */
        @JvmStatic fun open(folder: File, name: String?): CameraBatch =
            CameraBatch(File(folder, if (known(name)) name!! else PREFIX + UUID.randomUUID() + SUFFIX)).also { open += it.file.path }

        /** The record an importing intent names, or null. */
        @JvmStatic fun of(context: Context, intent: Intent?): CameraBatch? =
            intent?.getStringExtra(EXTRA_RECORD)?.takeIf(::known)?.let { CameraBatch(File(folder(context), it)) }

        private fun known(name: String?) = name != null && name.startsWith(PREFIX) && name.endsWith(SUFFIX) && File(name).name == name

        /** The newest unfinished batch in [folder]; records with no photos left are removed on the way. */
        @JvmStatic fun unfinished(folder: File): CameraBatch? {
            val records = folder.listFiles { f -> known(f.name) && f.path !in open }.orEmpty().sortedByDescending { it.lastModified() }
            var found: CameraBatch? = null
            for (f in records) {
                val batch = CameraBatch(f)
                if (batch.read() == null) f.delete() else if (found == null) found = batch
            }
            return found
        }

        /** Remove photos in [folder] that no record names and that are over a day old. Returns how many. */
        @JvmStatic fun removeOrphans(folder: File, now: Long): Int {
            val files = folder.listFiles().orEmpty()
            val named = files.filter { known(it.name) }.flatMap { CameraBatch(it).read()?.pages.orEmpty() }.map { it.photo.name }.toSet()
            return files.count { !known(it.name) && it.isFile && it.name !in named && now - it.lastModified() > ORPHAN_MS && it.delete() }
        }

        /** [unfinished] for the app, when the option is on. */
        @JvmStatic fun waiting(context: Context): CameraBatch? {
            if (!offered(context)) return null
            val folder = folder(context)
            removeOrphans(folder, System.currentTimeMillis()).takeIf { it > 0 }?.let { Diag.event(DiagArea.Scan, "camera_batch_orphans", "removed" to it) }
            return unfinished(folder)?.also { Diag.event(DiagArea.Scan, "camera_batch_found", "pages" to it.read()?.pages?.size) }
        }

        /** What the person chose for a batch found: `recover`, `delete` or `later`. */
        @JvmStatic fun answered(choice: String, pages: Int) =
            Diag.event(DiagArea.Scan, "camera_batch_answer", "choice" to choice, "pages" to pages)

        /** [contents] as the camera hands over a finished batch, for the same import. */
        @JvmStatic fun result(batch: CameraBatch, contents: Contents): Intent = Intent()
            .putExtra(EXTRA_RECORD, batch.name)
            .putExtra(CameraActivity.EXTRA_EXTRACT_TEXT, contents.extractText)
            .putExtra(CaptureScenes.EXTRA_MODE, contents.scene)
            .putExtra("cardLayout", contents.cardLayout)
            .putStringArrayListExtra(CaptureScenes.EXTRA_CORNERS, ArrayList(contents.pages.map { it.crop }))
            .putStringArrayListExtra(CaptureScenes.EXTRA_BOOK, ArrayList(contents.pages.map { it.book }))
    }
}
