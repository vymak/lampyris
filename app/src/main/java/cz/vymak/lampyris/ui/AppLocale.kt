package cz.vymak.lampyris.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/** The only UI language of the app. */
val AppLocale: Locale = Locale.forLanguageTag("cs-CZ")

/**
 * The texts are Czech only (res/values), so the resources must use Czech rules too: with a phone set to English,
 * Android would otherwise pick plural forms by English rules ("4 pravidel" instead of "4 pravidla") and the date
 * pickers would show English month names. Used from MainActivity.attachBaseContext.
 */
fun Context.withAppLocale(): Context {
    val configuration = Configuration(resources.configuration)
    configuration.setLocales(LocaleList(AppLocale))
    return createConfigurationContext(configuration)
}
