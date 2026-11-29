package io.github.artcraftandroid.pdfcraft.ui.viewer

/**
 * View settings ▸ Reading colours: the engine remaps text and line art to these colours and
 * clears the page to the background, leaving photos as they are (unlike Night mode, which inverts
 * the whole page). A view setting: the file never changes.
 */
enum class ReadingColors(val prefKey: String, val text: Long, val background: Long) {
    Off("off", 0xFF000000, 0xFFFFFFFF),
    WarmFilter("warm-filter", 0xFF241F19, 0xFFFFEFD1),
    Sepia("sepia", 0xFF292018, 0xFFF4E7CD),
    SoftDark("soft-dark", 0xFFDAD7D1, 0xFF202124),
    BlackOnWhite("black-on-white", 0xFF000000, 0xFFFFFFFF),
    WhiteOnBlack("white-on-black", 0xFFFFFFFF, 0xFF000000),
    YellowOnBlack("yellow-on-black", 0xFFFFFF00, 0xFF000000),
    GreenOnBlack("green-on-black", 0xFF00FF00, 0xFF000000),
    ;

    internal val recolorsDocument: Boolean get() = this != Off && this != WarmFilter

    /** The renderer already accepts a custom palette; a screen tint leaves its colors intact. */
    internal fun engineOptions(): Map<String, String> = when (this) {
        WarmFilter -> mapOf("mode" to Off.prefKey)
        Sepia, SoftDark -> mapOf("mode" to "custom", "text" to rgbHex(text), "background" to rgbHex(background))
        else -> mapOf("mode" to prefKey)
    }

    private fun rgbHex(argb: Long): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')

    companion object {
        fun fromPref(value: String?): ReadingColors = entries.firstOrNull { it.prefKey == value } ?: Off
    }
}
