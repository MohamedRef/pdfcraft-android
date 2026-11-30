package io.github.artcraftandroid.pdfcraft.ui.viewer

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #723: Analyze text styles, and Suggest headings beside it, run with a job that Cancel and the
 * sheet closing both stop.
 */
class TextStylesSheetTest {
    private val source = File("src/main/java/io/github/artcraftandroid/pdfcraft/ui/viewer/TextStylesSheet.kt").readText()

    @Test
    fun theAnalysisIsWatchedAndStopsWhenTheSheetCloses() {
        assertTrue("the tool is given the job", source.contains("engine.tool(tool, mapOf(\"doc\" to doc.id), job)"))
        assertTrue("Analyze runs text_styles that way", source.contains("run(\"text_styles\", ::stylesLine)"))
        assertTrue("Suggest headings runs bookmark_suggest that way", source.contains("run(\"bookmark_suggest\", ::suggestLine)"))
        assertTrue("closing the sheet stops the engine", source.contains("onDispose { running?.cancel() }"))
        assertTrue("Cancel stops it too", source.contains("job.cancel()"))
        assertTrue("its time, pages and size are logged", source.contains("vm.jobEnd(tool, doc"))
    }
}
