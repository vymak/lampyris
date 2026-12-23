package cz.vymak.lampyris.ui.history

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth

/** A server with [entries]; while [offline] every call fails. */
internal class InsightServer(var entries: List<HistoryEntry> = emptyList()) : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var offline = false
    var accounts: List<Account> = listOf(account("a", "180000"))
    var subscriptions: List<Subscription> = emptyList()
    var recurrences: List<Recurrence> = emptyList()
    val transactionRanges = mutableListOf<Pair<LocalDate?, LocalDate?>>()

    /** Runs after an answer was made and before it is given: what happens meanwhile is not in it. */
    var beforeAnswer: suspend () -> Unit = {}

    private fun <T> answer(value: T): T = if (offline) throw cz.vymak.lampyris.domain.FireflyException.Network(IOException("offline")) else value

    override suspend fun primaryCurrency() = answer(CZK)
    override suspend fun accounts(type: AccountListType) = answer(accounts)
    override suspend fun subscriptions(start: LocalDate, end: LocalDate) = answer(subscriptions)

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
        transactionRanges += start to end
        val page = answer(Page(entries.filter { it.date in start!!..end!! }.map { it.toGroup() }.reversed(), 1, 1, entries.size))
        beforeAnswer()
        return page
    }

    /** 40000 in and 30000 out every month since June 2026. */
    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> {
        val months = generateSequence(YearMonth.from(start)) { it.plusMonths(1) }.takeWhile { !it.atDay(1).isAfter(end) }.filter { it >= YearMonth.of(2026, 6) }
        fun series(label: String, value: String) = ChartSeries(label, CZK, months.map { ChartPoint(it.atDay(1), big(value)) }.toList())
        return answer(listOf(series("earned", "40000"), series("spent", "30000")))
    }

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate) = answer(listOf(NamedAmount("1", "Groceries", big("9000"), CZK)))

    override suspend fun summary(start: LocalDate, end: LocalDate) =
        answer(Summary(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(Money(big(end.year.toString()), CZK))))

    val management: ManagementRepository = object : ManagementRepository by unsupported<ManagementRepository>() {
        override suspend fun recurrences() = answer(recurrences)
    }

    val extras: ExtrasRepository = object : ExtrasRepository by unsupported<ExtrasRepository>() {
        override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate) = answer(listOf(NamedAmount("7", "Shop", big("5000"), CZK)))
    }
}
