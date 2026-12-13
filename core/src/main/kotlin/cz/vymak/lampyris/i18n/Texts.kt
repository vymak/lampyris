package cz.vymak.lampyris.i18n

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/*
 * UI language and texts for code outside composition. Pure Kotlin (androidx.annotation only), so the data layer and
 * the formatters can use it and JVM tests can run it: the app installs a TextSource over Android resources
 * (ResourcesText, see AppLanguage), the unit tests one over the XML files of values-cs (XmlTexts in src/test).
 */

/** A language of the UI, with its own name ([endonym]) as the language picker shows it. */
enum class UiLanguage(val tag: String, val endonym: String) {
    CS("cs", "Čeština"),
    EN("en", "English"),
    ;

    companion object {
        fun fromTag(tag: String?): UiLanguage? = entries.firstOrNull { it.tag == tag }

        /** English is the default resources (`values`), so a phone in any other language gets English. */
        val FALLBACK = EN
    }
}

/** UI texts by resource id. */
interface TextSource {
    fun string(@StringRes id: Int, vararg args: Any): String
    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String
}

/**
 * The UI language and texts of the running app, for code without a Context: repositories (validation messages),
 * formatters (number and date style), demo data and AI prompts.
 *
 * Set at app start and again whenever an Activity is created (a language change recreates it). Until the app sets
 * it, the language is Czech and [source] is missing; JVM tests install Czech texts from the XML files.
 */
object AppTexts {
    @Volatile
    var language: UiLanguage = UiLanguage.CS

    @Volatile
    var source: TextSource? = null

    private fun requireSource(): TextSource = source ?: error("AppTexts.source is not installed")

    fun string(@StringRes id: Int, vararg args: Any): String = requireSource().string(id, *args)

    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String = requireSource().plural(id, count, *args)

    /** [cs] or [en] by the UI [language]: for short texts that are data rather than UI (demo content, AI prompts). */
    fun pick(cs: String, en: String): String = when (language) {
        UiLanguage.CS -> cs
        UiLanguage.EN -> en
    }

    val isCzech: Boolean get() = language == UiLanguage.CS
}
