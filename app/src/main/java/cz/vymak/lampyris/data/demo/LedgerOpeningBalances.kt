package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Opening balances as on a Firefly III server: a transaction of the type OPENING_BALANCE between the account and a
 * hidden account of the type INITIAL_BALANCE, dated the day it applies from. It is the ONLY place where a dated opening
 * balance is kept: the account's list explains its balance, a reconciliation can tick it, and whatever deletes the
 * transaction (the account editor, its detail, a bulk delete, a rule) takes the opening balance off for good.
 *
 * Only the seeded accounts of the demo have an amount in [DemoAccount.openingBalance] instead. It applies before all
 * history and has no transaction. (Data of the first offline version has it there too, with a date, until [migrate].)
 */

/** An opening balance: [amount] signed from the account's view, [date] the first day that has it. */
internal class OpeningBalance(val amount: BigDecimal, val date: LocalDate)

/**
 * The transaction that holds the opening balance of the own account [accountId], or null. Not from [DemoLedger.index],
 * which every step of an account's edit would build anew.
 */
internal fun DemoLedger.openingBalanceGroup(accountId: String): TransactionGroup? = groups.firstOrNull {
    it.type == TransactionType.OPENING_BALANCE && (it.first.sourceId == accountId || it.first.destinationId == accountId)
}

/** The opening balance of [account] for its editor; a seeded one is reported at the day before the history. */
internal fun DemoLedger.openingBalanceOf(account: DemoAccount): OpeningBalance? {
    val split = openingBalanceGroup(account.id)?.first
    return when {
        split != null -> OpeningBalance(
            amount = if (split.destinationId == account.id) split.amount else split.amount.negate(),
            date = split.date.toLocalDate(),
        )
        account.openingBalance.signum() != 0 ->
            OpeningBalance(account.openingBalance, account.openingBalanceDate ?: seededOpeningDate())
        else -> null
    }
}

/**
 * Sets the opening balance of the stored own [account] to [amount] (signed) from [date] on; zero or no date removes it. An
 * existing transaction keeps its ids, its reconciled mark, its texts, tags and category; nothing is written when it
 * fits already.
 */
internal fun DemoLedger.setOpeningBalance(account: DemoAccount, amount: BigDecimal, date: LocalDate?) {
    val stored = openingBalanceGroup(account.id)
    if (date == null || amount.signum() == 0) {
        if (stored != null) removeGroups(setOf(stored.id))
        return
    }
    if (stored == null) {
        val group = addOpeningBalance(account, amount, date)
        stamp(null, group)
        return
    }
    val split = stored.first
    val changed = split.copy(
        date = if (split.date.toLocalDate() == date) split.date else startOf(date),
        amount = amount.abs().money(),
        currency = account.currency,
    )
    val incoming = split.destinationId == account.id
    val updated = if (incoming == amount.signum() > 0) changed else changed.withSwappedAccounts()
    if (updated == split) return
    counterpartIdOf(split, account.id)?.let { id -> replaceAccount(id) { it.copy(currency = account.currency) } }
    replaceGroup(stored.copy(splits = listOf(updated)))
}

/** After a rename of an own account from [before] to [after]: the hidden account and the description nobody has changed follow the name. */
internal fun DemoLedger.renameOpeningBalance(before: DemoAccount, after: DemoAccount) {
    val split = openingBalanceGroup(after.id)?.first ?: return
    val counterpartId = counterpartIdOf(split, after.id) ?: return
    val name = openingBalanceName(after)
    replaceAccount(counterpartId) { it.copy(name = name) }
    rewriteSplits {
        if (it.journalId != split.journalId) return@rewriteSplits it
        it.copy(
            description = if (it.description == openingBalanceName(before)) name else it.description,
            sourceName = if (it.sourceId == counterpartId) name else it.sourceName,
            destinationName = if (it.destinationId == counterpartId) name else it.destinationName,
        )
    }
}

/** Creates the transaction and its hidden account. The caller says when it was entered ([DemoLedger.stamp]). */
private fun DemoLedger.addOpeningBalance(account: DemoAccount, amount: BigDecimal, date: LocalDate): TransactionGroup {
    val name = openingBalanceName(account)
    val counterpart = addAccount(name, AccountType.INITIAL_BALANCE, account.currency, includeInNetWorth = false)
    val (source, destination) = if (amount.signum() > 0) counterpart to account else account to counterpart
    val split = TransactionSplit(
        journalId = nextId(DemoLedger.KIND_JOURNAL),
        type = TransactionType.OPENING_BALANCE,
        date = startOf(date),
        amount = amount.abs().money(),
        currency = account.currency,
        foreignAmount = null,
        foreignCurrency = null,
        description = name,
        sourceId = source.id,
        sourceName = source.name,
        sourceType = source.displayType(),
        destinationId = destination.id,
        destinationName = destination.name,
        destinationType = destination.displayType(),
        categoryId = null,
        categoryName = null,
        budgetId = null,
        budgetName = null,
        subscriptionId = null,
        subscriptionName = null,
        tags = emptyList(),
        notes = null,
        reconciled = false,
        hasAttachments = false,
        order = 0,
    )
    val group = TransactionGroup(id = nextId(DemoLedger.KIND_GROUP), title = null, splits = listOf(split))
    groups += group
    invalidate()
    return group
}

/**
 * For [migrate]: turns the dated opening balances the first offline version kept in the accounts into transactions. The
 * balances stay the same. When they were entered is not known, so they get no [DemoLedger.groupTimes].
 */
internal fun DemoLedger.migrateOpeningBalances(): Boolean {
    val dated = accounts.filter { it.openingBalanceDate != null }
    if (dated.isEmpty()) return false
    for (account in dated) {
        val cleared = account.copy(openingBalance = ZERO_MONEY, openingBalanceDate = null)
        replaceAccount(account.id) { cleared }
        if (account.openingBalance.signum() != 0) {
            addOpeningBalance(cleared, account.openingBalance, checkNotNull(account.openingBalanceDate))
        }
    }
    return true
}

/** At most as long as a description may be, so that it can be edited. */
private fun openingBalanceName(account: DemoAccount): String =
    AppTexts.string(R.string.demo_opening_balance_name, account.name).take(1000)

private fun DemoLedger.startOf(date: LocalDate): OffsetDateTime = date.atStartOfDay(clock.zone).toOffsetDateTime()

private fun counterpartIdOf(split: TransactionSplit, accountId: String): String? =
    if (split.sourceId == accountId) split.destinationId else split.sourceId

private fun TransactionSplit.withSwappedAccounts(): TransactionSplit = copy(
    sourceId = destinationId, sourceName = destinationName, sourceType = destinationType,
    destinationId = sourceId, destinationName = sourceName, destinationType = sourceType,
)
