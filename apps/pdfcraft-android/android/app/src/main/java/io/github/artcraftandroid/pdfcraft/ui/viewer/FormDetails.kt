package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.Detail
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfField
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SavedDetails
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/**
 * Above the keyboard, or [bottom] pixels up without one (over a tool's bar): words that can go in the
 * field, and filling every field the saved details answer (#1423). Nothing goes in before a tap.
 * Nothing is shown when there is nothing to offer.
 */
@Composable
internal fun BoxScope.OfferBar(offers: List<String>, onOffer: (String) -> Unit, onAll: (() -> Unit)? = null, onSave: (() -> Unit)? = null, bottom: Int = 0) {
    if (offers.isEmpty() && onAll == null && onSave == null) return
    val c = pdfColors
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = bottom))).background(c.surface).heightIn(min = 52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (offer in offers) OfferPill(offer, filled = false) { onOffer(offer) }
            if (onSave != null) OfferPill(stringResource(R.string.details_save_yours), filled = false, onClick = onSave)
        }
        // always in view, whatever the offers' length
        if (onAll != null) OfferPill(stringResource(R.string.details_fill_all), filled = true, onClick = onAll)
    }
}

@Composable
private fun OfferPill(label: String, filled: Boolean, onClick: () -> Unit) {
    val c = pdfColors
    val shape = RoundedCornerShape(20.dp)
    // 48 dp to tap, 36 dp to see
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(
            label, color = if (filled) c.onAccent else c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.widthIn(max = 240.dp).clip(shape).then(if (filled) Modifier.background(c.accent) else Modifier.border(1.dp, c.divider, shape))
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/** Writing or changing the saved details. Emptying them all and saving deletes them. */
@Composable
internal fun DetailsDialog(details: SavedDetails, onDismiss: () -> Unit) {
    val c = pdfColors
    var typed by remember { mutableStateOf(details.values) }
    PdfDialog(
        onDismiss = onDismiss, title = stringResource(R.string.details_title), confirm = stringResource(R.string.common_save),
        confirmEnabled = details.values.isNotEmpty() || typed.values.any { it.isNotBlank() },
        onConfirm = { details.save(typed); onDismiss() },
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.details_about), color = c.textSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            for (d in Detail.entries) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(d.label), color = c.text, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
                PdfField(
                    typed[d].orEmpty(), { typed = typed + (d to it) }, stringResource(d.label),
                    keyboardOptions = KeyboardOptions(
                        capitalization = if (d == Detail.Name) KeyboardCapitalization.Words else KeyboardCapitalization.None,
                        keyboardType = when (d) { Detail.Phone -> KeyboardType.Phone; Detail.Email -> KeyboardType.Email; else -> KeyboardType.Text },
                        imeAction = if (d == Detail.entries.last()) ImeAction.Done else ImeAction.Next,
                    ),
                )
            }
        }
    }
}

/** Fill & Sign's My details: what is saved, filling the form with it, changing and deleting it. */
@Composable
internal fun DetailsPanel(vm: AppViewModel, doc: OpenDocument, onDismiss: () -> Unit) {
    val c = pdfColors
    LaunchedEffect(doc.id, doc.info.generation) { vm.editor.readMeanings(doc) }
    val all = vm.editor.detailsToFill(doc)
    var deleting by remember { mutableStateOf(false) }
    PdfSheet(onDismiss = onDismiss, modifier = Modifier.padding(bottom = BottomBarHeight + 1.dp).navigationBarsPadding(), bottomBand = false, scrolls = true) {
        SheetTitle(stringResource(R.string.details_title))
        for ((d, value) in vm.editor.details.values) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                Text(stringResource(d.label), color = c.textSecondary, fontSize = 13.sp)
                Text(value, color = c.text, fontSize = 16.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (all.isEmpty()) Text(
            stringResource(if (doc.info.fields > 0u) R.string.details_nothing_to_fill else R.string.details_no_fields),
            color = c.textSecondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        ) else SheetRow(LucideIcons.Check, io.github.artcraftandroid.pdfcraft.plural(R.plurals.details_fill_fields, all.size, all.size), { onDismiss(); vm.editor.fillDetails(doc, all) }, tint = c.accent)
        SheetRow(LucideIcons.UserRound, stringResource(R.string.details_change), { onDismiss(); vm.editor.editingDetails = true })
        SheetRow(LucideIcons.Trash2, stringResource(R.string.details_delete), { deleting = true }, tint = c.red)
        Spacer(Modifier.height(10.dp))
    }
    if (deleting) PdfDialog(
        onDismiss = { deleting = false }, title = stringResource(R.string.details_delete), confirm = stringResource(R.string.common_delete), destructive = true,
        onConfirm = { deleting = false; onDismiss(); vm.editor.details.clear() },
    ) { Text(stringResource(R.string.details_delete_body), color = c.text, fontSize = 14.sp) }
}
