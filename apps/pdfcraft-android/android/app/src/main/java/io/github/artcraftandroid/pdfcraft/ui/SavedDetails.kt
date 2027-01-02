package io.github.artcraftandroid.pdfcraft.ui

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.pdfcraft.R

/** A detail of the reader's that forms ask for again and again (#1423). */
enum class Detail(val key: String, @StringRes val label: Int) {
    Name("name", R.string.details_name),
    Phone("phone", R.string.details_phone),
    Email("email", R.string.details_email),
    Address("address", R.string.details_address),
}

/**
 * The reader's own details, offered while a form is filled in. They are kept in the app's private
 * settings, which are left out of every backup and transfer, and are never written to the log.
 */
class SavedDetails(private val prefs: SharedPreferences) {
    /** What is saved: only details that say something. */
    var values by mutableStateOf(read())
        private set

    private fun read(): Map<Detail, String> =
        Detail.entries.mapNotNull { d -> prefs.getString(PREFIX + d.key, null)?.takeIf { it.isNotBlank() }?.let { d to it } }.toMap()

    /** Keep [typed]; a blank one is forgotten. */
    fun save(typed: Map<Detail, String>) {
        val old = values
        val now = typed.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
        prefs.edit().apply {
            for (d in Detail.entries) now[d]?.let { putString(PREFIX + d.key, it) } ?: remove(PREFIX + d.key)
            forget(this, listOf(old, now))
        }.apply()
        values = now
    }

    fun clear() = save(emptyMap())

    /** Whether [word] is one of the details, or part of the name: then it isn't also kept among the words typed before, where deleting the details would leave it. */
    fun holds(word: String): Boolean = holds(values, word)

    private fun forget(edit: SharedPreferences.Editor, details: List<Map<Detail, String>>) {
        val words = prefs.getString("suggestions", null)?.split('\n') ?: return
        edit.putString("suggestions", words.filter { w -> details.none { holds(it, w) } }.joinToString("\n"))
    }

    private companion object {
        const val PREFIX = "detail."

        fun holds(details: Map<Detail, String>, word: String): Boolean = details.any { (d, v) ->
            when (d) {
                Detail.Name -> word.isNotBlank() && v.split(' ').containsAll(word.split(' '))
                Detail.Phone -> word == v || word == shortPhone(v)
                else -> word == v
            }
        }
    }
}

/** Phone number [phone] without spaces and marks, for a box that has no room for them. */
internal fun shortPhone(phone: String): String = phone.filter { it.isDigit() || it == '+' }
