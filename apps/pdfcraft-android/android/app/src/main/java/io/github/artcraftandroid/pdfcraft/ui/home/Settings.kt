package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.AppLanguage
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfField
import io.github.artcraftandroid.pdfcraft.ui.PdfSwitch
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import io.github.artcraftandroid.pdfcraft.ui.scan.ScanModelsSection
import io.github.artcraftandroid.pdfcraft.ui.scan.ScanUprightSetting

/**
 * Settings' pages (#447). Home lists them in groups; each holds the settings of one thing. The
 * owner's path to the log, Settings > About > Diagnostics, still works: About links to Diagnostics,
 * which is also on Settings' own page.
 */
enum class SettingsPage(@StringRes val title: Int) {
    Root(R.string.home_settings),
    Reading(R.string.settings_reading),
    Pen(R.string.home_section_pen),
    Forms(R.string.home_section_forms),
    Keyboard(R.string.home_section_keyboard),
    Scan(R.string.settings_scanner),
    Library(R.string.settings_library),
    Backup(R.string.backup_section),
    Updates(R.string.updater_title),
    Diagnostics(R.string.home_section_diagnostics),
    ScanTesting(R.string.scan_lab_section),
    PenLab(R.string.pen_lab_title),
    Help(R.string.home_help_support),
    About(R.string.home_about_app),
}

/** The pages above [page]: Scanner testing and the Pen lab sit in Diagnostics, everything else in Settings. */
internal fun settingsStack(page: SettingsPage): List<SettingsPage> = when (page) {
    SettingsPage.Root -> listOf(SettingsPage.Root)
    SettingsPage.ScanTesting -> listOf(SettingsPage.Root, SettingsPage.Diagnostics, SettingsPage.ScanTesting)
    SettingsPage.PenLab -> listOf(SettingsPage.Root, SettingsPage.Diagnostics, SettingsPage.PenLab)
    else -> listOf(SettingsPage.Root, page)
}

/** PdfCraft for Android's own repository: its help, its issues and its source. */
internal const val APP_REPO = "https://github.com/MohamedRef/pdfcraft-android"

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val c = pdfColors
    // kept across rotation; Home's update card and the like open straight on a page
    var stack by rememberSaveable { mutableStateOf(settingsStack(vm.home.settingsStartPage).map { it.name }) }
    val page = SettingsPage.valueOf(stack.last())
    val open = { p: SettingsPage -> stack = stack + p.name }
    val studio = io.github.artcraftandroid.pdfcraft.ui.useSidePanels()
    // side by side (#1095) the page beside the list is not a step back
    val back = { if (stack.size <= (if (studio) 2 else 1)) vm.home.settingsOpen = false else stack = stack.dropLast(1) }
    DisposableEffect(Unit) { onDispose { vm.home.openSettings(SettingsPage.Root, show = false) } }
    BackHandler(onBack = back)
    if (studio) {
        // Studio (#1095): the list of pages beside the page itself, rather than one after the other
        val shown = if (stack.size > 1) page else SettingsPage.Reading
        val pick = { p: SettingsPage -> stack = listOf(SettingsPage.Root.name, p.name) }
        // the list's width is the person's: its divider drags (#1095)
        val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
        val listMax = screen - io.github.artcraftandroid.pdfcraft.ui.PaneDividerTouch - 400.dp
        val listWidth = io.github.artcraftandroid.pdfcraft.ui.rememberPaneWidth("settings_list", 380.dp, 280.dp, listMax)
        Row(Modifier.fillMaxSize().background(c.surface).safeTopPadding().navigationBarsPadding()) {
            Column(Modifier.width(listWidth.value).fillMaxHeight()) {
                SettingsTitleBar(stringResource(SettingsPage.Root.title)) { vm.home.settingsOpen = false }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalSettingsShown provides stringResource(shown.title)) { RootPage(vm, pick) }
                    Spacer(Modifier.height(24.dp))
                }
            }
            io.github.artcraftandroid.pdfcraft.ui.PaneDivider(listWidth, "settings_list", 380.dp, 280.dp, listMax)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                // a page within a page (Diagnostics' Scanner testing) comes back to its parent
                SettingsTitleBar(stringResource(shown.title), if (stack.size > 2) back else null)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Column(Modifier.widthIn(max = io.github.artcraftandroid.pdfcraft.ui.ReadableMaxWidth).fillMaxWidth()) {
                        SettingsPageBody(vm, shown) { stack = stack + it.name }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(c.surface).safeTopPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), back)
            }
            Text(
                stringResource(page.title), color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp).semantics { heading() },
            )
        }
        // a readable column on a tablet, centred (#613)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
          Column(Modifier.widthIn(max = io.github.artcraftandroid.pdfcraft.ui.ReadableMaxWidth).fillMaxWidth()) {
            SettingsPageBody(vm, page, open)
            Spacer(Modifier.height(24.dp))
          }
        }
    }
}

/** The title bar over a settings page: Back when there is somewhere to go back to, and the page's name. */
@Composable
private fun SettingsTitleBar(title: String, onBack: (() -> Unit)?) {
    val c = pdfColors
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), onBack) }
        } else Spacer(Modifier.width(20.dp))
        Text(
            title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp).semantics { heading() },
        )
    }
}

/** One settings page's rows. */
@Composable
private fun SettingsPageBody(vm: AppViewModel, page: SettingsPage, open: (SettingsPage) -> Unit) {
            when (page) {
                SettingsPage.Root -> RootPage(vm, open)
                SettingsPage.Reading -> ReadingPage(vm)
                SettingsPage.Pen -> PenPage(vm)
                SettingsPage.Forms -> FormsPage(vm)
                SettingsPage.Keyboard -> KeyboardPage(vm)
                SettingsPage.Scan -> ScanPage(vm)
                SettingsPage.Library -> LibraryPage(vm)
                SettingsPage.Backup -> BackupPage(vm)
                SettingsPage.Updates -> UpdatesPage(vm)
                SettingsPage.Diagnostics -> DiagnosticsPage(vm, open)
                SettingsPage.ScanTesting -> ScanLabSettings(vm)
                SettingsPage.PenLab -> PenLabSettings(vm)
                SettingsPage.Help -> HelpPage(vm)
                SettingsPage.About -> AboutPage(vm, open)
            }
}

// ---- Building blocks: one look for every page ------------------------------------------------

/** A group's title, announced as a heading. */
@Composable
internal fun SettingsHeader(title: String) {
    Text(
        title, color = pdfColors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A short explanation under a group; rows carry their own in [summary]. */
@Composable
internal fun SettingsNote(text: String, color: Color = pdfColors.textSecondary) {
    Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp))
}

@Composable
private fun RowScope.Label(title: String, summary: String?, enabled: Boolean, titleColor: Color = pdfColors.text) {
    val c = pdfColors
    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
        Text(title, color = if (enabled) titleColor else titleColor.copy(alpha = 0.38f), fontSize = 16.sp)
        if (!summary.isNullOrBlank()) {
            Text(summary, color = if (enabled) c.textSecondary else c.textSecondary.copy(alpha = 0.38f), fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun RowIcon(icon: ImageVector?, enabled: Boolean, tint: Color = pdfColors.icon) {
    if (icon == null) return
    Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.38f), modifier = Modifier.size(24.dp))
    Spacer(Modifier.width(16.dp))
}

/** A row that opens a page or runs an action; its summary is read with it. */
@Composable
internal fun SettingsRow(
    title: String,
    onClick: () -> Unit,
    summary: String? = null,
    icon: ImageVector? = null,
    chevron: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = pdfColors
    // side by side (#1095), the page shown beside the list is marked in it, and needs no chevron
    val shown = chevron && LocalSettingsShown.current == title
    val beside = chevron && LocalSettingsShown.current != null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(if (shown) Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp)).background(c.accent.copy(alpha = 0.12f)) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = if (shown) 12.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon, enabled, if (destructive) c.red else if (shown) c.accent else c.icon)
        Label(title, summary, enabled, if (destructive) c.red else if (shown) c.accent else c.text)
        if (trailing != null) trailing()
        if (chevron && !beside) Icon(LucideIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.padding(start = 8.dp).size(20.dp))
    }
}

/** The title of the page shown beside Settings' list on a wide tablet (#1095); null elsewhere. */
internal val LocalSettingsShown = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }

/** A switch: the whole row is one control, announced with its state (#448). */
@Composable
internal fun SettingsSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit, summary: String? = null, icon: ImageVector? = null, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon, enabled)
        Label(title, summary, enabled)
        Spacer(Modifier.width(12.dp))
        PdfSwitch(checked, null)
    }
}

/** A few values as pills; each is a radio button that says whether it is chosen (#448). */
@Composable
internal fun <T> SettingsPills(values: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    val c = pdfColors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((value, name) in values) {
            val on = value == selected
            Text(
                name, color = if (on) c.onAccent else c.text, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) c.accent else c.surfaceRaised)
                    .selectable(selected = on, role = Role.RadioButton) { onPick(value) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** A setting with a few values: its title, the values as pills (they scroll when the line is short), and what it does. */
@Composable
internal fun <T> SettingsChoice(title: String, values: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, body: String? = null) {
    Text(title, color = pdfColors.text, fontSize = 16.sp, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp))
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
        SettingsPills(values, selected, onPick)
    }
    if (body != null) SettingsNote(body)
}

/** Asks before a link opens the browser, the same way everywhere in Settings (#463). */
@Composable
internal fun rememberLeaving(): (String) -> Unit {
    val uri = LocalUriHandler.current
    var leaving by remember { mutableStateOf<String?>(null) }
    leaving?.let { url ->
        PdfDialog(
            onDismiss = { leaving = null }, title = stringResource(R.string.home_leaving_title), confirm = stringResource(R.string.home_continue), onConfirm = { leaving = null; uri.openUri(url) },
        ) { Text(stringResource(R.string.home_leaving_body), color = pdfColors.text, fontSize = 14.sp) }
    }
    return { leaving = it }
}

/** Asks before an action that removes something (#448). */
@Composable
private fun rememberConfirm(title: String, confirm: String, body: String? = null, action: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    if (asking) PdfDialog(
        onDismiss = { asking = false }, title = title, confirm = confirm, destructive = true,
        onConfirm = { asking = false; action() },
        content = body?.let { { Text(it, color = pdfColors.text, fontSize = 14.sp) } },
    )
    return { asking = true }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), content = content)

// ---- Settings' own page ------------------------------------------------------------------------

@Composable
private fun RootPage(vm: AppViewModel, open: (SettingsPage) -> Unit) {
    val c = pdfColors
    val context = LocalContext.current
    val version = "${vm.home.appVersion} (${installedVersionCode(context)})"
    // an update waiting shows first; About, at the end, carries the version (#463)
    UpdaterState.candidate?.let { update ->
        SettingsRow(
            stringResource(R.string.updater_available), { open(SettingsPage.Updates) },
            summary = "${update.version} (${update.apkVersionCode})", icon = LucideIcons.Sparkles, chevron = true,
            trailing = { Box(Modifier.size(9.dp).background(c.red, CircleShape)) },
        )
    }

    SettingsHeader(stringResource(R.string.settings_group_documents))
    SettingsRow(stringResource(R.string.settings_reading), { open(SettingsPage.Reading) }, stringResource(R.string.settings_reading_summary), LucideIcons.BookOpenCheck, chevron = true)
    SettingsRow(stringResource(R.string.home_section_pen), { open(SettingsPage.Pen) }, stringResource(R.string.settings_pen_summary), LucideIcons.PenLine, chevron = true)
    SettingsRow(stringResource(R.string.home_section_forms), { open(SettingsPage.Forms) }, stringResource(R.string.settings_forms_summary), LucideIcons.TextCursorInput, chevron = true)
    SettingsRow(
        stringResource(R.string.home_section_keyboard), { open(SettingsPage.Keyboard) },
        stringResource(if (vm.settings.keyboardShortcuts) R.string.settings_on else R.string.settings_off), LucideIcons.SquareTerminal, chevron = true,
    )

    // save to originals other apps lend read-only, with Android's All files access (#491)
    if (io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.offered) {
        SettingsRow(
            stringResource(R.string.all_files_setting), { io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.openSettings(context) },
            stringResource(if (vm.settings.allFilesAccess) R.string.all_files_setting_on else R.string.all_files_setting_off), LucideIcons.Save, chevron = true,
        )
    }

    SettingsHeader(stringResource(R.string.settings_group_tools))
    SettingsRow(stringResource(R.string.settings_scanner), { open(SettingsPage.Scan) }, stringResource(R.string.settings_scanner_summary), LucideIcons.Scan, chevron = true)
    SettingsRow(stringResource(R.string.settings_library), { open(SettingsPage.Library) }, stringResource(R.string.settings_library_summary), LucideIcons.FileSearch, chevron = true)

    SettingsHeader(stringResource(R.string.settings_group_app))
    // the app's own language: the phone's, or one it ships, each named in itself (#1020)
    val activity = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    }
    if (activity != null) {
        val language = remember { AppLanguage.current(context) }
        val phone = stringResource(R.string.settings_language_phone)
        val choices = listOf(AppLanguage.PHONE to phone) + AppLanguage.shipped.map { tag ->
            val locale = java.util.Locale.forLanguageTag(tag)
            tag to locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        }
        SettingsChoice(
            stringResource(R.string.settings_language), choices, language,
            { AppLanguage.set(activity, it) }, stringResource(R.string.settings_language_body),
        )
    }
    val backupName = remember(vm.backups.backupTree) { vm.backups.backupFolderName() }
    val backupSummary = when {
        vm.backups.backupTree == null -> stringResource(R.string.settings_off)
        vm.backups.backupFailed -> stringResource(R.string.backup_status_failed)
        else -> stringResource(R.string.backup_folder_is, backupName ?: "")
    }
    SettingsRow(stringResource(R.string.backup_section), { open(SettingsPage.Backup) }, backupSummary, LucideIcons.FileArchive, chevron = true)
    // a store's install is updated by the store: the page then holds only the version history
    val updatesSummary = if (UpdaterState.enabled(context)) R.string.settings_updates_summary else R.string.settings_history_summary
    SettingsRow(stringResource(R.string.updater_title), { open(SettingsPage.Updates) }, stringResource(updatesSummary), LucideIcons.CircleFadingArrowUp, chevron = true)

    SettingsHeader(stringResource(R.string.settings_group_support))
    SettingsRow(
        stringResource(R.string.home_section_diagnostics), { open(SettingsPage.Diagnostics) },
        stringResource(if (vm.settings.recordDiagnostics) R.string.settings_diagnostics_recording else R.string.settings_off), LucideIcons.Activity, chevron = true,
    )
    SettingsRow(stringResource(R.string.home_help_support), { open(SettingsPage.Help) }, stringResource(R.string.settings_help_summary), LucideIcons.CircleHelp, chevron = true)
    SettingsRow(stringResource(R.string.home_about_app), { open(SettingsPage.About) }, version, LucideIcons.Info, chevron = true)
}

// ---- Documents --------------------------------------------------------------------------------

@Composable
private fun ReadingPage(vm: AppViewModel) = Group {
    val s = vm.settings
    SettingsSwitch(stringResource(R.string.home_status_bar_in_documents), s.statusBarInDocuments, { s.updateStatusBarInDocuments(it) }, stringResource(R.string.home_status_bar_in_documents_body))
    SettingsSwitch(stringResource(R.string.compact_previews), s.compactPreviews, { s.updateCompactPreviews(it) }, stringResource(R.string.compact_previews_body))
}

@Composable
private fun PenPage(vm: AppViewModel) = Group {
    // the same settings as Draw's Pens sheet: one state, so both places stay in step
    val prefs = vm.settings.toolPrefs
    var authorDialog by remember { mutableStateOf(false) }
    SettingsSwitch(stringResource(R.string.toolbar_stylus_only), prefs.stylusOnly, { prefs.updateStylusOnly(it) }, stringResource(R.string.ink_pen_only_explanation))
    SettingsSwitch(stringResource(R.string.toolbar_snap_to_shape), prefs.snapToShape, { prefs.updateSnapToShape(it) })
    // how much hand tremor every pen's line loses (#569); the middle is each pen as it comes
    val steady = stringResource(R.string.ink_stabilisation_percent, Math.round(prefs.penStabilisation * 100f))
    Text(stringResource(R.string.ink_stabilisation), color = pdfColors.text, fontSize = 15.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
    Text(stringResource(R.string.ink_stabilisation_explanation), color = pdfColors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp))
    androidx.compose.material3.Slider(
        value = prefs.penStabilisation, onValueChange = { prefs.updatePenStabilisation(it) }, valueRange = 0f..1f, steps = 19,
        modifier = Modifier.padding(horizontal = 20.dp).semantics { contentDescription = steady },
    )
    SettingsRow(stringResource(R.string.home_author_title), { authorDialog = true }, summary = prefs.author.ifBlank { stringResource(R.string.home_author_hint) })
    if (authorDialog) {
        var name by remember { mutableStateOf(prefs.author) }
        PdfDialog(
            onDismiss = { authorDialog = false }, title = stringResource(R.string.home_author_title),
            confirm = stringResource(R.string.common_ok), onConfirm = { prefs.author = name.trim(); authorDialog = false; vm.home.prefsChanged++ },
        ) { PdfField(name, { name = it }, stringResource(R.string.common_your_name)) }
    }
}

@Composable
private fun FormsPage(vm: AppViewModel) = Group {
    val e = vm.editor
    val saved = e.details.values
    SettingsRow(
        stringResource(R.string.details_title), { e.editingDetails = true },
        if (saved.isEmpty()) stringResource(R.string.details_none_saved) else saved.keys.map { stringResource(it.label) }.joinToString(stringResource(R.string.common_list_separator)),
    )
    if (saved.isNotEmpty()) {
        val delete = stringResource(R.string.details_delete)
        SettingsRow(delete, rememberConfirm(delete, stringResource(R.string.common_delete), stringResource(R.string.details_delete_body)) { e.details.clear() }, destructive = true)
    }
    SheetDivider(vertical = 8.dp)
    SettingsSwitch(stringResource(R.string.home_offer_suggestions), e.formSuggestions, { e.updateFormSuggestions(it) })
    val title = stringResource(R.string.home_clear_suggestions)
    val clear = rememberConfirm(title, stringResource(R.string.common_clear)) { e.clearFormSuggestions() }
    SettingsRow(title, clear)
}

@Composable
private fun KeyboardPage(vm: AppViewModel) = Group {
    val s = vm.settings
    SettingsSwitch(stringResource(R.string.home_keyboard_shortcuts), s.keyboardShortcuts, { s.updateKeyboardShortcuts(it) }, stringResource(R.string.home_keyboard_shortcuts_body))
    SettingsSwitch(stringResource(R.string.volume_keys), s.volumeKeys, { s.updateVolumeKeys(it) }, stringResource(R.string.volume_keys_body))
}

// ---- Tools ------------------------------------------------------------------------------------

@Composable
private fun ScanPage(vm: AppViewModel) = Group {
    var autoUpright by remember { mutableStateOf(ScanUprightSetting.get(vm.settings.appPrefs)) }
    SettingsSwitch(stringResource(R.string.settings_scan_upright), autoUpright, { autoUpright = it; ScanUprightSetting.set(vm.settings.appPrefs, it) }, stringResource(R.string.settings_scan_upright_body))
    SheetDivider(vertical = 8.dp)
    // the scanner's models: what is installed and whether it is accepted (#289)
    ScanModelsSection(vm.engine, vm.settings.recordDiagnostics)
}

@Composable
private fun LibraryPage(vm: AppViewModel) = Group {
    val st = vm.study
    SettingsHeader(stringResource(R.string.library_title))
    SettingsSwitch(stringResource(R.string.library_index_switch), st.libraryIndexing, { st.updateLibraryIndexing(it) }, stringResource(R.string.library_index_body))
    val wipeTitle = stringResource(R.string.library_wipe_index)
    SettingsRow(wipeTitle, rememberConfirm(wipeTitle, stringResource(R.string.common_delete)) { st.wipeLibraryIndex() })
    SettingsHeader(stringResource(R.string.study_section))
    // the categories (#560): Home's card and the library group documents by them
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { st.refreshStudy() }
    val parts = ArrayList<String>()
    for ((id, ms) in st.studyWeekByCategory) {
        val min = ms / 60_000
        val label = st.libraryData.category(id.ifEmpty { null })?.let { categoryName(it) } ?: stringResource(R.string.category_no_category)
        parts += stringResource(R.string.study_category_time, label, min / 60, min % 60)
    }
    val perCategory = parts.joinToString(stringResource(R.string.common_list_separator))
    SettingsRow(stringResource(R.string.category_edit), { editing = true }, summary = perCategory.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.study_week_by_category, it) }, chevron = true)
    if (editing) ManageCategories(vm) { editing = false }
    val clearTitle = stringResource(R.string.study_clear_stats)
    SettingsRow(clearTitle, rememberConfirm(clearTitle, stringResource(R.string.common_clear)) { st.clearStudyStats() }, summary = stringResource(R.string.study_stats_body))
}

// ---- App --------------------------------------------------------------------------------------

@Composable
private fun BackupPage(vm: AppViewModel) = Group {
    val c = pdfColors
    val b = vm.backups
    val backupName = remember(b.backupTree) { b.backupFolderName() }
    if (b.backupTree == null) {
        // off: what it does, then the one thing to do, as a filled button (a plain row read as a heading)
        SettingsNote(stringResource(R.string.backup_body))
        PrimaryButton(stringResource(R.string.backup_choose_folder), modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth()) { b.chooseBackupFolder() }
    } else {
        SettingsRow(stringResource(R.string.backup_folder_is, backupName ?: ""), { b.chooseBackupFolder() }, icon = LucideIcons.FolderOpen) {
            Text(stringResource(R.string.scan_sync_change_folder), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
        }
        // a number picked when more were offered (50) stays shown until another is picked
        val keeps = (listOf(2, 5, 10, 20) + b.backupKeep).distinct().sorted()
        SettingsChoice(stringResource(R.string.backup_keep_label), keeps.map { it to it.toString() }, b.backupKeep, { b.updateBackupKeep(it) })
        val status = when {
            b.backupFailed -> stringResource(R.string.backup_status_failed)
            b.backupLast > 0 -> stringResource(R.string.backup_status_last, android.text.format.DateUtils.getRelativeTimeSpanString(b.backupLast).toString())
            else -> stringResource(R.string.backup_status_none)
        }
        SettingsNote(status, if (b.backupFailed) c.red else c.textSecondary)
        if (b.backupFailed) SettingsRow(stringResource(R.string.backup_retry), { b.flushBackups() })
        val deleteTitle = stringResource(R.string.backup_delete_all)
        val confirmDelete = rememberConfirm(deleteTitle, stringResource(R.string.common_delete), stringResource(R.string.backup_delete_all_confirm)) { b.deleteAllBackups() }
        SettingsRow(deleteTitle, confirmDelete, stringResource(if (b.deletingBackups) R.string.backup_deleting else R.string.backup_delete_all_body), enabled = !b.deletingBackups, destructive = true)
        // what Turn off does with the backups made and the copies not yet written (#463)
        SettingsRow(stringResource(R.string.backup_turn_off), { b.turnOffBackups() }, summary = stringResource(R.string.backup_turn_off_body))
        SettingsNote(stringResource(R.string.backup_body))
    }
}

/** Checking, downloading and the automatic check, together (#447), then what changed in each version. */
@Composable
private fun UpdatesPage(vm: AppViewModel) = Group {
    if (UpdaterState.enabled(LocalContext.current)) {
        UpdateChecks()
        SheetDivider(vertical = 8.dp)
    }
    VersionHistory(vm.home.appVersion)
}

@Composable
private fun UpdateChecks() {
    val context = LocalContext.current
    var autoCheck by remember { mutableStateOf(UpdaterState.autoCheckOn(context)) }
    SettingsSwitch(stringResource(R.string.updater_auto_check), autoCheck, { autoCheck = it; UpdaterState.setAutoCheck(context, it) }, stringResource(R.string.updater_auto_check_body))
    SheetDivider(vertical = 8.dp)
    UpdatePanel(showTitle = false)
    // when the last check ran and what it found, also before an update exists (#463)
    val last = remember(UpdaterState.checking) { UpdaterState.lastCheck(context) }
    if (last.first > 0L && !UpdaterState.checking) {
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(last.first).toString()
        val upToDate = last.second == UpdaterState.RESULT_CURRENT && UpdaterState.candidate == null
        SettingsNote(stringResource(if (upToDate) R.string.updater_last_checked_current else R.string.updater_last_checked, ago))
    }
}

// ---- Support ----------------------------------------------------------------------------------

/** The diagnostics log, and the scanner's testing options that need it (#288). */
@Composable
private fun DiagnosticsPage(vm: AppViewModel, open: (SettingsPage) -> Unit) = Group {
    val s = vm.settings
    SettingsSwitch(stringResource(R.string.home_record_diagnostics), s.recordDiagnostics, { s.updateRecordDiagnostics(it) }, stringResource(R.string.home_record_diagnostics_body))
    if (s.recordDiagnostics) {
        SettingsRow(stringResource(R.string.home_share_diagnostics), { s.shareDiagnostics() }, icon = LucideIcons.Share2)
        SettingsRow(stringResource(R.string.common_save_downloads), { s.saveDiagnosticsToDownloads() }, icon = LucideIcons.FileDown)
        val clearTitle = stringResource(R.string.home_clear_diagnostics)
        SettingsRow(clearTitle, rememberConfirm(clearTitle, stringResource(R.string.common_clear)) { s.clearDiagnostics() }, icon = LucideIcons.Trash2)
        // testing option (#453): open files from other apps in place, or copy them in as before
        SettingsSwitch(stringResource(R.string.open_in_place), s.openInPlace, { s.updateOpenInPlace(it) }, stringResource(R.string.open_in_place_body))
    }
    SheetDivider(vertical = 8.dp)
    // always listed, so it can be found; usable while the log is recorded
    SettingsRow(
        stringResource(R.string.scan_lab_section), { open(SettingsPage.ScanTesting) },
        summary = stringResource(if (s.recordDiagnostics) R.string.settings_scan_testing_summary else R.string.settings_scan_testing_needs_log),
        icon = LucideIcons.Wrench, chevron = true, enabled = s.recordDiagnostics,
    )
    // each pen's dials, tuned on the phone (#569); usable without the log, written to it on request
    SettingsRow(stringResource(R.string.pen_lab_title), { open(SettingsPage.PenLab) }, summary = stringResource(R.string.pen_lab_summary), icon = LucideIcons.PenLine, chevron = true)
}

@Composable
private fun HelpPage(vm: AppViewModel) = Group {
    val leave = rememberLeaving()
    SettingsRow(stringResource(R.string.tips_title), { vm.tipsOpen = true }, icon = LucideIcons.Lightbulb)
    SettingsRow(stringResource(R.string.home_help), { leave("$APP_REPO#readme") }, icon = LucideIcons.CircleHelp, trailing = { LinkOut() })
    SettingsRow(stringResource(R.string.home_report_problem), { leave("$APP_REPO/issues") }, icon = LucideIcons.MessageSquare, trailing = { LinkOut() })
}

@Composable
internal fun LinkOut() = Icon(LucideIcons.ExternalLink, null, tint = pdfColors.icon, modifier = Modifier.padding(start = 8.dp).size(18.dp))

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AboutPage(vm: AppViewModel, open: (SettingsPage) -> Unit) = Group {
    val c = pdfColors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val leave = rememberLeaving()
    // a missing engine library shows "?" rather than closing the app
    val engine = remember { runCatching { io.github.artcraftandroid.pdfcraft.core.engineVersion() }.getOrDefault("?") }
    val version = stringResource(R.string.home_version, "${vm.home.appVersion} (${installedVersionCode(context)})", engine)
    val copied = stringResource(R.string.home_version_copied)
    val copyLabel = stringResource(R.string.settings_copy_version)
    val copy = { clipboard.setText(AnnotatedString(version)); vm.tell(copied) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 16.dp)
            // a tap copies the version too, not only a long press (#447)
            .combinedClickable(onClickLabel = copyLabel, onLongClickLabel = copyLabel, onLongClick = copy, onClick = copy),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_launcher_tile), null, modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.app_name), color = c.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(version, color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp).widthIn(max = 480.dp))
        Text(copyLabel, color = c.accent, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
    SheetDivider()
    SettingsRow(stringResource(R.string.updater_title), { open(SettingsPage.Updates) }, icon = LucideIcons.CircleFadingArrowUp, chevron = true)
    // the project's page (#1286); its name is the same in every language
    SettingsRow("GitHub", { leave(APP_REPO) }, stringResource(R.string.home_source_code), LucideIcons.CodeXml, trailing = { LinkOut() })
    // Settings > About > Diagnostics, the path the owner shares logs with
    SettingsRow(
        stringResource(R.string.home_section_diagnostics), { open(SettingsPage.Diagnostics) },
        stringResource(if (vm.settings.recordDiagnostics) R.string.settings_diagnostics_recording else R.string.settings_off), LucideIcons.Activity, chevron = true,
    )
    SettingsHeader(stringResource(R.string.home_section_legal))
    SettingsRow(stringResource(R.string.home_licences), { vm.home.showLicences = true }, chevron = true)
    SettingsRow(stringResource(R.string.home_engine), { leave("https://github.com/storytold/pdfcraft") }, trailing = { LinkOut() })
    SettingsNote(stringResource(R.string.home_legal_notice))
}
