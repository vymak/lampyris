package cz.vymak.lampyris.watch

import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.wear.WatchSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/*
 * What the watch app, its tile and its complication show for the snapshot the phone sent. Pure: no Android types.
 */

/** Figures older than this are marked as such (and the watch asks the phone again). */
const val STALE_MILLIS: Long = 60L * 60 * 1000

sealed interface WatchView {
    /** No snapshot yet, the phone turned the sync off, or the figures are of another month. */
    data object Waiting : WatchView

    /** The phone app has no server and is not in the demo. */
    data object NotConnected : WatchView

    /**
     * This month's figures. [headline] is "Zbývá utratit" with budget limits, else "Utraceno tento měsíc" (as the
     * widget). With [hidden] every amount is null (the phone did not send any).
     */
    data class Ready(
        val headline: Headline,
        val main: Money?,
        val spent: Money?,
        val earned: Money?,
        val hidden: Boolean,
        val demo: Boolean,
        val stale: Boolean,
        val updatedAt: LocalDateTime,
        val transactions: List<TransactionRow>,
        val accounts: List<AccountRow>,
        val budgets: List<BudgetRow>,
        /** Spent against all budget limits, 0–[cz.vymak.lampyris.wear.WearProtocol.MAX_RATIO]; null without limits. */
        val budgetRatio: Double?,
        /** Share of the month gone by the end of today (0–1): where an evenly spent budget would be now. */
        val monthProgress: Double = 0.0,
        val piggyBanks: List<PiggyBankRow> = emptyList(),
        val payments: List<PaymentRow> = emptyList(),
        /** Spent today; null while hidden, when sent on another day or by an older phone app. */
        val spentToday: Money? = null,
    ) : WatchView

    enum class Headline { LEFT_TO_SPEND, SPENT_THIS_MONTH }
}

data class TransactionRow(
    val id: String,
    val date: LocalDate?,
    val description: String,
    val kind: Kind,
    val amount: Money?,
) {
    enum class Kind { EXPENSE, INCOME, TRANSFER, OTHER }
}

/** An active asset account and its current balance (null while amounts are hidden), in the phone's order. */
data class AccountRow(val name: String, val balance: Money?)

/** Budget bar colours as in the app: under 80 % fine, 80–100 % warning, over 100 % overspent. */
enum class BudgetLevel { OK, WARNING, OVER }

/** A budget with a limit; the amounts are null while hidden. [left] is negative when overspent. */
data class BudgetRow(val name: String, val ratio: Double, val spent: Money?, val limit: Money?, val left: Money?) {
    val level: BudgetLevel
        get() = when {
            ratio > 1.0 -> BudgetLevel.OVER
            ratio >= 0.8 -> BudgetLevel.WARNING
            else -> BudgetLevel.OK
        }
}

/** An active piggy bank: [ratio] saved / target (0–1), null without a target; the amounts are null while hidden. */
data class PiggyBankRow(
    val name: String,
    val ratio: Double?,
    val saved: Money?,
    val target: Money?,
    val targetDate: LocalDate?,
) {
    val reached: Boolean get() = ratio != null && ratio >= 1.0
}

/** An unpaid subscription payment expected on [date]; [amount] null while hidden. */
data class PaymentRow(val name: String, val date: LocalDate, val amount: Money?)

/** The view of [snapshot] at [now] (epoch millis) in [zone]. */
fun watchView(snapshot: WatchSnapshot?, now: Long, zone: ZoneId = ZoneId.systemDefault()): WatchView {
    if (snapshot == null) return WatchView.Waiting
    if (snapshot.state == WatchSnapshot.State.NOT_CONNECTED) return WatchView.NotConnected
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // Last month's figures on the first day of a month would look like this month's: wait for new ones.
    if (snapshot.month != YearMonth.from(today).toString()) return WatchView.Waiting
    val left = snapshot.leftToSpend?.toMoney()
    val spent = snapshot.spent?.toMoney()
    return WatchView.Ready(
        headline = if (left != null || snapshot.hasBudgetLimits) {
            WatchView.Headline.LEFT_TO_SPEND
        } else {
            WatchView.Headline.SPENT_THIS_MONTH
        },
        main = left ?: spent,
        spent = spent,
        earned = snapshot.earned?.toMoney(),
        hidden = snapshot.hidden,
        demo = snapshot.demo,
        stale = now - snapshot.updatedAt > STALE_MILLIS,
        updatedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(snapshot.updatedAt), zone),
        transactions = snapshot.recent.map { t ->
            TransactionRow(
                id = t.id,
                date = runCatching { LocalDate.parse(t.date) }.getOrNull(),
                description = t.description,
                kind = when (t.type) {
                    "withdrawal" -> TransactionRow.Kind.EXPENSE
                    "deposit" -> TransactionRow.Kind.INCOME
                    "transfer" -> TransactionRow.Kind.TRANSFER
                    else -> TransactionRow.Kind.OTHER
                },
                amount = t.amount?.toMoney(),
            )
        },
        accounts = snapshot.accounts.map { AccountRow(it.name, it.balance?.toMoney()) },
        budgets = snapshot.budgets.map { b ->
            val used = b.spent?.toMoney()
            val limit = b.limit?.toMoney()
            val rest = if (used != null && limit != null) limit.copy(amount = limit.amount - used.amount) else null
            BudgetRow(b.name, b.ratio, used, limit, left = b.left?.toMoney() ?: rest)
        },
        budgetRatio = snapshot.budgetRatio,
        monthProgress = monthProgress(today),
        piggyBanks = snapshot.piggyBanks.map { p ->
            PiggyBankRow(
                name = p.name,
                ratio = p.ratio,
                saved = p.saved?.toMoney(),
                target = p.target?.toMoney(),
                targetDate = p.targetDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            )
        },
        payments = snapshot.payments.mapNotNull { p ->
            val date = runCatching { LocalDate.parse(p.date) }.getOrNull() ?: return@mapNotNull null
            PaymentRow(p.name, date, p.amount?.toMoney())
        },
        // Today's spending sent yesterday is not today's.
        spentToday = snapshot.spentToday?.toMoney()
            ?.takeIf { Instant.ofEpochMilli(snapshot.updatedAt).atZone(zone).toLocalDate() == today },
    )
}

/** Share of [today]'s month gone by the end of [today]: 1/31 on the first of December, 1.0 on its last day. */
fun monthProgress(today: LocalDate): Double = today.dayOfMonth.toDouble() / today.lengthOfMonth()

/** The view needs fresh figures from the phone: none yet, of another month, or older than [STALE_MILLIS]. */
fun WatchView.needsRefresh(): Boolean = when (this) {
    WatchView.Waiting -> true
    WatchView.NotConnected -> false
    is WatchView.Ready -> stale
}

/**
 * The budget or account a complication shows: the one named [name] (chosen when the complication was added), the
 * first one without a choice, or null when the chosen one is no longer sent (rather than another one's figures).
 */
fun <T> chosenByName(items: List<T>, name: String?, nameOf: (T) -> String): T? =
    if (name == null) items.firstOrNull() else items.firstOrNull { nameOf(it) == name }
