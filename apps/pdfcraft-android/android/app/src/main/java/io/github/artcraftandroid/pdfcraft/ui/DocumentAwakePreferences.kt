package io.github.artcraftandroid.pdfcraft.ui

import android.content.Context
import java.security.MessageDigest

/** A source URI identifies the same document when it is opened again. */
internal class DocumentAwakePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("document_awake", Context.MODE_PRIVATE)
    private fun key(source: String): String = MessageDigest.getInstance("SHA-256")
        .digest(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun get(source: String?): Boolean = source != null && prefs.getBoolean(key(source), false)
    fun set(source: String?, enabled: Boolean) {
        if (source == null) return // An unsaved document keeps the choice for this open visit only.
        val edit = prefs.edit()
        if (enabled) edit.putBoolean(key(source), true) else edit.remove(key(source))
        edit.apply()
    }

    /** The file at [from] was renamed and is at [to] now: the choice goes with it. */
    fun move(from: String, to: String) {
        if (from == to || !get(from)) return
        set(from, false)
        set(to, true)
    }
}
