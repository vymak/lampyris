package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.insights.sameAs
import cz.vymak.lampyris.ui.subscriptions.SubscriptionPrefill
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/*
 * "Hlídač plateb": what changed its price, what did not come and what repeats without being a subscription. Pure; the
 * rules are in docs/OUTLOOK_NOTES.md, section 2.4.
 */

@Immutable
data class PriceChangeItem(val key: String, val name: String, val currency: Currency, val change: PriceChange)

@Immutable
data class MissingItem(
    val key: String,
    val name: String,
    val amount: BigDecimal,
    val currency: Currency,
    val expected: LocalDate,
    /** The last payment that came: the same missing payment however the payments are grouped. */
    val lastJournalId: String = "",
)

@Immutable
data class MonitorData(
    /** Dearer ones first. */
    val changes: List<PriceChangeItem>,
    /** The latest first. */
    val missing: List<MissingItem>,
    /** Repeating payments that are no subscription, the most expensive first. */
    val found: List<PaymentSeries>,
    /** The series the user has hidden. */
    val hidden: List<PaymentSeries>,
    /** All regular payments in [currency], also hidden ones. */
    val perYear: BigDecimal,
    val currency: Currency,
    /** False when only a part of the history could be loaded. */
    val complete: Boolean = true,
    /** False when no regular payment is known at all, so there is nothing to watch yet. */
    val hasPayments: Boolean = true,
    /** Payments due from this day on could not be judged, because their account has no newer transaction. */
    val unjudgedFrom: LocalDate? = null,
) {
    val perMonth: BigDecimal get() = perYear.divide(BigDecimal(12), MathContext.DECIMAL64)

    /** Nothing was found, and nothing had to be left unjudged ([unjudgedFrom]). */
    val isQuiet: Boolean get() = changes.isEmpty() && missing.isEmpty() && found.isEmpty() && unjudgedFrom == null
    val dearer: List<PriceChangeItem> get() = changes.filter { it.change.difference.signum() > 0 }
    val cheaper: List<PriceChangeItem> get() = changes.filter { it.change.difference.signum() < 0 }
}

/** So many prices changed in one direction. */
@Immutable
data class PriceSum(
    val count: Int,
    /** What they make in a year, positive; a sum for each currency, the primary one first. */
    val perYear: List<Money>,
)

/**
 * The payment monitor without Lampyris Plus: how much and how many. It holds neither the names nor the prices of what
 * changed, so the free screen cannot show them by mistake. A missing payment is told whole: it may be a problem.
 */
@Immutable
data class FreeMonitor(
    val perYear: BigDecimal,
    val currency: Currency,
    val dearer: PriceSum,
    val cheaper: PriceSum,
    val missing: List<MissingItem>,
    /** How many repeating payments are no subscription. */
    val found: Int,
    val hidden: List<PaymentSeries>,
    val complete: Boolean,
    val hasPayments: Boolean,
    val unjudgedFrom: LocalDate?,
) {
    val perMonth: BigDecimal get() = perYear.divide(BigDecimal(12), MathContext.DECIMAL64)

    /** There is something behind the numbers that Plus would show. */
    val hasMore: Boolean get() = dearer.count + cheaper.count + found > 0
}

private fun List<PriceChangeItem>.sum(primary: Currency) = PriceSum(
    count = size,
    perYear = groupBy { it.currency.code.uppercase() }.values
        .map { items -> Money(items.fold(BigDecimal.ZERO) { sum, item -> sum + item.change.perYear.abs() }, items.first().currency) }
        .sortedWith(compareByDescending<Money> { it.currency.sameAs(primary) == true }.thenBy { it.currency.code }),
)

internal fun MonitorData.free() = FreeMonitor(
    perYear = perYear,
    currency = currency,
    dearer = dearer.sum(currency),
    cheaper = cheaper.sum(currency),
    missing = missing,
    found = found.size,
    hidden = hidden,
    complete = complete,
    hasPayments = hasPayments,
    unjudgedFrom = unjudgedFrom,
)

/** What the editor of a new subscription starts with; every 2 weeks is weekly, every second time. */
internal fun PaymentSeries.toPrefill(): SubscriptionPrefill = SubscriptionPrefill(
    name = party,
    amount = expected,
    currencyCode = currency.code,
    date = next,
    frequency = when (frequency) {
        SeriesFrequency.WEEKLY, SeriesFrequency.BIWEEKLY -> RepeatFrequency.WEEKLY
        SeriesFrequency.MONTHLY -> RepeatFrequency.MONTHLY
        SeriesFrequency.QUARTERLY -> RepeatFrequency.QUARTERLY
        SeriesFrequency.HALF_YEAR -> RepeatFrequency.HALF_YEAR
        SeriesFrequency.YEARLY -> RepeatFrequency.YEARLY
    },
    every = if (frequency == SeriesFrequency.BIWEEKLY) 2 else 1,
)

/** A payment is missing when it should have come this many days ago. */
internal const val MISSING_AFTER_DAYS = 4L

/** How far back a subscription's missing payment is still worth a mention. */
internal const val MISSING_WITHIN_DAYS = 35L

/** The account of a payment has to have a transaction so many days after the due date: a weekend moves a payment. */
private const val SETTLED_DAYS = 2L

/** Transactions of other accounts this many days after the due date say that the user goes on entering them. */
private const val ALIVE_DAYS = 7L

/** Until when transactions are known: a payment cannot be missing in days nobody has entered or imported yet. */
class KnownUntil(entries: List<HistoryEntry>) {
    private val byAccount = HashMap<String, LocalDate>()

    /** The day of the last transaction; null without any. */
    val last: LocalDate? = entries.maxOfOrNull { it.date }

    init {
        for (entry in entries) for (account in listOfNotNull(entry.sourceId, entry.destinationId)) {
            byAccount.merge(account, entry.date, ::maxOf)
        }
    }

    /** Whether a payment from [account] due on [day] would be known by now. */
    fun reaches(account: String?, day: LocalDate): Boolean =
        byAccount[account]?.isBefore(day.plusDays(SETTLED_DAYS)) == false || last?.isBefore(day.plusDays(ALIVE_DAYS)) == false
}

/** [usualDay]: when it should have come by its habit, which may be days after the due date. */
private class Overdue(val item: MissingItem, val account: String?, val usualDay: LocalDate)

internal fun paymentMonitor(
    regular: RegularPayments,
    subscriptions: List<Subscription>,
    hiddenKeys: Set<String>,
    primary: Currency,
    complete: Boolean = true,
): MonitorData {
    val asOf = regular.asOf
    val series = regular.found.filter { it.type == TransactionType.WITHDRAWAL }.sortedByDescending { it.yearlyCost }
    val (hidden, shown) = series.partition { one -> hiddenKeys.any { hides(it, one.key) } }
    val running = subscriptions.filter { it.isRunning(asOf) }

    val changes = running.mapNotNull { subscription ->
        val payments = regular.paymentsOf(subscription.id).priced
        subscription.priceChange(payments, asOf)?.takeUnless { it.moving }?.let {
            PriceChangeItem("subscription:${subscription.id}", subscription.name, it.foreignCurrency ?: payments.last().currency, it)
        }
    } + shown.mapNotNull { one -> one.priceChange?.takeUnless { it.moving }?.let { PriceChangeItem(one.key, one.party, it.foreignCurrency ?: one.currency, it) } }

    val latest = asOf.minusDays(MISSING_AFTER_DAYS)
    val unjudged = ArrayList<LocalDate>()
    val missing = (
        running.mapNotNull { subscription ->
            val known = regular.paymentsOf(subscription.id)
            val payments = known.all
            val last = payments.lastOrNull() ?: return@mapNotNull null
            // Some are always charged a week after the date the subscription says.
            val delay = known.usualDelay
            subscription.openDates(asOf.minusDays(MISSING_WITHIN_DAYS + delay), latest.minusDays(delay), payments.map { it.date })
                // A payment after it means that the missed one is history.
                ?.lastOrNull { it.isAfter(last.date) }
                ?.let { due ->
                    val item = MissingItem("subscription:${subscription.id}", subscription.name, last.amount, last.currency, due, last.journalId)
                    Overdue(item, last.sourceId, due.plusDays(delay))
                }
        } + shown.filter { !it.next.isAfter(latest) }
            .map { Overdue(MissingItem(it.key, it.party, it.expected, it.currency, it.next, it.last.journalId), it.last.sourceId, it.next) }
        ).filter { one ->
        regular.knownUntil.reaches(one.account, one.usualDay).also { if (!it) unjudged += one.item.expected }
    }.map { it.item }

    return MonitorData(
        changes = changes.sortedWith(
            compareByDescending<PriceChangeItem> { it.change.difference.signum() }.thenByDescending { it.change.perYear.abs() },
        ),
        missing = missing.sortedByDescending { it.expected },
        found = shown,
        hidden = hidden,
        perYear = regular.payments
            .filter { it.type == TransactionType.WITHDRAWAL && it.currency.sameAs(primary) }
            .fold(BigDecimal.ZERO) { sum, payment -> sum + payment.yearlyCost },
        currency = primary,
        complete = complete,
        hasPayments = regular.payments.any { it.type == TransactionType.WITHDRAWAL },
        unjudgedFrom = unjudged.minOrNull(),
    )
}
