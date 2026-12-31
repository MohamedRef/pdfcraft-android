package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.json.JSONArray
import org.json.JSONObject
import java.text.Bidi
import java.util.Locale

/**
 * The recognized text of a scanned page as invisible PDF text over its picture (#1220), so the
 * file can be searched, selected and copied. Each word is stretched to its box. The font is
 * Tesseract's own empty one (`ocr-text-layer.ttf`): every character code is its UTF-16 unit.
 */
internal object ScanTextLayer {
    /** The font's name in a page's resources. */
    const val FONT = "ScanText"
    /** How many objects [writeFont] adds to the file. */
    const val FONT_OBJECTS = 6
    /** Every character is half an em wide in the font. */
    private const val ADVANCE = .5f

    /**
     * Which way of reading Arabic pages is used now: 2 since the bundled model knows all ten Arabic
     * digits (#1312), 3 since photos, barcodes and rules are left out and numbers kept whole (#1316),
     * 4 since the digits of wide-spaced numbers are counted (#1381).
     */
    const val ARABIC_MODEL = 4

    /** [text] in the box from ([left], [top]) to ([right], [bottom]), as shares of the page from its top left. */
    data class Run(
        val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float,
        /** The line it is on, and how sure the recognizer is of it (0 to 100; negative: unknown). */
        val line: Int = 0, val confidence: Float = -1f,
    )

    /** Whether Scanner testing's "Text in saved PDFs" is on. */
    @JvmStatic fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).textLayer

    /** Without the invisible direction marks the recognizer adds around a change of script. */
    @JvmStatic fun clean(text: String): String = text.filterNot { it in '\u200E'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

    /**
     * What to write for a page's recognized [layout] (the JSON of [OfflineOcr]): word by word, or
     * a line at a time where the words are not known or the line was corrected by hand.
     */
    @JvmStatic fun runs(layout: String?): List<Run> {
        if (layout.isNullOrEmpty()) return emptyList()
        val page = runCatching { JSONObject(layout) }.getOrNull() ?: return emptyList()
        val lines = page.optJSONArray("lines") ?: return emptyList()
        // a line's height as a share of the page's width: boxes are shares of either side
        val tall = page.optDouble("pageHeight", 0.0).toFloat() / page.optDouble("pageWidth", 1.0).toFloat()
        val out = ArrayList<Run>()
        for (i in 0 until lines.length()) {
            val line = lines.optJSONObject(i) ?: continue
            val text = clean(line.optString("text")).trim()
            val box = box(line) ?: continue
            if (text.isEmpty()) continue
            val words = line.optJSONArray("words")
            val known = words?.let { w -> (0 until w.length()).mapNotNull { k -> w.optJSONObject(k)?.let { o -> box(o)?.let { Triple(o.optString("text"), it, sure(o)) } } } }.orEmpty()
            if (known.isNotEmpty() && known.joinToString(" ") { it.first } == text.replace(Regex("\\s+"), " ")) {
                // the line's height for all its words, so a selection is even along the line
                known.forEachIndexed { k, (word, b, sure) ->
                    out += Run(word, b[0], box[1], b[2], box[3], i, sure)
                    known.getOrNull(k + 1)?.let { (_, next, _) -> space(b, next, box, tall)?.let { out += it.copy(line = i) } }
                }
            } else {
                out += Run(text, box[0], box[1], box[2], box[3], i, sure(line))
            }
        }
        return out
    }

    /**
     * A space as wide as the gap between two neighbours [a] and [b] on [line], or null where the
     * gap is an ordinary one. Without it a label and its value far across the line would be taken
     * for two columns, and copied apart.
     */
    private fun space(a: FloatArray, b: FloatArray, line: FloatArray, tall: Float): Run? {
        val left = minOf(a[2], b[2])
        val right = maxOf(a[0], b[0])
        return if (tall > 0 && right - left > (line[3] - line[1]) * tall) Run(" ", left, line[1], right, line[3]) else null
    }

    private fun sure(o: JSONObject): Float = o.optDouble("confidence", -1.0).toFloat().takeIf { it.isFinite() } ?: -1f

    /**
     * Whether [layout] was read in another language than [language], or in Arabic by an earlier
     * [ARABIC_MODEL], and can be read again: every line is still as the
     * recognizer gave it. A line corrected by hand no longer matches its words, and a layout from
     * before words were kept can't tell, so both are left alone.
     */
    @JvmStatic fun outdated(layout: String?, language: String): Boolean {
        val read = layout?.takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return false
        val olderArabic = "ara" in language.split('+') && read.optInt("model", 1) < ARABIC_MODEL
        if (read.optString("language", language) == language && !olderArabic) return false
        val lines = read.optJSONArray("lines") ?: return false
        return (0 until lines.length()).all { i ->
            val line = lines.optJSONObject(i)
            val words = line?.optJSONArray("words")
            words != null && (0 until words.length()).joinToString(" ") { words.optJSONObject(it)?.optString("text").orEmpty() } ==
                line.optString("text").trim().replace(Regex("\\s+"), " ")
        }
    }

    private fun box(o: JSONObject): FloatArray? {
        val b = o.optJSONArray("box")?.takeIf { it.length() == 4 } ?: return null
        val v = FloatArray(4) { b.optDouble(it).toFloat() }
        return v.takeIf { it.all { n -> n.isFinite() } && v[2] > v[0] && v[3] > v[1] }
    }

    /**
     * [text] in the order it is seen from left to right, as the text of an Arabic PDF is stored:
     * readers put it back into reading order from where the letters stand.
     */
    @JvmStatic fun visual(text: String): String {
        val bidi = Bidi(text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
        if (bidi.isLeftToRight) return text
        val n = bidi.runCount
        val levels = ByteArray(n) { bidi.getRunLevel(it).toByte() }
        val runs = Array<Any>(n) { i ->
            val part = text.substring(bidi.getRunStart(i), bidi.getRunLimit(i))
            if (levels[i].toInt() % 2 == 1) StringBuilder(part).reverse().toString() else part
        }
        Bidi.reorderVisually(levels, 0, runs, 0, n)
        return runs.joinToString("")
    }

    /** Page content for [runs] over the picture at ([x], [y]) (its bottom left), [w] × [h] points. */
    @JvmStatic fun content(runs: List<Run>, x: Float, y: Float, w: Float, h: Float): String {
        if (runs.isEmpty()) return ""
        val out = StringBuilder("q\nBT\n3 Tr\n/$FONT 1 Tf\n")
        for (r in runs) {
            val shown = visual(r.text)
            val across = (r.right - r.left) * w / (shown.length * ADVANCE)
            val up = (r.bottom - r.top) * h
            out.append(String.format(Locale.ROOT, "%.4f 0 0 %.4f %.3f %.3f Tm <", across, up, x + r.left * w, y + (1f - r.bottom) * h))
            for (c in shown) out.append(String.format(Locale.ROOT, "%04X", c.code))
            out.append("> Tj\n")
        }
        return out.append("ET\nQ\n").toString()
    }

    /** One object of the font: its dictionary's entries and, for a stream, its data. */
    class Part(@JvmField val dictionary: String, @JvmField val data: ByteArray?)

    /** The font's objects, numbered from [first] (the one a page refers to). */
    @JvmStatic fun font(first: Int, program: ByteArray): List<Part> = listOf(
        Part("/Type /Font /Subtype /Type0 /BaseFont /GlyphLessFont /Encoding /Identity-H /DescendantFonts [${first + 1} 0 R] /ToUnicode ${first + 3} 0 R", null),
        Part(
            "/Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLessFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >>" +
                " /CIDToGIDMap ${first + 2} 0 R /DW ${(ADVANCE * 1000).toInt()} /FontDescriptor ${first + 4} 0 R", null,
        ),
        // every code shows the font's one empty glyph
        Part("/Filter /FlateDecode", deflated(ByteArray(0x20000) { (it and 1).toByte() })),
        Part("", TO_UNICODE.toByteArray(Charsets.US_ASCII)),
        Part(
            "/Type /FontDescriptor /FontName /GlyphLessFont /Flags 5 /FontBBox [0 0 ${(ADVANCE * 1000).toInt()} 1000] /ItalicAngle 0" +
                " /Ascent 1000 /Descent -1 /CapHeight 1000 /StemV 80 /FontFile2 ${first + 5} 0 R", null,
        ),
        Part("/Length1 ${program.size}", program),
    )

    @JvmStatic fun deflated(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    @JvmStatic fun program(context: Context): ByteArray = context.assets.open("ocr-text-layer.ttf").use { it.readBytes() }

    /** A page read for its text, without its words. */
    @JvmStatic fun read(page: Int, ms: Long, language: String, characters: Int, lines: Int, error: Throwable?) =
        Diag.event(DiagArea.Scan, "text_layer_read", "page" to page, "ms" to ms, "language" to language, "chars" to characters, "lines" to lines,
            "error" to (error?.javaClass?.simpleName ?: "none"))

    /** A PDF written: how many of its pages carry text, and how many were read for it now. */
    @JvmStatic fun saved(pages: Int, withText: Int, readNow: Int, asked: Boolean) =
        Diag.event(DiagArea.Scan, "text_layer_saved", "pages" to pages, "with_text" to withText, "read_now" to readNow, "asked" to asked)

    private const val TO_UNICODE = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n" +
        "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n" +
        "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n1 beginbfrange\n<0000> <FFFF> <0000>\nendbfrange\nendcmap\n" +
        "CMapName currentdict /CMap defineresource pop\nend\nend\n"
}
