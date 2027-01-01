package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.DocumentFiles
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.review
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StudyController internal constructor(private val vm: AppViewModel) {
    private val app: Application get() = vm.getApplication()

    // ---- Flashcards ---------------------------------------------------------------------------

    val flashcards = io.github.artcraftandroid.pdfcraft.engine.Flashcards(File(app.filesDir, "flashcards.json"))
    private val fsrs = io.github.artcraftandroid.pdfcraft.engine.Fsrs()

    /** A card being written (from a selection, or by hand in a deck). */
    var cardDraft by mutableStateOf<CardDraft?>(null)

    /** The review session showing: its deck (a document URI, or null for every deck). */
    var reviewing by mutableStateOf<ReviewSession?>(null)

    /** Cards due now per deck, for Home and the viewer. */
    var dueCounts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    fun refreshDue() {
        vm.viewModelScope.launch { dueCounts = withContext(Dispatchers.IO) { flashcards.dueCounts(System.currentTimeMillis()) } }
    }

    /**
     * Selection > Make card: the selected text on the front, linked to its page. With [cloze] the
     * front is the selection's line with the selected words as the blank to fill in.
     */
    fun makeCardFromSelection(doc: OpenDocument, cloze: Boolean) {
        val uri = doc.source?.toString() ?: run { vm.tell(text(R.string.cards_need_saved_file)); return }
        val eng = vm.engine ?: return
        vm.viewModelScope.launch {
            val sel = doc.selection.selection ?: return@launch
            val page = sel.range.page.toInt()
            val picked = doc.selection.text()?.trim()?.replace(Regex("\\s+"), " ") ?: return@launch
            var front = picked
            if (cloze) {
                // the rest of the lines the selection starts and ends on, spaces next to it included
                val (before, after) = withContext(eng.interactive) {
                    runCatching {
                        val marked = eng.session.textOf(doc.id, sel.range)
                        val upTo = eng.session.textOf(doc.id, sel.range.copy(start = 0u))
                        val from = eng.session.textOf(doc.id, sel.range.copy(end = eng.session.glyphCount(doc.id, sel.range.page)))
                        upTo.removeSuffix(marked).substringAfterLast('\n') to from.removePrefix(marked).substringBefore('\n')
                    }.getOrDefault("" to "")
                }
                val letters = io.github.artcraftandroid.pdfcraft.engine.ArabicForms::toLetters
                front = io.github.artcraftandroid.pdfcraft.engine.Flashcards.clozeOf(letters(before), picked, letters(after))
            }
            doc.selection.clear()
            Diag.event(DiagArea.Study, "card_from_selection", "doc" to doc.diagNumber, "cloze" to cloze, "chars" to picked.length)
            suggestStudy(doc, "card")
            cardDraft = CardDraft(uri, doc.info.name, page, front, "", null)
        }
    }

    fun newCard(deck: String, deckName: String) { cardDraft = CardDraft(deck, deckName, -1, "", "", null) }

    fun editCard(card: io.github.artcraftandroid.pdfcraft.engine.Flashcard) { cardDraft = CardDraft(card.deck, card.deckName, card.page, card.front, card.back, card.id) }

    fun saveCard(d: CardDraft) {
        cardDraft = null
        if (d.front.isBlank()) return
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val old = d.id?.let { id -> flashcards.all().firstOrNull { it.id == id } }
                flashcards.put(
                    old?.copy(front = d.front.trim(), back = d.back.trim())
                        ?: io.github.artcraftandroid.pdfcraft.engine.Flashcard(
                            id = java.util.UUID.randomUUID().toString(), deck = d.deck, deckName = d.deckName,
                            front = d.front.trim(), back = d.back.trim(), page = d.page, created = System.currentTimeMillis(),
                        ),
                )
            }
            refreshDue()
            vm.document?.takeIf { it.pageObjects == null && it.source?.toString() == d.deck }?.let { vm.settings.notePages(it) }
            if (d.id == null) vm.tell(text(R.string.cards_saved))
            reviewing?.let { reload(it) }
        }
    }

    /** One change of pages after another, in the order they were made. */
    private val cardPages = Dispatchers.IO.limitedParallelism(1)

    /** Whether [doc] has flashcards that lead back to its pages. */
    internal suspend fun hasCardPages(doc: OpenDocument): Boolean =
        doc.source?.toString()?.let { deck -> withContext(Dispatchers.IO) { runCatching { flashcards.hasPages(deck) }.getOrDefault(false) } } ?: false

    /** The pages of [doc] changed from [before] to [after]: its flashcards go with their pages. */
    internal fun followPages(doc: OpenDocument, before: List<UInt>, after: List<UInt>) {
        val deck = doc.source?.toString() ?: return
        if (before == after) return
        vm.viewModelScope.launch {
            withContext(cardPages) {
                runCatching { doc.lostCards = flashcards.follow(deck, before, after, doc.lostCards) }.onFailure { Diag.failure(DiagArea.Study, "cards_follow", it) }
            }
            reviewing?.let { reload(it) }
        }
    }

    fun deleteCard(id: String) {
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { flashcards.delete(id) }
            refreshDue()
            reviewing?.let { reload(it) }
        }
    }

    /** Review the cards due in [deck] (every deck when null). */
    fun startReview(deck: String?, deckName: String) {
        val r = ReviewSession(deck, deckName)
        reviewing = r
        reload(r)
    }

    private fun reload(r: ReviewSession) {
        vm.viewModelScope.launch {
            val (due, all) = withContext(Dispatchers.IO) {
                flashcards.due(System.currentTimeMillis(), r.deck) to (if (r.deck != null) flashcards.deck(r.deck) else flashcards.all())
            }
            if (reviewing !== r) return@launch
            val queue = io.github.artcraftandroid.pdfcraft.engine.Flashcards.requeue(r.queue.toList(), all, due, r.rated)
            r.queue.clear()
            r.queue.addAll(queue)
            r.all = all
        }
    }

    /** The next due dates [card] would get for each rating (for the buttons). */
    fun previewIntervals(card: io.github.artcraftandroid.pdfcraft.engine.Flashcard): Map<io.github.artcraftandroid.pdfcraft.engine.Rating, Long> {
        val now = System.currentTimeMillis()
        return io.github.artcraftandroid.pdfcraft.engine.Rating.entries.associateWith { fsrs.review(card, it, now).due - now }
    }

    fun rate(r: ReviewSession, card: io.github.artcraftandroid.pdfcraft.engine.Flashcard, rating: io.github.artcraftandroid.pdfcraft.engine.Rating) {
        val now = System.currentTimeMillis()
        val next = fsrs.review(card, rating, now)
        Diag.event(
            DiagArea.Study, "card_review", "rating" to rating, "new" to card.isNew, "cloze" to card.isCloze,
            "reps" to next.reps, "lapses" to next.lapses, "interval_days" to (next.due - now) / 86_400_000.0,
            "stability" to next.memory?.stability, "difficulty" to next.memory?.difficulty, "left" to r.queue.size - 1,
        )
        r.queue.remove(card)
        // forgotten cards come back at the end of this session
        if (rating == io.github.artcraftandroid.pdfcraft.engine.Rating.Again) r.queue.add(next)
        r.reviewed++
        r.rated += card.id
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { flashcards.put(next) }
            refreshDue()
        }
    }

    /** Open a card's source page. */
    fun openCardSource(card: io.github.artcraftandroid.pdfcraft.engine.Flashcard) {
        reviewing = null
        if (vm.document?.source?.toString() == card.deck) { if (card.page >= 0) vm.document?.viewer?.goToPage(card.page); return }
        pendingSearch = if (card.page >= 0) PendingSearch(card.deck, card.page, "") else null
        vm.open(Uri.parse(card.deck))
    }

    /** Export a deck (or every card) as Anki-importable TSV to Downloads. */
    fun exportCards(deck: String?, deckName: String) = vm.job(text(R.string.cards_busy_export)) { _ ->
        val cards = withContext(Dispatchers.IO) { if (deck != null) flashcards.deck(deck) else flashcards.all() }
        if (cards.isEmpty()) { vm.tell(text(R.string.cards_none)); return@job }
        val out = vm.tempFile("txt")
        withContext(Dispatchers.IO) { out.writeText(io.github.artcraftandroid.pdfcraft.engine.Flashcards.toAnkiTsv(cards)) }
        Diag.event(DiagArea.Study, "cards_export", "cards" to cards.size, "one_deck" to (deck != null), "bytes" to out.length())
        vm.deliver(out, DocumentFiles.safeName(text(R.string.cards_file_name, deckName.removeSuffix(".pdf"))).removeSuffix(".pdf") + ".txt", "text/plain")
    }

    /** Import cards from a CSV/TSV/TXT file into [deck]. */
    fun importCards(deck: String, deckName: String) {
        cardImportDeck = deck to deckName
        cardImportRequests.trySend(Unit)
    }

    private var cardImportDeck: Pair<String, String>? = null
    val cardImportRequests = Channel<Unit>(Channel.CONFLATED)

    fun onCardFilePicked(uri: Uri?) {
        val (deck, name) = cardImportDeck ?: return
        cardImportDeck = null
        uri ?: return
        vm.viewModelScope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    val text = app.contentResolver.openInputStream(uri)?.use { s ->
                        // at most 8 MiB; InputStream.readNBytes needs API 33 and the app supports API 29 (#507)
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(64 * 1024)
                        var left = 8 * 1024 * 1024
                        while (left > 0) {
                            val r = s.read(buf, 0, minOf(buf.size, left))
                            if (r < 0) break
                            out.write(buf, 0, r)
                            left -= r
                        }
                        io.github.artcraftandroid.pdfcraft.engine.Flashcards.decode(out.toByteArray())
                    } ?: return@runCatching 0
                    val now = System.currentTimeMillis()
                    val cards = io.github.artcraftandroid.pdfcraft.engine.Flashcards.parseDelimited(text).take(10_000).map { (f, b) ->
                        io.github.artcraftandroid.pdfcraft.engine.Flashcard(java.util.UUID.randomUUID().toString(), deck, name, f, b, created = now)
                    }
                    flashcards.putAll(cards)
                    cards.size
                }.getOrDefault(-1)
            }
            Diag.event(DiagArea.Study, "cards_import", "cards" to n.coerceAtLeast(0), "ok" to (n >= 0))
            if (n < 0) vm.fail(text(R.string.msg_that_file_unreadable)) else vm.tell(text(R.string.cards_imported, n))
            refreshDue()
            reviewing?.let { reload(it) }
        }
    }

    // ---- Library ------------------------------------------------------------------------------

    val library = io.github.artcraftandroid.pdfcraft.engine.Library(File(app.filesDir, "library.json"))
    val libraryIndex = io.github.artcraftandroid.pdfcraft.engine.LibraryIndex(File(app.filesDir, "library-index"))

    var libraryData by mutableStateOf(io.github.artcraftandroid.pdfcraft.engine.LibraryData())
        private set

    /** Library items whose file can no longer be read (permission revoked, file gone). */
    var libraryUnavailable by mutableStateOf<Set<String>>(emptySet())
        private set

    /** What each item's picture is drawn from (#1407), worked out with the list off the main thread. */
    internal var libraryThumbs by mutableStateOf<Map<String, String?>>(emptyMap())
        private set

    /** Items with unresolved comments (from the index), for the smart collection. */
    var libraryUnresolved by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The collection Add files puts new files into. */
    var libraryAddTo: String? = null

    /** Searching inside library documents is on (it builds an index in the background). */
    var libraryIndexing by mutableStateOf(vm.settings.appPrefs.getBoolean("libraryIndex", false))
        private set

    /** The document being indexed now, if any. */
    var indexingName by mutableStateOf<String?>(null)
        private set

    private var indexJob: kotlinx.coroutines.Job? = null

    fun refreshLibrary() {
        vm.viewModelScope.launch {
            val (data, gone, unresolved) = withContext(Dispatchers.IO) {
                val d = library.load()
                val granted = runCatching { app.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet() }.getOrDefault(emptySet())
                val gone = d.items.filter { i ->
                    val u = Uri.parse(i.uri)
                    when (u.scheme) {
                        "file" -> !File(u.path ?: "").canRead()
                        "content" -> i.uri !in granted && vm.files.size(u) == null
                        else -> true
                    }
                }.map { it.uri }.toSet()
                val unresolved = d.items.filter { (libraryIndex.get(it.uri)?.unresolvedComments ?: 0) > 0 }.map { it.uri }.toSet()
                Triple(d, gone, unresolved)
            }
            libraryData = data
            libraryUnavailable = gone
            libraryUnresolved = unresolved
            // after the list itself, which need not wait for its pictures
            libraryThumbs = withContext(Dispatchers.IO) { data.items.filter { it.uri !in gone }.associate { it.uri to vm.home.thumbPathFor(it.uri) } }
        }
    }

    private fun libraryEdit(f: (io.github.artcraftandroid.pdfcraft.engine.Library) -> Unit) {
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { f(library) }
            refreshLibrary()
        }
    }

    fun addCollection(name: String, parent: String?) = libraryEdit { it.addCollection(name, parent) }
    fun renameCollection(id: String, name: String) = libraryEdit { it.renameCollection(id, name) }
    fun deleteCollection(id: String) = libraryEdit { it.deleteCollection(id) }
    fun setItemCollections(uri: String, ids: Set<String>) = libraryEdit { it.setItem(uri) { i -> i.copy(collections = ids) } }
    fun setItemTags(uri: String, tags: Set<String>) = libraryEdit { l -> l.setItem(uri) { i -> i.copy(tags = tags.map(io.github.artcraftandroid.pdfcraft.engine.Library::cleanTag).filter { it.isNotEmpty() }.toSet()) } }
    fun setItemColor(uri: String, color: Int?) = libraryEdit { it.setItem(uri) { i -> i.copy(color = color) } }

    /** Put every one of [uris] in collection [id], or take them all out of it (#1271). */
    fun setInCollection(uris: Collection<String>, id: String, inIt: Boolean) = libraryEdit { l ->
        l.update { d -> d.copy(items = d.items.map { if (it.uri in uris) it.copy(collections = if (inIt) it.collections + id else it.collections - id) else it }) }
    }

    fun removeFromLibrary(uri: String) = removeFromLibrary(listOf(uri))

    fun removeFromLibrary(uris: Collection<String>) = libraryEdit { l ->
        l.update { d -> d.copy(items = d.items.filter { it.uri !in uris }) }
        uris.forEach(libraryIndex::remove)
    }

    /** Add a file that is already open or in Recent (its grant is kept) to the library. */
    fun addToLibrary(uri: String, name: String, collection: String? = null) = libraryEdit { l ->
        runCatching { vm.files.keepAccess(Uri.parse(uri)) }
        l.addItem(uri, name, System.currentTimeMillis(), collection)
    }

    /** Library > Add files: pick PDFs; they stay where they are (only lasting read access is taken). */
    fun pickLibraryFiles(collection: String?) {
        libraryAddTo = collection
        vm.pickFiles(FilePickKind.Library)
    }

    internal fun onLibraryPicked(uris: List<Uri>) {
        val to = libraryAddTo
        libraryAddTo = null
        libraryEdit { l ->
            for (u in uris) {
                runCatching { vm.files.keepAccess(u) }
                l.addItem(u.toString(), runCatching { vm.files.displayNameRaw(u) }.getOrNull() ?: u.lastPathSegment.orEmpty(), System.currentTimeMillis(), to)
            }
        }
        indexLibrary()
    }

    fun updateLibraryIndexing(on: Boolean) {
        libraryIndexing = on
        vm.settings.appPrefs.edit().putBoolean("libraryIndex", on).apply()
        if (on) { vm.home.scanLocal(); indexLibrary() } else indexJob?.cancel()
    }

    /** Settings: delete the search index (the library itself stays). */
    fun wipeLibraryIndex() {
        indexJob?.cancel()
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { libraryIndex.wipe() }
            refreshLibrary()
            vm.tell(text(R.string.library_index_wiped))
        }
    }

    /** Whether the battery allows indexing now: charging, or at least 20 %. */
    private fun batteryAllowsIndexing(): Boolean {
        val bm = app.getSystemService(android.os.BatteryManager::class.java) ?: return true
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return bm.isCharging || level !in 0 until 20
    }

    /** Every PDF the index covers (#1230): this device's, Recent's and the library's. */
    private suspend fun targets(): List<IndexTarget> {
        val items = withContext(Dispatchers.IO) { library.load().items }
        return indexTargets(items, vm.home.allFiles())
    }

    /** Asked to index again while indexing: the files may have changed since that pass listed them. */
    private var indexAgain = false

    /**
     * Index the PDFs that changed since they were indexed: their text, outline and comments, one
     * document at a time on the engine's queue, only while no document is open (so reading is
     * never slowed) and the battery allows it. Each document is read from a private copy that is
     * deleted afterwards. One that can't be read is not tried again until it changes.
     */
    fun indexLibrary() {
        if (!libraryIndexing || vm.document != null) return
        if (indexJob?.isActive == true) { indexAgain = true; return }
        val eng = vm.engine ?: return
        indexJob = vm.viewModelScope.launch {
            do {
                indexAgain = false
                val done = indexPass(eng)
            } while (done && indexAgain)
        }
    }

    /** One pass over [targets]; true when it reached the end. */
    private suspend fun indexPass(eng: io.github.artcraftandroid.pdfcraft.engine.Engine): Boolean {
        val started = System.nanoTime()
        var indexed = 0; var unchanged = 0; var tooLarge = 0; var unreadable = 0
        var stopped = "done"
        try {
            val items = targets()
            var room = MAX_INDEX_TOTAL_BYTES - withContext(Dispatchers.IO) { libraryIndex.sizeBytes() }
            for (item in items) {
                if (vm.document != null || vm.opening) { stopped = "document_open"; break }
                if (!batteryAllowsIndexing()) { stopped = "battery"; break }
                val uri = Uri.parse(item.uri)
                val signature = withContext(Dispatchers.IO) {
                    val size = runCatching { vm.files.size(uri) }.getOrNull() ?: return@withContext null
                    "$size:${runCatching { vm.files.lastModified(uri) }.getOrNull() ?: 0}"
                } ?: continue
                if (withContext(Dispatchers.IO) { libraryIndex.has(item.uri, signature) }) { unchanged++; continue }
                if (room <= 0) { stopped = "full"; break }
                indexingName = item.name
                val copy = File(app.cacheDir, "index-${System.nanoTime()}.pdf")
                var big = false
                try {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            app.contentResolver.openInputStream(uri)?.use { input ->
                                copy.outputStream().use { out ->
                                    val buf = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        total += n
                                        // very large files are left out of the index
                                        if (total > MAX_INDEX_BYTES) { big = true; return@runCatching false }
                                        out.write(buf, 0, n)
                                    }
                                }
                                true
                            } ?: false
                        }.getOrDefault(false)
                    }
                    if (!ok) {
                        // a file that couldn't be copied may be readable next time; its size won't change
                        if (big) { tooLarge++; withContext(Dispatchers.IO) { libraryIndex.skip(item.uri, signature) } } else unreadable++
                        continue
                    }
                    if (vm.document != null) continue
                    val docStart = System.nanoTime()
                    val id = runCatching { eng.tool("doc_open", mapOf("path" to copy.absolutePath)).optLong("doc") }.getOrNull()
                    if (id == null) { unreadable++; withContext(Dispatchers.IO) { libraryIndex.skip(item.uri, signature) }; continue }
                    try {
                        val text = runCatching { eng.tool("text_extract", mapOf("doc" to id)) }.getOrNull()
                        val pages = text?.optJSONArray("pages")?.let { a -> (0 until a.length()).map { a.optJSONObject(it)?.optString("text").orEmpty() } } ?: emptyList()
                        val outline = runCatching { eng.tool("bookmark_list", mapOf("doc" to id)) }.getOrNull()?.let(::flattenOutline) ?: emptyList()
                        val comments = runCatching { eng.tool("comment_list", mapOf("doc" to id)) }.getOrNull()?.let(::flattenComments) ?: emptyList()
                        withContext(Dispatchers.IO) {
                            room -= libraryIndex.put(io.github.artcraftandroid.pdfcraft.engine.IndexedDoc(item.uri, item.name, signature, pages, outline, comments))
                        }
                        indexed++
                        Diag.event(
                            DiagArea.Study, "library_index_doc", "ms" to (System.nanoTime() - docStart) / 1_000_000,
                            "bytes" to copy.length(), "pages" to pages.size, "chars" to pages.sumOf { it.length },
                            "bookmarks" to outline.size, "comments" to comments.size,
                        )
                    } finally {
                        runCatching { eng.tool("doc_close", mapOf("doc" to id, "discard_changes" to true)) }
                    }
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { copy.delete() }
                }
            }
            // before the phone's files are listed, a file that isn't among them may still be there
            if (vm.home.localListed) { val keep = targets().map { it.uri }.toSet(); withContext(Dispatchers.IO) { libraryIndex.retain(keep) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped = "cancelled"
            throw e
        } finally {
            Diag.event(
                DiagArea.Study, "library_index", "ms" to (System.nanoTime() - started) / 1_000_000, "stopped" to stopped,
                "indexed" to indexed, "unchanged" to unchanged, "too_large" to tooLarge, "unreadable" to unreadable,
            )
            indexingName = null
            refreshLibrary()
        }
        return stopped == "done"
    }

    private fun flattenOutline(o: org.json.JSONObject): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        fun walk(a: org.json.JSONArray?) {
            a ?: return
            for (i in 0 until a.length()) {
                val b = a.optJSONObject(i) ?: continue
                val title = b.optString("title")
                if (title.isNotEmpty()) out += (b.optInt("page", 1) - 1).coerceAtLeast(0) to title
                walk(b.optJSONArray("children"))
            }
        }
        walk(o.optJSONArray("bookmarks"))
        return out
    }

    private fun flattenComments(o: org.json.JSONObject): List<Triple<Int, String, Boolean>> {
        val out = ArrayList<Triple<Int, String, Boolean>>()
        val arr = o.optJSONArray("comments") ?: return out
        val done = setOf("Accepted", "Completed", "Cancelled", "Rejected")
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val page = (c.optInt("page", 1) - 1).coerceAtLeast(0)
            val unresolved = c.isNull("status") || c.optString("status") !in done
            c.optString("contents").takeIf { !c.isNull("contents") && it.isNotBlank() }?.let { out += Triple(page, it, unresolved) }
            val replies = c.optJSONArray("replies") ?: continue
            for (k in 0 until replies.length()) {
                val r = replies.optJSONObject(k) ?: continue
                r.optString("contents").takeIf { !r.isNull("contents") && it.isNotBlank() }?.let { out += Triple(page, it, false) }
            }
        }
        return out
    }

    /** Library search results for the query, off the main thread. */
    suspend fun searchLibrary(query: String, uris: Collection<String>?): List<io.github.artcraftandroid.pdfcraft.engine.SearchHit> = withContext(Dispatchers.IO) {
        val q = io.github.artcraftandroid.pdfcraft.engine.SearchFold.query(query)
        val data = library.load()
        val scope = uris?.toSet()
        // names of every library file (indexed or not), then the index
        val names = if (q.length < 2) emptyList() else data.items.filter { scope == null || it.uri in scope }.mapNotNull { item ->
            io.github.artcraftandroid.pdfcraft.engine.SearchFold.of(item.name).find(q)?.let { m ->
                io.github.artcraftandroid.pdfcraft.engine.SearchHit(item.uri, item.name, -1, io.github.artcraftandroid.pdfcraft.engine.HitKind.Name, item.name, m.start, m.end - m.start)
            }
        }
        val started = System.nanoTime()
        val inside = if (libraryIndexing) libraryIndex.search(query, scope ?: data.items.map { it.uri }) else emptyList()
        (names + inside.filter { it.kind != io.github.artcraftandroid.pdfcraft.engine.HitKind.Name }).also { hits ->
            Diag.event(
                DiagArea.Study, "library_search", "ms" to (System.nanoTime() - started) / 1_000_000, "query_chars" to q.length,
                "files" to (scope?.size ?: data.items.size), "indexing" to libraryIndexing, "hits" to hits.size, "name_hits" to names.size,
            )
        }
    }

    /**
     * Search's results inside documents (#1230), off the main thread: the recognized text and the
     * titles of saved scans, then every indexed PDF, the newest file first, a few hits in each.
     */
    suspend fun searchInside(query: String): List<io.github.artcraftandroid.pdfcraft.engine.SearchHit> {
        val q = io.github.artcraftandroid.pdfcraft.engine.SearchFold.query(query)
        if (q.length < 2) return emptyList()
        val files = if (libraryIndexing) targets() else emptyList()
        return withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            val scans = runCatching { io.github.artcraftandroid.pdfcraft.scanner.ScanArchive.texts(app) }.getOrDefault(emptyList())
            val inScans = scanHits(scans, q)
            val job = coroutineContext[kotlinx.coroutines.Job]
            // the files whose name has the words are listed above these
            val inFiles = libraryIndex.search(query, files.map { it.uri }, perDoc = INSIDE_PER_FILE + 1) { job?.isActive != false }
                .filter { it.kind != io.github.artcraftandroid.pdfcraft.engine.HitKind.Name }
                .groupBy { it.uri }.values.flatMap { it.take(INSIDE_PER_FILE) }
            if (job?.isActive != false) Diag.event(
                DiagArea.Study, "inside_search", "ms" to (System.nanoTime() - started) / 1_000_000, "query_chars" to q.length,
                "files" to files.size, "indexing" to libraryIndexing, "hits" to inFiles.size, "scan_pages" to scans.size,
                "scan_pages_read" to scans.count { it.text.isNotBlank() }, "scan_hits" to inScans.size,
            )
            inScans + inFiles
        }
    }

    /** After opening, go to this page and search this text (a library search hit). */
    internal var pendingSearch: PendingSearch? = null

    /** The place to show in the file at [uri], once: a file opened after that one failed to open keeps its own. */
    internal fun takePendingSearch(uri: String?): PendingSearch? {
        val p = pendingSearch ?: return null
        pendingSearch = null
        return p.takeIf { it.uri == uri }
    }

    /** The file at [from] is already in a tab under [to] (#1320): the place to show goes along. */
    internal fun pendingFileIs(from: Uri, to: Uri) {
        pendingSearch = pendingSearch?.fileIs(from.toString(), to.toString())
    }

    fun openHit(hit: io.github.artcraftandroid.pdfcraft.engine.SearchHit, query: String) {
        scanIdOf(hit.uri)?.let { return vm.openScan(it, hit.page.takeIf { p -> p >= 0 }) }
        val words = if (hit.kind == io.github.artcraftandroid.pdfcraft.engine.HitKind.Text) query.trim() else ""
        pendingSearch = if (hit.page >= 0) PendingSearch(hit.uri, hit.page, words) else null
        vm.open(Uri.parse(hit.uri))
    }

    // ---- Study sessions -------------------------------------------------------------------------

    val studyStats = io.github.artcraftandroid.pdfcraft.engine.StudyStats(File(app.filesDir, "study.json"))
    private val studyClock = io.github.artcraftandroid.pdfcraft.engine.StudyClock()
    internal var studyDoc: OpenDocument? = null
    private var studyPendingMs = 0L
    private var studyPendingNotes = 0
    private val studyPendingPages = HashSet<Int>()
    private var studyLastFlush = 0L

    /** Home's card (#560): the documents listed under the chosen chip, and the Study week's minutes. */
    var studyRecent by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.engine.DocStudy>>(emptyList())
        private set
    var studyWeek by mutableStateOf<List<Long>>(emptyList())
        private set

    /** Whether any document has enough counted time to be listed under All (the card shows then). */
    var studyAnyRows by mutableStateOf(false)
        private set

    /** The card's category chips after All, and the chosen one (null: All); remembered. */
    var studyChips by mutableStateOf<List<String>>(emptyList())
        private set
    var studyChip by mutableStateOf<String?>(null)
        private set

    /** Each listed document's category, for the card's rows. */
    var studyCategories by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** This week's reading time per category id ("" for none), for Settings (#560). */
    var studyWeekByCategory by mutableStateOf<Map<String, Long>>(emptyMap())
        private set

    /** A document a study tool was used on, offered once for Study (#560), if any. */
    var studySuggestion by mutableStateOf<StudySuggestion?>(null)
        private set

    /** Each document's path in shared storage (#560), "" when it can't be told; looked up off the main thread. */
    private val docPaths = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * The path of the file at [uri] (#560), the same whichever route reached it: a file's own
     * path, or the one its address or provider names. "" when it can't be told. Does I/O.
     */
    internal fun docPathOf(uri: String): String = docPaths.getOrPut(uri) {
        runCatching {
            val u = Uri.parse(uri)
            when (u.scheme) {
                "file" -> u.path?.let { File(it).canonicalPath }
                "content" -> io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.candidates(app, u, query = true).firstOrNull()
                    ?.let { runCatching { File(it).canonicalPath }.getOrDefault(it) }
                else -> null
            }
        }.getOrNull().orEmpty()
    }

    private fun categoryIn(data: io.github.artcraftandroid.pdfcraft.engine.LibraryData, uri: String, path: String?): String? = data.categoryOf(uri, path)

    /** The category of the document at [uri], as last loaded. */
    fun categoryOf(uri: String): String? = categoryIn(libraryData, uri, docPaths[uri])

    /** The category of the document at [uri], its path looked up first (off the main thread). */
    suspend fun findCategory(uri: String): String? {
        val path = withContext(Dispatchers.IO) { docPathOf(uri) }
        return categoryIn(libraryData, uri, path)
    }

    fun refreshStudy(): kotlinx.coroutines.Job =
        vm.viewModelScope.launch {
            val remembered = vm.settings.appPrefs.getString("studyChip", null)
            val due = dueCounts.values.sum() > 0
            val r = withContext(Dispatchers.IO) {
                val merged = runCatching { studyStats.mergeSameFiles(::docPathOf) }.getOrDefault(0)
                if (merged > 0) Diag.event(DiagArea.Study, "study_merge", "records" to merged)
                val data = library.load()
                val all = studyStats.all()
                val cat = { d: io.github.artcraftandroid.pdfcraft.engine.DocStudy -> categoryIn(data, d.uri, d.path) }
                val chips = io.github.artcraftandroid.pdfcraft.engine.StudyCard.chips(all, cat, data.categories, due)
                val chip = io.github.artcraftandroid.pdfcraft.engine.StudyCard.chosen(remembered, chips)
                val rows = io.github.artcraftandroid.pdfcraft.engine.StudyCard.rows(all, cat, chip)
                val week = studyStats.week(java.time.LocalDate.now(), io.github.artcraftandroid.pdfcraft.engine.StudyCard.studyUris(all, cat))
                val today = java.time.LocalDate.now()
                val weekDays = (0L..6L).map { today.minusDays(it).toEpochDay() }.toSet()
                StudyCardState(
                    data, chips, chip, rows, week, io.github.artcraftandroid.pdfcraft.engine.StudyCard.rows(all, cat, null, 1).isNotEmpty(),
                    rows.mapNotNull { d -> cat(d)?.let { d.uri to it } }.toMap(), io.github.artcraftandroid.pdfcraft.engine.StudyCard.weekByCategory(all, cat, weekDays),
                )
            }
            libraryData = r.data
            studyChips = r.chips
            studyChip = r.chip
            studyRecent = r.rows
            studyWeek = r.week
            studyAnyRows = r.any
            studyCategories = r.categories
            studyWeekByCategory = r.byCategory
            studySuggestion = loadSuggestion()?.takeIf { s -> categoryIn(r.data, s.uri, docPaths[s.uri]) == null }
        }

    private class StudyCardState(
        val data: io.github.artcraftandroid.pdfcraft.engine.LibraryData, val chips: List<String>, val chip: String?,
        val rows: List<io.github.artcraftandroid.pdfcraft.engine.DocStudy>, val week: List<Long>, val any: Boolean, val categories: Map<String, String>,
        val byCategory: Map<String, Long>,
    )

    /** The person chose a chip on Home's card (null: All); remembered. */
    fun chooseStudyChip(chip: String?) {
        vm.settings.appPrefs.edit().apply { if (chip == null) remove("studyChip") else putString("studyChip", chip) }.apply()
        studyChip = chip
        vm.viewModelScope.launch {
            refreshStudy().join()
            Diag.event(
                DiagArea.Study, "study_card", "chip" to (chip?.let { io.github.artcraftandroid.pdfcraft.engine.DocCategory.diagWord(it) } ?: "all"),
                "rows" to studyRecent.size, "no_category" to studyRecent.count { it.uri !in studyCategories },
            )
        }
    }

    /**
     * Give the file at [uri] (named [name]) the category [category], or none (#560); [from] says
     * where it was set, for the log. A file not in the library yet is added to it.
     */
    fun setCategory(uri: String, name: String, category: String?, from: String) {
        val doc = vm.tabs.tabs.firstNotNullOfOrNull { t -> t.doc?.takeIf { it.source?.toString() == uri } } ?: vm.document?.takeIf { it.source?.toString() == uri }
        vm.viewModelScope.launch {
            val before = withContext(Dispatchers.IO) {
                val path = docPathOf(uri)
                val old = library.load().categoryOf(uri, path)
                if (category != null) runCatching { vm.files.keepAccess(Uri.parse(uri)) }
                library.setCategory(uri, name, path, category, System.currentTimeMillis())
                old
            }
            Diag.event(
                DiagArea.Study, "category_set", "doc" to (doc?.diagNumber ?: 0),
                "from" to io.github.artcraftandroid.pdfcraft.engine.DocCategory.diagWord(before),
                "to" to io.github.artcraftandroid.pdfcraft.engine.DocCategory.diagWord(category), "where" to from,
            )
            if (category != null && studySuggestion?.uri == uri) answerSuggestion(if (category == io.github.artcraftandroid.pdfcraft.engine.DocCategory.STUDY) "accepted" else "dismissed", set = false)
            refreshLibrary()
            refreshStudy()
        }
    }

    fun addCategory(name: String) = categoryEdit { it.addCategory(name) }
    fun renameCategory(id: String, name: String) = categoryEdit { it.renameCategory(id, name) }
    fun deleteCategory(id: String) = categoryEdit { it.deleteCategory(id) }
    fun moveCategory(id: String, by: Int) = categoryEdit { it.moveCategory(id, by) }

    private fun categoryEdit(f: (io.github.artcraftandroid.pdfcraft.engine.Library) -> Unit) {
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { f(library) }
            refreshLibrary()
            refreshStudy()
        }
    }

    /**
     * A study tool ([reason]: tape, quiz, card, lecture, focus) was used on [doc]: if it has no
     * category, offer "Add to Study?" once (#560), as a quiet line on Home's card. Never for a PDF
     * the scanner saved, and never twice for one document.
     */
    internal fun suggestStudy(doc: OpenDocument, reason: String) {
        val uri = doc.source?.toString() ?: return
        val prefs = vm.settings.appPrefs
        val offered = prefs.getStringSet("studySuggested", emptySet()).orEmpty()
        if (uri in offered || uri in prefs.getStringSet("scanMade", emptySet()).orEmpty()) return
        val name = doc.info.name
        val number = doc.diagNumber
        vm.viewModelScope.launch {
            val has = withContext(Dispatchers.IO) { library.load().categoryOf(uri, docPathOf(uri)) != null }
            if (has) return@launch
            // an earlier offer not answered is left, and noted as ignored
            studySuggestion?.let { old -> Diag.event(DiagArea.Study, "category_suggested", "doc" to old.docNumber, "reason" to old.reason, "outcome" to "ignored") }
            prefs.edit().putStringSet("studySuggested", (offered + uri).toList().takeLast(200).toSet())
                .putString("studySuggest", org.json.JSONObject().put("uri", uri).put("name", name).put("reason", reason).put("doc", number).toString()).apply()
            studySuggestion = StudySuggestion(uri, name, reason, number)
        }
    }

    /** The person answered the offer on the card: [outcome] accepted (it goes into Study) or dismissed. */
    fun answerSuggestion(outcome: String, set: Boolean = true) {
        val s = studySuggestion ?: return
        studySuggestion = null
        vm.settings.appPrefs.edit().remove("studySuggest").apply()
        Diag.event(DiagArea.Study, "category_suggested", "doc" to s.docNumber, "reason" to s.reason, "outcome" to outcome)
        if (set && outcome == "accepted") setCategory(s.uri, s.name, io.github.artcraftandroid.pdfcraft.engine.DocCategory.STUDY, "suggestion")
    }

    private fun loadSuggestion(): StudySuggestion? = runCatching {
        val o = org.json.JSONObject(vm.settings.appPrefs.getString("studySuggest", null) ?: return null)
        StudySuggestion(o.getString("uri"), o.optString("name"), o.optString("reason"), o.optInt("doc"))
    }.getOrNull()

    /** A PDF the scanner saved starts with no category and is never offered for Study (#560). */
    internal fun markScanMade(uri: String) {
        val prefs = vm.settings.appPrefs
        val made = prefs.getStringSet("scanMade", emptySet()).orEmpty()
        prefs.edit().putStringSet("scanMade", (made + uri).toList().takeLast(200).toSet()).apply()
    }

    /**
     * The reader touched the screen: count the time since their last touch (at most two minutes,
     * so a phone left open stops counting) toward the open document, and note the page.
     */
    fun studyActivity() {
        val doc = vm.document ?: return
        if (doc.info.preparing) return
        val now = android.os.SystemClock.uptimeMillis()
        if (studyDoc !== doc) { flushStudy(); studyClock.pause(now); studyDoc = doc }
        studyPendingMs += studyClock.activity(now)
        studyPendingPages += doc.viewer.currentPage
        if (now - studyLastFlush > 30_000) flushStudy()
    }

    /** An annotation was added to the open document (counted in its study record). */
    internal fun studyNote(doc: OpenDocument) { if (studyDoc === doc) studyPendingNotes++ }

    /** The viewer left the front (or the document closed): stop the clock and save what was counted. */
    fun pauseStudy() {
        studyPendingMs += studyClock.pause(android.os.SystemClock.uptimeMillis())
        flushStudy()
    }

    /** The reading time being written, one write after another. */
    private var studyWrite: kotlinx.coroutines.Job? = null

    /** Wait until the reading time counted so far is on the disk. */
    internal suspend fun studySaved() { studyWrite?.join() }

    private fun flushStudy() {
        val doc = studyDoc ?: return
        val uri = doc.source?.toString() ?: return
        studyLastFlush = android.os.SystemClock.uptimeMillis()
        if (studyPendingMs == 0L && studyPendingPages.isEmpty() && studyPendingNotes == 0) return
        val ms = studyPendingMs
        val pages = studyPendingPages.toSet()
        val notes = studyPendingNotes
        studyPendingMs = 0
        studyPendingNotes = 0
        studyPendingPages.clear()
        val name = doc.info.name
        val count = doc.pageCount
        val last = doc.viewer.currentPage
        val number = doc.diagNumber
        val data = libraryData
        val before = studyWrite
        studyWrite = vm.viewModelScope.launch(Dispatchers.IO) {
            before?.join()
            // one record per file, whichever route opened it (#560)
            val path = docPathOf(uri)
            Diag.event(
                DiagArea.Study, "study_time", "doc" to number, "active_ms" to ms, "pages_seen" to pages.size, "notes" to notes, "page_count" to count,
                "category" to io.github.artcraftandroid.pdfcraft.engine.DocCategory.diagWord(data.categoryOf(uri, path)),
            )
            runCatching { studyStats.record(uri, name, count, pages, last, ms, System.currentTimeMillis(), notes, path) }
                .onFailure { Diag.failure(DiagArea.Study, "study_time_save", it) }
        }
    }

    /** Settings: forget every study statistic. */
    fun clearStudyStats() {
        studyPendingMs = 0
        studyPendingPages.clear()
        studyPendingNotes = 0
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { studyStats.clear() }
            refreshStudy()
            vm.tell(text(R.string.study_stats_cleared))
        }
    }

    /** The focus timer (Pomodoro), wall-clock based so it outlives rotation and the process. */
    var focusTimer by mutableStateOf(io.github.artcraftandroid.pdfcraft.FocusTimerAlarm.load(app))
        internal set

    /** Asks the activity for permission to show the timer's notification (Android 13+). */
    val notificationRequests = Channel<Unit>(Channel.CONFLATED)

    fun updateFocusTimer(t: io.github.artcraftandroid.pdfcraft.engine.FocusTimer) {
        val app = app
        if (t.running && !focusTimer.active && android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !vm.settings.appPrefs.getBoolean("focusNotificationAsked", false)
        ) {
            vm.settings.appPrefs.edit().putBoolean("focusNotificationAsked", true).apply()
            notificationRequests.trySend(Unit)
        }
        Diag.event(
            DiagArea.Study, "focus_timer", "running" to t.running, "paused" to (t.pausedLeft >= 0), "on_break" to t.onBreak,
            "work_min" to t.workMs / 60_000, "break_min" to t.breakMs / 60_000,
        )
        // the focus timer started while a document is open: a study tool used on it (#560)
        if (t.running && !focusTimer.active) vm.document?.let { suggestStudy(it, "focus") }
        focusTimer = t
        io.github.artcraftandroid.pdfcraft.FocusTimerAlarm.apply(app, t)
    }

    /** Called every second while the timer shows: move to the next phase when one ends. */
    fun tickFocusTimer() {
        val now = System.currentTimeMillis()
        val next = focusTimer.tick(now)
        if (next != focusTimer) {
            // how late the phase change was noticed (a stalled tick would show here)
            Diag.event(DiagArea.Study, "focus_phase", "on_break" to next.onBreak, "late_ms" to (now - focusTimer.endsAt).coerceAtLeast(0))
            focusTimer = next
            io.github.artcraftandroid.pdfcraft.FocusTimerAlarm.apply(app, next, now, alert = true)
            vm.tell(text(if (next.onBreak) R.string.focus_break_started else R.string.focus_work_started))
        }
    }

    // ---- Study digest -------------------------------------------------------------------------

    /**
     * Export [doc]'s highlights, notes and drawings as a review sheet: Markdown (with ink drawings
     * as PNGs beside it in a ZIP), CSV, or the engine's PDF comment summary. Runs off the main
     * thread on the engine's queue; the file goes to Downloads.
     */
    fun exportNotes(doc: OpenDocument, format: DigestFormat, grouping: io.github.artcraftandroid.pdfcraft.engine.DigestGrouping, filter: io.github.artcraftandroid.pdfcraft.engine.DigestFilter) =
        vm.job(text(R.string.digest_busy)) { eng ->
            val SD = io.github.artcraftandroid.pdfcraft.engine.StudyDigest
            val base = doc.title.ifBlank { "Document" }
            val started = System.nanoTime()
            if (format == DigestFormat.Pdf) {
                val out = vm.tempFile("pdf")
                eng.tool("comments_summarize", mapOf("doc" to doc.id, "sort" to "page", "out" to out.absolutePath))
                Diag.event(DiagArea.Study, "digest_export", "doc" to doc.diagNumber, "format" to format, "ms" to (System.nanoTime() - started) / 1_000_000, "bytes" to out.length())
                vm.deliver(out, DocumentFiles.safeName(text(R.string.digest_file_name, base)))
                return@job
            }
            val entries = SD.filter(SD.parse(eng.tool("comment_list", mapOf("doc" to doc.id))), filter)
            if (entries.isEmpty()) { vm.tell(text(R.string.digest_nothing)); return@job }
            // the text each highlight marks: its note when the highlight was made from a selection here, else the text under it
            for (e in entries) {
                if (!e.isMarkup) continue
                val under = runCatching {
                    eng.tool("text_extract", mapOf("doc" to doc.id, "pages" to listOf(e.page), "rect" to e.rect.toList()))
                        .optJSONArray("pages")?.optJSONObject(0)?.optString("text")?.trim()
                }.getOrNull()?.takeIf { it.isNotEmpty() }
                e.marked = under ?: e.note
            }
            Diag.event(
                DiagArea.Study, "digest_entries", "doc" to doc.diagNumber, "format" to format, "grouping" to grouping,
                "entries" to entries.size, "highlights" to entries.count { it.isMarkup }, "drawings" to entries.count { it.isInk },
                "highlight_text_ms" to (System.nanoTime() - started) / 1_000_000,
            )
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            val labels = io.github.artcraftandroid.pdfcraft.engine.DigestLabels(
                page = text(R.string.digest_page), noColor = text(R.string.digest_no_color),
                status = text(R.string.digest_status), drawing = text(R.string.digest_drawing),
                colorNames = mapOf(
                    "yellow" to text(R.string.digest_yellow), "green" to text(R.string.digest_green), "blue" to text(R.string.digest_blue),
                    "pink" to text(R.string.digest_pink), "red" to text(R.string.digest_red), "orange" to text(R.string.digest_orange),
                    "purple" to text(R.string.digest_purple), "black" to text(R.string.digest_black), "grey" to text(R.string.digest_grey),
                ),
            )
            val fileLink = doc.info.name.ifBlank { "$base.pdf" }
            when (format) {
                DigestFormat.Csv -> {
                    val out = vm.tempFile("csv")
                    withContext(Dispatchers.IO) { out.writeText("\uFEFF" + SD.csv(entries)) }
                    vm.deliver(out, DocumentFiles.safeName(text(R.string.digest_file_name, base)).removeSuffix(".pdf") + ".csv", "text/csv")
                }
                DigestFormat.Markdown -> {
                    val md = SD.markdown(text(R.string.digest_heading, base, stamp), fileLink, entries, grouping, labels)
                    val out = vm.tempFile("md")
                    withContext(Dispatchers.IO) { out.writeText(md) }
                    vm.deliver(out, DocumentFiles.safeName(text(R.string.digest_file_name, base)).removeSuffix(".pdf") + ".md", "text/markdown")
                }
                DigestFormat.MarkdownImages -> {
                    // each drawing cropped from its page at 2x, beside the notes in one ZIP
                    val images = LinkedHashMap<String, ByteArray>()
                    for ((i, e) in entries.withIndex()) {
                        if (!e.isInk) continue
                        val page = doc.info.pages.getOrNull(e.page - 1) ?: continue
                        val scale = 2f
                        val pad = 6f
                        val x0 = ((e.rect[0] - pad).coerceAtLeast(0f) * scale).toInt()
                        val y0 = ((e.rect[1] - pad).coerceAtLeast(0f) * scale).toInt()
                        val x1 = ((e.rect[2] + pad).coerceAtMost(page.width) * scale).toInt()
                        val y1 = ((e.rect[3] + pad).coerceAtMost(page.height) * scale).toInt()
                        if (x1 <= x0 || y1 <= y0 || (x1 - x0).toLong() * (y1 - y0) > 16_000_000L) continue
                        val png = runCatching {
                            val bmp = withContext(eng.thumbnails) {
                                eng.session.renderPage(doc.id, (e.page - 1).toUInt(), scale, io.github.artcraftandroid.pdfcraft.core.TileRect(x0.toUInt(), y0.toUInt(), (x1 - x0).toUInt(), (y1 - y0).toUInt())).toBitmap()
                            }
                            java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
                        }.getOrNull() ?: continue
                        val name = "images/page-${e.page}-${i + 1}.png"
                        images[name] = png
                        e.image = name
                    }
                    val md = SD.markdown(text(R.string.digest_heading, base, stamp), fileLink, entries, grouping, labels)
                    val notesName = DocumentFiles.safeName(text(R.string.digest_file_name, base)).removeSuffix(".pdf")
                    val out = vm.tempFile("zip")
                    withContext(Dispatchers.IO) {
                        java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zip ->
                            zip.putNextEntry(java.util.zip.ZipEntry("$notesName.md")); zip.write(md.toByteArray()); zip.closeEntry()
                            for ((name, bytes) in images) { zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
                        }
                    }
                    Diag.event(
                        DiagArea.Study, "digest_images", "doc" to doc.diagNumber, "images" to images.size,
                        "skipped" to entries.count { it.isInk } - images.size, "bytes" to out.length(), "ms" to (System.nanoTime() - started) / 1_000_000,
                    )
                    vm.deliver(out, "$notesName.zip", "application/zip")
                }
                DigestFormat.Pdf -> Unit
            }
        }

    // ---- Notebooks ----------------------------------------------------------------------------

    /** Home's New notebook sheet is showing. */
    var newNotebookOpen by mutableStateOf(false)

    /** The pages the user saved as templates (file names), refreshed off the main thread. */
    var userTemplates by mutableStateOf<List<String>>(emptyList())
        private set

    fun refreshUserTemplates() {
        vm.viewModelScope.launch { userTemplates = withContext(Dispatchers.IO) { vm.notebookTemplates.list() } }
    }

    /** A one-page PDF of [page] in the cache, for inserting (the caller deletes it). */
    private suspend fun notebookPageFile(page: io.github.artcraftandroid.pdfcraft.engine.NotebookPage): File? = withContext(Dispatchers.IO) {
        when (page) {
            is io.github.artcraftandroid.pdfcraft.engine.NotebookPage.Builtin ->
                vm.tempFile("pdf").apply { writeBytes(io.github.artcraftandroid.pdfcraft.engine.NotebookPdf.write(page.template)) }
            is io.github.artcraftandroid.pdfcraft.engine.NotebookPage.User ->
                vm.notebookTemplates.file(page.fileName)?.let { src -> vm.tempFile("pdf").also { src.copyTo(it, overwrite = true) } }
        }
    }

    /** Make a notebook of [page] called [title] in Downloads and open it in Draw mode. */
    fun createNotebook(page: io.github.artcraftandroid.pdfcraft.engine.NotebookPage, title: String) {
        newNotebookOpen = false
        vm.viewModelScope.launch {
            vm.tools.busy = text(R.string.notebook_busy_creating)
            try {
                val out = notebookPageFile(page) ?: run { vm.tell(text(R.string.notebook_template_missing)); return@launch }
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", java.util.Locale.US).format(java.util.Date())
                val name = DocumentFiles.safeName(title.trim().ifEmpty { text(R.string.notebook_default_name, stamp) })
                val uri = withContext(Dispatchers.IO) { vm.files.saveToDownloads(out, name).also { out.delete() } }
                withContext(Dispatchers.IO) { vm.notebooks.put(uri.toString(), page) }
                Diag.event(DiagArea.Study, "notebook_create", "template" to notebookTemplateWord(page))
                vm.home.pendingTool = io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool.Draw
                vm.open(uri)
            } catch (e: Exception) {
                Diag.failure(DiagArea.Study, "notebook_create", e)
                vm.fail(e.userMessage)
            } finally {
                vm.tools.busy = null
            }
        }
    }

    /** A notebook page for the log: the built-in paper (dots, lines...), or "user" (its file name is the user's). */
    private fun notebookTemplateWord(page: io.github.artcraftandroid.pdfcraft.engine.NotebookPage?): Any = when (page) {
        is io.github.artcraftandroid.pdfcraft.engine.NotebookPage.Builtin -> page.template.paper
        is io.github.artcraftandroid.pdfcraft.engine.NotebookPage.User -> "user"
        null -> "blank"
    }

    /** What [doc]'s pages look like, if it was made as a notebook here. */
    suspend fun notebookPageOf(doc: OpenDocument): io.github.artcraftandroid.pdfcraft.engine.NotebookPage? {
        val key = doc.source?.toString() ?: return null
        return withContext(Dispatchers.IO) { vm.notebooks.get(key) }
    }

    /**
     * Insert a page of [page] so it becomes page [at] (1-based; default: after the last), then
     * show it. One undo step removes it. Without a template the page is blank, sized like its
     * neighbour.
     */
    fun insertNotebookPage(doc: OpenDocument, page: io.github.artcraftandroid.pdfcraft.engine.NotebookPage?, at: Int = doc.pageCount + 1) {
        if (!doc.writable || !doc.info.allowsAnnotation) { vm.fail(text(R.string.notebook_cannot_add_page)); return }
        vm.viewModelScope.launch {
            val chosen = page ?: notebookPageOf(doc)
            Diag.event(DiagArea.Study, "notebook_add_page", "doc" to doc.diagNumber, "template" to notebookTemplateWord(chosen), "at_end" to (at == doc.pageCount + 1))
            val show = { doc.viewer.goToPage(at - 1) }
            if (chosen == null) {
                vm.runTool(doc, "page_insert_blank", mapOf("at" to at)) { show() }
                return@launch
            }
            val file = notebookPageFile(chosen) ?: run { vm.tell(text(R.string.notebook_template_missing)); return@launch }
            vm.runTool(doc, "page_insert_file", mapOf("path" to file.absolutePath, "at" to at), onSettled = { file.delete() }) { show() }
        }
    }

    /** Save page [index] (0-based) of [doc] as a template called [title] for new notebooks and pages. */
    fun savePageAsTemplate(doc: OpenDocument, index: Int, title: String) = vm.job(text(R.string.notebook_busy_saving_template)) { eng ->
        val out = withContext(Dispatchers.IO) { vm.notebookTemplates.newFile(title) }
        try {
            eng.tool("page_extract", mapOf("doc" to doc.id, "pages" to listOf(index + 1), "out" to out.absolutePath))
        } catch (e: Exception) {
            out.delete()
            throw e
        }
        refreshUserTemplates()
        vm.tell(text(R.string.notebook_template_saved, out.nameWithoutExtension))
    }

    fun deleteUserTemplate(name: String) {
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { vm.notebookTemplates.delete(name) }
            refreshUserTemplates()
        }
    }
}

/** How many places Search shows inside one file; opening one finds the rest. */
private const val INSIDE_PER_FILE = 3

/** A page of the file at [uri] to go to once it shows, and the words to mark there, if any. */
internal data class PendingSearch(val uri: String, val page: Int, val query: String) {
    /** The same place, when the file at [from] turns out to be open at [to]. */
    fun fileIs(from: String, to: String) = if (uri == from) copy(uri = to) else this
}
