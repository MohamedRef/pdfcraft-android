package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.text.TextUtils
import android.view.View
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.appLanguage
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.text as appText
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun a11yCategoryTitle(id: String): Int? = when (id) {
    "document" -> R.string.a11y_cat_document
    "page_content" -> R.string.a11y_cat_page_content
    "forms" -> R.string.a11y_cat_forms
    "alternate_text" -> R.string.a11y_cat_alternate_text
    "tables" -> R.string.a11y_cat_tables
    "lists" -> R.string.a11y_cat_lists
    "headings" -> R.string.a11y_cat_headings
    else -> null
}

internal fun a11yStatusTitle(id: String): Int = when (id) {
    "failed" -> R.string.a11y_status_failed
    "manual" -> R.string.a11y_status_manual
    "passed" -> R.string.a11y_status_passed
    else -> R.string.a11y_status_skipped
}

/**
 * The accessibility report as a web page of its own in the app's language, right to left in Arabic:
 * the summary, then each category's rules with their status, what they ask for and everything found.
 * The engine's `accessibility_report` writes the same page, but only in English.
 */
internal fun accessibilityReport(fileName: String, rules: List<A11yRule>, date: Date = Date()): String = buildString {
    fun say(id: Int) = esc(appText(id))
    val language = appLanguage()
    val rtl = TextUtils.getLayoutDirectionFromLocale(Locale.forLanguageTag(language)) == View.LAYOUT_DIRECTION_RTL
    fun count(status: String) = rules.count { it.status == status }
    append("<!doctype html>\n<html lang=\"$language\" dir=\"${if (rtl) "rtl" else "ltr"}\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>${say(R.string.a11y_report_title)}</title>\n<style>\n$STYLE\n</style></head><body>\n")
    append("<h1>${say(R.string.a11y_report_title)}</h1>\n")
    append("<p>${say(R.string.a11y_report_file)}: <b><bdi>${esc(fileName)}</bdi></b><br>")
    append("${say(R.string.a11y_report_made)}: ${esc(DateFormat.getDateInstance(DateFormat.LONG, Locale.getDefault(Locale.Category.FORMAT)).format(date))}</p>\n")
    append("<h2>${say(R.string.a11y_report_result)}</h2>\n<p>")
    append(say(if (count("failed") > 0) R.string.a11y_report_problems else if (count("manual") > 0) R.string.a11y_report_manual else R.string.a11y_report_fine))
    append("</p>\n<ul>\n")
    for (s in listOf("failed", "manual", "passed", "skipped")) append("<li>${say(a11yStatusTitle(s))}: ${localNumber(count(s))}</li>\n")
    append("</ul>\n<h2>${say(R.string.a11y_report_details)}</h2>\n")
    for ((category, inIt) in rules.groupBy { it.category }) {
        append("<h3>${a11yCategoryTitle(category)?.let(::say) ?: esc(category)}</h3>\n<table><tr>")
        for (h in listOf(R.string.a11y_report_rule, R.string.a11y_report_status, R.string.a11y_report_description)) append("<th scope=\"col\">${say(h)}</th>")
        append("</tr>\n")
        for (r in inIt) {
            append("<tr><td>${a11yRuleTitle(r.rule)?.let(::say) ?: esc(r.name)}</td><td class=\"${esc(r.status)}\">${say(a11yStatusTitle(r.status))}</td>")
            append("<td>${a11yRuleDescription(r.rule)?.let(::say).orEmpty()}")
            if (r.findings.isNotEmpty()) {
                append("<ul>")
                for (f in r.findings) append("<li>${esc(sayInAppLanguage(f.message, A11Y_SENTENCES))}</li>")
                append("</ul>")
            }
            append("</td></tr>\n")
        }
        append("</table>\n")
    }
    append("</body></html>\n")
}

private const val STYLE = "body{font:14px/1.45 system-ui,sans-serif;margin:24px;color:#1d1d1f}h1{font-size:22px}h2{font-size:17px;margin-top:28px}" +
    "table{border-collapse:collapse;width:100%}th,td{border:1px solid #ccc;padding:6px 8px;text-align:start;vertical-align:top}" +
    "th{background:#f2f2f2}.failed{color:#b3261e;font-weight:600}.passed{color:#1e7b34}ul{margin:4px 0 0;padding-inline-start:18px}"

private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
