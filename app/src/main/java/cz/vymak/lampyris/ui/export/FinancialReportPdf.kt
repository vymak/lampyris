package cz.vymak.lampyris.ui.export

import android.content.Context
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.pdf.PdfAlign
import cz.vymak.lampyris.pdf.PdfCell
import cz.vymak.lampyris.pdf.PdfColors
import cz.vymak.lampyris.pdf.PdfColumn
import cz.vymak.lampyris.pdf.PdfFigure
import cz.vymak.lampyris.pdf.PdfPages
import cz.vymak.lampyris.pdf.PdfWeight
import cz.vymak.lampyris.ui.charts.labelStride
import cz.vymak.lampyris.ui.charts.niceTicks
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatMoneyList
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatPeriod
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* The financial overview of a period as a PDF (FinancialReport.kt has the figures, pdf/PdfPages the layout). */

private fun percentOf(part: BigDecimal, whole: BigDecimal): Int =
    part.multiply(BigDecimal(100)).divide(whole, 0, RoundingMode.HALF_UP).toInt()

private fun percent(value: Int): String = formatPercent(value.toDouble())

/** "o 12 % víc než předtím"; null without a figure to compare with. */
internal fun comparisonText(figure: ReportFigure): String? {
    val before = figure.before ?: return null
    if (before.signum() <= 0 || figure.amount.signum() < 0) return null
    val change = percentOf(figure.amount - before, before)
    if (change == 0) return AppTexts.string(R.string.report_same)
    return AppTexts.string(if (change > 0) R.string.report_more else R.string.report_less, percent(abs(change)))
}

internal fun writeReportPdf(context: Context, report: FinancialReport, target: File, today: LocalDate = LocalDate.now()) =
    PdfPages.write(context, target, AppTexts.string(R.string.report_title), report.period.label) {
        val period = report.period
        titleBand(listOf(formatPeriod(period.start, period.end), AppTexts.string(R.string.pdf_created, formatDate(today))))
        totals(report)
        if (report.flow.any { it.income.signum() > 0 || it.expenses.signum() > 0 }) flowChart(report)
        rankings(report)
        if (report.budgets.isNotEmpty()) budgets(report)
        if (report.accounts.isNotEmpty()) accounts(report)
        if (report.transactions != null) transactions(report)
    }

private fun PdfPages.totals(report: FinancialReport) {
    fun money(amount: BigDecimal, plus: Boolean = false) = formatMoney(amount, report.currency, plus)
    fun sub(figure: ReportFigure) = comparisonText(figure) ?: formatMoneyList(figure.others).ifEmpty { null }

    val (income, expenses, balance) = listOf(report.income, report.expenses, report.balance)
    val saved = if (income.amount.signum() > 0) percentOf(balance.amount, income.amount) else 0
    val worth = listOfNotNull(
        AppTexts.string(R.string.report_as_of, formatDate(report.balancesAt)),
        formatMoneyList(report.netWorth.others).ifEmpty { null }?.let { "+ $it" },
    ).joinToString(" · ")
    figures(
        listOf(
            PdfFigure(AppTexts.string(R.string.common_income), money(income.amount), sub(income), PdfColors.INCOME),
            PdfFigure(AppTexts.string(R.string.common_expenses), money(expenses.amount), sub(expenses), PdfColors.EXPENSE),
            PdfFigure(
                label = AppTexts.string(R.string.report_balance),
                value = money(balance.amount, plus = true),
                sub = if (saved > 0) AppTexts.string(R.string.report_saved, percent(saved)) else null,
                color = if (balance.amount.signum() < 0) PdfColors.EXPENSE else PdfColors.INCOME,
            ),
            PdfFigure(AppTexts.string(R.string.common_net_worth), money(report.netWorth.amount), worth),
        ),
    )

    val others = formatMoneyList(income.others) to formatMoneyList(expenses.others)
    val notes = listOfNotNull(
        AppTexts.string(R.string.report_other_currencies, others.first.ifEmpty { "–" }, others.second.ifEmpty { "–" })
            .takeIf { others.first.isNotEmpty() || others.second.isNotEmpty() },
        AppTexts.string(R.string.report_mixed).takeIf { report.mixed },
        AppTexts.string(R.string.report_running_period).takeIf { report.balancesAt < report.period.end },
    )
    if (notes.isEmpty()) return
    y -= 12
    for (note in notes) {
        text(note, left, y, size = 8f, color = PdfColors.DIM, max = inner)
        y += 12
    }
    y += 10
}

private fun PdfPages.flowChart(report: FinancialReport) {
    val h = 120f
    val flow = report.flow
    val title = when {
        report.flowPeriod == ChartPeriod.DAY -> AppTexts.string(R.string.report_flow_days)
        report.flowPeriod == ChartPeriod.WEEK -> AppTexts.string(R.string.report_flow_weeks)
        report.flowMonths == 1 -> AppTexts.string(R.string.report_flow_months)
        else -> AppTexts.string(R.string.report_flow_long, report.flowMonths)
    }
    section(title, keep = h + 24)
    // The legend beside the title.
    var x = right
    for ((label, color) in listOf(R.string.common_expenses to PdfColors.EXPENSE, R.string.common_income to PdfColors.INCOME)) {
        x -= text(AppTexts.string(label), x, y - 22, size = 8f, color = PdfColors.DIM, align = PdfAlign.RIGHT) + 11
        box(x, y - 21, 7f, 7f, fill = color, radius = 2f)
        x -= 12
    }

    val largest = flow.maxOf { max(it.income.toDouble(), it.expenses.toDouble()) }
    val ticks = niceTicks(0.0, largest, 5)
    val top = max(ticks.last(), largest)
    val labels = ticks.map { formatMoneyCompact(it) }
    val axis = labels.maxOf { measure(it, 7.5f) } + 8
    val bottom = y + h
    fun heightOf(value: Double) = (value / top * h).toFloat()
    ticks.forEachIndexed { i, value ->
        val at = bottom - heightOf(value)
        line(left + axis, at, right, at, width = 0.5f)
        text(labels[i], left + axis - 6, at - 4, size = 7.5f, color = PdfColors.DIM, align = PdfAlign.RIGHT)
    }

    val slot = (inner - axis) / flow.size
    val bar = min(16f, slot * 0.36f)
    // "led" alone would stand there twice.
    val years = report.period.start.year != report.period.end.year
    fun label(date: LocalDate) =
        if (report.flowPeriod == ChartPeriod.MONTH) formatMonthShort(YearMonth.from(date), years) else formatDateShort(date)
    val stride = labelStride(slot, flow.maxOf { measure(label(it.date), 7.5f) }, 6f)
    flow.forEachIndexed { i, bucket ->
        val center = left + axis + slot * (i + 0.5f)
        val income = heightOf(bucket.income.toDouble())
        val expenses = heightOf(bucket.expenses.toDouble())
        if (income > 0.5f) box(center - bar - 1, bottom - income, bar, income, fill = PdfColors.INCOME, radius = 2f)
        if (expenses > 0.5f) box(center + 1, bottom - expenses, bar, expenses, fill = PdfColors.EXPENSE, radius = 2f)
        if (i % stride == 0) {
            text(label(bucket.date), center, bottom + 5, size = 7.5f, color = PdfColors.DIM, align = PdfAlign.CENTER)
        }
    }
    y = bottom + 34
}

/** Categories and merchants side by side. */
private fun PdfPages.rankings(report: FinancialReport) {
    val lists = listOf(R.string.report_categories to report.categories, R.string.report_merchants to report.merchants)
        .filter { it.second.isNotEmpty() }
    if (lists.isEmpty()) return
    val rowHeight = 25f
    val h = 26 + lists.maxOf { it.second.size } * rowHeight
    ensure(h)
    val gap = 28f
    val w = (inner - gap) / 2
    lists.forEachIndexed { column, (title, items) ->
        val x = left + column * (w + gap)
        heading(AppTexts.string(title), x, w)
        val largest = items.maxOf { it.amount }.toDouble()
        items.forEachIndexed { i, item ->
            val top = y + 26 + i * rowHeight
            val value = "${formatMoney(item.amount, report.currency)}  ·  ${percent((item.share * 100).roundToInt())}"
            val used = text(value, x + w, top, 8f, PdfWeight.MEDIUM, PdfColors.DIM, PdfAlign.RIGHT)
            text(item.name, x, top, size = 8.5f, weight = PdfWeight.MEDIUM, max = w - used - 10)
            val color = when {
                item.isOther -> PdfColors.OTHER
                title == R.string.report_categories -> PdfColors.CHART[i % PdfColors.CHART.size]
                else -> PdfColors.PRIMARY
            }
            bar(x, top + 13, w, 5f, (item.amount.toDouble() / largest).toFloat(), color)
        }
    }
    y += h + 16
}

private fun PdfPages.budgets(report: FinancialReport) {
    // Together on one page unless there are too many of them.
    section(AppTexts.string(R.string.common_budgets), keep = min(report.budgets.size * 25f, 400f))
    for (budget in report.budgets) {
        ensure(26f)
        val spent = formatMoney(budget.spent, budget.currency)
        val value = budget.limit?.let { AppTexts.string(R.string.report_of, spent, formatMoney(it, budget.currency)) } ?: spent
        val fraction = budget.limit?.takeIf { it.signum() > 0 }?.let { budget.spent.toDouble() / it.toDouble() }
        val over = fraction != null && fraction > 1
        val label = if (fraction == null) value else "$value  ·  ${percent((fraction * 100).roundToInt())}"
        val used = text(label, right, y, 8f, PdfWeight.MEDIUM, if (over) PdfColors.EXPENSE else PdfColors.DIM, PdfAlign.RIGHT)
        text(budget.name, left, y, size = 8.5f, weight = PdfWeight.MEDIUM, max = inner - used - 12)
        if (fraction != null) {
            val color = if (over) PdfColors.EXPENSE else if (fraction >= 0.8) PdfColors.WARNING else PdfColors.PRIMARY
            bar(left, y + 13, inner, 5f, fraction.toFloat(), color)
        }
        y += 25
    }
    y += 14
}

private fun PdfPages.accounts(report: FinancialReport) {
    val note = AppTexts.string(R.string.report_balances_at, formatDate(report.balancesAt))
    section(AppTexts.string(R.string.common_accounts), note = note)
    table(
        listOf(
            PdfColumn(AppTexts.string(R.string.common_account), 40f),
            PdfColumn(AppTexts.string(R.string.report_col_start), 20f, PdfAlign.RIGHT),
            PdfColumn(AppTexts.string(R.string.report_col_change), 20f, PdfAlign.RIGHT),
            PdfColumn(AppTexts.string(R.string.report_col_end), 20f, PdfAlign.RIGHT),
        ),
        report.accounts.map { (account, start, end) ->
            val change = end - start
            val color = when (change.signum()) {
                0 -> PdfColors.DIM
                -1 -> PdfColors.EXPENSE
                else -> PdfColors.INCOME
            }
            listOf(
                PdfCell(account.name, weight = PdfWeight.MEDIUM),
                PdfCell(formatMoney(start, account.currency), color = PdfColors.DIM),
                PdfCell(formatMoney(change, account.currency, showPlusSign = true), color = color),
                PdfCell(formatMoney(end, account.currency), weight = PdfWeight.BOLD),
            )
        },
    )
}

private fun PdfPages.transactions(report: FinancialReport) {
    val splits = report.transactions.orEmpty()
    newPage()
    section(AppTexts.string(R.string.common_transactions), note = AppTexts.string(R.string.report_count, splits.size))
    table(
        listOf(
            PdfColumn(AppTexts.string(R.string.common_date), 12f),
            PdfColumn(AppTexts.string(R.string.common_description), 32f),
            PdfColumn(AppTexts.string(R.string.common_category), 20f),
            PdfColumn(AppTexts.string(R.string.common_account), 18f),
            PdfColumn(AppTexts.string(R.string.common_amount), 18f, PdfAlign.RIGHT),
        ),
        splits.map { split ->
            val deposit = split.type == TransactionType.DEPOSIT
            val withdrawal = split.type == TransactionType.WITHDRAWAL
            val party = if (deposit) split.sourceName else split.destinationName
            val own = if (deposit) split.destinationName else split.sourceName
            val amount = split.amount.abs()
            listOf(
                PdfCell(formatDate(split.date.toLocalDate()), color = PdfColors.DIM),
                PdfCell(split.description, sub = party?.takeIf { it != split.description }),
                PdfCell(split.categoryName ?: "–", color = if (split.categoryName != null) PdfColors.INK else PdfColors.DIM),
                PdfCell(own ?: "–", color = PdfColors.DIM),
                PdfCell(
                    text = formatMoney(if (withdrawal) amount.negate() else amount, split.currency, showPlusSign = deposit),
                    color = if (withdrawal) PdfColors.EXPENSE else if (deposit) PdfColors.INCOME else PdfColors.INK,
                    weight = PdfWeight.MEDIUM,
                ),
            )
        },
    )
    if (report.truncated) {
        ensure(12f)
        text(AppTexts.string(R.string.report_truncated), left, y, size = 8f, color = PdfColors.WARNING)
    }
}
