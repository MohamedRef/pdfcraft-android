package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.minimumInteractiveComponentSize
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.ReadingBlock
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.engine.ArabicForms
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Read Aloud: the document read out by the phone's own text-to-speech voice, paragraph by
 * paragraph from [startPage] on. The paragraph being read and its current word are marked on the
 * page, which scrolls to follow them; back and forward move about 15 seconds of reading.
 */
@Stable
class ReadAloud(
    context: Context,
    private val engine: Engine,
    private val doc: OpenDocument,
    private val scope: CoroutineScope,
    startPage: Int,
    private val onEnd: () -> Unit,
    /** Where this document's reading position is kept between sessions. */
    private val key: String = "",
    /** Start inside [startPage] at this glyph (the selection's first word), not its top. */
    private val startGlyph: UInt? = null,
    /** Pick up a stopped reading: paragraph and character within [startPage]. */
    private val resumeAt: Pair<Int, Int>? = null,
    /** The voice said something just now: listening counts as time with the document. */
    private val onHeard: () -> Unit = {},
    /** There is no text from the page this was started on to the end: nothing was read, and the view stays there. */
    private val onNoText: () -> Unit = {},
) {
    var page by mutableIntStateOf(startPage)
        private set

    /** The document's title, for the reading notification. */
    val title: String get() = doc.title
    var playing by mutableStateOf(false)
        private set
    var finished by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(prefs(context).getFloat("speed", 1f))
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** The language the voice reads in. */
    var language by mutableStateOf<Locale>(Locale.getDefault())
        private set

    /** The languages the phone's voice can read, by name. */
    fun languages(): List<Locale> = runCatching { tts.availableLanguages.orEmpty().sortedBy { it.getDisplayName(Locale.getDefault()) } }.getOrDefault(emptyList())

    /** Read in [locale] from now on (remembered), going on from where the voice is. */
    fun chooseLanguage(locale: Locale) {
        language = locale
        voices.clear()
        tts.language = locale
        prefs(prefsCtx).edit().putString("lang", locale.toLanguageTag()).apply()
        speakAgain()
    }

    /** The lines of the paragraph being read and of its current word (points, flattened x0, y0, x1, y1). */
    var blockRects by mutableStateOf<List<Float>>(emptyList())
        private set
    var wordRects by mutableStateOf<List<Float>>(emptyList())
        private set

    private val prefsCtx = context.applicationContext
    private var blocks: List<ReadingBlock> = emptyList()
    private var index = 0
    /** Where in the current paragraph the voice is (characters), and where its utterance began. */
    private var offset = 0
    private var base = 0
    private var ready = false
    private var stopped = false

    /** A page with something to read was met. */
    private var foundText = false

    /** The move to another place going on, if any: moves run one after another. */
    private var moving: Job? = null

    /** Counts the utterances, so a late word of one that was replaced is not taken for the new one's. */
    private var utterances = 0

    /** Reading is playing but another app has the sound for a moment (a call, a spoken direction). */
    private var waitingForSound = false

    /** The utterances of the paragraph being spoken, by id, with where each starts in it (#1208). */
    private var spoken: Map<String, Int> = emptyMap()
    private var lastSpoken = ""

    /** The next page's paragraphs, read ahead when this page's last sentence may go on there. */
    private var ahead: Pair<Int, List<ReadingBlock>>? = null

    /** What is being said goes over the page, until the voice gets there. */
    private var crossing: SpokenPages.Joined? = null

    /** Where in the current paragraph the voice stops, when it is not the paragraph's end (it began on the page before). */
    private var stopsAt = -1

    /** The paragraphs of the pages around the reading, and what stands in their margins. */
    private val texts = LinkedHashMap<Int, PageText>()
    private var textsOf = -1L

    private class PageText(val blocks: List<ReadingBlock>, val margins: Map<Int, String>, val numbers: Map<Int, String>)

    /** The voice language for each script met so far, for the chosen language (#1208). */
    private val voices = HashMap<String?, Locale>()

    /**
     * The voice that reads text in [script] (#1208): the chosen language when it is written that
     * way, else the phone's language, else the script's usual language, whichever has a voice
     * installed; the chosen language when none does.
     */
    private fun voiceFor(script: String?): Locale = voices.getOrPut(script) {
        val phone = Locale.getDefault()
        val picked = VoiceScripts.candidates(script, language.language, phone.language).firstNotNullOfOrNull { code ->
            val locale = when (code) {
                language.language -> language
                phone.language -> phone
                else -> Locale.forLanguageTag(code)
            }
            locale.takeIf { runCatching { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false) }
        } ?: language
        if (script != null && Diag.enabled()) {
            Diag.event(DiagArea.Text, "read_aloud_voice", "script" to script, "chosen" to language.toLanguageTag(), "voice" to picked.toLanguageTag())
        }
        picked
    }

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        scope.launch {
            if (stopped) return@launch
            if (status != TextToSpeech.SUCCESS) {
                problem = text(R.string.read_aloud_no_voice)
                return@launch
            }
            ready = true
            // the language chosen before (Voice), else the phone's
            tts.language = prefs(prefsCtx).getString("lang", null)?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
            language = tts.language ?: Locale.getDefault()
            tts.setSpeechRate(speed)
            tts.setAudioAttributes(SPEECH)
            playing = hold()
            move {
                val read = spokenPage(page)
                if (read.isEmpty()) return@move nextPage()
                showPage(page, read)
                startGlyph?.let(::placeAtGlyph) ?: resumeAt?.let { (i, o) -> placeAt(i, o) }
            }
        }
    }

    /** The document's words (CJK characters count one each), once counted; 250 a page until then. */
    private var totalWords by mutableIntStateOf(0)

    /**
     * Counts the words of every page for the time estimate, as the reference does. It runs on the
     * document-wide text queue, page by page, so stopping Read Aloud stops it and the first
     * paragraph never waits behind it (#88).
     */
    private val wordCount = scope.launch {
        var words = 0
        var pages = 0
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            for (p in 0 until doc.pageCount) {
                words += withContext(engine.documentText) {
                    countWords(runCatching { engine.session.pagePlainText(doc.id, p.toUInt()) }.getOrDefault(""))
                }
                pages = p + 1
            }
            totalWords = words
        } finally {
            // #88: how long the count held the text queue, and whether Read Aloud stopped it first
            if (Diag.enabled()) {
                Diag.event(
                    DiagArea.Text, "word_count", "pages" to doc.pageCount, "counted" to pages,
                    "ms" to android.os.SystemClock.elapsedRealtime() - started, "finished" to (pages == doc.pageCount),
                )
            }
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = failed(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) = failed(utteranceId)

            // the voice couldn't say it: paused there, not "playing" in silence
            private fun failed(utteranceId: String?) {
                scope.launch { if (playing && utteranceId in spoken) voiceFailed() }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                scope.launch {
                    val from = spoken[utteranceId] ?: return@launch
                    onHeard()
                    var at = from + start
                    val over = crossing
                    if (over != null && at >= over.turn) {
                        at -= over.turn
                        turnPage(over)
                    }
                    offset = at
                    markWord(at, at + end - start)
                }
            }

            override fun onDone(utteranceId: String?) {
                scope.launch {
                    if (!playing || utteranceId != lastSpoken) return@launch
                    onHeard()
                    // a voice that doesn't say where it is has not turned the page yet
                    crossing?.let(::turnPage)
                    val rest = stopsAt
                    move {
                        if (rest in 0 until (blocks.getOrNull(index)?.text?.length ?: 0)) {
                            offset = rest
                        } else {
                            index++
                            offset = 0
                            if (index >= blocks.size) nextPage()
                        }
                    }
                }
            }
        })
    }

    /**
     * Go to another place with [step], after any move before it, and read on from there if reading
     * is still on by then: a pause or a stop pressed while a page loads holds (the voice used to
     * start again by itself).
     */
    private fun move(step: suspend () -> Unit) {
        val before = moving
        lastSpoken = ""
        crossing = null
        moving = scope.launch {
            before?.join()
            crossing = null
            stopsAt = -1
            step()
            readAhead()
            // paused, the marks still go to the new place
            if (playing && !waitingForSound) speakCurrent() else showPlace(word = true)
            keepPlace()
        }
    }

    private suspend fun loadPage(p: Int) {
        showPage(p, spokenPage(p))
    }

    private fun showPage(p: Int, read: List<ReadingBlock>) {
        blockRects = emptyList()
        wordRects = emptyList()
        page = p
        index = 0
        offset = 0
        blocks = read
        if (read.isNotEmpty()) foundText = true
        if (doc.viewer.currentPage != p) doc.viewer.goToPage(p)
    }

    /** The paragraphs of page [p] to say: without the header, footer and number that its neighbours have too. */
    private suspend fun spokenPage(p: Int): List<ReadingBlock> {
        val here = pageText(p) ?: return emptyList()
        val nearby = HashSet<String>()
        // two pages away as well: a book's left and right pages have different headers
        for (d in intArrayOf(1, -1, 2, -2)) {
            if (here.margins.all { (i, line) -> line in nearby || here.numbers[i] in nearby }) break
            pageText(p + d)?.let { nearby += it.margins.values; nearby += it.numbers.values }
        }
        return SpokenPages.body(here.blocks, here.margins, nearby, here.numbers)
    }

    private suspend fun pageText(p: Int): PageText? {
        val size = doc.info.pages.getOrNull(p) ?: return null
        if (textsOf != doc.info.generation.toLong()) {
            texts.clear()
            textsOf = doc.info.generation.toLong()
        }
        texts[p]?.let { return it }
        val made = withContext(engine.interactive) {
            val blocks = runCatching { engine.session.readingBlocks(doc.id, p.toUInt()) }.getOrDefault(emptyList()).mapNotNull(::spokenBlock)
            val layout = ReadPage(size.width, size.height, emptyList())
            val margins = HashMap<Int, String>()
            for (i in SpokenPages.edges(blocks)) {
                val r = runCatching { engine.session.textRects(doc.id, blocks[i].range) }.getOrDefault(emptyList())
                boundsOf(r)?.let { box -> layout.margin(ReadPart(box, readingText(blocks[i].text))) }?.let { margins[i] = it }
            }
            val numbers = HashMap<Int, String>()
            for ((i, line) in margins) SpokenPages.numbered(line, p)?.let { numbers[i] = it }
            PageText(blocks, margins, numbers)
        }
        while (texts.size >= 8) texts.remove(texts.keys.first())
        texts[p] = made
        return made
    }

    /** Read the next page's text when this page's last paragraph is to be said and may go on there. */
    private suspend fun readAhead() {
        val next = page + 1
        if (index != blocks.lastIndex || next >= doc.pageCount || ahead?.first == next) return
        ahead = next to spokenPage(next)
    }

    /** The voice went over the page inside a sentence: the reading is on the next page from now on. */
    private fun turnPage(over: SpokenPages.Joined) {
        val (p, read) = ahead ?: return
        crossing = null
        stopsAt = over.taken
        spoken = spoken.mapValues { it.value - over.turn }
        showPage(p, read)
        offset = over.taken
        showPlace()
        keepPlace()
    }

    /** Move to glyph [g] of the loaded page: the start of its paragraph's text from there. */
    private fun placeAtGlyph(g: UInt) {
        val i = blocks.indexOfFirst { g >= it.range.start && g < it.range.end }
        if (i >= 0) placeAt(i, blocks[i].glyphOfChar.indexOfFirst { it >= g }.coerceAtLeast(0))
    }

    /** Move to character [at] of paragraph [i] of the loaded page, where there is one. */
    private fun placeAt(i: Int, at: Int) {
        if (i !in blocks.indices) return
        index = i
        offset = at.coerceIn(0, blocks[i].text.length)
    }

    /** Move to the next page with text, or finish after the last. The view goes only where there is something to read. */
    private suspend fun nextPage() {
        for (p in page + 1 until doc.pageCount) {
            val read = spokenPage(p)
            if (read.isEmpty()) continue
            showPage(p, read)
            return
        }
        if (foundText) {
            finish()
        } else {
            // a scan: saying nothing and ending on its last page looked like a fault
            playing = false
            letGo()
            onNoText()
        }
    }

    private fun finish() {
        playing = false
        finished = true
        letGo()
        blockRects = emptyList()
        wordRects = emptyList()
    }

    /** Read on from the same place with a new voice or speed. */
    private fun speakAgain() {
        if (playing && !waitingForSound && moving?.isActive != true) speakCurrent()
    }

    /** Read from glyph [glyph] of page [p] on: a word tapped while reading. */
    fun readFrom(p: Int, glyph: UInt) {
        if (!ready || stopped) return
        tts.stop()
        finished = false
        playing = hold()
        move {
            if (p != page || blocks.isEmpty()) loadPage(p)
            placeAtGlyph(glyph)
            if (blocks.isEmpty()) nextPage()
        }
    }

    private fun speakCurrent() {
        val block = blocks.getOrNull(index) ?: return
        base = offset.coerceIn(0, block.text.length)
        showPlace()
        onHeard()
        stopsAt = -1
        // the last sentence of the page is said with its end on the next one
        val over = ahead?.takeIf { it.first == page + 1 && index == blocks.lastIndex }?.second?.firstOrNull()?.let { SpokenPages.join(block.text, it.text) }
        crossing = over
        val words = over?.text ?: block.text
        // #1208: each run of sentences in one script is read by a voice for that script; the
        // language set before each request goes with it, so the queued runs keep their voices.
        // A voice refuses a request over its longest input, so a longer run is asked for in parts
        val runs = VoiceScripts.fitting(
            words, VoiceScripts.runs(words, base).ifEmpty { listOf(VoiceScripts.Run(base, words.length, null)) },
            TextToSpeech.getMaxSpeechInputLength() - 1,
        )
        val round = ++utterances
        val ids = LinkedHashMap<String, Int>()
        for (r in runs) ids["u$round-${r.start}"] = r.start
        spoken = ids
        lastSpoken = ids.keys.last()
        for ((k, r) in runs.withIndex()) {
            tts.language = voiceFor(r.script)
            val asked = tts.speak(words.substring(r.start, r.end), if (k == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "u$round-${r.start}")
            if (asked != TextToSpeech.SUCCESS) return voiceFailed()
        }
    }

    /** Mark the paragraph the reading is on; [word]: and the word it goes on from, while the voice is quiet. */
    private fun showPlace(word: Boolean = false) {
        val block = blocks.getOrNull(index) ?: return
        val at = offset
        wordRects = emptyList()
        scope.launch {
            val rects = withContext(engine.interactive) { runCatching { engine.session.textRects(doc.id, block.range) }.getOrDefault(emptyList()) }
            if (stopped || finished || blocks.getOrNull(index) !== block) return@launch
            blockRects = rects
            follow(rects)
            if (word && !playing && at in 1 until block.text.length) {
                markWord(at, block.text.indexOf(' ', at).takeIf { it > at } ?: block.text.length)
            }
        }
    }

    private fun voiceFailed() {
        Diag.event(DiagArea.Text, "read_aloud_failed", "chars" to (blocks.getOrNull(index)?.text?.length ?: 0), "voice" to language.toLanguageTag())
        pause()
    }

    /** The word the voice is on, from characters [start] to [end] of the paragraph. */
    private suspend fun markWord(start: Int, end: Int) {
        val block = blocks.getOrNull(index) ?: return
        val first = block.glyphOfChar.getOrNull(start) ?: return
        val last = block.glyphOfChar.getOrNull((end - 1).coerceAtLeast(start)) ?: first
        val range = TextRange(page.toUInt(), first, last + 1u)
        val rects = withContext(engine.interactive) { runCatching { engine.session.textRects(doc.id, range) }.getOrDefault(emptyList()) }
        // the voice may be in another paragraph by now
        if (!stopped && blocks.getOrNull(index) === block) wordRects = rects
    }

    /** Scroll so a paragraph that starts out of view sits just under the top bar. */
    private fun follow(rects: List<Float>) {
        if (rects.size < 4) return
        val v = doc.viewer
        val top = v.pageToScreen(page, rects[0], rects[1]).y
        if (top < v.padTop || top > v.viewH - v.padBottom - 120f) v.goToPage(page, (rects[1] - 24f).coerceAtLeast(0f))
    }

    fun play() {
        if (!ready || stopped) return
        playing = hold()
        if (!playing) return
        // a move still going on reads on by itself when it gets there
        if (moving?.isActive == true && !finished) return
        when {
            finished -> {
                finished = false
                move {
                    loadPage(0)
                    if (blocks.isEmpty()) nextPage()
                }
            }
            blocks.getOrNull(index) == null -> move { nextPage() }
            else -> speakCurrent()
        }
    }

    fun pause() {
        playing = false
        letGo()
        tts.stop()
        keepPlace()
    }

    /**
     * About 15 seconds of reading back or forward: the words a voice says in that time at the
     * current speed (some 32 at 1.0x), counted across paragraphs and pages.
     */
    fun skip(forward: Boolean) {
        if (!ready || stopped) return
        tts.stop()
        move {
            var words = (15f * WORDS_PER_MINUTE / 60f * speed).roundToInt().coerceAtLeast(1)
            if (forward) {
                if (finished) return@move
                while (words > 0 && !finished) {
                    val next = VoiceScripts.nextWord(blocks.getOrNull(index)?.text.orEmpty(), offset)
                    if (next >= 0) {
                        offset = next
                    } else {
                        index++
                        offset = 0
                        if (index >= blocks.size) nextPage()
                    }
                    words--
                }
            } else {
                finished = false
                while (words > 0) {
                    val before = VoiceScripts.wordBefore(blocks.getOrNull(index)?.text.orEmpty(), offset)
                    if (before >= 0) {
                        offset = before
                        words--
                    } else if (index > 0) {
                        index--
                        offset = blocks.getOrNull(index)?.text?.length ?: 0
                    } else if (page > 0) {
                        loadPage(page - 1)
                        index = (blocks.size - 1).coerceAtLeast(0)
                        offset = blocks.getOrNull(index)?.text?.length ?: 0
                    } else {
                        break
                    }
                }
                if (blocks.isEmpty()) nextPage()
            }
        }
    }

    fun setRate(r: Float) {
        speed = r
        tts.setSpeechRate(r)
        prefs(prefsCtx).edit().putFloat("speed", r).apply()
        speakAgain()
    }

    /**
     * Keep the place for next time (the reference offers to resume), at every paragraph too, so it
     * is there when the system ends the app; a finished reading starts over at the beginning next
     * time, as the reference's does.
     */
    private fun keepPlace() {
        // before the first page is read, the place kept last time still holds
        if (key.isEmpty() || stopped || !(finished || index in blocks.indices)) return
        val (p, i, o) = if (finished) START_OVER else Triple(page, index, offset)
        prefs(prefsCtx).edit().putString("pos:$key", "$p,$i,$o").apply()
    }

    // ---- the phone's sound ------------------------------------------------------------------

    private val audio = prefsCtx.getSystemService(AudioManager::class.java)

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(SPEECH)
        // spoken words are not read on at a low volume under another voice
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> if (playing) pause()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (playing && !waitingForSound) {
                    waitingForSound = true
                    tts.stop()
                }
                AudioManager.AUDIOFOCUS_GAIN -> if (waitingForSound) {
                    waitingForSound = false
                    speakAgain()
                }
            }
        }
        .build()

    /** Headphones came off: the reading doesn't go on through the speaker. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (playing) pause()
        }
    }
    private var holding = false

    /** Take the phone's sound for reading; false when it can't be had now (during a call). */
    private fun hold(): Boolean {
        waitingForSound = false
        val had = runCatching { audio?.requestAudioFocus(focus) }.getOrNull()
        if (had == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return false
        if (!holding) {
            holding = true
            ContextCompat.registerReceiver(prefsCtx, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        return true
    }

    private fun letGo() {
        waitingForSound = false
        runCatching { audio?.abandonAudioFocusRequest(focus) }
        if (holding) {
            holding = false
            runCatching { prefsCtx.unregisterReceiver(unplugged) }
        }
    }

    fun stop() {
        if (stopped) return
        keepPlace()
        stopped = true
        playing = false
        letGo()
        moving?.cancel()
        wordCount.cancel()
        runCatching {
            tts.stop()
            tts.shutdown()
        }
        blockRects = emptyList()
        wordRects = emptyList()
        onEnd()
    }

    /** How far through the document reading is, 0..1. */
    val progress: Float
        get() {
            if (doc.pageCount == 0) return 0f
            val within = if (blocks.isEmpty()) 0f else (index + offset.toFloat() / (blocks.getOrNull(index)?.text?.length ?: 1).coerceAtLeast(1)) / blocks.size
            return ((page + within) / doc.pageCount).coerceIn(0f, 1f)
        }

    /** Reading time in all, estimated from the document's words (about 250 a page until they are counted). */
    val estimatedTotalMs: Long get() {
        val words = if (totalWords > 0) totalWords.toLong() else doc.pageCount * 250L
        return (words * 60_000L / (WORDS_PER_MINUTE * speed)).toLong()
    }

    companion object {
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        /** The saved position of a reading that went to the end: the top of the first page. */
        val START_OVER = Triple(0, 0, 0)
        private val SPEECH: AudioAttributes by lazy {
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        }

        private fun boundsOf(rects: List<Float>): ReadBox? =
            rects.chunked(4).filter { it.size == 4 }.map { (a, b, c, d) -> ReadBox(a, b, c, d) }.reduceOrNull(ReadBox::union)

        /** [block] with its text as a voice should get it, or null when nothing is left to say. */
        internal fun spokenBlock(block: ReadingBlock): ReadingBlock? {
            val (text, glyphs) = ArabicForms.spoken(block.text, block.glyphOfChar)
            return if (text.isBlank()) null else block.copy(text = text, glyphOfChar = glyphs)
        }

        private val CJK = java.util.EnumSet.of(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL)

        /** A voice's pace at 1.0x, for turning 15 seconds into words. */
        private const val WORDS_PER_MINUTE = 128f
        private fun prefs(c: Context) = c.getSharedPreferences("readAloud", Context.MODE_PRIVATE)

        /** Words in [text]: runs of letters or digits, with each CJK character a word of its own. */
        fun countWords(text: String): Int {
            var n = 0
            var inWord = false
            for (ch in text) {
                val cjk = ch.code >= 0x1100 && Character.UnicodeScript.of(ch.code) in CJK
                when {
                    cjk -> { n++; inWord = false }
                    ch.isLetterOrDigit() -> { if (!inWord) n++; inWord = true }
                    else -> inWord = false
                }
            }
            return n
        }

        /** Where reading of a document stopped: page, paragraph and character, if it did. */
        fun savedPosition(c: Context, key: String): Triple<Int, Int, Int>? {
            val v = prefs(c).getString("pos:$key", null)?.split(',')?.mapNotNull { it.toIntOrNull() } ?: return null
            return if (v.size == 3) Triple(v[0], v[1], v[2]) else null
        }

        /** The file at [from] was renamed and is at [to] now: reading goes on where it stopped. */
        fun movePosition(c: Context, from: String, to: String) {
            if (from == to) return
            val at = prefs(c).getString("pos:$from", null) ?: return
            prefs(c).edit().remove("pos:$from").putString("pos:$to", at).apply()
        }

        fun forgetPosition(c: Context, key: String) = prefs(c).edit().remove("pos:$key").apply()
    }
}

/** "1.0x", "1.25x": the speed as the player shows it. */
internal fun speedLabel(s: Float): String = if (s * 10f % 1f == 0f) "%.1fx".format(Locale.US, s) else "%.2fx".format(Locale.US, s)

/** The paragraph being read, pale yellow, and its current word, stronger, laid over the page. */
fun DrawScope.drawReadAloud(doc: OpenDocument, r: ReadAloud) {
    fun mark(rects: List<Float>, color: Color, pad: Float) {
        var i = 0
        while (i + 3 < rects.size) {
            val a = doc.viewer.pageToScreen(r.page, rects[i], rects[i + 1])
            val b = doc.viewer.pageToScreen(r.page, rects[i + 2], rects[i + 3])
            drawRoundRect(color, Offset(a.x - pad, a.y - pad), Size(b.x - a.x + 2 * pad, b.y - a.y + 2 * pad), CornerRadius(2f * density), blendMode = BlendMode.Multiply)
            i += 4
        }
    }
    mark(r.blockRects, Color(0xFFFFFFBB), 1f * density)
    mark(r.wordRects, Color(0xFFF8D904), 1.5f * density)
}

/**
 * The Read Aloud player, as the reference lays it out: a thin progress track along its top, then
 * the round button that opens the full player, back 15 seconds, play or pause, forward 15
 * seconds, and the speed.
 */
@Composable
fun BoxScope.ReadAloudBar(vm: io.github.artcraftandroid.pdfcraft.ui.AppViewModel, doc: OpenDocument, r: ReadAloud) {
    val c = pdfColors
    var speeds by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val openPlayer = stringResource(R.string.read_aloud_open_player)
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.surface)) {
        ProgressTrack(r.progress, Modifier.fillMaxWidth().height(6.dp))
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.divider))
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(c.pageCard).clickable(role = Role.Button) { expanded = true }
                    .semantics { contentDescription = openPlayer },
                contentAlignment = Alignment.Center,
            ) { Icon(LucideIcons.ChevronUp, null, tint = c.label, modifier = Modifier.size(24.dp)) }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                SkipButton(back = true, size = 43.dp) { r.skip(false) }
                PlayerButton(if (r.playing) LucideIcons.Pause else LucideIcons.Play, stringResource(if (r.playing) R.string.common_pause else if (r.finished) R.string.read_aloud_read_again else R.string.common_play), 43.dp) {
                    if (r.playing) r.pause() else r.play()
                }
                SkipButton(back = false, size = 43.dp) { r.skip(true) }
            }
            Box {
                Text(speedLabel(r.speed), color = c.label, fontSize = 15.sp, modifier = Modifier.clickable(role = Role.Button) { speeds = true }.padding(vertical = 10.dp, horizontal = 2.dp))
                if (speeds) SpeedPicker(r) { speeds = false }
            }
        }
        if (r.problem != null) Text(r.problem.orEmpty(), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        Box(Modifier.fillMaxWidth().windowInsetsBottomHeight(androidx.compose.foundation.layout.WindowInsets.navigationBars).background(c.navBand))
    }
    if (expanded) ReadAloudFull(vm, doc, r) { expanded = false }
}

/** The progress track: the part read in the accent blue, the rest grey, rounded ends. */
@Composable
private fun ProgressTrack(progress: Float, modifier: Modifier) {
    val c = pdfColors
    val rest = if (c.dark) Color(0xFF6A6A6A) else Color(0xFFB1B1B1)
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2f)
        drawRoundRect(rest, cornerRadius = r)
        drawRoundRect(c.toolAccent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = r)
    }
}

@Composable
private fun PlayerButton(icon: ImageVector, description: String, size: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp = 24.dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = pdfColors.label, modifier = Modifier.size(iconSize)) }
}

/** Back or forward 15 seconds: a turning arrow with "15" in it. */
@Composable
private fun SkipButton(back: Boolean, size: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp = 26.dp, onClick: () -> Unit) {
    val c = pdfColors
    val label = stringResource(if (back) R.string.read_aloud_back_15 else R.string.read_aloud_forward_15)
    Box(
        Modifier.size(size).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (back) LucideIcons.RotateCcw else LucideIcons.RotateCw, null, tint = c.label, modifier = Modifier.size(iconSize))
        Text(localNumber(15), color = c.label, fontSize = (iconSize.value * 0.3f).sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.offset(y = 0.5.dp))
    }
}

/** The speeds, in a card at the lower right: tap one to use it. */
@Composable
private fun SpeedPicker(r: ReadAloud, onDismiss: () -> Unit) {
    val c = pdfColors
    // over the whole window, wherever the speed that was tapped is
    val wholeWindow = remember {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize) =
                androidx.compose.ui.unit.IntOffset.Zero
        }
    }
    Popup(popupPositionProvider = wholeWindow, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Box(Modifier.fillMaxSize().background(c.scrim).pointerInput(Unit) { detectTapGestures { onDismiss() } }) {
            Column(
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 24.dp, bottom = 76.dp).width(200.dp)
                    .shadow(2.dp, RoundedCornerShape(8.dp)).background(c.surface, RoundedCornerShape(8.dp)).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            ) {
                for (s in ReadAloud.SPEEDS) {
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = s == r.speed, role = Role.RadioButton) { r.setRate(s); onDismiss() }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(speedLabel(s), color = c.label, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (s == r.speed) Icon(LucideIcons.Check, null, tint = c.toolAccent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/**
 * The full player: the page being read on a card, the document's name, the progress with the time
 * gone and left, large back, play and forward buttons, then Voice (the phone's text-to-speech
 * settings) and the speed.
 */
@Composable
private fun ReadAloudFull(vm: io.github.artcraftandroid.pdfcraft.ui.AppViewModel, doc: OpenDocument, r: ReadAloud, onClose: () -> Unit) {
    val c = pdfColors
    val context = LocalContext.current
    var thumb by remember(r.page) { mutableStateOf<ImageBitmap?>(null) }
    var speeds by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf(false) }
    var timers by remember { mutableStateOf(false) }
    val timer = vm.sharing.readAloudTimer
    LaunchedEffect(r.page) {
        val eng = vm.engine ?: return@LaunchedEffect
        val size = doc.info.pages.getOrNull(r.page) ?: return@LaunchedEffect
        val scale = 480f / maxOf(size.width, size.height).coerceAtLeast(1f)
        thumb = runCatching { withContext(eng.thumbnails) { eng.session.renderPage(doc.id, r.page.toUInt(), scale, null).toBitmap().asImageBitmap() } }.getOrNull()
    }
    // the language sheet sits over the player, not in its column (which the player fills)
    Box(Modifier.fillMaxSize()) {
    PdfSheet(onDismiss = onClose, maxHeightFraction = 1f, fill = true) {
        PlayerBody(
            doc.title, thumb, r.progress, r.estimatedTotalMs, r.playing, onClose,
            onPlay = { if (r.playing) r.pause() else r.play() }, onSkip = { r.skip(it) }, onVoice = { voices = true },
            timer = {
                val name = stringResource(R.string.read_aloud_timer)
                PlayerChoice(LucideIcons.Timer, if (timer.minutes == 0) name else localClock(timer.left), name) { timers = true }
            },
        ) {
            Text(speedLabel(r.speed), color = c.textSecondary, fontSize = 16.sp, modifier = Modifier.clickable { speeds = true }.padding(8.dp))
            if (speeds) SpeedPicker(r) { speeds = false }
        }
    }
    if (voices) LanguageSheet(r, onVoiceSettings = {
        voices = false
        runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }) { voices = false }
    if (timers) StopTimerSheet(timer.minutes, onPick = { timer.start(it); timers = false }) { timers = false }
    }
}

/** Below this height (a phone on its side) the page sits beside the buttons rather than above them. */
private val PlayerBesideHeight = 480.dp

/** What the full player holds. It fills the room and spreads out in it; when the room is too short even so (a large font), it scrolls. */
@Composable
internal fun PlayerBody(
    title: String, thumb: ImageBitmap?, progress: Float, totalMs: Long, playing: Boolean,
    onClose: () -> Unit, onPlay: () -> Unit, onSkip: (forward: Boolean) -> Unit, onVoice: () -> Unit, timer: @Composable () -> Unit = {}, speed: @Composable () -> Unit,
) {
    val c = pdfColors
    val closePlayer = stringResource(R.string.read_aloud_close_player)
    val page = @Composable { max: androidx.compose.ui.unit.Dp ->
        Box(Modifier.heightIn(max = max).widthIn(max = max).shadow(4.dp, RoundedCornerShape(8.dp)).background(Color.White, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))) {
            thumb?.let { Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = max)) }
        }
    }
    val controls = @Composable { gap: androidx.compose.ui.unit.Dp, titleLines: Int ->
        Text(title, color = c.label, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(gap))
        ProgressTrack(progress, Modifier.fillMaxWidth().height(6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            val gone = (totalMs * progress).toLong()
            Text(readClock(gone), color = c.textSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text("\u200E-" + readClock(totalMs - gone), color = c.textSecondary, fontSize = 11.sp)
        }
        Spacer(Modifier.height(gap * 2 / 3))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            SkipButton(back = true, size = 58.dp, iconSize = 32.dp) { onSkip(false) }
            Box(Modifier.size(80.dp).clip(CircleShape).background(c.divider), contentAlignment = Alignment.Center) {
                PlayerButton(if (playing) LucideIcons.Pause else LucideIcons.Play, stringResource(if (playing) R.string.common_pause else R.string.common_play), 80.dp, iconSize = 40.dp, onClick = onPlay)
            }
            SkipButton(back = false, size = 58.dp, iconSize = 32.dp) { onSkip(true) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = room).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(c.pageCard).clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = closePlayer },
                    contentAlignment = Alignment.Center,
                ) { Icon(LucideIcons.ChevronDown, null, tint = c.label, modifier = Modifier.size(22.dp)) }
            }
            if (room < PlayerBesideHeight) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    page(150.dp)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { controls(12.dp, 1) }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    page(240.dp)
                    Spacer(Modifier.height(24.dp))
                    controls(24.dp, 2)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = if (room < PlayerBesideHeight) 4.dp else 16.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                PlayerChoice(LucideIcons.AudioLines, stringResource(R.string.read_aloud_voice), stringResource(R.string.read_aloud_voice), onVoice)
                timer()
                Box { speed() }
            }
        }
    }
}

/** One of the choices under the player's buttons: its icon over [label]; [name] is what TalkBack calls it. */
@Composable
private fun PlayerChoice(icon: ImageVector, label: String, name: String, onClick: () -> Unit) {
    val c = pdfColors
    Column(
        Modifier.clickable(role = Role.Button, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, if (label == name) null else name, tint = c.icon, modifier = Modifier.size(24.dp))
        Text(label, color = c.textSecondary, fontSize = 13.sp)
    }
}

/** After how long the reading pauses by itself (#1408). */
@Composable
internal fun StopTimerSheet(chosen: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    io.github.artcraftandroid.pdfcraft.ui.PdfSheet(onDismiss = onDismiss, dim = true, scrolls = true) {
        io.github.artcraftandroid.pdfcraft.ui.SheetTitle(stringResource(R.string.read_aloud_timer_title))
        io.github.artcraftandroid.pdfcraft.ui.SheetRow(null, stringResource(R.string.read_aloud_timer_off), { onPick(0) }, checked = chosen == 0)
        for (m in StopTimer.CHOICES) {
            io.github.artcraftandroid.pdfcraft.ui.SheetRow(null, stringResource(R.string.read_aloud_timer_minutes, localNumber(m)), { onPick(m) }, checked = chosen == m)
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** [seconds] as "14:59", in the app's digits. */
internal fun localClock(seconds: Int): String = "%d:%02d".format(Locale.getDefault(Locale.Category.FORMAT), seconds / 60, seconds % 60)

/** Choose the language to read in: the ones the phone's voice has, then its voice settings. */
@Composable
private fun LanguageSheet(r: ReadAloud, onVoiceSettings: () -> Unit, onDismiss: () -> Unit) {
    val c = pdfColors
    val langs = remember { r.languages() }
    // opened at the language in use (a couple of rows above it showing)
    val current = remember(langs, r.language) { languageIndex(langs, r.language) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    io.github.artcraftandroid.pdfcraft.ui.PdfSheet(onDismiss = onDismiss, dim = true) {
        io.github.artcraftandroid.pdfcraft.ui.SheetTitle(stringResource(R.string.read_aloud_choose_language))
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp), state = list) {
            items(langs.size) { i ->
                val l = langs[i]
                io.github.artcraftandroid.pdfcraft.ui.SheetRow(null, l.getDisplayName(Locale.getDefault()), { r.chooseLanguage(l); onDismiss() }, checked = i == current)
            }
        }
        io.github.artcraftandroid.pdfcraft.ui.SheetRow(LucideIcons.Settings, stringResource(R.string.read_aloud_voice_settings), onVoiceSettings)
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Where [current] is in [langs]: the same language and country, else the same language. Voices
 * often list their languages by three-letter codes ("eng", "USA"), so both are compared that way.
 * -1 when it isn't there.
 */
internal fun languageIndex(langs: List<Locale>, current: Locale): Int {
    fun Locale.lang() = runCatching { isO3Language }.getOrDefault(language).lowercase(Locale.ROOT)
    fun Locale.place() = runCatching { isO3Country }.getOrDefault(country).uppercase(Locale.ROOT)
    val exact = langs.indexOfFirst { it.lang() == current.lang() && it.place() == current.place() }
    return if (exact >= 0) exact else langs.indexOfFirst { it.lang() == current.lang() }
}

private fun readClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.US, s / 60, s % 60)
}
