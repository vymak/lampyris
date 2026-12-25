package cz.vymak.lampyris.ui.months

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.toGroup
import java.io.File
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

private val CZK = Currency(id = "1", code = "CZK", symbol = "Kč")
private val EUR = Currency(id = "2", code = "EUR", symbol = "€")
private val TODAY = LocalDate.of(2026, 12, 17)

private fun big(vararg values: Number) = values.map { BigDecimal(it.toString()) }
private fun List<BigDecimal>.text() = joinToString(" ") { it.toPlainString() }
private fun item(id: String?, name: String, amount: String, currency: Currency = CZK) = NamedAmount(id, name, BigDecimal(amount), currency)

class MonthlyLogicTest {

    private val months = monthsUntil(YearMonth.of(2026, 12), 3, TODAY)
    private val current = listOf(
        listOf(item("1", "Jídlo", "9000"), item(null, "Bez kategorie", "100")),
        listOf(item("1", "Jídlo", "10000"), item("2", "Sport", "500"), item("1", "Jídlo", "20", EUR)),
        emptyList(),
    )

    @Test
    fun `months end with the asked one and only the running one is not complete`() {
        assertEquals(listOf(10, 11, 12), months.map { it.month.monthValue })
        assertEquals(listOf(true, true, false), months.map { it.complete })
        // A leap February is compared with a whole one.
        val leap = yearBefore(monthsUntil(YearMonth.of(2029, 2), 1, LocalDate.of(2029, 3, 1))).single()
        assertEquals(LocalDate.of(2028, 2, 29), leap.period.end)
    }

    @Test
    fun `rows line up the months, the most expensive first`() {
        val rows = monthlyRows(current, null, CZK)
        assertEquals(listOf("id:1", "id:2", "name:Bez kategorie"), rows.map { it.key })
        assertEquals(listOf("9000 10000 0", "0 500 0", "100 0 0"), rows.map { it.values.text() })
        assertTrue(rows.all { it.before == null })
        assertEquals(listOf("EUR"), otherCurrencies(current, CZK))
    }

    private fun line(label: String, currency: Currency, vararg values: Int) =
        ChartSeries(label, currency, months.zip(values.toList()) { month, value -> ChartPoint(month.period.start, BigDecimal(value)) })

    @Test
    fun `the table is in another currency when nothing is in the primary one`() {
        val accounts = listOf(emptyList(), emptyList(), listOf(item("1", "Jídlo", "12000")))
        // The server always sends the primary currency too, with zeros.
        val zeros = listOf(line("earned", EUR, 0, 0, 0), line("spent", EUR, 0, 0, 0))
        val history = zeros + line("earned", CZK, 0, 0, 40000) + line("spent", CZK, 0, 0, 12000)
        val table = monthlyTable(MonthlyData(MonthlyRows.CATEGORIES, months, EUR, accounts, history), null)
        assertEquals(CZK, table.currency)
        assertEquals(listOf("Jídlo" to "0 0 12000"), table.rows.map { it.name to it.values.text() })
        assertEquals("0 0 40000", table.income.text())
        assertFalse(table.isEmpty)
        assertEquals(emptyList<String>(), table.otherCurrencies)
        assertEquals(CZK, tableCurrency(emptyList(), listOf(line("earned", CZK, 1, 0, 0)), EUR))
        // Anything in the primary one keeps the table in it, and so does nothing at all.
        assertEquals(EUR, tableCurrency(accounts, history + line("spent", EUR, 5), EUR))
        assertEquals(EUR, tableCurrency(accounts, history + line("earned", EUR, 3), EUR))
        assertEquals(EUR, tableCurrency(listOf(emptyList()), listOf(line("spent", EUR, 0, 0)), EUR))
    }

    @Test
    fun `the expenses choose the currency of the table`() {
        val accounts = listOf(listOf(item("1", "Jídlo", "12000")))
        val huf = Currency(id = "4", code = "HUF", symbol = "Ft")
        val salary = listOf(line("earned", huf, 0, 0, 800000), line("spent", CZK, 0, 0, 12000))
        assertEquals(CZK, tableCurrency(accounts, salary, EUR))
        // The table tells that the income is missing in it.
        assertEquals(listOf("HUF"), otherCurrencies(accounts, CZK, salary))
        // The one with the most in it when there are more; the rows only when the totals say nothing.
        val usd = Currency(id = "3", code = "USD", symbol = "$")
        val rows = listOf(listOf(item("1", "Jídlo", "300", usd), item("2", "Auto", "200"), item("3", "Sport", "200")))
        assertEquals(CZK, tableCurrency(rows, emptyList(), EUR))
        assertEquals(usd, tableCurrency(rows, listOf(line("spent", usd, 300)), EUR))
    }

    @Test
    fun `what only cost something a year ago is a row too`() {
        val rows = monthlyRows(current, listOf(listOf(item("3", "Auto", "7000")), emptyList(), listOf(item("1", "Jídlo", "8000"))), CZK)
        assertEquals(listOf("Jídlo", "Sport", "Bez kategorie", "Auto"), rows.map { it.name })
        assertEquals("0 0 8000", rows[0].before?.text())
        assertEquals("0 0 0", rows[3].values.text())
    }

    @Test
    fun `the rest is folded, but never a single row`() {
        val rows = monthlyRows(listOf((0..4).map { item("$it", "K$it", "${100 - it}") }), null, CZK)
        assertNull(foldRows(rows, 4).second)
        val (shown, rest) = foldRows(rows, 3)
        assertEquals(3, shown.size)
        assertEquals(2, rest?.count)
        assertEquals("193", rest?.values?.text())
        assertNull(rest?.before)
    }

    @Test
    fun `the running month is left out of averages and comparisons`() {
        val counted = countedMonths(months, big(1, 1, 1), big(0, 0, 0))
        assertEquals(listOf(true, true, false), counted)
        assertEquals(0, averageOf(big(100, 200, 999), counted)?.compareTo(BigDecimal(150)))
        assertNull(averageOf(big(5), listOf(false)))
        assertEquals(Change.By(0.5), changeOfRange(big(100, 200, 5), big(100, 100, 900), counted))
    }

    @Test
    fun `empty months from before the user started do not count, later ones do`() {
        val four = monthsUntil(YearMonth.of(2026, 11), 4, TODAY)
        assertEquals(listOf(false, true, true, true), countedMonths(four, big(0, 0, 0, 5), big(0, 100, 0, 0)))
        assertEquals(List(4) { false }, countedMonths(four, big(0, 0, 0, 0), big(0, 0, 0, 0)))
    }

    @Test
    fun `changes against a year ago and their tints`() {
        assertEquals(Change.None, changeOf(BigDecimal.ZERO, BigDecimal("0.00")))
        assertEquals(Change.New, changeOf(BigDecimal(5), BigDecimal.ZERO))
        assertEquals(Change.By(-1.0), changeOf(BigDecimal.ZERO, BigDecimal(5)))
        assertNull(averageTint(BigDecimal(104), BigDecimal(100)))
        assertEquals(Tint(TintTone.ABOVE, 0.65f), averageTint(BigDecimal(150), BigDecimal(100)))
        assertNull(averageTint(BigDecimal(150), null))
        // More income is good, more spending is not.
        assertEquals(TintTone.WORSE, changeTint(Change.By(0.2), moreIsBetter = false)?.tone)
        assertEquals(TintTone.BETTER, changeTint(Change.By(0.2), moreIsBetter = true)?.tone)
        assertEquals(TintTone.BETTER, changeTint(Change.By(-0.2), moreIsBetter = false)?.tone)
        assertNull(changeTint(Change.By(-0.03), moreIsBetter = false))
        assertEquals(TintTone.BETTER, changeTint(Change.New, moreIsBetter = true)?.tone)
    }

    @Test
    fun `CSV fits the spreadsheet of the language and never runs a name as a formula`() {
        val lines = listOf(CsvLine("Jídlo; pití \"doma\"", big(1234.5)), CsvLine("=1+1", big(0)))
        assertEquals(
            "\uFEFFKategorie;2026-11\r\n\"Jídlo; pití \"\"doma\"\"\";1234,50\r\n'=1+1;0,00\r\n",
            monthlyCsv(listOf("Kategorie", "2026-11"), lines),
        )
        XmlTexts.withLanguage(UiLanguage.EN) {
            assertEquals("\uFEFFA,B\r\n\"x,y\",1.50\r\n", monthlyCsv(listOf("A", "B"), listOf(CsvLine("x,y", big(1.5)))))
        }
    }
}

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private fun entriesPage(entries: List<HistoryEntry>) = Page(entries.map { it.toGroup() }, 1, 1, entries.size)

/** Food cost 150 a month in the last twelve months and 100 before. */
private class FakeServer : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val asked = ArrayList<YearMonth>()
    var failing: YearMonth? = null
    var amount = "150"

    /** Months that wait for their gate. */
    val gates = HashMap<YearMonth, CompletableDeferred<Unit>>()

    override suspend fun primaryCurrency() = CZK

    /** Since when there are transactions; only whether there are some before the free months. */
    var since: LocalDate = LocalDate.of(2025, 1, 1)

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?) =
        entriesPage(if (end!! >= since) listOf(entry("$since", "150", "Shop")) else emptyList())

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> {
        val month = YearMonth.from(start)
        asked += month
        gates[month]?.await()
        if (month == failing) throw FireflyException.Network(RuntimeException("down"))
        return listOf(item("1", "Jídlo", if (month < YearMonth.of(2026, 1)) "100" else amount))
    }

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod) =
        listOf("earned" to "1000", "spent" to "150").map { (label, value) -> ChartSeries(label, CZK, listOf(ChartPoint(start, BigDecimal(value)))) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MonthlyViewModelTest {

    @TempDir
    lateinit var directory: File

    private val server = FakeServer()
    private var today = TODAY
    private val extras = object : ExtrasRepository by unsupported<ExtrasRepository>() {
        override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate) = listOf(item("7", "Cash account", "80"))
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private val plus = MutableStateFlow(true)

    private fun viewModel(saved: SavedStateHandle = SavedStateHandle(), defaultCount: Int = 3, plus: Flow<Boolean> = this.plus) =
        MonthlyViewModel(server, extras, saved, directory, defaultCount, plus, ioDispatcher = UnconfinedTestDispatcher(), today = { today })

    private val MonthlyViewModel.now get() = state.value
    private fun MonthlyViewModel.cell() = MonthlyCell("id:1", now.months.first().month)

    @Test
    fun `asks only for the months it does not have`() {
        val viewModel = viewModel()
        assertEquals(3, server.asked.size)
        viewModel.setCount(6)
        assertEquals(6, server.asked.size)
        viewModel.setCount(3)
        viewModel.setRows(MonthlyRows.MERCHANTS)
        viewModel.setRows(MonthlyRows.CATEGORIES)
        assertEquals(6, server.asked.size)
        // A write may have changed any of them.
        server.changes.tryEmit(Unit)
        assertEquals(9, server.asked.size)
    }

    @Test
    fun `last year is asked for only once it is shown`() {
        val viewModel = viewModel()
        assertNull(viewModel.now.table?.comparable)
        viewModel.setView(MonthlyView.YEAR_ON_YEAR)
        assertEquals(6, server.asked.size)
        val table = viewModel.now.table!!
        assertEquals(listOf(true, true, false), table.comparable)
        assertEquals(Change.By(0.5), changeOf(table.rows[0].values[0], table.rows[0].before!![0]))
        viewModel.setView(MonthlyView.AMOUNTS)
        viewModel.select(viewModel.cell())
        assertEquals(6, server.asked.size)
    }

    @Test
    fun `a tapped amount loads its year ago and the same tap closes it`() {
        val viewModel = viewModel()
        viewModel.select(viewModel.cell())
        assertNotNull(viewModel.now.cell)
        assertNotNull(viewModel.now.table?.rows?.first()?.before)
        viewModel.select(viewModel.cell())
        assertNull(viewModel.now.cell)
        viewModel.select(viewModel.cell())
        viewModel.move(-1)
        assertNull(viewModel.now.cell)
    }

    @Test
    fun `moves by whole ranges and never past the running month`() {
        val viewModel = viewModel()
        viewModel.move(1)
        assertTrue(viewModel.now.atEnd)
        viewModel.move(-1)
        assertEquals(listOf(7, 8, 9), viewModel.now.months.map { it.month.monthValue })
        assertFalse(viewModel.now.atEnd)
        viewModel.setCount(12)
        viewModel.move(1)
        assertEquals(YearMonth.of(2026, 12), viewModel.now.months.last().month)
    }

    @Test
    fun `a failed month can be asked for again without the others`() {
        server.failing = YearMonth.of(2026, 11)
        val viewModel = viewModel()
        assertTrue(viewModel.now.content is LoadState.Error)
        server.failing = null
        viewModel.retry()
        assertTrue(viewModel.now.content is LoadState.Success)
        assertEquals(2, server.asked.count { it == YearMonth.of(2026, 11) })
        assertEquals(1, server.asked.count { it == YearMonth.of(2026, 10) })
    }

    @Test
    fun `a failed refresh or comparison keeps the table`() {
        val viewModel = viewModel()
        server.failing = YearMonth.of(2025, 11)
        viewModel.setView(MonthlyView.YEAR_ON_YEAR)
        assertNotNull(viewModel.now.beforeError)
        assertNotNull(viewModel.now.table)
        server.failing = YearMonth.of(2026, 11)
        viewModel.refresh()
        assertTrue(viewModel.now.notice is MonthlyNotice.NotRefreshed)
        assertFalse(viewModel.now.refreshing)
        assertNotNull(viewModel.now.table)
        server.failing = null
        viewModel.retryBefore()
        assertNull(viewModel.now.beforeError)
        assertNotNull(viewModel.now.table?.comparable)
    }

    @Test
    fun `the choice survives process death`() {
        val saved = SavedStateHandle()
        viewModel(saved).run {
            setRows(MonthlyRows.MERCHANTS)
            setView(MonthlyView.YEAR_ON_YEAR)
            setCount(6)
            move(-1)
        }
        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })).now
        assertEquals(MonthlyRows.MERCHANTS to MonthlyView.YEAR_ON_YEAR, restored.rows to restored.view)
        assertEquals(6, restored.months.size)
        assertEquals(YearMonth.of(2026, 6), restored.months.last().month)
    }

    @Test
    fun `without Plus it is the last 3 months by categories, whatever is asked for`() {
        plus.value = false
        val viewModel = viewModel(defaultCount = 6)
        viewModel.setRows(MonthlyRows.MERCHANTS)
        viewModel.setView(MonthlyView.YEAR_ON_YEAR)
        viewModel.setCount(12)
        viewModel.move(-1)
        viewModel.makeCsv(CsvAction.SHARE)
        assertFalse(viewModel.now.plus)
        assertEquals(MonthlyRows.CATEGORIES to MonthlyView.AMOUNTS, viewModel.now.rows to viewModel.now.view)
        assertEquals(listOf(10, 11, 12), viewModel.now.months.map { it.month.monthValue })
        assertNull(viewModel.now.csv)
        // An amount can still be opened, last year is neither asked for nor known.
        viewModel.select(viewModel.cell())
        assertNotNull(viewModel.now.cell)
        assertNull(viewModel.now.table?.comparable)
        assertEquals(3, server.asked.size)
        // Earlier months are offered only to those who have some.
        assertTrue(viewModel.now.hasEarlier)
        server.since = LocalDate.of(2026, 10, 5)
        assertFalse(viewModel().now.hasEarlier)
    }

    @Test
    fun `buying Plus brings back what was chosen before`() {
        val saved = SavedStateHandle()
        viewModel(saved).run {
            setCount(6)
            move(-1)
            setView(MonthlyView.YEAR_ON_YEAR)
        }
        plus.value = false
        val viewModel = viewModel(saved)
        assertEquals(YearMonth.of(2026, 12), viewModel.now.months.last().month)
        plus.value = true
        assertTrue(viewModel.now.plus)
        assertEquals(6 to YearMonth.of(2026, 6), viewModel.now.months.size to viewModel.now.months.last().month)
        assertEquals(MonthlyView.YEAR_ON_YEAR, viewModel.now.view)
        assertNotNull(viewModel.now.table?.comparable)
    }

    @Test
    fun `nothing is loaded before it is known whether Plus is open`() {
        val viewModel = viewModel(plus = emptyFlow())
        viewModel.refresh()
        viewModel.changeGate.setVisible(true)
        assertEquals(0, server.asked.size)
        assertTrue(viewModel.now.content is LoadState.Loading)
        assertFalse(viewModel.now.refreshing)
    }

    @Test
    fun `the CSV has the averages and the sums`() {
        val viewModel = viewModel()
        viewModel.setRows(MonthlyRows.MERCHANTS)
        viewModel.makeCsv(CsvAction.SHARE)
        val csv = viewModel.now.csv!!
        assertEquals("lampyris-2026-10_2026-12.csv", csv.file.name)
        val lines = csv.file.readText().trimEnd().split("\r\n")
        assertEquals("\uFEFFObchodníci;2026-10;2026-11;2026-12;Průměr;Celkem", lines[0])
        assertEquals("Hotovost;80,00;80,00;80,00;80,00;240,00", lines[1])
        assertEquals("Zůstalo;850,00;850,00;850,00;850,00;2550,00", lines.last())
        viewModel.onCsvHandled(CsvAction.SHARE, noApp = true)
        assertEquals(MonthlyNotice.NoApp(CsvAction.SHARE), viewModel.now.notice)
    }

    @Test
    fun `a comparison started during a refresh does not bring the old amounts back`() {
        val viewModel = viewModel()
        val running = YearMonth.of(2026, 12)
        val lastYear = YearMonth.of(2025, 12)
        server.gates[running] = CompletableDeferred()
        server.gates[lastYear] = CompletableDeferred()
        server.amount = "999"
        viewModel.refresh()
        viewModel.setView(MonthlyView.YEAR_ON_YEAR)
        server.gates.remove(running)!!.complete(Unit)
        server.gates.remove(lastYear)!!.complete(Unit)
        assertEquals("999 999 999", viewModel.now.table!!.rows.single().values.joinToString(" "))
        assertNotNull(viewModel.now.table?.comparable)
    }

    @Test
    fun `a failed refresh starts the interrupted comparison again`() {
        val viewModel = viewModel()
        val lastYear = YearMonth.of(2025, 12)
        server.gates[lastYear] = CompletableDeferred()
        viewModel.setView(MonthlyView.YEAR_ON_YEAR)
        server.failing = YearMonth.of(2026, 12)
        server.gates.clear()
        viewModel.refresh()
        assertTrue(viewModel.now.notice is MonthlyNotice.NotRefreshed)
        assertNotNull(viewModel.now.table?.comparable)
    }

    @Test
    fun `a new month is noticed when the screen is shown again`() {
        val viewModel = viewModel()
        viewModel.changeGate.setVisible(true)
        assertEquals(3, server.asked.size)
        today = LocalDate.of(2027, 1, 1)
        viewModel.changeGate.setVisible(true)
        assertEquals(YearMonth.of(2027, 1), viewModel.now.months.last().month)
        // What December had yesterday may not be all of it.
        assertEquals(6, server.asked.size)
    }
}
