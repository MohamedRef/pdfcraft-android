package io.github.artcraftandroid.pdfcraft.ui

/**
 * The tool chosen from Home, or from a file's menu, before its file is open. It belongs to the
 * first file opened after it was chosen and starts on no other (#1248): a file another app sends,
 * or another one chosen meanwhile, drops it.
 */
internal class PendingTool<T : Any> {
    var tool: T? = null
        private set
    private var file: String? = null

    fun choose(tool: T) {
        this.tool = tool
        file = null
    }

    fun clear() {
        tool = null
        file = null
    }

    /** The file at [uri] is about to open. */
    fun opening(uri: String, fromOtherApp: Boolean) {
        if (tool == null) return
        if (fromOtherApp || (file != null && file != uri)) clear() else file = uri
    }

    /** The file at [from], about to open, is the one open at [to] (#1320): its tool starts there. */
    fun fileIs(from: String, to: String) {
        if (file == from) file = to
    }

    /** The tool to start on the file at [uri], once; null when none waits for it. */
    fun take(uri: String?): T? = tool?.takeIf { file != null && file == uri }?.also { clear() }
}
