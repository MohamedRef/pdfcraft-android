package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.core.WidgetInfo
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.roundToInt

/** A field being filled in: the widget tapped, and what was typed there before when the form refused it. */
class FieldEdit(val doc: OpenDocument, val widget: WidgetInfo, val refused: String? = null)

/**
 * Filling in a field where it is: a text field over its box with the field toolbar (Reset,
 * Previous, Next) above the keyboard; a choice list for combo boxes and lists.
 */
@Composable
fun BoxScope.FieldEditor(vm: AppViewModel, edit: FieldEdit) {
    val c = pdfColors
    val w = edit.widget
    val doc = edit.doc
    LaunchedEffect(doc.id, doc.info.generation) { vm.editor.readMeanings(doc) }
    if (w.kind == "combo" || w.kind == "list") {
        ChoiceEditor(w, onDismiss = { vm.editor.fieldEdit = null }) { value ->
            vm.editor.fieldEdit = null
            vm.editor.fillField(doc, w.field, value)
        }
        return
    }
    var text by remember(edit) { mutableStateOf(edit.refused ?: w.value.orEmpty()) }
    val focus = remember(w) { FocusRequester() }
    LaunchedEffect(edit) {
        // bring the field into the upper part of the screen, clear of the keyboard
        val top = doc.viewer.pageToScreen(w.page.toInt(), w.rect[0], w.rect[1]).y
        val want = doc.viewer.padTop + doc.viewer.viewH * 0.12f
        if (top > doc.viewer.viewH * 0.4f || top < doc.viewer.padTop) doc.viewer.scrollBy(0f, want - top)
        focus.requestFocus()
    }
    val density = LocalDensity.current
    val page = w.page.toInt()
    val a = doc.viewer.pageToScreen(page, w.rect[0], w.rect[1])
    val b = doc.viewer.pageToScreen(page, w.rect[2], w.rect[3])
    val widthPx = (b.x - a.x).coerceAtLeast(48f)
    val heightPx = (b.y - a.y).coerceAtLeast(with(density) { 14.dp.toPx() })
    // the field's own text size on the page (most forms set about 60 % of a one-line box)
    val fontSize = with(density) { (if (w.multiline) minOf(heightPx * 0.25f, 12f * doc.viewer.pixelsPerPoint(page)) else heightPx * 0.6f).toSp() }
    // what the document has, or is being given: leaving the app and then the field fills it once
    // (what the form refused is not sent again unchanged, so the field can be left)
    var given by remember(edit) { mutableStateOf(edit.refused ?: w.value.orEmpty()) }
    fun commit() {
        if (text != given) {
            given = text
            vm.editor.fillField(doc, w.field, text, typedIn = w)
            if (!w.password) vm.editor.rememberSuggestion(text)
        }
    }
    // Back keeps what was typed and leaves the field, not the document (#1276)
    BackHandler { commit(); vm.editor.fieldEdit = null }
    val night = doc.controller.nightMode
    val ink = if (night) Color.White else Color.Black
    val paper = if (night) Color.Black else Color.White
    // the page under the field, without the value drawn on it: its printed lines stay in view (#1418)
    var under by remember(edit) { mutableStateOf<ImageBitmap?>(null) }
    var underRead by remember(edit) { mutableStateOf(false) }
    val perPoint = doc.viewer.pixelsPerPoint(page)
    LaunchedEffect(edit, perPoint, doc.info.generation) {
        // as large as the box, which is never too small to type in
        val region = fieldRegion(listOf(w.rect[0], w.rect[1], w.rect[0] + widthPx / perPoint, w.rect[1] + heightPx / perPoint), perPoint)
        under = region?.let { doc.images.renderUnderField(page, it.scale, TileRect(it.x.toUInt(), it.y.toUInt(), it.w.toUInt(), it.h.toUInt()), w.field) }
        underRead = true
    }
    // a tap off the field commits it
    Box(Modifier.fillMaxSize().pointerInput(edit) { detectTapGestures { commit(); vm.editor.fieldEdit = null } })
    Box(Modifier.atScreen { IntOffset(a.x.roundToInt(), a.y.roundToInt()) }) {
        BasicTextField(
            value = text,
            onValueChange = { v -> text = w.maxLength?.let { v.take(it.toInt()) } ?: v },
            singleLine = !w.multiline,
            textStyle = TextStyle(color = ink, fontSize = fontSize, lineHeight = fontSize * 1.15f),
            cursorBrush = SolidColor(Color(0xFF1473E6)),
            visualTransformation = if (w.password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = if (w.multiline) ImeAction.Default else ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { commit(); vm.editor.nextField(doc, w, forward = true) }),
            modifier = Modifier
                .size(with(density) { widthPx.toDp() }, with(density) { heightPx.toDp() })
                // the field being filled has a thin dark outline; until the page under it is drawn,
                // only a value already on the page needs covering
                .drawBehind {
                    val lines = under
                    if (lines != null) drawImage(
                        lines, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        filterQuality = FilterQuality.Medium, colorFilter = if (night) nightInvertFilter else null,
                    ) else if (underRead || given.isNotEmpty() || !w.value.isNullOrEmpty()) drawRect(paper)
                }
                .border(1.dp, Color(0xFF6E6E6E))
                .focusRequester(focus),
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = if (w.multiline) Alignment.TopStart else Alignment.CenterStart) { inner() }
            },
        )
    }
    // words used in forms before, above the keyboard
    val meanings = vm.editor.meaningsOf(doc)
    val saved = vm.editor.details.values
    val before = if (w.password) emptyList() else vm.editor.suggestionsFor(text)
    val all = vm.editor.detailsToFill(doc, except = w.field.takeIf { text.isNotBlank() })
    OfferBar(
        offers = (detailOffers(w, text, meanings, saved) + before).distinct(),
        onOffer = { text = it },
        // more than the one offer beside it
        onAll = if (all.size > 1 || (all.isNotEmpty() && w.field !in all)) ({
            commit()
            vm.editor.fieldEdit = null
            vm.editor.fillDetails(doc, all)
        }) else null,
        onSave = if (saved.isEmpty() && text.isEmpty() && meanings[w.field] is FieldMeaning.Of) ({ vm.editor.editingDetails = true }) else null,
    )
    // the top bar's Reset and arrows act on this field
    DisposableEffect(edit) {
        val fillable = doc.widgets.filter { !it.readOnly && (it.kind == "text" || it.kind == "combo" || it.kind == "list") }
        val i = fillable.indexOfFirst { it.field == w.field && it.page == w.page && it.rect == w.rect }
        vm.editor.fieldActions = FieldActions(
            reset = { vm.editor.resetField(doc, w) },
            step = { forward -> commit(); vm.editor.nextField(doc, w, forward) },
            canBack = i > 0,
            canForward = i in 0 until fillable.size - 1,
            commit = ::commit,
        )
        onDispose { vm.editor.fieldActions = null }
    }
}

/** The options of choice field [w] as (export value, label). */
internal fun choicesOf(w: WidgetInfo): List<Pair<String, String>> =
    w.options.chunked(2).filter { it.size == 2 }.map { (value, label) -> value to label.ifBlank { value } }

/** What typing [typed] in an editable combo box gives the field: the option of that name, else the words themselves. */
internal fun typedChoice(choices: List<Pair<String, String>>, typed: String): String =
    choices.firstOrNull { it.second == typed }?.first ?: typed

/**
 * The choices of a combo box or a list. One choice closes on a pick, as the reference's; a box that
 * takes typed text has a line for it above, and a list of several choices has check boxes (#1276).
 * [onPick] gets a value, or a list of them.
 */
@Composable
internal fun ChoiceEditor(w: WidgetInfo, onDismiss: () -> Unit, onPick: (Any) -> Unit) {
    val c = pdfColors
    val choices = choicesOf(w)
    val several = w.kind == "list" && w.multiSelect
    val typing = w.kind == "combo" && w.editable
    var ticked by remember(w) { mutableStateOf(w.values.toSet()) }
    var typed by remember(w) { mutableStateOf(choices.firstOrNull { it.first == w.value }?.second ?: w.value.orEmpty()) }
    io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
        onDismiss = onDismiss, title = null, list = !several && !typing,
        confirm = if (several || typing) stringResource(R.string.common_done) else null,
        onConfirm = { onPick(if (several) choices.map { it.first }.filter { it in ticked } else typedChoice(choices, typed)) },
        dismiss = if (several || typing) stringResource(R.string.common_cancel) else null,
    ) {
        if (typing) {
            io.github.artcraftandroid.pdfcraft.ui.PdfField(typed, { typed = it }, stringResource(R.string.forms_type_or_pick))
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.heightIn(max = 420.dp).weight(1f, fill = false)) {
            items(choices) { (value, label) ->
                val on = if (several) value in ticked else w.value == value
                Row(
                    Modifier.fillMaxWidth().then(
                        if (several) Modifier.toggleable(value = on, role = Role.Checkbox) { ticked = if (it) ticked + value else ticked - value }
                        else Modifier.selectable(selected = on, role = Role.RadioButton) { onPick(value) },
                    ).heightIn(min = 48.dp).padding(start = 12.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (several) {
                        androidx.compose.material3.Checkbox(
                            checked = on, onCheckedChange = null,
                            colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = Color(0xFF1473E6), uncheckedColor = c.icon),
                        )
                    } else {
                        androidx.compose.material3.RadioButton(
                            selected = on, onClick = null,
                            colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = Color(0xFF1473E6), unselectedColor = c.icon),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(label, color = c.text, fontSize = 17.sp)
                }
            }
        }
    }
}

/** What the field top bar's buttons do for the field being filled; [commit] puts what is typed into the document. */
class FieldActions(
    val reset: () -> Unit, val step: (Boolean) -> Unit, val canBack: Boolean = true, val canForward: Boolean = true, val commit: () -> Unit = {},
)

/** The top bar while a field is filled, as the reference's: Reset at the left, previous and next at the right. */
@Composable
fun FieldTopBar(actions: FieldActions) {
    val c = pdfColors
    Row(
        Modifier.fillMaxWidth().height(TopBarHeight).background(c.surface).drawBehind {
            drawRect(c.divider, androidx.compose.ui.geometry.Offset(0f, size.height - 1.dp.toPx()), androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.forms_reset), color = c.label, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            modifier = Modifier.clickable { actions.reset() }.padding(horizontal = 28.dp, vertical = 14.dp))
        Spacer(Modifier.weight(1f))
        BarIcon(LucideIcons.ChevronLeft, stringResource(R.string.forms_previous_field), { actions.step(false) }, enabled = actions.canBack)
        Spacer(Modifier.width(4.dp))
        BarIcon(LucideIcons.ChevronRight, stringResource(R.string.forms_next_field), { actions.step(true) }, enabled = actions.canForward)
        Spacer(Modifier.width(16.dp))
    }
}

/** The pixels of a page drawn under a field being filled in: [scale] pixels a point, from [x], [y]. */
internal class FieldRegion(val scale: Float, val x: Int, val y: Int, val w: Int, val h: Int)

/** What to draw under a field at [rect] (points) shown at [perPoint] pixels a point; a very large one at fewer. Null for no area. */
internal fun fieldRegion(rect: List<Float>, perPoint: Float): FieldRegion? {
    if (rect.size < 4 || !(perPoint > 0f)) return null
    val width = rect[2] - rect[0]
    val height = rect[3] - rect[1]
    if (!(width > 0f && height > 0f)) return null
    val scale = minOf(perPoint, kotlin.math.sqrt(MAX_FIELD_PIXELS / (width * height)))
    return FieldRegion(
        scale, (rect[0] * scale).roundToInt().coerceAtLeast(0), (rect[1] * scale).roundToInt().coerceAtLeast(0),
        (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1),
    )
}

private const val MAX_FIELD_PIXELS = 3_000_000f

/** The form field at [at], the first of those that overlap there. */
internal fun fieldAt(widgets: List<WidgetInfo>, at: PagePoint): WidgetInfo? = widgets.firstOrNull { w ->
    w.page.toInt() == at.page && w.rect.size == 4 && at.x in w.rect[0]..w.rect[2] && at.y in w.rect[1]..w.rect[3]
}

/**
 * Whether a tap on a field of [kind] does something while the document is only read (#1418): a
 * button, which may lead to a page or a web address, and a signature that is [signed], which shows its
 * details. Any other field is part of the page until the reader chooses to fill in the form.
 */
internal fun tapsWhileReading(kind: String, signed: Boolean): Boolean = kind == "button" || (kind == "signature" && signed)

/** Every fillable field tinted light blue on the page, as the reference marks them: in Fill & Sign only (#1418). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFieldTints(doc: OpenDocument) {
    // a signed signature field is done: no tint over the signature
    val signed = doc.signatures.filter { it.signed }.mapTo(HashSet()) { it.field }
    // #98: a frame converts only the widgets of the pages in view
    val visible = doc.viewer.visiblePages()
    for (w in doc.widgets) {
        val page = w.page.toInt()
        if (page !in visible) continue
        if (w.readOnly || w.rect.size < 4 || w.kind == "button" || (w.kind == "signature" && w.field in signed)) continue
        val a = doc.viewer.pageToScreen(page, w.rect[0], w.rect[1])
        val b = doc.viewer.pageToScreen(page, w.rect[2], w.rect[3])
        if (b.y < 0f || a.y > size.height) continue
        drawRect(Color(0x4D3D6BEB), topLeft = a, size = androidx.compose.ui.geometry.Size(b.x - a.x, b.y - a.y), blendMode = androidx.compose.ui.graphics.BlendMode.Multiply)
    }
}
