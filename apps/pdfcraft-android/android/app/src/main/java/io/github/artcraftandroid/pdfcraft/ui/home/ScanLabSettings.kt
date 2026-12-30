package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfSwitch
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize

/**
 * Settings, Diagnostics, Scanner testing, while the log is being recorded: the scanner's testing options
 * (#288). Each scanner feature can be switched off or swapped for what it replaced, and scans can
 * be kept on the device and shared as a zip, so a page that comes out wrong on a real phone can
 * be looked at afterwards with the photo it was made from.
 */
@Composable
internal fun ScanLabSettings(vm: AppViewModel) {
    val c = pdfColors
    val lab = vm.scanLab
    val o = lab.options
    var confirmShare by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { lab.refreshKept() }

    // a switch per option; the whole row is one control (#448)
    @Composable
    fun Sw(label: Int, on: Boolean, set: (Boolean) -> Unit) = SettingsSwitch(stringResource(label), on, set)

    // grouped in the order a scan goes through (#463)
    SettingsHeader(stringResource(R.string.scan_lab_group_kept))
    SettingsSwitch(stringResource(R.string.scan_lab_keep), o.keep, { lab.update(o.copy(keep = it)) }, stringResource(R.string.scan_lab_keep_body))
    if (lab.kept.pages > 0) {
        SettingsRow(stringResource(R.string.scan_lab_share, lab.kept.pages, formatSize(lab.kept.bytes)), { confirmShare = true })
        SettingsRow(stringResource(R.string.scan_lab_clear), { confirmClear = true })
    }

    SettingsHeader(stringResource(R.string.scan_lab_group_finding))
    // corners that cannot be one sheet of paper are refused (a pile of sheets)
    Sw(R.string.scan_lab_sheet_check, o.sheetCheck) { lab.update(o.copy(sheetCheck = it)) }
    // a still photo the first page finder is unsure of goes to a second one (#1055)
    Sw(R.string.scan_lab_second_finder, o.secondFinder) { lab.update(o.copy(secondFinder = it)) }
    val stillEdgesLabel = if (o.secondFinder) R.string.scan_lab_fit_still_edges else R.string.scan_lab_adjust_still_corners
    Sw(stillEdgesLabel, o.fitStillEdges) { lab.update(o.copy(fitStillEdges = it)) }
    if (o.fitStillEdges && o.secondFinder) {
        Sw(R.string.scan_lab_small_sheets, o.smallSheets) { lab.update(o.copy(smallSheets = it)) }
        Sw(R.string.scan_lab_fast_still_edges, o.fastStillEdges) { lab.update(o.copy(fastStillEdges = it)) }
    }

    SettingsHeader(stringResource(R.string.scan_lab_group_borders))
    Sw(R.string.scan_lab_book_gutter, o.bookGutter) { lab.update(o.copy(bookGutter = it)) }
    Sw(R.string.scan_lab_book_avoid_print, o.bookAvoidPrint) { lab.update(o.copy(bookAvoidPrint = it)) }
    Sw(R.string.scan_lab_book_turn_auto, o.bookTurnAuto) { lab.update(o.copy(bookTurnAuto = it)) }
    Sw(R.string.scan_lab_book_edge_drag, o.bookEdgeDrag) { lab.update(o.copy(bookEdgeDrag = it)) }
    // book mode: the app's own page-ready networks take the photo (#1113)
    Sw(R.string.scan_lab_book_ready_net, o.bookReadyNet) { lab.update(o.copy(bookReadyNet = it)) }

    SettingsHeader(stringResource(R.string.scan_lab_group_flattening))

    SettingsHeader(stringResource(R.string.scan_lab_group_looks))
    Sw(R.string.scan_lab_finger_print_guard, o.fingerPrintGuard) { lab.update(o.copy(fingerPrintGuard = it)) }
    Sw(R.string.scan_lab_remove_fingers, o.removeFingers) { lab.update(o.copy(removeFingers = it)) }
    // Remove Shadows: a softer white where the page was lit, so thin print reads (#1114)
    Sw(R.string.scan_lab_shadows_soft_white, o.shadowsSoftWhite) { lab.update(o.copy(shadowsSoftWhite = it)) }
    Sw(R.string.scan_lab_shadows_speckles, o.shadowsSpeckles) { lab.update(o.copy(shadowsSpeckles = it)) }
    // Pro Scan's last step: white paper, darker print (#1041)
    Sw(R.string.scan_lab_pro_scan_finish, o.proScanCrisp) { lab.update(o.copy(proScanCrisp = it)) }
    // Pro Scan's finish sharpens text edges first (#1052)
    Sw(R.string.scan_lab_pro_scan_sharp, o.proScanSharp) { lab.update(o.copy(proScanSharp = it)) }
    // the Pro Scan page straightened bicubic where magnified (text sharpness)
    Sw(R.string.scan_lab_sharp_trim, o.sharpTrim) { lab.update(o.copy(sharpTrim = it)) }
    Sw(R.string.scan_lab_master_q75, o.masterQuality75) { lab.update(o.copy(masterQuality75 = it)) }
    // Shadowed paper loses its colour noise in the portable Pro Scan (#1054)
    Sw(R.string.scan_lab_pro_scan_shadow_grey, o.proScanShadowGrey) { lab.update(o.copy(proScanShadowGrey = it)) }
    // Pro Scan's light step: printed grey fills stay grey, and a flash's glare is taken away (#1112)
    Sw(R.string.scan_lab_pro_scan_fills, o.proScanFills) { lab.update(o.copy(proScanFills = it)) }
    Sw(R.string.scan_lab_pro_scan_glare, o.proScanGlare) { lab.update(o.copy(proScanGlare = it)) }
    // Markup's eraser: continue lines and patterns, patch by patch (#506)
    Sw(R.string.scan_lab_markup_patch, o.markupPatch) { lab.update(o.copy(markupPatch = it)) }
    // The Remove Watermark filter (#1043)
    Sw(R.string.scan_lab_remove_watermark, o.removeWatermark) { lab.update(o.copy(removeWatermark = it)) }
    // Markup's Watermark tool (#1043)
    Sw(R.string.scan_lab_markup_watermark, o.markupWatermark) { lab.update(o.copy(markupWatermark = it)) }
    // a picture shared from another app: Enhance's tick opens the document (#1042)
    Sw(R.string.scan_lab_quick_photo_scan, o.quickPhotoScan) { lab.update(o.copy(quickPhotoScan = it)) }
    Sw(R.string.scan_lab_shared_to_document, o.sharedToDocument) { lab.update(o.copy(sharedToDocument = it)) }
    // a PDF imported into the scanner keeps its pages as they are (#1206)
    Sw(R.string.scan_lab_pdf_pages_as_is, o.pdfPagesAsIs) { lab.update(o.copy(pdfPagesAsIs = it)) }
    // a page's own title (#1043)
    Sw(R.string.scan_lab_text_layer, o.textLayer) { lab.update(o.copy(textLayer = it)) }
    Sw(R.string.scan_lab_page_title, o.pageTitle) { lab.update(o.copy(pageTitle = it)) }
    // the page editor's tools in tabs (#1043)
    Sw(R.string.scan_lab_editor_tabs, o.editorTabs) { lab.update(o.copy(editorTabs = it)) }
    // Edit Text on the page (#1043)
    Sw(R.string.scan_lab_edit_text, o.editText) { lab.update(o.copy(editText = it)) }
    // drag the one selected page in the document grid to reorder it (#1057)
    Sw(R.string.scan_lab_grid_move, o.gridMove) { lab.update(o.copy(gridMove = it)) }
    // the grid makes every page whose tile is not its latest result again (#1123)
    Sw(R.string.scan_lab_grid_remake, o.gridRemake) { lab.update(o.copy(gridRemake = it)) }
    // grid tiles show the page's look from a small copy until the full page is made (#1207)
    Sw(R.string.scan_lab_grid_look_draft, o.gridLookDraft) { lab.update(o.copy(gridLookDraft = it)) }
    // every import shows the live import screen with Cancel; each photo read once (#1207)
    Sw(R.string.scan_lab_import_screen_all, o.importScreenAll) { lab.update(o.copy(importScreenAll = it)) }
    Sw(R.string.scan_lab_import_read_once, o.importReadOnce) { lab.update(o.copy(importReadOnce = it)) }
    Sw(R.string.scan_lab_import_grid_first, o.importGridFirst) { lab.update(o.copy(importGridFirst = it)) }
    Sw(R.string.scan_lab_screen_motion, o.screenMotion) { lab.update(o.copy(screenMotion = it)) }
    // Photos opens the photo picker or a gallery app, not the file manager (#1073)
    Sw(R.string.scan_lab_gallery_picker, o.galleryPicker) { lab.update(o.copy(galleryPicker = it)) }
    // the page editor's page follows the finger when swiping between pages (#1208)
    Sw(R.string.scan_lab_page_drag, o.pageDrag) { lab.update(o.copy(pageDrag = it)) }

    SettingsHeader(stringResource(R.string.scan_lab_group_camera))
    Sw(R.string.scan_lab_capture_card, o.captureCard) { lab.update(o.copy(captureCard = it)) }
    Sw(R.string.scan_lab_model_camera_bounds, o.modelCameraBounds) { lab.update(o.copy(modelCameraBounds = it)) }
    // the live outline's frames copied off the screen thread (#1207)
    Sw(R.string.scan_lab_camera_frames_off_ui, o.cameraFramesOffUi) { lab.update(o.copy(cameraFramesOffUi = it)) }
    // the shot waits for focus, a tapped focus lets go, a sharper viewfinder, the outline on the page (#1212)
    Sw(R.string.scan_lab_batch_recovery, o.batchRecovery) { lab.update(o.copy(batchRecovery = it)) }
    Sw(R.string.scan_lab_camera_steady_shot, o.cameraSteadyShot) { lab.update(o.copy(cameraSteadyShot = it)) }
    Sw(R.string.scan_lab_camera_focus_release, o.cameraFocusRelease) { lab.update(o.copy(cameraFocusRelease = it)) }
    Sw(R.string.scan_lab_camera_sharp_preview, o.cameraSharpPreview) { lab.update(o.copy(cameraSharpPreview = it)) }
    Sw(R.string.scan_lab_camera_outline_on_view, o.cameraOutlineOnView) { lab.update(o.copy(cameraOutlineOnView = it)) }
    // a page is taken once in a batch with Auto capture (#1332)
    Sw(R.string.scan_lab_camera_auto_once, o.cameraAutoOnce) { lab.update(o.copy(cameraAutoOnce = it)) }
    // a PDF's page edited again in the scanner from the viewer (#513, #877)
    Sw(R.string.scan_lab_edit_viewer, o.editFromViewer) { lab.update(o.copy(editFromViewer = it)) }

    SheetDivider(vertical = 8.dp)
    SettingsNote(stringResource(R.string.scan_lab_options_body))
    if (o != ScanLab(keep = o.keep)) SettingsRow(stringResource(R.string.scan_lab_reset), { lab.reset() })

    if (confirmShare) {
        PdfDialog(
            onDismiss = { confirmShare = false },
            title = stringResource(R.string.scan_lab_share_title),
            confirm = stringResource(R.string.common_share),
            onConfirm = {
                confirmShare = false
                lab.share()
            },
        ) { Text(stringResource(R.string.scan_lab_share_body), color = c.text, fontSize = 14.sp) }
    }
    if (confirmClear) {
        PdfDialog(
            onDismiss = { confirmClear = false },
            title = stringResource(R.string.scan_lab_clear_title),
            confirm = stringResource(R.string.common_delete),
            onConfirm = {
                confirmClear = false
                lab.clear()
            },
            destructive = true,
        )
    }
}
