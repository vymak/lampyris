package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/*
 * The conditions of the rules, which are the operators of the search too (DemoSearch.kt). What they mean follows the
 * search of Firefly III v6.7.15 (docs/API_MANAGEMENT_NOTES.md, section 3).
 */

/** Whether a split fits one condition. */
internal typealias RuleCondition = (DemoSplitRef) -> Boolean

/** Null: it cannot be said, because the split does not have the thing asked about. */
private typealias RuleCheck = (DemoSplitRef) -> Boolean?

/** The balance of an account right before a transaction, with its virtual balance. */
internal fun interface BalanceBefore {
    fun of(account: DemoAccount, ref: DemoSplitRef): BigDecimal
}

/**
 * Reads [trigger] once, to ask about many splits. The result knows the accounts, attachments and balances of now, so it
 * is good until the ledger changes.
 *
 * A condition whose value cannot be read, and one about a thing the split does not have (an external id, an attachment, a
 * foreign amount), matches neither as it is nor negated. The opposite of a limit is the other limit, as on the server: a
 * value right at it fits both.
 */
internal fun DemoLedger.conditionOf(
    trigger: RuleTrigger,
    today: LocalDate,
    balances: BalanceBefore = indexedBalances(),
): RuleCondition {
    if (trigger.type.startsWith("attachment_")) return attachmentCondition(trigger)
    val opposite = if (trigger.prohibited) oppositeLimit(trigger.type) else null
    val check = checkOf(opposite ?: trigger.type, trigger.value, today, balances) ?: return { false }
    val wanted = !trigger.prohibited || opposite != null
    return { ref -> check(ref) == wanted }
}

private val LIMITS = listOf("_less" to "_more", "_before" to "_after").flatMap { (a, b) -> listOf(a to b, b to a) }

private fun oppositeLimit(type: String): String? =
    LIMITS.firstOrNull { type.endsWith(it.first) }?.let { (suffix, other) -> type.removeSuffix(suffix) + other }

private inline fun onSplit(crossinline check: (TransactionSplit) -> Boolean?): RuleCheck = { ref -> check(ref.split) }

private fun onRef(check: RuleCheck): RuleCheck = check

private inline fun onAmount(value: String, crossinline check: (TransactionSplit, BigDecimal) -> Boolean?): RuleCheck? {
    val limit = parseRuleAmount(value) ?: return null
    return onSplit { split -> check(split, limit) }
}

/** Null for conditions that can never match: unreadable values and data the app does not have. */
private fun DemoLedger.checkOf(type: String, value: String, today: LocalDate, balances: BalanceBefore): RuleCheck? = when (type) {
    // Neither this nor its opposite is an opening balance or a correction: "any transaction -> delete" must not take them.
    "exists" -> onSplit { if (it.type in ORDINARY) true else null }
    // As on the server, an opening balance does not count as one that lacks a category.
    "has_no_category" -> onSplit { if (isBareOpening(it)) null else it.categoryId == null }
    "has_any_category" -> onSplit { if (isBareOpening(it)) null else it.categoryId != null }
    "has_no_budget" -> onSplit { it.budgetId == null }
    "has_any_budget" -> onSplit { it.budgetId != null }
    "has_no_bill" -> onSplit { it.subscriptionId == null }
    "has_any_bill" -> onSplit { it.subscriptionId != null }
    "has_no_tag" -> onSplit { it.tags.isEmpty() }
    "has_any_tag" -> onSplit { it.tags.isNotEmpty() }
    "any_notes" -> onSplit { !it.notes.isNullOrBlank() }
    "no_notes" -> onSplit { it.notes.isNullOrBlank() }
    "reconciled" -> onSplit { it.reconciled }
    "has_attachments" -> onSplit { it.hasAttachments }
    "has_no_attachments" -> onSplit { !it.hasAttachments }
    "source_is_cash" -> onSplit { it.sourceType == CASH_TYPE }
    "destination_is_cash" -> onSplit { it.destinationType == CASH_TYPE }
    "account_is_cash" -> onSplit { it.sourceType == CASH_TYPE || it.destinationType == CASH_TYPE }
    "has_foreign_amount" -> onSplit { split -> split.foreignAmount?.signum()?.let { it != 0 } ?: false }
    "any_external_id" -> onSplit { !it.externalId.isNullOrBlank() }
    "no_external_id" -> onSplit { it.externalId.isNullOrBlank() }
    // The app writes no external URLs.
    "any_external_url" -> onSplit { false }
    "no_external_url" -> onSplit { true }
    "tag_is_not" -> onSplit { split -> split.tags.none { it.equals(value, ignoreCase = true) } }
    "transaction_type" -> value.trim().let { wanted -> onSplit { it.type.apiValue.equals(wanted, ignoreCase = true) } }
    // Also the currency of a foreign amount: 10 € paid from an account in crowns is a payment in euros.
    "currency_is" -> currencyNamed(value)?.let { wanted ->
        onSplit { it.currency.code == wanted.code || it.foreignCurrency?.code == wanted.code }
    }
    "foreign_currency_is" -> currencyNamed(value)?.let { wanted -> onSplit { it.foreignCurrency?.code == wanted.code } }
    "amount_is" -> onAmount(value) { split, amount -> split.amount.compareTo(amount) == 0 }
    "amount_less" -> onAmount(value) { split, limit -> split.amount <= limit }
    "amount_more" -> onAmount(value) { split, limit -> split.amount >= limit }
    // No foreign amount is a different one, but neither a small nor a large one.
    "foreign_amount_is" -> onAmount(value) { split, amount -> split.foreignAmount?.let { it.compareTo(amount) == 0 } ?: false }
    "foreign_amount_less" -> onAmount(value) { split, limit -> split.foreignAmount?.let { it <= limit } }
    "foreign_amount_more" -> onAmount(value) { split, limit -> split.foreignAmount?.let { it >= limit } }
    "date_on", "date_before", "date_after" -> dateCheck(type, value, today) { it.split.date.toLocalDate() }
    // Null for a split whose times are not known.
    "created_at_on", "created_at_before", "created_at_after" ->
        dateCheck(type, value, today) { ref -> dayOf(groupTimes[ref.group.id]?.journals?.get(ref.split.journalId)?.created) }
    "updated_at_on", "updated_at_before", "updated_at_after" ->
        dateCheck(type, value, today) { ref -> dayOf(groupTimes[ref.group.id]?.journals?.get(ref.split.journalId)?.changed) }
    "account_id" -> idList(value).let { ids -> onSplit { it.sourceId in ids || it.destinationId in ids } }
    "source_account_id" -> value.trim().let { id -> onSplit { it.sourceId == id } }
    "destination_account_id" -> value.trim().let { id -> onSplit { it.destinationId == id } }
    "id" -> idList(value).let { ids -> onRef { it.group.id in ids } }
    "journal_id" -> idList(value).let { ids -> onSplit { it.journalId in ids } }
    // The server asks only transactions a recurrence has created.
    "recurrence_id" -> value.trim().let { id -> onRef { ref -> recurrenceOfGroup[ref.group.id]?.let { it == id } } }
    else -> if ("_balance_" in type) balanceCheck(type, value, balances) else textCheck(type, value)
}

private fun isBareOpening(split: TransactionSplit) = split.type == TransactionType.OPENING_BALANCE && split.categoryId == null

/**
 * The name of one side of a transaction as conditions see it. The hidden accounts behind opening balances and corrections
 * bear the name of the account they belong to, but money from them is not money from that account.
 */
private fun visibleName(name: String?, type: String?): String? = name.takeUnless { type in HIDDEN_ACCOUNT_TYPES }

private val HIDDEN_ACCOUNT_TYPES = setOf("Initial balance account", "Reconciliation account")

/** The conditions _is, _contains, _starts and _ends. */
private fun DemoLedger.textCheck(type: String, value: String): RuleCheck? {
    val operator = DemoRuleCatalog.textSuffixes.firstOrNull { type.endsWith(it) } ?: return null
    fun fits(actual: String?) = evaluateText(operator, actual, value)
    fun fitsExactly(actual: String?) = evaluateExact(operator, actual, value)
    // Which accounts have the number: once for all the splits, and only when some split gets that far.
    val numbered by lazy(LazyThreadSafetyMode.NONE) {
        accounts.filter { fits(it.accountNumber) || fits(it.iban) }.mapTo(HashSet()) { it.id }
    }
    return when (type.removeSuffix(operator)) {
        // The title of a split transaction counts for each of its splits.
        "description" -> onRef { fitsExactly(it.split.description) || fitsExactly(it.group.title) }
        "notes" -> onSplit { fits(it.notes) }
        "source_account" -> onSplit { fits(visibleName(it.sourceName, it.sourceType)) }
        "destination_account" -> onSplit { fits(visibleName(it.destinationName, it.destinationType)) }
        "account" -> onSplit {
            fits(visibleName(it.sourceName, it.sourceType)) || fits(visibleName(it.destinationName, it.destinationType))
        }
        "source_account_nr" -> onSplit { it.sourceId in numbered }
        "destination_account_nr" -> onSplit { it.destinationId in numbered }
        "account_nr" -> onSplit { it.sourceId in numbered || it.destinationId in numbered }
        "category" -> onSplit { fits(it.categoryName) }
        "budget" -> onSplit { fits(it.budgetName) }
        "bill" -> onSplit { fits(it.subscriptionName) }
        "tag" -> onSplit { split -> split.tags.any { fits(it) } }
        "external_id" -> onSplit { split -> split.externalId?.takeIf { it.isNotBlank() }?.let { fitsExactly(it) } }
        // internal_reference, external_url and sepa_ct: the app never writes any.
        else -> null
    }
}

/** Compares the balance right before the transaction, on the account [type] begins with. */
private fun DemoLedger.balanceCheck(type: String, value: String, balances: BalanceBefore): RuleCheck? {
    val limit = parseNumber(value) ?: return null
    val operator = type.substringAfterLast('_')
    fun fits(order: Int): Boolean = when (operator) {
        "gte" -> order >= 0
        "gt" -> order > 0
        "lte" -> order <= 0
        "lt" -> order < 0
        else -> order == 0
    }
    val ofSource = type.startsWith("source_")
    val byId by lazy(LazyThreadSafetyMode.NONE) { accounts.associateBy { it.id } }
    return { ref ->
        val account = (if (ofSource) ref.split.sourceId else ref.split.destinationId)?.let { byId[it] }
        account?.let { fits(balances.of(it, ref).compareTo(limit)) }
    }
}

/** [type] ends with _on, _before or _after; [dayOf] null: not known. */
private inline fun dateCheck(type: String, value: String, today: LocalDate, crossinline dayOf: (DemoSplitRef) -> LocalDate?): RuleCheck? {
    val wanted = RuleDate.parse(value, today) ?: return null
    val comparison = when {
        type.endsWith("_before") -> RuleDate.Comparison.BEFORE
        type.endsWith("_after") -> RuleDate.Comparison.AFTER
        else -> RuleDate.Comparison.ON
    }
    return { ref -> dayOf(ref)?.let { wanted.matches(comparison, it) } }
}

/**
 * The name (or title) and the notes of attachments. The server looks for an attachment that fits, negated for one that
 * does not; so without any attachment (or without notes) neither matches.
 */
private fun DemoLedger.attachmentCondition(trigger: RuleTrigger): RuleCondition {
    val type = if (trigger.type == "attachment_notes_are") "attachment_notes_is" else trigger.type
    val operator = DemoRuleCatalog.textSuffixes.firstOrNull { type.endsWith(it) } ?: return { false }
    fun fits(attachment: Attachment): Boolean? = when (type.removeSuffix(operator)) {
        "attachment_name" -> listOf(attachment.filename, attachment.title).any { evaluateExact(operator, it, trigger.value) }
        "attachment_notes" -> attachment.notes?.takeIf { it.isNotEmpty() }?.let { evaluateExact(operator, it, trigger.value) }
        else -> null
    }
    val byJournal by lazy(LazyThreadSafetyMode.NONE) { attachments.map { it.attachment }.groupBy { it.journalId } }
    return { ref -> ref.split.hasAttachments && byJournal[ref.split.journalId].orEmpty().any { fits(it) == !trigger.prohibited } }
}

private const val CASH_TYPE = "Cash account"

private fun evaluateText(operator: String, actual: String?, value: String): Boolean {
    if (actual == null) return false
    return when (operator) {
        "_is" -> actual.equals(value, ignoreCase = true)
        "_contains" -> actual.contains(value, ignoreCase = true)
        "_starts" -> actual.startsWith(value, ignoreCase = true)
        "_ends" -> actual.endsWith(value, ignoreCase = true)
        else -> false
    }
}

/** Like [evaluateText], but "_is" compares exactly: descriptions, external ids and attachments, where the server does. */
private fun evaluateExact(operator: String, actual: String?, value: String): Boolean =
    if (operator == "_is") actual == value else evaluateText(operator, actual, value)

/** Null also for sizes no money has: written out, 1E+999999999 would need all the memory there is. */
private fun parseNumber(value: String): BigDecimal? =
    value.trim().replace(',', '.').toBigDecimalOrNull()?.takeIf { it.precision().toLong() - it.scale() in -20..20 }

/** The size of an amount a rule names; the sign does not matter to the server. */
internal fun parseRuleAmount(value: String): BigDecimal? = parseNumber(value)?.abs()

private fun DemoLedger.dayOf(time: Instant?): LocalDate? = time?.atZone(clock.zone)?.toLocalDate()

private fun idList(value: String): Set<String> = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

/** The currency a rule names by its code, its name or both: "Euro (EUR)". */
private fun DemoLedger.currencyNamed(value: String): Currency? {
    val clean = value.trim()
    val code = if ('(' in clean && ')' in clean) clean.substringAfterLast(' ').trim('(', ')') else clean
    return currencies.foreignByCode(code) ?: currencies.all.firstOrNull { it.name.equals(clean, ignoreCase = true) }
}

// ---- Balances

/** What [split] does to the balance of [account], in the account's currency. */
internal fun DemoLedger.changeOn(account: DemoAccount, split: TransactionSplit): BigDecimal {
    var change = BigDecimal.ZERO
    if (split.sourceId == account.id) change -= amountIn(split, account.currency)
    if (split.destinationId == account.id) change += amountIn(split, account.currency)
    return change
}

/** From [DemoLedger.index]: for many splits. Those of the same moment, all the dated ones of a day, do not count. */
internal fun DemoLedger.indexedBalances() = BalanceBefore { account, ref ->
    val day = LocalDate.ofEpochDay(ref.day)
    var balance = balanceOf(account, day.minusDays(1))
    for (other in index.splitsIn(day, day)) {
        if (other.second >= ref.second) break // sorted by time
        balance += changeOn(account, other.split)
    }
    balance
}

/** The sum of what the splits [counts] accepts do to [account]. One pass over everything: for one transaction. */
internal inline fun DemoLedger.changesOn(
    account: DemoAccount,
    without: Set<String> = emptySet(),
    counts: (TransactionSplit) -> Boolean,
): BigDecimal {
    var sum = BigDecimal.ZERO
    for (group in groups) {
        for (split in group.splits) {
            if ((split.sourceId == account.id || split.destinationId == account.id) && group.id !in without && counts(split)) {
                sum += changeOn(account, split)
            }
        }
    }
    return sum
}

/** [indexedBalances] without the index, for the one transaction being saved. */
internal fun DemoLedger.scannedBalances() = BalanceBefore { account, ref ->
    val day = LocalDate.ofEpochDay(ref.day)
    val earlier = changesOn(account) { split ->
        val other = split.date.toLocalDate()
        other.isBefore(day) || (other == day && split.date.toEpochSecond() < ref.second)
    }
    (balanceBeforeHistory(account, day.minusDays(1)) + earlier).money()
}

/** The virtual balance and the amount a seeded account begins with ([DemoAccount.openingBalance]) at the end of [day]. */
internal fun balanceBeforeHistory(account: DemoAccount, day: LocalDate): BigDecimal {
    val opening = account.openingBalance.takeIf { account.openingBalanceDate?.isAfter(day) != true } ?: BigDecimal.ZERO
    return opening + (account.virtualBalance ?: BigDecimal.ZERO)
}
