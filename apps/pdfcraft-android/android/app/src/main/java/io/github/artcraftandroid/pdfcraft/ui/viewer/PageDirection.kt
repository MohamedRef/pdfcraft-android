package io.github.artcraftandroid.pdfcraft.ui.viewer

/** How much of a sampled page's text is looked at for its direction (#1219). */
internal const val DIRECTION_SAMPLE_CHARS = 4_000

/** Fewer letters than this say nothing about a document's direction: a cover, a scan, a drawing. */
private const val DIRECTION_MIN_LETTERS = 60

/** The pages (0-based) whose text tells a document's direction: a quarter, half and three quarters in. */
internal fun directionSamplePages(count: Int): List<Int> =
    if (count <= 0) emptyList() else listOf(count / 4, count / 2, count * 3 / 4).map { it.coerceAtMost(count - 1) }.distinct()

/** Whether the language tag [tag] (a PDF's /Lang) is written right to left. */
internal fun rightToLeftLanguage(tag: String?): Boolean =
    tag?.trim()?.lowercase()?.split('-', '_')?.firstOrNull() in setOf("ar", "he", "iw", "fa", "ur", "yi", "ps", "sd", "ug", "ckb", "dv")

/** Whether most letters of [text] are written right to left. */
internal fun mostlyRightToLeft(text: CharSequence): Boolean {
    var rtl = 0
    var letters = 0
    for (ch in text) {
        if (!ch.isLetter()) continue
        letters++
        val d = Character.getDirectionality(ch)
        if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) rtl++
    }
    return letters >= DIRECTION_MIN_LETTERS && rtl * 2 > letters
}
