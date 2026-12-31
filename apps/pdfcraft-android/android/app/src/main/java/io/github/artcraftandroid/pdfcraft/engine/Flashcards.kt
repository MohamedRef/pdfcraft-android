package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

/** How well a card was remembered. */
enum class Rating(val grade: Int) { Again(1), Hard(2), Good(3), Easy(4) }

/** A card's memory state: FSRS stability (days) and difficulty (1 to 10). */
data class Memory(val stability: Double, val difficulty: Double)

/**
 * The FSRS-4.5 scheduler (the open Free Spaced Repetition Scheduler; its published default
 * parameters): from a card's memory and the days since its last review, the next memory and
 * interval. Only the formulas; no data, no clock.
 */
class Fsrs(
    private val w: DoubleArray = DEFAULT_WEIGHTS,
    /** The chance of remembering a card when it comes due. */
    val retention: Double = 0.9,
    val maxIntervalDays: Long = 36_500,
) {
    init { require(w.size == 17) { "FSRS-4.5 has 17 parameters" } }

    fun retrievability(elapsedDays: Double, stability: Double): Double = (1 + FACTOR * elapsedDays / stability).pow(DECAY)

    /** Days until the chance of remembering falls to [retention]. */
    fun interval(stability: Double): Long {
        val days = stability / FACTOR * (retention.pow(1 / DECAY) - 1)
        return days.roundToLong().coerceIn(1, maxIntervalDays)
    }

    private fun initDifficulty(r: Rating) = (w[4] - (r.grade - 3) * w[5]).coerceIn(1.0, 10.0)

    fun first(r: Rating): Memory = Memory(max(w[r.grade - 1], 0.1), initDifficulty(r))

    fun next(m: Memory, elapsedDays: Double, r: Rating): Memory {
        val ret = retrievability(max(elapsedDays, 0.0), m.stability)
        val d0 = initDifficulty(Rating.Good)
        val d = (w[7] * d0 + (1 - w[7]) * (m.difficulty - w[6] * (r.grade - 3))).coerceIn(1.0, 10.0)
        val s = if (r == Rating.Again) {
            val forget = w[11] * m.difficulty.pow(-w[12]) * ((m.stability + 1).pow(w[13]) - 1) * exp(w[14] * (1 - ret))
            min(forget, m.stability)
        } else {
            val hard = if (r == Rating.Hard) w[15] else 1.0
            val easy = if (r == Rating.Easy) w[16] else 1.0
            m.stability * (1 + exp(w[8]) * (11 - m.difficulty) * m.stability.pow(-w[9]) * (exp(w[10] * (1 - ret)) - 1) * hard * easy)
        }
        return Memory(s.coerceAtLeast(0.1), d)
    }

    companion object {
        const val DECAY = -0.5
        const val FACTOR = 19.0 / 81.0
        val DEFAULT_WEIGHTS = doubleArrayOf(
            0.4872, 1.4003, 3.7145, 13.8206, 5.1618, 1.2298, 0.8975, 0.031, 1.6474,
            0.1367, 1.0461, 2.1072, 0.0793, 0.3246, 1.587, 0.2272, 2.8755,
        )
    }
}

/** A flashcard, linked back to the page it came from. */
data class Flashcard(
    val id: String,
    /** The deck: the document's URI. */
    val deck: String,
    val deckName: String,
    val front: String,
    val back: String,
    /** 0-based page it came from, -1: none. */
    val page: Int = -1,
    /** A picture for the front (a file in the app's private cards folder), if any. */
    val image: String? = null,
    val created: Long = 0,
    /** When it is next due (ms); 0: new. */
    val due: Long = 0,
    val memory: Memory? = null,
    val lastReview: Long = 0,
    val reps: Int = 0,
    val lapses: Int = 0,
) {
    val isNew: Boolean get() = memory == null

    /** A cloze card's front with each {{answer}} blanked, and its back with them shown. */
    val clozeFront: String get() = CLOZE.replace(front) { m -> "[${m.groupValues[2].ifBlank { "…" }}]" }
    val clozeBack: String get() = CLOZE.replace(front) { m -> m.groupValues[1].ifEmpty { m.groupValues[3] } }
    val isCloze: Boolean get() = CLOZE.containsMatchIn(front)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("deck", deck).put("deckName", deckName).put("front", front).put("back", back)
        .put("page", page).put("image", image ?: JSONObject.NULL).put("created", created).put("due", due)
        .put("s", memory?.stability ?: JSONObject.NULL).put("d", memory?.difficulty ?: JSONObject.NULL)
        .put("last", lastReview).put("reps", reps).put("lapses", lapses)

    companion object {
        /** {{answer}}, or as Anki writes it {{c1::answer}} and {{c1::answer::hint}}; the answer may run over lines. */
        val CLOZE = Regex("""\{\{(?:c\d+::(.+?)(?:::(.*?))?|(.+?))\}\}""", RegexOption.DOT_MATCHES_ALL)

        fun fromJson(o: JSONObject): Flashcard? {
            val id = o.optString("id").ifEmpty { return null }
            val memory = if (o.isNull("s") || o.isNull("d")) null else Memory(o.optDouble("s", 1.0).coerceAtLeast(0.1), o.optDouble("d", 5.0).coerceIn(1.0, 10.0))
            return Flashcard(
                id, o.optString("deck"), o.optString("deckName"), o.optString("front"), o.optString("back"), o.optInt("page", -1),
                o.optString("image").takeIf { !o.isNull("image") && it.isNotEmpty() }, o.optLong("created"), o.optLong("due"), memory,
                o.optLong("last"), o.optInt("reps"), o.optInt("lapses"),
            )
        }
    }
}

/** Review [card] at [now] with [rating]: its next state. Again keeps it due now, to see again in the session. */
fun Fsrs.review(card: Flashcard, rating: Rating, now: Long): Flashcard {
    val elapsed = if (card.lastReview > 0) (now - card.lastReview) / DAY_MS.toDouble() else 0.0
    val m = card.memory?.let { next(it, elapsed, rating) } ?: first(rating)
    val due = if (rating == Rating.Again) now + 60_000 else now + interval(m.stability) * DAY_MS
    return card.copy(memory = m, due = due, lastReview = now, reps = card.reps + 1, lapses = card.lapses + if (rating == Rating.Again && !card.isNew) 1 else 0)
}

const val DAY_MS = 86_400_000L

/** All flashcards, in one JSON file in the app's private files. */
class Flashcards(file: File) {
    private val lock = Any()
    private val store = SafeFile(file)

    fun all(): List<Flashcard> = synchronized(lock) { read() }

    fun deck(uri: String): List<Flashcard> = all().filter { it.deck == uri }

    /** Cards due at [now] (new cards count as due), oldest due first. */
    fun due(now: Long, deck: String? = null): List<Flashcard> = all().filter { (deck == null || it.deck == deck) && it.due <= now }.sortedBy { it.due }

    fun dueCounts(now: Long): Map<String, Int> = all().filter { it.due <= now }.groupingBy { it.deck }.eachCount()

    fun put(card: Flashcard) = putAll(listOf(card))

    /** Add [cards]; one that is there already changes in its place, so an edited card keeps its turn. */
    fun putAll(cards: List<Flashcard>) = synchronized(lock) {
        val left = cards.associateByTo(LinkedHashMap()) { it.id }
        val changed = read().map { left.remove(it.id) ?: it }
        write(changed + left.values)
    }

    /** The file at [from] was renamed to [name] and is at [to] now: its cards go with it. */
    fun moveDeck(from: String, to: String, name: String) = synchronized(lock) {
        val cards = read()
        if (cards.any { it.deck == from }) write(cards.map { if (it.deck == from) it.copy(deck = to, deckName = name) else it })
    }

    /** Whether a card of [deck] came from a page of its file. */
    fun hasPages(deck: String): Boolean = synchronized(lock) { deck in (paged ?: pagedDecks(read())) }

    /**
     * The pages of the file at [deck] changed from [before] to [after], each page by a number that
     * stays with it, as the reader's bookmarks follow them ([UserBookmarks.follow]): its cards go
     * where their pages went. A card whose page was deleted stays, without a page; it is returned by
     * its id with the page's number, with those of [lost] still waiting, so Undo gives it back.
     */
    fun follow(deck: String, before: List<UInt>, after: List<UInt>, lost: Map<String, UInt>): Map<String, UInt> = synchronized(lock) {
        if (before == after || before.isEmpty() || after.isEmpty()) return@synchronized lost
        val at = after.withIndex().associate { (i, id) -> id to i }
        val known = before.toHashSet()
        val gone = HashMap<String, UInt>()
        val cards = read()
        val moved = cards.map { c ->
            if (c.deck != deck) return@map c
            val id = (if (c.page >= 0) before.getOrNull(c.page) else lost[c.id]) ?: return@map c
            val to = at[id]
            when {
                to != null -> if (to == c.page) c else c.copy(page = to)
                // another page took its place there: the card is on the place
                c.page >= 0 && before.size == after.size && after[c.page] !in known -> c
                else -> {
                    gone[c.id] = id
                    if (c.page < 0) c else c.copy(page = -1)
                }
            }
        }
        if (moved != cards) write(moved)
        gone
    }

    fun delete(id: String) = synchronized(lock) { write(read().filter { it.id != id }) }

    fun clear() = synchronized(lock) {
        paged = null
        store.delete()
    }

    /** The decks with cards that have a page, once read: asked at every edit of a file. */
    private var paged: Set<String>? = null

    private fun pagedDecks(cards: List<Flashcard>): Set<String> =
        cards.mapNotNullTo(HashSet()) { c -> c.deck.takeIf { c.page >= 0 } }.also { paged = it }

    private fun read(): List<Flashcard> {
        val arr = store.read(::JSONArray) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Flashcard::fromJson) }
    }

    private fun write(cards: List<Flashcard>) {
        store.write(JSONArray().apply { cards.forEach { put(it.toJson()) } }.toString())
        pagedDecks(cards)
    }

    companion object {
        /**
         * The queue of a review that goes on after its cards were changed: the cards in [queue] as
         * [all] has them now, in the same order, without the deleted ones, then those of [due] that
         * are new to it. A forgotten card waits in the queue for its second look, though it is not
         * due for another minute.
         */
        fun requeue(queue: List<Flashcard>, all: List<Flashcard>, due: List<Flashcard>, rated: Set<String>): List<Flashcard> {
            val now = all.associateBy { it.id }
            val kept = queue.mapNotNull { now[it.id] }
            val there = kept.mapTo(HashSet()) { it.id }
            return kept + due.filter { it.id !in there && it.id !in rated }
        }

        /** Anki's "Notes in plain text" import: front TAB back, one card per line, HTML allowed. */
        fun toAnkiTsv(cards: List<Flashcard>, images: (Flashcard) -> String? = { null }): String {
            fun cell(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\t", " ").replace("\r", "").replace("\n", "<br>")
            val sb = StringBuilder("#separator:tab\n#html:true\n#columns:Front\tBack\tSource\n")
            for (c in cards) {
                val img = images(c)?.let { "<br><img src=\"${cell(it)}\">" } ?: ""
                val front = if (c.isCloze) cell(c.clozeFront) else cell(c.front)
                val back = if (c.isCloze) cell(c.clozeBack) + (if (c.back.isNotBlank()) "<br>" + cell(c.back) else "") else cell(c.back)
                val source = cell(c.deckName) + if (c.page >= 0) " p. ${c.page + 1}" else ""
                sb.append(front).append(img).append('\t').append(back).append('\t').append(source).append('\n')
            }
            return sb.toString()
        }

        /**
         * A fill-in card's front: the line [answer] stands in, with the text [before] and [after] it
         * there, and the answer marked as the blank ({{answer}}).
         */
        fun clozeOf(before: String, answer: String, after: String): String {
            fun flat(s: String) = s.replace(SPACES, " ")
            return (flat(before).trimStart() + "{{" + flat(answer).trim() + "}}" + flat(after).trimEnd())
        }

        private val SPACES = Regex("\\s+")

        /**
         * Cards from CSV or tab-separated text, "front,back" on each line. A quoted cell may hold
         * the separator, line breaks and doubled quotes. Anki's header lines (#separator, #html)
         * at the top are followed, so a deck exported by Anki or by this app comes back as it was:
         * a fill-in card with its blank ([withBlanks]), and without the columns that hold a note's
         * type, deck, tags or id.
         */
        fun parseDelimited(text: String): List<Pair<String, String>> {
            var at = 0
            var separator: Char? = null
            var html = false
            val about = HashSet<Int>()
            while (at < text.length && text[at] == '#') {
                val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                val name = text.substring(at + 1, end).substringBefore(':').trim().lowercase()
                val value = text.substring(at, end).substringAfter(':', "").trim('\r', ' ')
                // "#include <stdio.h>" is a card, "# a note" and "#deck:Bio" are not
                if (name.isNotEmpty() && text[at + 1] != ' ' && ':' !in text.substring(at, end)) break
                if (name == "separator") separator = SEPARATORS[value.lowercase()] ?: value.singleOrNull()
                if (name in ABOUT) value.toIntOrNull()?.let { about += it - 1 }
                if (name == "html") html = value.equals("true", ignoreCase = true)
                at = minOf(end + 1, text.length)
            }
            val out = ArrayList<Pair<String, String>>()
            while (at < text.length) {
                val (all, next) = record(text, at, separator)
                at = next
                val cells = if (about.isEmpty()) all else all.filterIndexed { i, _ -> i !in about }
                val shown = if (html) cells.map(::fromHtml) else cells.map { it.trim() }
                val front = shown.getOrNull(0).orEmpty()
                if (front.isNotEmpty()) out += withBlanks(front, shown.getOrNull(1).orEmpty())
            }
            return out
        }

        private val ABOUT = setOf("notetype column", "deck column", "tags column", "guid column")

        /** A blank as [Flashcard.clozeFront] shows it: "[…]", or its hint. */
        private val BLANK = Regex("\\[([^\\[\\]\n]+)]")

        /**
         * A card with a blank on its [front] and the same text with the answer on its [back], as
         * [toAnkiTsv] writes a fill-in card, as the fill-in card it was. Any other card, and one
         * that would not show the same, comes back as it is.
         */
        internal fun withBlanks(front: String, back: String): Pair<String, String> {
            val asIs = front to back
            if ("{{" in front) return asIs
            val blanks = BLANK.findAll(front).toList()
            if (blanks.isEmpty() || !back.startsWith(front.substring(0, blanks[0].range.first))) return asIs
            val made = StringBuilder(front.substring(0, blanks[0].range.first))
            var at = made.length
            var said = at > 0 || blanks.any { it.groupValues[1] == "…" }
            for ((i, b) in blanks.withIndex()) {
                val last = i == blanks.lastIndex
                val then = front.substring(b.range.last + 1, if (last) front.length else blanks[i + 1].range.first)
                said = said || then.isNotBlank()
                if (at >= back.length) return asIs
                // the text after the blank tells where the answer ends; after the last one the card's own back may follow on a new line
                var end = at + 1
                while (true) {
                    end = if (last && then.isEmpty()) back.indexOf('\n', end).let { if (it < 0) back.length else it } else back.indexOf(then, end)
                    if (end < 0) return asIs
                    if (!last || end + then.length == back.length || back[end + then.length] == '\n') break
                    end++
                }
                val answer = back.substring(at, end)
                val hint = b.groupValues[1]
                // brackets that the back has too are only brackets
                made.append(if (answer == b.value) answer else if (hint == "…") "{{$answer}}" else "{{c${i + 1}::$answer::$hint}}").append(then)
                at = end + then.length
            }
            val card = Flashcard("", "", "", made.toString(), "")
            if (!said || !card.isCloze || card.clozeFront != front || card.clozeBack != back.substring(0, at)) return asIs
            return card.front to back.substring(at).removePrefix("\n")
        }

        private val SEPARATORS = mapOf("tab" to '\t', "comma" to ',', "semicolon" to ';', "pipe" to '|', "colon" to ':', "space" to ' ')

        /** The cells of the record at [start] and where the next one starts. */
        private fun record(text: String, start: Int, separator: Char?): Pair<List<String>, Int> {
            val lineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            // without a header, a line with a tab is tab-separated
            var by = separator ?: if (text.substring(start, lineEnd).contains('\t')) '\t' else ','
            val cells = ArrayList<String>()
            val cell = StringBuilder()
            var i = start
            while (i < text.length) {
                val ch = text[i]
                if (ch == '"' && cell.isBlank()) {
                    val close = closingQuote(text, i)
                    val then = text.substring(maxOf(close, 0)).drop(1).trimStart(' ').firstOrNull()
                    // a quote that doesn't close a whole cell is only a quote
                    if (close > 0 && (then == null || then == by || then == '\n' || then == '\r' || (then == '\t' && separator == null && cells.isEmpty()))) {
                        cell.clear()
                        cell.append(text.substring(i + 1, close).replace("\"\"", "\""))
                        i = close + 1
                        // the first cell ran over the line that told the separator
                        if (separator == null && cells.isEmpty() && text.getOrNull(i) == '\t') by = '\t'
                        while (i < text.length && text[i] != by && text[i] != '\n') cell.append(text[i++])
                        continue
                    }
                }
                if (ch == '\n') { i++; break }
                if (ch == by) { cells += cell.toString(); cell.clear() } else cell.append(ch)
                i++
            }
            cells += cell.toString()
            return cells to i
        }

        /** The quote that closes the one at [open], or -1: the first that isn't doubled. */
        private fun closingQuote(text: String, open: Int): Int {
            var i = open + 1
            while (true) {
                i = text.indexOf('"', i)
                if (i < 0) return -1
                if (text.getOrNull(i + 1) != '"') return i
                i += 2
            }
        }

        private val BREAK = Regex("(?i)<br\\s*/?>|</(?:div|p|li)>")
        private val TAG = Regex("</?[A-Za-z][^>]*>")
        private val ENTITY = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-z]{2,4});")

        /** A cell written as HTML, as text: line breaks kept, other tags left out. */
        private fun fromHtml(cell: String): String = cell.replace(BREAK, "\n").replace(TAG, "").replace(ENTITY) { m ->
            val name = m.groupValues[1]
            when (name) {
                "lt" -> "<"; "gt" -> ">"; "amp" -> "&"; "quot" -> "\""; "nbsp" -> " "
                else -> {
                    val code = if (name.startsWith("#x", ignoreCase = true)) name.drop(2).toIntOrNull(16) else name.removePrefix("#").toIntOrNull()
                    if (name[0] == '#' && code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
                }
            }
        }.trim()

        /** The text of a picked card file: UTF-8, or UTF-16 as Excel's "Unicode text" writes it, by its first bytes. */
        fun decode(bytes: ByteArray): String = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        }
    }
}
