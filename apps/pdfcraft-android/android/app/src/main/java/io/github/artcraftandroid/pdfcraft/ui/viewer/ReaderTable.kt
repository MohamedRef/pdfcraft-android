package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One cell: its place in the grid (columns from the left of the page), how much it covers, its text. */
internal data class ReadCell(
    val row: Int, val col: Int, val rows: Int, val cols: Int,
    val box: ReadBox, val text: String, val bold: Boolean = false, val glyphs: ReadGlyphs? = null,
)

/** A table the page draws with ruled lines. [textHeight] is its usual line height on the page, in points. */
internal data class ReadTable(val cells: List<ReadCell>, val textHeight: Float) {
    val rowCount = cells.maxOf { it.row + it.rows }
    val colCount = cells.maxOf { it.col + it.cols }
    val box = cells.map { it.box }.reduce(ReadBox::union)
    val text = cells.map { it.text }.filter { it.isNotEmpty() }.joinToString(" ")

    /** Read from its right column to its left one. */
    val rtl = cells.filter { it.text.isNotEmpty() }.let { all -> all.count { readingRtl(it.text) } > all.size / 2 }

    private val at: Map<Pair<Int, Int>, ReadCell> = buildMap {
        for (c in cells) for (r in c.row until c.row + c.rows) for (k in c.col until c.col + c.cols) put(r to k, c)
    }

    fun row(r: Int): List<ReadCell> = columns.mapNotNull { at[r to it] }.distinct()

    /** The columns in the order they are read. */
    val columns: List<Int> = (0 until colCount).let { if (rtl) it.toList().reversed() else it.toList() }

    /** The cells as they are read: row by row, each from its first column. */
    val order: List<ReadCell> by lazy { (0 until rowCount).flatMap(::row).distinct() }

    /**
     * Whether the first row names the columns: mostly bold, over a column that isn't. Without
     * that a first row is data like the rest, as in a form's "Name | Mona".
     */
    val header: Boolean = run {
        val first = (0 until colCount).mapNotNull { at[0 to it] }.distinct()
        val named = first.filter { it.text.isNotEmpty() }
        rowCount > 1 && first.all { it.rows == 1 && it.cols == 1 } && named.count { it.bold } * 2 > named.size &&
            named.any { h -> h.bold && cells.filter { it.col == h.col && it.row > 0 && it.text.isNotEmpty() }.let { own -> own.count { it.bold } * 2 < own.size } }
    }

    /** Whether each row still says what it is on its own: a few columns, named when there are more than three. */
    val readsAsCards get() = colCount <= 8 && (header || colCount <= 3) && cells.none { it.row == 0 && it.cols > 1 && it.cols < colCount }

    /** The column that names a row: the first one made of words, after a number or a rating. */
    val nameColumn: Int = columns.firstOrNull { k ->
        val own = cells.filter { it.col == k && it.row >= (if (header) 1 else 0) && it.text.isNotEmpty() }
        own.isNotEmpty() && own.count { c -> c.text.count(Char::isLetter) >= 2 } * 2 > own.size
    } ?: columns.first()

    /** Each column's width on the page, in points. */
    val pageWidths: List<Float> = run {
        val edges = arrayOfNulls<Float>(colCount + 1)
        for (c in cells) {
            edges[c.col] = c.box.x
            edges[c.col + c.cols] = c.box.end
        }
        (0 until colCount).map { ((edges[it + 1] ?: box.end) - (edges[it] ?: box.x)).coerceAtLeast(1f) }
    }

    fun isHeader(cell: ReadCell) = header && cell.row == 0
}

/**
 * Widths for a table's columns in [room]: [natural] (as wide as on the page, at the reader's
 * text size) stretched to fill it, or squeezed a little as long as every word ([least]) still
 * fits on a line. Null when the table is too wide for that.
 */
internal fun tableWidths(natural: List<Float>, least: List<Float>, room: Float): List<Float>? {
    val want = natural.zip(least, ::maxOf)
    val sum = want.sum()
    if (sum <= room) return want.map { it * room / sum }
    val floor = least.sum()
    if (sum > room * 1.4f || floor > room) return null
    val give = (room - floor) / (sum - floor)
    return want.zip(least) { w, l -> l + (w - l) * give }
}

/**
 * [table] in the screen's width where it fits, else wider and scrolled sideways; with [cards], a card for each row
 * where a row still makes sense on its own. The rows with [spoken] in them are marked.
 */
@Composable
internal fun ReaderTableView(table: ReadTable, size: Float, ink: Color, paper: Color, spoken: List<ReadBox>, modifier: Modifier, cards: Boolean = false, key: BlockKey = BlockKey(0, 0)) {
    val marked = remember(table, spoken) {
        table.cells.filter { c -> spoken.any { it.overlap(c.box) > .5f * it.width * it.height } }.flatMap { it.row until it.row + it.rows }.toSet()
    }
    if (cards && table.readsAsCards) {
        Box(modifier) { TableCards(table, size, ink, marked, key) }
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = TextStyle(fontSize = (size * .86f).sp, lineHeight = (size * .86f * 1.4f).sp, textDirection = TextDirection.Content)
    val pad = with(density) { 8.dp.toPx() }
    val least = remember(table, size, density) {
        (0 until table.colCount).map { k ->
            val word = table.cells.filter { it.col == k && it.cols == 1 }.flatMap { it.text.split(' ', '\n') }.maxByOrNull { it.length }.orEmpty()
            measurer.measure(word, style.copy(fontWeight = FontWeight.SemiBold), softWrap = false).size.width + 2 * pad + 2f
        }
    }
    val natural = remember(table, size, density) {
        // a line of text is higher than its font size, so a line here holds a little less than the page's
        val scale = with(density) { style.fontSize.toPx() } / table.textHeight.coerceAtLeast(1f)
        table.pageWidths.map { it * scale }
    }
    BoxWithConstraints(modifier) {
        val widths = remember(natural, least, constraints.maxWidth) { tableWidths(natural, least, constraints.maxWidth.toFloat()) }
        if (widths != null) TableGrid(table, widths, style, ink, paper, marked, key)
        else {
            // starts at the column that is read first
            val scroll = rememberScrollState(if (table.rtl) Int.MAX_VALUE else 0)
            // the columns stand as they do on the page, whatever the app's language
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.horizontalScroll(scroll)) { TableGrid(table, natural.zip(least, ::maxOf), style, ink, paper, marked, key) }
            }
        }
    }
}

@Composable
private fun TableGrid(table: ReadTable, widths: List<Float>, style: TextStyle, ink: Color, paper: Color, marked: Set<Int>, key: BlockKey) {
    val line = with(LocalDensity.current) { 1.dp.roundToPx().coerceAtLeast(1) }
    Layout(
        content = {
            for (cell in table.cells) {
                val shade = if (table.isHeader(cell)) Modifier.background(ink.copy(alpha = .08f)) else if (cell.row in marked) Modifier.background(READING) else Modifier
                Box(Modifier.background(paper).then(shade).padding(horizontal = 8.dp, vertical = 7.dp)) {
                    ReaderText(key.copy(cell = table.order.indexOf(cell)), cell.text, cell.glyphs, style.copy(color = ink, fontWeight = if (cell.bold) FontWeight.SemiBold else FontWeight.Normal), Modifier.fillMaxWidth())
                }
            }
        },
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(paper).background(ink.copy(alpha = .22f)),
    ) { measurables, _ ->
        // lines stand between the cells and around them
        val x = IntArray(widths.size + 1).also { it[0] = line }
        var sum = 0f
        for ((i, w) in widths.withIndex()) {
            sum += w
            x[i + 1] = sum.toInt()
        }
        val high = IntArray(table.rowCount)
        fun wide(c: ReadCell) = (x[c.col + c.cols] - x[c.col] - line).coerceAtLeast(1)
        for (spans in listOf(false, true)) for ((i, c) in table.cells.withIndex()) {
            if ((c.rows > 1) != spans) continue
            val rows = c.row until c.row + c.rows
            val missing = measurables[i].maxIntrinsicHeight(wide(c)) - rows.sumOf { high[it] } - (c.rows - 1) * line
            if (missing > 0) high[rows.last] += missing
        }
        val y = IntArray(high.size + 1).also { it[0] = line }
        for (r in high.indices) y[r + 1] = y[r] + high[r] + line
        val placed = table.cells.mapIndexed { i, c -> measurables[i].measure(Constraints.fixed(wide(c), y[c.row + c.rows] - y[c.row] - line)) }
        layout(x.last(), y.last()) { placed.forEachIndexed { i, p -> p.place(x[table.cells[i].col], y[table.cells[i].row]) } }
    }
}

@Composable
private fun TableCards(table: ReadTable, size: Float, ink: Color, marked: Set<Int>, key: BlockKey) {
    val names = if (table.header) table.row(0).associate { it.col to it.text } else emptyMap()
    val before = table.columns.takeWhile { it != table.nameColumn }
    val base = TextStyle(textDirection = TextDirection.Content, color = ink)
    CompositionLocalProvider(LocalLayoutDirection provides if (table.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy((size * .6f).dp)) {
            for (r in (if (table.header) 1 else 0) until table.rowCount) {
                val cells = table.row(r)
                val shape = RoundedCornerShape(12.dp)
                val (title, rest) = cells.partition { it.cols == table.colCount || it.col == table.nameColumn || it.col in before }
                if (cells.all { it.text.isEmpty() }) continue
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(if (r in marked) READING else Color.Transparent).border(1.dp, ink.copy(alpha = .22f), shape)
                        .padding(horizontal = 14.dp, vertical = 11.dp).semantics(mergeDescendants = true) {},
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((size * .6f).dp)) {
                        for (cell in title) if (cell.text.isNotEmpty()) ReaderText(
                            key.copy(cell = table.order.indexOf(cell)), cell.text, cell.glyphs,
                            base.copy(fontSize = (size * 1.05f).sp, lineHeight = (size * 1.45f).sp, fontWeight = FontWeight.SemiBold),
                            Modifier.weight(1f, fill = cell === title.last()),
                        )
                    }
                    for (cell in rest) {
                        if (cell.text.isEmpty()) continue
                        Spacer(Modifier.height((size * .45f).dp))
                        names[cell.col]?.takeIf { it.isNotEmpty() }?.let {
                            Text(it, Modifier.fillMaxWidth(), style = base.copy(fontSize = (size * .78f).sp, lineHeight = (size * 1.1f).sp, color = ink.copy(alpha = .68f)))
                        }
                        ReaderText(key.copy(cell = table.order.indexOf(cell)), cell.text, cell.glyphs, base.copy(fontSize = size.sp, lineHeight = (size * 1.45f).sp), Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
