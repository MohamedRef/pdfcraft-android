package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.folioscan.mobile.ScanActivity
import org.folioscan.mobile.ScanArchive
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ScannerTab(vm: AppViewModel) {
    BackHandler { vm.home.leaveScanner() }
    val context = LocalContext.current
    val c = pdfColors
    var entries by remember { mutableStateOf<List<ScanArchive.Entry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val recent = vm.scanRecent
    val thumbnailGate = remember { Semaphore(1) }
    fun refresh() {
        scope.launch {
            entries = withContext(Dispatchers.IO) { ScanArchive.entries(context.applicationContext) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) {
        refresh()
        recent.refresh()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
                recent.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun launchScanner(action: String, documentId: Long? = null) {
        val intent = Intent(context, ScanActivity::class.java).setAction(action)
        documentId?.let { intent.putExtra(ScanActivity.EXTRA_DOCUMENT_ID, it) }
        vm.intents.trySend(intent)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(c.home).statusBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(stringResource(R.string.home_tab_scanner), color = c.text, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                ScannerAction(LucideIcons.Camera, stringResource(R.string.tools_scan_document), c.toolAccent, true) { launchScanner(ScanActivity.ACTION_CAMERA) }
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                    ScannerAction(LucideIcons.Images, stringResource(R.string.home_photos), c.surface, false, Modifier.weight(1f)) { launchScanner(ScanActivity.ACTION_PHOTOS) }
                    ScannerAction(LucideIcons.FolderOpen, stringResource(R.string.scanner_import_files), c.surface, false, Modifier.weight(1f)) { launchScanner(ScanActivity.ACTION_FILES) }
                }
                ScannerAction(LucideIcons.Settings2, stringResource(R.string.scanner_settings), c.surface, false) { launchScanner(ScanActivity.ACTION_SETTINGS) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.scanner_archive_title), color = c.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.scanner_refresh), color = c.accent, fontSize = 13.sp, modifier = Modifier.clickable(onClick = ::refresh).padding(8.dp))
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.scanner_search_hint)) },
                leadingIcon = { Icon(LucideIcons.Search, null) },
            )
        }
        val needle = query.trim()
        val filteredEntries = entries.filter { needle.isEmpty() || it.title.contains(needle, ignoreCase = true) }
        val filteredRecent = recent.list.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
        if (loaded && filteredEntries.isEmpty() && filteredRecent.isEmpty()) {
            item {
                Text(stringResource(R.string.scanner_archive_empty), color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
            }
        }
        items(filteredEntries, key = { "draft-${it.id}" }) { entry ->
            val thumbnail by produceState<android.graphics.Bitmap?>(null, entry.id, entry.updatedMillis) {
                value = runCatching {
                    thumbnailGate.withPermit { withContext(Dispatchers.IO) { ScanArchive.thumbnail(context.applicationContext, entry) } }
                }.getOrNull()
            }
            val updated = remember(entry.updatedMillis) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.updatedMillis))
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface)
                    .clickable { launchScanner(ScanActivity.ACTION_EDIT_DRAFT, entry.id) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (thumbnail != null) {
                    Image(thumbnail!!.asImageBitmap(), null, modifier = Modifier.size(48.dp, 62.dp).clip(RoundedCornerShape(5.dp)))
                } else {
                    Icon(LucideIcons.FileText, null, tint = c.icon, modifier = Modifier.size(23.dp))
                }
                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                    Text(entry.title.takeIf { it.isNotBlank() } ?: stringResource(R.string.scanner_untitled), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text(pluralStringResource(R.plurals.scanner_page_count, entry.pageCount, entry.pageCount) + " · " + updated, color = c.textSecondary, fontSize = 12.sp, maxLines = 1)
                }
                Icon(LucideIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(18.dp))
            }
        }
        if (filteredRecent.isNotEmpty() || (recent.on() && needle.isEmpty())) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.scan_recent_title), color = c.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.scanner_manage), color = c.toolAccent, fontSize = 13.sp, modifier = Modifier.clickable { recent.show() }.padding(8.dp))
                }
            }
            if (filteredRecent.isEmpty()) {
                item { Text(stringResource(R.string.scan_recent_empty), color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)) }
            }
            items(filteredRecent, key = { "kept-${it.id}" }) { entry ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface)
                        .clickable { recent.open(entry.id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(LucideIcons.FileText, null, tint = c.icon, modifier = Modifier.size(23.dp))
                    Column(Modifier.weight(1f).padding(start = 13.dp)) {
                        Text(io.github.artcraftandroid.pdfcraft.ui.scan.scanRecentName(entry), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val updated = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.savedAt))
                        Text(pluralStringResource(R.plurals.scan_recent_pages, entry.pages, entry.pages) + " · " + updated, color = c.textSecondary, fontSize = 12.sp, maxLines = 1)
                    }
                    Icon(LucideIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ScannerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    background: androidx.compose.ui.graphics.Color,
    prominent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = pdfColors
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(background).clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = if (prominent) 17.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (prominent) androidx.compose.ui.graphics.Color.White else c.icon, modifier = Modifier.size(21.dp))
        Text(title, color = if (prominent) androidx.compose.ui.graphics.Color.White else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
    }
}
