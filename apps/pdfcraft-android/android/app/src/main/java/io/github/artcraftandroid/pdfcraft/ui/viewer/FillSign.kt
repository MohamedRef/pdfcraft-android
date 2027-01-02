package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.selection.toggleable
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a tap places in Fill & Sign. */
enum class FillElement(val engineType: String, @StringRes val label: Int) {
    Text("text", R.string.fill_element_text),
    Cross("cross", R.string.fill_element_cross),
    Check("check", R.string.fill_element_check),
    Dot("dot", R.string.fill_element_dot),
    Box("box", R.string.fill_element_box),
    Line("line", R.string.fill_element_line),
    Signature("signature", R.string.fill_element_signature),
    Initials("initials", R.string.fill_element_initials),
}

/** The saved signature and initials (PNG with transparency), kept in the app's private files. */
class Signatures(dir: File) {
    private val root = File(dir, "signatures").apply { mkdirs() }
    val signature = File(root, "signature.png")
    val initials = File(root, "initials.png")

    fun fileFor(initials: Boolean) = if (initials) this.initials else signature
}

/**
 * Fill & Sign's touch layer: a tap places the chosen element; text asks for its words first. One
 * finger scrolls the pages, as in reading: a form is filled in here from page to page (#1418).
 */
@Composable
fun FillSignLayer(vm: AppViewModel, doc: OpenDocument) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop
    val scroll = remember(doc) { OneFingerScroll(slop) }
    val fling = remember(doc) { arrayOfNulls<Job>(1) }
    fun rest(velocity: Offset) {
        fling[0] = scope.launch { settle(doc.viewer, velocity, density.density) {} }
    }
    Box(
        Modifier.fillMaxSize().toolGestures(
            doc,
            onDown = { p, _, _ ->
                fling[0]?.cancel()
                scroll.down(p, inkSampleTimeMs)
            },
            onMove = { p, _, _ ->
                val by = scroll.move(p, inkSampleTimeMs)
                if (by != Offset.Zero) doc.viewer.scrollBy(by.x, by.y)
            },
            onUp = { p, moved ->
                if (moved) {
                    if (scroll.scrolling) rest(scroll.velocity())
                    return@toolGestures
                }
                val at = doc.viewer.screenToPage(p) ?: return@toolGestures
                // a tap on something already placed selects it
                val placed = doc.comments.lastOrNull { c ->
                    c.fillSign && c.page.toInt() == at.page && c.rect.size == 4 &&
                        at.x in (c.rect[0] - 6)..(c.rect[2] + 6) && at.y in (c.rect[1] - 6)..(c.rect[3] + 6)
                }
                if (placed != null) {
                    vm.commenting.selectedFill = placed
                    return@toolGestures
                }
                if (vm.commenting.selectedFill != null) {
                    vm.commenting.selectedFill = null
                    return@toolGestures
                }
                // a tap on a form field fills the field, as outside Fill & Sign
                if (vm.editor.tapField(doc, at)) return@toolGestures
                // read now: the gesture handler outlives the composition it was made in
                when (val element = vm.signing.fillElement) {
                    FillElement.Text -> vm.signing.fillTextPrompt = TextPrompt(doc, at)
                    FillElement.Signature, FillElement.Initials -> {
                        val initials = element == FillElement.Initials
                        if (vm.signing.signatures.fileFor(initials).isFile) vm.signing.placeFill(doc, element, at)
                        else vm.signing.signaturePad = SignaturePad(initials, doc, at)
                    }
                    else -> vm.signing.placeFill(doc, element, at)
                }
            },
            onCancel = {},
        ),
    )
}

/** One finger moving the pages: nothing until it has gone past [slop], then each move by how far it went. */
internal class OneFingerScroll(private val slop: Float) {
    private val tracker = VelocityTracker()
    private var start = Offset.Zero
    private var last = Offset.Zero
    private var latest = Offset.Zero
    private var lastAt = 0L
    var scrolling = false
        private set

    fun down(p: Offset, at: Long) {
        tracker.resetTracking()
        lastAt = at
        start = p
        last = p
        latest = p
        scrolling = false
    }

    /** How far to move the pages for the finger now at [p]. */
    fun move(p: Offset, at: Long): Offset {
        // several points of one event share its time: only the last of them says how fast it goes
        if (at != lastAt) tracker.addPosition(lastAt, latest)
        lastAt = at
        latest = p
        if (!scrolling && (p - start).getDistance() > slop) scrolling = true
        if (!scrolling) return Offset.Zero
        return (p - last).also { last = p }
    }

    fun velocity(): Offset {
        tracker.addPosition(lastAt, latest)
        return tracker.calculateVelocity().let { Offset(it.x, it.y) }
    }
}

/**
 * Fill & Sign's bar: the elements, then Sign (its own panel). Forms keep every element too: many
 * real forms have boxes and lines that were never made fields, and a tap on a field still fills it.
 */
@Composable
fun FillSignToolbar(vm: AppViewModel, doc: OpenDocument) {
    val sel = vm.signing.fillElement
    SubToolbar {
        SubTextField(stringResource(R.string.fill_add_text), sel == FillElement.Text) { vm.signing.fillElement = FillElement.Text }
        SubTool(LucideIcons.X, stringResource(R.string.fill_add_cross), sel == FillElement.Cross, { vm.signing.fillElement = FillElement.Cross })
        SubTool(LucideIcons.Check, stringResource(R.string.fill_add_check), sel == FillElement.Check, { vm.signing.fillElement = FillElement.Check })
        SubDot(stringResource(R.string.fill_add_dot), sel == FillElement.Dot) { vm.signing.fillElement = FillElement.Dot }
        SubTool(LucideIcons.RectangleHorizontal, stringResource(R.string.fill_add_box), sel == FillElement.Box, { vm.signing.fillElement = FillElement.Box })
        SubTool(LucideIcons.Minus, stringResource(R.string.fill_add_line), sel == FillElement.Line, { vm.signing.fillElement = FillElement.Line })
        SubTool(LucideIcons.Signature, stringResource(R.string.fill_sign_or_initials), sel == FillElement.Signature || sel == FillElement.Initials || doc.controller.signPanel, { doc.controller.signPanel = true })
        // a printed form has no fields to fill: there the details are offered as a text is placed
        SubTool(LucideIcons.UserRound, stringResource(R.string.details_title), false, {
            if (vm.editor.details.values.isEmpty()) vm.editor.editingDetails = true else doc.controller.detailsPanel = true
        })
    }
}

/** Sign: the saved signature and initials (tap to place one), or making them. */
@Composable
fun SignPanel(vm: AppViewModel, doc: OpenDocument, onDismiss: () -> Unit) {
    // read so the panel redraws when a saved signature is cleared or made
    val version = vm.signing.signaturesChanged
    // over the Fill & Sign bar, which stays in view: two dashed boxes, Add signature and Add initials
    PdfSheet(onDismiss = onDismiss, modifier = Modifier.padding(bottom = BottomBarHeight + 1.dp).navigationBarsPadding(), bottomBand = false, scrolls = true) {
        Spacer(Modifier.height(7.dp))
        for (initials in listOf(false, true)) {
            val file = vm.signing.signatures.fileFor(initials)
            val placeHint = stringResource(if (initials) R.string.fill_tap_place_initials else R.string.fill_tap_place_signature)
            if (!initials) Unit else Spacer(Modifier.height(18.dp))
            SignBox(
                onClick = {
                    if (file.isFile) {
                        vm.signing.fillElement = if (initials) FillElement.Initials else FillElement.Signature
                        onDismiss()
                        vm.tell(placeHint)
                    } else {
                        onDismiss()
                        vm.signing.signaturePad = SignaturePad(initials, doc, null)
                    }
                },
            ) {
                if (file.isFile) {
                    val bmp = remember(file.lastModified(), version) { BitmapFactory.decodeFile(file.absolutePath) }
                    // on white, as on paper: dark ink would be lost on the dark theme's sheet (#46)
                    if (bmp != null) {
                        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterStart) {
                            Image(
                                bmp.asImageBitmap(), stringResource(if (initials) R.string.fill_your_initials else R.string.fill_your_signature),
                                modifier = Modifier.height(48.dp).background(Color.White, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    BarIcon(LucideIcons.Trash2, stringResource(if (initials) R.string.fill_clear_initials else R.string.fill_clear_signature), { file.delete(); vm.signing.signaturesChanged++ }, size = 40.dp)
                } else {
                    Text(stringResource(if (initials) R.string.fill_add_initials else R.string.fill_add_signature), color = pdfColors.text, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(start = 22.dp))
                    Icon(LucideIcons.Plus, null, tint = pdfColors.icon, modifier = Modifier.padding(end = 9.dp).size(24.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // a certificate-based signature, which the reference's phone app doesn't have
        SheetRow(LucideIcons.ShieldCheck, stringResource(R.string.common_tool_sign_digital_id), { onDismiss(); vm.signing.startCertPlacing(doc) }, chevron = true)
        Spacer(Modifier.height(10.dp))
    }
}

/** A dashed 360 x 60 dp box of the signature panel. */
@Composable
private fun SignBox(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val line = pdfColors.divider
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 360.dp).fillMaxWidth().height(60.dp)
                .drawBehind {
                    val w = 1.dp.toPx()
                    val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
                    drawRoundRect(
                        line, topLeft = Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(w, pathEffect = dash),
                    )
                }
                .clickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** A signature or initials being made: for [doc] at [at] (placed once done), or just saved. */
class SignaturePad(val initials: Boolean, val doc: OpenDocument?, val at: PagePoint?)

/**
 * Making a signature or initials: draw it with a finger (Undo takes the last stroke off, Clear starts over) or take it from an
 * image, then Done saves it (Save to device) and places it if a spot was tapped.
 */
@Composable
fun SignaturePadScreen(vm: AppViewModel, pad: SignaturePad, onPickImage: () -> Unit) {
    val c = pdfColors
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    // the stroke being drawn, a new list for each move
    var drawing by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var save by remember { mutableStateOf(true) }
    val ink = Color(vm.settings.toolPrefs.fillColor)
    val imported = vm.signing.importedSignature
    val density = LocalDensity.current
    val pen = remember(ink, density) { SignatureInk(with(density) { 3.dp.toPx() }, ink.toArgb()) }
    fun leave() {
        vm.signing.signaturePad = null
        vm.signing.importedSignature = null
    }
    // Back leaves the pad, not the screen beneath it (#1275)
    BackHandler { leave() }
    val drawFirst = stringResource(if (pad.initials) R.string.fill_draw_initials_first else R.string.fill_draw_signature_first)
    Column(Modifier.fillMaxSize().background(c.surface).safeTopPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::leave) { Text(stringResource(R.string.common_cancel), color = c.accent) }
            Text(stringResource(if (pad.initials) R.string.fill_create_initials else R.string.fill_create_signature), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            TextButton(
                onClick = {
                    val bmp = imported ?: pen.render(strokes)
                    if (bmp == null) {
                        vm.tell(drawFirst)
                    } else {
                        vm.signing.finishSignature(pad, bmp, save)
                    }
                },
            ) { Text(stringResource(R.string.common_done), color = c.accent, fontWeight = FontWeight.SemiBold) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabChip(stringResource(R.string.fill_tab_draw), imported == null) { vm.signing.importedSignature = null }
            TabChip(stringResource(R.string.fill_tab_image), imported != null) { onPickImage() }
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).padding(16.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).border(1.dp, c.divider, RoundedCornerShape(8.dp)),
        ) {
            if (imported != null) {
                Image(imported.asImageBitmap(), null, modifier = Modifier.fillMaxSize().padding(16.dp))
            } else {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        // from the touch itself: a drag gesture starts only after some way, and a dot never does
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            drawing = listOf(down.position)
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    drawing = drawing + change.historical.map { it.position } + change.position
                                    change.consume()
                                }
                            } finally {
                                // a gesture taken away by the system keeps what it drew
                                strokes.add(drawing)
                                drawing = emptyList()
                            }
                        }
                    },
                ) {
                    // the line to sign on
                    drawLine(Color(0xFFBBBBBB), Offset(32f, size.height * 0.7f), Offset(this.size.width - 32f, this.size.height * 0.7f), 2f)
                    drawIntoCanvas { canvas ->
                        for (s in strokes) pen.draw(canvas.nativeCanvas, s)
                        pen.draw(canvas.nativeCanvas, drawing)
                    }
                }
                if (strokes.isEmpty() && drawing.isEmpty()) {
                    Text(stringResource(if (pad.initials) R.string.fill_draw_initials_here else R.string.fill_draw_signature_here), color = Color(0xFF8A8A8A), modifier = Modifier.align(Alignment.Center))
                }
            }
            Row(Modifier.align(Alignment.TopEnd)) {
                if (imported == null && strokes.isNotEmpty()) {
                    TextButton(onClick = { strokes.removeAt(strokes.lastIndex) }) { Text(stringResource(R.string.common_undo), color = c.accent) }
                }
                TextButton(onClick = { strokes.clear(); vm.signing.importedSignature = null }) { Text(stringResource(R.string.common_clear), color = c.accent) }
            }
        }
        Row(Modifier.fillMaxWidth().toggleable(value = save, role = Role.Switch) { save = it }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.fill_save_to_device), color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Switch(checked = save, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = c.accent))
        }
        Spacer(Modifier.height(8.dp))
    }
    SheetDivider(inset = 0.dp)
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    Text(
        label,
        color = if (selected) c.accent else c.text,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (selected) c.pressed else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * The menu over a selected Fill & Sign element: smaller, bigger, colour and delete (the
 * reference's element menu, without its convert-to-another-element step).
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.FillElementMenu(vm: AppViewModel, doc: OpenDocument, c: io.github.artcraftandroid.pdfcraft.core.CommentInfo) {
    val colors = pdfColors
    if (c.rect.size < 4) return
    var palette by remember { mutableStateOf(false) }
    val page = c.page.toInt()
    val a = doc.viewer.pageToScreen(page, c.rect[0], c.rect[1])
    val b = doc.viewer.pageToScreen(page, c.rect[2], c.rect[3])
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        drawRect(colors.accent, topLeft = Offset(a.x - 4f, a.y - 4f), size = androidx.compose.ui.geometry.Size(b.x - a.x + 8f, b.y - a.y + 8f), style = Stroke(2.dp.toPx()))
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val menuY = with(density) { (a.y - 60.dp.toPx()).coerceAtLeast(doc.viewer.padTop) }
    Column(Modifier.atScreen { androidx.compose.ui.unit.IntOffset(a.x.toInt().coerceAtLeast(8), menuY.toInt()) }) {
        Row(
            Modifier.background(colors.surface, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarIcon(LucideIcons.AArrowDown, stringResource(R.string.fill_smaller), { vm.commenting.scaleFill(doc, c, 1f / 1.2f) })
            BarIcon(LucideIcons.AArrowUp, stringResource(R.string.fill_bigger), { vm.commenting.scaleFill(doc, c, 1.2f) })
            BarIcon(LucideIcons.Palette, stringResource(R.string.fill_colour), { palette = !palette }, selected = palette)
            BarIcon(LucideIcons.Trash2, stringResource(R.string.common_delete), { vm.commenting.selectedFill = null; vm.commenting.deleteComment(doc, c) }, tint = colors.red)
        }
        if (palette) {
            Row(Modifier.padding(top = 6.dp).background(colors.surface, RoundedCornerShape(8.dp)).padding(8.dp)) {
                for (col in listOf(Color.Black, Color(0xFF0000FF), Color(0xFFE52237), Color(0xFF6AD928))) {
                    // A 48 dp target around the 28 dp swatch, named after the palette's colour for TalkBack.
                    val name = stringResource(CommentPalette.first { it.first == col }.second)
                    Box(
                        Modifier.size(48.dp).clickable(role = Role.Button) {
                            palette = false
                            vm.settings.toolPrefs.setFillColor(col)
                            vm.commenting.recolorComment(doc, c, col)
                        }.semantics { contentDescription = name },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(col)) }
                }
            }
        }
    }
}
