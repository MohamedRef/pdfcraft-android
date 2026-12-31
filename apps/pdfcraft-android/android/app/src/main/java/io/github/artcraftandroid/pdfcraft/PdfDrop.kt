package io.github.artcraftandroid.pdfcraft

import android.view.DragEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/** Whether a dropped file of type [mime] is opened: a PDF, or one whose app gives no type of its own. */
internal fun droppedPdf(mime: String?): Boolean =
    when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        null, "", "application/pdf", "application/x-pdf", "application/octet-stream" -> true
        else -> false
    }

/** Takes PDFs dragged onto the window from another app (#1392), and says so while they are over it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PdfDropArea(onDrop: (DragEvent) -> Boolean, content: @Composable () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val drop by rememberUpdatedState(onDrop)
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                return drop(event.toAndroidDragEvent())
            }
        }
    }
    Box(Modifier.dragAndDropTarget(shouldStartDragAndDrop = { it.toAndroidDragEvent().localState == null && "application/pdf" in it.mimeTypes() }, target = target)) {
        content()
        if (over) {
            val c = pdfColors
            Box(Modifier.matchParentSize().background(c.accent.copy(alpha = 0.18f)).border(3.dp, c.accent), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.drop_to_open), color = c.onAccent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.background(c.accent, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
    }
}
