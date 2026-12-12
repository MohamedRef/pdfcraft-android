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
 * ([PHONE], the default) or one the app ships: English, and every language with a `res/values-xx`
 * folder of strings (docs/TRANSLATING.md).
 *
 * On Android 13 and later this is the system's own per-app language (`LocaleManager`), the same
 * setting as the App languages screen in the phone's settings, so the two always agree and Android
 * restarts the screens in the new language itself. Android 10 to 12 have no such setting: the choice
 * is kept in the app's preferences and applied to the application and to every activity as it
 * starts ([wrap] and [apply], from `attachBaseContext`).
 */
object AppLanguage {
    /** Follow the phone's language. */
    const val PHONE = ""

    /**
     * The languages the app ships, as language tags: "en" for `res/values`, then one per
     * `res/values-xx` folder with strings, found by the build (`BuildConfig.LANGUAGES`).
     */
    val shipped: List<String> = BuildConfig.LANGUAGES.split(',')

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
     * The chosen language as a locales-only override, for Android 10 to 12; null on Android 13 and
     * later (they apply the per-app language themselves) and when no language was ever chosen. Only
     * the locales are set, so rotation, dark mode and size changes still reach the screens that
     * handle them without restarting (`MainActivity`'s `configChanges`).
     */
    fun override(base: Context): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return null
        val tag = normalize(saved(base) ?: return null)
        // back to the phone's language after another was chosen: the system's own list, since the
        // application's context may still carry the language it started in
        val locales = if (tag == PHONE) Resources.getSystem().configuration.locales else LocaleList(Locale.forLanguageTag(tag))
        Locale.setDefault(locales[0])
        return Configuration().apply { setLocales(locales) }
    }

    /** [base] in the chosen language ([override]), for the application and [initText]. */
    fun wrap(base: Context): Context = override(base)?.let(base::createConfigurationContext) ?: base

    /** An activity's `attachBaseContext`, after `super`: its own resources in the chosen language. */
    @JvmStatic
    fun apply(activity: android.view.ContextThemeWrapper, base: Context) {
        override(base)?.let(activity::applyOverrideConfiguration)
    }

    /** A saved or system tag the app no longer ships (such as German before #790) means the phone's language. */
    internal fun normalize(tag: String?): String {
        val language = tag?.substringBefore('-')?.lowercase().orEmpty()
        return if (language in shipped) language else PHONE
    }

    private fun saved(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
}
