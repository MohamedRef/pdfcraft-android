package io.github.artcraftandroid.pdfcraft

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.util.Locale

/**
 * The app's text lives in `res/values/strings.xml` (a translation is a `values-<language>` copy
 * of it). Composables read it with `stringResource`; code with no Context of its own (the view
 * model, the engine's error messages) reads it here, in the language the app runs in.
 */
private lateinit var appContext: Context

internal fun initText(context: Context) {
    // in the language chosen in Settings on Android 10 to 12 (#1020); Android 13+ applies it itself
    appContext = AppLanguage.wrap(context.applicationContext)
}

/** The string [id], formatted with [args]. */
fun text(@StringRes id: Int, vararg args: Any): String = appContext.getString(id, *args)

/** The plural string [id] for [count], formatted with [args]. */
fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String = appContext.resources.getQuantityString(id, count, *args)

/**
 * The language the app runs in, such as "en" or "ar". Before the app has started (plain JVM tests)
 * there are no translated strings to read, so it is English, the text the code itself holds.
 */
fun appLanguage(): String =
    if (::appContext.isInitialized) appContext.resources.configuration.locales[0].language else "en"

/** [n] in the digits of the app's language, as a formatted string writes it, so one screen never mixes ٥ and 5. */
fun localNumber(n: Int): String = String.format(Locale.getDefault(Locale.Category.FORMAT), "%d", n)
