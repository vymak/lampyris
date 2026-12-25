package cz.vymak.lampyris.ui.months

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.format.nameCollator
import cz.vymak.lampyris.ui.insights.isCashAccount
import cz.vymak.lampyris.ui.insights.label
import cz.vymak.lampyris.ui.insights.sameAs
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.min

/*
 * "Měsíční srovnání": what the categories, budgets, merchants or tags cost month by month, compared with the row's own
 * average or with the same month a year ago. Pure calculations, unit tested; the same rules as in Lampyris web
 * (src/screens/months/monthlyLogic.ts).
 */

/** What the rows are. */
enum class MonthlyRows { CATEGORIES, BUDGETS, MERCHANTS, TAGS }

/** Rows shown before the rest is folded into one. */
internal const val MAX_ROWS = 20

/** Differences up to this share are not coloured: every month is a little different. */
private const val QUIET = 0.05

/** A column. [complete]: it is over; the running month is left out of averages and comparisons. */
@Immutable
data class MonthColumn(val month: YearMonth, val complete: Boolean) {
    val period: Period get() = Period.month(month)
}

/** [count] months ending with [last], oldest first. */
internal fun monthsUntil(last: YearMonth, count: Int, today: LocalDate): List<MonthColumn> =
    (count - 1 downTo 0).map { back ->
        val month = last.minusMonths(back.toLong())
        MonthColumn(month, complete = month.atEndOfMonth().isBefore(today))
    }

/** The same months a year ago. */
internal fun yearBefore(months: List<MonthColumn>): List<MonthColumn> =
    months.map { MonthColumn(it.month.minusYears(1), complete = true) }

@Immutable
data class MonthlyRow(
    val key: String,
    /** null: the rest without a category, budget or tag, or a name the server gives no id for. */
    val id: String?,
    val name: String,
    /** One value per month, positive. */
    val values: List<BigDecimal>,
    /** A year ago; null until it is loaded. */
    val before: List<BigDecimal>?,
)

/** Rows folded into one. */
@Immutable
data class FoldedRows(val count: Int, val values: List<BigDecimal>, val before: List<BigDecimal>?)

/** The same form as the keys of the statistics (InsightRow.key), which open on a row. */
private fun NamedAmount.rowKey(): String = if (id != null) "id:$id" else "name:$name"

internal fun List<BigDecimal>.total(): BigDecimal = fold(BigDecimal.ZERO, BigDecimal::add)

private fun List<BigDecimal>.only(counted: List<Boolean>): List<BigDecimal> = filterIndexed { i, _ -> counted[i] }

/**
 * Which months averages and comparisons count: those that are over, from the first one with any money in it. Empty
 * months before it are from before the user started, not months without spending.
 */
internal fun countedMonths(months: List<MonthColumn>, expenses: List<BigDecimal>, income: List<BigDecimal>): List<Boolean> {
    val first = months.indices.firstOrNull { expenses[it].signum() > 0 || income[it].signum() > 0 }
    return months.mapIndexed { i, month -> first != null && i >= first && month.complete }
}

/** Average of the [counted] months; null when there are none. */
internal fun averageOf(values: List<BigDecimal>, counted: List<Boolean>): BigDecimal? {
    val over = values.only(counted)
    return if (over.isEmpty()) null else over.total().divide(BigDecimal(over.size), MathContext.DECIMAL64)
}

/**
 * One row per category (budget, merchant, tag) used in [current] or, when given, a year [before]; the most expensive
 * first. Only [primary] is counted, other currencies are never added up (see [otherCurrencies]).
 */
internal fun monthlyRows(
    current: List<List<NamedAmount>>,
    before: List<List<NamedAmount>>?,
    primary: Currency,
): List<MonthlyRow> {
    class Sums(val id: String?, val name: String) {
        val values = MutableList(current.size) { BigDecimal.ZERO }
        val before = MutableList(current.size) { BigDecimal.ZERO }
    }

    val rows = LinkedHashMap<String, Sums>()
    fun add(lists: List<List<NamedAmount>>, target: (Sums) -> MutableList<BigDecimal>) =
        lists.forEachIndexed { month, items ->
            for (item in items) {
                if (!item.currency.sameAs(primary)) continue
                val values = target(rows.getOrPut(item.rowKey()) { Sums(item.id, item.name) })
                values[month] = values[month] + item.amount.abs()
            }
        }
    add(current) { it.values }
    if (before != null) add(before) { it.before }
    val collator = nameCollator()
    return rows
        .map { (key, sums) -> MonthlyRow(key, sums.id, sums.name, sums.values, sums.before.takeIf { before != null }) }
        .sortedWith(
            compareByDescending<MonthlyRow> { it.values.total() }
                .thenByDescending { it.before.orEmpty().total() }
                .thenComparator { a, b -> collator.compare(a.name, b.name) },
        )
}

private fun List<ChartSeries>.sums(label: String? = null): List<Money> = filter { label == null || it.label == label }
    .map { series -> Money(series.points.map { it.value.abs() }.total(), series.currency) }.filter { it.amount.signum() != 0 }

private fun List<List<NamedAmount>>.sums(): List<Money> = flatten().filter { it.amount.signum() != 0 }.map { Money(it.amount.abs(), it.currency) }

/**
 * The currency of the table: [primary] when anything is in it, else the one with the most expenses, like in the statistics
 * (insightsBreakdown), so accounts that are all in another currency have a table too. The income decides only when there
 * are no expenses: a salary in forints must not hide what was spent in korunas. The rows are asked only when the totals say
 * nothing.
 */
internal fun tableCurrency(lists: List<List<NamedAmount>>, history: List<ChartSeries>, primary: Currency): Currency {
    val income = history.sums(EARNED)
    val spent = history.sums(SPENT)
    val expenses = if (spent.isEmpty() && income.isEmpty()) lists.sums() else spent
    if ((expenses + income).any { it.currency.sameAs(primary) }) return primary
    return expenses.ifEmpty { income }.groupBy { it.currency.label().lowercase() }.values
        .maxByOrNull { sums -> sums.map { it.amount }.total() }?.first()?.currency ?: primary
}

/** Codes of the currencies that are left out; [history] adds those with nothing but income. */
internal fun otherCurrencies(lists: List<List<NamedAmount>>, shown: Currency, history: List<ChartSeries> = emptyList()): List<String> =
    (lists.sums() + history.sums()).filter { !it.currency.sameAs(shown) }.map { it.currency.label() }.distinct().sorted()

/** The first [max] rows and the sum of the others (null when they fit, or only one would be folded). */
internal fun foldRows(rows: List<MonthlyRow>, max: Int = MAX_ROWS): Pair<List<MonthlyRow>, FoldedRows?> {
    if (rows.size <= max + 1) return rows to null
    val folded = rows.drop(max)
    fun sums(lists: List<List<BigDecimal>>) = lists.first().indices.map { i -> lists.map { it[i] }.total() }
    val before = folded.mapNotNull { it.before }
    return rows.take(max) to FoldedRows(
        count = folded.size,
        values = sums(folded.map { it.values }),
        before = if (before.size == folded.size) sums(before) else null,
    )
}

/** A line of FireflyRepository.incomeExpenseHistory ("earned" or "spent") by month, in [primary]. */
internal fun historyValues(history: List<ChartSeries>, label: String, months: List<MonthColumn>, primary: Currency): List<BigDecimal> {
    val points = history.filter { it.label == label && it.currency.sameAs(primary) }.flatMap { it.points }
    return months.map { column -> points.filter { YearMonth.from(it.date) == column.month }.map { it.value.abs() }.total() }
}

sealed interface Change {
    /** Nothing in either. */
    data object None : Change

    /** Nothing a year ago. */
    data object New : Change

    /** The relative change (0.25 = a quarter more). */
    data class By(val ratio: Double) : Change
}

internal fun changeOf(now: BigDecimal, before: BigDecimal): Change = when {
    before.signum() != 0 -> Change.By((now - before).divide(before, MathContext.DECIMAL64).toDouble())
    now.signum() == 0 -> Change.None
    else -> Change.New
}

/** The change of the [counted] months, all together. */
internal fun changeOfRange(values: List<BigDecimal>, before: List<BigDecimal>, counted: List<Boolean>): Change =
    changeOf(values.only(counted).total(), before.only(counted).total())

enum class TintTone { ABOVE, WORSE, BETTER }

/** The background of a cell that stands out; [strength] is 0..1. */
@Immutable
data class Tint(val tone: TintTone, val strength: Float)

private fun strengthOf(difference: Double): Float = min(1.0, 0.15 + difference).toFloat()

/** How much a counted month is above the row's average. */
internal fun averageTint(value: BigDecimal, average: BigDecimal?): Tint? {
    if (average == null || average.signum() <= 0) return null
    val above = (value - average).divide(average, MathContext.DECIMAL64).toDouble()
    return if (above > QUIET) Tint(TintTone.ABOVE, strengthOf(above)) else null
}

/** A year-on-year change: more spending is worse, more income is better. */
internal fun changeTint(change: Change, moreIsBetter: Boolean): Tint? {
    fun tone(more: Boolean) = if (more == moreIsBetter) TintTone.BETTER else TintTone.WORSE
    return when (change) {
        Change.None -> null
        Change.New -> Tint(tone(more = true), 1f)
        is Change.By -> if (abs(change.ratio) <= QUIET) null else Tint(tone(change.ratio > 0), strengthOf(abs(change.ratio)))
    }
}

// ---- The whole table ----

/** The answers behind a table: what was asked for, so an old table keeps its own headings while another one loads. */
@Immutable
data class MonthlyData(
    val rows: MonthlyRows,
    val months: List<MonthColumn>,
    val primary: Currency,
    /** Expenses by [rows], per month. */
    val items: List<List<NamedAmount>>,
    /** Income and expenses per month. */
    val history: List<ChartSeries>,
)

@Immutable
data class MonthlyTable(
    /** Of every amount here ([tableCurrency]). */
    val currency: Currency,
    val rows: List<MonthlyRow>,
    val expenses: List<BigDecimal>,
    val income: List<BigDecimal>,
    val expensesBefore: List<BigDecimal>?,
    val incomeBefore: List<BigDecimal>?,
    /** Months in the averages. */
    val counted: List<Boolean>,
    /** Months with data a year ago; null until that is loaded. */
    val known: List<Boolean>?,
    /** Those of them that are over and can be compared. */
    val comparable: List<Boolean>?,
    val otherCurrencies: List<String>,
) {
    /** What was left of the income. */
    val left: List<BigDecimal> = income.zip(expenses, BigDecimal::subtract)

    val isEmpty: Boolean get() = rows.isEmpty() && (expenses + income).all { it.signum() == 0 }
}

/** [before]: the answers for [yearBefore] of the same months, once they are loaded. */
internal fun monthlyTable(data: MonthlyData, before: MonthlyData?): MonthlyTable {
    val currency = tableCurrency(data.items, data.history, data.primary)
    val expenses = historyValues(data.history, SPENT, data.months, currency)
    val income = historyValues(data.history, EARNED, data.months, currency)
    val expensesBefore = before?.let { historyValues(it.history, SPENT, it.months, currency) }
    val incomeBefore = before?.let { historyValues(it.history, EARNED, it.months, currency) }
    val known = if (before != null && expensesBefore != null && incomeBefore != null) {
        countedMonths(before.months, expensesBefore, incomeBefore)
    } else {
        null
    }
    return MonthlyTable(
        currency = currency,
        rows = monthlyRows(data.items, before?.items, currency),
        expenses = expenses,
        income = income,
        expensesBefore = expensesBefore,
        incomeBefore = incomeBefore,
        counted = countedMonths(data.months, expenses, income),
        known = known,
        comparable = known?.let { data.months.zip(it) { column, hasData -> column.complete && hasData } },
        otherCurrencies = otherCurrencies(data.items, currency, data.history),
    )
}

private const val SPENT = "spent"
private const val EARNED = "earned"

/** The name of a row; Firefly III's internal cash account is shown as "Hotovost", like in the statistics. */
internal fun rowName(row: MonthlyRow, rows: MonthlyRows, primary: Currency): String =
    if (rows == MonthlyRows.MERCHANTS && NamedAmount(row.id, row.name, BigDecimal.ZERO, primary).isCashAccount()) {
        AppTexts.string(R.string.insights_cash_account)
    } else {
        row.name
    }

// ---- CSV ----

internal class CsvLine(val name: String, val values: List<BigDecimal>)

private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')

/** One CSV field: quoted when needed; a text a spreadsheet would run as a formula gets an apostrophe. */
private fun csvField(text: String, separator: Char): String {
    val safe = if (text.firstOrNull() in FORMULA_STARTS) "'$text" else text
    return if (safe.any { it == separator || it == '"' || it == '\r' || it == '\n' }) "\"${safe.replace("\"", "\"\"")}\"" else safe
}

/**
 * The table as CSV for a spreadsheet in the UI language: semicolons and decimal commas in Czech, commas and points in
 * English, with a BOM so Excel reads UTF-8.
 */
internal fun monthlyCsv(header: List<String>, lines: List<CsvLine>): String {
    val czech = AppTexts.language == UiLanguage.CS
    val separator = if (czech) ';' else ','
    fun number(value: BigDecimal): String {
        val plain = value.setScale(2, RoundingMode.HALF_UP).toPlainString()
        return if (czech) plain.replace('.', ',') else plain
    }
    val rows = listOf(header.map { csvField(it, separator) }) +
        lines.map { line -> listOf(csvField(line.name, separator)) + line.values.map(::number) }
    return rows.joinToString(separator = "", prefix = "\uFEFF") { it.joinToString(separator.toString(), postfix = "\r\n") }
}
