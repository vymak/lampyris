package cz.vymak.lampyris.ui.format

import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import java.text.Collator
import java.util.Locale

/*
 * Sorting of names in the UI language: Czech collation ("ch" after "h", "č" after "c") in Czech, English in English.
 * Pure Kotlin/JVM, no Android dependencies.
 */

private val CZECH_COLLATION: Locale = Locale.forLanguageTag("cs-CZ")

/** The locale whose collation sorts names in the UI language. */
fun collationLocale(): Locale = when (AppTexts.language) {
    UiLanguage.CS -> CZECH_COLLATION
    UiLanguage.EN -> Locale.ENGLISH
}

/**
 * A new [Collator] for names in the UI language, with [strength] as in [Collator] (default tertiary). Create one per
 * sort: the language can change while the app runs.
 */
fun nameCollator(strength: Int = Collator.TERTIARY): Collator =
    Collator.getInstance(collationLocale()).apply { this.strength = strength }
