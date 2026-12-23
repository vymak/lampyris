package cz.vymak.lampyris.ui.regular

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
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
data class MissingItem(val key: String, val name: String, val amount: BigDecimal, val currency: Currency, val expected: LocalDate)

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
) {
    val perMonth: BigDecimal get() = perYear.divide(BigDecimal(12), MathContext.DECIMAL64)
    val isQuiet: Boolean get() = changes.isEmpty() && missing.isEmpty() && found.isEmpty()

    /** What the changes in [currency] make in a year together (dearer is positive); null without one. */
    val changesPerYear: BigDecimal?
        get() = changes.filter { it.currency.sameAs(currency) }.takeIf { it.isNotEmpty() }
            ?.fold(BigDecimal.ZERO) { sum, item -> sum + item.change.perYear }
}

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
private const val MISSING_AFTER_DAYS = 4L

/** How far back a subscription's missing payment is still worth a mention. */
private const val MISSING_WITHIN_DAYS = 35L

internal fun paymentMonitor(
    regular: RegularPayments,
    subscriptions: List<Subscription>,
    hiddenKeys: Set<String>,
    primary: Currency,
    complete: Boolean = true,
): MonitorData {
    val asOf = regular.asOf
    val series = regular.found.filter { it.type == TransactionType.WITHDRAWAL }.sortedByDescending { it.yearlyCost }
    val (hidden, shown) = series.partition { it.key in hiddenKeys }
    val running = subscriptions.filter { it.isRunning(asOf) }

    val changes = running.mapNotNull { subscription ->
        val payments = regular.bySubscription[subscription.id].orEmpty()
        subscription.priceChange(payments, asOf)?.let {
            PriceChangeItem("subscription:${subscription.id}", subscription.name, payments.last().currency, it)
        }
    } + shown.mapNotNull { one -> one.priceChange?.let { PriceChangeItem(one.key, one.party, one.currency, it) } }

    val latest = asOf.minusDays(MISSING_AFTER_DAYS)
    val missing = running.mapNotNull { subscription ->
        val payments = regular.bySubscription[subscription.id].orEmpty()
        val last = payments.lastOrNull() ?: return@mapNotNull null
        subscription.openDates(asOf.minusDays(MISSING_WITHIN_DAYS), latest, payments.map { it.date })
            // A payment after it means that the missed one is history.
            ?.lastOrNull { it.isAfter(last.date) }
            ?.let { MissingItem("subscription:${subscription.id}", subscription.name, last.amount, last.currency, it) }
    } + shown.filter { !it.next.isAfter(latest) }.map { MissingItem(it.key, it.party, it.expected, it.currency, it.next) }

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
    )
}
