package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.Fixtures
import cz.vymak.lampyris.data.api.dto.AccountAttributes
import cz.vymak.lampyris.data.api.dto.AutocompleteAccountDto
import cz.vymak.lampyris.data.api.dto.AutocompleteItemDto
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.CategoryAttributes
import cz.vymak.lampyris.data.api.dto.ChartDataSetDto
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.PaidDateDto
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.reserve.ownMoney
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlinx.serialization.KSerializer

class MappersTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Czech koruna")

    private fun <T> list(serializer: KSerializer<T>, fixture: String): ListResponse<T> =
        FireflyJson.decodeFromString(ListResponse.serializer(serializer), Fixtures.read(fixture))

    private fun <T> bare(serializer: KSerializer<T>, fixture: String): List<T> =
        decodeElements(FireflyJson.parseToJsonElement(Fixtures.read(fixture)), serializer)

    private fun dec(value: String) = BigDecimal(value)

    // ---- Parsing helpers ----

    @Test
    fun `dates in all server formats`() {
        assertEquals(
            OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.ofHours(1)),
            parseOffsetDateTime("2026-12-10T14:35:00+01:00"),
        )
        assertEquals(
            OffsetDateTime.of(2026, 12, 8, 13, 35, 0, 0, ZoneOffset.UTC).toInstant(),
            parseOffsetDateTime("2026-12-08T13:35:00.000000Z")?.toInstant(),
        )
        assertEquals(LocalDate.of(2026, 7, 1), parseOffsetDateTime("2026-07-01")?.toLocalDate())
        assertNull(parseOffsetDateTime("yesterday"))
        assertNull(parseOffsetDateTime(null))
        assertEquals(LocalDate.of(2026, 12, 31), parseLocalDate("2026-12-31T23:59:59+01:00"))
        assertNull(parseLocalDate("2026-12"))
    }

    @Test
    fun `amounts are parsed defensively and rounded half up`() {
        assertEquals(dec("123.45"), "123.450000000000".toDecimalOrNull()!!.scaledTo(2))
        assertEquals(dec("-20.01"), "-20.005000000000".toDecimalOrNull()!!.scaledTo(2))
        assertNull("1,5".toDecimalOrNull())
        assertNull("".toDecimalOrNull())
        assertEquals("2026-12-10T14:35:00+01:00", OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 999, ZoneOffset.ofHours(1)).toApiDateTime())
        assertEquals("2026-01-02", LocalDate.of(2026, 1, 2).toApi())
    }

    // ---- Accounts ----

    @Test
    fun `account mapping`() {
        val accounts = list(AccountAttributes.serializer(), "accounts_asset_page1.json").data.map { it.toAccount() }
        val first = accounts[0]
        assertEquals("1", first.id)
        assertEquals(AccountType.ASSET, first.type)
        assertEquals("defaultAsset", first.role)
        assertEquals(dec("15230.40"), first.balance)
        assertNull(first.balanceInPrimary)
        assertEquals("CZK", first.currency.code)
        assertEquals("Kč", first.currency.symbol)
        assertEquals("Spoření", accounts[1].groupTitle)
        assertEquals(LocalDate.of(2026, 12, 9), first.lastActivity?.toLocalDate())

        val single = FireflyJson.decodeFromString(
            SingleResponse.serializer(AccountAttributes.serializer()),
            Fixtures.read("account_single.json"),
        ).data.toAccount()
        assertEquals(dec("15230.40"), single.balanceInPrimary)
    }

    @Test
    fun `what is really on an account is converted without the virtual balance`() {
        fun own(currency: String, balance: String, inPrimary: String?) = Resource(
            type = "accounts",
            id = "1",
            attributes = AccountAttributes(
                type = "asset", currencyCode = currency, primaryCurrencyCode = "CZK", virtualBalance = "20000.00", currentBalance = balance, pcCurrentBalance = inPrimary,
            ),
        ).toAccount().ownBalanceInPrimary
        assertNull(own("CZK", "70000.00", null))
        assertEquals(dec("50000.00"), own("CZK", "70000.00", "70000.00"))
        // The server has left it out of an account in another currency.
        assertEquals(dec("250000.00"), own("EUR", "10000.00", "250000.00"))
    }

    @Test
    fun `what is really on an account is without the virtual balance only where the server has counted it`() {
        val now = OffsetDateTime.parse("2026-12-20T12:00:00+01:00")
        fun own(balance: String, inPrimary: String? = null, lastActivity: String? = "2026-12-09T00:00:00+01:00", currency: String = "CZK") = Resource(
            type = "accounts",
            id = "1",
            attributes = AccountAttributes(
                type = "asset", currencyCode = currency, primaryCurrencyCode = "CZK", virtualBalance = "20000.00", currentBalance = balance,
                pcCurrentBalance = inPrimary, lastActivity = lastActivity,
            ),
        ).toAccount(now).ownMoney
        assertEquals(dec("-7000.00"), own("13000.00"))
        // A new card: the server says 0, not 20 000. Its first payment may be entered ahead.
        assertEquals(dec("0.00"), own("0.00", lastActivity = null))
        assertEquals(dec("0.00"), own("0.00", lastActivity = "2027-01-05T00:00:00+01:00"))
        assertEquals(dec("-7000.00"), own("13000.00", lastActivity = "2027-01-05T00:00:00+01:00"))
        // Fully drawn: also 0, but there are transactions.
        assertEquals(dec("-20000.00"), own("0.00"))
        // A server that converts leaves the virtual balance out of accounts in other currencies.
        assertEquals(dec("-7000.00"), own("13000.00", inPrimary = "13000.00"))
        assertEquals(dec("10000.00"), own("10000.00", inPrimary = "250000.00", currency = "EUR"))
    }

    @Test
    fun `account types and system accounts`() {
        val all = list(AccountAttributes.serializer(), "accounts_all.json").data
        val types = all.associate { it.id to accountTypeOf(it.attributes.type) }
        assertEquals(AccountType.EXPENSE, types["10"])
        assertEquals(AccountType.REVENUE, types["11"])
        assertEquals(AccountType.CASH, types["12"])
        assertEquals(AccountType.INITIAL_BALANCE, types["13"])
        assertEquals(AccountType.RECONCILIATION, types["14"])
        assertEquals(AccountType.OTHER, types["15"])
        assertEquals(AccountType.LIABILITY, types["16"])
        val visible = all.filterNot { isSystemAccountType(it.attributes.type) }.map { it.id }
        assertEquals(listOf("1", "10", "11", "12", "16"), visible)
        assertEquals(AccountType.ASSET, accountTypeOf("Asset account"))
        assertEquals(AccountType.LIABILITY, accountTypeOf("Mortgage"))
    }

    // ---- Transactions ----

    @Test
    fun `transaction page merges split groups and maps splits`() {
        val page = list(TransactionGroupAttributes.serializer(), "transactions_page.json").toTransactionPage()
        assertEquals(1, page.currentPage)
        assertEquals(2, page.totalPages)
        assertEquals(12, page.total)
        assertEquals(listOf("501", "502", "503", "504"), page.items.map { it.id })

        val simple = page.items[0].first
        assertEquals(TransactionType.WITHDRAWAL, simple.type)
        assertEquals(dec("123.45"), simple.amount)
        assertEquals(listOf("nákup", "víkend"), simple.tags)
        assertEquals("Poznámka\nna dva řádky", simple.notes)
        assertEquals("3", simple.budgetId)
        assertEquals("Expense account", simple.destinationType)

        val split = page.items[1]
        assertTrue(split.isSplit)
        assertEquals(listOf("902", "903"), split.splits.map { it.journalId })
        assertEquals("Velký nákup", split.displayTitle)
        assertEquals(dec("450.50"), split.totalAmount)
        assertNull(split.splits[1].categoryName)

        val reconciliation = page.items[2].first
        assertEquals(TransactionType.RECONCILIATION, reconciliation.type)
        assertTrue(reconciliation.reconciled)

        val foreign = page.items[3].first
        assertEquals("EUR", foreign.foreignCurrency?.code)
        assertEquals(dec("0.80"), foreign.foreignAmount)
        assertEquals("8", foreign.subscriptionId)
        assertEquals("Kávové předplatné", foreign.subscriptionName)
        assertTrue(foreign.hasAttachments)
    }

    // ---- Summary ----

    @Test
    fun `summary keeps server signs and currencies`() {
        val summary = summaryOf(
            FireflyJson.parseToJsonElement(Fixtures.read("summary_basic.json")),
            CurrencyResolver(czk),
        )
        assertEquals(dec("-1250.50"), summary.balance.single().amount)
        assertEquals(listOf(dec("-3250.50"), dec("-12.34")), summary.spent.map { it.amount })
        assertSame(czk, summary.spent[0].currency)
        assertEquals("EUR", summary.spent[1].currency.code)
        assertEquals("€", summary.spent[1].currency.symbol)
        assertEquals(dec("2000.00"), summary.earned.single().amount)
        assertEquals(dec("499.00"), summary.billsPaid.single().amount)
        assertEquals(dec("-1200.00"), summary.billsUnpaid.single().amount)
        assertEquals(dec("4100.25"), summary.leftToSpend.single().amount)
        assertEquals(dec("125000.75"), summary.netWorth.single().amount)

        val empty = summaryOf(FireflyJson.parseToJsonElement("[]"), CurrencyResolver(czk))
        assertTrue(empty.spent.isEmpty() && empty.netWorth.isEmpty() && empty.leftToSpend.isEmpty())
    }

    @Test
    fun `left to spend without budget limits is dropped`() {
        // Without budget limits the server puts the plain spent amount under left-to-spend, flagged no_available_budgets.
        val json = """
            {
              "spent-in-CZK": {"key":"spent-in-CZK","monetary_value":"-500.000000000000","currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2},
              "left-to-spend-in-CZK": {"key":"left-to-spend-in-CZK","no_available_budgets":true,"monetary_value":"-500.000000000000","currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2},
              "left-to-spend-in-EUR": {"key":"left-to-spend-in-EUR","no_available_budgets":false,"monetary_value":"-12.5","currency_id":"2","currency_code":"EUR","currency_symbol":"€","currency_decimal_places":2}
            }
        """.trimIndent()
        val summary = summaryOf(FireflyJson.parseToJsonElement(json), CurrencyResolver(czk))
        assertEquals(dec("-500.00"), summary.spent.single().amount)
        // The CZK fallback is gone; a real (overspent, negative) value is kept.
        assertEquals(listOf("EUR"), summary.leftToSpend.map { it.currency.code })
        assertEquals(dec("-12.50"), summary.leftToSpend.single().amount)
    }

    // ---- Charts ----

    @Test
    fun `balance series sorted rounded and matched to ids`() {
        val datasets = bare(ChartDataSetDto.serializer(), "chart_account_overview.json")
        val byIndex = balanceSeries(datasets, listOf("1", "2"), emptyMap())
        assertEquals(listOf("1", "2"), byIndex.map { it.id })
        val points = byIndex[0].points
        assertEquals(listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10)), points.map { it.date })
        assertEquals(listOf(dec("15106.95"), dec("-20.01"), dec("15230.40")), points.map { it.value })
        assertTrue(byIndex[1].points.isEmpty())
        assertEquals("CZK", byIndex[0].currency.code)

        // Names win over the order when they are unique; one requested id is always that id.
        val byName = balanceSeries(datasets, listOf("2", "1"), mapOf("1" to "Běžný účet", "2" to "Spořicí účet"))
        assertEquals(listOf("1", "2"), byName.map { it.id })
        assertEquals("7", balanceSeries(datasets.take(1), listOf("7"), emptyMap()).single().id)
        // Fewer datasets than ids and no names: unknown.
        assertNull(balanceSeries(datasets.take(1), listOf("1", "2"), emptyMap()).single().id)
    }

    @Test
    fun `balance series have the converted balances of a server that converts, the end included`() {
        fun dataset(day: String, euros: String, koruna: String) = FireflyJson.decodeFromString(
            ChartDataSetDto.serializer(),
            """{"label":"Eurový účet","currency_code":"EUR","currency_decimal_places":2,"primary_currency_code":"CZK","primary_currency_symbol":"Kč",
             "primary_currency_decimal_places":2,"entries":{"${day}T00:00:00+01:00":"$euros"},"pc_entries":{"${day}T00:00:00+01:00":"$koruna"}}""",
        )
        fun series(dataset: ChartDataSetDto) = balanceSeries(listOf(dataset), listOf("3"), emptyMap())
        val ends = series(dataset("2026-12-10", "12", "303.6"))
        val line = withEndPoints(series(dataset("2026-12-01", "10", "250")), ends, LocalDate.of(2026, 12, 10)).single()
        assertEquals("EUR" to listOf(dec("10.00"), dec("12.00")), line.currency.code to line.points.map { it.value })
        assertEquals("CZK" to listOf(dec("250.00"), dec("303.60")), line.inPrimary!!.currency.code to line.inPrimary!!.points.map { it.value })
        // Without the conversion they are empty.
        assertNull(series(dataset("2026-12-01", "10", "250").copy(pcEntries = emptyMap())).single().inPrimary)
    }

    @Test
    fun `balance series get the balance at the end appended when no step lands on it`() {
        val end = LocalDate.of(2026, 12, 10)
        fun series(id: String?, label: String, vararg points: Pair<LocalDate, String>) =
            ChartSeries(label, czk, points.map { ChartPoint(it.first, dec(it.second)) }, id)
        val sampled = listOf(
            series("1", "Běžný účet", LocalDate.of(2026, 11, 10) to "100.00", LocalDate.of(2026, 12, 8) to "120.00"),
            series("2", "Spořicí účet", LocalDate.of(2026, 12, 10) to "50.00"),
            series(null, "Bez id", LocalDate.of(2026, 12, 1) to "7.00"),
            series("4", "Prázdný"),
        )
        val ends = listOf(
            series("2", "Spořicí účet", end to "55.00"),
            series("1", "Běžný účet", end to "130.00"),
            series(null, "Bez id", end to "8.00"),
            series("4", "Prázdný", end to "1.00"),
        )
        val result = withEndPoints(sampled, ends, end)
        assertEquals(listOf(dec("100.00"), dec("120.00"), dec("130.00")), result[0].points.map { it.value })
        assertEquals(end, result[0].points.last().date)
        assertSame(sampled[1], result[1]) // already ends at `end`
        assertEquals(dec("8.00"), result[2].points.last().value) // matched by its unique label
        assertTrue(result[3].points.isEmpty()) // no samples at all: left as it is
    }

    @Test
    fun `expenses by category are positive sorted and without zero rows`() {
        val rows = bare(InsightEntryDto.serializer(), "insight_expense_category.json")
        val none = bare(InsightEntryDto.serializer(), "insight_expense_no_category.json")
        val result = namedAmounts(rows, none, "Bez kategorie", CurrencyResolver(czk))
        assertEquals(listOf("Bydlení", "Potraviny", "Bez kategorie", "Potraviny"), result.map { it.name })
        assertEquals(listOf(dec("8500.50"), dec("1360.00"), dec("420.00"), dec("12.34")), result.map { it.amount })
        assertNull(result[2].id)
        assertSame(czk, result[0].currency)
        assertEquals("EUR", result[3].currency.code)
    }

    @Test
    fun `income and expense series use the primary currency and bucket starts`() {
        val buckets = listOf(
            DateBucket(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 10, 31)),
            DateBucket(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)),
        )
        val row = { diff: String, code: String -> InsightEntryDto(difference = diff, currencyId = if (code == "CZK") "31" else "2", currencyCode = code) }
        val totals = listOf(
            listOf(row("1000.5", "CZK")) to listOf(row("-200", "CZK"), row("-999", "EUR")),
            emptyList<InsightEntryDto>() to listOf(row("-50.25", "CZK")),
        )
        val series = incomeExpenseSeries(buckets, totals, CurrencyResolver(czk), czk)
        // The primary-currency pair first, then one pair per other currency (nothing is silently dropped).
        assertEquals(listOf("earned", "spent", "earned", "spent"), series.map { it.label })
        assertEquals(listOf("CZK", "CZK", "EUR", "EUR"), series.map { it.currency.code })
        assertEquals(listOf(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 11, 1)), series[0].points.map { it.date })
        assertEquals(listOf(dec("1000.50"), dec("0.00")), series[0].points.map { it.value })
        assertEquals(listOf(dec("200.00"), dec("50.25")), series[1].points.map { it.value })
        assertSame(czk, series[0].currency)
        assertEquals(listOf(dec("0.00"), dec("0.00")), series[2].points.map { it.value })
        assertEquals(listOf(dec("999.00"), dec("0.00")), series[3].points.map { it.value })
        assertEquals(series[0].points.map { it.date }, series[3].points.map { it.date })

        // No row in the primary currency: the currency with the largest totals, and only that pair.
        val eurOnly = incomeExpenseSeries(buckets.take(1), listOf(emptyList<InsightEntryDto>() to listOf(row("-999", "EUR"))), CurrencyResolver(czk), czk)
        assertEquals(2, eurOnly.size)
        assertEquals("EUR", eurOnly[0].currency.code)
        assertEquals(dec("999.00"), eurOnly[1].points.single().value)
    }

    @Test
    fun `chart buckets are calendar aligned clipped and coarsened`() {
        val months = ChartBuckets.plan(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10), ChartPeriod.MONTH)
        assertEquals(
            listOf(
                DateBucket(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 10, 31)),
                DateBucket(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)),
                DateBucket(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)),
            ),
            months,
        )
        val weeks = ChartBuckets.plan(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 15), ChartPeriod.WEEK)
        assertEquals(LocalDate.of(2026, 12, 2), weeks[0].start)
        assertEquals(LocalDate.of(2026, 12, 6), weeks[0].end) // Sunday
        assertEquals(LocalDate.of(2026, 12, 7), weeks[1].start) // Monday
        assertEquals(LocalDate.of(2026, 12, 15), weeks.last().end)

        val quarters = ChartBuckets.plan(LocalDate.of(2026, 2, 10), LocalDate.of(2026, 12, 31), ChartPeriod.QUARTER)
        assertEquals(listOf(2, 4, 7, 10), quarters.map { it.start.monthValue })

        // 365 days by DAY or WEEK is too many: coarsened to months.
        val coarse = ChartBuckets.plan(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), ChartPeriod.DAY)
        assertEquals(12, coarse.size)
        assertTrue(coarse.size <= ChartBuckets.MAX_BUCKETS)

        // Reversed range is swapped; decades by year keep the latest 24 years.
        val years = ChartBuckets.plan(LocalDate.of(2030, 1, 1), LocalDate.of(1990, 1, 1), ChartPeriod.YEAR)
        assertEquals(24, years.size)
        assertEquals(LocalDate.of(2030, 1, 1), years.last().end)
    }

    // ---- Budgets, categories, piggy banks, subscriptions, tags, autocomplete ----

    @Test
    fun `budgets merged with limits`() {
        val budgets = budgetsOf(
            list(BudgetAttributes.serializer(), "budgets.json").data,
            list(BudgetLimitAttributes.serializer(), "budget_limits.json").data,
        )
        val household = budgets[0]
        assertEquals(dec("2350.75"), household.spent.single().amount)
        assertEquals("CZK", household.spent.single().currency.code)
        assertEquals(listOf("20", "21"), household.limits.map { it.id }) // sorted by start
        assertEquals(dec("0.00"), household.limits[0].spent) // [] = nothing spent (v6.7.15 always reports spent)
        assertNull(household.limits[0].period) // "" -> null
        assertEquals(dec("2350.75"), household.limits[1].spent)
        assertEquals(LocalDate.of(2026, 12, 31), household.limits[1].end)
        assertEquals(dec("6000.00"), household.autoBudgetAmount)
        assertEquals("reset", household.autoBudgetType)
        assertEquals("CZK", household.autoBudgetCurrencyCode)
        assertNull(budgets[1].autoBudgetCurrencyCode)

        assertTrue(budgets[1].spent.isEmpty())
        assertEquals(listOf("22"), budgets[1].limits.map { it.id })
        assertFalse(budgets[2].active)
        assertTrue(budgets[2].limits.isEmpty())

        // Limits outside the asked period (the request may be one day wider) are dropped.
        val lastOfNovember = budgetsOf(
            list(BudgetAttributes.serializer(), "budgets.json").data,
            list(BudgetLimitAttributes.serializer(), "budget_limits.json").data,
            LocalDate.of(2026, 11, 30),
            LocalDate.of(2026, 11, 30),
        )
        assertEquals(listOf("20"), lastOfNovember[0].limits.map { it.id })
        assertTrue(lastOfNovember[1].limits.isEmpty())

        // A limit without a spent field at all: not reported.
        val unreported = FireflyJson.decodeFromString(
            ListResponse.serializer(BudgetLimitAttributes.serializer()),
            """{"data":[{"type":"budget_limits","id":"30","attributes":{"start":"2026-12-01T00:00:00+01:00","end":"2026-12-31T23:59:59+01:00","budget_id":"3","currency_code":"CZK","amount":"10"}}],"meta":{"pagination":{"total":1,"count":1,"per_page":50,"current_page":1,"total_pages":1}}}""",
        ).data.single().toBudgetLimit()
        assertNull(unreported?.spent)
    }

    @Test
    fun `categories of a single day take their sums from insight rows`() {
        val categories = list(CategoryAttributes.serializer(), "categories.json").data.map { it.toCategory() }
        val expense = listOf(
            InsightEntryDto(id = categories[0].id, name = "x", difference = "-100.5", currencyId = "31", currencyCode = "CZK"),
            InsightEntryDto(id = categories[0].id, name = "x", difference = "-2", currencyId = "2", currencyCode = "EUR"),
        )
        val income = listOf(InsightEntryDto(id = categories[1].id, name = "y", difference = "300", currencyId = "31", currencyCode = "CZK"))
        val result = withInsightSums(categories, expense, income, CurrencyResolver(czk))
        assertEquals(categories.map { it.id }, result.map { it.id })
        assertEquals(listOf(dec("100.50"), dec("2.00")), result[0].spent.map { it.amount })
        assertEquals("Kč", result[0].spent[0].currency.symbol)
        assertEquals("EUR", result[0].spent[1].currency.code)
        assertTrue(result[0].earned.isEmpty())
        assertEquals(dec("300.00"), result[1].earned.single().amount)
        assertTrue(result[1].spent.isEmpty()) // the two-day list sums are replaced, not kept
        assertTrue(result[2].spent.isEmpty() && result[2].earned.isEmpty())
    }

    @Test
    fun `categories with positive spent and earned`() {
        val categories = list(CategoryAttributes.serializer(), "categories.json").data.map { it.toCategory() }
        assertEquals(dec("1360.00"), categories[0].spent.single().amount)
        assertEquals(dec("45000.00"), categories[1].earned.single().amount)
        assertEquals("Výplata", categories[1].notes)
        assertTrue(categories[2].spent.isEmpty())
    }

    @Test
    fun `piggy banks with and without target`() {
        val piggyBanks = list(PiggyBankAttributes.serializer(), "piggy_banks.json").data.map { it.toPiggyBank() }
        val holiday = piggyBanks[0]
        assertEquals(dec("20000.00"), holiday.targetAmount)
        assertEquals(dec("7000.00"), holiday.currentAmount)
        assertEquals(dec("13000.00"), holiday.leftToSave)
        assertEquals(35.0, holiday.percentage!!, 0.0001)
        assertEquals(listOf("1", "2"), holiday.accounts.map { it.accountId })
        assertEquals(LocalDate.of(2027, 6, 30), holiday.targetDate)

        val reserve = piggyBanks[1]
        assertNull(reserve.targetAmount)
        assertNull(reserve.percentage)
        assertNull(reserve.leftToSave)
        assertEquals("2", reserve.accounts.single().accountId)
    }

    @Test
    fun `subscriptions filter pay dates and derive the next expected date`() {
        val start = LocalDate.of(2026, 12, 1)
        val end = LocalDate.of(2026, 12, 31)
        val today = LocalDate.of(2026, 12, 10)
        val subscriptions = list(SubscriptionAttributes.serializer(), "subscriptions.json").data
            .map { it.toSubscription(start, end, today) }

        val coffee = subscriptions[0]
        assertEquals(listOf(LocalDate.of(2026, 12, 15)), coffee.payDates)
        assertEquals(LocalDate.of(2026, 12, 15), coffee.nextExpectedMatch)

        val internet = subscriptions[1]
        assertTrue(internet.payDates.isEmpty()) // 2027-01-03 lies after the period
        assertEquals(LocalDate.of(2027, 1, 3), internet.nextExpectedMatch) // derived
        assertEquals("480", internet.paidDates.single().transactionGroupId)
        assertEquals(LocalDate.of(2026, 12, 3), internet.paidDates.single().date)
        assertEquals(dec("450.00"), internet.amountMin)
        assertEquals(dec("550.00"), internet.amountMax)

        val insurance = subscriptions[2]
        assertEquals("half-year", insurance.repeatFrequency)
        assertFalse(insurance.active)
        assertNull(insurance.nextExpectedMatch)

        // A single day (requested as day..day+1): dates of the extra day are dropped again.
        val day = LocalDate.of(2026, 12, 2)
        val single = list(SubscriptionAttributes.serializer(), "subscriptions.json").data
            .map { it.toSubscription(day, day, LocalDate.of(2026, 12, 1)) }
        assertTrue(single[0].payDates.isEmpty())
        assertEquals(LocalDate.of(2026, 12, 15), single[0].nextExpectedMatch) // server value 12-15 is outside: derived
        assertTrue(single[1].paidDates.isEmpty()) // paid on 12-03, the day after
        val paidDay = list(SubscriptionAttributes.serializer(), "subscriptions.json").data[1]
            .toSubscription(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), today)
        assertEquals(LocalDate.of(2026, 12, 3), paidDay.paidDates.single().date)
    }

    @Test
    fun `nothing is expected of a subscription after its end date`() {
        // The server goes on listing the dates of a course that ended in June.
        val coffee = list(SubscriptionAttributes.serializer(), "subscriptions.json").data[0]
        fun ended(end: String) = coffee.copy(attributes = coffee.attributes.copy(endDate = "${end}T00:00:00+01:00"))
            .toSubscription(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 10))
        val over = ended("2026-06-30")
        assertEquals(LocalDate.of(2026, 6, 30), over.endDate)
        assertEquals(emptyList<LocalDate>() to null, over.payDates to over.nextExpectedMatch)
        val last = LocalDate.of(2026, 12, 15) // the last day counts
        assertEquals(listOf(last) to last, ended("2026-12-15").let { it.payDates to it.nextExpectedMatch })
    }

    @Test
    fun `the paid amount is taken in the currency of the subscription`() {
        val internet = list(SubscriptionAttributes.serializer(), "subscriptions.json").data[1]
        fun paidIn(change: (PaidDateDto) -> PaidDateDto): String? {
            val attributes = internet.attributes.copy(paidDates = listOf(change(internet.attributes.paidDates.single())))
            return internet.copy(attributes = attributes)
                .toSubscription(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 10))
                .paidDates.single().amount?.let { "${it.amount.toPlainString()} ${it.currency.code}" }
        }
        fun PaidDateDto.inEuros() = copy(currencyId = "1", currencyCode = "EUR", currencySymbol = "€", amount = "20.150000000000")
        assertEquals("499.00 CZK", paidIn { it })
        // Paid from an account in euros: the crowns are its foreign amount.
        assertEquals("505.50 CZK", paidIn { it.inEuros().copy(foreignCurrencyId = "31", foreignCurrencyCode = "CZK", foreignAmount = "505.50") })
        assertEquals("499.00 CZK", paidIn { it.copy(foreignCurrencyCode = "EUR", foreignAmount = "20.15") })
        assertEquals("20.15 EUR", paidIn { it.inEuros() })
        assertNull(paidIn { it.copy(amount = null) })
    }

    @Test
    fun `splits outside the asked days are dropped from a page`() {
        val page = list(TransactionGroupAttributes.serializer(), "transactions_page.json").toTransactionPage()
        val day = page.items[0].date.toLocalDate()
        val filtered = page.splitsBetween(day, day)
        assertTrue(filtered.items.isNotEmpty())
        assertTrue(filtered.items.all { group -> group.splits.all { it.date.toLocalDate() == day } })
        assertEquals(page.total, filtered.total)
        assertTrue(page.splitsBetween(LocalDate.of(1999, 1, 1), LocalDate.of(1999, 1, 1)).items.isEmpty())
    }

    @Test
    fun `tags and autocomplete suggestions`() {
        val tags = list(TagAttributes.serializer(), "tags.json").data.map { it.toTag() }
        assertEquals("dovolená", tags[0].name)
        assertEquals("Léto u moře", tags[0].description)

        val accounts = bare(AutocompleteAccountDto.serializer(), "autocomplete_accounts.json").mapNotNull { it.toAccountSuggestion() }
        assertEquals("Asset account", accounts[0].type)
        assertEquals("CZK", accounts[0].currency?.code)
        assertEquals("Běžný účet (15 230,40 Kč)", accounts[0].nameWithBalance)

        val tagSuggestions = bare(AutocompleteItemDto.serializer(), "autocomplete_tags.json").mapNotNull { it.toSuggestion() }
        assertEquals(listOf("dovolená", "víkend"), tagSuggestions.map { it.name })

        val descriptions = bare(AutocompleteItemDto.serializer(), "autocomplete_transactions.json")
            .mapNotNull { it.toDescriptionSuggestion() }
        assertEquals("501", descriptions[0].id)
    }
}
