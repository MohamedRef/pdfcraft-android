package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Whether [ToolLayer] shows the Draw layer, which draws the drafts itself. */
internal fun drawLayerShown(vm: AppViewModel, doc: OpenDocument): Boolean =
    doc.controller.tool == ViewerTool.Draw && vm.tools.prepareForm.doc !== doc && vm.tools.redact.placing !== doc

/**
 * The document's ink that its pages do not show yet (#921), whatever the tool: strokes being
 * saved after Draw was left (the hand tool), drafts the engine refused, and strokes the engine
 * has whose page is still the older image without them. Draws nothing and takes no touches when
 * there is none; inside Draw, [DrawLayer] draws them.
 */
@Composable
internal fun InkDraftsLayer(vm: AppViewModel, doc: OpenDocument) {
    val drafts = doc.ink
    LaunchedEffect(doc) {
        snapshotFlow { drafts.landing.isNotEmpty() }.collectLatest { waiting ->
            while (waiting && drafts.landing.isNotEmpty()) {
                delay(32)
                // zoomed in, older tiles cover the new page image until theirs render (#1015)
                drafts.landed({ page -> doc.images.drawnGen(page) }, android.os.SystemClock.uptimeMillis())
            }
        }
    }
    if (drawLayerShown(vm, doc)) return
    if (drafts.landing.isEmpty() && drafts.saving.isEmpty() && drafts.strokes.isEmpty()) return
    Canvas(Modifier.fillMaxSize()) {
        for (s in drafts.shown()) drawDraft(doc, s)
    }
}
