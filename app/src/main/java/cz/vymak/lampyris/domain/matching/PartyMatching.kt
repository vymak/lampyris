package cz.vymak.lampyris.domain.matching

import java.text.Normalizer
import java.util.Locale

/*
 * Whether two texts name the same counterparty (a shop on a receipt, the payee of a card payment). Banks write
 * merchants without apostrophes and diacritics, in capitals and with the branch and the city after the name
 * ("MCDONALDS 20300102 PRAHA 9 CZ"), so names are compared as folded words. Pure Kotlin without Android; no feature's
 * types, so any feature that matches payments can use it.
 */

/** Shorter texts ("OMV", "dm") are too common inside other names: they match only as the whole name. */
private const val MIN_CONTAINED_LENGTH = 4

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val APOSTROPHES = Regex("['\u2019\u2018`\u00B4]")
private val NOT_WORD = Regex("[^a-z0-9]+")

/**
 * [text] as lower-case ASCII words: "ROHLÍK.CZ, Praha" gives "rohlik cz praha", "McDonald's" gives "mcdonalds" (an
 * apostrophe joins, every other punctuation separates). Empty for null, blank or a text without Latin letters and
 * digits.
 */
fun simplifyParty(text: String?): String {
    if (text.isNullOrBlank()) return ""
    // Apostrophes first: NFD would keep them, but the accent sign U+00B4 must not become a separator.
    val joined = text.replace(APOSTROPHES, "")
    return Normalizer.normalize(joined, Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase(Locale.ROOT)
        .replace(NOT_WORD, " ")
        .trim()
}

/** Whether [a] and [b] name the same party: equal, or one contains the other as whole words (at least 4 characters). */
fun sameParty(a: String?, b: String?): Boolean {
    val x = simplifyParty(a)
    val y = simplifyParty(b)
    if (x.isEmpty() || y.isEmpty()) return false
    if (x == y) return true
    val (short, long) = if (x.length <= y.length) x to y else y to x
    return short.length >= MIN_CONTAINED_LENGTH && " $long ".contains(" $short ")
}

/** Names of the cash account, in lower case; see [isCashAccountName]. */
private val CASH_ACCOUNT_NAMES = setOf("cash account", "(cash)", "(hotovost)")

/**
 * Whether [name] is the one account that stands for cash, where payments without a payee or payer end up: "Cash account" on
 * a server (never translated), "(cash)" or "(hotovost)" offline. There it keeps the name from the day it was created, so both
 * count in every UI language. It is no shop and no payer.
 */
fun isCashAccountName(name: String?): Boolean = name != null && name.trim().lowercase(Locale.ROOT) in CASH_ACCOUNT_NAMES
