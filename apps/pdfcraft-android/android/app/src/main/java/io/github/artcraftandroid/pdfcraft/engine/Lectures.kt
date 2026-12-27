package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** A comment written while a lecture was recorded: its id (`/NM`), page (0-based) and when, in the recording. */
data class LectureMark(val comment: String, val page: Int, val atMs: Long)

/** One recording made beside a document, and the comments written during it. */
data class Lecture(val id: String, val started: Long, val durationMs: Long, val marks: List<LectureMark>) {
    val fileName: String get() = "$id.m4a"

    fun json(): JSONObject = JSONObject().put("id", id).put("started", started).put("duration", durationMs)
        .put("marks", JSONArray(marks.map { JSONObject().put("c", it.comment).put("p", it.page).put("t", it.atMs) }))

    companion object {
        fun from(o: JSONObject): Lecture? {
            val id = o.optString("id").takeIf { Lectures.validId(it) } ?: return null
            val a = o.optJSONArray("marks") ?: JSONArray()
            val marks = (0 until a.length()).mapNotNull { i ->
                val m = a.optJSONObject(i) ?: return@mapNotNull null
                val c = m.optString("c").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                LectureMark(c, m.optInt("p"), m.optLong("t").coerceAtLeast(0))
            }
            return Lecture(id, o.optLong("started"), o.optLong("duration").coerceAtLeast(0), marks)
        }
    }
}

/**
 * Lecture recordings (#142), kept beside the documents they were made with, in the app's private
 * files: the audio as `<id>.m4a`, and an index from each document's URI to its recordings and
 * when each comment was written in them. While one is made its sound is `<id>.aac`, which can be
 * read however recording ended ([AdtsAudio]), and [finish] makes the `.m4a` of it; `<id>.levels`
 * holds how loud it was, a byte for each [LEVEL_MS]. Small synchronous reads and writes; callers stay off
 * the main thread.
 */
class Lectures(val dir: File, private val toMp4: (File, File) -> Long? = AdtsAudio::toMp4) {
    private val lock = Any()
    private val index = SafeFile(File(dir, "index.json"))

    fun list(uri: String): List<Lecture> = synchronized(lock) {
        val a = read().optJSONArray(uri) ?: return@synchronized emptyList()
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Lecture::from) }.sortedByDescending { it.started }
    }

    /** Its sound; as it was recorded while [finish] hasn't made the final file of it. */
    fun audio(l: Lecture): File = File(dir, l.fileName).let { f -> File(dir, "${l.id}.aac").takeIf { !f.isFile && it.isFile } ?: f }

    /** A new recording's id and file. */
    fun newFile(now: Long): Pair<String, File> {
        dir.mkdirs()
        val id = "lecture-$now"
        return id to File(dir, "$id.aac")
    }

    /** How loud recording [id] is, written while it is made. */
    fun levelsFile(id: String): File = File(dir, "$id.levels")

    /** How loud [l] is over its length (0 to 1), one for each [LEVEL_MS]; empty for one made before this was kept. */
    fun levels(l: Lecture): List<Float> =
        runCatching { levelsFile(l.id).readBytes().map { (it.toInt() and 0xFF) / 255f } }.getOrDefault(emptyList())

    /** Recording [id] is over: make its `.m4a`. Its length, or null when nothing was recorded; what was is never lost, even when this fails. */
    fun finish(id: String): Long? {
        val raw = File(dir, "$id.aac")
        val done = File(dir, "$id.m4a")
        val pending = File(dir, "$id.m4a.tmp")
        val length = try {
            toMp4(raw, pending)
        } catch (e: Exception) {
            // no room for a second file, say: players read this form too, by what is in it
            Diag.failure(DiagArea.Study, "lecture_finish", e)
            pending.delete()
            val read = runCatching { raw.inputStream().buffered().use { AdtsAudio.read(it) { _, _ -> } } }.getOrNull()
            if (read == null) return null
            if (!raw.renameTo(done)) throw e
            return AdtsAudio.lengthMs(read.first, read.second)
        }
        if (length == null) {
            pending.delete()
            return null
        }
        if (!pending.renameTo(done)) throw java.io.IOException("rename")
        raw.delete()
        return length
    }

    /**
     * Finish the recordings the app was closed in the middle of (#1282), but none [begun] since it
     * started. How many came back.
     */
    fun recover(begun: Long): Int {
        val cut = dir.list().orEmpty().filter { it.endsWith(".aac") }.map { it.removeSuffix(".aac") }
            .filter { id -> validId(id) && id.removePrefix("lecture-").toLongOrNull()?.let { it < begun } == true }
        return cut.count { id ->
            // left for the next start when it can't be finished now
            val length = runCatching { finish(id) }.getOrElse { return@count false }
            val known = length != null && setLength(id, length)
            // nothing in it, or its document's list was never written: nobody could play it
            if (!known) listOf("aac", "m4a", "levels").forEach { File(dir, "$id.$it").delete() }
            known
        }
    }

    private fun setLength(id: String, durationMs: Long): Boolean = synchronized(lock) {
        val all = read()
        for (uri in all.keys()) {
            val a = all.optJSONArray(uri) ?: continue
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i)?.takeIf { it.optString("id") == id } ?: continue
                o.put("duration", durationMs)
                write(all)
                return@synchronized true
            }
        }
        false
    }

    /** Keep [l] (replacing one with its id) for [uri]. */
    fun put(uri: String, l: Lecture) = synchronized(lock) {
        val all = read()
        val list = all.optJSONArray(uri)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Lecture::from) } }.orEmpty()
        all.put(uri, JSONArray((list.filter { it.id != l.id } + l).map { it.json() }))
        write(all)
    }

    /** The document at [from] was renamed and is at [to] now: its recordings go with it. */
    fun move(from: String, to: String) = synchronized(lock) {
        val all = read()
        val moved = all.optJSONArray(from)
        if (from == to || moved == null) return@synchronized
        val both = all.optJSONArray(to) ?: JSONArray()
        for (i in 0 until moved.length()) both.put(moved.get(i))
        all.remove(from)
        all.put(to, both)
        write(all)
    }

    fun delete(uri: String, id: String) = synchronized(lock) {
        val all = read()
        val a = all.optJSONArray(uri) ?: return@synchronized
        val rest = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Lecture::from) }.filter { it.id != id }
        if (rest.isEmpty()) all.remove(uri) else all.put(uri, JSONArray(rest.map { it.json() }))
        write(all)
        if (validId(id)) listOf("m4a", "aac", "levels").forEach { File(dir, "$id.$it").delete() }
    }

    private fun read(): JSONObject = index.read(::JSONObject) ?: JSONObject()

    private fun write(o: JSONObject) {
        dir.mkdirs()
        index.write(o.toString())
    }

    companion object {
        /** Where playback starts for a comment: a little before it was written, to hear the lead-in. */
        const val LEAD_IN_MS = 3_000L

        /** How much of a recording each kept level stands for. */
        const val LEVEL_MS = 250L

        fun validId(id: String) = Regex("lecture-\\d{1,19}").matches(id)

        /** The recording and position to play for [comment] (its id), the newest recording first. */
        fun seekFor(lectures: List<Lecture>, comment: String): Pair<Lecture, Long>? {
            for (l in lectures.sortedByDescending { it.started }) {
                val m = l.marks.firstOrNull { it.comment == comment } ?: continue
                return l to (m.atMs - LEAD_IN_MS).coerceIn(0, maxOf(0, l.durationMs))
            }
            return null
        }

        /** The comments of [l] written by [atMs] into the recording (for showing what was there then). */
        fun writtenBy(l: Lecture, atMs: Long): Set<String> = l.marks.filter { it.atMs <= atMs }.mapTo(HashSet()) { it.comment }
    }
}

/** Time spent recording, not counting pauses. */
class RecordingClock(private val now: () -> Long) {
    private var runningSince: Long? = null
    private var banked = 0L

    val running: Boolean get() = runningSince != null

    fun start() { if (runningSince == null) runningSince = now() }
    fun pause() { runningSince?.let { banked += now() - it }; runningSince = null }
    fun elapsed(): Long = banked + (runningSince?.let { now() - it } ?: 0L)
}
