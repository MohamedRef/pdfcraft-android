package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.engine.Engine
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A password asked for a file that isn't opened in the viewer: one to print from Home, or to compare with (#1284). */
class FilePassword(val name: String, val wrong: Boolean) {
    internal val answer = CompletableDeferred<String?>()

    /** The dialog's answer; null when it was dismissed. */
    fun reply(password: String?) { answer.complete(password) }
}

/** [open] with no password, then with each one [ask] gives until one fits; null once [ask] gives none. */
internal suspend fun <T> openWithPassword(ask: suspend (wrong: Boolean) -> String?, open: suspend (password: String?) -> T): T? {
    var password: String? = null
    while (true) {
        val wrong = try {
            return open(password)
        } catch (e: MobileException.NeedsPassword) {
            false
        } catch (e: MobileException.WrongPassword) {
            true
        }
        // OK with nothing typed asks again, as a wrong password does
        var again = wrong || password != null
        do {
            password = ask(again) ?: return null
            again = true
        } while (password.isEmpty())
    }
}

/** [open] the file called [name], asking for its password while it needs one. Null when none was given. */
internal suspend fun <T> AppViewModel.withPassword(name: String, open: suspend (password: String?) -> T): T? = openWithPassword(
    ask = { wrong ->
        val busy = tools.busy
        tools.busy = null
        val request = FilePassword(name, wrong)
        filePassword?.reply(null)
        filePassword = request
        try {
            request.answer.await().also { if (it != null) tools.busy = busy }
        } finally {
            if (filePassword === request) filePassword = null
        }
    },
    open = open,
)

/**
 * Whether [file] is a PDF that may be encrypted: it names an encryption dictionary somewhere. A
 * quick read, so a file without one isn't opened twice; a yes is settled by opening it.
 */
internal fun mayBeEncrypted(file: File): Boolean {
    val word = "/Encrypt".toByteArray()
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        var kept = 0
        var first = true
        while (true) {
            val n = input.read(buffer, kept, buffer.size - kept)
            if (n < 0) return false
            val end = kept + n
            // a picture, a text or an Office document has no password asked here
            if (first && !String(buffer, 0, minOf(end, 1024), Charsets.ISO_8859_1).contains("%PDF")) return false
            first = false
            for (at in 0..end - word.size) if (word.indices.all { buffer[at + it] == word[it] }) return true
            // a name cut by the end of this piece is found with the next one
            kept = minOf(end, word.size - 1)
            buffer.copyInto(buffer, 0, end - kept, end)
        }
    }
}

/** The password a file opened with: null inside when it needs none. */
internal class GivenPassword(val password: String?)

/** What [file], shown as [name], opens with, asked for as often as needed. Null when none was given. */
internal suspend fun AppViewModel.passwordFor(eng: Engine, file: File, name: String): GivenPassword? = withPassword(name) { password ->
    withContext(NonCancellable) {
        val id = eng.command { open(file.absolutePath, password).id }
        runCatching { eng.tool("doc_close", mapOf("doc" to id.toLong(), "discard_changes" to true)) }
    }
    GivenPassword(password)
}

/**
 * A copy of [file] without its password, for taking pages from it; [file] itself when it has
 * none. Null when no password was given, or its security doesn't allow its pages to be taken
 * (which is said).
 */
internal suspend fun AppViewModel.unlockedPages(eng: Engine, file: File): File? {
    val info = withPassword(file.name) { password -> withContext(NonCancellable) { eng.command { open(file.absolutePath, password) } } } ?: return null
    try {
        if (!info.encrypted) return file
        if (!info.allowsCopying) {
            fail(getApplication<android.app.Application>().getString(io.github.artcraftandroid.pdfcraft.R.string.msg_tool_blocked_security))
            return null
        }
        // under the same name, which the bookmark over the pages is given
        val out = withContext(Dispatchers.IO) {
            File(File(getApplication<android.app.Application>().cacheDir, "picked/${System.nanoTime()}").apply { mkdirs() }, file.name)
        }
        try {
            eng.tool("doc_unprotect", mapOf("doc" to info.id.toLong()))
            eng.tool("doc_save", mapOf("doc" to info.id.toLong(), "path" to out.absolutePath, "full" to true))
        } catch (e: Exception) {
            dropPicked(listOf(out))
            throw e
        }
        return out
    } finally {
        withContext(NonCancellable) { runCatching { eng.tool("doc_close", mapOf("doc" to info.id.toLong(), "discard_changes" to true)) } }
    }
}
