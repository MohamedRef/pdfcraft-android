package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.shadow
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.ToolJob
import io.github.artcraftandroid.pdfcraft.engine.PdfTextStyle
import io.github.artcraftandroid.pdfcraft.engine.SuggestedHeading
import io.github.artcraftandroid.pdfcraft.engine.headingDepthChoices
import io.github.artcraftandroid.pdfcraft.engine.headingLevels
import io.github.artcraftandroid.pdfcraft.engine.withHeadingDepth
import io.github.artcraftandroid.pdfcraft.engine.headingsUpToLevel
import io.github.artcraftandroid.pdfcraft.engine.suggestedHeadings
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.JOB_WATCH_MS
import io.github.artcraftandroid.pdfcraft.ui.JobLine
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetBackHeader
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.stylesLine
import io.github.artcraftandroid.pdfcraft.ui.suggestLine
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Suggest headings' list as the reader left it to look at a heading in the PDF (#935): the
 * suggestion, the ticks, the Levels choice, which headings are open (#940) and where the list
 * was scrolled, for the document [generation] it was made for.
 */
internal data class HeadingsReview(
    val generation: ULong,
    val headings: List<SuggestedHeading>,
    val kept: Set<Int>,
    val levelsChosen: Int,
    val part: Pair<Int, Int>?,
    val firstItem: Int,
    val firstItemOffset: Int,
    val expanded: Set<Int> = emptySet(),
)

/**
 * Deliberately opt-in: text_styles and bookmark_suggest can read the first 5,000 pages. No work on
 * PDF opening; each runs only when its button is tapped, and adds nothing until the reader confirms.
 */
@Composable
internal fun TextStylesSheet(vm: AppViewModel, doc: OpenDocument) {
    val scope = rememberCoroutineScope()
    val generation = doc.info.generation
    // Back from a heading the reader looked at (#935): the list as it was, once.
    val restored = remember(doc.id) { doc.controller.headingsReview?.takeIf { it.generation == generation } }
    LaunchedEffect(doc.id) { doc.controller.headingsReview = null }
    val back = restored?.takeIf { it.generation == generation }
    val listState = rememberLazyListState(restored?.firstItem ?: 0, restored?.firstItemOffset ?: 0)
    var styles by remember(doc.id, generation) { mutableStateOf<List<PdfTextStyle>?>(null) }
    var selected by remember(doc.id, generation) { mutableStateOf<List<Int>>(emptyList()) }
    var loadedGeneration by remember(doc.id) { mutableStateOf(back?.generation) }
    var loading by remember(doc.id) { mutableStateOf(false) }
    var failed by remember(doc.id, generation) { mutableStateOf(false) }
    // Analyze's run (#723): its job says the page being read, and Cancel, or the sheet closing,
    // stops the engine at its next page.
    var running by remember(doc.id) { mutableStateOf<ToolJob?>(null) }
    var line by remember(doc.id) { mutableStateOf<JobLine?>(null) }
    var stopAsked by remember(doc.id) { mutableStateOf(false) }
    var stopped by remember(doc.id, generation) { mutableStateOf(false) }
    // Suggest headings (upstream 0.23's suggested outline): the headings found, flattened with
    // their depth, and which of them the reader keeps (all, at first).
    var suggestion by remember(doc.id, generation) { mutableStateOf(back?.headings) }
    var kept by remember(doc.id, generation) { mutableStateOf(back?.kept ?: emptySet()) }
    var suggestedPart by remember(doc.id, generation) { mutableStateOf(back?.part) }
    // The Levels menu (#933): 0 is all levels, n is levels 1 to n, -1 is the reader's own ticks.
    var levelsChosen by remember(doc.id, generation) { mutableStateOf(back?.levelsChosen ?: 0) }
    var levelsMenu by remember(doc.id) { mutableStateOf(false) }
    // The list folds like the contents' tree (#940, the same OutlineTree rules): the headings in
    // [expanded] show what is under them. All are open when a suggestion arrives.
    var expanded by remember(doc.id, generation) { mutableStateOf(back?.expanded ?: emptySet()) }
    // The heading whose level menu is open (#947), -1 for none.
    var levelMenuFor by remember(doc.id, generation) { mutableStateOf(-1) }
    var runningTool by remember(doc.id) { mutableStateOf("text_styles") }
    DisposableEffect(doc.id) { onDispose { running?.cancel() } }
    // Changing generation invalidates the list and selection above. A running analysis also
    // compares its captured generation before publishing or enabling an edit.
    LaunchedEffect(doc.id, generation) { if (back == null) loadedGeneration = null }
    val canAnalyze = vm.document === doc && doc.info.allowsCopying && doc.info.readOnlyReason == null
    val canEdit = canAnalyze && doc.writable && !doc.info.signed && doc.info.allowsAssembly

    PdfSheet(onDismiss = { doc.controller.sheet = ViewerSheet.None }, maxHeightFraction = 0.85f, fill = true) {
        SheetBackHeader(stringResource(R.string.text_styles_title), onBack = { doc.controller.sheet = ViewerSheet.Bookmarks })
        Text(stringResource(R.string.text_styles_explanation), color = pdfColors.textSecondary,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
        Text(stringResource(R.string.text_styles_scope), color = pdfColors.textSecondary,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        Text(stringResource(R.string.text_styles_suggest_hint), color = pdfColors.textSecondary,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        // Both run only when tapped (the owner's rule: never on opening, it can load the device),
        // with the page being read, and Cancel.
        fun run(tool: String, lineOf: (String, Int, Int) -> JobLine?, publish: (JSONObject) -> Unit) {
            scope.launch {
                loading = true
                failed = false
                stopped = false
                stopAsked = false
                styles = null
                suggestion = null
                selected = emptyList()
                kept = emptySet()
                loadedGeneration = null
                runningTool = tool
                val job = ToolJob()
                running = job
                val watching = launch {
                    while (true) {
                        val p = job.progress()
                        if (p.steps > 0uL) line = lineOf(p.stage, p.done.toInt(), p.total.toInt())
                        delay(JOB_WATCH_MS)
                    }
                }
                val started = System.nanoTime()
                var outcome = "failed"
                try {
                    val engine = checkNotNull(vm.engine)
                    val result = engine.tool(tool, mapOf("doc" to doc.id), job)
                    outcome = "finished"
                    check(vm.document === doc && doc.info.generation == generation)
                    publish(result)
                    loadedGeneration = generation
                } catch (e: CancellationException) {
                    if (outcome != "finished") outcome = "stopped"
                    throw e
                } catch (_: Exception) {
                    if (outcome != "finished" && job.isCancelled()) {
                        outcome = "stopped"
                        stopped = true
                    } else {
                        failed = true
                    }
                } finally {
                    watching.cancel()
                    val p = job.progress()
                    vm.jobEnd(tool, doc, outcome, started, doc.info.fileSize.toLong(), doc.pageCount,
                        p.stage, p.done.toInt(), p.total.toInt(), p.percent.toInt())
                    running = null
                    line = null
                    loading = false
                }
            }
        }
        Column {
            TextButton(enabled = canAnalyze && !loading, onClick = {
                run("text_styles", ::stylesLine) { result ->
                    val rows = result.getJSONArray("styles")
                    // The pinned native engine already returns at most 200 styles.
                    styles = (0 until rows.length()).map { i ->
                        val row = rows.getJSONObject(i)
                        PdfTextStyle(row.getString("font"), row.getDouble("size"), row.getBoolean("bold"),
                            row.getBoolean("italic"), row.getInt("lines"), row.getInt("pages"), row.getString("sample"))
                    }
                }
            }) { Text(stringResource(R.string.text_styles_scan)) }
            TextButton(enabled = canAnalyze && !loading, onClick = {
                run("bookmark_suggest", ::suggestLine) { result ->
                    val found = suggestedHeadings(result)
                    suggestion = found
                    kept = found.indices.toSet()
                    levelsChosen = 0
                    expanded = outlineAllParents(found.map { it.depth })
                    val read = result.optInt("pages_read", 0)
                    val pages = result.optInt("pages", 0)
                    suggestedPart = if (result.optBoolean("truncated", false) && read in 1 until pages) read to pages else null
                }
            }) { Text(stringResource(R.string.text_styles_suggest)) }
        }
        if (!canAnalyze || !canEdit) {
            Text(stringResource(R.string.text_styles_unavailable), color = pdfColors.textSecondary,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        }
        // Levels and Open all / Fold all sit above the list, not in it (#940): they stay in sight
        // however far the reader scrolls, and after coming back from a heading (#935).
        val shown = suggestion?.takeIf { !loading && !stopped && !failed && it.isNotEmpty() }.orEmpty()
        val depths = remember(shown) { shown.map { it.depth } }
        val parents = remember(depths) { outlineAllParents(depths) }
        val rows = remember(depths, expanded) { outlineVisible(depths, expanded) }
        val levels = headingLevels(shown)
        if (levels > 1) {
            val found = shown
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // Tick by level instead of row by row: a long book suggests thousands.
                val counts = (1..levels).map { n -> found.count { it.depth < n } }
                Box(Modifier.weight(1f)) {
                    TextButton(enabled = canEdit, onClick = { levelsMenu = true }) {
                        Text(when {
                            levelsChosen < 0 -> stringResource(R.string.text_styles_levels_custom, kept.size)
                            levelsChosen == 0 || levelsChosen >= levels -> stringResource(R.string.text_styles_levels_all, found.size)
                            levelsChosen == 1 -> stringResource(R.string.text_styles_levels_one, counts[0])
                            else -> stringResource(R.string.text_styles_levels_up_to, levelsChosen, counts[levelsChosen - 1])
                        } + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(expanded = levelsMenu, onDismissRequest = { levelsMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.text_styles_levels_all, found.size)) }, onClick = {
                            levelsMenu = false; levelsChosen = 0; kept = found.indices.toSet()
                        })
                        for (n in 1 until levels) {
                            DropdownMenuItem(text = {
                                Text(if (n == 1) stringResource(R.string.text_styles_levels_one, counts[0])
                                    else stringResource(R.string.text_styles_levels_up_to, n, counts[n - 1]))
                            }, onClick = { levelsMenu = false; levelsChosen = n; kept = headingsUpToLevel(found, n) })
                        }
                    }
                }
                // One tap folds every heading to its top level, or opens them all again.
                val allOpen = expanded.containsAll(parents)
                TextButton(onClick = { expanded = if (allOpen) emptySet() else parents }) {
                    Text(stringResource(if (allOpen) R.string.text_styles_fold_all else R.string.text_styles_open_all), maxLines = 1)
                }
            }
        }
        LazyColumn(Modifier.weight(1f), state = listState) {
            when {
                loading -> item {
                    Column(Modifier.padding(18.dp)) {
                        Text(line?.let { stringResource(it.res, *it.args.toTypedArray()) }
                            ?: stringResource(if (runningTool == "bookmark_suggest") R.string.text_styles_suggesting else R.string.text_styles_loading))
                        val job = running
                        if (job != null) {
                            TextButton(enabled = !stopAsked, onClick = { stopAsked = true; job.cancel() }) {
                                Text(stringResource(if (stopAsked) R.string.busy_cancelling else R.string.common_cancel))
                            }
                        }
                    }
                }
                stopped -> item {
                    Text(stringResource(if (runningTool == "bookmark_suggest") R.string.text_styles_suggest_stopped else R.string.text_styles_stopped),
                        modifier = Modifier.padding(18.dp))
                }
                failed -> item {
                    Text(stringResource(if (runningTool == "bookmark_suggest") R.string.text_styles_suggest_failed else R.string.text_styles_failed),
                        modifier = Modifier.padding(18.dp))
                }
                suggestion?.isEmpty() == true -> item { Text(stringResource(R.string.text_styles_suggest_empty), modifier = Modifier.padding(18.dp)) }
                suggestion != null -> {
                    suggestedPart?.let { (read, pages) ->
                        item {
                            Text(stringResource(R.string.text_styles_suggest_truncated, read, pages), color = pdfColors.textSecondary,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
                        }
                    }
                    val found = suggestion.orEmpty()
                    items(rows, key = { it }) { index ->
                        val heading = found[index]
                        val on = index in kept
                        val parent = index in parents
                        val open = index in expanded
                        // The chevron folds or opens everything under the heading (#940); the box
                        // ticks it; the title and page open it in the PDF (#935), and the chip
                        // there brings the list back as it is now.
                        Row(Modifier.fillMaxWidth().padding(start = (outlineIndentDp(heading.depth)).dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (parent) {
                                BarIcon(
                                    if (open) LucideIcons.ChevronDown else LucideIcons.ChevronRight,
                                    stringResource(if (open) R.string.sheet_collapse_entry else R.string.sheet_expand_entry, heading.title.take(256)),
                                    { expanded = outlineToggled(depths, expanded, index) }, size = 48.dp, iconSize = 20.dp,
                                )
                            } else {
                                Spacer(Modifier.width(48.dp))
                            }
                            Checkbox(checked = on, enabled = canEdit, onCheckedChange = {
                                kept = if (on) kept - index else kept + index
                                levelsChosen = -1
                            })
                            Row(Modifier.weight(1f).clickable(enabled = heading.page != null, role = Role.Button) {
                                val page = heading.page ?: return@clickable
                                doc.controller.headingsReview = HeadingsReview(generation, found, kept, levelsChosen, suggestedPart,
                                    listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, expanded)
                                doc.controller.rememberJump(doc.viewer)
                                vm.goToHeading(doc, (page - 1).coerceIn(0, doc.pageCount - 1), heading.title, null)
                                doc.controller.sheet = ViewerSheet.None
                            }.padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(heading.title.take(256).ifBlank { "…" }, color = pdfColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (heading.depth == 0) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f))
                                heading.page?.let {
                                    Text(stringResource(R.string.text_styles_heading_page, it), color = pdfColors.accent,
                                        modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                            // The heading's level, to move it up or down before adding (#947): what
                            // is under it moves with it, so the tree keeps its shape.
                            Box {
                                val change = stringResource(R.string.text_styles_change_level, heading.title.take(256), heading.depth + 1)
                                TextButton(enabled = canEdit, onClick = { levelMenuFor = index },
                                    modifier = Modifier.semantics { contentDescription = change }) {
                                    Text(stringResource(R.string.text_styles_heading_level_short, heading.depth + 1) + " ▾", maxLines = 1)
                                }
                                DropdownMenu(expanded = levelMenuFor == index, onDismissRequest = { levelMenuFor = -1 }) {
                                    for (d in headingDepthChoices(found, index)) {
                                        DropdownMenuItem(text = {
                                            Text(stringResource(R.string.text_styles_level, d + 1),
                                                fontWeight = if (d == heading.depth) FontWeight.Bold else FontWeight.Normal)
                                        }, onClick = {
                                            levelMenuFor = -1
                                            val moved = withHeadingDepth(found, index, d)
                                            if (moved !== found) {
                                                suggestion = moved
                                                // a chosen level no longer matches the ticks once levels move
                                                if (levelsChosen > 0) levelsChosen = -1
                                                // keep the moved heading and what is under it in sight
                                                val depthsNow = moved.map { it.depth }
                                                expanded = expanded + outlineAncestors(depthsNow, index) +
                                                    (if (outlineHasChildren(depthsNow, index)) setOf(index) else emptySet())
                                            }
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                styles?.isEmpty() == true -> item { Text(stringResource(R.string.text_styles_empty), modifier = Modifier.padding(18.dp)) }
                else -> {
                    itemsIndexed(styles.orEmpty()) { index, style ->
                        val level = selected.indexOf(index) + 1
                        val enabled = !loading && canEdit && (level > 0 || selected.size < 9)
                        Row(Modifier.fillMaxWidth().toggleable(value = level > 0, enabled = enabled, role = Role.Checkbox) {
                            selected = if (level > 0) selected - index else selected + index
                        }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = level > 0, onCheckedChange = null, enabled = enabled)
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                Text(stringResource(R.string.text_styles_description, style.font.take(256), style.size.toString(), style.lines, style.pages),
                                    color = pdfColors.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(style.sample.take(256), color = pdfColors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
                                    fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal)
                                if (level > 0) Text(stringResource(R.string.text_styles_level, level), color = pdfColors.accent)
                            }
                        }
                    }
                }
            }
        }
        val found = suggestion
        if (found != null) {
            TextButton(enabled = canEdit && !loading && vm.tools.busy == null && kept.isNotEmpty() && loadedGeneration == generation, onClick = {
                vm.tools.addSuggestedBookmarks(doc, generation, found.filterIndexed { i, _ -> i in kept })
            }) { Text(stringResource(R.string.text_styles_add_headings, kept.size)) }
        } else {
            TextButton(enabled = canEdit && !loading && vm.tools.busy == null && selected.isNotEmpty() && loadedGeneration == generation, onClick = {
                val chosen = styles ?: return@TextButton
                vm.tools.createStyleBookmarks(doc, generation, selected.map { chosen[it] })
            }) { Text(stringResource(R.string.text_styles_create)) }
        }
    }
}

/**
 * "‹ Suggested headings" (#935), above the jump chip while the reader looks at a suggested heading
 * in the PDF: reopens the list as it was. × lets the suggestion go.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.HeadingsReviewChip(doc: OpenDocument, bottom: androidx.compose.ui.unit.Dp) {
    val ctl = doc.controller
    val review = ctl.headingsReview ?: return
    if (ctl.sheet != ViewerSheet.None) return
    if (review.generation != doc.info.generation) {
        // An edit since then: the suggestion no longer matches the document.
        LaunchedEffect(review) { ctl.headingsReview = null }
        return
    }
    val c = pdfColors
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 64.dp)
            .shadow(3.dp, shape).background(c.surface, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clickable(role = Role.Button) { ctl.sheet = ViewerSheet.TextStyles }
                .heightIn(min = 40.dp).padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(LucideIcons.ChevronLeft, null, tint = c.accent, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.text_styles_back_to_suggestions), color = c.accent)
        }
        Box(Modifier.width(1.dp).height(24.dp).background(c.divider))
        Box(
            Modifier.clickable(role = Role.Button) { ctl.headingsReview = null }.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(LucideIcons.X, stringResource(R.string.text_styles_close_suggestions), tint = c.textSecondary, modifier = Modifier.size(18.dp))
        }
    }
}
