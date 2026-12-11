package cz.vymak.lampyris.ui.insights

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.charts.shareFractions
import java.math.BigDecimal
import java.text.Collator
import java.util.Locale

/*
 * UI models of the statistics screen ("Statistiky") and the pure calculations behind them (no Android, no
 * repository), shared with the dashboard's "Top obchodníci" card. Server facts: docs/PHASE4_NOTES.md, section C.
 */

/** What the statistics screen breaks down. */
enum class InsightsMode {
    /** Expenses per expense account (insight/expense/expense): "Obchodníci". */
    MERCHANTS,

    /** Expenses per tag plus the untagged rest (insight/expense/tag + no-tag): "Štítky". Tags overlap. */
    TAGS,

    /** Income per revenue account (insight/income/revenue): "Zdroje příjmů". */
    INCOME,
}

/** Named slices in the donut before the rest is folded into "Ostatní". */
internal const val MAX_INSIGHT_SLICES = 6

/**
 * Name Firefly III stores for the per-user cash account (AccountRepository, not localised). Cash withdrawals and
 * deposits without a counterparty end up there, so it appears among merchants and income sources.
 */
internal const val FIREFLY_CASH_ACCOUNT_NAME = "Cash account"

/** How a row is labelled and whether it can be opened. */
enum class InsightRowKind {
    /** An expense/revenue (or liability) account or a tag: shown with its own name. */
    NORMAL,

    /** Firefly III's cash account: shown as "Hotovost". */
    CASH,

    /** Expenses without any tag (TAGS only): shown as "Bez štítku", never opened. */
    UNTAGGED,
}

/**
 * One ranked row.
 *
 * @param id account id (merchant, income source) or tag id; null for the untagged row (or a row the server sent
 *   without an id), which cannot be opened.
 * @param name the name from the server; the screen relabels [InsightRowKind.CASH] and [InsightRowKind.UNTAGGED].
 * @param amount positive, in [InsightsBreakdown.currency].
 * @param share 0..1: part of [InsightsBreakdown.total] for merchants and income; for tags (which overlap) the
 *   amount relative to the largest tag, used only for the bar length.
 * @param sliceIndex index of the donut slice drawn for this row; null when it is folded into "Ostatní" (or no donut).
 */
@Immutable
data class InsightRow(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val share: Float,
    val sliceIndex: Int?,
    val kind: InsightRowKind = InsightRowKind.NORMAL,
) {
    /**
     * Rows of a real merchant or income account can be opened (account detail). Tags, the untagged row and the cash
     * row ("Hotovost", Firefly III's internal "Cash account", whose detail would show an English name and a meaningless
     * balance) cannot.
     */
    fun opensAccount(mode: InsightsMode): Boolean =
        id != null && kind != InsightRowKind.CASH && mode != InsightsMode.TAGS
}

/** A donut slice; [isOther] marks the folded "Ostatní" slice (its [name] is empty). */
@Immutable
data class InsightSlice(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val isOther: Boolean = false,
    val kind: InsightRowKind = InsightRowKind.NORMAL,
)

/**
 * One mode of one period, ready to draw. Amounts in different currencies are never added up: only [currency] (the
 * primary one when anything is in it) is shown, and [omittedCurrencies] lists the codes left out. For merchants and
 * income the rows of other currencies are often the SAME money seen through a foreign amount (PHASE4_NOTES C.4), so
 * they are only mentioned, never summed.
 *
 * @param currency null only when there is nothing at all ([isEmpty]).
 * @param total sum of [rows] for merchants and income; for tags it double counts and must not be shown.
 * @param rows largest first (ties by name); for TAGS without the untagged row.
 * @param slices the donut: every row when they fit, else the top [MAX_INSIGHT_SLICES] + "Ostatní"; empty for TAGS.
 * @param untagged TAGS only: expenses without a tag, or null when there are none.
 */
@Immutable
data class InsightsBreakdown(
    val mode: InsightsMode,
    val currency: Currency?,
    val total: BigDecimal,
    val rows: List<InsightRow>,
    val slices: List<InsightSlice>,
    val untagged: InsightRow? = null,
    val omittedCurrencies: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = rows.isEmpty() && untagged == null
}

// ---------------------------------------------------------------------------------------------------------------
// Calculations

private fun Currency.sameAs(other: Currency?): Boolean =
    other != null && (code.equals(other.code, ignoreCase = true) || (code.isBlank() && id == other.id))

private fun Currency.label(): String = code.ifBlank { symbol }

private fun NamedAmount.isCashAccount(): Boolean = name.trim().equals(FIREFLY_CASH_ACCOUNT_NAME, ignoreCase = true)

/**
 * Builds the breakdown of one [mode] from the repository rows ([items]: per object and currency, positive).
 *
 * - Currency: [primary] when anything is in it, else the currency of the largest row (primary unknown or unused).
 * - Rows of the same id (or, without an id, the same name) in that currency are merged; zero rows are dropped.
 * - TAGS: rows without an id are the untagged expenses ([InsightsBreakdown.untagged]); no donut, because a
 *   transaction with several tags counts under each of them, so the shares would not add up.
 */
internal fun insightsBreakdown(
    mode: InsightsMode,
    items: List<NamedAmount>,
    primary: Currency?,
): InsightsBreakdown {
    val positive = items
        .map { if (it.amount.signum() < 0) it.copy(amount = it.amount.abs()) else it }
        .filter { it.amount.signum() > 0 }
    val currency = positive.firstOrNull { it.currency.sameAs(primary) }?.currency
        ?: positive.maxByOrNull { it.amount }?.currency
        ?: return InsightsBreakdown(mode, primary, BigDecimal.ZERO, emptyList(), emptyList())
    val omitted = positive
        .filterNot { it.currency.sameAs(currency) }
        .map { it.currency.label() }
        .distinct()
        .sorted()
    val inCurrency = positive.filter { it.currency.sameAs(currency) }

    // Merge duplicates (defensive: one row per object and currency is expected).
    data class Merged(val id: String?, val name: String, val amount: BigDecimal, val kind: InsightRowKind)
    val merged = inCurrency
        .groupBy { item ->
            when {
                mode == InsightsMode.TAGS && item.id == null -> "\u0000untagged"
                item.id != null -> "id:${item.id}"
                else -> "name:${item.name}"
            }
        }
        .values
        .map { group ->
            val first = group.first()
            val kind = when {
                mode == InsightsMode.TAGS && first.id == null -> InsightRowKind.UNTAGGED
                mode != InsightsMode.TAGS && first.isCashAccount() -> InsightRowKind.CASH
                else -> InsightRowKind.NORMAL
            }
            Merged(first.id, first.name, group.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }, kind)
        }

    val collator = Collator.getInstance(Locale.forLanguageTag("cs-CZ"))
    val ranked = merged
        .filter { it.kind != InsightRowKind.UNTAGGED }
        .sortedWith(compareByDescending<Merged> { it.amount }.thenComparator { a, b -> collator.compare(a.name, b.name) })
    val untaggedRaw = merged.firstOrNull { it.kind == InsightRowKind.UNTAGGED }
    val total = ranked.fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }

    if (mode == InsightsMode.TAGS) {
        val largest = (ranked.map { it.amount } + listOfNotNull(untaggedRaw?.amount)).maxOrNull()
        fun relative(amount: BigDecimal): Float =
            if (largest == null || largest.signum() <= 0) 0f else (amount.toDouble() / largest.toDouble()).toFloat().coerceIn(0f, 1f)
        return InsightsBreakdown(
            mode = mode,
            currency = currency,
            total = total,
            rows = ranked.map { InsightRow(it.id, it.name, it.amount, relative(it.amount), sliceIndex = null, kind = it.kind) },
            slices = emptyList(),
            untagged = untaggedRaw?.let {
                InsightRow(id = null, name = it.name, amount = it.amount, share = relative(it.amount), sliceIndex = null, kind = it.kind)
            },
            omittedCurrencies = omitted,
        )
    }

    val shares = shareFractions(ranked.map { it.amount.toDouble() })
    val fits = ranked.size <= MAX_INSIGHT_SLICES + 1
    val named = if (fits) ranked else ranked.take(MAX_INSIGHT_SLICES)
    val slices = buildList {
        named.forEach { add(InsightSlice(it.id, it.name, it.amount, kind = it.kind)) }
        if (!fits) {
            val rest = ranked.drop(MAX_INSIGHT_SLICES).fold(BigDecimal.ZERO) { acc, item -> acc + item.amount }
            add(InsightSlice(id = null, name = "", amount = rest, isOther = true))
        }
    }
    return InsightsBreakdown(
        mode = mode,
        currency = currency,
        total = total,
        rows = ranked.mapIndexed { index, item ->
            InsightRow(
                id = item.id,
                name = item.name,
                amount = item.amount,
                share = shares.getOrElse(index) { 0f },
                sliceIndex = if (index < named.size) index else null,
                kind = item.kind,
            )
        },
        slices = slices,
        omittedCurrencies = omitted,
    )
}
