package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfField
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/**
 * Whether [name] (typed without ".pdf", or with it) can be a new file name for a document now
 * named [current] (#912): not blank, not hidden, and not the name it has.
 */
internal fun renameAllowed(name: String, current: String): Boolean {
    val n = name.trim()
    return n.isNotEmpty() && !n.startsWith(".") && n.removeSuffix(".pdf").removeSuffix(".PDF") != current.removeSuffix(".pdf").removeSuffix(".PDF")
}

/**
 * Rename the open [doc]'s file (#912), from a double tap on the top bar's name. Where it can't be
 * renamed (a file only kept in PdfCraft, a read-only one) the dialog says why and what to do
 * instead, rather than offering a field that would fail.
 */
@Composable
fun RenameOpenDialog(vm: AppViewModel, doc: OpenDocument, onDismiss: () -> Unit) {
    val c = pdfColors
    val blocked = vm.renameBlocked(doc)
    if (blocked != null) {
        PdfDialog(onDismiss = onDismiss, title = stringResource(R.string.rename_open_action), confirm = stringResource(R.string.common_ok), onConfirm = onDismiss, dismiss = null) {
            Text(stringResource(blocked), color = c.text, fontSize = 14.sp)
        }
        return
    }
    var name by remember(doc) { mutableStateOf(doc.title) }
    val ok = renameAllowed(name, doc.name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val done = { if (ok) { onDismiss(); vm.renameOpen(doc, name) } }
    PdfDialog(
        onDismiss = onDismiss, title = stringResource(R.string.rename_open_action), confirm = stringResource(R.string.common_save),
        onConfirm = done, confirmEnabled = ok,
    ) {
        PdfField(
            name, { name = it.take(200) }, stringResource(R.string.home_enter_name), focus = focus,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
        )
        Text(stringResource(R.string.rename_open_reopens), color = c.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * The name turned into a field where it is shown (#912): the ⋮ sheet's heading and File details'
 * Full filename. Save (or the keyboard's Done) renames the file; Cancel puts the name back.
 */
@Composable
fun InlineRename(vm: AppViewModel, doc: OpenDocument, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var name by remember(doc) { mutableStateOf(doc.title) }
    val ok = renameAllowed(name, doc.name)
    RenameField(name, { name = it.take(200) }, ok, onSave = { onClose(); vm.renameOpen(doc, name) }, onCancel = onClose, modifier = modifier)
}

/** [InlineRename]'s field with Cancel and Save, focused as it appears; [ok] enables Save and the keyboard's Done. */
@Composable
fun RenameField(name: String, onName: (String) -> Unit, ok: Boolean, onSave: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PdfField(
            name, onName, stringResource(R.string.home_enter_name), modifier = Modifier.weight(1f), focus = focus,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (ok) onSave() }),
        )
        Spacer(Modifier.width(4.dp))
        BarIcon(LucideIcons.X, stringResource(R.string.common_cancel), onCancel)
        BarIcon(LucideIcons.Check, stringResource(R.string.common_save), onSave, enabled = ok, tint = pdfColors.accent)
    }
}
