package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.core.MobileException
import kotlinx.coroutines.CompletableDeferred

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
