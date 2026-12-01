package io.github.artcraftandroid.pdfcraft

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * The language the app's interface runs in, chosen in Settings (#1020): the phone's language
 * ([PHONE], the default) or one the app ships, English or Arabic (#790).
 *
 * On Android 13 and later this is the system's own per-app language (`LocaleManager`), the same
 * setting as the App languages screen in the phone's settings, so the two always agree and Android
 * restarts the screens in the new language itself. Android 10 to 12 have no such setting: the choice
 * is kept in the app's preferences and applied to the application and to every activity as it
 * starts ([wrap], from `attachBaseContext`).
 */
object AppLanguage {
    /** Follow the phone's language. */
    const val PHONE = ""

    /** The languages the app ships (`res/values`, `res/values-ar`), as language tags. */
    val shipped = listOf("en", "ar")

    private const val PREFS = "app_language"
    private const val KEY = "tag"

    /** The chosen language tag, or [PHONE]. */
    fun current(context: Context): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            normalize(if (locales == null || locales.isEmpty()) PHONE else locales[0].language)
        } else {
            normalize(saved(context))
        }

    /** Switches the interface to [tag] ([PHONE] or one of [shipped]); [activity] shows it at once. */
    fun set(activity: Activity, tag: String) {
        val chosen = normalize(tag)
        if (chosen == current(activity)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android stores it, tells the phone's settings and restarts the screens itself
            activity.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (chosen == PHONE) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(chosen)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, chosen).commit()
            initText(activity.application)
            activity.recreate()
        }
    }

    /**
     * [base] in the chosen language, for `attachBaseContext` on Android 10 to 12. Android 13 and
     * later apply the per-app language themselves, so [base] is returned as it is there, and also
     * when no language was ever chosen.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val saved = saved(base) ?: return base
        val tag = normalize(saved)
        // back to the phone's language after another was chosen: the system's own list, since the
        // application's context may still carry the language it started in
        val locales = if (tag == PHONE) Resources.getSystem().configuration.locales else LocaleList(Locale.forLanguageTag(tag))
        Locale.setDefault(locales[0])
        val config = Configuration(base.resources.configuration)
        config.setLocales(locales)
        return base.createConfigurationContext(config)
    }

    /** A saved or system tag the app no longer ships (such as German before #790) means the phone's language. */
    internal fun normalize(tag: String?): String {
        val language = tag?.substringBefore('-')?.lowercase().orEmpty()
        return if (language in shipped) language else PHONE
    }

    private fun saved(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
}
