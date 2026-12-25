package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoSearch
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** [FireflyChatTools] over the demo data: shapes of the results, data minimisation and argument errors. */
class FireflyChatToolsTest {

    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), ZoneId.of("Europe/Prague"))
    private val tools = FireflyChatTools(DemoFireflyRepository(clock = clock, latencyMs = 0), localSearch = true)

    private fun args(vararg pairs: Pair<String, Any>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) ->
            when (value) {
                is Int -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    @Test
    fun `every declaration is a valid object schema with a safe name`() {
        val names = tools.tools.map { it.name }
        assertEquals(names.distinct(), names)
        tools.tools.forEach { tool ->
            assertTrue(Regex("^[a-z_]{1,64}$").matches(tool.name), tool.name)
            assertEquals("object", tool.parameters["type"]!!.jsonPrimitive.content)
            assertTrue(tool.description.isNotBlank())
        }
    }

    @Test
    fun `accounts carry balances but no numbers, IBANs or notes`() = runTest {
        val result = tools.call(FireflyChatTools.LIST_ACCOUNTS, args("type" to "asset"))
        val accounts = result["accounts"]!!.jsonArray
        assertTrue(accounts.isNotEmpty())
        val first = accounts[0].jsonObject
        assertNotNull(first["name"])
        assertNotNull(first["balance"])
        assertNotNull(first["currency"])
        val text = result.toString()
        listOf("iban", "account_number", "notes", "\"id\"").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `summary, categories and history answer for a period`() = runTest {
        val period = arrayOf("start" to "2026-12-01", "end" to "2026-12-10")
        val summary = tools.call(FireflyChatTools.GET_SUMMARY, args(*period))
        assertNull(summary["error"], summary.toString())
        assertTrue(summary["spent"]!!.jsonArray.isNotEmpty())

        val categories = tools.call(FireflyChatTools.EXPENSES_BY_CATEGORY, args(*period))
        assertTrue(categories["items"]!!.jsonArray.isNotEmpty())

        val history = tools.call(
            FireflyChatTools.INCOME_EXPENSE_HISTORY,
            args("start" to "2026-06-01", "end" to "2026-12-10", "step" to "month"),
        )
        assertTrue(history["series"]!!.jsonArray.isNotEmpty())
    }

    @Test
    fun `a history with more steps than it gets is refused, instead of passing weeks for days`() = runTest {
        suspend fun days(end: String) = tools.call(
            FireflyChatTools.INCOME_EXPENSE_HISTORY,
            args("start" to "2026-11-01", "end" to end, "step" to "day"),
        )
        val november = days("2026-11-30")
        assertTrue(november["error"]!!.jsonPrimitive.content.contains("24 steps of one day"), november.toString())
        assertNull(november["series"])
        assertNull(days("2026-11-24")["error"])
    }

    @Test
    fun `the budgets have what was spent against each limit to its last day`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val asked = mutableListOf<LocalDate?>()
        val asking = object : FireflyRepository by demo {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                asked += limitSpendingFrom
                return demo.budgets(start, end, limitSpendingFrom)
            }
        }
        FireflyChatTools(asking).call(FireflyChatTools.LIST_BUDGETS, args("start" to "2026-10-01", "end" to "2026-12-31"))
        assertEquals(listOf<LocalDate?>(LocalDate.of(2026, 10, 1)), asked, "of every limit in the period")
    }

    @Test
    fun `what is left to spend is told only for a whole calendar month`() = runTest {
        suspend fun left(start: String, end: String) =
            tools.call(FireflyChatTools.GET_SUMMARY, args("start" to start, "end" to end))["left_to_spend"]
        assertNotNull(left("2026-12-01", "2026-12-31"))
        assertNull(left("2026-01-01", "2026-12-31"))
        assertNull(left("2026-12-01", "2026-12-10"))
    }

    @Test
    fun `what is left to spend comes from the limits of that month, not from the view range of the server`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val currency = demo.primaryCurrency()
        val yearly = object : FireflyRepository by demo {
            override suspend fun summary(start: LocalDate, end: LocalDate): Summary =
                demo.summary(start, end).copy(leftToSpend = listOf(Money(BigDecimal(25000), currency)))

            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                val spent = BigDecimal(7000)
                val limit = BudgetLimit("1", "1", start, end, BigDecimal(10000), currency, spent, period = null)
                return listOf(demo.budgets(start, end).first().copy(spentBothWays = null, limits = listOf(limit), spent = listOf(Money(spent, currency))))
            }
        }
        val left = FireflyChatTools(yearly) { LocalDate.of(2026, 12, 10) }
            .call(FireflyChatTools.GET_SUMMARY, args("start" to "2026-11-01", "end" to "2026-11-30"))["left_to_spend"]
        assertEquals("3000", left!!.jsonArray.single().jsonObject["amount"]!!.jsonPrimitive.content)
    }

    @Test
    fun `what is left to spend is asked for once or twice, however short the limits are`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val currency = demo.primaryCurrency()
        val asked = mutableListOf<String>()
        val daily = object : FireflyRepository by demo {
            override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
                asked += "$start $end"
                val limits = (1..20).map { LocalDate.of(2026, 12, it) }.filter { !it.isBefore(start) && !it.isAfter(end) }
                    .map { BudgetLimit("$it", "1", it, it, BigDecimal(200), currency, spent = BigDecimal.ZERO, period = null) }
                val spent = listOf(Money(BigDecimal(150 * limits.size), currency))
                return listOf(demo.budgets(start, end).first().copy(spentBothWays = null, limits = limits, spent = spent))
            }
        }
        suspend fun left(today: LocalDate) = FireflyChatTools(daily) { today }
            .call(FireflyChatTools.GET_SUMMARY, args("start" to "2026-12-01", "end" to "2026-12-31"))["left_to_spend"]!!
            .jsonArray.single().jsonObject["amount"]!!.jsonPrimitive.content
        assertEquals("50", left(LocalDate.of(2026, 12, 20)))
        assertEquals(listOf("2026-12-01 2026-12-31", "2026-12-20 2026-12-20"), asked)
        asked.clear()
        assertEquals("1000", left(LocalDate.of(2027, 1, 5)))
        assertEquals(listOf("2026-12-01 2026-12-31", "2026-12-01 2026-12-20"), asked)
    }

    @Test
    fun `a long list says how much of it is left out`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val currency = demo.primaryCurrency()
        val many = object : FireflyRepository by demo {
            override suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> =
                (0 until 103).map { NamedAmount("$it", "C$it", BigDecimal(if (it < 100) 200 else 5), currency) }
        }
        val result = FireflyChatTools(many)
            .call(FireflyChatTools.EXPENSES_BY_CATEGORY, args("start" to "2026-12-01", "end" to "2026-12-31"))
        assertEquals(103, result["total_count"]!!.jsonPrimitive.int)
        assertEquals(100, result["items"]!!.jsonArray.size)
        val rest = result["sum_of_items_not_listed"]!!.jsonArray.single().jsonObject
        assertEquals("15", rest["amount"]!!.jsonPrimitive.content)
    }

    @Test
    fun `transactions come in pages without ids and notes`() = runTest {
        val page = tools.call(
            FireflyChatTools.LIST_TRANSACTIONS,
            args("start" to "2026-11-01", "end" to "2026-12-10", "type" to "withdrawal"),
        )
        assertEquals(1, page["page"]!!.jsonPrimitive.int)
        val transactions = page["transactions"]!!.jsonArray
        assertTrue(transactions.isNotEmpty())
        transactions.forEach { assertEquals("withdrawal", it.jsonObject["type"]!!.jsonPrimitive.content) }
        val text = page.toString()
        assertFalse(text.contains("notes"))
        assertFalse(text.contains("\"id\""))
    }

    @Test
    fun `account numbers and IBANs in descriptions and names are masked, other numbers stay`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        // What a bank import leaves behind: the account number in the description, an IBAN as the payee's name.
        val imported = object : FireflyRepository by demo {
            override suspend fun transactions(
                page: Int,
                type: TransactionListType,
                start: LocalDate?,
                end: LocalDate?,
            ): Page<TransactionGroup> {
                val real = demo.transactions(page, type, start, end)
                return real.copy(
                    items = real.items.map { group ->
                        group.copy(
                            title = "Na 19-2000145399/0800",
                            splits = group.splits.map {
                                it.copy(
                                    description = "Platba na 19-2000145399/0800 VS 1234567890",
                                    sourceName = "Běžný účet 2000145399/0800",
                                    destinationName = "CZ65 0800 0000 1920 0014 5399",
                                )
                            },
                        )
                    },
                )
            }
        }
        val page = FireflyChatTools(imported, localSearch = true).call(
            FireflyChatTools.LIST_TRANSACTIONS,
            args("start" to "2026-11-01", "end" to "2026-12-10"),
        )
        val first = page["transactions"]!!.jsonArray[0].jsonObject
        assertEquals("Platba na [účet] VS 1234567890", first["description"]!!.jsonPrimitive.content)
        assertEquals("Běžný účet [účet]", first["from"]!!.jsonPrimitive.content)
        assertEquals("[IBAN]", first["to"]!!.jsonPrimitive.content)
        val text = page.toString()
        listOf("2000145399", "1920 0014", "/0800").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `search uses the query and refuses an empty one`() = runTest {
        val found = tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to "type:deposit"))
        val transactions = found["transactions"]!!.jsonArray
        assertTrue(transactions.isNotEmpty())
        transactions.forEach { assertEquals("deposit", it.jsonObject["type"]!!.jsonPrimitive.content) }

        assertNotNull(tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to "  "))["error"])
    }

    @Test
    fun `search refuses operators that could probe notes or account numbers`() = runTest {
        listOf(
            "notes_contains:pin",
            "NOTES_CONTAINS:pin",
            "albert -notes:pin",
            "(account_nr_is:123)",
            "external_id:abc",
        ).forEach { query ->
            val result = tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to query))
            assertNotNull(result["error"], query)
            assertNull(result["transactions"], query)
        }
        assertNull(tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to "Type:deposit amount_more:100"))["error"])
        assertNull(tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to "currency_is:EUR"))["error"])
    }

    @Test
    fun `every operator of the app's own search that is not described is refused`() = runTest {
        assertTrue(DemoSearch.OPERATORS.keys.containsAll(FireflyChatTools.SEARCH_OPERATORS))
        for (operator in DemoSearch.OPERATORS.keys - FireflyChatTools.SEARCH_OPERATORS) {
            for (query in listOf("$operator:a", "-$operator:\"a\"", "x $operator: a")) {
                assertNotNull(tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to query))["error"], query)
            }
        }
    }

    @Test
    fun `the search tool describes the same syntax for every source`() {
        fun description(localSearch: Boolean) = FireflyChatTools(unsupported<FireflyRepository>(), localSearch).tools
            .single { it.name == FireflyChatTools.SEARCH_TRANSACTIONS }.description
        val server = description(localSearch = false)
        val local = description(localSearch = true)
        assertEquals(server.substringAfter("at a time. "), local.substringAfter("at a time. "))
        assertTrue(server.contains("Plain words search the description;"), server)
        assertFalse(local.contains("Firefly"), local)
        for (operator in FireflyChatTools.SEARCH_OPERATORS - "transaction_type") assertTrue(local.contains("$operator:"), operator)
    }

    @Test
    fun `the operators a server knows work on the demo data too`() = runTest {
        suspend fun search(query: String) = tools.call(FireflyChatTools.SEARCH_TRANSACTIONS, args("query" to query))
            .also { assertNull(it["error"], query) }["transactions"]!!.jsonArray.map { it.jsonObject }
        fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content
        val euros = search("currency_is:EUR")
        assertTrue(euros.isNotEmpty() && euros.all { it.text("currency") == "EUR" || it.text("foreign_currency") == "EUR" }, "$euros")
        val expenses = search("type:withdrawal has_any_tag:true")
        assertTrue(expenses.isNotEmpty() && expenses.all { it["tags"] != null }, "$expenses")
        val negated = search("type:withdrawal -category_is:Potraviny")
        assertTrue(negated.isNotEmpty() && negated.none { it.text("category") == "Potraviny" }, "$negated")
    }

    @Test
    fun `failures that can happen without a server do not speak of one`() = runTest {
        for (failure in listOf(
            FireflyException.NotFound(),
            FireflyException.Validation("x", emptyMap()),
            FireflyException.LocalData(FireflyException.LocalData.Reason.UNREADABLE),
        )) {
            val failing = object : FireflyRepository by unsupported<FireflyRepository>() {
                override val changes: SharedFlow<Unit> = MutableSharedFlow()
                override suspend fun summary(start: LocalDate, end: LocalDate): Summary = throw failure
            }
            val error = FireflyChatTools(failing, localSearch = true)
                .call(FireflyChatTools.GET_SUMMARY, args("start" to "2026-12-01", "end" to "2026-12-10"))["error"]!!.jsonPrimitive.content
            assertFalse(error.contains("Firefly") || error.contains("server"), error)
        }
    }

    @Test
    fun `a failure is described without the exception's message`() = runTest {
        val failing = object : FireflyRepository by unsupported<FireflyRepository>() {
            override val changes: SharedFlow<Unit> = MutableSharedFlow()
            override suspend fun summary(start: LocalDate, end: LocalDate): Summary =
                throw FireflyException.Network(IOException("Failed to connect to /192.168.0.107:30105"))
        }
        val result = FireflyChatTools(failing).call(FireflyChatTools.GET_SUMMARY, args("start" to "2026-12-01", "end" to "2026-12-10"))
        val error = result["error"]!!.jsonPrimitive.content
        assertTrue(error.contains("network"), error)
        assertFalse(error.contains("192.168"), error)
        assertFalse(error.contains("30105"), error)
    }

    @Test
    fun `bad arguments and unknown tools come back as errors, not exceptions`() = runTest {
        assertNotNull(tools.call(FireflyChatTools.GET_SUMMARY, args("start" to "yesterday", "end" to "2026-12-10"))["error"])
        assertNotNull(tools.call(FireflyChatTools.GET_SUMMARY, args("start" to "2026-12-10", "end" to "2026-12-01"))["error"])
        assertNotNull(tools.call(FireflyChatTools.GET_SUMMARY, args("end" to "2026-12-01"))["error"])
        assertNotNull(tools.call(FireflyChatTools.LIST_ACCOUNTS, args("type" to "cash"))["error"])
        assertNotNull(
            tools.call(FireflyChatTools.LIST_TRANSACTIONS, args("start" to "2026-12-01", "end" to "2026-12-10", "page" to 0))["error"],
        )
        assertNotNull(tools.call("delete_everything", args())["error"])
    }

    @Test
    fun `a rent sent before the month is paid, as on the subscriptions screen`() = runTest {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val rent = Subscription(
            id = "1", name = "Nájem", currency = demo.primaryCurrency(), amountMin = BigDecimal(12000), amountMax = BigDecimal(12000),
            date = LocalDate.of(2026, 1, 1), endDate = null, repeatFrequency = "monthly", skip = 0, active = true,
            payDates = listOf(LocalDate.of(2026, 11, 1)), paidDates = emptyList(), nextExpectedMatch = null, notes = null, groupTitle = null,
        )
        val server = object : FireflyRepository by demo {
            override suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription> {
                val paid = listOf("2026-08-31", "2026-09-30", "2026-10-30").map(LocalDate::parse).filter { it in start..end }
                return listOf(rent, rent.copy(active = false)).map { s -> s.copy(paidDates = paid.map { PaidDate("7", "7", it) }) }
            }
        }
        suspend fun ask(start: String, end: String) = FireflyChatTools(server) { LocalDate.of(2026, 11, 10) }
            .call(FireflyChatTools.LIST_SUBSCRIPTIONS, args("start" to start, "end" to end))["subscriptions"]!!.jsonArray.map { sub ->
                listOf("expected_in_period", "paid_in_period", "paid_outside_for_period", "next_expected").map { sub.jsonObject[it]?.toString()?.replace("\"", "") }
            }
        val (november, off) = ask("2026-11-01", "2026-11-30")
        assertEquals(listOf("[]", "[]", "[2026-10-30]", "2026-12-01"), november)
        assertEquals(listOf("[]", null), listOf(off.first(), off.last()))
        assertEquals(listOf("[]", "[2026-10-30]", "[2026-09-30]", "2026-12-01"), ask("2026-10-01", "2026-10-31").first())
        assertEquals(listOf("[2026-12-01]", "[]", null, "2026-12-01"), ask("2026-12-01", "2026-12-31").first())
    }

    @Test
    fun `other lists answer`() = runTest {
        val period = arrayOf("start" to "2026-12-01", "end" to "2026-12-31")
        assertNotNull(tools.call(FireflyChatTools.LIST_BUDGETS, args(*period))["budgets"])
        assertNotNull(tools.call(FireflyChatTools.LIST_CATEGORIES, args(*period))["categories"])
        assertNotNull(tools.call(FireflyChatTools.LIST_SUBSCRIPTIONS, args(*period))["subscriptions"])
        assertNotNull(tools.call(FireflyChatTools.LIST_PIGGY_BANKS, args())["piggy_banks"])
        assertNotNull(tools.call(FireflyChatTools.LIST_TAGS, args())["tags"])
        assertNotNull(tools.call(FireflyChatTools.EXPENSES_BY_BUDGET, args(*period))["items"])
    }
}

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T
