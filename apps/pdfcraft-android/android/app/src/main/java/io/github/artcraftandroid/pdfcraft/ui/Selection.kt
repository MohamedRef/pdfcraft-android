package io.github.artcraftandroid.pdfcraft.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R

/**
 * Ticking rows of a list, the same way on every screen (#1271): a long press ticks a row and a tap
 * then ticks others, [SelectionTopBar] counts them and ticks or unticks all, and [SelectionActions]
 * at the bottom shows what can be done with them, each action with its name.
 */
@Stable
class Ticks<K> {
    /** The ticked rows' keys, in the order they were ticked. */
    var keys by mutableStateOf<Set<K>>(emptySet())
        private set

    /** Whether the list is choosing rows. */
    val active: Boolean get() = keys.isNotEmpty()

    operator fun contains(key: K): Boolean = key in keys

    fun toggle(key: K) { keys = if (key in keys) keys - key else keys + key }

    fun set(to: Collection<K>) { keys = to.toCollection(LinkedHashSet()) }

    /** Tick every one of [shown], or untick them all when they are all ticked. */
    fun toggleAll(shown: Collection<K>) { if (allTicked(keys, shown)) clear() else set(shown) }

    /** Untick what the list no longer shows, so that no action reaches a row out of sight. */
    fun keepOnly(shown: Collection<K>) {
        val seen = shown.toSet()
        if (keys.any { it !in seen }) set(keys.filter { it in seen })
    }

    fun clear() { keys = emptySet() }
}

/** Whether each of [shown] is among [ticked]; not for an empty list. */
internal fun <K> allTicked(ticked: Set<K>, shown: Collection<K>): Boolean = shown.isNotEmpty() && shown.all { it in ticked }

/** One thing to do with the ticked rows. */
class SelectionAction(
    val icon: ImageVector,
    val label: String,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** The bar over a list while rows are ticked: stop, how many ([count]), and Select all or none. Back stops too. */
@Composable
fun SelectionTopBar(count: String, allTicked: Boolean, onAll: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val c = pdfColors
    BackHandler(onBack = onClear)
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon(LucideIcons.X, stringResource(R.string.home_clear_selection), onClear)
        Text(count, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
        TextButton(onClick = onAll) {
            Text(stringResource(if (allTicked) R.string.pages_select_none else R.string.pages_select_all), color = c.toolAccent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** What can be done with the ticked rows, along the bottom of the list: each action an icon with its name. */
@Composable
fun SelectionActions(actions: List<SelectionAction>, modifier: Modifier = Modifier) {
    val c = pdfColors
    // the names share the width, so they follow the font setting only up to 1.3 times, as the tabs' do
    val scale = LocalDensity.current.fontScale
    val size = (11 * scale.coerceAtMost(1.3f) / scale).sp
    Column(modifier.fillMaxWidth().background(c.surface)) {
        SheetDivider(inset = 0.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (a in actions) {
                val tint = when {
                    !a.enabled -> c.textTertiary
                    a.destructive -> c.red
                    else -> c.icon
                }
                Column(
                    Modifier.weight(1f).heightIn(min = 64.dp).clickable(enabled = a.enabled, role = Role.Button, onClick = a.onClick).padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(a.icon, null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(a.label, color = if (a.enabled && !a.destructive) c.text else tint, fontSize = size, lineHeight = size * 1.2f, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A round tick for a ticked row, an empty ring for the others. */
@Composable
fun SelectBox(ticked: Boolean, modifier: Modifier = Modifier) {
    val c = pdfColors
    Box(
        modifier.size(22.dp).clip(CircleShape).background(if (ticked) c.toolAccent else Color.Transparent)
            .border(2.dp, if (ticked) c.toolAccent else c.textSecondary, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (ticked) Icon(LucideIcons.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
}

/** While rows are being chosen ([ticked] not null), tells TalkBack whether this one is. */
fun Modifier.tickState(ticked: Boolean?): Modifier = if (ticked == null) this else semantics { selected = ticked }

/** A ticked row's background. */
@Composable
fun tickedBackground(ticked: Boolean): Color = if (ticked) pdfColors.toolAccent.copy(alpha = 0.12f) else Color.Transparent
