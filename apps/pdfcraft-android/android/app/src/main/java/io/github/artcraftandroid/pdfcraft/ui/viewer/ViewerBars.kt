package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.BarDivider
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.Inter
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfColors
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.repeatWhileHeld
import kotlinx.coroutines.flow.first

/** The viewer's top bar height (the reference's: 56 dp). */
val TopBarHeight = 57.dp

/** The bottom quick toolbar's height (the reference's: 70 dp). */
val BottomBarHeight = 70.dp

/** The Contents button of the top bar, for layout tests (#647). */
const val TOP_BAR_CONTENTS_TAG = "top_bar_contents"

/** The place the top bars give their back button: its 46 dp target with 3 dp either side (#706: was 56 dp). */
private val TopBarBackWidth = 52.dp

/**
 * The top bar in plain viewing: back, the document's name with its save state under it (#525),
 * then Undo, Contents (#647), Find, Share and More. On a window too narrow to hold them all
 * beside the name, Share's place goes to Contents and Share is in More ([showShare]). Read aloud starts from More tools, the bottom bar or the
 * selection menu; while it reads, a divider and its switch (to stop it) follow Back. With a tool active the back arrow becomes the hand tool, the switch goes, and Undo
 * and Redo take fixed slots, disabled while there is nothing to undo or redo.
 *
 * Every button keeps its 46 dp; the name has the rest (#706): no padding around it beyond its
 * tap area's own, Back's place only 3 dp wider than Back, a 4 dp gap after More. On a 384 dp
 * phone that is 136 dp for its letters, 112 dp at 360 dp.
 */
@Composable
fun ViewerTopBar(
    toolActive: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    readingAloud: Boolean,
    onReadAloud: () -> Unit,
    onSearch: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onMore: () -> Unit,
    moreOpen: Boolean,
    activeTool: QuickTool? = null,
    activeMarkup: TextMarkup? = null,
    /** What Undo and Redo would take back or bring back, for their menu. */
    undoLabel: String? = null,
    redoLabel: String? = null,
    /** Saved, Saving…, Unsaved changes or Kept in PdfCraft, under the document's name (#190). */
    saveState: SaveState? = null,
    onSaveState: () -> Unit = {},
    /** The document's name, always on the bar in plain viewing (#525); a tap opens File details. */
    docName: String? = null,
    onDocName: () -> Unit = {},
    /** A double tap on the name renames the file (#912); null where it can't be renamed from here. */
    onDocRename: (() -> Unit)? = null,
    /** Bookmarks & contents, one tap from the reading page (#647); null leaves the button out. */
    onContents: (() -> Unit)? = null,
    contentsOpen: Boolean = false,
    /** False where the bar has no room for Share beside Contents: Share is then a row of More. */
    showShare: Boolean = true,
    /** Whether the last Undo or Redo is done, so a held button may repeat (#931). */
    undoReady: () -> Boolean = { true },
    onReader: (() -> Unit)? = null,
    onTypography: (() -> Unit)? = null,
) {
    val c = pdfColors
    Row(
        Modifier.fillMaxWidth().height(TopBarHeight).background(c.surface).drawBehind {
            val line = 1.dp.toPx()
            drawRect(c.divider, Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line))
        }.padding(bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(TopBarBackWidth), contentAlignment = Alignment.Center) {
            if (toolActive) {
                // 5% smaller than the bar's other icons: the hand is wide (owner, 2026-12-11)
                BarIcon(LucideIcons.Hand, stringResource(R.string.viewer_hand_tool), onBack, iconSize = 22.8.dp)
            } else {
                BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), onBack, iconSize = 27.dp)
            }
        }
        if (activeTool == QuickTool.Edit) {
            Box(Modifier.weight(1f)) { ActiveToolBadge(activeTool) }
            UndoMenuButton(canUndo, canRedo, onUndo, onRedo, undoLabel, redoLabel, undoReady)
            Spacer(Modifier.width(10.dp))
            return@Row
        }
        if (!toolActive && readingAloud) {
            BarDivider(height = 24.dp)
            Spacer(Modifier.width(14.dp))
            // only while reading: the owner moved Read aloud out of the bar (#525)
            ReadAloudSwitch(readingAloud, onReadAloud)
            Spacer(Modifier.width(6.dp))
        }
        // no padding of its own (#706): the name's tap area keeps 4 dp from Back and from Undo
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (toolActive) activeTool?.let { ActiveToolBadge(it, activeMarkup) }
            else DocNameAndState(docName, onDocName, onDocRename, saveState.takeIf { !readingAloud }, onSaveState)
        }
        // while reading aloud the bar holds only back and the switch, as the reference's
        if (readingAloud && !toolActive) {
            Spacer(Modifier.width(10.dp))
            return@Row
        }
        // Fixed slots: Undo and Redo are always there, disabled when there is nothing to take
        // back, so Search, Share and More never slide under the finger (#189).
        if (toolActive) {
            // held, they keep going until there is nothing left, then dim (#931)
            BarIcon(LucideIcons.Undo2, stringResource(R.string.common_undo), onUndo, enabled = canUndo, repeatWhenReady = undoReady,
                onHoldEnded = { steps, ended, pointer -> logUndoHold("undo", steps, ended, pointer) })
            BarIcon(LucideIcons.Redo2, stringResource(R.string.common_redo), onRedo, enabled = canRedo, repeatWhenReady = undoReady,
                onHoldEnded = { steps, ended, pointer -> logUndoHold("redo", steps, ended, pointer) })
        } else if (onReader != null && (onTypography != null || (!canUndo && !canRedo))) {
            val reading = onTypography != null
            BarIcon(LucideIcons.BookOpenText, stringResource(if (reading) R.string.reader_original else R.string.reader_flow), onReader, selected = reading)
        } else {
            UndoMenuButton(canUndo, canRedo, onUndo, onRedo, undoLabel, redoLabel, undoReady)
        }
        // Contents is for reading: with a tool active the bar holds Undo and Redo instead
        // The reader also has a full-width index button in the footer. Leave room for the
        // filename on compact screens and when Android's text size is increased.
        val config = androidx.compose.ui.platform.LocalConfiguration.current
        val useFooter = onTypography != null && config.screenWidthDp < 282 + 72 * config.fontScale
        if (onContents != null && !toolActive && !useFooter) {
            BarIcon(LucideIcons.List, stringResource(R.string.sheet_bookmarks_contents), onContents, modifier = Modifier.testTag(TOP_BAR_CONTENTS_TAG), selected = contentsOpen)
        }
        if (onTypography != null) BarIcon(LucideIcons.Type, stringResource(R.string.reader_type), onTypography)
        if (onSearch != null) BarIcon(LucideIcons.Search, stringResource(R.string.viewer_find_in_document), onSearch)
        if (onShare != null && (showShare || onContents == null)) BarIcon(LucideIcons.Share2, stringResource(R.string.common_share), onShare)
        BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.common_more_options), onMore, selected = moreOpen)
        // More's dots sit 27 dp from the edge, as Back's arrow 26 dp from the other (#706: was 10 dp)
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
internal fun Modifier.viewerToolSelection(active: Boolean, shape: RoundedCornerShape): Modifier {
    val tint = pdfColors.toolAccent
    return if (active) background(tint.copy(alpha = 0.14f), shape)
        .border(1.dp, tint, shape) else this
}

@Composable
private fun ActiveToolBadge(tool: QuickTool, markup: TextMarkup? = null) {
    val tint = pdfColors.toolAccent
    Row(
        Modifier.padding(end = 4.dp)
            .viewerToolSelection(true, RoundedCornerShape(8.dp))
            .semantics(mergeDescendants = true) { selected = true }
            .padding(horizontal = 7.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(markup?.toolIcon ?: tool.icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Text(
            stringResource(markup?.toolTitle ?: tool.title), color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
        )
    }
}

/** A held Undo or Redo in the log (#942): its steps, and whether it ended on lift, at the end of the history or off the button. */
private fun logUndoHold(button: String, steps: Int, ended: String, pointer: String) =
    io.github.artcraftandroid.pdfcraft.engine.Diag.event(
        io.github.artcraftandroid.pdfcraft.engine.DiagArea.Viewer, "undo_hold", "button" to button, "steps" to steps, "ended" to ended, "pointer" to pointer,
    )

/**
 * Undo with a corner mark (#945): a tap undoes at once; held, it keeps undoing until nothing is
 * left, then it dims. With nothing left to undo a tap opens the named Undo and Redo menu, whose
 * items also repeat while held, dim when they run out, and keep the menu open until a tap outside.
 * [ready] says the last step is done, so a held button waits for it.
 */
@Composable
fun UndoMenuButton(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    undoLabel: String? = null,
    redoLabel: String? = null,
    ready: () -> Boolean,
) {
    val c = pdfColors
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var held by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val canUndoNow = androidx.compose.runtime.rememberUpdatedState(canUndo)
    val undo = stringResource(R.string.common_undo)
    val undoOrRedo = stringResource(R.string.viewer_undo_or_redo)
    Box {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(6.dp))
                .background(if (held) c.pressed else androidx.compose.ui.graphics.Color.Transparent)
                .repeatWhileHeld(
                    enabled = canUndo || canRedo,
                    ready = ready,
                    onHeld = { held = it },
                    log = { steps, ended, pointer -> logUndoHold("undo_menu_button", steps, ended, pointer) },
                    repeats = { canUndoNow.value },
                    onClick = { if (undoTapAction(canUndoNow.value, canRedo) == UndoTap.Undo) onUndo() else open = true },
                ).semantics {
                    contentDescription = undo
                    // TalkBack reaches the named menu as an action, since a hold now repeats
                    customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(undoOrRedo) { open = true; true })
                },
            contentAlignment = Alignment.Center,
        ) {
            // dimmed, arrow and mark, once nothing is left to undo (#945)
            val tint = if (canUndo) c.icon else c.icon.copy(alpha = 0.38f)
            Icon(LucideIcons.Undo2, null, tint = tint, modifier = Modifier.size(24.dp))
            Box(Modifier.size(6.dp).offset(x = 12.dp, y = 10.dp).drawBehind {
                val p = Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                drawPath(p, tint)
            })
        }
        // a tap on the corner mark opens the menu at any time (#945); the rest of the button undoes
        Box(
            Modifier.align(Alignment.BottomEnd).size(UndoMenuCornerSize)
                .clickable(enabled = canUndo || canRedo, role = Role.Button, onClickLabel = undoOrRedo) { open = true }
                .testTag(UNDO_MENU_CORNER_TAG),
        )
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.menu) {
            UndoMenuItem(
                undoLabel?.let { stringResource(R.string.viewer_undo_named, it) } ?: stringResource(R.string.common_undo),
                LucideIcons.Undo2, canUndo, ready, "undo_menu", onUndo,
            )
            UndoMenuItem(
                redoLabel?.let { stringResource(R.string.viewer_redo_named, it) } ?: stringResource(R.string.common_redo),
                LucideIcons.Redo2, canRedo, ready, "redo_menu", onRedo,
            )
        }
    }
}

/** The corner of the Undo button around its mark that opens the menu (#945): a quarter of it and a little more. */
internal val UndoMenuCornerSize = 22.dp
internal const val UNDO_MENU_CORNER_TAG = "undo_menu_corner"

/** A row of the Undo menu (#945): a tap steps once, a hold repeats to the end; the menu stays open, and the row dims when nothing is left. */
@Composable
private fun UndoMenuItem(text: String, icon: ImageVector, enabled: Boolean, ready: () -> Boolean, logName: String, onClick: () -> Unit) {
    val c = pdfColors
    var held by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val alpha = if (enabled) 1f else 0.38f
    Row(
        Modifier.widthIn(min = 180.dp).heightIn(min = 48.dp)
            .background(if (held) c.pressed else androidx.compose.ui.graphics.Color.Transparent)
            .repeatWhileHeld(enabled, ready, onHeld = { held = it }, log = { steps, ended, pointer -> logUndoHold(logName, steps, ended, pointer) }, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = c.icon.copy(alpha = alpha), modifier = Modifier.size(24.dp))
        Text(text, color = c.text.copy(alpha = alpha), fontSize = 16.sp)
    }
}

internal enum class UndoTap { Undo, OpenMenu, Nothing }

/** A single tap undoes; with only Redo available it opens the menu so Redo stays reachable. */
internal fun undoTapAction(canUndo: Boolean, canRedo: Boolean): UndoTap = when {
    canUndo -> UndoTap.Undo
    canRedo -> UndoTap.OpenMenu
    else -> UndoTap.Nothing
}

/** Read aloud as the reference shows it: a switch whose knob carries a speaker (crossed out while off). */
@Composable
private fun ReadAloudSwitch(on: Boolean, onToggle: () -> Unit) {
    val c = pdfColors
    val knob by androidx.compose.animation.core.animateDpAsState(if (on) 22.dp else 2.dp, label = "knob")
    val track by androidx.compose.animation.animateColorAsState(if (on) c.switchOn else c.switchOff, label = "track")
    val readAloud = stringResource(R.string.common_tool_read_aloud)
    Box(
        Modifier.size(width = 56.dp, height = 40.dp).toggleable(value = on, role = Role.Switch) { onToggle() }.semantics { contentDescription = readAloud },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.size(width = 56.dp, height = 28.dp).background(track, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))) {
            Box(
                Modifier.offset(x = knob, y = 2.dp).size(width = 32.dp, height = 24.dp).background(Color.White, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (on) LucideIcons.Volume2 else LucideIcons.VolumeOff, null, tint = Color(0xFF222222), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Find in the top bar: collapse, the query field (searched on submit), then clear, Previous and
 * Next, greyed until they can be used; without [stepButtons] (a phone) Previous and Next are only
 * in the floating pill at the bottom. [count] ("3 of 12") sits between the field and the buttons,
 * and [progress] draws a thin line under the bar while a long document is still being searched.
 */
@Composable
fun SearchBar(
    query: String,
    onQuery: (String) -> Unit,
    canStep: Boolean,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    count: String? = null,
    progress: Float? = null,
    progressLabel: String? = null,
    onShowAll: (() -> Unit)? = null,
    stepButtons: Boolean = true,
    onReplace: (() -> Unit)? = null,
    replaceOpen: Boolean = false,
) {
    val c = pdfColors
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val findLabel = stringResource(R.string.viewer_find_in_document)
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(Modifier.fillMaxWidth()) {
    Row(
        Modifier.fillMaxWidth().height(TopBarHeight).background(c.surface).drawBehind {
            val line = 1.dp.toPx()
            drawRect(c.divider, Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line))
        }.padding(bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // where the reading bar's Back is, so the arrow doesn't move when Find opens (#706)
        Box(Modifier.width(TopBarBackWidth), contentAlignment = Alignment.Center) { BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.viewer_collapse), onClose, iconSize = 27.dp) }
        Box(
            Modifier.weight(1f).padding(horizontal = 8.dp).height(40.dp).drawBehind {
                drawLine(c.textSecondary, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.5f)
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Inter, fontSize = 17.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    onSubmit()
                }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = findLabel },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(findLabel, color = c.textSecondary, fontSize = 17.sp, fontStyle = FontStyle.Italic)
                        inner()
                    }
                },
            )
        }
        // "11 of 35" opens the list of every result, as the list icon does (#810)
        if (count != null) {
            val showAll = stringResource(R.string.viewer_search_show_all)
            Text(
                count, color = c.textSecondary, fontSize = 15.sp, maxLines = 1,
                modifier = (if (onShowAll != null) Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = showAll, role = Role.Button, onClick = onShowAll) else Modifier)
                    .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 6.dp),
            )
        }
        BarIcon(LucideIcons.X, stringResource(R.string.common_clear), onClear, size = 40.dp, enabled = query.isNotEmpty())
        if (onShowAll != null) BarIcon(LucideIcons.List, stringResource(R.string.viewer_search_show_all), onShowAll, size = 40.dp)
        // Replace (#1033) opens a second row under the bar: the replacement and its two buttons
        if (onReplace != null) BarIcon(LucideIcons.Replace, stringResource(R.string.viewer_replace), onReplace, size = 40.dp, selected = replaceOpen)
        // on a phone, Previous and Next are only in the floating pill at the bottom (#887)
        if (stepButtons) {
            BarIcon(LucideIcons.ChevronLeft, stringResource(R.string.viewer_find_previous), onPrev, enabled = canStep, size = 40.dp)
            BarIcon(LucideIcons.ChevronRight, stringResource(R.string.viewer_find_next), onNext, enabled = canStep, size = 40.dp)
        }
        Spacer(Modifier.width(6.dp))
    }
    // a long document is searched page by page: a thin line under the bar shows how far it got
    if (progress != null) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).semantics { if (progressLabel != null) contentDescription = progressLabel },
            color = c.accent,
            trackColor = Color.Transparent,
            drawStopIndicator = {},
        )
    }
    }
}

/**
 * Replace under the Find bar (#1033): the text that takes each match's place, then This page and
 * Replace all. The engine's `text_replace` rewrites each match inside its own paragraph, keeping
 * the paragraph's fonts, and the whole replacement is one undo step. [enabled] is false while
 * nothing is searched for or a replacement is still running.
 * [spellings] are the other ways the text is written in the document, to replace too when chosen.
 */
@Composable
fun ReplaceBar(
    replacement: String,
    onReplacement: (String) -> Unit,
    enabled: Boolean,
    onThisPage: () -> Unit,
    onAll: () -> Unit,
    spellings: List<Spelling> = emptyList(),
    onSpelling: (Spelling) -> Unit = {},
) {
    val c = pdfColors
    val label = stringResource(R.string.viewer_replace_with)
    Column(
        Modifier.fillMaxWidth().background(c.surface).drawBehind {
            val line = 1.dp.toPx()
            drawRect(c.divider, Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line))
        }.padding(bottom = 1.dp),
    ) {
    Row(Modifier.fillMaxWidth().height(TopBarHeight - 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(TopBarBackWidth))
        Box(
            Modifier.weight(1f).padding(horizontal = 8.dp).height(40.dp).drawBehind {
                drawLine(c.textSecondary, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.5f)
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = replacement,
                onValueChange = onReplacement,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Inter, fontSize = 17.sp, color = c.text),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (replacement.isEmpty()) Text(label, color = c.textSecondary, fontSize = 17.sp, fontStyle = FontStyle.Italic)
                        inner()
                    }
                },
            )
        }
        ReplaceButton(stringResource(R.string.viewer_replace_page), enabled, onThisPage)
        ReplaceButton(stringResource(R.string.viewer_replace_all), enabled, onAll)
        Spacer(Modifier.width(6.dp))
    }
    if (spellings.isNotEmpty()) SpellingRow(spellings, onSpelling)
    }
}

/** The other ways the text looked for is written (#1377): only the chosen ones are replaced with it. */
@Composable
private fun SpellingRow(spellings: List<Spelling>, onSpelling: (Spelling) -> Unit) {
    val c = pdfColors
    androidx.compose.foundation.lazy.LazyRow(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
    ) {
        item { Text(stringResource(R.string.viewer_replace_also), color = c.textSecondary, fontSize = 14.sp) }
        items(spellings.size, key = { spellings[it].text }) { i ->
            val s = spellings[i]
            Box(
                Modifier.heightIn(min = 48.dp).toggleable(value = s.chosen, role = Role.Checkbox) { onSpelling(s) },
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(16.dp)
                Text(
                    stringResource(
                        R.string.viewer_replace_spelling, io.github.artcraftandroid.pdfcraft.engine.ArabicForms.toLetters(s.text),
                        io.github.artcraftandroid.pdfcraft.localNumber(s.count),
                    ),
                    color = if (s.chosen) c.onAccent else c.text, fontSize = 14.sp, maxLines = 1,
                    modifier = Modifier.clip(shape).background(if (s.chosen) c.accent else c.surface)
                        .border(1.dp, if (s.chosen) c.accent else c.divider, shape).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ReplaceButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    Text(
        text, color = if (enabled) c.accent else c.textSecondary, fontSize = 15.sp, maxLines = 1,
        modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
    )
}

/**
 * An item of the bottom quick toolbar, laid out as the reference does: 5 dp down, the icon in a
 * 44 dp box (shaded while its tool is open), the label straight under it, and a corner mark when
 * the tool has sub-tools. As the reference's, the label follows the phone's font size setting: the
 * item grows taller to hold it, and a long label wraps onto a second line (in a fixed height, a
 * large font setting cut the labels off at the bottom).
 */
@Composable
private fun QuickItem(icon: ImageVector, label: String, onClick: () -> Unit, subTools: Boolean = false, selected: Boolean = false, width: Dp) {
    val c = pdfColors
    Column(
        Modifier.width(width).heightIn(min = BottomBarHeight).clickable(role = Role.Button, onClick = onClick).semantics {
            contentDescription = label
            this.selected = selected
        }.padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(44.dp).offset(y = 2.5.dp).viewerToolSelection(selected, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (selected) c.toolAccent else c.icon, modifier = Modifier.size(24.dp))
            if (subTools) {
                // the small corner triangle: this tool has a row of sub-tools
                val tint = c.cornerMark
                Box(Modifier.size(6.dp).offset(x = 16.dp, y = 13.dp).drawBehind {
                    val p = Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                    drawPath(p, tint)
                })
            }
        }
        // the reference's 11 sp face is narrower than Inter: a half point less gives its height, and
        // tighter letters its width; lines close together, so a wrapped label stays one block, and
        // a word too wide for its slot (a very large font setting) shrinks rather than splits
        io.github.artcraftandroid.pdfcraft.ui.WordWrapLabel(
            label, if (selected) c.toolAccent else c.label, size = 10.5.sp, lineHeight = 13.sp, letterSpacing = (-0.5).sp,
            modifier = Modifier.padding(top = 2.5.dp),
        )
    }
}

/** The strip above the quick toolbar's tools that holds its handle. */
val QuickHandleHeight = 22.dp

/** The quick toolbar's height with its handle, the shortcuts folded away. */
val QuickBarHeight = BottomBarHeight + QuickHandleHeight

/** The widest a [barShare] item grows on a wide screen. */
val BarItemMaxWidth = 104.dp

/**
 * An item's place on a bar whose items divide its width among them (#538): each takes an equal
 * share, at most [max] wide, so a wide screen keeps them together in the middle. No item relies on
 * the others' fixed widths adding up to less than the screen: before #538 Edit PDF's bar gave Link
 * no width at all on a 360 dp phone once Paste showed. The item's label wraps onto a second line
 * ([io.github.artcraftandroid.pdfcraft.ui.WordWrapLabel]) rather than being cut.
 */
fun RowScope.barShare(max: Dp = BarItemMaxWidth): Modifier = Modifier.weight(1f, fill = false).widthIn(max = max).fillMaxWidth()

/** A shortcut in the row the quick toolbar's handle pulls up. */
class QuickChip(val label: String, val icon: ImageVector, val tint: Color, val onClick: () -> Unit)

/**
 * The quick toolbar: a handle, then the tools the user keeps there (the reference's six at first)
 * and More tools. Pulling the handle up (or tapping it) shows a row of [chips] above the tools,
 * scrolling sideways; pulling it down folds them away. No line along its top, as the reference.
 */
@Composable
fun QuickToolbar(
    tools: List<QuickTool>,
    onTool: (QuickTool) -> Unit,
    onMoreTools: () -> Unit,
    moreToolsOpen: Boolean,
    chips: List<QuickChip> = emptyList(),
    /** How much taller than usual the tools' row is (a large font setting), in pixels. */
    onExtraHeight: (Int) -> Unit = {},
    selectedTool: QuickTool? = null,
) {
    val c = pdfColors
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    val handleLabel = stringResource(if (open) R.string.viewer_hide_shortcuts else R.string.viewer_show_shortcuts)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().background(c.surface)) {
        val slots = toolbarSlots(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
        val shown = tools.take(slots)
        // as wide as the bar's full set of slots allows, the same width however many tools it holds
        val itemW = minOf(72.dp, (maxWidth - 16.dp) / (maxOf(slots, shown.size) + 1))
        Column(
            Modifier.fillMaxWidth().pointerInput(chips.isNotEmpty()) {
                if (chips.isEmpty()) return@pointerInput
                var pulled = 0f
                detectVerticalDragGestures(
                    onDragStart = { pulled = 0f },
                    onDragEnd = { if (pulled < -8f) open = true else if (pulled > 8f) open = false },
                ) { _, dy -> pulled += dy }
            },
        ) {
            Box(
                Modifier.fillMaxWidth().height(QuickHandleHeight)
                    .clickable(enabled = chips.isNotEmpty(), role = Role.Button) { open = !open }
                    .semantics { contentDescription = handleLabel },
                contentAlignment = Alignment.TopCenter,
            ) {
                // measured on the dark bar; the light bar's grey is our own match
                val handle = if (c.dark) Color(0xFF6A6A6A) else Color(0xFFC4C4C4)
                Box(Modifier.padding(top = 15.dp).size(40.dp, 4.dp).background(handle, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
            }
            androidx.compose.animation.AnimatedVisibility(open && chips.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(start = 18.dp, end = 18.dp, top = 5.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) { for (chip in chips) QuickChipView(chip) }
            }
            val usual = with(androidx.compose.ui.platform.LocalDensity.current) { BottomBarHeight.roundToPx() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = BottomBarHeight)
                    .onSizeChanged { onExtraHeight((it.height - usual).coerceAtLeast(0)) },
                horizontalArrangement = Arrangement.Center,
            ) {
                for (t in shown) QuickItem(t.icon, stringResource(t.label), { onTool(t) }, subTools = t.subTools, selected = t == selectedTool, width = itemW)
                QuickItem(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.MoreTools, stringResource(R.string.common_tool_more_tools), onMoreTools, selected = moreToolsOpen, width = itemW)
            }
        }
    }
}

/** One shortcut: its coloured icon and name on a dark rounded box, 37 dp tall. */
@Composable
private fun QuickChipView(chip: QuickChip) {
    val c = pdfColors
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)
    Row(
        Modifier.heightIn(min = 37.dp).clip(shape).background(if (c.dark) Color(0xFF080808) else Color(0xFFEDEDED))
            .clickable(role = Role.Button, onClick = chip.onClick).padding(start = 7.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // sized against the reference: its icon draws about 18 dp, its name 14 sp in a narrower face
        Icon(chip.icon, null, tint = chip.tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(8.dp))
        Text(chip.label, color = c.text, fontSize = 14.sp, letterSpacing = (-0.65).sp, maxLines = 1)
    }
}

/** The 1 dp line the reference draws along the top of its bottom bars, just above them. */
@Composable
fun Modifier.barTopLine(): Modifier {
    val color = pdfColors.divider
    return drawBehind {
        val line = 1.dp.toPx()
        drawRect(color, Offset(0f, -line), androidx.compose.ui.geometry.Size(size.width, line))
    }
}

/**
 * A tool's sub-toolbar: its buttons centred on the bar, groups split by thin lines. As the reference:
 * the buttons keep their size, and when they don't all fit (a narrow screen, a large display size)
 * the bar scrolls sideways, sliding to a tool when it's chosen. (Squeezing the buttons together to
 * fit was tried and left out; see docs/parity-mobile.md, "Tool bars on narrow screens".)
 */
@Composable
fun SubToolbar(content: @Composable () -> Unit) {
    val scroll = androidx.compose.foundation.rememberScrollState()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(BottomBarHeight).barTopLine().background(pdfColors.surface)) {
        Row(
            Modifier.fillMaxHeight().horizontalScroll(scroll).widthIn(min = maxWidth),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) { androidx.compose.runtime.CompositionLocalProvider(LocalSubToolbarScroll provides scroll) { content() } }
    }
}

/** The scrolling bar a sub-toolbar tool sits in (none outside one). */
private val LocalSubToolbarScroll = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.foundation.ScrollState?> { null }

/** When the tool becomes the chosen one, the bar scrolls to bring it to the start (as far as it goes). */
@Composable
private fun Modifier.slideToWhenChosen(selected: Boolean): Modifier {
    val scroll = LocalSubToolbarScroll.current ?: return this
    var x by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    LaunchedEffect(selected) {
        if (!selected) return@LaunchedEffect
        // once the tool has been placed on the bar
        val at = androidx.compose.runtime.snapshotFlow { x }.first { it != null } ?: return@LaunchedEffect
        scroll.animateScrollTo(at)
    }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    return onPlaced {
        val left = it.positionInParent().x.toInt()
        // the bar scrolls from its start, which is its right end in Arabic
        x = if (rtl) (it.parentLayoutCoordinates?.size?.width ?: 0) - left - it.size.width else left
    }
}

/**
 * A sub-toolbar tool: 62 dp apart, as the reference spaces them. With a [caption], its short name
 * under the icon, as Draw's buttons have (#526): the button widens to the caption rather than cut it.
 */
@Composable
fun SubTool(icon: ImageVector, description: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, caption: String? = null) {
    // Maintain a generous 48dp tap target while fitting the core drawing actions.
    if (caption != null) CaptionedSubButton(icon, description, caption, selected, onClick, enabled)
    else SubButton(icon, description, selected, onClick, enabled, width = 54.dp)
}

@Composable
private fun CaptionedSubButton(icon: ImageVector, description: String, caption: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean) {
    val c = pdfColors
    val tint = (if (selected) c.toolAccent else c.label).let { if (enabled) it else it.copy(alpha = 0.38f) }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    androidx.compose.foundation.layout.Column(
        Modifier.widthIn(min = 54.dp).height(54.dp)
            .viewerToolSelection(selected, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (selected) this.selected = true
            }
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.height(33.dp), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = (if (selected) c.toolAccent else c.icon).let { if (enabled) it else it.copy(alpha = 0.38f) }, modifier = Modifier.size(24.dp))
        }
        Text(
            caption, color = tint, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 1, softWrap = false,
            fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
        )
    }
}

/** Fill & Sign's text tool: an "A" in a dashed box (a field to type in). */
@Composable
fun SubTextField(description: String, selected: Boolean, onClick: () -> Unit) {
    val tint = if (selected) pdfColors.toolAccent else pdfColors.icon
    Box(
        Modifier.width(62.dp).height(54.dp).slideToWhenChosen(selected).clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(42.dp).viewerToolSelection(true, RoundedCornerShape(12.dp)))
        Box(
            Modifier.size(22.dp).drawBehind {
                val w = 1.5.dp.toPx()
                drawRect(
                    tint, topLeft = Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 2.dp.toPx()))),
                )
            },
            contentAlignment = Alignment.Center,
        ) { Text("A", color = tint, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
    }
}

/** A sub-toolbar tool drawn as a filled dot (Fill & Sign's dot mark). */
@Composable
fun SubDot(description: String, selected: Boolean, onClick: () -> Unit) {
    val tint = if (selected) pdfColors.toolAccent else pdfColors.icon
    Box(
        Modifier.width(62.dp).height(54.dp).slideToWhenChosen(selected).clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(42.dp).viewerToolSelection(true, RoundedCornerShape(12.dp)))
        Box(Modifier.size(8.dp).background(tint, androidx.compose.foundation.shape.CircleShape))
    }
}

/** A sub-toolbar property (line thickness, text size): narrower than a tool, beside its colour; shaded while its picker is open. */
@Composable
fun SubProperty(icon: ImageVector, description: String, selected: Boolean, onClick: () -> Unit) {
    SubButton(icon, description, selected, onClick, true, width = 36.dp, shaded = true)
}

@Composable
private fun SubButton(icon: ImageVector, description: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean, width: Dp, shaded: Boolean = false) {
    val c = pdfColors
    val tint = if (selected) c.toolAccent else c.icon
    Box(
        // Do not auto-scroll when the Snap or Pen-only toggle is also selected.
        // Multiple independent active toggles previously fought over the bar position.
        Modifier.width(width).height(54.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (selected) this.selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(
            Modifier.requiredSize(42.dp)
                .viewerToolSelection(true, RoundedCornerShape(12.dp)),
        )
        Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.38f), modifier = Modifier.size(24.dp))
    }
}

/** A sub-toolbar divider with the reference's spacing. */
@Composable
fun SubDivider() {
    Box(Modifier.padding(horizontal = 4.dp)) { BarDivider(height = 30.dp) }
}

/**
 * One of the colours a tap away on a sub-toolbar (#650): a dot of that colour, ringed when it is
 * the tool's colour now. [name] is the colour's, for TalkBack.
 */
@Composable
fun QuickColorDot(color: androidx.compose.ui.graphics.Color, name: String, selected: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    Box(
        Modifier.width(36.dp).height(54.dp).clickable(role = Role.RadioButton, onClick = onClick).semantics {
            contentDescription = name
            this.selected = selected
        },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(28.dp).border(2.dp, c.toolAccent, androidx.compose.foundation.shape.CircleShape))
        Box(Modifier.size(20.dp).background(color, androidx.compose.foundation.shape.CircleShape))
    }
}

/**
 * The colour button of a sub-toolbar: a dot of the tool's colour inside a rainbow ring, so it is
 * not taken for one more quick colour beside it (#660): it opens all colours and the opacity.
 */
@Composable
fun ColorDot(color: androidx.compose.ui.graphics.Color, selected: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    val colourLabel = stringResource(R.string.viewer_colour)
    Box(
        Modifier.width(36.dp).height(54.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = colourLabel },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.requiredSize(40.dp).background(c.pressed, androidx.compose.foundation.shape.RoundedCornerShape(5.dp)))
        Box(Modifier.size(28.dp).border(3.dp, ColourButtonRing, androidx.compose.foundation.shape.CircleShape))
        Box(Modifier.size(16.dp).background(color, androidx.compose.foundation.shape.CircleShape))
    }
}

/** The ring of the colour button: the hues around the circle. */
private val ColourButtonRing = androidx.compose.ui.graphics.Brush.sweepGradient(
    listOf(0xFFE52237, 0xFFFFD100, 0xFF6AD928, 0xFF38E5FF, 0xFF3B5BFF, 0xFFB03BFF, 0xFFE52237).map { androidx.compose.ui.graphics.Color(it) },
)

/** Whether the open document's changes are in its file (#190). */
enum class SaveState { Saved, Saving, Unsaved, KeptInApp }

/**
 * The top bar's save state: nothing until the document is edited in this visit, then Saving…,
 * Saved, Unsaved changes (saved when you leave, or now with a tap), or Kept in PdfCraft when the
 * original can't be written.
 */
internal fun saveState(edited: Boolean, saving: Boolean, dirty: Boolean, notWrittenBack: Boolean, writable: Boolean, hasSource: Boolean): SaveState? = when {
    saving -> SaveState.Saving
    !edited && !dirty && !notWrittenBack -> null
    !dirty && !notWrittenBack -> SaveState.Saved
    hasSource && !writable -> SaveState.KeptInApp
    else -> SaveState.Unsaved
}

/**
 * [doc]'s save state, the same on the top bar and in ⋮ (#190). Ink the engine does not have yet
 * (drafts, and strokes being handed over, which takes seconds on a large book) is unsaved too,
 * so the mark shows with the first stroke, not when Draw is left (#930).
 */
internal fun saveState(doc: io.github.artcraftandroid.pdfcraft.ui.OpenDocument): SaveState? {
    val inkPending = inkNotInEngine(doc.ink.strokes.size, doc.ink.saving.size)
    return saveState(
        edited = doc.info.undo != null || doc.wroteOriginal || inkPending, saving = doc.saving, dirty = doc.info.dirty || inkPending,
        notWrittenBack = doc.notWrittenBack, writable = doc.writable, hasSource = doc.source != null,
    )
}

/** Whether Draw holds ink the engine does not have yet: [drafts] drawn, or [handingOver] to it (#930). */
internal fun inkNotInEngine(drafts: Int, handingOver: Int): Boolean = drafts > 0 || handingOver > 0

/** Unsaved changes and Kept in PdfCraft are buttons (#190): Save, or Save a copy when the original can't be written. */
internal fun saveStateTappable(state: SaveState): Boolean = state == SaveState.Unsaved || state == SaveState.KeptInApp

/** How the save state is drawn: its icon, its words and what lies behind them. */
internal data class SaveStateLook(val icon: Color, val text: Color, val background: Color)

/**
 * A save state that can be tapped looks like a button (#190): a chip tinted with the accent, the
 * icon in the accent and the words in the text colour. The accent itself is too light for 12 sp
 * words on white. Saved and Saving… stay quiet grey words.
 */
internal fun saveStateLook(state: SaveState, c: PdfColors): SaveStateLook =
    if (saveStateTappable(state)) SaveStateLook(icon = c.accent, text = c.text, background = c.accent.copy(alpha = 0.12f))
    else SaveStateLook(icon = c.textSecondary, text = c.textSecondary, background = Color.Transparent)

/** The document's name on the top bar, and the size a name too wide for it steps down to before it is cut (#706). */
private val DocNameSize = 15.sp
private val DocNameSmallerSize = 14.sp

/**
 * The document's name on one line, cut in the middle when long so its start and end both show,
 * and the save state under it in small type (#525). Either may be missing; a tap on the name opens
 * File details and a double tap renames the file (#912), and the save state is its own Save button (#190). A name a little too wide at 15 sp is
 * shown at 14 sp before it is cut (#706): "PdfCraft sample" whole on a 360 dp phone.
 */
@Composable
private fun DocNameAndState(name: String?, onName: () -> Unit, onRename: (() -> Unit)?, state: SaveState?, onSaveState: () -> Unit) {
    val c = pdfColors
    androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        if (!name.isNullOrBlank()) {
            val style = androidx.compose.material3.LocalTextStyle.current.merge(
                TextStyle(color = c.label, fontSize = DocNameSize, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
            )
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val renameLabel = stringResource(R.string.rename_open_action)
            val inset = 4.dp
            val insetPx = with(androidx.compose.ui.platform.LocalDensity.current) { inset.roundToPx() } * 2
            androidx.compose.foundation.layout.BoxWithConstraints {
                val room = constraints.maxWidth
                val fitted = remember(name, style, room, insetPx) {
                    val wide = measurer.measure(name, style, softWrap = false, maxLines = 1).size.width
                    if (room == androidx.compose.ui.unit.Constraints.Infinity || wide <= room - insetPx) style
                    else style.copy(fontSize = DocNameSmallerSize)
                }
                Text(
                    name, style = fitted, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .combinedClickable(
                            onClickLabel = stringResource(R.string.file_details_title), role = Role.Button, onClick = onName,
                            // a double tap, not a single one, so a stray touch never starts a rename (#912)
                            onDoubleClick = onRename,
                        )
                        .then(if (onRename != null) Modifier.semantics {
                            customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(renameLabel) { onRename(); true })
                        } else Modifier)
                        .padding(horizontal = inset, vertical = if (state != null) 1.dp else 8.dp),
                )
            }
        }
        if (state != null) SaveStateLabel(state, onSaveState, compact = !name.isNullOrBlank())
    }
}

@Composable
private fun SaveStateLabel(state: SaveState, onClick: () -> Unit, compact: Boolean = false) {
    val c = pdfColors
    val (icon, label) = when (state) {
        SaveState.Saved -> LucideIcons.Check to R.string.save_state_saved
        SaveState.Saving -> LucideIcons.CircleDashed to R.string.save_state_saving
        SaveState.Unsaved -> LucideIcons.Save to R.string.save_state_unsaved
        SaveState.KeptInApp -> LucideIcons.TriangleAlert to R.string.save_state_kept
    }
    val tappable = saveStateTappable(state)
    val look = saveStateLook(state, c)
    // TalkBack: "Unsaved changes, button, double-tap to save" (#190), the same Save as ⋮ → File
    val action = stringResource(if (state == SaveState.KeptInApp) R.string.common_save_copy else R.string.common_save)
    Row(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
            .background(look.background)
            .then(if (tappable) Modifier.clickable(onClickLabel = action, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp, vertical = if (compact) 1.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = look.icon, modifier = Modifier.size(if (compact) 12.dp else 14.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(label), color = look.text, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
