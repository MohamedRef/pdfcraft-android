package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.home.HomeRoot
import io.github.artcraftandroid.pdfcraft.ui.home.SettingsScreen
import io.github.artcraftandroid.pdfcraft.ui.viewer.CertSignScreen
import io.github.artcraftandroid.pdfcraft.ui.viewer.CreateIdScreen
import io.github.artcraftandroid.pdfcraft.ui.viewer.IdPasswordDialog
import io.github.artcraftandroid.pdfcraft.ui.viewer.SignFieldChoiceDialog
import io.github.artcraftandroid.pdfcraft.ui.viewer.SignaturePadScreen
import io.github.artcraftandroid.pdfcraft.ui.viewer.AdaptiveViewer

/** Home or the viewer, and everything that can come over them: tools, settings, dialogs, snackbars. */
@Composable
fun AppRoot(vm: AppViewModel, onBrowse: () -> Unit, onPickSignatureImage: () -> Unit, onViewerBack: (() -> Unit)? = null) {
    val c = pdfColors
    val doc = vm.document
    // a message about a document goes when that document leaves the front (#618)
    LaunchedEffect(doc) {
        vm.messageBoard.frontChanged(doc)
        // and its Undo button goes when the tool in front takes a step of its own (#635): in Draw,
        // Undo would take back that stroke and not the edit the message names
        if (doc != null) {
            androidx.compose.runtime.snapshotFlow { doc.localUndo?.ownSteps?.invoke() == true }
                .collect { own -> if (own) vm.messageBoard.ownerChanged(doc) }
        }
    }
    // outside the viewer (which sets its own) the bar icons follow the app's theme, not the system's
    val view = androidx.compose.ui.platform.LocalView.current
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.compose.runtime.SideEffect {
        val window = activity?.window ?: return@SideEffect
        if (doc == null) {
            val insets = androidx.core.view.WindowCompat.getInsetsController(window, view)
            insets.isAppearanceLightStatusBars = !c.dark
            insets.isAppearanceLightNavigationBars = !c.dark
        }
    }
    // Back in the viewer closes the document (saving it) and returns to Home
    // (with other tabs open it goes Home and keeps them, #138)
    // the Pages screen over the viewer takes Back itself (#923)
    androidx.activity.compose.BackHandler(
        enabled = doc != null && vm.tools.toolScreen == null && !io.github.artcraftandroid.pdfcraft.ui.viewer.viewerBackStandsDown(doc.controller.pagesOpen),
    ) {
        io.github.artcraftandroid.pdfcraft.ui.viewer.logBack("document", doc)
        if (onViewerBack != null) onViewerBack() else vm.tabs.back()
    }
    // sideways, the camera cutout and the navigation bar sit at the sides: content stays between
    // them, on black, as the reference's does. With Extra Features' status bar in documents the
    // page goes under the camera too, as it does upright (#45): the viewer is laid out full width
    // and keeps its bars clear of the camera itself.
    // Home leaves the screen while a document is open; its list, search and place in it wait here (#1247)
    val homeState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val fullWidthViewer = doc != null && vm.settings.statusBarInDocuments
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (fullWidthViewer && doc != null) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))) { androidx.compose.runtime.key(doc) { Box(Modifier.fillMaxSize().screenEntrance()) { AdaptiveViewer(vm, doc, onViewerBack) } } }
        }
        Box(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .then(if (fullWidthViewer) Modifier else Modifier.background(c.surface)),
        ) {
            when {
                fullWidthViewer -> Unit
                // keyed on the document: another tab brings a fresh viewer, never this one's remembered state (#138)
                doc != null -> androidx.compose.runtime.key(doc) { Box(Modifier.fillMaxSize().screenEntrance()) { AdaptiveViewer(vm, doc, onViewerBack) } }
                else -> Box(Modifier.fillMaxSize().screenEntrance()) { homeState.SaveableStateProvider("home") { HomeRoot(vm, onBrowse) } }
            }
            // documents still open in tabs (#138): HomeRoot shows the way back, above its bottom bar (#615)
            // here rather than in the file's row: a sheet inside a scrolling list has no height to fill
            if (doc == null) vm.home.fileSheet?.let { (r, recent) -> io.github.artcraftandroid.pdfcraft.ui.home.FileSheet(vm, r, recent) { vm.home.fileSheet = null } }
            ScreenOver(vm.tools.toolScreen) { ToolScreenHost(vm, it) }
            vm.study.reviewing?.let { ReviewScreen(vm, it) }
            vm.study.cardDraft?.let { CardEditor(vm, it) }
            if (vm.study.newNotebookOpen) io.github.artcraftandroid.pdfcraft.ui.home.NewNotebookSheet(vm) { vm.study.newNotebookOpen = false }
            vm.signing.signaturePad?.let { SignaturePadScreen(vm, it, onPickSignatureImage) }
            vm.signing.certSign?.let { CertSignScreen(vm, it) }
            if (vm.signing.idCreate) CreateIdScreen(vm)
            ScreenOverWhile(vm.home.settingsOpen) { SettingsScreen(vm) }
            if (vm.home.showLicences) LicencesScreen(vm)
            // every open document as cards (#669), over Home or the viewer; a tool's own screen keeps the front
            if (vm.tabs.overviewOpen && vm.tools.toolScreen == null) io.github.artcraftandroid.pdfcraft.ui.viewer.TabsOverview(vm)

            if (vm.opening && doc == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = c.accent)
            if (doc?.info?.preparing == true) {
                Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 76.dp)
                    .background(c.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.document_preparing), color = c.text, fontSize = 12.sp)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp), color = c.accent)
                }
            }
            // over a document, just above its bottom bar (Draw's pens are taller than the others,
            // and a full-screen page has none) so a message never covers the pens (#618)
            val overViewer = doc != null && vm.tools.toolScreen == null
            val density = androidx.compose.ui.platform.LocalDensity.current
            MessageHost(
                vm,
                Modifier.align(Alignment.BottomCenter)
                    .then(if (overViewer) Modifier.padding(bottom = with(density) { doc.viewer.padBottom.toDp() } + 8.dp) else Modifier.navigationBarsPadding().padding(bottom = 72.dp))
                    .padding(horizontal = 8.dp),
            )

            vm.passwordRequest?.let { req -> PasswordDialog(req, req.file.name, req.wrong, vm::answerPassword) }
            vm.filePassword?.let { ask -> PasswordDialog(ask, ask.name, ask.wrong, ask::reply) }
            vm.signing.idImport?.let { IdPasswordDialog(vm, it) }
            if (vm.editor.editingDetails) io.github.artcraftandroid.pdfcraft.ui.viewer.DetailsDialog(vm.editor.details) { vm.editor.editingDetails = false }
            vm.signing.signFieldChoice?.let { (d, w) -> SignFieldChoiceDialog(vm, d, w) }
            if (vm.tipsOpen) FirstRunTipsDialog(onClose = { vm.tipsOpen = false })
            if (vm.authorPrompt) {
                var name by remember { mutableStateOf("") }
                PdfDialog(
                    onDismiss = { vm.authorPrompt = false }, title = stringResource(R.string.home_author_title),
                    confirm = stringResource(R.string.common_save), onConfirm = { vm.settings.toolPrefs.author = name.trim(); vm.authorPrompt = false; vm.home.prefsChanged++ },
                    dismiss = stringResource(R.string.root_skip),
                ) {
                    Text(stringResource(R.string.root_author_prompt_body), color = c.text, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    PdfField(name, { name = it }, stringResource(R.string.common_your_name))
                }
            }
            vm.readOnlyPrompt?.let { d ->
                // Save a copy is the main choice; Keep editing goes back; discarding is a separate,
                // confirmed step rather than a button next to the safe one (#191)
                var confirmDiscard by remember(d) { mutableStateOf(false) }
                if (confirmDiscard) {
                    PdfDialog(
                        onDismiss = { confirmDiscard = false }, title = stringResource(R.string.root_discard_title, d.name),
                        confirm = stringResource(R.string.root_discard), onConfirm = { vm.answerReadOnly(false) }, destructive = true,
                        dismiss = stringResource(R.string.common_cancel), onDismissButton = { confirmDiscard = false },
                    ) { Text(stringResource(R.string.root_discard_body), color = c.text, fontSize = 14.sp) }
                } else {
                    PdfDialog(
                        onDismiss = { vm.answerReadOnly(null) }, title = stringResource(
                            if (d.readOnlyReason == io.github.artcraftandroid.pdfcraft.engine.WriteAccess.CHANGED_ELSEWHERE) R.string.root_changed_title else R.string.root_read_only_title,
                        ),
                        // a chat or mail app's file (#881): Downloads is where it can be kept
                        confirm = stringResource(if (d.onlyInApp) R.string.common_save_downloads else R.string.common_save_copy), onConfirm = { vm.answerReadOnly(true) },
                        dismiss = stringResource(R.string.root_keep_editing), onDismissButton = { vm.answerReadOnly(null) },
                    ) {
                        // why it can't be saved there, and what to do next time (#491)
                        val why = when {
                            d.onlyInApp -> R.string.root_read_only_body_only_in_app
                            else -> when (d.readOnlyReason) {
                            io.github.artcraftandroid.pdfcraft.ui.OpenDocument.WRITE_FAILED -> R.string.root_read_only_body_failed
                            io.github.artcraftandroid.pdfcraft.engine.WriteAccess.CHANGED_ELSEWHERE -> R.string.root_changed_body
                            io.github.artcraftandroid.pdfcraft.engine.WriteAccess.READ_GRANT_ONLY -> R.string.root_read_only_body_lent
                            else -> R.string.root_read_only_body
                            }
                        }
                        Text(stringResource(why, d.name), color = c.text, fontSize = 14.sp)
                        // save to originals other apps lend read-only, as PDF readers with All files access do
                        if (!d.onlyInApp && io.github.artcraftandroid.pdfcraft.engine.WriteAccess.allFilesHelps(d.readOnlyReason) &&
                            io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.offered && !vm.settings.allFilesAccess
                        ) {
                            val context = LocalContext.current
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.all_files_prompt_body), color = c.textSecondary, fontSize = 13.sp)
                            Text(
                                stringResource(R.string.all_files_allow), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                    vm.answerReadOnly(null)
                                    io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.openSettings(context)
                                }.padding(vertical = 8.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.root_discard), color = c.red, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { confirmDiscard = true }.padding(vertical = 8.dp),
                        )
                    }
                }
            }
            vm.sharing.linkPrompt?.let { url ->
                val shown = runCatching { android.net.Uri.parse(url).let { u -> "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}" } }.getOrDefault(url)
                PdfDialog(onDismiss = { vm.sharing.answerLink(false) }, title = stringResource(R.string.root_open_link_title), confirm = stringResource(R.string.common_open), onConfirm = { vm.sharing.answerLink(true) }) {
                    Text(stringResource(R.string.root_open_link_body, shown), color = c.text, fontSize = 14.sp)
                }
            }
            // a form script's alert, as the form words it
            vm.editor.scriptAlerts.firstOrNull()?.let { message ->
                PdfDialog(onDismiss = vm.editor::dismissScriptAlert, title = null, confirm = stringResource(R.string.common_ok), onConfirm = vm.editor::dismissScriptAlert, dismiss = null) {
                    Text(message, color = c.text, fontSize = 14.sp)
                }
            }
            vm.settings.confirmDeleteAllBookmarks?.let { d ->
                PdfDialog(
                    onDismiss = { vm.settings.confirmDeleteAllBookmarks = null }, title = stringResource(R.string.root_delete_bookmarks_title),
                    confirm = stringResource(R.string.root_delete_all), onConfirm = { vm.settings.confirmDeleteAllBookmarks = null; vm.settings.deleteAllBookmarks(d) }, destructive = true,
                ) { Text(stringResource(R.string.root_delete_bookmarks_body), color = c.text, fontSize = 14.sp) }
            }
            vm.settings.readingModeBlocked?.let {
                PdfDialog(onDismiss = { vm.settings.readingModeBlocked = null }, title = stringResource(R.string.root_reading_mode_title), confirm = stringResource(R.string.common_ok), onConfirm = { vm.settings.readingModeBlocked = null }, dismiss = null) {
                    Text(stringResource(R.string.root_reading_mode_body), color = c.text, fontSize = 14.sp)
                }
            }
            io.github.artcraftandroid.pdfcraft.ui.viewer.ToolDialogs(vm)
            vm.tools.busy?.let { message ->
                // a count and Cancel when the job has them (#200)
                val cancel = vm.tools.busyCancel
                var cancelling by remember(cancel) { mutableStateOf(false) }
                PdfDialog(
                    onDismiss = {}, title = null, confirm = null,
                    dismiss = if (cancel != null) (if (cancelling) stringResource(R.string.busy_cancelling) else vm.tools.busyCancelLabel ?: stringResource(R.string.common_cancel)) else null,
                    onDismissButton = { if (cancel != null && !cancelling) { cancelling = true; cancel() } },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = c.accent, strokeWidth = 3.dp)
                        Spacer(Modifier.width(20.dp))
                        Text(message, color = c.text)
                    }
                    // the time taken so far, after the first few seconds (#614)
                    val since = vm.tools.busySince
                    val now by androidx.compose.runtime.produceState(android.os.SystemClock.elapsedRealtime(), since) {
                        while (true) { value = android.os.SystemClock.elapsedRealtime(); kotlinx.coroutines.delay(1_000) }
                    }
                    val taken = now - since
                    vm.tools.busyNote?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, color = c.textSecondary, fontSize = 13.sp)
                    }
                    if (taken >= BUSY_SHOW_TIME_AFTER_MS) {
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.busy_elapsed, busyElapsed(taken)), color = c.textSecondary, fontSize = 13.sp)
                    }
                    vm.tools.busyProgress?.let { (done, total) ->
                        Spacer(Modifier.height(14.dp))
                        LinearProgressIndicator(
                            progress = { if (total > 0) done.toFloat() / total else 0f },
                            modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.divider,
                        )
                    }
                    if (cancel != null) {
                        Spacer(Modifier.height(10.dp))
                        // what Cancel does in this job's words (#504), else text recognition's
                        Text(vm.tools.busyCancelNote ?: stringResource(R.string.busy_cancel_keeps), color = c.textSecondary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** "Enter password": the file's name, a masked field with an eye, OK and Cancel; wrong turns it red. */
@Composable
private fun PasswordDialog(req: Any, name: String, wrong: Boolean, answer: (String?) -> Unit) {
    val c = pdfColors
    var pw by remember(req) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(req) { runCatching { focus.requestFocus() } }
    // the sentence with the file's name in italics where its %1$s is
    val body = stringResource(R.string.root_password_body)
    PdfDialog(onDismiss = { answer(null) }, title = stringResource(R.string.root_enter_password), confirm = stringResource(R.string.common_ok), onConfirm = { answer(pw) }) {
        Text(buildAnnotatedString {
            val at = body.indexOf("%1\$s")
            if (at < 0) {
                append(body)
            } else {
                append(body.substring(0, at))
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(name) }
                append(body.substring(at + "%1\$s".length))
            }
        }, color = c.text, fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        PdfField(
            pw, { pw = it }, stringResource(R.string.common_password), error = wrong && pw.isEmpty(), password = true, focus = focus,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) answer(pw) }),
        )
    }
}

/** The open-source licences of what the app is built from. */
@Composable
private fun LicencesScreen(vm: AppViewModel) {
    val c = pdfColors
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { vm.home.showLicences = false }
    // the full texts of the bundled notices, in the order of the entries below
    val texts = remember {
        listOf("LICENSE-lucide.txt", "OFL-Inter.txt", "OFL-DancingScript.txt", "OFL-NotoSansArabic.txt", "LICENSE-foxit.txt", "LICENSE-adobe-cmaps.txt", "LICENSE-Caly.Rendering.Scene3D.txt").map { name ->
            runCatching { context.assets.open("licences/$name").bufferedReader().readText() }.getOrDefault("")
        }
    }
    Column(Modifier.fillMaxSize().background(c.surface).safeTopPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), { vm.home.showLicences = false }) }
            Text(stringResource(R.string.home_licences), color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            @Composable
            fun entry(name: String, licence: String) {
                Text(name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
                Text(licence, color = c.textSecondary, fontSize = 13.sp)
            }
            entry(stringResource(R.string.root_licence_pdfcraft), stringResource(R.string.root_licence_pdfcraft_terms))
            entry("Caly.Rendering.Scene3D", "MIT, BobLd")
            entry("UniFFI", "MPL-2.0, Mozilla")
            entry("JNA", "Apache-2.0")
            entry("AndroidX, Jetpack Compose, Kotlin coroutines", "Apache-2.0")
            entry(stringResource(R.string.root_licence_lucide), "ISC, Lucide Contributors")
            entry(stringResource(R.string.root_licence_inter), "SIL Open Font License 1.1, The Inter Project Authors")
            entry(stringResource(R.string.root_licence_dancing_script), "SIL Open Font License 1.1, The Dancing Script Project Authors")
            // the Arabic the engine writes into PDFs (#1359)
            entry("Noto Sans Arabic", "SIL Open Font License 1.1, The Noto Project Authors")
            entry(stringResource(R.string.root_licence_foxit), "BSD-3-Clause, Foxit Software Inc. and the PDFium Authors")
            entry(stringResource(R.string.root_licence_cmaps), "BSD-3-Clause, Adobe")
            entry(stringResource(R.string.root_licence_ocrs), stringResource(R.string.root_licence_ocrs_terms))
            // the scanner's page detector (#290); its notice and licence text are in assets/models
            entry("DocQuadNet-256 (MakeACopy)", "Apache-2.0, Christian Kierdorf")
            // the scanner's page flattener (#302)
            entry("UVDoc", "MIT, Tanguy Magne")
            // the scanner's orientation classifier (#339)
            entry("PP-LCNet (PaddleClas)", "Apache-2.0, PaddlePaddle Authors")
            entry(stringResource(R.string.root_licence_rust), stringResource(R.string.root_licence_rust_terms))
            for (licence in texts.filter { it.isNotBlank() }) {
                Spacer(Modifier.height(20.dp))
                Text(licence, color = c.textSecondary, fontSize = 11.sp)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
