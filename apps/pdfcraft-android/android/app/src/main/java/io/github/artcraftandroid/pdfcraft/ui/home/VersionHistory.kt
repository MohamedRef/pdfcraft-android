package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One published release: its version, the day it came out, and the release before it, if there is one. */
internal data class PastRelease(val version: String, val date: LocalDate, val previous: String?) {
    val pageUrl: String get() = "$APP_REPO/releases/tag/v$version"
    val sourceUrl: String get() = "$APP_REPO/tree/v$version"
    /** Every code change since the release before; null for the first one listed. */
    val changesUrl: String? get() = previous?.let { "$APP_REPO/compare/v$it...v$version" }

    /** The version as every build is shown, "version (versionCode)", with [abi]'s versionCode. */
    fun label(abi: ReleaseAbi): String = updateVersionBase(version)?.let { "$version (${it * 10L + abi.digit})" } ?: version
}

/** The releases of docs/releases/dates.txt ("version date" lines, newest first; # starts a comment). */
internal fun parseReleaseDates(text: String): List<PastRelease> {
    val rows = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.mapNotNull { line ->
        val parts = line.split(' ')
        val date = parts.getOrNull(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        parts[0] to date
    }.toList()
    return rows.mapIndexed { i, (version, date) -> PastRelease(version, date, rows.getOrNull(i + 1)?.first) }
}

/** The release notes built into the app (docs/releases, copied by app/build.gradle.kts), so they show offline. */
private object BundledNotes {
    private const val DIR = "release-notes"

    suspend fun releases(context: Context): List<PastRelease> = parseReleaseDates(read(context, "dates.txt"))

    suspend fun notes(context: Context, version: String): List<UpdateNoteSection> = updateNoteSections(read(context, "$version.md"))

    private suspend fun read(context: Context, name: String): String = withContext(Dispatchers.IO) {
        runCatching { context.assets.open("$DIR/$name").bufferedReader().use { it.readText() } }.getOrDefault("")
    }
}

private const val FIRST_SHOWN = 8

/**
 * Every release up to the installed one on a timeline, newest first. Tapping one opens what
 * changed in it, with links to its release page, its source and its code changes on GitHub.
 */
@Composable
internal fun VersionHistory(installedVersion: String) {
    val context = LocalContext.current
    val leave = rememberLeaving()
    // the newest release starts open, so its notes come with the list: arriving after it, they would
    // push the rows down under a finger already on one
    val loaded by produceState<Pair<List<PastRelease>, List<UpdateNoteSection>>?>(null) {
        val all = BundledNotes.releases(context)
        value = all to (all.firstOrNull()?.let { BundledNotes.notes(context, it.version) } ?: emptyList())
    }
    val (releases, newestNotes) = loaded ?: return
    if (releases.isEmpty()) return
    val abi = remember { runCatching { releaseAbi(installedVersionCode(context)) }.getOrNull() ?: ReleaseAbi.ARM64 }
    var showAll by rememberSaveable { mutableStateOf(false) }
    // the newest starts open; "" once the person closes it
    var openVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openVersion ?: releases.first().version

    SettingsHeader(stringResource(R.string.history_title))
    val shown = if (showAll) releases else releases.take(FIRST_SHOWN)
    shown.forEachIndexed { i, release ->
        ReleaseRow(
            release, release.label(abi), installed = release.version == installedVersion, open = release.version == open,
            first = i == 0, last = i == shown.lastIndex, readyNotes = newestNotes.takeIf { i == 0 }, leave = leave,
        ) { openVersion = if (release.version == open) "" else release.version }
    }
    if (!showAll && releases.size > FIRST_SHOWN) {
        SettingsRow(stringResource(R.string.history_show_all, releases.size), { showAll = true }, icon = LucideIcons.ChevronDown)
    }
    SettingsRow(stringResource(R.string.history_all_on_github), { leave("$APP_REPO/releases") }, icon = LucideIcons.History, trailing = { LinkOut() })
}

@Composable
private fun ReleaseRow(
    release: PastRelease, label: String, installed: Boolean, open: Boolean, first: Boolean, last: Boolean,
    readyNotes: List<UpdateNoteSection>?, leave: (String) -> Unit, onToggle: () -> Unit,
) {
    val c = pdfColors
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val date = remember(release, locale) { release.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)) }
    val state = stringResource(if (open) R.string.history_open else R.string.history_closed)
    Column(
        Modifier.fillMaxWidth().drawBehind {
            // the timeline: a dot beside each version, filled when open, and a line joining them
            val inset = 28.dp.toPx()
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - inset else inset
            val y = 24.dp.toPx()
            val r = 5.dp.toPx()
            if (!first) drawLine(c.divider, Offset(x, 0f), Offset(x, y - r), 2.dp.toPx())
            if (!last) drawLine(c.divider, Offset(x, y + r), Offset(x, size.height), 2.dp.toPx())
            if (open) drawCircle(c.accent, r, Offset(x, y)) else drawCircle(c.accent, r - 1.dp.toPx(), Offset(x, y), style = Stroke(2.dp.toPx()))
        },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onToggle).semantics { stateDescription = state }
                .padding(start = 48.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (installed) {
                        Text(
                            stringResource(R.string.history_installed), color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.accent.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(date, color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
            }
            Icon(if (open) LucideIcons.ChevronUp else LucideIcons.ChevronDown, null, tint = c.icon, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        }
        if (open) {
            val sections by produceState(readyNotes, release.version) { if (readyNotes == null) value = BundledNotes.notes(context, release.version) }
            Column(
                Modifier.fillMaxWidth().padding(start = 48.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                sections?.let { ReleaseNotes(it, release.version, leave) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinkChip(stringResource(R.string.history_release_page), LucideIcons.Tag) { leave(release.pageUrl) }
                    LinkChip(stringResource(R.string.history_source), LucideIcons.CodeXml) { leave(release.sourceUrl) }
                    release.changesUrl?.let { url -> LinkChip(stringResource(R.string.history_code_changes), LucideIcons.GitCompare) { leave(url) } }
                }
            }
        }
    }
}

/** A link to GitHub as a small outlined button. */
@Composable
private fun LinkChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    val c = pdfColors
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.heightIn(min = 48.dp).clip(shape).border(1.dp, c.divider, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(label, color = c.text, fontSize = 14.sp)
    }
}

/**
 * A release's changes under their headings, shared by the update card and the version history:
 * three per heading until all are asked for, with the known limits apart. [key] names the release.
 */
@Composable
internal fun ReleaseNotes(sections: List<UpdateNoteSection>, key: Any, onLink: (String) -> Unit) {
    val c = pdfColors
    var showAll by rememberSaveable(key) { mutableStateOf(false) }
    var showLimits by rememberSaveable(key) { mutableStateOf(false) }
    for (section in sections) {
        val limits = section.title == KNOWN_LIMITS
        if (limits && !showLimits) continue
        Text(stringResource(updaterSectionTitle(section.title)), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
        // the notes are written in English, so they read left to right in every language
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            for (entry in if (showAll || limits) section.entries else section.entries.take(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("•", color = c.accent, fontSize = 14.sp)
                    Text(entry.annotated(c.accent, onLink), color = c.text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (sections.any { it.title != KNOWN_LIMITS && it.entries.size > 3 }) {
        TextButton(onClick = { showAll = !showAll }) {
            Text(stringResource(if (showAll) R.string.updater_show_less else R.string.updater_show_all), color = c.accent)
        }
    }
    if (sections.any { it.title == KNOWN_LIMITS }) {
        TextButton(onClick = { showLimits = !showLimits }) {
            Text(stringResource(if (showLimits) R.string.updater_hide_limits else R.string.updater_read_limits), color = c.accent)
        }
    }
}
