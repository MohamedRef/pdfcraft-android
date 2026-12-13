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
    private val pages = doc.info.pages
    private val lock = Mutex()
    private val raw = LinkedHashMap<Int, ReadPage>(8, .75f, true)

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
                return if (flow) p.paragraphs(source(index - 1), source(index + 1), true)
                else p.paragraphs(null, null, false)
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

    private suspend fun extract(page: Int): ReadPage {
        val w = pages[page].width
        val h = pages[page].height
        fun JSONArray.box() = ReadBox(optDouble(0).toFloat(), optDouble(1).toFloat(), optDouble(2).toFloat(), optDouble(3).toFloat()).clip(w, h)
        val lines = engine.command { readerLines(id, page.toUInt()) }
        val runs = lines.mapNotNull { line ->
            val box = ReadBox(line.left, line.top, line.right, line.bottom).clip(w, h) ?: return@mapNotNull null
            val text = readingText(line.text).ifEmpty { return@mapNotNull null }
            ReadPart(box, text)
        }
        // Editorial metadata supplies emphasis only. Its text can be in drawing order.
        val styles = if (runs.isEmpty() || runs.size > 1500) emptyList() else
            metadata(page, "text_paragraphs", "paragraphs").take(1500).mapNotNull { p ->
                p.optJSONArray("rect")?.box()?.let { it to p }
            }
        val sizes = runs.map { it.box.height }.sorted()
        val body = sizes.getOrNull((sizes.size - 1) / 2) ?: 12f
        val parts = runs.mapTo(mutableListOf()) { run ->
            val style = styles.maxByOrNull { it.first.overlap(run.box) }
                ?.takeIf { it.first.overlap(run.box) >= .35f * run.box.width * run.box.height }?.second
            val font = style?.optString("font").orEmpty()
            run.copy(
                bold = style?.optBoolean("bold", font.contains("Bold", true)) == true,
                italic = style?.optBoolean("italic", font.contains("Italic", true) || font.contains("Oblique", true)) == true,
                heading = run.box.height > body * 1.28f && run.text.length <= 180,
            )
        }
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
