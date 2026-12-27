package io.github.artcraftandroid.pdfcraft.engine

/**
 * A decimal number as people type it: Arabic and Persian digits as well as 0 to 9, and a comma or
 * the Arabic decimal sign as the point (#1285). Null when it is no number.
 */
internal fun decimalOf(raw: String): Double? = buildString {
    for (ch in raw.trim()) {
        val digit = Character.digit(ch, 10)
        append(if (digit >= 0) '0' + digit else if (isDecimalSign(ch)) '.' else ch)
    }
}.toDoubleOrNull()?.takeIf { it.isFinite() }

/** The signs that can stand for the decimal point: `.`, `,` and the Arabic `٫`. */
internal fun isDecimalSign(ch: Char): Boolean = ch == '.' || ch == ',' || ch == '\u066B'
