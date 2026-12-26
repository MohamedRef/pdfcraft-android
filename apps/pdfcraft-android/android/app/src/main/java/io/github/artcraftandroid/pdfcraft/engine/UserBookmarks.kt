package io.github.artcraftandroid.pdfcraft.engine

import androidx.compose.runtime.mutableStateMapOf
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.text
import java.io.File
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject

/** A bookmark the reader added: its name and page (0-based). */
data class UserBookmark(val name: String, val page: Int)

/**
 * The reader's own bookmarks, per document (keyed by where it was opened from), kept on the
 * device as the reference keeps them, not in the PDF. Reads come from memory; writes go to a
 * small JSON file, on [disk], which runs them one after another in the order given.
 */
class UserBookmarks(file: File, private val disk: Executor = Executor { it.run() }) {
    private val lock = Any()
    private val store = SafeFile(file)
    private val byDoc = mutableStateMapOf<String, List<UserBookmark>>()

    init {
        val o = store.read(::JSONObject)
        // one malformed document entry is skipped; the other documents' bookmarks still load (#125)
        for (key in o?.keys()?.asSequence().orEmpty()) {
            val a = o?.optJSONArray(key) ?: continue
            byDoc[key] = (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { b ->
                    val page = b.optInt("page")
                    UserBookmark(b.optString("name").ifEmpty { text(R.string.files_bookmark_page, page + 1) }, page)
                }
            }
        }
    }

    fun list(key: String): List<UserBookmark> = byDoc[key].orEmpty().sortedBy { it.page }

    fun has(key: String, page: Int) = byDoc[key].orEmpty().any { it.page == page }

    /** Add a bookmark on [page] named "Page N", or remove the one there; returns the bookmark and whether it was added. */
    fun toggle(key: String, page: Int): Pair<UserBookmark, Boolean> = synchronized(lock) {
        val list = byDoc[key].orEmpty()
        val existing = list.firstOrNull { it.page == page }
        if (existing != null) {
            byDoc[key] = list - existing
            save()
            existing to false
        } else {
            val b = UserBookmark(text(R.string.files_bookmark_page, page + 1), page)
            byDoc[key] = list + b
            save()
            b to true
        }
    }

    fun rename(key: String, b: UserBookmark, name: String) = synchronized(lock) {
        byDoc[key] = byDoc[key].orEmpty().map { if (it == b) it.copy(name = name) else it }
        save()
    }

    fun remove(key: String, b: UserBookmark) = remove(key, setOf(b))

    fun remove(key: String, gone: Set<UserBookmark>) = synchronized(lock) {
        byDoc[key] = byDoc[key].orEmpty() - gone
        save()
    }

    /** The file was renamed: its bookmarks go with it (as the reference moves them). */
    fun move(from: String, to: String) = synchronized(lock) {
        if (from == to) return@synchronized
        val list = byDoc.remove(from) ?: return@synchronized
        byDoc[to] = list
        save()
    }

    fun clear(key: String) = synchronized(lock) {
        byDoc.remove(key)
        save()
    }

    private fun save() {
        val o = JSONObject()
        for ((k, list) in byDoc) {
            if (list.isEmpty()) continue
            o.put(k, JSONArray().apply { list.forEach { put(JSONObject().put("name", it.name).put("page", it.page)) } })
        }
        val text = o.toString()
        disk.execute { runCatching { store.write(text) }.onFailure { Diag.failure(DiagArea.App, "bookmarks_write", it) } }
    }
}
