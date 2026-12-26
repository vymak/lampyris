package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

/** Fake data for the @Preview functions of the budget screens (no repository needed). */
internal object BudgetPreviewData {

    val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2, name = "Euro")

    val today: LocalDate = LocalDate.of(2026, 12, 10)
    val period: Period = Period.month(YearMonth.of(2026, 12))

    private fun budget(
        id: String,
        name: String,
        limit: String?,
        spent: String,
        active: Boolean = true,
        extra: List<Money> = emptyList(),
        autoType: String? = null,
        autoAmount: String? = null,
    ) = Budget(
        id = id,
        name = name,
        active = active,
        spent = listOf(Money(BigDecimal(spent), czk)) + extra,
        limits = if (limit == null) {
            emptyList()
        } else {
            listOf(
                BudgetLimit(
                    id = "l$id",
                    budgetId = id,
                    start = period.start,
                    end = period.end,
                    amount = BigDecimal(limit),
                    currency = czk,
                    spent = BigDecimal(spent),
                    period = "monthly",
                ),
            )
        },
        autoBudgetType = autoType,
        autoBudgetAmount = autoAmount?.let { BigDecimal(it) },
        autoBudgetPeriod = autoType?.let { "monthly" },
        notes = null,
        order = id.toInt(),
    )

    val budgets: List<Budget> = listOf(
        budget("1", "Potraviny", limit = "9000", spent = "5230.50", autoType = "rollover", autoAmount = "9000"),
        budget("2", "Restaurace a kavárny", limit = "2500", spent = "2890", extra = listOf(Money(BigDecimal("18.40"), eur))),
        budget("3", "Doprava", limit = "1800", spent = "640"),
        budget("4", "Domácnost", limit = "3000", spent = "1210.90"),
        budget("5", "Dárky", limit = null, spent = "1499"),
        budget("6", "Dovolená", limit = null, spent = "0"),
        budget("7", "Svatba", limit = null, spent = "0", active = false),
    )

    /** A budget with a monthly rollover auto-budget and a limit for [period]. */
    val autoBudget: Budget get() = budgets.first()

    private val expenses: List<NamedAmount> = listOf(
        NamedAmount("1", "Potraviny", BigDecimal("5230.50"), czk),
        NamedAmount("2", "Restaurace a kavárny", BigDecimal("2890"), czk),
        NamedAmount("5", "Dárky", BigDecimal("1499"), czk),
        NamedAmount("4", "Domácnost", BigDecimal("1210.90"), czk),
        NamedAmount("3", "Doprava", BigDecimal("640"), czk),
        NamedAmount(null, "Bez rozpočtu", BigDecimal("2130"), czk),
    )

    fun budgetsData(): BudgetsData = buildBudgetsData(budgets, czk, expenses, period, today)

    private fun split(day: Int, amount: String, description: String, destination: String) = TransactionSplit(
        journalId = "j$day$description",
        type = TransactionType.WITHDRAWAL,
        date = OffsetDateTime.of(2026, 12, day, 12, 0, 0, 0, ZoneOffset.ofHours(1)),
        amount = BigDecimal(amount),
        currency = czk,
        foreignAmount = null,
        foreignCurrency = null,
        description = description,
        sourceId = "10",
        sourceName = "Běžný účet",
        sourceType = "Asset account",
        destinationId = null,
        destinationName = destination,
        destinationType = "Expense account",
        categoryId = null,
        categoryName = "Jídlo",
        budgetId = "1",
        budgetName = "Potraviny",
        subscriptionId = null,
        subscriptionName = null,
        tags = emptyList(),
        notes = null,
        reconciled = false,
        hasAttachments = false,
        order = 0,
    )

    val transactions: List<TransactionGroup> = listOf(
        TransactionGroup("101", null, listOf(split(10, "412.90", "Nákup", "Albert"))),
        TransactionGroup("102", null, listOf(split(9, "1249.00", "Velký nákup", "Rohlík.cz"))),
        TransactionGroup("103", null, listOf(split(7, "189.50", "Pečivo a mléko", "Billa"))),
        TransactionGroup("104", null, listOf(split(5, "2311.10", "Týdenní nákup", "Kaufland"))),
        TransactionGroup("105", null, listOf(split(2, "1068.00", "Nákup", "Lidl"))),
    )

    fun detailState(): BudgetDetailUiState {
        val budget = budgets.first()
        val row = budget.toRow(czk, period, AsOf(today))
        val data = BudgetDetailData(row = row, stats = budgetStats(row, period, today), budget = budget)
        val chart = buildSpendingChart(transactions, "1", row, period, today, complete = true)
        return BudgetDetailUiState(
            period = period,
            content = LoadState.Success(data),
            chart = LoadState.Success(chart),
            transactions = BudgetTransactions(items = transactions, endReached = true),
        )
    }
}
