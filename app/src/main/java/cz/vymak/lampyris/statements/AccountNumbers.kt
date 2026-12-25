package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.model.Account
import java.util.Locale

/**
 * Czech account numbers and IBANs, so a statement's account and its counterparties can be matched with the user's own
 * accounts in Firefly III (as the user typed them, with or without spaces and zeros).
 *
 * Canonical form: "[prefix-]number/bank" without leading zeros (no prefix when it is 0). A Czech IBAN converts to the
 * same form: "CZ65 0800 0000 1920 0014 5399" equals "19-2000145399/0800". Foreign IBANs stay (uppercase, no spaces).
 */
internal object AccountNumbers {

    private val CZECH = Regex("^(?:(\\d{1,6})-)?(\\d{1,10})(?:/(\\d{4}))?$")
    private val CZECH_IBAN = Regex("^CZ\\d{2}(\\d{4})(\\d{6})(\\d{10})$")
    private val IBAN = Regex("^[A-Z]{2}\\d{2}[A-Z0-9]{4,30}$")
    private val IBAN_START = Regex("^[A-Z]{2}\\d{2}")
    private val BANK = Regex("^\\d{1,4}$")

    private fun strip(text: String) = text.replace(BLANKS, "").uppercase(Locale.ROOT)

    private fun noZeros(digits: String) = digits.trimStart('0').ifEmpty { "0" }

    private fun czech(raw: String, bankCode: String? = null): String? {
        val (prefixDigits, number, ownBank) = CZECH.find(raw)?.destructured ?: return null
        val bank = ownBank.ifEmpty { bankCode?.trim()?.takeIf { BANK.matches(it) }?.padStart(4, '0').orEmpty() }
        val prefix = noZeros(prefixDigits)
        return buildString {
            if (prefix != "0") append(prefix).append('-')
            append(noZeros(number))
            if (bank.isNotEmpty()) append('/').append(bank)
        }
    }

    /** The Czech account of a CZ IBAN in canonical form, or null. */
    fun fromCzechIban(iban: String): String? =
        CZECH_IBAN.find(strip(iban))?.destructured?.let { (bank, prefix, number) -> czech("$prefix-$number/$bank") }

    /** The canonical form; [bankCode] completes a number given without one. Null for blank input. */
    fun normalize(raw: String?, bankCode: String? = null): String? {
        val text = strip(raw.orEmpty())
        if (text.isEmpty()) return null
        if (IBAN.matches(text)) return fromCzechIban(text) ?: text
        return czech(text, bankCode) ?: text
    }

    /** Every canonical key of an account (its number and its IBAN). */
    fun keys(accountNumber: String?, iban: String?): Set<String> = buildSet {
        for (raw in listOf(accountNumber, iban)) {
            normalize(raw)?.let(::add)
            val plain = strip(raw.orEmpty())
            if (IBAN_START.containsMatchIn(plain)) add(plain)
        }
    }

    /**
     * Whether the canonical keys [a] and [b] are surely two accounts. One without a bank code may be the other with it, and a
     * foreign IBAN cannot be compared with a national number.
     */
    fun differ(a: String?, b: String?): Boolean {
        if (a == null || b == null || IBAN_START.containsMatchIn(a) != IBAN_START.containsMatchIn(b)) return false
        return if ('/' in a && '/' in b) a != b else withoutBank(a) != withoutBank(b)
    }

    private fun withoutBank(key: String) = key.substringBefore('/')

    /**
     * The account whose number or IBAN is [key]. A key or an account number without a bank code matches on the number
     * alone (some statements and users leave it out), but only when exactly one account fits.
     */
    fun find(key: String?, accounts: List<Account>): Account? {
        if (key == null) return null
        accounts.firstOrNull { key in keys(it.accountNumber, it.iban) }?.let { return it }
        if (IBAN_START.containsMatchIn(key)) return null
        val bare = withoutBank(key)
        return accounts.filter { account ->
            keys(account.accountNumber, account.iban)
                .any { withoutBank(it) == bare && ('/' !in it || '/' !in key) }
        }.singleOrNull()
    }

    /** The user's account a statement belongs to, by its number or IBAN. */
    fun find(statement: ParsedStatement, accounts: List<Account>): Account? =
        find(statement.accountNumber, accounts) ?: find(normalize(statement.iban), accounts)
}
