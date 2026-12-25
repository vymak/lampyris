package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.ui.format.nameCollator
import cz.vymak.lampyris.ui.reserve.ownMoney
import java.math.BigDecimal
import java.text.Collator
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/*
 * Pure presentation logic of the accounts screens (no Android, no Compose), so it can be unit tested and previewed.
 */

/** One block of account rows. [title] null = no header; [isOther] = the "Ostatní" block of ungrouped accounts. */
internal data class AccountSection(
    val title: String?,
    val isOther: Boolean,
    val accounts: List<Account>,
)

/** Everything one tab of the accounts list shows. */
internal data class AccountsTabModel(
    /** Totals per currency for the header card (primary currency first); empty = no header card. */
    val totals: List<Money>,
    /** Number of accounts counted in [totals]. */
    val totalsCount: Int,
    /** A counted account has a virtual balance (a credit limit), which is not in [totals]: the header says so. */
    val totalsWithoutVirtual: Boolean,
    /** Active accounts matching the query, grouped. */
    val sections: List<AccountSection>,
    /** Inactive accounts matching the query, sorted. */
    val inactive: List<Account>,
) {
    val activeCount: Int get() = sections.sumOf { it.accounts.size }
    val isEmpty: Boolean get() = activeCount == 0 && inactive.isEmpty()
}

/** Sort order inside a group: Firefly III's `order`, then name by [collator] (the UI language's collation). */
private fun accountOrder(collator: Collator): Comparator<Account> = Comparator { a, b ->
    val byOrder = (a.order ?: Int.MAX_VALUE).compareTo(b.order ?: Int.MAX_VALUE)
    if (byOrder != 0) byOrder else collator.compare(a.name, b.name)
}

/**
 * Builds the tab content: filters by [query] (name, IBAN, account number; case and diacritics insensitive), splits
 * active and inactive accounts, groups active ones by [Account.groupTitle] and computes the header totals.
 * Totals are shown for [AccountListType.ASSET] (active accounts included in net worth) and
 * [AccountListType.LIABILITIES] (active liabilities), and only while there is no query.
 */
internal fun buildAccountsTabModel(
    type: AccountListType,
    accounts: List<Account>,
    query: String,
    primaryCurrency: Currency?,
): AccountsTabModel {
    val needle = normalizeForSearch(query)
    val matching = if (needle.isEmpty()) accounts else accounts.filter { it.matches(needle) }
    val (active, inactive) = matching.partition { it.active }
    val collator = nameCollator(Collator.SECONDARY)
    val order = accountOrder(collator)

    val titled = active.filter { !it.groupTitle.isNullOrBlank() }
    val sections = if (titled.isEmpty()) {
        if (active.isEmpty()) emptyList() else listOf(AccountSection(null, false, active.sortedWith(order)))
    } else {
        // Sorted as a list: the collator ignores case, so a sorted map would merge "Auto" and "auto" (two groups on
        // PostgreSQL) and drop the accounts of one of them.
        val groups = titled.groupBy { it.groupTitle!!.trim() }
            .entries
            .sortedWith { a, b -> collator.compare(a.key, b.key).takeIf { it != 0 } ?: a.key.compareTo(b.key) }
            .map { (title, list) -> AccountSection(title, false, list.sortedWith(order)) }
        val other = active.filter { it.groupTitle.isNullOrBlank() }
        if (other.isEmpty()) groups else groups + AccountSection(null, true, other.sortedWith(order))
    }

    val counted = when {
        needle.isNotEmpty() -> emptyList()
        type == AccountListType.ASSET -> accounts.filter { it.active && it.includeInNetWorth }
        type == AccountListType.LIABILITIES -> accounts.filter { it.active }
        else -> emptyList()
    }
    return AccountsTabModel(
        totals = currencyTotals(counted, primaryCurrency),
        totalsCount = counted.size,
        totalsWithoutVirtual = counted.any { it.virtualBalance.signum() != 0 },
        sections = sections,
        inactive = inactive.sortedWith(order),
    )
}

/** Sum of what the accounts really hold (as in the net worth) per currency code, the primary currency first, then by code. */
internal fun currencyTotals(accounts: List<Account>, primaryCurrency: Currency?): List<Money> {
    if (accounts.isEmpty()) return emptyList()
    return accounts
        .groupBy { it.currency.code }
        .map { (_, list) -> Money(list.fold(BigDecimal.ZERO) { acc, a -> acc + a.ownMoney }, list.first().currency) }
        .sortedWith(
            compareBy<Money> { if (primaryCurrency != null && it.currency.code == primaryCurrency.code) 0 else 1 }
                .thenBy { it.currency.code },
        )
}

private fun Account.matches(needle: String): Boolean {
    if (normalizeForSearch(name).contains(needle)) return true
    val compactNeedle = needle.replace(" ", "")
    if (compactNeedle.isEmpty()) return false
    return listOfNotNull(iban, accountNumber).any { normalizeForSearch(it).replace(" ", "").contains(compactNeedle) }
}

/** Lower case without diacritics and with collapsed whitespace ("Spořicí  účet" -> "sporici ucet"). */
internal fun normalizeForSearch(text: String): String {
    val decomposed = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
    return decomposed
        .replace(DIACRITICS, "")
        .lowercase(Locale.ROOT)
        .replace(WHITESPACE, " ")
}

private val DIACRITICS = Regex("\\p{Mn}+")
private val WHITESPACE = Regex("\\s+")

/**
 * Short form of the account's IBAN or number for a list subtitle: "CZ65 … 5399" for an IBAN, "…6789/0800" for a
 * Czech account number with a bank code, else the last four characters. Short values are returned as they are.
 */
internal fun shortAccountNumber(account: Account): String? {
    val iban = account.iban?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() }
    if (iban != null) {
        return if (iban.length > 10) "${iban.take(4)} … ${iban.takeLast(4)}" else iban
    }
    val number = account.accountNumber?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val slash = number.lastIndexOf('/')
    if (slash > 0) {
        val main = number.substring(0, slash).trim()
        val bank = number.substring(slash).trim()
        return if (main.length > 6) "…${main.takeLast(4)}$bank" else number
    }
    return if (number.length > 10) "…${number.takeLast(4)}" else number
}

/** IBAN in groups of four characters: "CZ65 0800 0000 1920 0014 5399". */
internal fun formatIban(iban: String): String =
    iban.filterNot { it.isWhitespace() }.uppercase(Locale.ROOT).chunked(4).joinToString(" ")

/**
 * Appends a page of transactions to [existing]. The API paginates splits, so the splits of one group can arrive on
 * several pages: a group that is already there gets the missing splits merged in by journal id (see mergePage).
 */
internal fun appendDeduplicated(existing: List<TransactionGroup>, page: List<TransactionGroup>): List<TransactionGroup> =
    existing.mergePage(page)

/** Transactions grouped by local date in first-appearance order (each date appears once). */
internal fun groupByDay(groups: List<TransactionGroup>): List<Pair<LocalDate, List<TransactionGroup>>> {
    val byDay = LinkedHashMap<LocalDate, MutableList<TransactionGroup>>()
    for (group in groups) {
        byDay.getOrPut(group.date.toLocalDate()) { ArrayList() }.add(group)
    }
    return byDay.map { (date, list) -> date to list }
}
