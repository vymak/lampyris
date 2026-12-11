package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.subscriptions.buildSubscriptionItem
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/*
 * What the background check notifies about (pure logic, unit-tested). Each alert has a stable key: a key that was
 * already shown (SourceNotificationState.fired) is not shown again by the periodic check.
 */

/** How far back the subscriptions are read: a payment made up to this many days early still settles its due date. */
internal const val SUBSCRIPTION_LOOKBACK_DAYS: Long = 14

/** Shown notifications are forgotten after this many days (a due date or budget period is long over by then). */
internal const val FIRED_RETENTION_DAYS: Long = 90

/** No periodic notification is shown from 21:00 to 8:00; what is due then comes with the first check after 8:00. */
internal val QUIET_FROM: LocalTime = LocalTime.of(21, 0)
internal val QUIET_UNTIL: LocalTime = LocalTime.of(8, 0)

internal fun isQuietHour(time: LocalTime): Boolean = !time.isBefore(QUIET_FROM) || time.isBefore(QUIET_UNTIL)

// ---- Upcoming subscription payments ----

/** A payment of [subscription] expected on [dueDate] and not paid (matched in Firefly III) yet. */
internal data class DueSubscription(val subscription: Subscription, val dueDate: LocalDate) {
    val key: String get() = "sub:${subscription.id}:$dueDate"
}

/** The period to read subscriptions for: from [SUBSCRIPTION_LOOKBACK_DAYS] back to [leadDays] ahead. */
internal fun subscriptionCheckPeriod(today: LocalDate, leadDays: Int): Period =
    Period(today.minusDays(SUBSCRIPTION_LOOKBACK_DAYS), today.plusDays(leadDays.coerceAtLeast(0).toLong()))

/**
 * Unpaid payments due from [today] to [leadDays] days ahead, earliest first. Uses the same rules as the Subscriptions
 * screen ([buildSubscriptionItem]): a payment a few days early settles its own due date; overdue ones are not
 * "upcoming" (Firefly III itself can warn about those).
 */
internal fun dueSubscriptions(subscriptions: List<Subscription>, today: LocalDate, leadDays: Int): List<DueSubscription> {
    val period = subscriptionCheckPeriod(today, leadDays)
    return subscriptions
        .filter { it.active }
        .flatMap { subscription ->
            buildSubscriptionItem(subscription, period, today).unpaidDates
                .filter { !it.isBefore(today) && !it.isAfter(period.end) }
                .map { DueSubscription(subscription, it) }
        }
        .sortedWith(compareBy<DueSubscription> { it.dueDate }.thenBy { it.subscription.name })
}

// ---- Budgets ----

enum class BudgetLevel(val suffix: String) {
    /** Spent at least 80 % of the limit (BUDGET_WARNING_FRACTION, the amber bar). */
    WARNING("80"),

    /** Spent more than the limit (the coral bar). */
    EXCEEDED("100"),
}

/** [budget]'s [limit] for the period around today reached [level]; [spent] is in the limit's currency. */
internal data class BudgetAlert(val budget: Budget, val limit: BudgetLimit, val level: BudgetLevel, val spent: BigDecimal) {
    val key: String get() = budgetKey(limit.id, level)

    /** spent / amount, for the percentage in the text. */
    val ratio: Double get() = spent.toDouble() / limit.amount.toDouble()
}

internal fun budgetKey(limitId: String, level: BudgetLevel): String = "budget:$limitId:${level.suffix}"

private val WARNING_NUMERATOR = BigDecimal(8)
private val WARNING_DENOMINATOR = BigDecimal(10)

/**
 * The highest level each active budget limit covering [today] reached, using the limit's own period and currency
 * (Firefly III reports what was spent against it). Limits without a positive amount or a reported spent are skipped.
 */
internal fun budgetAlerts(budgets: List<Budget>, today: LocalDate): List<BudgetAlert> =
    budgets.filter { it.active }.flatMap { budget ->
        budget.limits
            .filter { !today.isBefore(it.start) && !today.isAfter(it.end) && it.amount.signum() > 0 }
            .mapNotNull { limit ->
                val spent = limit.spent ?: return@mapNotNull null
                val level = when {
                    spent > limit.amount -> BudgetLevel.EXCEEDED
                    spent.multiply(WARNING_DENOMINATOR) >= limit.amount.multiply(WARNING_NUMERATOR) -> BudgetLevel.WARNING
                    else -> return@mapNotNull null
                }
                BudgetAlert(budget, limit, level, spent)
            }
    }

// ---- Low balance ----

/** [account] is below the [threshold] the user set (both in the account's currency). */
internal data class LowBalance(val account: Account, val threshold: BigDecimal) {
    val key: String get() = lowBalanceKey(account.id)
}

internal fun lowBalanceKey(accountId: String): String = "$LOW_BALANCE_PREFIX$accountId"

private const val LOW_BALANCE_PREFIX = "low:"

/** Active accounts with a threshold whose balance is below it. */
internal fun lowBalances(accounts: List<Account>, thresholds: Map<String, BigDecimal>): List<LowBalance> =
    accounts.filter { it.active }.mapNotNull { account ->
        val threshold = thresholds[account.id] ?: return@mapNotNull null
        if (account.balance < threshold) LowBalance(account, threshold) else null
    }

// ---- Shown notifications ----

/**
 * The shown keys after a check on [today]: [shown] added (an exceeded budget also counts its 80 % warning as
 * shown), keys older than [FIRED_RETENTION_DAYS] dropped. Low balance keys stay only while the account is still below
 * its threshold ([stillLow]), so it notifies again after the balance went up and fell once more; null = the balances
 * were not checked this time, keep them.
 */
internal fun updatedFired(
    fired: Map<String, LocalDate>,
    today: LocalDate,
    shown: Collection<String>,
    stillLow: Set<String>?,
): Map<String, LocalDate> {
    val added = shown.flatMap { key ->
        if (key.startsWith("budget:") && key.endsWith(":${BudgetLevel.EXCEEDED.suffix}")) {
            listOf(key, key.removeSuffix(BudgetLevel.EXCEEDED.suffix) + BudgetLevel.WARNING.suffix)
        } else {
            listOf(key)
        }
    }
    val oldest = today.minusDays(FIRED_RETENTION_DAYS)
    return (fired + added.associateWith { today })
        .filter { (key, date) ->
            if (key.startsWith(LOW_BALANCE_PREFIX)) stillLow == null || key in stillLow else !date.isBefore(oldest)
        }
}
