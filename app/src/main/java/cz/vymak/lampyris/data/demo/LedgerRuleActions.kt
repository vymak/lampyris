package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/*
 * The actions of the rules, like the action classes of Firefly III v6.7.15 (docs/API_MANAGEMENT_NOTES.md, section 4). An
 * action that cannot be done does nothing. That is also so where the server would book an amount in a wrong currency:
 * an own account gets only an amount in its own currency, and offline there are no exchange rates to make one.
 */

internal sealed interface ActionResult {
    data object Unchanged : ActionResult

    /**
     * Done, which also lets "stop processing" of the action take effect. [split] is the same as before when it had the
     * value already, for the actions where the server counts that as done, or when something else changed (a piggy bank).
     */
    data class Changed(val split: TransactionSplit) : ActionResult
    data object Deleted : ActionResult
}

internal val ORDINARY = setOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

private val LINE_BREAKS = Regex("[\\r\\n\\t]")

/**
 * What [action] makes of [split], which is stored as it is given. [balanceToday] is the balance of an account at the end
 * of [today] with its virtual balance; the ledger's index would be built anew for every transaction.
 */
internal fun DemoLedger.perform(
    action: RuleAction,
    split: TransactionSplit,
    isSplitGroup: Boolean,
    today: LocalDate,
    balanceToday: (DemoAccount) -> BigDecimal,
): ActionResult {
    val value = action.value.trim()
    return when (action.type) {
        "set_category" -> if (value.isEmpty()) {
            ActionResult.Unchanged
        } else {
            val category = categoryNamed(value)
            changedIf(split, split.copy(categoryId = category.id, categoryName = category.name))
        }
        "clear_category" -> changedIf(split, split.copy(categoryId = null, categoryName = null))
        "set_budget" -> {
            val budget = budgets.firstOrNull { it.name.equals(value, ignoreCase = true) }
            if (budget == null || split.type != TransactionType.WITHDRAWAL) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(budgetId = budget.id, budgetName = budget.name))
            }
        }
        "clear_budget" -> changedIf(split, split.copy(budgetId = null, budgetName = null))
        "add_tag" -> when {
            value.isEmpty() || split.tags.any { it.equals(value, ignoreCase = true) } -> ActionResult.Unchanged
            split.type !in ORDINARY && split.type != TransactionType.RECONCILIATION -> ActionResult.Unchanged
            else -> ActionResult.Changed(split.copy(tags = split.tags + tagNamed(value).name))
        }
        "remove_tag" -> changedIf(split, split.copy(tags = split.tags.filterNot { it.equals(value, ignoreCase = true) }))
        "remove_all_tags" -> changedIf(split, split.copy(tags = emptyList()))
        "set_description" -> value.replace(LINE_BREAKS, "").let { text ->
            if (text.isEmpty()) ActionResult.Unchanged else ActionResult.Changed(split.copy(description = text))
        }
        "set_notes" -> ActionResult.Changed(split.copy(notes = value.ifEmpty { null }))
        "clear_notes" -> changedIf(split, split.copy(notes = null))
        "link_to_bill" -> {
            val subscription = subscriptions.firstOrNull { it.name.equals(value, ignoreCase = true) }
            if (subscription == null || split.type != TransactionType.WITHDRAWAL) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(subscriptionId = subscription.id, subscriptionName = subscription.name))
            }
        }
        "set_source_account" -> setSource(split, value)
        "set_destination_account" -> setDestination(split, value)
        "set_source_to_cash" -> if (split.type == TransactionType.DEPOSIT) {
            rebooked(split, split.type, cashAccount(), destinationOf(split))
        } else {
            ActionResult.Unchanged
        }
        "set_destination_to_cash" -> if (split.type == TransactionType.WITHDRAWAL) {
            rebooked(split, split.type, sourceOf(split), cashAccount())
        } else {
            ActionResult.Unchanged
        }
        "switch_accounts" -> if (split.type == TransactionType.TRANSFER && !isSplitGroup) {
            rebooked(split, split.type, source = destinationOf(split), destination = sourceOf(split))
        } else {
            ActionResult.Unchanged
        }
        "convert_withdrawal" -> if (isSplitGroup) ActionResult.Unchanged else convertToWithdrawal(split, value)
        "convert_deposit" -> if (isSplitGroup) ActionResult.Unchanged else convertToDeposit(split, value)
        "convert_transfer" -> if (isSplitGroup) ActionResult.Unchanged else convertToTransfer(split, value)
        "set_amount" -> {
            val amount = parseRuleAmount(value)?.money()
            // Like Firefly III since v6.7.22 (issue 13485): a reconciled split keeps its amount.
            if (amount == null || amount.signum() == 0 || isSplitGroup || split.reconciled || isBetweenCurrencies(split)) {
                ActionResult.Unchanged
            } else {
                ActionResult.Changed(split.copy(amount = amount))
            }
        }
        "set_transaction_date" -> {
            // Without a time, like a transaction that has only a day.
            val date = dayNamed(value, today)?.atStartOfDay(clock.zone)?.toOffsetDateTime()
            if (date == null) ActionResult.Unchanged else ActionResult.Changed(split.copy(date = date))
        }
        "update_piggy" -> updatePiggyBank(split, value, balanceToday)
        "delete_transaction" -> ActionResult.Deleted
        else -> ActionResult.Unchanged
    }
}

private fun changedIf(original: TransactionSplit, updated: TransactionSplit): ActionResult =
    if (updated == original) ActionResult.Unchanged else ActionResult.Changed(updated)

/** A day the server's `Carbon::parse` reads and a rule may well have; the app's editor writes only ISO dates. */
private fun dayNamed(value: String, today: LocalDate): LocalDate? = when (value.lowercase()) {
    "today" -> today
    "yesterday" -> today.minusDays(1)
    "tomorrow" -> today.plusDays(1)
    else -> runCatching { LocalDate.parse(value) }.getOrNull()
}

// ---- Accounts

private fun DemoLedger.sourceOf(split: TransactionSplit): DemoAccount? = split.sourceId?.let { findAccount(it) }

private fun DemoLedger.destinationOf(split: TransactionSplit): DemoAccount? = split.destinationId?.let { findAccount(it) }

/** Both sides are own accounts in different currencies: its two amounts belong together. */
private fun DemoLedger.isBetweenCurrencies(split: TransactionSplit): Boolean {
    val source = sourceOf(split)
    val destination = destinationOf(split)
    return source != null && destination != null && source.type in DemoLedger.OWN_ACCOUNTS &&
        destination.type in DemoLedger.OWN_ACCOUNTS && source.currency.code != destination.currency.code
}

/**
 * Whether [split] can stand as it is: its accounts differ and go together, its amount is in the currency of the own
 * account it is booked on, and another own account on the other side finds its currency in it too.
 */
internal fun DemoLedger.isSound(split: TransactionSplit): Boolean {
    val source = sourceOf(split) ?: return false
    val destination = destinationOf(split) ?: return false
    if (source.id == destination.id || !allowedPair(split.type, source.type, destination.type)) return false
    val (own, other) = if (split.type == TransactionType.DEPOSIT) destination to source else source to destination
    val otherFinds = other.type !in DemoLedger.OWN_ACCOUNTS || other.currency.code == split.currency.code ||
        (split.foreignAmount != null && other.currency.code == split.foreignCurrency?.code)
    // Where there are exchange rates (the demo), an account may have changed its currency after its payments.
    return (own.currency.code == split.currency.code || currencies.converts) && otherFinds
}

/**
 * [split] as a transaction of [type] from [source] to [destination]. When another own account becomes the one it is booked
 * on, the amount in that account's currency becomes the main one and the other the foreign one. Unchanged when an account
 * is missing or the result would not be sound.
 */
private fun DemoLedger.rebooked(
    split: TransactionSplit,
    type: TransactionType,
    source: DemoAccount?,
    destination: DemoAccount?,
): ActionResult {
    if (source == null || destination == null) return ActionResult.Unchanged
    val currency = (if (type == TransactionType.DEPOSIT) destination else source).currency
    val foreign = split.foreignAmount
    val booked = if (currency.code != split.currency.code && foreign != null && currency.code == split.foreignCurrency?.code) {
        split.copy(amount = foreign, currency = currency, foreignAmount = split.amount, foreignCurrency = split.currency)
    } else {
        split
    }
    val isWithdrawal = type == TransactionType.WITHDRAWAL
    val updated = booked.copy(
        type = type,
        sourceId = source.id, sourceName = source.name, sourceType = source.displayType(),
        destinationId = destination.id, destinationName = destination.name, destinationType = destination.displayType(),
        // Only a withdrawal has a budget and a subscription.
        budgetId = split.budgetId.takeIf { isWithdrawal }, budgetName = split.budgetName.takeIf { isWithdrawal },
        subscriptionId = split.subscriptionId.takeIf { isWithdrawal },
        subscriptionName = split.subscriptionName.takeIf { isWithdrawal },
    )
    return if (isSound(updated)) ActionResult.Changed(updated) else ActionResult.Unchanged
}

/**
 * The account a rule names for one side ([asSource]) of a transaction of [type]: the oldest one of this name that goes
 * with [opposite], the account on the other side. A payee or a payer that does not exist yet is created. Null when there
 * is none.
 */
private fun DemoLedger.accountNamed(name: String, type: TransactionType, asSource: Boolean, opposite: DemoAccount): DemoAccount? {
    val named = accounts.filter { it.name.equals(name, ignoreCase = true) }
    named.filter { if (asSource) allowedPair(type, it.type, opposite.type) else allowedPair(type, opposite.type, it.type) }
        .minByOrNull { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        ?.let { return it }
    // One loan cannot pay off another, and a payee of the loan's name would only look as if it did.
    if (name.isEmpty() || named.any { it.type == AccountType.LIABILITY }) return null
    return when {
        type == TransactionType.WITHDRAWAL && !asSource -> counterparty(name, AccountType.EXPENSE)
        type == TransactionType.DEPOSIT && asSource -> counterparty(name, AccountType.REVENUE)
        else -> null
    }
}

/** Withdrawals and transfers need an existing own account in the same currency; a payer of a deposit may be a new one. */
private fun DemoLedger.setSource(split: TransactionSplit, name: String): ActionResult {
    val destination = destinationOf(split)
    if (name.isEmpty() || split.type !in ORDINARY || destination == null) return ActionResult.Unchanged
    val source = accountNamed(name, split.type, asSource = true, opposite = destination) ?: return ActionResult.Unchanged
    if (split.type != TransactionType.DEPOSIT && source.currency.code != split.currency.code) return ActionResult.Unchanged
    return rebooked(split, split.type, source, destination)
}

/** Deposits and transfers need an existing own account; a payee of a withdrawal may be a new one. */
private fun DemoLedger.setDestination(split: TransactionSplit, name: String): ActionResult {
    val source = sourceOf(split)
    if (name.isEmpty() || split.type !in ORDINARY || source == null) return ActionResult.Unchanged
    val destination = accountNamed(name, split.type, asSource = false, opposite = source) ?: return ActionResult.Unchanged
    if (split.type == TransactionType.DEPOSIT && destination.currency.code != split.currency.code) return ActionResult.Unchanged
    return rebooked(split, split.type, source, destination)
}

/** The payee is [name], when blank the account the money came from (a deposit) or went to (a transfer). */
private fun DemoLedger.convertToWithdrawal(split: TransactionSplit, name: String): ActionResult {
    val (own, other) = when (split.type) {
        TransactionType.DEPOSIT -> destinationOf(split) to split.sourceName
        TransactionType.TRANSFER -> sourceOf(split) to split.destinationName
        else -> return ActionResult.Unchanged
    }
    if (own == null) return ActionResult.Unchanged
    val payee = accountNamed(name.ifEmpty { other.orEmpty() }, TransactionType.WITHDRAWAL, asSource = false, opposite = own)
    return rebooked(split, TransactionType.WITHDRAWAL, own, payee)
}

/** The payer is [name], when blank the account the money went to (a withdrawal) or came from (a transfer). */
private fun DemoLedger.convertToDeposit(split: TransactionSplit, name: String): ActionResult {
    val (own, other) = when (split.type) {
        TransactionType.WITHDRAWAL -> sourceOf(split) to split.destinationName
        TransactionType.TRANSFER -> destinationOf(split) to split.sourceName
        else -> return ActionResult.Unchanged
    }
    if (own == null) return ActionResult.Unchanged
    val payer = accountNamed(name.ifEmpty { other.orEmpty() }, TransactionType.DEPOSIT, asSource = true, opposite = own)
    return rebooked(split, TransactionType.DEPOSIT, payer, own)
}

/** The other account must exist and be of the very same type as the own one: a loan for a loan, no debt. */
private fun DemoLedger.convertToTransfer(split: TransactionSplit, name: String): ActionResult {
    val own = when (split.type) {
        TransactionType.WITHDRAWAL -> sourceOf(split)
        TransactionType.DEPOSIT -> destinationOf(split)
        else -> null
    } ?: return ActionResult.Unchanged
    val other = accounts.filter { it.displayType() == own.displayType() && it.name.equals(name, ignoreCase = true) }
        .minByOrNull { it.id.toLongOrNull() ?: Long.MAX_VALUE }
    return if (split.type == TransactionType.WITHDRAWAL) {
        rebooked(split, TransactionType.TRANSFER, own, other)
    } else {
        rebooked(split, TransactionType.TRANSFER, other, own)
    }
}

// ---- Piggy banks

/**
 * Money that leaves the linked account is taken out of the piggy bank, as far as it is there; money that comes is put
 * in up to the target, and not at all when less than that is free on the account today. Every transaction counts once
 * ([DemoLedger.piggyEvents]), and the piggy bank keeps the money when it is deleted later, as on the server.
 */
private fun DemoLedger.updatePiggyBank(split: TransactionSplit, name: String, balanceToday: (DemoAccount) -> BigDecimal): ActionResult {
    val position = piggyBanks.indexOfFirst { it.name.equals(name, ignoreCase = true) }
    val piggyBank = piggyBanks.getOrNull(position) ?: return ActionResult.Unchanged
    val event = PiggyEvent(piggyBank.id, split.journalId)
    if (event in piggyEvents) return ActionResult.Unchanged
    val source = sourceOf(split)?.takeIf { it.id in piggyBank.savedByAccount }
    val destination = destinationOf(split)?.takeIf { it.id in piggyBank.savedByAccount }
    val account = if (source == null) destination else source.takeIf { destination == null }
    if (account == null) return ActionResult.Unchanged // linked to neither side, or to both

    val amount = amountIn(split, account.currency).money()
    val saved = piggyBank.savedByAccount.getValue(account.id)
    val change = if (source != null) {
        amount.min(saved).negate()
    } else {
        val target = piggyBank.targetAmount?.takeIf { it.signum() > 0 }
        val total = piggyBank.savedByAccount.values.fold(BigDecimal.ZERO) { sum, part -> sum + part }
        val fitting = if (target == null) amount else amount.min(target - total).max(BigDecimal.ZERO)
        if (fitting > balanceToday(account) - reservedOn(account)) BigDecimal.ZERO else fitting
    }
    if (change.signum() == 0) return ActionResult.Changed(split) // tried, that is enough for the server
    piggyBanks[position] = piggyBank.copy(
        savedByAccount = LinkedHashMap(piggyBank.savedByAccount).apply { put(account.id, (saved + change).money()) },
    )
    piggyEvents += event
    return ActionResult.Changed(split)
}
