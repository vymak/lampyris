package cz.vymak.lampyris.payments

import java.math.BigDecimal
import java.util.Locale

/*
 * Reads a card payment out of a notification of a bank or wallet app ("Platba kartou 349,90 CZK, LIDL PRAHA",
 * Google Wallet's title "LIDL" with "349,90 Kč s kartou Visa ••1234"). Pure and local: nothing leaves the phone. Only
 * notifications of the apps the user picked get here (PaymentNotificationListener). Bank texts come with and without
 * diacritics ("Zůstatek" / "Zustatek"), so every word list has both.
 */

/** A payment read from a notification: [amount] is positive, [incoming] marks money received (a deposit). */
data class PaymentDraft(
    val amount: BigDecimal,
    /** ISO code ("CZK", "EUR"), or null when the notification names no currency. */
    val currency: String?,
    /** The shop or counterparty, as written in the notification; null when it cannot be told. */
    val merchant: String?,
    val incoming: Boolean,
)

/**
 * The payment in a notification with [title] and [text] (the big text when there is one) of an app called [appName],
 * or null when it is not one: no amount with a currency, nothing that speaks of a payment ("Pošli mi 500 Kč"), or a
 * request to approve, a code, a declined or a future payment, or an advert.
 */
fun parsePaymentNotification(title: String?, text: String?, appName: String? = null): PaymentDraft? {
    val cleanTitle = title.normalized()
    val cleanText = text.normalized()
    val whole = listOf(cleanTitle, cleanText).filter { it.isNotEmpty() }.joinToString("\n")
    if (whole.isEmpty() || NOT_A_PAYMENT.containsMatchIn(whole) || !PAYMENT_CUE.containsMatchIn(whole)) return null

    val found = findAmount(cleanText, inTitle = false) ?: findAmount(cleanTitle, inTitle = true) ?: return null
    val source = if (found.inTitle) cleanTitle else cleanText
    val incoming = found.signedPlus || INCOMING.containsMatchIn(whole)
    // The text first: in a text message the title is the sender ("KB"), not the shop. The title is the shop only in a
    // wallet's notification, whose text starts with the amount ("349,90 Kč s kartou …").
    val merchant = labelledMerchant(whole)
        ?: merchantAfterAmount(source, found.end)
        ?: if (!found.inTitle && found.start == 0) merchantFromTitle(cleanTitle, appName) else null
        ?: if (found.inTitle) cleanText.lineSequence().firstOrNull()?.cleanMerchant() else null
    return PaymentDraft(amount = found.amount, currency = found.currency, merchant = merchant, incoming = incoming)
}

// ---- Amounts ----

private class FoundAmount(
    val amount: BigDecimal,
    val currency: String?,
    val start: Int,
    val end: Int,
    val signedPlus: Boolean,
    val inTitle: Boolean,
)

/**
 * A number with a currency before or after it; the first one that is not a balance. A balance word counts only in the
 * same sentence and after the previous amount: "Zůstatek 1 234 Kč, platba 349 Kč" is a payment of 349.
 */
private fun findAmount(text: String, inTitle: Boolean): FoundAmount? {
    if (text.isEmpty()) return null
    var previousEnd = 0
    for (match in AMOUNT.findAll(text)) {
        val start = match.range.first
        var before = text.substring(maxOf(start - BALANCE_LOOKBEHIND, previousEnd).coerceAtMost(start), start)
        SENTENCE_BREAK.findAll(before).lastOrNull()?.let { before = before.substring(it.range.last + 1) }
        previousEnd = match.range.last + 1
        if (BALANCE.containsMatchIn(before)) continue
        val number = match.groups["n1"]?.value ?: match.groups["n2"]?.value ?: continue
        val symbol = match.groups["c1"]?.value ?: match.groups["c2"]?.value ?: continue
        val sign = match.groups["s1"]?.value ?: match.groups["s2"]?.value
        val amount = parseNumber(number) ?: continue
        if (amount.signum() <= 0) continue
        return FoundAmount(
            amount = amount,
            currency = currencyCode(symbol),
            start = start,
            end = match.range.last + 1,
            signedPlus = sign == "+",
            inTitle = inTitle,
        )
    }
    return null
}

/**
 * A number as banks write it: "1 234,50", "1.234,50", "1,234.50", "349.90", "349,-", "1234". The last separator
 * followed by one or two digits is the decimal one; the others group thousands.
 */
internal fun parseNumber(raw: String): BigDecimal? {
    val compact = raw.replace(Regex("[\\s  ']"), "").removeSuffix(",-").removeSuffix(".-")
    if (compact.isEmpty()) return null
    val lastSeparator = compact.indexOfLast { it == ',' || it == '.' }
    val normalized = if (lastSeparator >= 0 && compact.length - lastSeparator - 1 in 1..2) {
        compact.substring(0, lastSeparator).replace(",", "").replace(".", "") + "." + compact.substring(lastSeparator + 1)
    } else {
        compact.replace(",", "").replace(".", "")
    }
    return normalized.toBigDecimalOrNull()
}

private fun currencyCode(symbol: String): String? = when (symbol.lowercase(Locale.ROOT)) {
    "kč", "kc", "czk" -> "CZK"
    "€", "eur" -> "EUR"
    "$", "usd" -> "USD"
    "£", "gbp" -> "GBP"
    "zł", "pln" -> "PLN"
    "ft", "huf" -> "HUF"
    "chf" -> "CHF"
    else -> symbol.uppercase(Locale.ROOT).takeIf { it.length == 3 && it.all(Char::isLetter) }
}

// ---- Merchant ----

/** A wallet's title is the shop, unless it names the app or is a generic heading ("Platba kartou", "Transakce"). */
private fun merchantFromTitle(title: String, appName: String?): String? {
    if (title.isEmpty()) return null
    if (appName != null && title.equals(appName.trim(), ignoreCase = true)) return null
    if (GENERIC_TITLE.containsMatchIn(title)) return null
    return title.cleanMerchant()
}

/** "Obchodník: LIDL", "Místo: Kavárna", "Merchant: Amazon". */
private fun labelledMerchant(text: String): String? =
    MERCHANT_LABEL.find(text)?.groups?.get("m")?.value?.cleanMerchant()

/**
 * What follows the amount: "349,90 CZK, LIDL PRAHA, dne 12.12.", "349,90 Kč u LIDL", "349 Kč byla provedena
 * u obchodníka LIDL" (filler words and the preposition skipped), up to the next comma, full stop, line break, date or
 * balance. Card words ("s kartou …") and account numbers ("na účet 123456789/0300") are no merchant.
 */
private fun merchantAfterAmount(text: String, from: Int): String? {
    if (from >= text.length) return null
    var rest = text.substring(from).trimStart(' ', ',', ';', ':', '-', '–', '—', ' ')
    MERCHANT_INTRO.find(rest.take(INTRO_WINDOW))?.let { intro ->
        val filler = rest.substring(0, intro.range.first).trim()
        if (filler.isEmpty() || FILLER.matches(filler)) rest = rest.substring(intro.range.last + 1)
    }
    if (CARD_WORDS.containsMatchIn(rest.take(CARD_WORD_WINDOW))) return null
    val candidate = rest.split(MERCHANT_END, limit = 2).first()
    if (ACCOUNT_REFERENCE.containsMatchIn(candidate)) return null
    return candidate.cleanMerchant()
}

private fun String.cleanMerchant(): String? {
    val clean = trim().trim(',', '.', ':', ';', '-', '–', '"', '„', '“').trim()
    if (clean.length !in MERCHANT_LENGTH || clean.none(Char::isLetter)) return null
    if (AMOUNT.containsMatchIn(clean)) return null
    return clean
}

private fun String?.normalized(): String = this.orEmpty().replace(' ', ' ').replace(' ', ' ').trim()

private const val BALANCE_LOOKBEHIND = 50
private const val CARD_WORD_WINDOW = 12
private const val INTRO_WINDOW = 40
private val MERCHANT_LENGTH = 2..40

private const val NUMBER = "\\d{1,3}(?:[ \\u00A0\\u202F.,']\\d{3})+(?:[.,]\\d{1,2}|,-)?|\\d+(?:[.,]\\d{1,2}|,-)?"
private const val CURRENCY = "Kč|Kc|CZK|EUR|€|USD|\\$|GBP|£|PLN|zł|HUF|Ft|CHF"

/**
 * "−349,90 Kč", "349.90 CZK", "CZK 349,90", "€12.50", "+1 000 Kč". Never inside a word or another number: not
 * "234 349" out of "••1234 349 Kč", not "32 349,90" out of "14:32 349,90 Kč", not "Ft 365" out of "Microsoft 365".
 */
private val AMOUNT = Regex(
    "(?<![\\p{L}\\p{N}.,/])(?<!\\d:)(?:(?<s1>[+\\-−])\\s?)?(?<n1>$NUMBER)\\s?(?<c1>$CURRENCY)(?![\\p{L}])" +
        "|(?<![\\p{L}])(?<c2>$CURRENCY)\\s?(?:(?<s2>[+\\-−])\\s?)?(?<n2>$NUMBER)(?![\\p{N}])",
    RegexOption.IGNORE_CASE,
)

private val BALANCE = Regex(
    "zůstat|zustat|disponibil|stav (?:účtu|uctu|konta)|k dispozici|limit|balance|available",
    RegexOption.IGNORE_CASE,
)

/**
 * Not a done payment: approvals and codes, declined or failed payments, payments still to come, adverts. Words with
 * and without diacritics.
 */
private val NOT_A_PAYMENT = Regex(
    "potvrďte|potvrdte|schvalte|schvalit|ověřte|overte|ověřovací|overovaci|" +
        "jednorázov\\p{L}*\\s+(?:kód|kod|heslo)|jednorazov\\p{L}*\\s+(?:kód|kod|heslo)|(?:kód|kod)\\s+(?:pro|k)\\s|" +
        "approve|confirm the|verification code|one-time (?:code|password)|\\botp\\b|" +
        "zamítnut|zamitnut|odmítnut|odmitnut|nebyla provedena|nebyla zpracována|nebyla zpracovana|neproběhl|" +
        "neprobehl|nedostatek|declined|rejected|failed|" +
        "bude (?:stržen|strzen|odepsán|odepsan|zaúčtován|zauctovan)|will be (?:charged|debited)|" +
        "sleva|slevu|slevou|získejte|ziskejte|vyhrajte|kupón|kupon|promo",
    RegexOption.IGNORE_CASE,
)

/** Something that speaks of a payment; a message that only mentions money ("Pošli mi 500 Kč") has none. */
private val PAYMENT_CUE = Regex(
    "platb|zaplac|transakc|kart|nákup|nakup|úhrad|uhrad|výběr|vyber|vklad|odchozí|odchozi|příchozí|prichozi|" +
        "příjem|prijem|připsán|pripsan|přišl|prisl|stržen|strzen|odepsán|odepsan|obdržel|obdrzel|vratk|vrácen|" +
        "vracen|debet|payment|paid|purchase|transaction|card|spent|received|refund|withdraw|visa|maestro|wallet|" +
        "google pay|apple pay",
    RegexOption.IGNORE_CASE,
)

/** Money received. "Příjem" only as a word (not "příjemce", the payee of an outgoing payment). */
private val INCOMING = Regex(
    "příchozí|prichozi|připsán|pripsan|příjem(?!\\p{L})|prijem(?!\\p{L})|přišl|prisl|obdržel|obdrzel|vratk|vrácen|" +
        "vracen|refund|incoming|received|credited",
    RegexOption.IGNORE_CASE,
)

private val GENERIC_TITLE = Regex(
    "^(platba|transakce|karta|kartou|nákup|nakup|výdaj|vydaj|pohyb|odchozí|odchozi|příchozí|prichozi|upozornění|" +
        "upozorneni|oznámení|oznameni|nová|nova|payment|transaction|card|purchase|spent|alert|notification|new)\\b",
    RegexOption.IGNORE_CASE,
)

private val MERCHANT_LABEL = Regex(
    "(?:obchodník|obchodnik|místo|misto|u obchodníka|merchant|where)\\s*:\\s*(?<m>[^,\\n;]{2,40})",
    RegexOption.IGNORE_CASE,
)

/** The end of a sentence or line before an amount. */
private val SENTENCE_BREAK = Regex("[.;!?]\\s|\\n")

/** The word before the merchant: "u LIDL", "v obchodě Albert", "at Starbucks", "od Jan Novák". */
private val MERCHANT_INTRO = Regex(
    "(?:^|\\s)(?:u obchodníka|u obchodnika|v obchodě|v obchode|u|v|ve|na|od|at|in|from|@)\\s+",
    RegexOption.IGNORE_CASE,
)

/** Words between the amount and the preposition: "byla provedena u …". */
private val FILLER = Regex(
    "(?:(?:byla|byl|bylo|provedena|provedeno|proveden|zaplacena|zaplaceno|uskutečněna|uskutecnena|proběhla|" +
        "probehla|realizována|realizovana)\\s*)+",
    RegexOption.IGNORE_CASE,
)

/** "s kartou …", "kartou …", "with Visa …": the card, not the shop. */
private val CARD_WORDS = Regex("^(?:s kartou|kartou|karta|with|using|card)\\b", RegexOption.IGNORE_CASE)

/** An account, not a shop: "účet 123456789/0300", "account …". */
private val ACCOUNT_REFERENCE = Regex("^(?:účet|ucet|účtu|uctu|account)\\b|\\d{2,}/\\d{4}", RegexOption.IGNORE_CASE)

private val MERCHANT_END = Regex(
    "[,;\\n]|\\.\\s|\\s(?:dne|date|on|ze dne|zůstatek|zustatek|stav|balance)\\b|\\s\\d{1,2}\\.\\s?\\d{1,2}\\.",
    RegexOption.IGNORE_CASE,
)
