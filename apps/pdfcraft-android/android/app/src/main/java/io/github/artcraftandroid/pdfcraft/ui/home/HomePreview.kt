package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize

/**
 * The file Home's preview pane shows on a wide tablet (Studio layout, #1095), and how a row picks
 * it: the first tap on a file shows it there, a tap on the file already shown opens it. Null on a
 * phone, where a tap opens the file.
 */
class FilePreview(val key: String?, val pick: (FileRow) -> Unit)

val LocalFilePreview = staticCompositionLocalOf<FilePreview?> { null }

/** What a tap on [r] does: show it in the preview pane first on a wide tablet, else open it. */
internal fun FilePreview?.tap(r: FileRow) {
    if (this != null && key != r.key) pick(r) else r.open()
}

/**
 * Home's preview pane beside the file list on a wide tablet (#1095): the chosen file's first page
 * large, its name, size and where it was left, an Open (or Continue reading) button and its
 * actions, and its first pages under it.
 */
@Composable
fun HomePreviewPane(vm: AppViewModel, row: FileRow?, onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    val c = pdfColors
    Box(modifier.fillMaxSize().background(c.surfaceRaised).safeTopPadding(), contentAlignment = Alignment.Center) {
        if (row == null) {
            EmptyState(LucideIcons.FileText, stringResource(R.string.home_welcome), stringResource(R.string.home_no_recent_body), stringResource(R.string.home_open_pdf), onBrowse)
            return@Box
        }
        val recent = vm.recentList.firstOrNull { it.uri == row.key }
        BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp)) {
            val side = maxWidth >= 640.dp
            val thumbW = if (side) 300 else 240
            val content = @Composable {
                FileThumb(vm, row.thumbPath, thumbW, (thumbW * 1.3f).toInt())
            }
            val info = @Composable { Info(vm, row, recent) }
            if (side) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally)) {
                    content()
                    Box(Modifier.widthIn(max = 300.dp)) { info() }
                }
            } else {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    content()
                    Box(Modifier.widthIn(max = 360.dp)) { info() }
                }
            }
        }
    }
}

@Composable
private fun Info(vm: AppViewModel, row: FileRow, recent: io.github.artcraftandroid.pdfcraft.engine.RecentFile?) {
    val c = pdfColors
    Column {
        Text(row.name.removeSuffix(".pdf").removeSuffix(".PDF"), color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Text(
            listOfNotNull(row.location.takeUnless { it.startsWith("/") }, whenLabel(row.date), row.size.takeIf { it > 0 }?.let { formatSize(it) }).joinToString("  •  "),
            color = c.textSecondary, fontSize = 13.sp,
        )
        val pages = recent?.pages ?: 0
        val reading = recent != null && pages > 1 && recent.lastPage > 0
        if (reading) {
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.divider)) {
                Box(Modifier.fillMaxWidth((recent!!.lastPage + 1f) / pages).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.accent))
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.viewer_page_of, recent!!.lastPage + 1, pages), color = c.textSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.height(20.dp))
        val open = stringResource(if (reading) R.string.study_continue_reading else R.string.common_open)
        Box(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.accent).clickable(role = Role.Button, onClick = row.open),
            contentAlignment = Alignment.Center,
        ) { Text(open, color = c.onAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaneAction(LucideIcons.Share2, stringResource(R.string.common_share), Modifier.weight(1f)) { vm.home.shareFile(row) }
            PaneAction(
                LucideIcons.Star, stringResource(if (row.starred) R.string.home_unstar else R.string.home_star), Modifier.weight(1f),
                tint = if (row.starred) Color(0xFFF5B800) else null,
            ) { vm.settings.setStarred(row.key, !row.starred) }
            PaneAction(LucideIcons.Printer, stringResource(R.string.home_print), Modifier.weight(1f)) { vm.home.printFile(row) }
            PaneAction(LucideIcons.EllipsisVertical, stringResource(R.string.home_more_options_for, row.name), Modifier.weight(1f)) {
                // Remove from recent only for a file that is in Recent (an On device file can be shown here too)
                vm.home.fileSheet = row to (recent != null)
            }
        }
    }
}

@Composable
private fun PaneAction(icon: ImageVector, label: String, modifier: Modifier, tint: Color? = null, onClick: () -> Unit) {
    val c = pdfColors
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, c.divider, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint ?: c.icon, modifier = Modifier.size(20.dp)) }
}
