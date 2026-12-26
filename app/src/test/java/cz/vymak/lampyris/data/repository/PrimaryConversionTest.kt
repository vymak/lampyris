package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.Fixtures
import cz.vymak.lampyris.data.extras.RemoteExtrasRepository
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.buildBudgetsData
import cz.vymak.lampyris.ui.budgets.buildSpendingChart
import cz.vymak.lampyris.ui.budgets.loadMonthSpending
import cz.vymak.lampyris.ui.budgets.toRow
import cz.vymak.lampyris.ui.cashflow.CashFlowSources
import cz.vymak.lampyris.ui.cashflow.buildCashFlowRiver
import cz.vymak.lampyris.ui.categories.CategoryDirection
import cz.vymak.lampyris.ui.categories.categoryBreakdown
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.budgetProgress
import cz.vymak.lampyris.ui.history.entriesOf
import cz.vymak.lampyris.ui.plan.loadPlan
import cz.vymak.lampyris.ui.spending.Withdrawals
import cz.vymak.lampyris.ui.spending.spendingCalendarMonth
import cz.vymak.lampyris.ui.year.yearMoments
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Collections
import kotlin.math.roundToInt

/**
 * A server that converts to the primary currency (25 Kč for a euro), answering as the source of v6.7.23 does: insight
 * totals, categories and the "without" rows converted, budgets and tags not, `pc_*` next to the original amounts elsewhere.
 * The same cases and numbers as in Lampyris web (primaryConversion.test.ts).
 */
class PrimaryConversionTest {

    private val server = MockWebServer()
    private val asked: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val december = Period.month(YearMonth.of(2026, 12))
    private val today = LocalDate.of(2026, 12, 24)
    private var routes: Map<String, (RecordedRequest) -> String> = emptyMap()

    /** What the server says about the conversion: the preference and the exchange rates; null: status 404, "error": 500. */
    private var preference: String? = "true"
    private var rates: String? = "true"
    private var now = 0L
    private val conversion = PrimaryConversion({ now })

    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings())
        override suspend fun credentials() = Credentials(server.url("/").toString().trimEnd('/'), "token")
    }
    private val repository = RemoteFireflyRepository(settings, { ApiClientFactory.create(it, enableHttpLogging = false) }, conversion = conversion)
    private val extras = RemoteExtrasRepository(settings, { RemoteExtrasRepository.createApis(it, enableHttpLogging = false) }, conversion = conversion)

    private inline fun <reified T : Any> unsupported(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> throw UnsupportedOperationException(method.name) } as T

    private fun RecordedRequest.endpoint() = requestUrl!!.encodedPath.removePrefix("/api/v1/")
    private fun RecordedRequest.query(name: String) = requestUrl!!.queryParameter(name)
    private fun answer(body: String?) = when (body) {
        null -> MockResponse().setResponseCode(404).setBody("{}")
        "error" -> MockResponse().setResponseCode(500).setBody("""{"message":"Server Error"}""")
        else -> MockResponse().setBody(body)
    }.setHeader("Content-Type", "application/json")

    @BeforeEach
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                return when (val path = request.endpoint()) {
                    "preferences/convert_to_primary" ->
                        answer(preference?.let { if (it == "error") it else """{"data":{"type":"preferences","id":"9","attributes":{"name":"convert_to_primary","data":$it}}}""" })
                    "configuration/configuration.enable_exchange_rates" ->
                        answer(rates?.let { if (it == "error") it else """{"data":{"title":"configuration.enable_exchange_rates","value":$it,"editable":true}}""" })
                    "currencies/primary" -> answer(Fixtures.read("currency_primary.json"))
                    else -> answer(routes[path]?.invoke(request))
                }
            }
        }
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    // ---- What the server sends ----

    private val czk = """"currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2"""
    private val eur = """"currency_id":"1","currency_code":"EUR","currency_symbol":"€","currency_decimal_places":2"""
    private val primary = """"primary_currency_id":"31","primary_currency_code":"CZK","primary_currency_symbol":"Kč","primary_currency_decimal_places":2"""

    private fun page(vararg data: String) =
        """{"data":[${data.joinToString()}],"meta":{"pagination":{"total":${data.size},"count":${data.size},"per_page":50,"current_page":1,"total_pages":1}}}"""

    private fun sums(koruna: Int, euros: Int) = listOf(czk to koruna, eur to euros).filter { it.second != 0 }
        .joinToString(prefix = "[", postfix = "]") { (currency, sum) -> """{$currency,"sum":"-$sum.00"}""" }

    private fun spending(koruna: Int, euros: Int) =
        """$primary,"spent":${sums(koruna, euros)},"pc_spent":${sums(koruna + 25 * euros, 0)},"earned":[],"pc_earned":[]"""

    private fun row(id: String?, name: String?, amount: String, currency: String = czk) =
        """{${if (id == null) "" else """"id":"$id","name":"$name","""}"difference":"$amount.000000000000",$currency}"""

    private fun category(id: String, name: String, koruna: Int, euros: Int) =
        """{"type":"categories","id":"$id","attributes":{"name":"$name",${spending(koruna, euros)}}}"""

    private fun budget(id: String, name: String, koruna: Int, euros: Int, more: String = "") =
        """{"type":"budgets","id":"$id","attributes":{"name":"$name","active":true,${spending(koruna, euros)}$more}}"""

    private fun limit(id: String, amount: String, currency: String = czk, spent: String = "[]", start: String = "2026-12-01", end: String = "2026-12-31") =
        """{"type":"budget_limits","id":"$id","attributes":{$currency,"budget_id":"5","start":"${start}T00:00:00+01:00",""" +
            """"end":"${end}T23:59:59+01:00","amount":"$amount","spent":$spent}}"""

    private class Paid(val day: String, val koruna: Int, val euros: Int)

    /** The budget as the server answers for the period asked for, after these payments; ISO dates compare as text. */
    private fun spentInPeriod(name: String, vararg payments: Paid): (RecordedRequest) -> String = { request ->
        val asked = payments.filter { it.day >= request.query("start")!! && it.day <= request.query("end")!! }
        page(budget("5", name, asked.sumOf { it.koruna }, asked.sumOf { it.euros }))
    }

    private fun askedBudgets() = asked.filter { it.endpoint() == "budgets" }.map { "${it.query("start")} ${it.query("end")}" }

    private fun BigDecimal.text() = stripTrailingZeros().toPlainString()
    private fun List<Money>.text() = map { "${it.amount.text()} ${it.currency.code}" }
    private fun List<NamedAmount>.rows() = map { "${it.name} ${it.amount.text()} ${it.currency.code}" }

    // ---- The screens ----

    @Test
    fun `categories have the sums of the overview`() = runTest {
        routes = mapOf(
            "categories" to { page(category("1", "Jídlo", 1000, 100), category("2", "Restaurace", 250, 20)) },
            "insight/expense/category" to { "[${row("1", "Jídlo", "-3500")},${row("2", "Restaurace", "-750")}]" },
            "insight/expense/no-category" to { "[]" },
        )
        val shown = categoryBreakdown(repository.categories(december.start, december.end), repository.primaryCurrency(), CategoryDirection.EXPENSES)
        assertEquals(listOf("Jídlo 3500 82", "Restaurace 750 18"), shown.rows.map { "${it.name} ${it.amount.text()} ${(it.share * 100).roundToInt()}" })
        assertTrue(shown.rows.all { it.otherCurrencies.isEmpty() })
        assertEquals("4250", shown.total.text())
        assertEquals(listOf("Jídlo 3500 CZK", "Restaurace 750 CZK"), repository.expensesByCategory(december.start, december.end).rows())
    }

    @Test
    fun `the summary has the income and expenses of the charts, not converted at the rate of the first day`() = runTest {
        // 1 000 Kč and 100 € paid with 2 500 Kč on the 10th, but 24,20 Kč for a euro on the 1st.
        fun entry(kind: String, value: String) = """"$kind-in-CZK":{$czk,"monetary_value":"$value"}"""
        routes = mapOf(
            "summary/basic" to { "{${entry("balance", "1420.00")},${entry("spent", "-3420.00")},${entry("earned", "4840.00")},${entry("net-worth", "118383.40")}}" },
            "insight/income/total" to { "[${row(null, null, "5000")}]" },
            "insight/expense/total" to { "[${row(null, null, "-3500")}]" },
        )
        suspend fun summary() = repository.summary(december.start, december.end).let { listOf(it.spent, it.earned, it.balance, it.netWorth).map { list -> list.text().single() } }
        assertEquals(listOf("-3500 CZK", "5000 CZK", "1500 CZK", "118383.4 CZK"), summary())

        // Without the conversion the summary is per currency already, nothing else is asked.
        preference = "false"
        now += PrimaryConversion.KEEP_MILLIS
        asked.clear()
        assertEquals(listOf("-3420 CZK", "4840 CZK", "1420 CZK", "118383.4 CZK"), summary())
        assertEquals(listOf("preferences/convert_to_primary", "summary/basic"), asked.map { it.endpoint() }.sorted())
    }

    @Test
    fun `income without a category is converted as that of the categories and in total`() = runTest {
        routes = mapOf(
            "insight/expense/no-category" to { "[]" },
            "insight/income/no-category" to { "[${row(null, null, "500")},${row(null, null, "100", eur)}]" },
            "insight/income/category" to { "[${row("3", "Mzda", "30000")}]" },
            "insight/income/total" to { "[${row(null, null, "33000")}]" },
        )
        suspend fun earned() = repository.withoutCategory(december.start, december.end).earned.text()
        assertEquals(listOf("3000 CZK"), earned())
        preference = "false"
        now += PrimaryConversion.KEEP_MILLIS
        assertEquals(listOf("500 CZK", "100 EUR"), earned())
    }

    @Test
    fun `a foreign expense stays in its budget`() = runTest {
        routes = mapOf(
            "budgets" to { page(budget("5", "Dovolená", 1000, 100)) },
            "budget-limits" to { page() },
            "insight/expense/no-budget" to { "[]" },
            "insight/expense/total" to { "[${row(null, null, "-3500")}]" },
            "insight/income/total" to { "[]" },
        )
        val byBudget = repository.expensesByBudget(december.start, december.end)
        assertEquals(listOf("Dovolená 3500 CZK"), byBudget.rows())
        val river = buildCashFlowRiver(
            CashFlowSources(
                period = december,
                primary = repository.primaryCurrency(),
                history = repository.incomeExpenseHistory(december.start, december.end, ChartPeriod.YEAR),
                incomeBySource = emptyList(),
                expensesByBudget = byBudget,
                expensesByCategory = emptyList(),
                budgets = repository.budgets(december.start, december.end),
                subscriptions = emptyList(),
            ),
            today,
        )
        assertEquals(listOf("BUDGET Dovolená 3500"), river.byBudget!!.map { "${it.kind} ${it.name} ${it.amount.text()}" })
        assertFalse(asked.any { it.endpoint() == "insight/expense/budget" })
    }

    @Test
    fun `budgets spend what the ring says, against limits in the primary currency`() = runTest {
        routes = mapOf(
            "budgets" to spentInPeriod("Jídlo", Paid("2026-03-05", 8000, 40), Paid("2026-12-10", 1000, 100)),
            "budget-limits" to { page(limit("50", "4000.00", spent = sums(1000, 0)), limit("51", "40000.00", spent = sums(9000, 0), start = "2026-01-01")) },
            "insight/expense/no-budget" to { "[${row(null, null, "-2500")}]" },
        )
        val budgets = repository.budgets(december.start, december.end, limitSpendingFrom = december.start)
        val data = buildBudgetsData(budgets, repository.primaryCurrency(), repository.expensesByBudget(december.start, december.end), december, today)
        assertEquals(listOf("Jídlo 3500", "Bez rozpočtu 2500"), data.slices.map { "${it.name} ${it.amount.text()}" })
        assertEquals("3500" to emptyList<Money>(), data.limited[0].spentInPeriod.text() to data.limited[0].otherSpent)
        // The AI chat reads the spending of the limits, also of the year's.
        assertEquals(listOf("2026-01-01 12500", "2026-12-01 3500"), budgets[0].limits.map { "${it.start} ${it.spent!!.text()}" })
    }

    @Test
    fun `limits for weeks have the payments in other currencies too`() = runTest {
        val weeks = listOf("2026-12-01" to "2026-12-07", "2026-12-08" to "2026-12-14", "2026-12-15" to "2026-12-21", "2026-12-22" to "2026-12-31")
        routes = mapOf(
            "budgets" to spentInPeriod("Jídlo", Paid("2026-12-02", 400, 0), Paid("2026-12-09", 600, 60), Paid("2026-12-30", 0, 40)),
            // Against them the server holds only what was paid in koruna.
            "budget-limits" to { page(*weeks.mapIndexed { i, (start, end) -> limit("5$i", "1000.00", spent = sums(listOf(400, 600, 0, 0)[i], 0), start = start, end = end) }.toTypedArray()) },
        )
        val czech = repository.primaryCurrency()
        val budgets = repository.budgets(december.start, december.end)
        val asOf = AsOf(today, loadMonthSpending(repository, budgets, december, today))
        val overview = budgetProgress(budgets, czech, december, asOf).single()
        val screen = budgets[0].toRow(czech, december, asOf)
        assertEquals(listOf("3500", "4000", "3500", "4000"), listOf(overview.spent, overview.limit, screen.spent, screen.limit!!).map { it.text() })
        // Only the last week is not over: 1 000 for it, of which 40 € are spent.
        assertEquals("0", screen.remaining!!.text())
        val chat = repository.budgets(december.start, december.end, limitSpendingFrom = december.start)
        assertEquals(listOf("400", "2100", "0", "1000"), chat[0].limits.map { it.spent!!.text() })
    }

    @Test
    fun `the plan of a budget kept in another currency from now on has what was spent in it before`() = runTest {
        routes = mapOf(
            "budgets" to spentInPeriod("Cesty", Paid("2026-09-10", 0, 100), Paid("2026-10-10", 300, 100), Paid("2026-11-10", 0, 100), Paid("2026-12-10", 0, 10)),
            "budget-limits" to { request -> if (request.query("end")!! >= "2026-12-01") page(limit("50", "200.00", eur, sums(0, 10))) else page() },
            "insight/expense/total" to { "[]" },
            "insight/income/total" to { "[]" },
        )
        val row = loadPlan(repository, today, ownLedger = false).rows.single()
        assertEquals(Triple("EUR", listOf("100", "100", "100", "10"), "100"), Triple(row.currency.code, row.past.map { it.spent.text() }, row.average!!.text()))
    }

    @Test
    fun `a budget kept in another currency stays in it, as its limits do`() = runTest {
        routes = mapOf(
            "budgets" to {
                page(
                    budget("5", "Cesty", 1000, 100),
                    budget("6", "Kurzy", 0, 40, ""","auto_budget_amount":"50.00","auto_budget_type":"reset","auto_budget_period":"monthly",$eur"""),
                )
            },
            "budget-limits" to { page(limit("50", "200.00", eur, sums(0, 100))) },
        )
        val budgets = repository.budgets(december.start, december.end)
        assertEquals(listOf(listOf("1000 CZK", "100 EUR"), listOf("40 EUR")), budgets.map { it.spent.text() })
        val shown = budgets[0].toRow(repository.primaryCurrency(), december, AsOf(today))
        assertEquals(Triple("EUR", "100", listOf("1000 CZK")), Triple(shown.currency.code, shown.spent.text(), shown.otherSpent.text()))
    }

    private fun payment(id: String, day: String, split: String) =
        """{"type":"transactions","id":"$id","attributes":{"transactions":[{$primary,"transaction_journal_id":"$id","type":"withdrawal",""" +
            """"date":"${day}T10:00:00+01:00","description":"$id","source_id":"1","destination_id":"2","destination_name":"P$id","budget_id":"5",$split}]}}"""

    private val payments = page(
        payment("1", "2026-12-01", """$czk,"amount":"1250.000000000000","pc_amount":"1250.00""""),
        payment("2", "2026-12-02", """$eur,"amount":"100.000000000000","pc_amount":"2500.00","bill_id":"9""""),
        // Paid in euros for an amount in koruna: the server takes that one.
        payment(
            "3", "2026-12-03",
            """$eur,"amount":"20.000000000000","pc_amount":"480.00","foreign_amount":"500.00","foreign_currency_id":"31","foreign_currency_code":"CZK","foreign_currency_symbol":"Kč","foreign_currency_decimal_places":2""",
        ),
        payment("4", "2026-12-04", """$eur,"amount":"7.000000000000","pc_amount":null"""),
    )

    @Test
    fun `the calendar, the chart of a budget and the moments of the year count converted payments`() = runTest {
        routes = mapOf("transactions" to { payments }, "budgets/5/transactions" to { payments })
        val czech = repository.primaryCurrency()
        val all = repository.transactions(1, TransactionListType.WITHDRAWAL).items
        val calendar = spendingCalendarMonth(YearMonth.of(2026, 12), Withdrawals(all, complete = true), czech, today)
        assertEquals("4250" to listOf("EUR"), calendar.total.text() to calendar.omittedCurrencies) // the last one has no rate
        assertEquals("100", all[1].first.amount.text())

        val own = repository.budgetTransactions("5", 1, december.start, december.end).items
        fun chart(spent: List<Money>): List<Int> {
            val of = Budget("5", "Jídlo", true, spent, emptyList(), null, null, null, null, null)
            return buildSpendingChart(own, "5", of.toRow(czech, december, AsOf(today)), december, LocalDate.of(2026, 12, 4), true).cumulative.take(4).map { it.toInt() }
        }
        val total = Money(calendar.total, czech)
        assertEquals(listOf(1250, 3750, 4250, 4250), chart(listOf(total)))
        // The row beside it says euros apart, so the line leaves them out as well.
        assertEquals(listOf(1250, 1250, 1250, 1250), chart(listOf(total, total.copy(currency = czech.copy(code = "EUR")))))

        val moments = yearMoments(entriesOf(all), december, czech, BigDecimal(4250))!!
        assertEquals("P2 2500", moments.largest!!.let { "${it.title} ${it.amount.text()}" })
        assertEquals("2500", moments.subscriptions.text())
        assertEquals(listOf("EUR"), moments.omitted)
    }

    @Test
    fun `merchants have only the rows in the primary currency, the others are its foreign amounts`() = runTest {
        routes = mapOf("insight/expense/expense" to { "[${row("10", "Albert", "-12000")},${row("11", "Hotel", "-2500")},${row("11", "Hotel", "-100", eur)}]" })
        assertEquals(listOf("Albert 12000 CZK", "Hotel 2500 CZK"), extras.expensesByCounterparty(december.start, december.end).rows())
        assertFalse(asked.any { it.endpoint() == "search/transactions" })
    }

    @Test
    fun `with the conversion off nothing converted is used, although the server sends some of it`() = runTest {
        preference = "false"
        routes = mapOf(
            "transactions" to { payments },
            "categories" to { page(category("1", "Jídlo", 1000, 100)) },
            "budgets" to { page(budget("5", "Jídlo", 1000, 100)) },
            "budget-limits" to { page(limit("50", "4000.00", spent = sums(1000, 0))) },
            "insight/expense/budget" to { "[${row("5", "Jídlo", "-1000")},${row("5", "Jídlo", "-100", eur)}]" },
            "insight/expense/no-budget" to { "[]" },
        )
        assertTrue(repository.transactions(1).items.all { it.first.inPrimary == null })
        assertEquals(listOf("1000 CZK", "100 EUR"), repository.categories(december.start, december.end)[0].spent.text())
        val kept = repository.budgets(december.start, december.end, limitSpendingFrom = december.start).single()
        assertEquals(listOf("1000 CZK", "100 EUR") to "1000", kept.spent.text() to kept.limits[0].spent!!.text())
        assertNull(kept.spentBothWays)
        assertEquals(listOf("Jídlo 1000 CZK", "Jídlo 100 EUR"), repository.expensesByBudget(december.start, december.end).rows())
    }

    // ---- The question itself ----

    private suspend fun isOn(): Boolean {
        routes = mapOf("categories" to { page(category("1", "Jídlo", 1000, 100)) })
        return repository.categories(december.start, december.end)[0].spent.text() == listOf("3500 CZK")
    }

    private fun questions() = asked.map { it.endpoint() }.filter { it.startsWith("preferences") || it.startsWith("configuration") }

    @Test
    fun `it needs the preference of the user and the exchange rates of the server`() = runTest {
        assertTrue(isOn())
        assertEquals(listOf("preferences/convert_to_primary", "configuration/configuration.enable_exchange_rates"), questions())
        for ((data, value) in listOf("true" to "false", "false" to "true", null to "true", "\"true\"" to "true", "1" to "true", "true" to null)) {
            now += PrimaryConversion.KEEP_MILLIS
            preference = "true"
            rates = "true"
            assertTrue(isOn())
            now += PrimaryConversion.KEEP_MILLIS
            preference = data
            rates = value
            // A failure of the server is no answer: what it said last still holds.
            assertEquals(data == "true" && value == null, isOn(), "$data $value")
        }
    }

    @Test
    fun `a server that hangs is asked once for requests at a time`() = runTest {
        var questions = 0
        val conversion = PrimaryConversion({ now }) {
            questions++
            delay(30_000)
            throw IOException("timeout")
        }
        val api = ApiClientFactory.create(settings.credentials(), enableHttpLogging = false)
        assertEquals(List(4) { false }, List(4) { async { conversion.isOn(settings.credentials(), api) } }.awaitAll())
        assertEquals(1, questions)
        // It may be back the next time.
        conversion.isOn(settings.credentials(), api)
        assertEquals(2, questions)
    }

    @Test
    fun `an answer after a first question that timed out is told to the screens`() = runTest(UnconfinedTestDispatcher()) {
        var isThere = false
        val conversion = PrimaryConversion({ now }) { if (isThere) true else throw IOException("timeout") }
        var changes = 0
        backgroundScope.launch { conversion.changes.collect { changes++ } }
        val api = ApiClientFactory.create(settings.credentials(), enableHttpLogging = false)
        assertFalse(conversion.isOn(settings.credentials(), api))
        assertEquals(0, changes)
        isThere = true
        assertTrue(conversion.isOn(settings.credentials(), api))
        assertEquals(1, changes)
    }

    @Test
    fun `it is asked again after a while, a failure changes nothing and is tried again soon`() = runTest(UnconfinedTestDispatcher()) {
        var changes = 0
        backgroundScope.launch { conversion.changes.collect { changes++ } }
        // Nothing was entered: these would count as an entry of the day.
        var writes = 0
        backgroundScope.launch { merge(repository.changes, extras.changes).collect { writes++ } }
        assertTrue(isOn())
        assertTrue(isOn())
        assertEquals(2, questions().size)
        now += PrimaryConversion.KEEP_MILLIS
        preference = "error"
        assertTrue(isOn())
        assertTrue(isOn())
        assertEquals(3, questions().size)
        now += PrimaryConversion.RETRY_MILLIS
        preference = "false"
        assertEquals(0, changes)
        assertFalse(isOn())
        assertEquals(4, questions().size)
        // The screens were told something else before.
        assertEquals(1 to 0, changes to writes)
    }
}
