package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Tied to one open document and one revision. Bitmaps live only with their visible figure. */
internal class ReaderSource(private val engine: Engine, doc: OpenDocument) {
    private val id = doc.id
    private var pages = doc.info.pages
    private val lock = Mutex()
    private val raw = LinkedHashMap<Int, ReadPage>(8, .75f, true)

    /** [doc] changed: its pages are read again. */
    suspend fun renew(doc: OpenDocument) = lock.withLock {
        pages = doc.info.pages
        raw.clear()
    }

    suspend fun read(page: Int, flow: Boolean): List<ReadPart> = withContext(Dispatchers.Default) {
        lock.withLock {
            suspend fun source(index: Int): ReadPage? {
                if (index !in pages.indices) return null
                raw[index]?.let { return it }
                ensureActive()
                val data = try {
                    extract(index)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // A broken neighbour should not cost the current page its readable text.
                    val info = pages[index]
                    ReadPage(info.width, info.height, listOf(ReadPart(ReadBox(0f, 0f, info.width, info.height))))
                }
                if (raw.size >= 8) raw.remove(raw.keys.first())
                raw[index] = data
                return data
            }
            suspend fun layout(index: Int): List<ReadPart> {
                val p = source(index) ?: return emptyList()
                if (!flow) return p.paragraphs(null, null, false)
                val (before, after) = source(index - 1) to source(index + 1)
                // a line in the margins neither has may still be on the page before that
                val margins = p.parts.map { p.marginKeys(it, index) }.filter { it.isNotEmpty() }
                val near = listOfNotNull(before?.let { index - 1 to it }, after?.let { index + 1 to it }).flatMap { (n, q) -> q.parts.flatMap { q.marginKeys(it, n) } }.toSet()
                val beyond = if (margins.all { own -> own.any { it in near } }) emptyMap()
                    else listOf(index - 2, index + 2).mapNotNull { n -> source(n)?.let { n to it } }.toMap()
                return p.paragraphs(before, after, true, index, beyond)
            }
            val here = layout(page)
            if (flow) bridgePages(page, layout(page - 1), here, layout(page + 1)) else here
        }
    }

    private suspend fun metadata(page: Int, tool: String, key: String): List<JSONObject> = try {
        val data = engine.tool(tool, mapOf("doc" to id, "page" to page + 1)).optJSONArray(key)
        if (data == null) emptyList() else (0 until data.length()).mapNotNull { data.optJSONObject(it) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun tables(page: Int, styles: List<ReadStyle>): List<ReadTable> = try {
        engine.command { readerTables(id, page.toUInt()) }.map { t ->
            ReadTable(t.cells.map { c ->
                val box = ReadBox(c.left, c.top, c.right, c.bottom)
                val inside = styles.filter { it.box.overlap(box) > .5f * it.box.width * it.box.height }
                val bold = inside.filter { it.bold }.sumOf { it.box.width.toDouble() } * 2 > inside.sumOf { it.box.width.toDouble() }
                val own = c.lines.map { l -> ReadGlyphs.line(l.text, l.glyphOfChar, page).let { (text, glyphs) -> ReadPart(box, text, glyphs = glyphs) } }
                    .filter { it.text.isNotEmpty() }.reduceOrNull(ReadPart::joined)
                ReadCell(c.row.toInt(), c.col.toInt(), c.rows.toInt(), c.cols.toInt(), box, own?.text.orEmpty(), bold, own?.glyphs)
            }, t.textHeight)
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // its lines then read as the page's other text does
        emptyList()
    }

    private suspend fun extract(page: Int): ReadPage {
        val w = pages[page].width
        val h = pages[page].height
        fun JSONArray.box() = ReadBox(optDouble(0).toFloat(), optDouble(1).toFloat(), optDouble(2).toFloat(), optDouble(3).toFloat()).clip(w, h)
        val lines = engine.command { readerLines(id, page.toUInt()) }
        val runs = lines.mapNotNull { line ->
            val box = ReadBox(line.left, line.top, line.right, line.bottom).clip(w, h) ?: return@mapNotNull null
            val (text, glyphs) = ReadGlyphs.line(line.text, line.glyphOfChar, page)
            if (text.isEmpty()) null else ReadPart(box, text, glyphs = glyphs)
        }
        // Editorial metadata supplies emphasis only. Its text can be in drawing order. It is read
        // line by line: a paragraph is listed with the font of its first line, so a bold title
        // with no space under it would make everything below it bold too.
        val styles = if (runs.isEmpty() || runs.size > 1500) emptyList() else
            metadata(page, "text_lines", "lines").take(6000).mapNotNull { l ->
                l.optJSONArray("rect")?.box()?.let { ReadStyle(it, l.optString("font")) }
            }
        val tables = if (runs.isEmpty()) emptyList() else tables(page, styles)
        val body = bodyHeight(runs)
        val parts = runs.filter { run -> tables.none { it.box.overlap(run.box) > .5f * run.box.width * run.box.height } }.mapTo(mutableListOf()) { run ->
            run.emphasized(styles).copy(heading = run.box.height > body * 1.28f && run.text.length <= 180)
        }
        parts.addAll(tables.map { ReadPart(it.box, it.text, table = it) })
        // For scans and vector-only artwork retain the whole page, including the margins.
        if (parts.isEmpty()) {
            parts.add(ReadPart(ReadBox(0f, 0f, w, h)))
        } else {
            val figures = mutableListOf<ReadBox>()
            for (image in metadata(page, "page_images", "images")) {
                val box = (image.optJSONArray("visible_rect") ?: image.optJSONArray("rect"))?.box() ?: continue
                if (box.width < w * .12f || box.height < 16f || box.width * box.height > w * h * .85f) continue
                if (figures.any { it.overlap(box) > .8f * box.width * box.height }) continue
                figures.add(box)
                if (figures.size == 16) break
            }
            parts.addAll(figures.map { ReadPart(it) })
        }
        return ReadPage(w, h, parts)
    }
}
