package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** A folder of the library: virtual, so a file can sit in several without being moved or copied. */
data class LibraryCollection(val id: String, val name: String, val parent: String? = null, val color: Int? = null)

/**
 * A kind of document (#560): Study, Work, Personal, or one the person made. One grouping with the
 * library's collections and tags: a document's category is kept on its library item, and giving a
 * document a category puts it in the library. [name] is null for a built-in category that was
 * never renamed (it is then shown in the app's language).
 */
data class DocCategory(val id: String, val name: String? = null) {
    val builtIn: Boolean get() = id in BUILT_IN

    /** The category for the diagnostics log: a built-in id, else "custom" (never a typed name). */
    val diagWord: String get() = if (builtIn) id else "custom"

    companion object {
        const val STUDY = "study"
        const val WORK = "work"
        const val PERSONAL = "personal"
        val BUILT_IN = listOf(STUDY, WORK, PERSONAL)
        val DEFAULTS = BUILT_IN.map { DocCategory(it) }

        /** [id] for the diagnostics log: "none", a built-in id or "custom". */
        fun diagWord(id: String?): String = when (id) { null -> "none"; in BUILT_IN -> id; else -> "custom" }
    }
}

/** A file the user added to the library, where it is (its URI), and how it is organised. */
data class LibraryItem(
    val uri: String,
    val name: String,
    val collections: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    /** A colour label, `0xRRGGBB`. */
    val color: Int? = null,
    val added: Long = 0,
    /** Its [DocCategory] id, or none (#560). */
    val category: String? = null,
    /**
     * The file's path in shared storage when it can be told (#560): the same file reached by
     * another route (the file picker, On device, another app) has another URI but this path.
     */
    val path: String? = null,
)

/** The library's state, as one JSON file. */
data class LibraryData(
    val collections: List<LibraryCollection> = emptyList(),
    val items: List<LibraryItem> = emptyList(),
    /** The categories, in the person's order (#560). */
    val categories: List<DocCategory> = DocCategory.DEFAULTS,
) {
    fun item(uri: String) = items.firstOrNull { it.uri == uri }

    /** [Library.moveItem]'s change, kept pure for tests. */
    fun movedItem(from: String, to: String, oldName: String, name: String): LibraryData {
        if (from == to && oldName == name) return this
        return copy(items = items.map { i ->
            if (i.uri != from) i
            else i.copy(uri = to, name = name, path = i.path?.let { renamedPath(it, oldName, name) })
        })
    }
    fun category(id: String?) = id?.let { i -> categories.firstOrNull { it.id == i } }

    /** The library item of the file at [uri], or of the same file reached by another route ([path]). */
    fun itemFor(uri: String, path: String?): LibraryItem? =
        item(uri) ?: path?.takeIf { it.isNotEmpty() }?.let { p -> items.firstOrNull { it.path == p } }

    /** The category of the file at [uri] (or the same file at [path]), if it has one. */
    fun categoryOf(uri: String, path: String?): String? =
        items.firstOrNull { it.uri == uri && it.category != null }?.category
            ?: path?.takeIf { it.isNotEmpty() }?.let { p -> items.firstOrNull { it.path == p && it.category != null }?.category }
    fun collection(id: String) = collections.firstOrNull { it.id == id }
    fun children(parent: String?) = collections.filter { it.parent == parent }.sortedBy { it.name.lowercase() }
    fun allTags(): List<String> = items.flatMap { it.tags }.distinct().sortedBy { it.lowercase() }

    /** The items in [id] or in any collection under it. */
    fun itemsIn(id: String): List<LibraryItem> {
        val ids = HashSet<String>()
        fun walk(c: String) { if (ids.add(c)) collections.filter { it.parent == c }.forEach { walk(it.id) } }
        walk(id)
        return items.filter { it.collections.any(ids::contains) }
    }

    /** The collection's names from the top, for a breadcrumb. */
    fun path(id: String): List<LibraryCollection> {
        val out = ArrayList<LibraryCollection>()
        var c = collection(id)
        val seen = HashSet<String>()
        while (c != null && seen.add(c.id)) { out.add(0, c); c = c.parent?.let(::collection) }
        return out
    }

    fun toJson(): JSONObject = JSONObject()
        .put("collections", JSONArray().apply {
            collections.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("parent", it.parent ?: JSONObject.NULL).put("color", it.color ?: JSONObject.NULL)) }
        })
        .put("items", JSONArray().apply {
            items.forEach {
                put(JSONObject().put("uri", it.uri).put("name", it.name).put("collections", JSONArray(it.collections.sorted()))
                    .put("tags", JSONArray(it.tags.sorted())).put("color", it.color ?: JSONObject.NULL).put("added", it.added)
                    .apply { it.category?.let { c -> put("category", c) }; it.path?.let { p -> put("path", p) } })
            }
        })
        .put("categories", JSONArray().apply { categories.forEach { put(JSONObject().put("id", it.id).put("name", it.name ?: JSONObject.NULL)) } })

    companion object {
        fun fromJson(o: JSONObject): LibraryData {
            val cols = o.optJSONArray("collections")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    LibraryCollection(c.optString("id").ifEmpty { return@mapNotNull null }, c.optString("name"), c.optString("parent").takeIf { !c.isNull("parent") && it.isNotEmpty() }, if (c.isNull("color")) null else c.optInt("color"))
                }
            } ?: emptyList()
            val ids = cols.map { it.id }.toSet()
            // a library from before #560 starts with the built-in categories
            val cats = o.optJSONArray("categories")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    DocCategory(c.optString("id").ifEmpty { return@mapNotNull null }, c.optString("name").takeIf { !c.isNull("name") && it.isNotEmpty() })
                }.distinctBy { it.id }
            } ?: DocCategory.DEFAULTS
            val catIds = cats.map { it.id }.toSet()
            val items = o.optJSONArray("items")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    fun set(k: String) = c.optJSONArray(k)?.let { s -> (0 until s.length()).map { s.optString(it) }.filter { it.isNotEmpty() }.toSet() } ?: emptySet()
                    LibraryItem(
                        c.optString("uri").ifEmpty { return@mapNotNull null }, c.optString("name"), set("collections").filter(ids::contains).toSet(), set("tags"),
                        if (c.isNull("color")) null else c.optInt("color"), c.optLong("added"),
                        c.optString("category").takeIf { it in catIds }, c.optString("path").ifEmpty { null },
                    )
                }
            } ?: emptyList()
            // a parent that no longer exists makes the collection top-level
            return LibraryData(cols.map { if (it.parent != null && it.parent !in ids) it.copy(parent = null) else it }, items, cats)
        }
    }
}

/** The library, kept in a JSON file in the app's private files. Small synchronous I/O: callers stay off the main thread. */
class Library(file: File) {
    private val lock = Any()
    private val store = SafeFile(file)

    fun load(): LibraryData = synchronized(lock) { read() }

    fun update(f: (LibraryData) -> LibraryData): LibraryData = synchronized(lock) { f(read()).also(::write) }

    fun addCollection(name: String, parent: String?, id: String = newId()): LibraryData = update { d ->
        d.copy(collections = d.collections + LibraryCollection(id, name.trim().take(80).ifEmpty { "Collection" }, parent?.takeIf { d.collection(it) != null }))
    }

    fun renameCollection(id: String, name: String) = update { d -> d.copy(collections = d.collections.map { if (it.id == id) it.copy(name = name.trim().take(80).ifEmpty { it.name }) else it }) }

    /** Remove [id] and the collections under it; files stay where they are (only their membership goes). */
    fun deleteCollection(id: String) = update { d ->
        val gone = HashSet<String>()
        fun walk(c: String) { if (gone.add(c)) d.collections.filter { it.parent == c }.forEach { walk(it.id) } }
        walk(id)
        d.copy(collections = d.collections.filter { it.id !in gone }, items = d.items.map { it.copy(collections = it.collections - gone) })
    }

    fun addItem(uri: String, name: String, now: Long, collection: String? = null) = update { d ->
        val old = d.item(uri)
        val item = (old ?: LibraryItem(uri, name, added = now)).let { if (collection != null && d.collection(collection) != null) it.copy(collections = it.collections + collection) else it }
        d.copy(items = d.items.filter { it.uri != uri } + item)
    }

    fun setItem(uri: String, f: (LibraryItem) -> LibraryItem) = update { d -> d.copy(items = d.items.map { if (it.uri == uri) f(it) else it }) }

    fun removeItem(uri: String) = update { d -> d.copy(items = d.items.filter { it.uri != uri }) }

    /**
     * The file at [from] was renamed to [name] and is at [to] now (#912): its collections, tags,
     * colour and category go with it, and a known path ends in the new name.
     */
    fun moveItem(from: String, to: String, oldName: String, name: String) = update { d -> d.movedItem(from, to, oldName, name) }

    /**
     * Give the file at [uri] (named [name], at [path] when known) the category [category], or
     * none (#560). Every library item of that file, by URI or path, gets it; a file not in the
     * library yet is added, so it needs no adding by hand first.
     */
    fun setCategory(uri: String, name: String, path: String?, category: String?, now: Long) = update { d ->
        val cat = category?.takeIf { d.category(it) != null }
        val p = path?.takeIf { it.isNotEmpty() }
        fun same(i: LibraryItem) = i.uri == uri || (p != null && i.path == p)
        if (d.items.any(::same)) {
            d.copy(items = d.items.map { if (same(it)) it.copy(category = cat, path = it.path ?: p) else it })
        } else if (cat != null) {
            d.copy(items = d.items + LibraryItem(uri, name, added = now, category = cat, path = p))
        } else d
    }

    /** A new category named [name], last in the list. */
    fun addCategory(name: String, id: String = newId()) = update { d ->
        val n = cleanCategory(name).ifEmpty { return@update d }
        d.copy(categories = d.categories + DocCategory(id, n))
    }

    fun renameCategory(id: String, name: String) = update { d ->
        val n = cleanCategory(name).ifEmpty { return@update d }
        d.copy(categories = d.categories.map { if (it.id == id) it.copy(name = n) else it })
    }

    /** Remove category [id]; its documents stay (in the library, with their reading time) without a category. */
    fun deleteCategory(id: String) = update { d ->
        d.copy(categories = d.categories.filter { it.id != id }, items = d.items.map { if (it.category == id) it.copy(category = null) else it })
    }

    /** Move category [id] [by] places (negative: up). */
    fun moveCategory(id: String, by: Int) = update { d ->
        val from = d.categories.indexOfFirst { it.id == id }
        if (from < 0) return@update d
        val to = (from + by).coerceIn(0, d.categories.lastIndex)
        d.copy(categories = d.categories.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun read(): LibraryData = store.read { LibraryData.fromJson(JSONObject(it)) } ?: LibraryData()

    private fun write(d: LibraryData) = store.write(d.toJson().toString())

    companion object {
        fun newId(): String = java.util.UUID.randomUUID().toString().take(12)
        fun cleanTag(t: String): String = t.trim().removePrefix("#").replace(Regex("\\s+"), " ").take(40)
        fun cleanCategory(t: String): String = t.trim().replace(Regex("\\s+"), " ").take(40)
    }
}

/** Where a search hit is. */
enum class HitKind { Text, Comment, Outline, Name }

data class SearchHit(val uri: String, val name: String, val page: Int, val kind: HitKind, val snippet: String, val start: Int, val length: Int)

/** One document's searchable text: its pages, outline titles and comments. */
data class IndexedDoc(
    val uri: String,
    val name: String,
    /** What the file was when indexed (size and modified time), to know when to index again. */
    val signature: String,
    val pages: List<String>,
    val outline: List<Pair<Int, String>> = emptyList(),
    /** (page, text, unresolved) of each comment and reply. */
    val comments: List<Triple<Int, String, Boolean>> = emptyList(),
) {
    val unresolvedComments: Int get() = comments.count { it.third }

    fun toJson(): JSONObject = JSONObject().put("uri", uri).put("name", name).put("sig", signature)
        .put("pages", JSONArray(pages))
        .put("outline", JSONArray().apply { outline.forEach { (p, t) -> put(JSONArray().put(p).put(t)) } })
        .put("comments", JSONArray().apply { comments.forEach { (p, t, u) -> put(JSONArray().put(p).put(t).put(u)) } })

    companion object {
        fun fromJson(o: JSONObject): IndexedDoc? {
            val uri = o.optString("uri").ifEmpty { return null }
            val pages = o.optJSONArray("pages")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val outline = o.optJSONArray("outline")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it)?.let { e -> e.optInt(0) to e.optString(1) } } } ?: emptyList()
            val comments = o.optJSONArray("comments")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONArray(it)?.let { e -> Triple(e.optInt(0), e.optString(1), e.optBoolean(2)) } } } ?: emptyList()
            return IndexedDoc(uri, o.optString("name"), o.optString("sig"), pages, outline, comments)
        }
    }
}

/**
 * The full-text index of the person's PDFs (the library's, Recent's and this device's, #1230): two
 * files per document in a private folder. The JSON one holds its text as written; the key one its
 * signature and folded text ([SearchFold]), all a search reads of a document without the words.
 * Bounded by [maxChars] per document so a huge PDF cannot fill the phone.
 */
class LibraryIndex(private val dir: File, private val maxChars: Int = 4_000_000) {
    private fun fileFor(uri: String) = File(dir, sha(uri) + ".json")
    private fun keyFor(uri: String) = File(dir, sha(uri) + ".key")

    /** Whether the file with this [signature] needs no more reading: it is indexed, or was [skip]ped. */
    fun has(uri: String, signature: String): Boolean {
        val key = keyFor(uri)
        if (runCatching { key.bufferedReader().use { it.readLine() } }.getOrNull() == head(signature)) return true
        // indexed before there were key files, or with other folding rules: only the key is missing
        val doc = get(uri)?.takeIf { it.signature == signature } ?: return false
        return runCatching { write(key, keyText(doc)) }.isSuccess
    }

    fun get(uri: String): IndexedDoc? = runCatching { IndexedDoc.fromJson(JSONObject(fileFor(uri).readText())) }.getOrNull()

    /** Index [doc]; returns how many bytes that took. */
    fun put(doc: IndexedDoc): Long {
        dir.mkdirs()
        var left = maxChars
        val pages = doc.pages.map { p -> val t = p.take(left.coerceAtLeast(0)); left -= t.length; t }
        val kept = doc.copy(pages = pages)
        write(fileFor(doc.uri), kept.toJson().toString())
        write(keyFor(doc.uri), keyText(kept))
        return fileFor(doc.uri).length() + keyFor(doc.uri).length()
    }

    /** Remember that the file with this [signature] can't be indexed (locked, damaged, too large), so it isn't tried again until it changes. */
    fun skip(uri: String, signature: String) {
        dir.mkdirs()
        fileFor(uri).delete()
        write(keyFor(uri), head(signature))
    }

    private fun write(f: File, text: String) {
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    private fun head(signature: String) = "$KEY_VERSION $signature"

    private fun keyText(doc: IndexedDoc): String = buildString {
        append(head(doc.signature))
        for (t in listOf(doc.name) + doc.outline.map { it.second } + doc.comments.map { it.second } + doc.pages) append('\n').append(SearchFold.of(t).text)
    }

    fun remove(uri: String) { fileFor(uri).delete(); keyFor(uri).delete() }

    /** Remove every index file but those of [keep]. */
    fun retain(keep: Set<String>) {
        val names = keep.map { sha(it) }.toSet()
        dir.listFiles()?.forEach { if (it.name.substringBefore('.') !in names) it.delete() }
    }

    fun wipe() { dir.deleteRecursively() }

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0

    /**
     * Hits for [query] in the documents of [uris], in that order (all indexed ones when null), at
     * most [perDoc] in each and [limit] in all. It ends early once [active] says no.
     */
    fun search(query: String, uris: Collection<String>?, limit: Int = 200, perDoc: Int = limit, active: () -> Boolean = { true }): List<SearchHit> {
        val q = SearchFold.query(query)
        if (q.length < 2) return emptyList()
        val files = uris?.map(::fileFor) ?: dir.listFiles { f -> f.extension == "json" }?.toList().orEmpty()
        val hits = ArrayList<SearchHit>()
        val words = KeyWords(q)
        for (f in files) {
            if (hits.size >= limit || !active()) break
            // most documents don't have the words: their key says so without reading the rest
            if (runCatching { words.missingFrom(File(dir, f.nameWithoutExtension + ".key")) }.getOrDefault(false)) continue
            val doc = runCatching { IndexedDoc.fromJson(JSONObject(f.readText())) }.getOrNull() ?: continue
            hits += searchDoc(doc, q, minOf(perDoc, limit - hits.size))
        }
        return hits
    }

    /**
     * The folded query as key files hold it. A search goes through every key, so they are read a
     * piece at a time into one buffer and compared as bytes: making text of each took most of the
     * time and as much memory as the longest document. In UTF-8 equal bytes are equal letters.
     */
    private class KeyWords(q: String) {
        private val word = q.toByteArray()
        private val version = "$KEY_VERSION ".toByteArray()
        private val buffer = ByteArray(maxOf(64 * 1024, word.size * 2))
        /** How far the word can move on when its end is over each byte (Horspool). */
        private val skip = IntArray(256) { word.size }.also { for (i in 0 until word.size - 1) it[word[i].toInt() and 0xFF] = word.size - 1 - i }

        /** Whether [key] is a key of today's rules without the words, so its document needs no reading. */
        fun missingFrom(key: File): Boolean = key.inputStream().use { missingFrom(it) }

        private fun missingFrom(input: java.io.InputStream): Boolean {
            var held = 0
            var first = true
            var inText = false
            while (true) {
                val n = input.read(buffer, held, buffer.size - held)
                if (n < 0) return !first
                held += n
                if (first) {
                    if (held < version.size) continue
                    if (version.indices.any { buffer[it] != version[it] }) return false
                    first = false
                }
                var at = 0
                if (!inText) {
                    // the first line is the file's signature, not its text
                    while (at < held && buffer[at] != NEW_LINE) at++
                    if (at == held) { held = 0; continue }
                    inText = true
                }
                while (at + word.size <= held) {
                    var i = word.size - 1
                    while (i >= 0 && buffer[at + i] == word[i]) i--
                    if (i < 0) return false
                    at += skip[buffer[at + word.size - 1].toInt() and 0xFF]
                }
                // a match may start in what is left
                val from = minOf(at, held)
                buffer.copyInto(buffer, 0, from, held)
                held -= from
            }
        }
    }

    companion object {
        private const val NEW_LINE = '\n'.code.toByte()

        /** The first word of a key file; a new one makes every key again, for when [SearchFold] changes. */
        private const val KEY_VERSION = "1"

        fun snippet(text: String, at: Int, length: Int, room: Int = 60): Triple<String, Int, Int> {
            val from = (at - room).coerceAtLeast(0).let { s -> text.lastIndexOf(' ', s).takeIf { it in (s - 15)..s }?.plus(1) ?: s }
            val to = (at + length + room).coerceAtMost(text.length).let { e -> text.indexOf(' ', e).takeIf { it in e..(e + 15) } ?: e }
            val prefix = if (from > 0) "…" else ""
            val raw = text.substring(from, to).replace('\n', ' ')
            return Triple(prefix + raw + if (to < text.length) "…" else "", prefix.length + at - from, length)
        }

        /** Hits for folded query [q] in [doc]: its name, outline and comments, then one per page (its first match). */
        fun searchDoc(doc: IndexedDoc, q: String, limit: Int): List<SearchHit> {
            val out = ArrayList<SearchHit>()
            SearchFold.of(doc.name).find(q)?.let { out += SearchHit(doc.uri, doc.name, 0, HitKind.Name, doc.name, it.start, it.end - it.start) }
            for ((p, title) in doc.outline) {
                if (out.size >= limit) return out
                SearchFold.of(title).find(q)?.let { out += SearchHit(doc.uri, doc.name, p, HitKind.Outline, title, it.start, it.end - it.start) }
            }
            for ((p, text, _) in doc.comments) {
                if (out.size >= limit) return out
                hit(doc.uri, doc.name, p, HitKind.Comment, text, q)?.let { out += it }
            }
            for ((p, text) in doc.pages.withIndex()) {
                if (out.size >= limit) return out
                hit(doc.uri, doc.name, p, HitKind.Text, text, q)?.let { out += it }
            }
            return out
        }

        /** The first match of the folded [q] in [text], with the words around it. */
        fun hit(uri: String, name: String, page: Int, kind: HitKind, text: String, q: String): SearchHit? {
            val m = SearchFold.of(text).find(q) ?: return null
            val (s, at, length) = snippet(text, m.start, m.end - m.start)
            return SearchHit(uri, name, page, kind, s, at, length)
        }

        private fun sha(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}

/** Where a file at [path], named [oldName], is once it is called [name]; a path that ends otherwise stays. */
internal fun renamedPath(path: String, oldName: String, name: String): String =
    if (path.endsWith("/$oldName")) path.dropLast(oldName.length) + name else path
