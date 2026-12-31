package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashcardsTest {
    private val fsrs = Fsrs()

    @Test
    fun fsrsFollowsItsPublishedFormulas() {
        // first ratings take the default initial stabilities
        assertEquals(0.4872, fsrs.first(Rating.Again).stability, 1e-9)
        assertEquals(3.7145, fsrs.first(Rating.Good).stability, 1e-9)
        // at 90 % retention the interval equals the stability
        assertEquals(10, fsrs.interval(10.0))
        assertEquals(0.9, fsrs.retrievability(10.0, 10.0), 1e-9)
        // initial difficulty: w4 - (G - 3) * w5, clamped
        assertEquals(5.1618, fsrs.first(Rating.Good).difficulty, 1e-9)
        assertEquals(5.1618 + 2 * 1.2298, fsrs.first(Rating.Again).difficulty, 1e-9)
    }

    @Test
    fun goodReviewsGrowIntervalsAndLapsesShrinkThem() {
        var card = Flashcard("1", "d", "D", "front", "back")
        var now = 1_700_000_000_000L
        val intervals = ArrayList<Long>()
        repeat(5) {
            card = fsrs.review(card, Rating.Good, now)
            intervals += (card.due - now) / DAY_MS
            now = card.due
        }
        assertTrue(intervals.toString(), intervals.zipWithNext().all { (a, b) -> b > a })
        val before = card.memory!!.stability
        val lapsed = fsrs.review(card, Rating.Again, now)
        assertTrue(lapsed.memory!!.stability < before)
        assertEquals(1, lapsed.lapses)
        // Again shows the card again in the same session
        assertEquals(now + 60_000, lapsed.due)
        val easy = fsrs.review(card, Rating.Easy, now).memory!!.stability
        val good = fsrs.review(card, Rating.Good, now).memory!!.stability
        val hard = fsrs.review(card, Rating.Hard, now).memory!!.stability
        assertTrue(easy > good && good > hard)
    }

    @Test
    fun clozeCardsBlankTheirAnswer() {
        val front = Flashcards.clozeOf("The ", "Krebs  cycle", " makes ATP in the mitochondria.")
        assertEquals("The {{Krebs cycle}} makes ATP in the mitochondria.", front)
        val card = Flashcard("1", "d", "D", front, "")
        assertTrue(card.isCloze)
        assertEquals("The […] makes ATP in the mitochondria.", card.clozeFront)
        assertEquals("The Krebs cycle makes ATP in the mitochondria.", card.clozeBack)
        assertEquals("{{ATP}}", Flashcards.clozeOf("", "ATP", ""))
    }

    @Test
    fun ankiTsvEscapesAndImportsRoundTrip() {
        val cards = listOf(
            Flashcard("1", "d", "Bio.pdf", "What makes ATP?\tnow", "The <b>mitochondria</b>\nmostly", page = 36),
            Flashcard("2", "d", "Bio.pdf", "The {{Krebs cycle}} runs", ""),
        )
        val tsv = Flashcards.toAnkiTsv(cards)
        val lines = tsv.trimEnd().lines()
        assertEquals("#separator:tab", lines[0])
        val row = lines[3].split('\t')
        assertEquals(3, row.size)
        assertEquals("What makes ATP? now", row[0])
        assertEquals("The &lt;b&gt;mitochondria&lt;/b&gt;<br>mostly", row[1])
        assertEquals("Bio.pdf p. 37", row[2])
        assertEquals("The […] runs", lines[4].split('\t')[0])
        assertEquals(listOf("a" to "b, c", "x" to "y"), Flashcards.parseDelimited("# comment\n\"a\",\"b, c\"\r\nx\ty\n\n"))
    }

    @Test
    fun storeCountsDueCardsPerDeck() {
        val dir = Files.createTempDirectory("cards").toFile()
        try {
            val store = Flashcards(File(dir, "cards.json"))
            store.putAll(listOf(
                Flashcard("1", "a", "A", "f", "b"),
                Flashcard("2", "a", "A", "f", "b", due = 5_000),
                Flashcard("3", "b", "B", "f", "b", due = 1_000, memory = Memory(2.0, 5.0)),
            ))
            assertEquals(mapOf("a" to 1, "b" to 1), store.dueCounts(2_000))
            assertEquals(listOf("1", "3", "2"), store.due(10_000).map { it.id })
            assertEquals(Memory(2.0, 5.0), store.all().first { it.id == "3" }.memory)
            store.delete("1")
            assertEquals(2, store.all().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theBlankIsTheWordThatWasSelected() {
        // the second "the", not the first
        assertEquals("the cat and {{the}} dog", Flashcards.clozeOf("the cat and ", "the", " dog"))
        assertEquals("عاصمة مصر هي {{القاهرة}}", Flashcards.clozeOf(" عاصمة  مصر هي ", "القاهرة", ""))
    }

    @Test
    fun anExportedDeckComesBackAsItWas() {
        val cards = listOf(
            Flashcard("1", "d", "Bio.pdf", "What is <b> & why?", "Line one\nline \"two\"", page = 3),
            Flashcard("2", "d", "Bio.pdf", "#include <stdio.h>", "عنوان"),
        )
        assertEquals(cards.map { it.front to it.back }, Flashcards.parseDelimited(Flashcards.toAnkiTsv(cards)))
    }

    @Test
    fun importReadsQuotedCellsOverSeveralLines() {
        assertEquals(
            listOf("Q1" to "first\nsecond, \"third\"", "Q2" to "b"),
            Flashcards.parseDelimited("Q1,\"first\nsecond, \"\"third\"\"\"\r\nQ2,b\n"),
        )
        assertEquals(listOf("two\nlines" to "back"), Flashcards.parseDelimited("\"two\nlines\"\tback"))
        // a quote that closes nothing doesn't swallow the cards after it
        assertEquals(listOf("\"open" to "x", "b" to "y"), Flashcards.parseDelimited("\"open,x\n\"b\",y"))
        assertEquals(listOf("5\" pipe" to "x"), Flashcards.parseDelimited("5\" pipe,x"))
        assertEquals(listOf("#hash" to "1"), Flashcards.parseDelimited("#hash,1"))
        assertEquals(listOf("a, b" to "c"), Flashcards.parseDelimited("#separator:semicolon\na, b;c"))
        assertEquals(emptyList<Pair<String, String>>(), Flashcards.parseDelimited("#html:true"))
    }

    @Test
    fun importReadsExcelsUnicodeText() {
        val text = "سؤال\tجواب"
        assertEquals(text, Flashcards.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(text, Flashcards.decode("\uFEFF$text".toByteArray()))
    }

    @Test
    fun aReviewGoesOnAfterACardIsEdited() {
        val dir = Files.createTempDirectory("cards").toFile()
        try {
            val store = Flashcards(File(dir, "cards.json"))
            store.putAll(listOf("1", "2", "3").map { Flashcard(it, "a", "A", "f$it", "b") })
            // an edited card keeps its place among the new cards
            store.put(store.all()[0].copy(front = "edited"))
            assertEquals(listOf("1", "2", "3"), store.all().map { it.id })
            // card 1 was forgotten: it is due in a minute and waits at the end of the queue
            val again = store.all()[0].copy(due = 90_000, reps = 1)
            store.put(again)
            val queue = listOf(store.all()[1], store.all()[2], again)
            store.put(store.all()[1].copy(back = "better"))
            store.delete("3")
            val next = Flashcards.requeue(queue, store.all(), store.due(30_000), rated = setOf("1"))
            assertEquals(listOf("2", "1"), next.map { it.id })
            assertEquals("better", next[0].back)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ankisOwnBlanksAndBlanksOverTwoLinesWork() {
        fun card(front: String) = Flashcard("1", "d", "D", front, "")
        assertEquals("The capital is […].", card("The capital is {{c1::Paris}}.").clozeFront)
        assertEquals("The capital is Paris.", card("The capital is {{c1::Paris}}.").clozeBack)
        assertEquals("[city] on the […]", card("{{c1::Paris::city}} on the {{c2::Seine}}").clozeFront)
        assertEquals("Paris on the Seine", card("{{c1::Paris::city}} on the {{c2::Seine}}").clozeBack)
        assertTrue(card("Steps: {{mix\nheat}} then cool").isCloze)
        assertEquals("Steps: […] then cool", card("Steps: {{mix\nheat}} then cool").clozeFront)
        // two colons in an answer of our own are the answer's
        assertEquals("std::vector grows", card("{{std::vector}} grows").clozeBack)
    }

    @Test
    fun aFillInCardKeepsItsBlankThroughAnki() {
        fun back(front: String, back: String = ""): Pair<String, String> =
            Flashcards.parseDelimited(Flashcards.toAnkiTsv(listOf(Flashcard("1", "d", "D", front, back)))).single()
        assertEquals("The {{Krebs cycle}} runs" to "", back("The {{Krebs cycle}} runs"))
        assertEquals("The {{Krebs cycle}} runs" to "in mitochondria\nmostly", back("The {{Krebs cycle}} runs", "in mitochondria\nmostly"))
        assertEquals("The capital is {{Paris}}" to "since 987", back("The capital is {{Paris}}", "since 987"))
        assertEquals("{{باريس}} على نهر {{السين}}." to "", back("{{باريس}} على نهر {{السين}}."))
        assertEquals("{{c1::Paris::city}} on the {{Seine}}" to "", back("{{c1::Paris::city}} on the {{c2::Seine}}"))
        // brackets of the text itself, and an answer that has the words after it in it
        assertEquals("As [1] says, {{a}} is b" to "", back("As [1] says, {{a}} is b"))
        assertEquals("Mix {{salt. Then}} salt." to "", back("Mix {{salt. Then}} salt."))
        assertEquals("{{ATP}}" to "", back("{{ATP}}"))
    }

    @Test
    fun anOrdinaryCardIsNotMadeAFillInCard() {
        for (card in listOf("What is [x]?" to "A letter", "[noun]" to "a word", "See [1]" to "See [1]", "Wait […]" to "", "Array a[i]" to "An item of a", "[…]" to "")) {
            assertEquals(card, Flashcards.withBlanks(card.first, card.second))
        }
    }

    @Test
    fun ankisColumnsAboutANoteAreNotItsText() {
        val file = "#separator:tab\n#html:true\n#guid column:1\n#notetype column:2\n#deck column:3\n#tags column:6\n" +
            "x1\tBasic\tBio\tWhat makes ATP?\tMitochondria\tcell\nx2\tCloze\tBio\tThe {{c1::Krebs}} cycle\tnote\t\n"
        assertEquals(listOf("What makes ATP?" to "Mitochondria", "The {{c1::Krebs}} cycle" to "note"), Flashcards.parseDelimited(file))
    }

    @Test
    fun cardsGoWithTheirPages() {
        val dir = Files.createTempDirectory("cards").toFile()
        try {
            val store = Flashcards(File(dir, "cards.json"))
            fun pages() = store.deck("a").associate { it.id to it.page }
            assertTrue(!store.hasPages("a"))
            store.putAll(listOf(
                Flashcard("1", "a", "A", "f", "b", page = 0),
                Flashcard("2", "a", "A", "f", "b", page = 2),
                Flashcard("3", "a", "A", "f", "b"),
                Flashcard("4", "b", "B", "f", "b", page = 2),
            ))
            assertTrue(store.hasPages("a") && !store.hasPages("c"))
            // a page put in front, then the last one moved to the start
            var lost = store.follow("a", listOf(1u, 2u, 3u), listOf(9u, 1u, 2u, 3u), emptyMap())
            assertEquals(mapOf("1" to 1, "2" to 3, "3" to -1), pages())
            lost = store.follow("a", listOf(9u, 1u, 2u, 3u), listOf(3u, 9u, 1u, 2u), lost)
            assertEquals(mapOf("1" to 2, "2" to 0, "3" to -1), pages())
            // deleted, another edit, and undone: the card stays and gets its page back
            lost = store.follow("a", listOf(3u, 9u, 1u, 2u), listOf(9u, 1u, 2u), lost)
            assertEquals(mapOf("1" to 1, "2" to -1, "3" to -1), pages())
            lost = store.follow("a", listOf(9u, 1u, 2u), listOf(1u, 9u, 2u), lost)
            assertEquals(mapOf("2" to 3u), lost)
            lost = store.follow("a", listOf(1u, 9u, 2u), listOf(3u, 9u, 1u, 2u), lost)
            assertEquals(mapOf("1" to 2, "2" to 0, "3" to -1), pages())
            assertTrue(lost.isEmpty())
            // a page put in the place of another keeps the card
            store.follow("a", listOf(3u, 9u, 1u, 2u), listOf(7u, 9u, 1u, 2u), lost)
            assertEquals(0, pages()["2"])
            assertEquals(2, store.deck("b").single().page)
        } finally {
            dir.deleteRecursively()
        }
    }
}
