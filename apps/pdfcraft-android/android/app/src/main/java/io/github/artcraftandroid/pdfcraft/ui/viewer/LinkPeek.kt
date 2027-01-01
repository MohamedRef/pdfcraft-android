package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.withContext

/** The place a held link goes to: a page of this document (0-based) and how far down it, in points (#1389). */
data class LinkPeek(val page: Int, val top: Float?)

/** A small view of the place a link goes to, over the page being read (#1389). */
@Composable
internal fun LinkPeekDialog(vm: AppViewModel, doc: OpenDocument, peek: LinkPeek) {
    val c = pdfColors
    val ctl = doc.controller
    val page = doc.info.pages.getOrNull(peek.page) ?: return
    // the page as the viewer shows it: the engine draws the reading colours, the app Night Mode and the warm filter
    val colors = ctl.readingColors
    val filter = when {
        ctl.nightMode -> nightInvertFilter
        colors == ReadingColors.WarmFilter -> warmReadingFilter
        else -> null
    }
    val paper = when {
        ctl.nightMode -> nightColor(Color.White)
        colors.recolorsDocument -> Color(colors.background)
        else -> Color.White
    }
    fun close() { ctl.linkPeek = null }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp).testTag("link_peek").clip(RoundedCornerShape(16.dp)).background(c.surface).padding(top = 14.dp),
        ) {
            Text(
                stringResource(R.string.link_peek_title, localNumber(peek.page + 1)), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp),
            )
            BoxWithConstraints(Modifier.fillMaxWidth().height((LocalConfiguration.current.screenHeightDp * 0.45f).dp).background(paper)) {
                val width = with(LocalDensity.current) { maxWidth.toPx() }
                val scale = width / page.width.coerceAtLeast(1f)
                val picture by produceState<ImageBitmap?>(null, doc.id, peek, width) {
                    val eng = vm.engine ?: return@produceState
                    try {
                        value = withContext(eng.thumbnails) { eng.session.renderPage(doc.id, peek.page.toUInt(), scale, null).toBitmap().asImageBitmap() }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // the page's number and the way to it still show
                    }
                }
                val scroll = rememberScrollState()
                LaunchedEffect(picture) { if (picture != null) peek.top?.let { scroll.scrollTo((it * scale).toInt().coerceAtLeast(0)) } }
                Box(Modifier.verticalScroll(scroll)) {
                    val tall = with(LocalDensity.current) { (page.height * scale).toDp() }
                    picture?.let { Image(it, null, Modifier.fillMaxWidth().height(tall), contentScale = ContentScale.FillBounds, colorFilter = filter) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(::close) { Text(stringResource(R.string.link_peek_stay), color = c.label, fontSize = 15.sp) }
                TextButton({
                    close()
                    ctl.rememberJump(doc.viewer)
                    doc.viewer.goToPage(peek.page, peek.top)
                }) { Text(stringResource(R.string.link_peek_go), color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
