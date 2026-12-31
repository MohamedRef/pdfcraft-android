package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.annotation.StringRes
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.appLanguage
import io.github.artcraftandroid.pdfcraft.text as appText
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * A sentence the engine says in English, with a hole such as `{p}` where each value goes, and the
 * same sentence in the app's text, whose `%1$s`, `%2$s` … are those holes in order.
 */
internal class Wording(val pattern: String, @StringRes val text: Int) {
    val holes: List<String> = HOLE.findAll(pattern).map { it.value }.toList()
    private val start = pattern.substringBefore('{')
    private val shape by lazy {
        Regex(pattern.split(HOLE).joinToString("(.*?)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)
    }

    /** How much of the sentence is ours rather than the document's. */
    val ownLength: Int = pattern.replace(HOLE, "").length

    /** What fills each hole when this is the sentence [message] says; null when it is another one. */
    fun values(message: String): List<String>? =
        if (message.startsWith(start)) shape.matchEntire(message)?.groupValues?.drop(1) else null

    /** A number in a sentence is written in the app's digits; one in a name, such as H2 or "5", stays as it is. */
    fun isNumber(hole: Int): Boolean {
        val at = HOLE.findAll(pattern).elementAt(hole).range.first
        return at == 0 || pattern[at - 1] == ' '
    }

    private companion object {
        val HOLE = Regex("""\{\w*\}""")
    }
}

/** The most telling sentence first, so "{property}, written {written}" is tried before a shorter one that would take both as one value. */
private fun wordings(vararg all: Wording): List<Wording> = all.sortedByDescending { it.ownLength }

/** The accessibility checker's sentences (`WORDINGS` in crates/a11y), then what goes in their `{what}`. */
internal val A11Y_SENTENCES = wordings(
    Wording("The security settings don't allow screen readers to read the text", R.string.a11y_find_permission),
    Wording("No page has text: the document appears to be images of pages", R.string.a11y_find_image_only),
    Wording("The document has no tags (structure tree)", R.string.a11y_find_no_tags),
    Wording("The document isn't marked as tagged (MarkInfo Marked)", R.string.a11y_find_not_marked),
    Wording("No document language is set", R.string.a11y_find_no_language),
    Wording("The document has no title", R.string.a11y_find_no_title),
    Wording("The window shows the file name, not the title (Initial View > Show)", R.string.a11y_find_title_hidden),
    Wording("{n} pages and no bookmarks", R.string.a11y_find_no_bookmarks),
    Wording("The document isn't tagged, so none of its content is", R.string.a11y_find_nothing_tagged),
    Wording("Page {p}: {n} untagged content item", R.string.a11y_find_untagged_one),
    Wording("Page {p}: {n} untagged content items", R.string.a11y_find_untagged_many),
    Wording("Form field on page {p} isn't tagged", R.string.a11y_find_field_untagged),
    Wording("{} annotation on page {p} isn't tagged", R.string.a11y_find_annotation_untagged),
    Wording("Page {p} doesn't tab in structure order", R.string.a11y_find_tab_order),
    Wording("Font (unnamed) on page {p} doesn't map its characters to Unicode", R.string.a11y_find_font_unnamed),
    Wording("Font {} on page {p} doesn't map its characters to Unicode", R.string.a11y_find_font),
    Wording("Field \"{}\" on page {p} has no description (tooltip)", R.string.a11y_find_field_description),
    Wording("{ty} element on page {p}: {what}", R.string.a11y_find_element_on_page),
    Wording("{ty} element: {what}", R.string.a11y_find_element),
    Wording("… and {n} more", R.string.a11y_find_more),
    // what is wrong with an element
    Wording("no alternate text", R.string.a11y_what_no_alt),
    Wording("its alternate text is inside another element's and will never be read", R.string.a11y_what_alt_inside),
    Wording("alternate text on an element with no page content", R.string.a11y_what_alt_empty),
    Wording("alternate text hides an annotation inside it", R.string.a11y_what_alt_hides),
    Wording("not in a Table, THead, TBody or TFoot", R.string.a11y_what_not_in_table),
    Wording("not in a TR", R.string.a11y_what_not_in_row),
    Wording("no header cells (TH)", R.string.a11y_what_no_headers),
    Wording("rows have between {min} and {max} columns", R.string.a11y_what_columns),
    Wording("no summary", R.string.a11y_what_no_summary),
    Wording("not in an L (list)", R.string.a11y_what_not_in_list),
    Wording("not in an LI (list item)", R.string.a11y_what_not_in_item),
    Wording("the first heading is an H{n}; headings should not skip levels", R.string.a11y_what_first_heading),
    Wording("H{n} follows an H{d}; headings should not skip levels", R.string.a11y_what_heading_skips),
)

/** What Print readiness finds (crates/engine/src/printcheck.rs). */
internal val PRINT_SENTENCES = wordings(
    Wording("The document has no object graph to measure.", R.string.print_find_nothing),
    Wording("No page has a TrimBox, so bleed can't be measured.", R.string.print_find_no_trim),
    Wording("{n} of {total} pages have no TrimBox, so their bleed can't be measured.", R.string.print_find_some_trim),
    Wording("Page {p} has {mm} mm of bleed past the trim on its tightest side (a press usually wants about 3 mm). Nothing was added.", R.string.print_find_bleed),
    Wording("Image {name} on page {p} is drawn at {ppi} ppi, below {min} for close-up print.", R.string.print_find_ppi_close),
    Wording("Image {name} on page {p} is drawn at {ppi} ppi, below {min}. Enlarging it would not add detail.", R.string.print_find_ppi_low),
    Wording("The output intent ({intents}) is a screen profile. A press condition was not added, because inventing one would retint the file.", R.string.print_find_screen_profile),
    Wording("The resolution of {n} image placement couldn't be measured (its placement matrix is degenerate or not finite).", R.string.print_find_unknown_one),
    Wording("The resolution of {n} image placements couldn't be measured (its placement matrix is degenerate or not finite).", R.string.print_find_unknown_many),
)

/** The PDF/A problems (`WORDINGS` in crates/preflight). */
internal val PDFA_SENTENCES = wordings(
    Wording("The document has no XMP metadata", R.string.pdfa_find_no_xmp),
    Wording("The metadata doesn't identify the file as {}", R.string.pdfa_find_not_identified),
    Wording("The title in the metadata and the document information differ", R.string.pdfa_find_title_differs),
    Wording("The XMP property {property} in metadata stream {object} should have the value type {type}", R.string.pdfa_find_xmp_type),
    Wording("The XMP property {property} in metadata stream {object}, written {written}, should have the value type {type}", R.string.pdfa_find_xmp_type_written),
    Wording("The XMP extension schema {schema} in metadata stream {object} has no {entry} entry", R.string.pdfa_find_schema_no_entry),
    Wording("The XMP extension schema {schema} in metadata stream {object} describes {item} without a {entry} entry", R.string.pdfa_find_schema_item_no_entry),
    Wording("The XMP extension schema {schema} in metadata stream {object} has an empty {entry} entry", R.string.pdfa_find_schema_empty_entry),
    Wording("The XMP extension schema {schema} in metadata stream {object} describes {item} with an empty {entry} entry", R.string.pdfa_find_schema_item_empty),
    Wording("The XMP extension schema container in metadata stream {object} holds no rdf:Bag", R.string.pdfa_find_schema_no_bag),
    Wording("The XMP extension schema container in metadata stream {object} holds {found}, not one rdf:Bag", R.string.pdfa_find_schema_wrong_bag),
    Wording("Metadata stream {object} writes the namespace {namespace} without a prefix, not with {prefix}", R.string.pdfa_find_namespace_bare),
    Wording("Metadata stream {object} writes the namespace {namespace} with the prefix {written}, not {prefix}", R.string.pdfa_find_namespace_prefix),
    Wording("The file doesn't start with a %PDF-1.0 to %PDF-1.7 header line", R.string.pdfa_find_header),
    Wording("The file header isn't followed by a comment of four bytes above 127", R.string.pdfa_find_header_comment),
    Wording("The trailer has no file identifier (ID)", R.string.pdfa_find_no_id),
    Wording("The file identifier (ID) in the trailer isn't two non-empty strings", R.string.pdfa_find_bad_id),
    Wording("The document is encrypted", R.string.pdfa_find_encrypted),
    Wording("An integer is outside the 32-bit range", R.string.pdfa_find_integer),
    Wording("A real number is outside ±3.403 × 10³⁸, or nonzero but within ±1.175 × 10⁻³⁸", R.string.pdfa_find_real),
    Wording("A CMap maps a character code to a CID above 65535", R.string.pdfa_find_cmap),
    Wording("A string is longer than 32767 bytes", R.string.pdfa_find_long_string),
    Wording("A name is longer than 127 bytes", R.string.pdfa_find_long_name),
    Wording("Page {} has a boundary smaller than 3 or larger than 14400 units", R.string.pdfa_find_page_size),
    Wording("Device colour is used, but there is no PDF/A output intent", R.string.pdfa_find_no_intent),
    Wording("Page {} has transparency but no device-independent blending colour space or PDF/A output intent", R.string.pdfa_find_transparency),
    Wording("A graphics state uses the blend mode {}, which ISO 32000-1 doesn't define", R.string.pdfa_find_blend),
    Wording("DeviceCMYK is used: it needs a CMYK output intent (not added automatically)", R.string.pdfa_find_cmyk_needed),
    Wording("DeviceCMYK is used, but the PDF/A output intent isn't a CMYK profile", R.string.pdfa_find_cmyk_wrong),
    Wording("DeviceRGB is used, but the PDF/A output intent isn't an RGB profile", R.string.pdfa_find_rgb_wrong),
    Wording("Separation colour spaces named {} differ in their alternate space or tint transform", R.string.pdfa_find_separation),
    Wording("The spot colour {} of a DeviceN colour space isn't in its Colorants dictionary", R.string.pdfa_find_spot),
    Wording("The document has additional actions (/AA)", R.string.pdfa_find_doc_actions),
    Wording("The document has document-level JavaScript", R.string.pdfa_find_doc_js),
    Wording("A graphics state has a transfer function (TR)", R.string.pdfa_find_tr),
    Wording("A graphics state has a transfer function (TR2) other than Default", R.string.pdfa_find_tr2),
    Wording("A graphics state has a halftone phase (HTP)", R.string.pdfa_find_htp),
    Wording("A halftone has type {}: only types 1 and 5 are allowed", R.string.pdfa_find_halftone_type),
    Wording("A halftone's HalftoneType is missing or isn't an integer", R.string.pdfa_find_halftone_no_type),
    Wording("A halftone has a HalftoneName", R.string.pdfa_find_halftone_name),
    Wording("A halftone has a transfer function, which only a non-primary colorant's halftone may have", R.string.pdfa_find_halftone_transfer),
    Wording("The halftone for the colorant {} has no transfer function", R.string.pdfa_find_colorant_transfer),
    Wording("A graphics state has the rendering intent {}, which isn't a standard one", R.string.pdfa_find_intent_other),
    Wording("A graphics state has a rendering intent that isn't a name", R.string.pdfa_find_intent_bad),
    Wording("The form asks viewers to make appearances (NeedAppearances)", R.string.pdfa_find_need_appearances),
    Wording("Some content could not be read for device colour", R.string.pdfa_find_unread),
    Wording("Page {} has additional actions", R.string.pdfa_find_page_actions),
    Wording("A {} action isn't allowed", R.string.pdfa_find_action),
    Wording("{} annotations aren't allowed", R.string.pdfa_find_annotation),
    Wording("A {} annotation isn't set to print, or is hidden", R.string.pdfa_find_annotation_hidden),
    Wording("A {} annotation has no appearance stream", R.string.pdfa_find_annotation_no_look),
    Wording("A {} annotation has additional actions", R.string.pdfa_find_annotation_actions),
    Wording("A form field has additional actions", R.string.pdfa_find_field_actions),
    Wording("The font {} isn't embedded", R.string.pdfa_find_font),
    Wording("A font isn't embedded", R.string.pdfa_find_font_unnamed),
    Wording("A stream uses LZW compression", R.string.pdfa_find_lzw),
    Wording("A stream refers to an external file", R.string.pdfa_find_external),
    Wording("An image asks to be interpolated", R.string.pdfa_find_interpolate),
    Wording("An image has alternates or OPI information", R.string.pdfa_find_opi),
    Wording("PostScript XObjects aren't allowed", R.string.pdfa_find_postscript),
    Wording("Embedded files must be PDF/A files themselves (use PDF/A-3 for others)", R.string.pdfa_find_embedded_files),
    Wording("An embedded file has no AFRelationship", R.string.pdfa_find_no_relationship),
)

/** [message] in the app's language; as the engine wrote it when it is none of [sentences]. */
internal fun sayInAppLanguage(message: String, sentences: List<Wording>): String {
    for (w in sentences) {
        val values = w.values(message) ?: continue
        val said = values.mapIndexed { i, v ->
            when {
                w.holes[i] == "{what}" -> sayInAppLanguage(v, sentences)
                w.holes[i] == "{name}" -> imageName(v)
                w.isNumber(i) && WHOLE.matches(v) -> digits("%d", v.toInt())
                w.isNumber(i) && DECIMAL.matches(v) -> digits("%.1f", v.toDouble())
                else -> foreign(v)
            }
        }
        return appText(w.text, *said.toTypedArray())
    }
    return message
}

private val WHOLE = Regex("""[0-9]{1,9}""")
private val DECIMAL = Regex("""[0-9]{1,9}\.[0-9]""")
private val OBJECT = Regex("""object ([0-9]{1,9})(?: [0-9]+)?""")

private fun digits(format: String, n: Number): String = String.format(Locale.getDefault(Locale.Category.FORMAT), format, n)

/** The document's own word inside a sentence of ours: kept in one piece, left to right, in Arabic. */
private fun foreign(value: String, language: String = appLanguage()): String = if (language == "ar") "\u2068$value\u2069" else value

/** The width [a] by the height [b], in the order the language reads. */
private fun by(a: String, b: String): String = "$a × $b"

/** An image's own name, or the number of its object when it has none on the page. */
private fun imageName(name: String): String =
    OBJECT.matchEntire(name)?.let { appText(R.string.print_object, digits("%d", it.groupValues[1].toInt())) } ?: foreign(name)

/**
 * The Print readiness report in the app's language, from what `print_readiness` measured. What it
 * found wrong is shown above the report, so it isn't said twice.
 */
internal fun printReport(o: JSONObject): String {
    fun JSONObject.mm(key: String): String = getJSONArray(key).let { by(digits("%.1f", it.getDouble(0)), digits("%.1f", it.getDouble(1))) }
    val comma = appText(R.string.common_list_separator)
    fun JSONArray.names() = (0 until length()).joinToString(comma) { i ->
        getString(i).let { if (it == "unnamed font") appText(R.string.print_font_unnamed) else foreign(it) }
    }
    val lines = mutableListOf<String>()
    val intents = o.array("output_intents")
    lines += if (intents.length() == 0) appText(R.string.print_report_no_intent) else appText(R.string.print_report_intent, intents.names())
    o.array("pages").objects().forEach { p ->
        val page = digits("%d", p.getInt("page"))
        lines += when {
            !p.optBoolean("trim_set") -> appText(R.string.print_report_page, page, p.mm("media_mm"))
            !p.optBoolean("bleed_set") -> appText(R.string.print_report_page_no_bleed, page, p.mm("media_mm"), p.mm("trim_mm"))
            else -> {
                val margins = p.getJSONArray("bleed_margin_mm")
                val tight = (0 until margins.length()).minOf { margins.getDouble(it) }
                appText(R.string.print_report_page_trim, page, p.mm("media_mm"), p.mm("trim_mm"), digits("%.1f", tight))
            }
        }
    }
    o.array("images").objects().forEach { i ->
        val page = digits("%d", i.getInt("page"))
        val ppi = digits("%.0f", i.getDouble("ppi"))
        val px = i.getJSONArray("pixels")
        // an image inside reused graphics comes with no size of its own
        lines += if (px.getInt(0) == 0) appText(R.string.print_report_image_inside, imageName(i.getString("name")), page, ppi)
        else appText(R.string.print_report_image, imageName(i.getString("name")), page, ppi, by(digits("%d", px.getInt(0)), digits("%d", px.getInt(1))), i.mm("size_mm"))
    }
    o.optInt("resolution_unknown").takeIf { it > 0 }?.let { lines += appText(R.string.print_report_unknown, digits("%d", it)) }
    val fonts = o.array("fonts_not_embedded")
    lines += if (fonts.length() == 0) appText(R.string.print_report_fonts_ok) else appText(R.string.print_report_fonts, fonts.names())
    val pdfa = o.array("pdfa_issues").objects()
    lines += if (pdfa.isEmpty()) appText(R.string.print_report_pdfa_ok) else appText(R.string.print_report_pdfa, digits("%d", pdfa.size))
    pdfa.forEach { issue ->
        val said = sayInAppLanguage(issue.optString("message"), PDFA_SENTENCES)
        lines += "- " + if (issue.isNull("page") || issue.optString("message").startsWith("Page ")) said else appText(R.string.print_report_on_page, digits("%d", issue.getInt("page")), said)
    }
    if (o.array("findings").length() == 0) lines += appText(R.string.print_report_checks_ok)
    lines += appText(R.string.print_report_not_checked)
    return lines.joinToString("\n")
}

private fun JSONObject.array(key: String): JSONArray = optJSONArray(key) ?: JSONArray()
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
