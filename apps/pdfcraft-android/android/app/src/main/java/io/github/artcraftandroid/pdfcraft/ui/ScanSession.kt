package io.github.artcraftandroid.pdfcraft.ui

/**
 * A scan in progress as text, kept in the activity's saved state: Android often closes the app
 * while the camera app is in front, and the photo it brings back belongs to this (#38).
 *
 * [shot] is the file the camera is writing, [retake] the page it replaces, [forImage] when the
 * photo is for Add image rather than the scan.
 */
data class ScanSession(
    val shot: String?,
    val retake: Int?,
    val forImage: Boolean,
    val name: String,
    val pages: List<Page>,
    /**
     * One Flatten page switch for the whole scan, as #301 kept it before the choice became each
     * page's own (#302, [Page.flatten]). Still read, so a session written then opens with its pages
     * flattened; the app now leaves it off.
     */
    val flatten: Boolean = false,
) {
    /** [turns] is the person's own turn of the page (#339), null while the classifier decides. */
    /** [preset] is the kind of document the person chose for the page (#299), null while Clean scan works it out. */
    /** [book] is a book spread's half as [io.github.artcraftandroid.pdfcraft.ui.scan.ScanBookHalf.encode] wrote it (#303); null for a page of its own. */
    /** [look] is the page's own look and strength (#301), null in a session written before it (the default look then). */
    /** [flatten] is the person's Flatten page choice (#302), null when they made none. */
    /** [marks] are the marks made by hand on the page (#495), null for none. */
    /** [review] is what was known of the page's borders ([io.github.artcraftandroid.pdfcraft.ui.scan.ScanReviewState.id], #783); null in a session written before it. */
    class Page(val path: String, val corners: FloatArray, val found: FloatArray?, val turns: Int? = null, val preset: String? = null, val book: String? = null, val look: io.github.artcraftandroid.pdfcraft.ui.scan.ScanPageLook? = null, val flatten: Boolean? = null, val auto: io.github.artcraftandroid.pdfcraft.ui.scan.ScanAutoMarks = io.github.artcraftandroid.pdfcraft.ui.scan.ScanAutoMarks(), val marks: io.github.artcraftandroid.pdfcraft.ui.scan.ScanMarks? = null, val review: String? = null)

    fun encode(): String = buildString {
        append(HEADER).append('\n')
        append("shot\t").append(shot.orEmpty()).append('\n')
        append("retake\t").append(retake?.toString().orEmpty()).append('\n')
        append("image\t").append(if (forImage) "1" else "0").append('\n')
        append("name\t").append(name.replace('\n', ' ').replace('\t', ' ')).append('\n')
        // since #301; a build before it ignores the line
        append("flatten\t").append(if (flatten) "1" else "0").append('\n')
        for (p in pages) {
            append("page\t").append(p.path).append('\t').append(p.corners.joinToString(","))
            append('\t').append(p.found?.joinToString(",").orEmpty())
            append('\t').append(p.turns?.toString().orEmpty())
            append('\t').append(p.preset?.takeIf(::isWord).orEmpty())
            // the two halves of a book spread name the same photo; the seventh field says which half (#303)
            if (p.book != null || p.flatten != null) append('\t').append(p.book.orEmpty().replace('\t', ' ').replace('\n', ' '))
            // the eighth, the page's Flatten page choice (#302): 1, 0, or nothing
            if (p.flatten != null) append('\t').append(if (p.flatten) "1" else "0")
            append('\n')
            // what was known of the page's borders (#783), first of the page's own lines, so the look
            // line that ends them still follows; a build from before it ignores the line
            p.review?.takeIf(::isWord)?.let { append("review\t").append(it).append('\n') }
            // what the automatic look did and what was taken back (#466), before the look line;
            // a build from before it ignores the line
            if (p.auto != io.github.artcraftandroid.pdfcraft.ui.scan.ScanAutoMarks()) append("auto\t").append(p.auto.encode()).append('\n')
            // the marks made by hand (#495), also before the look line; a build from before them ignores the line
            p.marks?.takeUnless { it.isEmpty }?.let { append("marks\t").append(it.encode()).append('\n') }
            // the page's look (#301) on a line of its own after the page's, so the page line keeps
            // its columns and a build from before #301 reads the session, ignoring the line
            p.look?.let { append("look\t").append(io.github.artcraftandroid.pdfcraft.ui.scan.scanFilterId(it.filter)).append('\t').append(it.strength?.toString().orEmpty()).append('\t').append(it.paper.word).apply { if (it.tone != io.github.artcraftandroid.pdfcraft.ui.scan.ScanTone()) append('\t').append(it.tone.encode()) }.append('\n') }
        }
    }

    companion object {
        // 2: a page line may end with the person's turn of the page (#339); a session written as
        // 1 (before an update) still comes back, its pages with no turn. #301's `look` and `flatten`
        // lines did not change the version on purpose: every build that reads 2 ignores a line it
        // doesn't know, so a session written now still opens in a build from before them
        private const val HEADER = "pdfcraft-scan 2"
        private const val HEADER_V1 = "pdfcraft-scan 1"

        /** The session in [text]; null when there is none or it isn't one. A malformed page is left out. */
        fun decode(text: String?): ScanSession? {
            val lines = text?.lines() ?: return null
            if (lines.firstOrNull() != HEADER && lines.firstOrNull() != HEADER_V1) return null
            var shot: String? = null
            var retake: Int? = null
            var forImage = false
            var name = ""
            var flatten = false
            val pages = mutableListOf<Page>()
            // a look line belongs to the page line just before it; none when that page was left out
            var lastPage = false
            for (line in lines.drop(1)) {
                val parts = line.split('\t')
                val value = parts.getOrNull(1).orEmpty()
                when (parts.first()) {
                    "shot" -> shot = value.ifEmpty { null }
                    "retake" -> retake = value.toIntOrNull()
                    "image" -> forImage = value == "1"
                    "name" -> name = value
                    "flatten" -> flatten = value == "1"
                    "page" -> {
                        lastPage = false
                        val corners = corners(parts.getOrNull(2)) ?: continue
                        val turns = parts.getOrNull(4)?.toIntOrNull()?.takeIf { it in 0..3 }
                        val preset = parts.getOrNull(5)?.takeIf { it.isNotEmpty() && isWord(it) }
                        val flatten = when (parts.getOrNull(7)) {
                            "1" -> true
                            "0" -> false
                            else -> null
                        }
                        if (value.isNotEmpty()) {
                            pages += Page(value, corners, corners(parts.getOrNull(3)), turns, preset, parts.getOrNull(6)?.ifEmpty { null }, flatten = flatten)
                            lastPage = true
                        }
                    }
                    "review" -> {
                        // belongs to the page line before it (#783); a word this build does not know is kept as it is
                        if (lastPage && isWord(value)) pages[pages.lastIndex] = pages.last().let { Page(it.path, it.corners, it.found, it.turns, it.preset, it.book, it.look, it.flatten, it.auto, it.marks, value) }
                    }
                    "auto" -> {
                        // belongs to the page line before it, like the look line after it (#466)
                        if (lastPage) pages[pages.lastIndex] = pages.last().let { Page(it.path, it.corners, it.found, it.turns, it.preset, it.book, it.look, it.flatten, io.github.artcraftandroid.pdfcraft.ui.scan.ScanAutoMarks.decode(value), it.marks, it.review) }
                    }
                    "marks" -> {
                        // belongs to the page line before it, like the auto and look lines (#495)
                        val marks = io.github.artcraftandroid.pdfcraft.ui.scan.ScanMarks.decode(value)
                        if (lastPage && marks != null) pages[pages.lastIndex] = pages.last().let { Page(it.path, it.corners, it.found, it.turns, it.preset, it.book, it.look, it.flatten, it.auto, marks, it.review) }
                    }
                    "look" -> {
                        val look = io.github.artcraftandroid.pdfcraft.ui.scan.ScanPageLook.decode(value, parts.getOrNull(2), parts.getOrNull(3), parts.getOrNull(4))
                        if (lastPage && look != null) pages[pages.lastIndex] = pages.last().let { Page(it.path, it.corners, it.found, it.turns, it.preset, it.book, look, it.flatten, it.auto, it.marks, it.review) }
                        lastPage = false
                    }
                }
            }
            return ScanSession(shot, retake, forImage, name, pages, flatten)
        }

        // a kind of document's word: lowercase letters and underscores, nothing that could break a line
        private fun isWord(text: String) = text.isNotEmpty() && text.length <= 32 && text.all { it in 'a'..'z' || it == '_' }

        // eight shares of the photo (x1, y1 … x4, y4), or null
        private fun corners(text: String?): FloatArray? {
            val values = text?.split(',')?.map { it.toFloatOrNull() ?: return null } ?: return null
            if (values.size != 8 || values.any { !it.isFinite() }) return null
            return values.toFloatArray()
        }
    }
}
