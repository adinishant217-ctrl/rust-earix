package app.earix.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Applies the stored app language.
 *
 * On Android 13+ this is Android's own per-app locale: the system persists it,
 * recreates the activities and reports it to libraries. Older releases get the
 * equivalent through a configuration-overridden base context, which every
 * activity receives in `attachBaseContext`.
 *
 * The preference is read from the shared settings file by key rather than by
 * constructing a second [SettingsRepository], so there is still exactly one
 * model of what "app language" means.
 */
object LanguageManager {
    fun storedTag(context: Context): String =
        context.applicationContext
            .getSharedPreferences(SettingsKeys.PREFS, Context.MODE_PRIVATE)
            .getString(SettingsKeys.LANGUAGE, AppLanguage.DEFAULT.tag)
            ?: AppLanguage.DEFAULT.tag

    /** Wraps [context] with the stored locale below API 33; untouched above it. */
    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context
        val language = AppLanguage.fromTag(storedTag(context))
        val configuration = Configuration(context.resources.configuration)
        val locale = Locale.forLanguageTag(language.tag)
        configuration.setLocale(locale)
        configuration.setLocales(LocaleList(locale))
        return context.createConfigurationContext(configuration)
    }

    /**
     * Applies the language the repository has already persisted. API 33+ recreates
     * the activities itself; older releases recreate the current one.
     */
    fun apply(
        context: Context,
        language: AppLanguage,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return
            manager.applicationLocales = LocaleList.forLanguageTags(language.tag)
        } else {
            (context as? Activity)?.recreate()
        }
    }
}
