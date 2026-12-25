package cz.vymak.lampyris.ui.categories

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.charts.shareFractions
import cz.vymak.lampyris.ui.format.nameCollator
import java.math.BigDecimal
import java.time.YearMonth

/*
 * UI models of the category screens and the pure calculations behind them (no Android, no repository).
 */

/** Number of named slices in the donut; the rest is folded into "Ostatní". */
internal const val MAX_CATEGORY_SLICES = 6

/** Number of months in the bar chart of the category detail. */
internal const val HISTORY_MONTHS = 6

/** Which side of the categories the overview shows. */
enum class CategoryDirection { EXPENSES, INCOME }

/**
 * One category in the ranking.
 *
 * @param id null for everything without a category, which has no detail.
 * @param amount spent (or earned) in [currency] (the primary currency), positive.
 * @param share part of the total of all ranked categories, 0..1.
 * @param sliceIndex index of the donut slice drawn for this category; null when it is folded into "Ostatní".
 * @param otherCurrencies spending (or income) in other currencies, positive.
 */
@Immutable
data class CategoryRow(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val currency: Currency,
    val share: Float,
    val sliceIndex: Int?,
    val otherCurrencies: List<Money>,
)

/** A donut slice; [isOther] marks the folded "Ostatní" slice (its [name] is empty). */
@Immutable
data class CategorySlice(
    val id: String?,
    val name: String,
    val amount: BigDecimal,
    val isOther: Boolean = false,
)

/** The categories of one direction, ready to draw. */
@Immutable
data class CategoryBreakdown(
    val currency: Currency,
    val total: BigDecimal,
    /** Categories with activity, largest first. */
    val rows: List<CategoryRow>,
    /** Categories without activity in this direction, by name. */
    val inactive: List<CategoryRow>,
    val slices: List<CategorySlice>,
)

/** What the categories overview loads for one period. */
@Immutable
data class CategoriesData(
    val primary: Currency,
    val categories: List<Category>,
    val without: SpentAndEarned = SpentAndEarned(emptyList(), emptyList()),
) {
    val isEmpty: Boolean get() = categories.isEmpty()
}

/**
 * Spent and earned of one category in the period: the main amount (primary currency) plus other currencies, and the
 * editable details ([notes], object group) for the editor and the info card.
 */
@Immutable
data class CategoryDetailData(
    val id: String,
    val name: String,
    val spent: Money,
    val earned: Money,
    val otherSpent: List<Money>,
    val otherEarned: List<Money>,
    val notes: String? = null,
    val groupId: String? = null,
    val groupTitle: String? = null,
) {
    /** The category as the editor needs it (amounts are not edited and left empty). */
    fun toCategory(): Category = Category(
        id = id,
        name = name,
        spent = emptyList(),
        earned = emptyList(),
        notes = notes,
        groupId = groupId,
        groupTitle = groupTitle,
    )
}

/** Monthly spent and earned of one category in the primary currency, oldest month first. */
@Immutable
data class CategoryHistory(
    val months: List<YearMonth>,
    val spent: List<BigDecimal>,
    val earned: List<BigDecimal>,
    val currency: Currency,
) {
    val hasIncome: Boolean get() = earned.any { it.signum() > 0 }
}

// ---------------------------------------------------------------------------------------------------------------
// Calculations

/** Positive sum of the entries in [currency]. */
internal fun List<Money>.sumIn(currency: Currency): BigDecimal =
    filter { it.currency.code == currency.code }.fold(BigDecimal.ZERO) { acc, money -> acc.add(money.amount.abs()) }

/** Non-zero entries outside [currency], summed per currency, positive. */
internal fun List<Money>.otherThan(currency: Currency): List<Money> =
    filter { it.currency.code != currency.code && it.amount.signum() != 0 }
        .groupBy { it.currency.code }
        .map { (_, items) -> Money(items.fold(BigDecimal.ZERO) { acc, m -> acc.add(m.amount.abs()) }, items.first().currency) }

/**
 * Ranks the categories by spent ([CategoryDirection.EXPENSES]) or earned amount in the [primary] currency and
 * builds the donut slices: all categories when they fit, otherwise the top [MAX_CATEGORY_SLICES] + "Ostatní". What is
 * [without] a category is one of the rows, so the total and the shares are those of the Overview.
 */
internal fun categoryBreakdown(
    categories: List<Category>,
    primary: Currency,
    direction: CategoryDirection,
    without: SpentAndEarned? = null,
): CategoryBreakdown {
    val collator = nameCollator()
    data class Raw(val id: String?, val name: String, val amount: BigDecimal, val others: List<Money>)

    fun rawOf(id: String?, name: String, spent: List<Money>, earned: List<Money>): Raw {
        val money = if (direction == CategoryDirection.EXPENSES) spent else earned
        return Raw(id, name, money.sumIn(primary), money.otherThan(primary))
    }
    val raw = categories.map { rawOf(it.id, it.name, it.spent, it.earned) } +
        listOfNotNull(without?.let { rawOf(null, AppTexts.string(R.string.data_no_category), it.spent, it.earned) })
    val active = raw
        .filter { it.amount.signum() > 0 || it.others.isNotEmpty() }
        .sortedWith(
            compareByDescending<Raw> { it.amount }.thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
    val inactive = raw
        .filter { it.id != null && it.amount.signum() <= 0 && it.others.isEmpty() }
        .sortedWith { a, b -> collator.compare(a.name, b.name) }

    val total = active.fold(BigDecimal.ZERO) { acc, item -> acc.add(item.amount) }
    val shares = shareFractions(active.map { it.amount.toDouble() })
    val positive = active.filter { it.amount.signum() > 0 }
    val fits = positive.size <= MAX_CATEGORY_SLICES + 1
    val named = if (fits) positive else positive.take(MAX_CATEGORY_SLICES)
    val sliceIndexById = named.withIndex().associate { (index, item) -> item.id to index }
    val slices = buildList {
        named.forEach { add(CategorySlice(it.id, it.name, it.amount)) }
        if (!fits) {
            val rest = positive.drop(MAX_CATEGORY_SLICES).fold(BigDecimal.ZERO) { acc, item -> acc.add(item.amount) }
            add(CategorySlice(id = null, name = "", amount = rest, isOther = true))
        }
    }

    return CategoryBreakdown(
        currency = primary,
        total = total,
        rows = active.mapIndexed { index, item ->
            CategoryRow(
                id = item.id,
                name = item.name,
                amount = item.amount,
                currency = primary,
                share = shares.getOrElse(index) { 0f },
                sliceIndex = sliceIndexById[item.id],
                otherCurrencies = item.others,
            )
        },
        inactive = inactive.map { item ->
            CategoryRow(
                id = item.id,
                name = item.name,
                amount = BigDecimal.ZERO,
                currency = primary,
                share = 0f,
                sliceIndex = null,
                otherCurrencies = emptyList(),
            )
        },
        slices = slices,
    )
}

/**
 * The main amount of [money]: the sum in [primary] when there is any (or nothing at all), else the sum in the first
 * currency present. Returns the main amount and the remaining currencies.
 */
internal fun mainAndOthers(money: List<Money>, primary: Currency): Pair<Money, List<Money>> {
    val nonZero = money.filter { it.amount.signum() != 0 }
    val mainCurrency = if (nonZero.isEmpty() || nonZero.any { it.currency.code == primary.code }) {
        primary
    } else {
        nonZero.first().currency
    }
    return Money(nonZero.sumIn(mainCurrency), mainCurrency) to nonZero.otherThan(mainCurrency)
}

internal fun Category.toDetail(primary: Currency): CategoryDetailData {
    val (spentMain, spentOthers) = mainAndOthers(spent, primary)
    val (earnedMain, earnedOthers) = mainAndOthers(earned, primary)
    return CategoryDetailData(
        id = id,
        name = name,
        spent = spentMain,
        earned = earnedMain,
        otherSpent = spentOthers,
        otherEarned = earnedOthers,
        notes = notes?.takeIf { it.isNotBlank() },
        groupId = groupId,
        groupTitle = groupTitle?.takeIf { it.isNotBlank() },
    )
}

/** The [HISTORY_MONTHS] months ending with [lastMonth], oldest first. */
internal fun historyMonths(lastMonth: YearMonth): List<YearMonth> =
    (HISTORY_MONTHS - 1 downTo 0).map { lastMonth.minusMonths(it.toLong()) }

/** Picks [categoryId] out of each month's category list (missing = 0). */
internal fun buildCategoryHistory(
    categoryId: String,
    months: List<YearMonth>,
    perMonth: List<List<Category>>,
    primary: Currency,
): CategoryHistory {
    val found = perMonth.map { list -> list.firstOrNull { it.id == categoryId } }
    return CategoryHistory(
        months = months,
        spent = found.map { it?.spent?.sumIn(primary) ?: BigDecimal.ZERO },
        earned = found.map { it?.earned?.sumIn(primary) ?: BigDecimal.ZERO },
        currency = primary,
    )
}
