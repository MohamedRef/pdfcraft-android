package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import io.github.artcraftandroid.pdfcraft.R

/** The comment colours: 18 swatches in three rows of six (strong, light, greys), as measured on the reference. */
val CommentPalette: List<Pair<Color, Int>> = listOf(
    Color(0xFF0000FF) to R.string.prefs_color_blue, Color(0xFF6AD928) to R.string.prefs_color_green, Color(0xFFFFD100) to R.string.prefs_color_yellow,
    Color(0xFFFF7002) to R.string.prefs_color_orange, Color(0xFFE52237) to R.string.prefs_color_red, Color(0xFFA33086) to R.string.prefs_color_purple,
    Color(0xFF38E5FF) to R.string.prefs_color_light_blue, Color(0xFFC5FB72) to R.string.prefs_color_light_green, Color(0xFFFCF485) to R.string.prefs_color_light_yellow,
    Color(0xFFFFC09E) to R.string.prefs_color_light_orange, Color(0xFFFF809D) to R.string.prefs_color_pink, Color(0xFFFB88FF) to R.string.prefs_color_light_purple,
    Color(0xFFFFFFFF) to R.string.prefs_color_white, Color(0xFFCCCCCC) to R.string.prefs_color_pale_grey, Color(0xFFAAAAAA) to R.string.prefs_color_light_grey,
    Color(0xFF777777) to R.string.prefs_color_medium_grey, Color(0xFF444444) to R.string.prefs_color_dark_grey, Color(0xFF000000) to R.string.prefs_color_black,
)

/** The seven ink widths of the stroke picker, in points. */
val InkWidths = listOf(1f, 2f, 3f, 4f, 6f, 8f, 10f)

/** Free-text sizes: 6 to 22 pt in steps of 2. */
val TextSizes = (6..22 step 2).map { it.toFloat() }

/** A tool that has its own colour and opacity. */
enum class StyledTool(val key: String, val defaultColor: Long) {
    Highlight("highlight", 0xFFFFD100),
    Underline("underline", 0xFFC5FB72),
    Strikethrough("strikethrough", 0xFFE52237),
    Squiggly("squiggly", 0xFF6AD928),
    Ink("ink", 0xFFE52237),
    FreeText("freetext", 0xFF0000FF),
    Note("note", 0xFFFFD800),
}

/**
 * What each comment tool last used (colour, opacity, ink width, text size), kept in the app's
 * preferences as the reference keeps them per tool.
 */
@Stable
class ToolPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("tools", Context.MODE_PRIVATE)

    private val colors = StyledTool.entries.associateWith { mutableIntStateOf(prefs.getInt("${it.key}.color", it.defaultColor.toInt())) }
    private val opacities = StyledTool.entries.associateWith { mutableFloatStateOf(prefs.getFloat("${it.key}.opacity", 1f)) }

    /** Each pen type's own colour, width and opacity (#187), migrated once from the old shared values. */
    private val penSettings: Map<InkStyle, androidx.compose.runtime.MutableState<InkPenSettings>> = run {
        val loaded = loadInkPenSettings(object : InkPrefsReader {
            override fun contains(key: String) = prefs.contains(key)
            override fun int(key: String, default: Int) = runCatching { prefs.getInt(key, default) }.getOrDefault(default)
            override fun float(key: String, default: Float) = runCatching { prefs.getFloat(key, default) }.getOrDefault(default)
            override fun string(key: String) = runCatching { prefs.getString(key, null) }.getOrNull()
        })
        // Persist the migration now: the last-used pen changes as soon as the user switches pens.
        if (InkStyle.entries.any { !prefs.contains(InkPenSettings.colorKey(it)) }) {
            val edit = prefs.edit()
            loaded.forEach { (style, s) -> edit.putPen(style, s) }
            edit.apply()
        }
        loaded.mapValues { mutableStateOf(it.value) }
    }

    /** The Pen lab's dials per pen and the measured pressure range (#569). */
    internal val penTuning = PenTuning(context.getSharedPreferences("pen_lab", Context.MODE_PRIVATE))

    /** Each pen's Pressure setting (#608): how much its line answers pressure, 0…1 ([penPressureGain]). */
    private val penPressures = InkStyle.entries.associateWith {
        mutableFloatStateOf(penPressureSetting(runCatching { prefs.getFloat(penPressureKey(it), PEN_PRESSURE_DEFAULT) }.getOrDefault(PEN_PRESSURE_DEFAULT)))
    }

    internal fun penPressure(style: InkStyle): Float = penPressures.getValue(style).floatValue

    /** Each pen's Tip setting (#569): round ends at 0, the pen's own in the middle, pointed at 1. */
    private val penTips = InkStyle.entries.associateWith {
        mutableFloatStateOf(penPressureSetting(runCatching { prefs.getFloat(penTipKey(it), PEN_TIP_DEFAULT) }.getOrDefault(PEN_TIP_DEFAULT)))
    }

    internal fun penTip(style: InkStyle): Float = penTips.getValue(style).floatValue

    internal fun updatePenTip(style: InkStyle, v: Float) {
        val safe = penPressureSetting(v)
        penTips.getValue(style).floatValue = safe
        prefs.edit().putFloat(penTipKey(style), safe).apply()
    }

    /** The Stabilisation setting for every pen (#569): how much hand tremor is taken out of the line. */
    var penStabilisation by mutableFloatStateOf(
        penPressureSetting(runCatching { prefs.getFloat(PEN_STABILISATION_KEY, PEN_STABILISATION_DEFAULT) }.getOrDefault(PEN_STABILISATION_DEFAULT)),
    )
        private set

    internal fun updatePenStabilisation(v: Float) {
        penStabilisation = penPressureSetting(v)
        prefs.edit().putFloat(PEN_STABILISATION_KEY, penStabilisation).apply()
    }

    /** Each pen's line, solid, dashed or dotted (#682); the marker is always solid. */
    private val penPatterns = InkStyle.entries.associateWith {
        mutableStateOf(InkPattern.fromKey(runCatching { prefs.getString(penPatternKey(it), null) }.getOrNull()))
    }

    internal fun penPattern(style: InkStyle): InkPattern = if (inkPatternApplies(style)) penPatterns.getValue(style).value else InkPattern.Solid

    internal fun updatePenPattern(style: InkStyle, pattern: InkPattern) {
        penPatterns.getValue(style).value = pattern
        prefs.edit().putString(penPatternKey(style), pattern.key).apply()
    }

    internal fun updatePenPressure(style: InkStyle, v: Float) {
        val safe = penPressureSetting(v)
        penPressures.getValue(style).floatValue = safe
        prefs.edit().putFloat(penPressureKey(style), safe).apply()
    }

    /** The settings of one pen, for its toolbar preview. */
    internal fun penSettings(style: InkStyle): InkPenSettings = penSettings.getValue(style).value

    private fun updatePen(style: InkStyle, change: (InkPenSettings) -> InkPenSettings) {
        val old = penSettings.getValue(style).value
        val new = change(old).let { InkPenSettings.sanitized(it.argb, it.width, it.opacity) }
        penSettings.getValue(style).value = new
        prefs.edit().putPen(style, new).apply()
    }

    private fun android.content.SharedPreferences.Editor.putPen(style: InkStyle, s: InkPenSettings) =
        putInt(InkPenSettings.colorKey(style), s.argb)
            .putFloat(InkPenSettings.widthKey(style), s.width)
            .putFloat(InkPenSettings.opacityKey(style), s.opacity)

    /** The selected pen's base width. */
    val inkWidth: Float get() = penSettings(inkStyle).width
    var textSize by mutableFloatStateOf(prefs.getFloat("freetext.size", 16f))
        private set

    /** Persistent eraser size in PDF page points, independent of zoom and ink stroke width. */
    var eraserRadius by mutableFloatStateOf(normalizedEraserRadius(prefs.getFloat("ink.eraser.radius", ERASER_RADIUS_DEFAULT)))
        private set

    fun updateEraserRadius(radius: Float) {
        eraserRadius = normalizedEraserRadius(radius)
        prefs.edit().putFloat("ink.eraser.radius", eraserRadius).apply()
    }

    /** The eraser takes every stroke it touches, all of it, instead of only the part under it (#521). */
    var eraseWholeStrokes by mutableStateOf(prefs.getBoolean("ink.eraser.whole", false))
        private set

    fun updateEraseWholeStrokes(on: Boolean) {
        eraseWholeStrokes = on
        prefs.edit().putBoolean("ink.eraser.whole", on).apply()
    }

    /** The eraser takes only what the highlighter drew and leaves the writing under it (#891). */
    var eraseOnlyHighlighter by mutableStateOf(prefs.getBoolean("ink.eraser.highlighter_only", false))
        private set

    fun updateEraseOnlyHighlighter(on: Boolean) {
        eraseOnlyHighlighter = on
        prefs.edit().putBoolean("ink.eraser.highlighter_only", on).apply()
    }

    /** Fill & Sign's one colour for everything it places, and its text size. */
    var fillColor by mutableIntStateOf(prefs.getInt("fill.color", 0xFF000000.toInt()))
        private set
    var fillTextSize by mutableFloatStateOf(prefs.getFloat("fill.size", 12f))
        private set

    fun color(t: StyledTool): Color =
        if (t == StyledTool.Ink) Color(penSettings(inkStyle).argb) else Color(colors.getValue(t).intValue)
    fun opacity(t: StyledTool): Float =
        if (t == StyledTool.Ink) penSettings(inkStyle).opacity else opacities.getValue(t).floatValue

    fun setColor(t: StyledTool, c: Color) {
        val argb = c.toArgbInt()
        if (t == StyledTool.Ink) {
            rememberInkColor(argb)
            return updatePen(inkStyle) { it.copy(argb = argb) }
        }
        colors.getValue(t).intValue = argb
        prefs.edit().putInt("${t.key}.color", argb).apply()
    }

    fun setOpacity(t: StyledTool, o: Float) {
        val v = o.coerceIn(0.25f, 1f)
        if (t == StyledTool.Ink) return updatePen(inkStyle) { it.copy(opacity = v) }
        opacities.getValue(t).floatValue = v
        prefs.edit().putFloat("${t.key}.opacity", v).apply()
    }

    /** Selected nib affects only ink drawn after the change; other appearance settings persist. */
    internal var inkStyle by mutableStateOf(InkStyle.fromKey(prefs.getString("ink.style", null)) ?: InkStyle.Ballpoint)
        private set

    /** The pen button must restore the last writing nib, not leave the marker active. */
    internal var lastWritingPen by mutableStateOf(
        InkStyle.fromKey(prefs.getString("ink.lastWritingPen", null))
            ?.takeUnless { it == InkStyle.Highlighter }
            ?: inkStyle.takeUnless { it == InkStyle.Highlighter }
            ?: InkStyle.Ballpoint,
    )
        private set

    /** The pen selected before the current one, for the side-button "toggle last two pens" (#144). */
    internal var previousInkStyle by mutableStateOf(InkStyle.fromKey(prefs.getString("ink.previousStyle", null)) ?: InkStyle.Highlighter)
        private set

    internal fun togglePreviousPen() = updateInkStyle(previousInkStyle)

    internal var penButtonHold by mutableStateOf(PenButtonHold.fromKey(prefs.getString("pen.button.hold", null)))
        private set
    internal var penButtonClick by mutableStateOf(PenButtonClick.fromKey(prefs.getString("pen.button.click", null)))
        private set

    internal fun updatePenButtonHold(v: PenButtonHold) {
        penButtonHold = v
        prefs.edit().putString("pen.button.hold", v.key).apply()
    }

    internal fun updatePenButtonClick(v: PenButtonClick) {
        penButtonClick = v
        prefs.edit().putString("pen.button.click", v.key).apply()
    }

    internal fun updateInkStyle(style: InkStyle) {
        if (style != inkStyle) {
            previousInkStyle = inkStyle
            prefs.edit().putString("ink.previousStyle", inkStyle.key).apply()
        }
        inkStyle = style
        if (style != InkStyle.Highlighter) lastWritingPen = style
        prefs.edit().putString("ink.style", style.key).also {
            if (style != InkStyle.Highlighter) it.putString("ink.lastWritingPen", style.key)
        }.apply()
    }

    /** Selecting Pen always switches away from a previously selected highlighter. */
    internal fun selectWritingPen() = updateInkStyle(lastWritingPen)

    /** Any number of favorites (#149), one list key; the three old slots are migrated once. */
    internal var inkPresets by mutableStateOf(
        InkPreset.decodeList(runCatching { prefs.getString("ink.presets.v2", null) }.getOrNull())
            ?: InkPreset.defaults.mapIndexed { i, fallback ->
                InkPreset.decode(runCatching { prefs.getString("ink.preset.v1.$i", null) }.getOrNull()) ?: fallback
            },
    )
        private set

    private fun storePresets(list: List<InkPreset>) {
        inkPresets = list.take(InkPreset.MAX_PRESETS)
        prefs.edit().putString("ink.presets.v2", InkPreset.encodeList(inkPresets)).apply()
    }

    /** Adds the selected pen as it is now to the end of the favorites. */
    internal fun addInkPreset(): Boolean {
        val preset = currentInkPreset() ?: return false
        if (inkPresets.size >= InkPreset.MAX_PRESETS) return false
        storePresets(inkPresets + preset)
        return true
    }

    internal fun deleteInkPreset(index: Int): Boolean {
        if (index !in inkPresets.indices) return false
        storePresets(inkPresets.filterIndexed { i, _ -> i != index })
        return true
    }

    internal fun moveInkPreset(index: Int, delta: Int) = storePresets(inkPresets.movedBy(index, delta))

    /** The last eight ink colours used, most recent first (#149). */
    internal var recentInkColors by mutableStateOf(
        runCatching { prefs.getString("ink.recentColors", null) }.getOrNull().orEmpty().split(',')
            .mapNotNull { parseHexColor(it) }.take(8),
    )
        private set

    /** Put [argb] first in the recent colours (the viewer's pen and the scan's Markup share them, #503). */
    internal fun rememberInkColor(argb: Int) {
        recentInkColors = withRecentColor(recentInkColors, argb)
        prefs.edit().putString("ink.recentColors", recentInkColors.joinToString(",") { "%08X".format(it) }).apply()
    }

    /** The user's own named colour palettes (#149). */
    internal var inkPalettes by mutableStateOf(decodePalettes(runCatching { prefs.getString("ink.palettes.v1", null) }.getOrNull()))
        private set

    /** Which palette the pen style sheet shows: [PALETTE_STANDARD], [PALETTE_COLOR_BLIND] or a user palette's name. */
    internal var inkPaletteShown by mutableStateOf(runCatching { prefs.getString("ink.palette.shown", null) }.getOrNull() ?: PALETTE_STANDARD)
        private set

    internal fun showInkPalette(key: String) {
        inkPaletteShown = key
        prefs.edit().putString("ink.palette.shown", key).apply()
    }

    private fun storePalettes(list: List<InkPalette>) {
        inkPalettes = list.take(InkPalette.MAX_PALETTES)
        prefs.edit().putString("ink.palettes.v1", encodePalettes(inkPalettes)).apply()
    }

    /** Adds a palette under a unique name and shows it; false when the limit is reached. */
    internal fun addInkPalette(palette: InkPalette): Boolean {
        if (inkPalettes.size >= InkPalette.MAX_PALETTES) return false
        val named = palette.copy(name = uniquePaletteName(palette.name, inkPalettes.map { it.name } + RESERVED_PALETTE_KEYS))
        storePalettes(inkPalettes + named)
        showInkPalette(named.name)
        return true
    }

    internal fun deleteInkPalette(name: String) {
        storePalettes(inkPalettes.filter { it.name != name })
        if (inkPaletteShown == name) showInkPalette(PALETTE_STANDARD)
    }

    /** Adds [argb] to the palette [name] (once); false when it is already there or the palette is full. */
    internal fun addColorToPalette(name: String, argb: Int): Boolean {
        val p = inkPalettes.firstOrNull { it.name == name } ?: return false
        if (p.colors.any { it.argb == argb } || p.colors.size >= InkPalette.MAX_COLORS) return false
        storePalettes(inkPalettes.map { if (it.name == name) it.copy(colors = it.colors + InkPalette.PaletteColor(argb)) else it })
        return true
    }

    internal fun removeColorFromPalette(name: String, argb: Int) =
        storePalettes(inkPalettes.map { if (it.name == name) it.copy(colors = it.colors.filter { c -> c.argb != argb }) else it })

    internal fun currentInkPreset(): InkPreset? = penSettings(inkStyle).let { InkPreset.create(it.argb, it.width, it.opacity, inkStyle) }

    internal fun applyInkPreset(index: Int): Boolean {
        val preset = inkPresets.getOrNull(index) ?: return false
        // One synchronous UI event and one preferences transaction: only the next stroke changes.
        // A favorite is a full snapshot: it restyles its own pen type and selects it.
        val pen = InkPenSettings.sanitized(preset.argb, preset.width, preset.opacity)
        prefs.edit().putPen(preset.style, pen)
            .putString("ink.style", preset.style.key).also {
                if (preset.style != InkStyle.Highlighter) it.putString("ink.lastWritingPen", preset.style.key)
            }.apply()
        penSettings.getValue(preset.style).value = pen
        inkStyle = preset.style
        if (preset.style != InkStyle.Highlighter) lastWritingPen = preset.style
        return true
    }

    internal fun saveInkPreset(index: Int): Boolean {
        if (index !in inkPresets.indices) return false
        val preset = currentInkPreset() ?: return false
        storePresets(inkPresets.mapIndexed { i, existing -> if (i == index) preset else existing })
        return true
    }

    /** Pen-only mode rejects finger ink before a stylus has touched the screen. */
    var stylusOnly by mutableStateOf(prefs.getBoolean("ink.stylusOnly", false))
        private set

    fun updateStylusOnly(on: Boolean) {
        stylusOnly = on
        prefs.edit().putBoolean("ink.stylusOnly", on).apply()
    }

    /** Which way the zoom writing box runs, or null to go by the document and the app's language (#1219). */
    var zoomBoxRightToLeft: Boolean? = if (prefs.contains("ink.zoomBox.rtl")) prefs.getBoolean("ink.zoomBox.rtl", false) else null
        private set

    fun chooseZoomBoxRightToLeft(on: Boolean) {
        zoomBoxRightToLeft = on
        prefs.edit().putBoolean("ink.zoomBox.rtl", on).apply()
    }

    /** Writing hand (#156): mirrors the default quick rail side, the zoom buttons and the palm guard. */
    var leftHanded by mutableStateOf(prefs.getBoolean("hand.left", false))
        private set

    fun updateLeftHanded(on: Boolean) {
        leftHanded = on
        prefs.edit().putBoolean("hand.left", on).apply()
    }

    /**
     * Where the floating Previous / Next of Find sits, as fractions (0…1) of the free area across
     * and down; down is 1 (the bottom, within thumb reach) until the pill is dragged elsewhere.
     */
    var searchPillX by mutableFloatStateOf(prefs.getFloat("search.pill.x", 0.5f).coerceIn(0f, 1f))
        private set
    var searchPillY by mutableFloatStateOf(prefs.getFloat("search.pill.y", 1f).coerceIn(0f, 1f))
        private set

    fun updateSearchPill(x: Float, y: Float) {
        searchPillX = x.coerceIn(0f, 1f)
        searchPillY = y.coerceIn(0f, 1f)
        prefs.edit().putFloat("search.pill.x", searchPillX).putFloat("search.pill.y", searchPillY).apply()
    }

    /** Ignore finger touches beside and below a hovering or writing pen (#156). Off by default. */
    var palmGuard by mutableStateOf(prefs.getBoolean("hand.palmGuard", false))
        private set
    var palmGuardSizeDp by mutableFloatStateOf(prefs.getFloat("hand.palmGuardSize", 120f).coerceIn(60f, 240f))
        private set

    fun updatePalmGuard(on: Boolean) {
        palmGuard = on
        prefs.edit().putBoolean("hand.palmGuard", on).apply()
    }

    fun updatePalmGuardSizeDp(v: Float) {
        palmGuardSizeDp = v.coerceIn(60f, 240f)
        prefs.edit().putFloat("hand.palmGuardSize", palmGuardSizeDp).apply()
    }

    /** Smart pen gestures (#148): scratch-out, line-to-highlight and underline. Off by default. */
    var penGestures by mutableStateOf(prefs.getBoolean("ink.gestures", false))
        private set

    fun updatePenGestures(on: Boolean) {
        penGestures = on
        prefs.edit().putBoolean("ink.gestures", on).apply()
    }

    /** Draw: a two-finger tap undoes and a three-finger tap redoes (#189). On by default. */
    var multiFingerUndo by mutableStateOf(prefs.getBoolean("ink.multiFingerUndo", true))
        private set

    fun updateMultiFingerUndo(on: Boolean) {
        multiFingerUndo = on
        prefs.edit().putBoolean("ink.multiFingerUndo", on).apply()
    }

    /** Draw ▸ Snap to shape: strokes that look like a line, box, oval or polygon become one. */
    var snapToShape by mutableStateOf(prefs.getBoolean("ink.snap", true))
        private set

    fun updateSnapToShape(on: Boolean) {
        snapToShape = on
        prefs.edit().putBoolean("ink.snap", on).apply()
    }

    /** The highlighter's "Straighten lines" (#569): every highlighter stroke comes out straight. */
    var highlighterStraight by mutableStateOf(prefs.getBoolean("ink.highlighterStraight", false))
        private set

    fun updateHighlighterStraight(on: Boolean) {
        highlighterStraight = on
        prefs.edit().putBoolean("ink.highlighterStraight", on).apply()
    }

    /** Shows the "Snap to shape on" hint on entering Draw, the first few times only. */
    /** Whether a tool's start hint is still shown: the first four times for each tool, as the reference does. */
    fun takeToolHint(key: String): Boolean {
        val n = prefs.getInt("hint.$key", 0)
        if (n >= 4) return false
        prefs.edit().putInt("hint.$key", n + 1).apply()
        return true
    }

    /** True once: the first document opened shows the first-run tips (#202). */
    fun takeFirstRunTips(): Boolean {
        if (prefs.getBoolean("tips.seen", false)) return false
        prefs.edit().putBoolean("tips.seen", true).apply()
        return true
    }

    fun takeSnapHint(): Boolean {
        val n = prefs.getInt("ink.snapHints", 0)
        if (n >= 3) return false
        prefs.edit().putInt("ink.snapHints", n + 1).apply()
        return true
    }

    /** Changes the selected pen's width only. */
    fun updateInkWidth(w: Float) = updatePen(inkStyle) { it.copy(width = w) }

    fun updateTextSize(s: Float) {
        textSize = s
        prefs.edit().putFloat("freetext.size", s).apply()
    }

    fun setFillColor(c: Color) {
        fillColor = c.toArgbInt()
        prefs.edit().putInt("fill.color", fillColor).apply()
    }

    fun updateFillTextSize(s: Float) {
        fillTextSize = s.coerceIn(3f, 100f)
        prefs.edit().putFloat("fill.size", fillTextSize).apply()
    }

    /** The author name put on comments (Preferences ▸ Author name). */
    var author: String
        get() = prefs.getString("author", "") ?: ""
        set(v) = prefs.edit().putString("author", v).apply()

    /** Whether the reader has been asked for their name once (the first time they comment). */
    var authorAsked: Boolean
        get() = prefs.getBoolean("authorAsked", false)
        set(v) = prefs.edit().putBoolean("authorAsked", v).apply()
}

/** `#RRGGBB` for the engine's tools. */
fun Color.hex(): String = "#%06X".format(toArgbInt() and 0xFFFFFF)

fun Color.toArgbInt(): Int {
    val a = (alpha * 255f + 0.5f).toInt() and 0xFF
    val r = (red * 255f + 0.5f).toInt() and 0xFF
    val g = (green * 255f + 0.5f).toInt() and 0xFF
    val b = (blue * 255f + 0.5f).toInt() and 0xFF
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

val TextMarkup.styled: StyledTool
    get() = when (this) {
        TextMarkup.Highlight -> StyledTool.Highlight
        TextMarkup.Underline -> StyledTool.Underline
        TextMarkup.Strikethrough -> StyledTool.Strikethrough
        TextMarkup.Squiggly -> StyledTool.Squiggly
    }

/** The engine's comment type for a markup tool. */
val TextMarkup.engineType: String
    get() = when (this) {
        TextMarkup.Highlight -> "highlight"
        TextMarkup.Underline -> "underline"
        TextMarkup.Strikethrough -> "strikeout"
        TextMarkup.Squiggly -> "squiggly"
    }
