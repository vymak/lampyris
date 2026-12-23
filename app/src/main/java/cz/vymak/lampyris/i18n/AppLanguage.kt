package cz.vymak.lampyris.i18n

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import java.util.Locale

/**
 * The language of the UI: the phone's language unless the user picks one in Settings.
 *
 * Android 13+ keeps the choice itself (`LocaleManager`, also in the system settings of the app) and applies it to every
 * Activity. Android 8–12 has no per-app language: the choice lives in the small `app_language` preferences (read
 * synchronously, before the first Activity is created) and [wrap] applies it to the Activity.
 *
 * [install] publishes the language and its texts to [AppTexts] for code without a Context (repositories,
 * formatters, demo data, AI prompts).
 */
object AppLanguage {
    private const val PREFS = "app_language"
    private const val KEY = "tag"

    /** The language [install] published last; null before the first install of this process. */
    @Volatile
    private var installed: UiLanguage? = null

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    private fun modern(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** The first of the phone's [system] languages the app has, else [UiLanguage.FALLBACK]: Android's own choice. */
    fun resolve(system: List<Locale>): UiLanguage =
        system.firstNotNullOfOrNull { UiLanguage.fromTag(it.language) } ?: UiLanguage.FALLBACK

    /** A choice stored by Android 12 or older moves to `LocaleManager` once, after the phone updates to Android 13. */
    fun shouldMigrate(stored: String?, frameworkEmpty: Boolean): Boolean =
        UiLanguage.fromTag(stored) != null && frameworkEmpty

    /** The language the user picked; null when the app follows the phone. */
    fun selected(context: Context): UiLanguage? =
        if (modern()) {
            UiLanguage.fromTag(localeManager(context).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language)
        } else {
            UiLanguage.fromTag(prefs(context).getString(KEY, null))
        }

    /** The phone's languages, without the app's own choice. */
    fun systemLocales(context: Context): List<Locale> {
        val list = if (modern()) localeManager(context).systemLocales else Resources.getSystem().configuration.locales
        return List(list.size()) { list[it] }
    }

    /** The language the UI is in now. */
    fun current(context: Context): UiLanguage = selected(context) ?: resolve(systemLocales(context))

    /** Switches the UI to [language] (null: follow the phone) and recreates [activity] in it. */
    fun set(activity: Activity, language: UiLanguage?) {
        if (modern()) {
            // Android stores the choice and recreates the Activity itself.
            localeManager(activity).applicationLocales =
                if (language == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
        } else {
            prefs(activity).edit(commit = true) { if (language == null) remove(KEY) else putString(KEY, language.tag) }
            activity.recreate()
        }
    }

    /** At app start: on Android 13+ a choice made on Android 12 or older moves to the system once. */
    fun init(context: Context) {
        if (modern()) {
            val stored = prefs(context).getString(KEY, null)
            val manager = localeManager(context)
            if (shouldMigrate(stored, manager.applicationLocales.isEmpty)) {
                manager.applicationLocales = LocaleList.forLanguageTags(stored)
            }
            if (stored != null) prefs(context).edit { remove(KEY) }
        }
        install(context)
    }

    /**
     * Publishes the current language and its texts to [AppTexts] (and as the default Locale). Called at app start and
     * whenever an Activity is created. Returns true when the language differs from the one published before in this
     * process, i.e. the user has just switched it.
     */
    fun install(context: Context): Boolean {
        val language = current(context)
        val locale = localeOf(language, systemLocales(context))
        Locale.setDefault(locale)
        AppTexts.language = language
        AppTexts.source = ResourcesText(localizedResources(context.applicationContext, locale))
        val previous = installed
        installed = language
        return previous != null && previous != language
    }

    /** For `Activity.attachBaseContext`: [base] in the chosen language on Android 8–12, as is on 13+. */
    fun wrap(base: Context): Context {
        if (modern()) return base
        val language = selected(base) ?: return base
        // The chosen language first, then the phone's, as Android 13 builds the list.
        val system = systemLocales(base)
        val locales = listOf(localeOf(language, system)) + system.filter { it.language != language.tag }
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(*locales.toTypedArray()))
        return base.createConfigurationContext(config)
    }

    /**
     * The phone's locales with their regions, the most telling one first: that of the language the user has chosen for the
     * app, then the order of the phone. The default Locale is of no use for a region: a Polish phone that shows the app in
     * English has "en" there.
     */
    fun regionLocales(context: Context): List<Locale> {
        val system = systemLocales(context)
        val chosen = selected(context)?.tag
        return system.filter { it.language == chosen } + system.filter { it.language != chosen }
    }

    /** [language] with the region of the phone's locale in that language ("en-GB" on a British phone). */
    private fun localeOf(language: UiLanguage, system: List<Locale>): Locale =
        system.firstOrNull { it.language == language.tag } ?: Locale.forLanguageTag(language.tag)

    /** Resources of the application in [locale], independent of any Activity (no leak, valid after a recreate). */
    private fun localizedResources(app: Context, locale: Locale): Resources {
        val config = Configuration(app.resources.configuration)
        config.setLocales(LocaleList(locale))
        return app.createConfigurationContext(config).resources
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun localeManager(context: Context): LocaleManager = context.getSystemService(LocaleManager::class.java)
}

/** [TextSource] over Android [Resources]. */
class ResourcesText(private val res: Resources) : TextSource {
    override fun string(id: Int, vararg args: Any): String =
        if (args.isEmpty()) res.getString(id) else res.getString(id, *args)

    override fun plural(id: Int, count: Int, vararg args: Any): String =
        res.getQuantityString(id, count, *args)
}
