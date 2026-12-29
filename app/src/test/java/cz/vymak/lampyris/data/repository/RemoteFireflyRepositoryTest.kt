package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.ai.FireflyChatTools
import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.Fixtures
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.notifications.budgetAlerts
import cz.vymak.lampyris.ui.budgets.budgetLimitInfo
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteFireflyRepositoryTest {

    private lateinit var server: MockWebServer
    private val settings = FakeSettings()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        // A sub-path installation: every request must go to /firefly/api/v1/<relative path>.
        settings.current = Credentials(server.url("/firefly").toString().trimEnd('/'), "test-token")
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun repository(today: LocalDate = LocalDate.of(2026, 12, 10)) = RemoteFireflyRepository(
        settings = settings,
        apiFactory = { credentials -> ApiClientFactory.create(credentials, enableHttpLogging = false) },
        clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
        // What a server that converts sends, and the question itself, is in PrimaryConversionTest.
        conversion = PrimaryConversion({ 0 }) { false },
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/vnd.api+json")
        .setBody(body)

    private fun fixture(name: String, code: Int = 200): MockResponse = json(Fixtures.read(name), code)

    private fun take(): RecordedRequest =
        server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("No request reached the server")

    private fun route(handler: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
        }
    }

    private fun RecordedRequest.endpoint(): String =
        requestUrl!!.encodedPath.removePrefix("/firefly/api/v1/")

    private fun RecordedRequest.query(name: String): String? = requestUrl!!.queryParameter(name)

    private fun RecordedRequest.jsonBody(): JsonObject = FireflyJson.parseToJsonElement(body.readUtf8()).jsonObject

    private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.content

    private suspend fun <T : Throwable> expectThrows(type: Class<T>, block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (type.isInstance(e)) return type.cast(e)
            throw AssertionError("Expected ${type.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${type.simpleName} but nothing was thrown")
    }

    /** Subscribes to [RemoteFireflyRepository.changes] before a write; true once an emission arrived. */
    private fun TestScope.watchChanges(repository: RemoteFireflyRepository) =
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { repository.changes.first() }

    private val date = OffsetDateTime.of(2026, 12, 10, 14, 35, 0, 0, ZoneOffset.ofHours(1))

    // ---- Accounts and headers ----

    @Test
    fun `accounts without a net worth value count, those left out do not`() = runTest {
        val left = Fixtures.read("accounts_asset_page2.json").replace("\"include_net_worth\": true", "\"include_net_worth\": false")
        val exports = java.util.concurrent.atomic.AtomicInteger()
        var value = ""
        route { request ->
            when {
                request.endpoint() == "data/export/accounts" -> {
                    exports.incrementAndGet()
                    MockResponse().setHeader("Content-Type", "application/octet-stream").setBody("account_id,in_net_worth\n1,1\n3,$value\n")
                }
                request.query("page") == "2" -> json(left)
                else -> fixture("accounts_asset_page1.json")
            }
        }
        val repository = repository()
        assertTrue(repository.accounts(AccountListType.ASSET).all { it.includeInNetWorth })
        repository.accounts(AccountListType.ASSET)
        assertEquals(1, exports.get(), "the answer is kept")

        value = "0"
        val other = repository()
        assertEquals(listOf("3"), other.accounts(AccountListType.ASSET).filterNot { it.includeInNetWorth }.map { it.id })
        assertEquals(2, exports.get())
    }

    @Test
    fun `accounts load every page through the sub-path with auth headers`() = runTest {
        server.enqueue(fixture("accounts_asset_page1.json"))
        server.enqueue(fixture("accounts_asset_page2.json"))

        val accounts = repository().accounts(AccountListType.ASSET)

        assertEquals(listOf("1", "2", "3"), accounts.map { it.id })
        val first = take()
        assertEquals("GET", first.method)
        assertEquals("/firefly/api/v1/accounts", first.requestUrl!!.encodedPath)
        assertEquals("asset", first.query("type"))
        assertEquals("1", first.query("page"))
        assertEquals("50", first.query("limit"))
        assertEquals("Bearer test-token", first.getHeader("Authorization"))
        assertEquals("application/json", first.getHeader("Accept"))
        val second = take()
        assertEquals("2", second.query("page"))
        assertEquals("asset", second.query("type")) // rebuilt from our own parameters, not links.next
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `all accounts hide system accounts`() = runTest {
        server.enqueue(fixture("accounts_all.json"))
        val accounts = repository().accounts(AccountListType.ALL)
        assertEquals(listOf("1", "10", "11", "12", "16"), accounts.map { it.id })
        assertEquals("all", take().query("type"))
    }

    @Test
    fun `not configured without credentials and no request is made`() = runTest {
        settings.current = null
        expectThrows(FireflyException.NotConfigured::class.java) { repository().accounts(AccountListType.ASSET) }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the client is rebuilt when the credentials change`() = runTest {
        server.enqueue(fixture("account_single.json"))
        server.enqueue(fixture("account_single.json"))
        val repository = repository()
        repository.account("1")
        settings.current = settings.current!!.copy(token = "another-token")
        repository.account("1")
        assertEquals("Bearer test-token", take().getHeader("Authorization"))
        val second = take()
        assertEquals("Bearer another-token", second.getHeader("Authorization"))
        assertEquals("accounts/1", second.endpoint())
    }

    @Test
    fun `custom headers go with every request and a change rebuilds the client`() = runTest {
        server.enqueue(fixture("account_single.json"))
        server.enqueue(fixture("account_single.json"))
        val repository = repository()
        settings.current = settings.current!!.copy(headers = listOf(HttpHeader("CF-Access-Client-Id", "abc.access")))
        repository.account("1")
        settings.current = settings.current!!.copy(headers = emptyList())
        repository.account("1")
        val first = take()
        assertEquals("abc.access", first.getHeader("CF-Access-Client-Id"))
        assertEquals("Bearer test-token", first.getHeader("Authorization"))
        assertNull(take().getHeader("CF-Access-Client-Id"))
    }

    @Test
    fun `credentials never print the token or header values`() {
        val text = Credentials("https://f.example", "secret-token", listOf(HttpHeader("CF-Access-Client-Secret", "s3cret"))).toString()
        assertFalse(text.contains("secret-token"))
        assertFalse(text.contains("s3cret"))
        assertTrue(text.contains("CF-Access-Client-Secret"))
    }

    // ---- Errors ----

    @Test
    fun `http errors map to typed exceptions`() = runTest {
        val repository = repository()
        server.enqueue(fixture("error_401.json", 401))
        expectThrows(FireflyException.Unauthorized::class.java) { repository.account("1") }

        server.enqueue(fixture("error_404.json", 404))
        expectThrows(FireflyException.NotFound::class.java) { repository.transaction("999") }

        server.enqueue(json("""{"message":"Internal Firefly III Exception: boom","exception":"UndisclosedException"}""", 500))
        val server500 = expectThrows(FireflyException.Server::class.java) { repository.transaction("1") }
        assertEquals(500, server500.code)
    }

    @Test
    fun `422 bodies of both shapes become validation errors`() = runTest {
        val repository = repository()
        server.enqueue(fixture("error_422_laravel.json", 422))
        val laravel = expectThrows(FireflyException.Validation::class.java) { repository.createTransaction(simpleDraft()) }
        assertEquals(listOf("The amount must be more than zero."), laravel.fieldErrors["transactions.0.amount"])

        server.enqueue(fixture("error_422_firefly.json", 422))
        val firefly = expectThrows(FireflyException.Validation::class.java) { repository.createTransaction(simpleDraft()) }
        assertEquals(listOf("Field is invalid"), firefly.fieldErrors["field"])
    }

    @Test
    fun `redirects and html pages are not the firefly api`() = runTest {
        val repository = repository()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://auth.example.com/?rd=x"))
        val redirect = expectThrows(FireflyException.NotFireflyApi::class.java) { repository.accounts(AccountListType.ASSET) }
        assertEquals(302, redirect.code)

        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html><body>Login</body></html>"))
        val html = expectThrows(FireflyException.NotFireflyApi::class.java) { repository.accounts(AccountListType.ASSET) }
        assertEquals(200, html.code)
        assertEquals(2, server.requestCount) // the redirect was not followed
    }

    // ---- Transactions ----

    private fun simpleDraft(type: TransactionType = TransactionType.WITHDRAWAL) = TransactionDraft(
        type = type,
        splits = listOf(SplitDraft(date = date, amount = BigDecimal("123.45"), description = "Rohlíky", sourceId = "1", destinationName = "Pekárna U Rohu")),
    )

    @Test
    fun `transaction list always sends a type and dedupes groups of a page`() = runTest {
        val repository = repository()
        server.enqueue(fixture("transactions_page.json"))
        server.enqueue(fixture("transactions_page.json"))

        val page = repository.transactions(page = 1, start = LocalDate.of(2026, 12, 1), end = LocalDate.of(2026, 12, 31))
        assertEquals(listOf("501", "502", "503", "504"), page.items.map { it.id })
        assertTrue(page.hasMore)
        val first = take()
        assertEquals("transactions", first.endpoint())
        // Without a type v6.7.25 answers with an empty list; "all" would add opening balances and reconciliations.
        assertEquals("default", first.query("type"))
        assertEquals("2026-12-01", first.query("start"))
        assertEquals("2026-12-31", first.query("end"))

        repository.transactions(page = 2, type = TransactionListType.WITHDRAWAL)
        val second = take()
        assertEquals("withdrawal", second.query("type"))
        assertEquals("2", second.query("page"))
        assertNull(second.query("start"))
        assertNull(second.query("end"))
    }

    /** Since v6.7.25 the list refuses one date alone, a day to the same day and an end before the start (HTTP 422). */
    @Test
    fun `transaction list sends dates only as a strict pair`() = runTest {
        val repository = repository()
        val from = LocalDate.of(2026, 12, 1)
        val until = LocalDate.of(2026, 12, 10)
        suspend fun sent(start: LocalDate?, end: LocalDate?): Pair<String?, String?> {
            server.enqueue(fixture("transactions_page.json"))
            repository.transactions(page = 1, start = start, end = end)
            return take().let { it.query("start") to it.query("end") }
        }
        assertEquals("2026-12-01" to "2026-12-10", sent(from, until))
        assertEquals("2026-12-01" to "2026-12-10", sent(until, from))
        assertEquals("2026-12-01" to "2038-01-16", sent(from, null))
        assertEquals("1970-01-03" to "2026-12-10", sent(null, until))
        assertEquals("2026-11-30" to "2026-12-01", sent(from, from))
    }

    @Test
    fun `a single day of the transaction list ends at the first transaction of the day before`() = runTest {
        val repository = repository()
        val day = LocalDate.of(2026, 12, 10)
        fun answer(page: Int, vararg dates: String) = json(
            dates.withIndex().joinToString(",", prefix = "{\"data\":[", postfix = "],\"meta\":{\"pagination\":" +
                "{\"total\":120,\"count\":50,\"per_page\":50,\"current_page\":$page,\"total_pages\":3}}}") { (index, date) ->
                ticketData("$page$index", OffsetDateTime.now(), OffsetDateTime.parse(date))
            },
        )
        server.enqueue(answer(1, "2026-12-10T18:00:00+01:00", "2026-12-10T00:00:00+01:00"))
        val first = repository.transactions(page = 1, start = day, end = day)
        assertEquals(listOf("10", "11"), first.items.map { it.id })
        assertTrue(first.hasMore)

        server.enqueue(answer(2, "2026-12-10T00:00:00+01:00", "2026-12-09T23:59:59+01:00"))
        val second = repository.transactions(page = 2, start = day, end = day)
        assertEquals(listOf("20"), second.items.map { it.id })
        assertFalse(second.hasMore)
        assertEquals(51, second.total)
    }

    @Test
    fun `account transactions send dates only as a strict pair and no type filter`() = runTest {
        val repository = repository()
        repeat(5) { server.enqueue(fixture("transactions_page.json")) }

        repository.accountTransactions("1", 1, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10))
        repository.accountTransactions("1", 2, LocalDate.of(2026, 12, 1), null)
        repository.accountTransactions("1", 2, null, LocalDate.of(2026, 12, 10))
        repository.accountTransactions("1", 1)
        val full = repository.accountTransactions("1", 1, null, null)

        val both = take()
        assertEquals("accounts/1/transactions", both.endpoint())
        assertEquals("2026-12-01", both.query("start"))
        assertEquals("2026-12-10", both.query("end"))
        assertNull(both.query("types"))
        assertNull(both.query("type"))
        // A missing bound is open-ended (the API's date window), not "no filter at all".
        val fromOnly = take()
        assertEquals("2026-12-01", fromOnly.query("start"))
        assertEquals("2038-01-16", fromOnly.query("end"))
        val toOnly = take()
        assertEquals("1970-01-03", toOnly.query("start"))
        assertEquals("2026-12-10", toOnly.query("end"))
        val none = take()
        assertNull(none.query("start"))
        assertNull(none.query("end"))
        take()

        // A single day is requested as day..day+1 and the splits of the next day are dropped again.
        val day = full.items[0].date.toLocalDate()
        server.enqueue(fixture("transactions_page.json"))
        val sameDay = repository.accountTransactions("1", 1, day, day)
        val request = take()
        assertEquals(day.toString(), request.query("start"))
        assertEquals(day.plusDays(1).toString(), request.query("end"))
        assertTrue(sameDay.items.isNotEmpty())
        assertTrue(sameDay.items.all { group -> group.splits.all { it.date.toLocalDate() == day } })
        assertEquals(full.items.count { group -> group.splits.any { it.date.toLocalDate() == day } }, sameDay.items.size)
    }

    @Test
    fun `search passes the query and maps a server error to an invalid query`() = runTest {
        val repository = repository()
        server.enqueue(fixture("transactions_page.json"))
        val query = "\"rohlík\" amount_more:100"
        repository.searchTransactions(query, 1)
        val request = take()
        assertEquals("search/transactions", request.endpoint())
        assertEquals(query, request.query("query"))

        server.enqueue(json("""{"message":"Internal Firefly III Exception: parse","exception":"UndisclosedException"}""", 500))
        val error = expectThrows(FireflyException.Validation::class.java) { repository.searchTransactions("amount_more:", 1) }
        assertTrue(error.fieldErrors.containsKey("query"))
    }

    @Test
    fun `create posts the documented body and emits a change`() = runTest {
        val repository = repository()
        server.enqueue(fixture("transaction_single.json"))
        val changed = watchChanges(repository)
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            groupTitle = "",
            splits = listOf(
                SplitDraft(date = date, amount = BigDecimal("300.00"), description = "Jídlo", sourceId = "1",
                    destinationName = "Obchod", budgetId = "3", categoryName = "Potraviny"),
                SplitDraft(date = date, amount = BigDecimal("150.5"), description = "Drogerie", sourceId = "1",
                    destinationName = "Obchod"),
            ),
        )

        val group = repository.createTransaction(draft)

        assertEquals("502", group.id)
        assertEquals(2, group.splits.size)
        val request = take()
        assertEquals("POST", request.method)
        assertEquals("transactions", request.endpoint())
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("application/json", request.getHeader("Accept"))
        val body = request.jsonBody()
        assertEquals("Jídlo", body.str("group_title"))
        assertEquals("false", body.str("error_if_duplicate_hash"))
        val splits = body.getValue("transactions").jsonArray
        val first = splits[0].jsonObject
        assertEquals("300.00", first.str("amount"))
        assertTrue((first["amount"] as JsonPrimitive).isString)
        assertEquals("3", first.str("budget_id"))
        assertEquals("2026-12-10T14:35:00+01:00", first.str("date"))
        assertFalse(first.containsKey("reconciled"))
        assertFalse(first.containsKey("currency_code"))
        assertEquals("150.5", splits[1].jsonObject.str("amount"))

        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `create retry after an unknown outcome resends the same body with duplicate detection`() = runTest {
        val repository = repository()
        server.enqueue(json("""{"message":"Internal Firefly III Exception: boom","exception":"UndisclosedException"}""", 500))
        expectThrows(FireflyException.Server::class.java) { repository.createTransaction(simpleDraft()) }
        val first = take().jsonBody()
        assertEquals("false", first.str("error_if_duplicate_hash"))

        // The first attempt was stored after all: the server reports the retry as its duplicate.
        server.enqueue(
            json(
                """{"message":"Duplicate of transaction #502.","errors":{"transactions.0.description":["Duplicate of transaction #502."]}}""",
                422,
            ),
        )
        server.enqueue(json(ticket("502", OffsetDateTime.now())))
        val changed = watchChanges(repository)
        val group = repository.createTransaction(simpleDraft())

        assertEquals("502", group.id)
        val retry = take().jsonBody()
        assertEquals("true", retry.str("error_if_duplicate_hash"))
        assertEquals(first.getValue("transactions"), retry.getValue("transactions"))
        val get = take()
        assertEquals("GET", get.method)
        assertEquals("transactions/502", get.endpoint())
        advanceUntilIdle()
        assertTrue(changed.isCompleted)

        // Resolved: the next identical create is a new, deliberate one.
        server.enqueue(fixture("transaction_single.json"))
        repository.createTransaction(simpleDraft())
        assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))
    }

    /** simpleDraft() as the server stored it at [createdAt]. */
    private fun ticketData(id: String, createdAt: OffsetDateTime, date: OffsetDateTime = this.date) = """{"type":"transactions","id":"$id","attributes":{
        "created_at":"$createdAt","group_title":null,"transactions":[${
        simpleDraft().splits.joinToString(",") { split ->
            """{"transaction_journal_id":"${id}1","type":"withdrawal","date":"$date","amount":"${split.amount.toPlainString()}",
            "description":"x","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2,"source_id":"${split.sourceId}",
            "source_name":"Běžný účet","source_type":"Asset account","destination_id":"${split.destinationId ?: "10"}",
            "destination_name":"Obchod","destination_type":"Expense account"}"""
        }
    }]}}"""

    private fun ticket(id: String, createdAt: OffsetDateTime) = """{"data":${ticketData(id, createdAt)}}"""

    private fun listOfTickets(vararg data: String) = """{"data":[${data.joinToString(",")}],"meta":{"pagination":
        {"total":${data.size},"count":${data.size},"per_page":50,"current_page":1,"total_pages":1}}}"""

    private fun duplicateOf(id: String) = json(
        """{"message":"Duplicate of transaction #$id.","errors":{"transactions.0.description":["Duplicate of transaction #$id."]}}""",
        422,
    )

    /** Two equal tickets of one day: the server takes the second one for a duplicate of the first. */
    @Test
    fun `an older equal transaction does not pass for the lost one`() = runTest {
        val repository = repository()
        val yesterday = OffsetDateTime.now().minusDays(1)
        server.enqueue(json("""{"message":"boom"}""", 500))
        expectThrows(FireflyException.Server::class.java) { repository.createTransaction(simpleDraft()) }
        take()
        // The first attempt never arrived: only the older one is there, so this one is created.
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", yesterday)))
        server.enqueue(json(listOfTickets(ticketData("500", yesterday))))
        server.enqueue(json(ticket("510", OffsetDateTime.now())))
        assertEquals("510", repository.createTransaction(simpleDraft()).id)
        assertEquals("true", take().jsonBody().str("error_if_duplicate_hash"))
        assertEquals("transactions/500", take().endpoint())
        // Without a type v6.7.25 lists nothing, and the stored transaction would be created a second time.
        assertEquals("transactions" to "default", take().let { it.endpoint() to it.query("type") })
        assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))

        // It was stored after all: found next to the older one, nothing is created.
        server.enqueue(json("""{"message":"boom"}""", 500))
        expectThrows(FireflyException.Server::class.java) { repository.createTransaction(simpleDraft()) }
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", yesterday)))
        server.enqueue(json(listOfTickets(ticketData("500", yesterday), ticketData("511", OffsetDateTime.now()))))
        assertEquals("511", repository.createTransaction(simpleDraft()).id)
    }

    /** The first of two equal tickets was deleted again; the server still names it, although nobody can read it. */
    @Test
    fun `a deleted equal transaction does not hide the lost one`() = runTest {
        val repository = repository()
        suspend fun loseAnswer() {
            server.enqueue(json("""{"message":"boom"}""", 500))
            expectThrows(FireflyException.Server::class.java) { repository.createTransaction(simpleDraft()) }
            take()
            server.enqueue(duplicateOf("500"))
            server.enqueue(fixture("error_404.json", 404))
        }
        loseAnswer()
        server.enqueue(json(listOfTickets(ticketData("511", OffsetDateTime.now()))))
        assertEquals("511", repository.createTransaction(simpleDraft()).id)
        repeat(2) { take() }
        val list = take()
        assertEquals(listOf("2026-12-09", "2026-12-11"), listOf(list.query("start"), list.query("end")))

        // Neither one at another time of the day, nor one of another amount.
        loseAnswer()
        val later = ticketData("512", OffsetDateTime.now()).replace("$date", "${date.plusHours(1)}")
        val dearer = ticketData("513", OffsetDateTime.now()).replace("123.45", "124.45")
        server.enqueue(json(listOfTickets(later, dearer)))
        server.enqueue(json(ticket("514", OffsetDateTime.now())))
        assertEquals("514", repository.createTransaction(simpleDraft()).id)
        repeat(3) { take() }
        assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))
    }

    /** A ticket copied right after it was stored: the copy never reached the server, and the original is not the copy. */
    @Test
    fun `a transaction the server has confirmed does not pass for a lost one`() = runTest {
        val repository = repository()
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        repository.createTransaction(simpleDraft())
        take()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        expectThrows(FireflyException.Network::class.java) { repository.createTransaction(simpleDraft()) }
        take()
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        server.enqueue(json(listOfTickets(ticketData("500", OffsetDateTime.now()))))
        server.enqueue(json(ticket("501", OffsetDateTime.now())))
        assertEquals("501", repository.createTransaction(simpleDraft()).id)
    }

    /** The server compares split by split: the first one alone was stored before the second was added. */
    @Test
    fun `a transaction with fewer splits does not pass for the lost one`() = runTest {
        val repository = repository()
        val draft = simpleDraft().let { d -> d.copy(groupTitle = "Nákup", splits = d.splits + d.splits.single().copy(amount = BigDecimal("60"), description = "Další")) }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        expectThrows(FireflyException.Network::class.java) { repository.createTransaction(draft) }
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        server.enqueue(json(listOfTickets(ticketData("500", OffsetDateTime.now()))))
        server.enqueue(fixture("transaction_single.json"))
        assertEquals("502", repository.createTransaction(draft).id)
    }

    /** And one with more: the second split was taken away before the last attempt. */
    @Test
    fun `a transaction with more splits does not pass for the lost one`() = runTest {
        val repository = repository()
        val old = CreateAttempt(settings.current!!.baseUrl, OffsetDateTime.now().toInstant().toEpochMilli(), firstRequest())
        server.enqueue(duplicateOf("502"))
        val both = json(ticket("502", OffsetDateTime.now()).replace(Regex("\"transactions\":\\[(.*)]", RegexOption.DOT_MATCHES_ALL), "\"transactions\":[$1,$1]"))
        server.enqueue(both)
        server.enqueue(json(listOfTickets()))
        server.enqueue(json(ticket("503", OffsetDateTime.now())))
        assertEquals("503", repository.createTransaction(simpleDraft(), old) { }.id)
    }

    /** The equal ticket was confirmed, then its copy was sent without an answer and the process ended. */
    @Test
    fun `an attempt knows the transactions confirmed before it`() = runTest {
        val kept = mutableListOf<CreateAttempt>()
        val before = repository()
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        before.createTransaction(simpleDraft())
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        expectThrows(FireflyException.Network::class.java) { before.createTransaction(simpleDraft(), null) { kept += it } }
        assertEquals(setOf("500"), kept.single().others)

        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        server.enqueue(json(listOfTickets(ticketData("500", OffsetDateTime.now()))))
        server.enqueue(json(ticket("501", OffsetDateTime.now())))
        assertEquals("501", repository().createTransaction(simpleDraft(), kept.single()) { }.id)
    }

    /** A form kept while it was being saved; the save has succeeded, but the form comes back in the same process. */
    @Test
    fun `an attempt that was confirmed is still recognised as the same`() = runTest {
        val kept = mutableListOf<CreateAttempt>()
        val repository = repository()
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        repository.createTransaction(simpleDraft(), null) { kept += it }
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", OffsetDateTime.now())))
        assertEquals("500", repository.createTransaction(simpleDraft(), kept.single()) { }.id)
    }

    @Test
    fun `an attempt kept by its caller is recognised in another process and after other transactions`() = runTest {
        val kept = mutableListOf<CreateAttempt>()
        val repository = repository()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        expectThrows(FireflyException.Network::class.java) { repository.createTransaction(simpleDraft(), earlier = null) { kept += it } }
        val first = take().jsonBody()
        assertEquals("false", first.str("error_if_duplicate_hash"))
        val attempt = kept.single()
        assertEquals(settings.current!!.baseUrl, attempt.server)

        // Another transaction is stored meanwhile, then the process ends.
        server.enqueue(json(ticket("600", OffsetDateTime.now())))
        repository.createTransaction(simpleDraft(TransactionType.DEPOSIT))
        take()

        // The payee it was going to create exists now, so the draft has its id. The request is still the first one.
        val draft = simpleDraft().let { d -> d.copy(splits = d.splits.map { it.copy(destinationId = "77", destinationName = "Pekárna U Rohu") }) }
        server.enqueue(duplicateOf("502"))
        server.enqueue(json(ticket("502", OffsetDateTime.now())))
        assertEquals("502", repository().createTransaction(draft, attempt) { kept += it }.id)
        val again = take().jsonBody()
        assertEquals("true", again.str("error_if_duplicate_hash"))
        assertEquals(first.getValue("transactions"), again.getValue("transactions"))
        assertEquals(1, kept.size, "a repeated attempt is no new one")
    }

    @Test
    fun `an attempt that turns out not to be stored gives way to a new one`() = runTest {
        val kept = mutableListOf<CreateAttempt>()
        val old = CreateAttempt(settings.current!!.baseUrl, OffsetDateTime.now().minusHours(3).toInstant().toEpochMilli(), firstRequest())
        server.enqueue(duplicateOf("500"))
        server.enqueue(json(ticket("500", OffsetDateTime.now().minusDays(1))))
        server.enqueue(json(listOfTickets(ticketData("500", OffsetDateTime.now().minusDays(1)))))
        server.enqueue(json(ticket("510", OffsetDateTime.now())))
        assertEquals("510", repository().createTransaction(simpleDraft(), old) { kept += it }.id)
        assertTrue(kept.single().sentAt > old.sentAt)

        // Nor does one of another server, or one that cannot be read, stand for this input.
        for (foreign in listOf(old.copy(server = "https://elsewhere.test"), old.copy(request = "{not json"), old.copy(request = "{}"))) {
            repeat(server.requestCount) { server.takeRequest(10, TimeUnit.MILLISECONDS) }
            server.enqueue(json(ticket("520", OffsetDateTime.now())))
            assertEquals("520", repository().createTransaction(simpleDraft(), foreign) { kept += it }.id)
            assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))
        }
        assertEquals(4, kept.size)
    }

    /** simpleDraft() as a request. */
    private fun firstRequest(): String = FireflyJson.encodeToString(TransactionWriteRequest.serializer(), WriteRequests.createTransaction(simpleDraft()))

    @Test
    fun `a delete or an update without an answer reloads the lists, a refused one does not`() = runTest {
        val repository = repository()
        val changes = countChanges(repository)
        server.enqueue(json("""{"message":"boom"}""", 502))
        expectThrows(FireflyException.Server::class.java) { repository.deleteTransaction("5") }
        assertEquals(1, changes())
        server.enqueue(json("""{"message":"boom"}""", 504))
        expectThrows(FireflyException.Server::class.java) { repository.updateTransaction("5", simpleDraft()) }
        assertEquals(2, changes())
        server.enqueue(fixture("error_404.json", 404))
        expectThrows(FireflyException.NotFound::class.java) { repository.deleteTransaction("5") }
        assertEquals(3, changes())
        server.enqueue(fixture("error_422_laravel.json", 422))
        expectThrows(FireflyException.Validation::class.java) { repository.updateTransaction("5", simpleDraft()) }
        assertEquals(3, changes())
    }

    @Test
    fun `create retry is only for the same draft and not after a definite rejection`() = runTest {
        val repository = repository()
        server.enqueue(MockResponse().setResponseCode(504).setHeader("Content-Type", "text/html").setBody("<html>Gateway Timeout</html>"))
        expectThrows(FireflyException.NotFireflyApi::class.java) { repository.createTransaction(simpleDraft()) }
        take()

        // Edited form = a different draft: a fresh create.
        server.enqueue(fixture("error_422_laravel.json", 422))
        val edited = simpleDraft().let { d -> d.copy(splits = d.splits.map { it.copy(amount = BigDecimal("124")) }) }
        expectThrows(FireflyException.Validation::class.java) { repository.createTransaction(edited) }
        assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))

        // The unchanged draft is resent with duplicate detection; a 4xx answer to it is definite.
        server.enqueue(fixture("error_422_laravel.json", 422))
        expectThrows(FireflyException.Validation::class.java) { repository.createTransaction(simpleDraft()) }
        assertEquals("true", take().jsonBody().str("error_if_duplicate_hash"))
        server.enqueue(fixture("transaction_single.json"))
        repository.createTransaction(simpleDraft())
        assertEquals("false", take().jsonBody().str("error_if_duplicate_hash"))
    }

    @Test
    fun `deposit never sends a budget`() = runTest {
        server.enqueue(fixture("transaction_single.json"))
        val draft = simpleDraft(TransactionType.DEPOSIT).let { d -> d.copy(splits = d.splits.map { it.copy(budgetId = "3") }) }
        repository().createTransaction(draft)
        val split = take().jsonBody().getValue("transactions").jsonArray[0].jsonObject
        assertEquals("deposit", split.str("type"))
        assertFalse(split.containsKey("budget_id"))
    }

    @Test
    fun `update clears removed values with empty strings`() = runTest {
        server.enqueue(fixture("transaction_single.json"))
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(SplitDraft(journalId = "902", date = date, amount = BigDecimal("320"), description = "Jídlo", sourceId = "1", destinationId = "10")),
        )
        repository().updateTransaction("502", draft)
        val request = take()
        assertEquals("PUT", request.method)
        assertEquals("transactions/502", request.endpoint())
        val body = request.jsonBody()
        assertFalse(body.containsKey("error_if_duplicate_hash"))
        val split = body.getValue("transactions").jsonArray[0].jsonObject
        assertEquals("902", split.str("transaction_journal_id"))
        assertEquals("", split.str("category_name"))
        assertEquals("", split.str("budget_id"))
        assertEquals("", split.str("notes"))
        assertEquals("", split.str("bill_id"))
        assertEquals(JsonArray(emptyList()), split["tags"])
        assertEquals("0", split.str("foreign_amount"))
    }

    @Test
    fun `update reports splits the server silently skipped`() = runTest {
        // transaction_single.json holds 2 splits; the draft sends 3 (one new split the server did not store).
        server.enqueue(fixture("transaction_single.json"))
        val split = SplitDraft(journalId = "902", date = date, amount = BigDecimal("320"), description = "Jídlo", sourceId = "1", destinationId = "10")
        val draft = TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            groupTitle = "Nákup",
            splits = listOf(split, split.copy(journalId = "903"), split.copy(journalId = null, destinationName = "Neznámý")),
        )
        val repository = repository()
        val changed = watchChanges(repository)
        val error = expectThrows(FireflyException.Validation::class.java) { repository.updateTransaction("502", draft) }
        assertTrue(error.fieldErrors.containsKey("transactions"))
        assertTrue(error.message!!.contains("2 z 3"), error.message)
        advanceUntilIdle()
        assertTrue(changed.isCompleted) // the rest was stored: screens must reload
    }

    @Test
    fun `writes are one-shot so OkHttp never re-sends them by itself`() {
        server.enqueue(json("{}"))
        server.enqueue(json("{}"))
        val seen = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Boolean?>>())
        val client = ApiClientFactory.createClient("test-token", enableHttpLogging = false).newBuilder()
            .addNetworkInterceptor { chain ->
                seen += chain.request().method to chain.request().body?.isOneShot()
                chain.proceed(chain.request())
            }
            .build()
        val url = server.url("/firefly/api/v1/transactions")
        client.newCall(okhttp3.Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaType())).build()).execute().close()
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().close()
        assertEquals(listOf("POST" to true, "GET" to null), seen.toList())
        // Retries stay on for failures before anything is sent (and for reads).
        assertTrue(client.retryOnConnectionFailure)
    }

    @Test
    fun `delete accepts 204 with the write headers and emits a change`() = runTest {
        val repository = repository()
        server.enqueue(MockResponse().setResponseCode(204))
        val changed = watchChanges(repository)

        repository.deleteTransaction("502")

        val request = take()
        assertEquals("DELETE", request.method)
        assertEquals("transactions/502", request.endpoint())
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals("application/json", request.getHeader("Content-Type"))
        advanceUntilIdle()
        assertTrue(changed.isCompleted)

        server.enqueue(fixture("error_404.json", 404))
        expectThrows(FireflyException.NotFound::class.java) { repository.deleteTransaction("502") }
    }

    // ---- Bulk edits ----

    /** A group with one split per entry of [splits] (journal id to further JSON fields). */
    private fun groupJson(id: String, vararg splits: Pair<String, String>, title: String? = null): String {
        val transactions = splits.mapIndexed { index, (journal, fields) ->
            """{"transaction_journal_id":"$journal","type":"withdrawal","date":"2026-12-10T10:00:00+01:00",
                "amount":"100.000000000000","currency_id":"1","currency_code":"CZK","currency_symbol":"Kč",
                "currency_decimal_places":2,"description":"split $journal","source_id":"1","source_name":"Checking",
                "destination_id":"9","destination_name":"Shop","tags":[],"order":$index${if (fields.isEmpty()) "" else ",$fields"}}"""
        }
        return """{"data":{"type":"transactions","id":"$id","attributes":{
            "group_title":${title?.let { "\"$it\"" }},"transactions":$transactions}}}"""
    }

    /** Counts the emissions of [RemoteFireflyRepository.changes] from now on. */
    private fun TestScope.countChanges(repository: RemoteFireflyRepository): () -> Int {
        var count = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.changes.collect { count++ } }
        return {
            advanceUntilIdle()
            count
        }
    }

    private fun allRequests(): List<RecordedRequest> = List(server.requestCount) { take() }

    private fun BulkResult.outcomes() = items.map { it.id to (it.error?.let { e -> e::class.simpleName } ?: it.reason ?: it.status) }

    @Test
    fun `a bulk update loads the full group, sends only the changed field and lists every split`() = runTest {
        server.enqueue(json(groupJson("501", "601" to "\"category_name\":\"Food\"", "602" to "", title = "Big shopping")))
        server.enqueue(json(groupJson("501", "601" to "", "602" to "", title = "Big shopping")))
        val repository = repository()
        val changes = countChanges(repository)

        val result = repository.updateTransactions(listOf("501"), BulkChange.SetCategory("Food"))

        assertEquals(listOf("501" to BulkStatus.DONE), result.outcomes())
        assertEquals("GET transactions/501", take().let { "${it.method} ${it.endpoint()}" })
        val put = take()
        assertEquals("PUT transactions/501", "${put.method} ${put.endpoint()}")
        assertEquals(
            FireflyJson.parseToJsonElement(
                """{"apply_rules":false,"fire_webhooks":true,"group_title":"Big shopping","transactions":[
                    {"transaction_journal_id":"601"},{"transaction_journal_id":"602","category_name":"Food"}]}""",
            ),
            put.jsonBody(),
        )
        assertEquals(1, changes())
    }

    @Test
    fun `the mark of a reconciliation is sent for its split only`() = runTest {
        route { json(groupJson("501", "601" to "", "602" to "", title = "Big shopping")) }
        repository().updateTransactions(listOf("501"), BulkChange.SetReconciled(setOf("602"), reconciled = true))
        assertEquals(
            FireflyJson.parseToJsonElement("""[{"transaction_journal_id":"601"},{"transaction_journal_id":"602","reconciled":true}]"""),
            allRequests().single { it.method == "PUT" }.jsonBody()["transactions"],
        )
    }

    @Test
    fun `finds the reconciliation account of an account by its transactions, else by the longest name in it`() = runTest {
        fun accounts(vararg items: Triple<String, String, String>) = json(
            """{"data":[${
                items.joinToString { (id, name, currency) ->
                    """{"type":"accounts","id":"$id","attributes":{"name":"$name","type":"asset","currency_code":"$currency",
                        "currency_id":"1","currency_symbol":"x","currency_decimal_places":2,"current_balance":"50007",
                        "virtual_balance":"50000.00","active":true}}"""
                }
            }],"meta":{"pagination":{"total":${items.size},"count":${items.size},"per_page":50,"current_page":1,"total_pages":1}}}""",
        )
        fun corrections(id: String, source: String?) = json(
            if (source == null) {
                """{"data":[]}"""
            } else {
                """{"data":[{"type":"transactions","id":"90","attributes":{"transactions":[{"transaction_journal_id":"91",
                    "type":"reconciliation","date":"2026-01-01T00:00:00+01:00","amount":"1","description":"x",
                    "currency_code":"CZK","currency_id":"1","source_id":"$source","destination_id":"$id"}]}}]}"""
            },
        )
        route { request ->
            when (request.endpoint()) {
                "accounts/7/transactions" -> return@route corrections("7", "3") // of an account renamed since
                "accounts/8/transactions", "accounts/9/transactions" -> return@route corrections("", null)
            }
            when (request.requestUrl!!.queryParameter("type")) {
                "asset" -> accounts(Triple("1", "Cash", "CZK"), Triple("2", "Cash EU", "EUR"), Triple("3", "Cash EU old", "CZK"))
                "reconciliation" -> accounts(Triple("7", "Cash drawer reconciliation (CZK)", "CZK"), Triple("8", "Cash EU reconciliation (EUR)", "EUR"), Triple("9", "Cash reconciliation (CZK)", "CZK"))
                else -> json("{}", 404)
            }
        }
        val repository = repository()
        val own = repository.accounts(AccountListType.ASSET)
        assertEquals(listOf("9", "8", "7"), own.map { repository.reconciliationAccountId(it) })
        // The server counts the virtual balance into the balance.
        assertEquals(listOf("50007.00", "50000.00"), own[0].run { listOf(balance, virtualBalance) }.map { it.toPlainString() })
    }

    @Test
    fun `bulk tags start from the stored ones and unchanged groups are not written`() = runTest {
        route { request ->
            when ("${request.method} ${request.endpoint()}") {
                "GET transactions/1", "PUT transactions/1" -> json(groupJson("1", "11" to "\"tags\":[\"cash\"]"))
                "GET transactions/2" -> json(groupJson("2", "21" to "\"tags\":[\"trip\",\"cash\"]"))
                else -> json("{}", 404)
            }
        }
        val result = repository().updateTransactions(listOf("1", "2"), BulkChange.AddTags(listOf("trip")))
        assertEquals(listOf("1" to BulkStatus.DONE, "2" to BulkStatus.UNCHANGED), result.outcomes())
        assertEquals(
            FireflyJson.parseToJsonElement(
                """{"apply_rules":false,"fire_webhooks":true,"transactions":[{"transaction_journal_id":"11","tags":["cash","trip"]}]}""",
            ),
            allRequests().single { it.method == "PUT" }.jsonBody(),
        )
    }

    @Test
    fun `removing the last tag, category or budget sends an empty value`() = runTest {
        val stored = groupJson("1", "11" to "\"tags\":[\"cash\"],\"category_name\":\"Food\",\"budget_id\":\"7\"")
        route { json(stored) }
        val repository = repository()
        repository.updateTransactions(listOf("1"), BulkChange.RemoveTags(listOf("cash")))
        repository.updateTransactions(listOf("1"), BulkChange.SetCategory(null))
        repository.updateTransactions(listOf("1"), BulkChange.SetBudget(null))
        val splits = allRequests().filter { it.method == "PUT" }.map { it.jsonBody().getValue("transactions").jsonArray.single().jsonObject }
        assertEquals(JsonArray(emptyList()), splits[0]["tags"])
        assertEquals("", splits[1].str("category_name"))
        assertEquals("", splits[2].str("budget_id"))
        assertTrue(splits.all { it.size == 2 }, "only the journal id and the changed field: $splits")
    }

    @Test
    fun `bulk failures are reported per group without stopping or retrying the others`() = runTest {
        route { request ->
            when ("${request.method} ${request.endpoint()}") {
                "GET transactions/1" -> json(groupJson("1", "11" to ""))
                "GET transactions/3" -> json(groupJson("3", "31" to "").replace("withdrawal", "deposit"))
                "GET transactions/4", "PUT transactions/4" -> json(groupJson("4", "41" to ""))
                "PUT transactions/1" -> fixture("error_422_firefly.json", 422)
                else -> fixture("error_404.json", 404)
            }
        }
        val repository = repository()
        val changes = countChanges(repository)
        val result = repository.updateTransactions(listOf("1", "2", "3", "4"), BulkChange.SetBudget("7"), BulkOptions(concurrency = 2))
        assertEquals(
            listOf("1" to "Validation", "2" to "NotFound", "3" to BulkSkipReason.NO_WITHDRAWAL, "4" to BulkStatus.DONE),
            result.outcomes(),
        )
        assertEquals(
            listOf("transactions/1", "transactions/4"),
            allRequests().filter { it.method == "PUT" }.map { it.endpoint() }.sorted(),
        )
        assertEquals(1, changes())
    }

    @Test
    fun `a split the server dropped in a bulk update is a failure`() = runTest {
        server.enqueue(json(groupJson("5", "51" to "", "52" to "", title = "Two")))
        server.enqueue(json(groupJson("5", "51" to "", title = "Two")))
        val result = repository().updateTransactions(listOf("5"), BulkChange.SetCategory("X"))
        assertEquals(listOf("5" to "Validation"), result.outcomes())
    }

    @Test
    fun `a bulk update that changes nothing emits nothing`() = runTest {
        server.enqueue(json(groupJson("6", "61" to "\"category_name\":\"X\"")))
        val repository = repository()
        val changes = countChanges(repository)
        val result = repository.updateTransactions(listOf("6"), BulkChange.SetCategory("X"))
        assertEquals(listOf("6" to BulkStatus.UNCHANGED), result.outcomes())
        assertEquals(0, changes())
    }

    /** A server that slowly creates every one of [names] a PUT brings and that is not there yet, as Firefly III does. */
    private class NameCreator(private vararg val names: String) {
        val created = ConcurrentHashMap<String, Int>()
        private val known = ConcurrentHashMap.newKeySet<String>()

        /** Two requests have to be there at once after the names exist; the first waits for the second. */
        private val together = CountDownLatch(2)
        val wentInParallel: Boolean get() = together.count == 0L

        fun put(body: String) {
            val missing = names.filter { "\"$it\"" in body && it !in known }
            Thread.sleep(50)
            missing.forEach { created.merge(it, 1, Int::plus) }
            known += missing
            if (missing.isEmpty()) {
                together.countDown()
                together.await(5, TimeUnit.SECONDS)
            }
        }
    }

    @Test
    fun `a new category is created only once and then the others go in parallel`() = runTest {
        val categories = NameCreator("Garden")
        route { request ->
            val id = request.endpoint().substringAfterLast('/')
            when {
                request.method == "GET" -> json(groupJson(id, "${id}1" to ""))
                // A refused request has created nothing, so the next one goes alone too.
                id == "1" -> fixture("error_422_firefly.json", 422)
                else -> json(groupJson(id, "${id}1" to "")).also { categories.put(request.body.readUtf8()) }
            }
        }
        val progress = mutableListOf<Int>()
        val result = repository().updateTransactions(
            (1..7).map { "$it" },
            BulkChange.SetCategory("Garden"),
            BulkOptions(onProgress = { finished, _ -> progress += finished }),
        )
        assertEquals((1..7).map { "$it" to if (it == 1) "Validation" else BulkStatus.DONE }, result.outcomes())
        assertEquals(mapOf("Garden" to 1), categories.created.toMap())
        assertTrue(categories.wentInParallel)
        assertEquals((1..7).toList(), progress)
    }

    @Test
    fun `every new tag is created only once, also when the first transactions lack only some of them`() = runTest {
        val tags = NameCreator("trip", "sea")
        route { request ->
            val id = request.endpoint().substringAfterLast('/')
            // The first ones have the tag in another spelling and get only the other one.
            val stored = if (id.toInt() <= 2) "\"tags\":[\"TRIP\"]" else "\"tags\":[\"cash\"]"
            if (request.method == "PUT") tags.put(request.body.readUtf8())
            json(groupJson(id, "${id}1" to stored))
        }
        val result = repository().updateTransactions((1..7).map { "$it" }, BulkChange.AddTags(listOf(" trip ", "sea")))
        assertEquals(7, result.count(BulkStatus.DONE))
        assertEquals(mapOf("trip" to 1, "sea" to 1), tags.created.toMap())
        assertTrue(tags.wentInParallel)
    }

    @Test
    fun `bulk deletes go one by one and a 404 means already gone`() = runTest {
        route { request ->
            when (request.endpoint()) {
                "transactions/1" -> MockResponse().setResponseCode(204)
                "transactions/3" -> json("""{"message":"Server error"}""", 500)
                else -> fixture("error_404.json", 404)
            }
        }
        val repository = repository()
        val changes = countChanges(repository)
        val progress = mutableListOf<Int>()
        val result = repository.deleteTransactions(listOf("1", "2", "3"), BulkOptions(onProgress = { finished, _ -> progress += finished }))
        assertEquals(
            listOf("1" to BulkStatus.DONE, "2" to BulkSkipReason.ALREADY_DELETED, "3" to "Server"),
            result.outcomes(),
        )
        assertEquals(listOf(1, 2, 3), progress)
        assertEquals(
            listOf("DELETE transactions/1", "DELETE transactions/2", "DELETE transactions/3"),
            allRequests().map { "${it.method} ${it.endpoint()}" }.sorted(),
        )
        assertEquals(1, changes())
    }

    // ---- Dashboard ----

    @Test
    fun `summary accepts an empty array`() = runTest {
        val repository = repository()
        route { request ->
            when (request.endpoint()) {
                "summary/basic" -> fixture("summary_empty.json")
                "currencies/primary" -> fixture("currency_primary.json")
                else -> json("{}", 404)
            }
        }
        val summary = repository.summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertTrue(summary.spent.isEmpty())
        assertTrue(summary.netWorth.isEmpty())
    }

    @Test
    fun `summary keeps signs`() = runTest {
        route { request ->
            when (request.endpoint()) {
                "summary/basic" -> fixture("summary_basic.json")
                "currencies/primary" -> fixture("currency_primary.json")
                else -> json("{}", 404)
            }
        }
        val summary = repository().summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(BigDecimal("-3250.50"), summary.spent.first().amount)
        assertEquals("Czech koruna", summary.spent.first().currency.name)
    }

    @Test
    fun `balance chart sends repeated accounts brackets and maps ids by order`() = runTest {
        server.enqueue(fixture("chart_account_overview.json"))
        val series = repository().accountBalanceHistory(
            LocalDate.of(2026, 11, 10),
            LocalDate.of(2026, 12, 10),
            ChartPeriod.DAY,
            listOf("1", "2"),
        )
        assertEquals(listOf("1", "2"), series.map { it.id })
        assertEquals(3, series[0].points.size)
        val request = take()
        assertEquals("chart/account/overview", request.endpoint())
        assertEquals(listOf("1", "2"), request.requestUrl!!.queryParameterValues("accounts[]"))
        assertTrue(request.path!!.contains("accounts%5B%5D=1"), request.path)
        assertEquals("1D", request.query("period"))
        assertEquals("2026-11-10", request.query("start"))
        assertEquals("2026-12-10", request.query("end"))
        assertNull(request.query("preselected"))
    }

    @Test
    fun `balance chart without ids uses the active asset accounts`() = runTest {
        server.enqueue(fixture("accounts_asset_page1.json"))
        server.enqueue(fixture("accounts_asset_page2.json"))
        server.enqueue(fixture("chart_account_overview.json"))

        val series = repository().accountBalanceHistory(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 12, 10), ChartPeriod.MONTH)

        assertEquals(listOf("1", "2"), series.map { it.id })
        take()
        take()
        val chart = take()
        assertEquals(listOf("1", "2"), chart.requestUrl!!.queryParameterValues("accounts[]")) // account 3 is inactive
        assertEquals("1M", chart.query("period"))
        assertEquals(3, server.requestCount) // the samples already end at `end`: no extra request
    }

    @Test
    fun `balance chart adds the balance at the end when no step lands on it`() = runTest {
        val queries = java.util.Collections.synchronizedList(mutableListOf<String>())
        route { request ->
            queries += "${request.query("start")}..${request.query("end")}/${request.query("period")}"
            if (request.query("start") == "2026-12-11") {
                json("""[{"label":"Běžný účet","currency_code":"CZK","currency_decimal_places":2,"entries":{"2026-12-11T00:00:00+01:00":"15000.004"}}]""")
            } else {
                // 1W samples from 11-11: 11-11 .. 12-09, no step lands on 12-11.
                json(
                    """[{"label":"Běžný účet","currency_code":"CZK","currency_decimal_places":2,"entries":{
                    "2026-11-11T00:00:00+01:00":"100","2026-11-18T00:00:00+01:00":"110","2026-11-25T00:00:00+01:00":"120",
                    "2026-12-02T00:00:00+01:00":"130","2026-12-09T00:00:00+01:00":"140"}}]""",
                )
            }
        }
        val series = repository().accountBalanceHistory(LocalDate.of(2026, 11, 11), LocalDate.of(2026, 12, 11), ChartPeriod.WEEK, listOf("1"))
        assertEquals(listOf("2026-11-11..2026-12-11/1W", "2026-12-11..2026-12-11/1D"), queries.toList())
        assertEquals("1", series.single().id)
        val points = series.single().points
        assertEquals(6, points.size)
        assertEquals(LocalDate.of(2026, 12, 11), points.last().date)
        assertEquals(BigDecimal("15000.00"), points.last().value)
    }

    @Test
    fun `income and expense history uses insight totals per calendar bucket`() = runTest {
        val paths = java.util.Collections.synchronizedList(mutableListOf<String>())
        route { request ->
            paths += request.endpoint()
            val start = request.query("start")
            when (request.endpoint()) {
                "currencies/primary" -> fixture("currency_primary.json")
                "insight/income/total" ->
                    if (start == "2026-11-01") json("""[{"difference":"45000.5","difference_float":45000.5,"currency_id":"31","currency_code":"CZK"}]""") else json("[]")
                "insight/expense/total" ->
                    json("""[{"difference":"-${if (start == "2026-10-15") "100" else "250.25"}","currency_id":"31","currency_code":"CZK"}]""")
                else -> json("{}", 404)
            }
        }

        val series = repository().incomeExpenseHistory(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10), ChartPeriod.MONTH)

        assertEquals(listOf("earned", "spent"), series.map { it.label })
        assertEquals(
            listOf(LocalDate.of(2026, 10, 15), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)),
            series[0].points.map { it.date },
        )
        assertEquals(listOf(BigDecimal("0.00"), BigDecimal("45000.50"), BigDecimal("0.00")), series[0].points.map { it.value })
        assertEquals(listOf(BigDecimal("100.00"), BigDecimal("250.25"), BigDecimal("250.25")), series[1].points.map { it.value })
        assertEquals("CZK", series[0].currency.code)
        assertEquals(3, paths.count { it == "insight/income/total" })
        assertEquals(3, paths.count { it == "insight/expense/total" })
        assertFalse(paths.any { it.startsWith("chart/") })
    }

    @Test
    fun `expenses by category combine category rows and the no category total`() = runTest {
        route { request ->
            when (request.endpoint()) {
                "insight/expense/category" -> fixture("insight_expense_category.json")
                "insight/expense/no-category" -> fixture("insight_expense_no_category.json")
                "search/transactions" -> json("""{"data":[]}""") // nothing was paid with a foreign amount
                "currencies/primary" -> fixture("currency_primary.json")
                else -> json("{}", 404)
            }
        }
        val result = repository().expensesByCategory(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf("Bydlení", "Potraviny", "Bez kategorie", "Potraviny"), result.map { it.name })
        assertNull(result[2].id)
    }

    // ---- Budgets, piggy banks, subscriptions ----

    @Test
    fun `budgets are merged with limits loaded with a strict range`() = runTest {
        val limitQueries = java.util.Collections.synchronizedList(mutableListOf<Pair<String?, String?>>())
        route { request ->
            when (request.endpoint()) {
                "budgets" -> fixture("budgets.json")
                "budget-limits" -> {
                    limitQueries += request.query("start") to request.query("end")
                    fixture("budget_limits.json")
                }
                else -> json("{}", 404)
            }
        }
        val budgets = repository().budgets(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 10))
        assertEquals(listOf("3", "4", "5"), budgets.map { it.id })
        // Only limits overlapping the asked day (the November limit of the fixture does not).
        assertEquals(listOf("21"), budgets[0].limits.map { it.id })
        assertEquals(listOf("2026-12-10" to "2026-12-11"), limitQueries.toList())
    }

    @Test
    fun `the last day of a limit counts too`() = runTest {
        val currency = """"currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2"""
        val payments = listOf("2026-03-05" to 10000, "2026-12-10" to 3900, "2026-12-31" to 1500)
        fun spent(start: String, end: String) =
            """"spent":[{$currency,"sum":"-${payments.filter { it.first in start..end }.sumOf { it.second }}"}]"""
        // The server sums what was spent against a limit up to the midnight its last day begins with.
        fun limit(id: String, start: String, end: String) =
            """{"type":"budget_limits","id":"$id","attributes":{$currency,"budget_id":"1","start":"${start}T00:00:00+01:00",""" +
                """"end":"${end}T23:59:59+01:00","amount":"5000",${spent(start, LocalDate.parse(end).minusDays(1).toString())}}}"""
        val asked = java.util.concurrent.atomic.AtomicInteger()
        route { request ->
            val data = when (request.endpoint()) {
                "budgets" -> {
                    asked.incrementAndGet()
                    """{"type":"budgets","id":"1","attributes":{"name":"Jídlo","active":true,${spent(request.query("start")!!, request.query("end")!!)}}}"""
                }
                "budget-limits" -> listOf(
                    limit("10", "2026-12-01", "2026-12-31"), limit("11", "2026-01-01", "2026-12-31"), limit("12", "2026-11-30", "2026-12-10"),
                ).joinToString()
                else -> return@route json("{}", 404)
            }
            json("""{"data":[$data],"meta":{"pagination":{"total":3,"count":3,"per_page":50,"current_page":1,"total_pages":1}}}""")
        }
        val december = Period.month(java.time.YearMonth.of(2026, 12))
        suspend fun load(limitSpendingFrom: LocalDate?): Pair<Budget, String> {
            asked.set(0)
            val budget = repository().budgets(december.start, december.end, limitSpendingFrom).single()
            return budget to budget.limits.joinToString { "${it.id} ${it.spent?.toBigInteger()}" } + ", asked ${asked.get()}"
        }
        // The limit of the month asked for costs no request, those of other periods one each, or only those not over.
        assertEquals("11 13900, 12 0, 10 5400, asked 1", load(null).second)
        assertEquals("11 15400, 12 3900, 10 5400, asked 3", load(december.start).second)
        val (budget, running) = load(LocalDate.of(2026, 12, 11))
        assertEquals("11 15400, 12 0, 10 5400, asked 2", running)

        // The limit sheet says what the budget says, and the check on the last day knows about the limit just exceeded.
        val primary = budget.limits.first().currency
        assertEquals("5400", budgetLimitInfo(budget, december.start, december.end, primary).spent.toBigInteger().toString())
        val alerts = budgetAlerts(repository().budgets(december.end, december.end, limitSpendingFrom = december.end), december.end)
        assertEquals(listOf("budget:11:100", "budget:10:100"), alerts.map { it.key })
    }

    @Test
    fun `the spending of very many limits is not asked for one by one`() = runTest {
        val currency = """"currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2"""
        var days = 31
        val asked = java.util.concurrent.atomic.AtomicInteger()
        route { request ->
            val data = when (request.endpoint()) {
                "budgets" -> {
                    asked.incrementAndGet()
                    """{"type":"budgets","id":"1","attributes":{"name":"Káva","active":true,"spent":[{$currency,"sum":"-50"}]}}"""
                }
                "budget-limits" -> (0L until days).joinToString {
                    val day = LocalDate.of(2026, 1, 1).plusDays(it)
                    """{"type":"budget_limits","id":"$it","attributes":{$currency,"budget_id":"1","start":"${day}T00:00:00+01:00",""" +
                        """"end":"${day}T23:59:59+01:00","amount":"100","spent":[]}}"""
                }
                else -> return@route json("{}", 404)
            }
            json("""{"data":[$data],"meta":{"pagination":{"total":1,"count":1,"per_page":50,"current_page":1,"total_pages":1}}}""")
        }
        val year = Period.year(2026)
        suspend fun spent() = repository().budgets(year.start, year.end, limitSpendingFrom = year.start).single().limits.map { it.spent?.toBigInteger()?.toInt() }.distinct()
        suspend fun noteInChat() = FireflyChatTools(repository())
            .call(FireflyChatTools.LIST_BUDGETS, buildJsonObject { put("start", "2026-01-01"); put("end", "2026-12-31") })["limits_without_spent"]
        assertEquals(listOf(50), spent())
        assertEquals(32, asked.getAndSet(0))
        assertNull(noteInChat())
        asked.set(0)
        days = 32
        assertEquals(listOf(null), spent(), "not known rather than nothing")
        assertEquals(1, asked.get())
        assertTrue("shorter period" in noteInChat().toString(), "the assistant is told why")
    }

    // ---- Payments with a foreign amount ----

    private fun row(difference: String, currency: String, id: String? = null, name: String = "x"): String {
        val item = if (id == null) "" else """"id":"$id","name":"$name","""
        return """{$item"difference":"$difference","currency_id":"${if (currency == "CZK") 31 else 2}","currency_code":"$currency"}"""
    }

    private fun found(page: String, pages: Int, split: String): MockResponse = json(
        """{"data":[{"type":"transactions","id":"70","attributes":{"transactions":[{"type":"withdrawal","date":"2026-12-05T00:00:00+01:00",$split}]}}],
         "meta":{"pagination":{"total":$pages,"count":1,"per_page":1,"current_page":$page,"total_pages":$pages}}}""",
    )

    @Test
    fun `a payment with a foreign amount is once in the charts by category and by budget`() = runTest {
        val searches = java.util.Collections.synchronizedList(mutableListOf<String>())
        route { request ->
            when (request.endpoint()) {
                "currencies/primary" -> fixture("currency_primary.json")
                "budgets" -> fixture("budgets.json")
                "insight/expense/category" -> json(
                    "[${row("-12000.00", "CZK", "1", "Jídlo")},${row("-2500.00", "CZK", "2", "Dovolená")},${row("-112.50", "EUR", "2", "Dovolená")}]",
                )
                "insight/expense/no-category" -> json("[${row("-40.00", "CZK")}]")
                "insight/expense/budget" -> json("[${row("-12000.00", "CZK", "1", "Domácnost")}]")
                "insight/expense/no-budget" -> json("[${row("-2540.00", "CZK")},${row("-112.50", "EUR")}]")
                "search/transactions" -> {
                    searches += request.query("query")!!
                    // 100 € and 5 € are splits of one group on two pages, 7,50 € were really paid in euros.
                    val page = request.query("page")!!
                    val split = if (page == "1") """"transaction_journal_id":"71","foreign_amount":"100.00"""" else """"transaction_journal_id":"73","foreign_amount":"5.00""""
                    found(page, 2, """$split,"amount":"2500","currency_code":"CZK","foreign_currency_code":"EUR","category_id":"2"""")
                }
                else -> json("{}", 404)
            }
        }
        val (start, end) = LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31)
        fun List<cz.vymak.lampyris.domain.model.NamedAmount>.shown() = map { "${it.name} ${it.amount.toPlainString()} ${it.currency.code}" }
        assertEquals(
            listOf("Jídlo 12000.00 CZK", "Dovolená 2500.00 CZK", "Bez kategorie 40.00 CZK", "Dovolená 7.50 EUR"),
            repository().expensesByCategory(start, end).shown(),
        )
        assertEquals(listOf("Domácnost 12000.00 CZK", "Bez rozpočtu 2540.00 CZK", "Bez rozpočtu 7.50 EUR"), repository().expensesByBudget(start, end).shown())
        fun query(which: String) = "type:withdrawal $which:true foreign_amount_more:0 date_after:2026-12-01 date_before:2026-12-31"
        assertEquals(List(2) { query("has_any_category") } + List(2) { query("has_no_budget") }, searches.toList())
    }

    @Test
    fun `without a category a payment with a foreign amount is only in its own currency`() = runTest {
        // Insight has 2500 Kč (= 100 €) and 10 € (= 250 Kč) in both currencies; 420 Kč, 30 € and 1500 ¥ are the rest.
        val yen = """{"difference":"-1500","currency_id":"9","currency_code":"JPY"}"""
        val euros = """"transaction_journal_id":"71","amount":"2500","currency_code":"CZK","foreign_amount":"100.00","foreign_currency_code":"EUR""""
        val koruna = """"transaction_journal_id":"72","amount":"10","currency_code":"EUR","foreign_amount":"250.00","foreign_currency_code":"CZK""""
        var expenses = "[${row("-3170.00", "CZK")},${row("-140.00", "EUR")},$yen]"
        var found = listOf(euros, koruna)
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        route { request ->
            asked += request.endpoint()
            when (request.endpoint()) {
                "currencies/primary" -> fixture("currency_primary.json")
                "insight/expense/no-category" -> json(expenses)
                "insight/income/no-category" -> json("[${row("12.50", "EUR")}]")
                "search/transactions" -> {
                    assertEquals("type:withdrawal has_no_category:true foreign_amount_more:0 date_after:2026-12-01 date_before:2026-12-31", request.query("query"))
                    val page = request.query("page")!!
                    found(page, found.size, found[page.toInt() - 1])
                }
                "currencies" -> json(
                    """{"data":[{"type":"currencies","id":"2","attributes":{"code":"EUR","symbol":"€","decimal_places":2,"name":"Euro"}},
                     {"type":"currencies","id":"9","attributes":{"code":"JPY","symbol":"¥","decimal_places":0,"name":"Yen"}}]}""",
                )
                else -> json("{}", 404)
            }
        }
        suspend fun without() = repository().withoutCategory(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        fun List<cz.vymak.lampyris.domain.model.Money>.shown() = map { "${it.amount.toPlainString()} ${it.currency.symbol}" }
        assertEquals(listOf("2920.00 Kč", "1500 ¥", "40.00 €"), without().spent.shown())
        assertEquals(listOf("12.50 €"), without().earned.shown())
        // The same payment alone: no euros are left.
        found = listOf(euros)
        expenses = "[${row("-2500.00", "CZK")},${row("-100.00", "EUR")}]"
        assertEquals(listOf("2500.00 Kč"), without().spent.shown())
        // One currency: nothing to look for.
        asked.clear()
        expenses = "[${row("-2500.00", "CZK")}]"
        assertEquals(listOf("2500.00 Kč"), without().spent.shown())
        assertFalse("search/transactions" in asked)
    }

    @Test
    fun `a payment with a foreign amount is once in a category also on a single day`() = runTest {
        route { request ->
            when (request.endpoint()) {
                "currencies/primary" -> fixture("currency_primary.json")
                "categories" -> json(
                    """{"data":[${listOf("1", "2").joinToString { """{"type":"categories","id":"$it","attributes":{"name":"C$it","spent":[],"earned":[]}}""" }}],
                     "meta":{"pagination":{"total":2,"count":2,"per_page":50,"current_page":1,"total_pages":1}}}""",
                )
                "insight/expense/category" -> json("[${row("-2500.00", "CZK", "1")},${row("-100.00", "EUR", "1")},${row("-15.00", "EUR", "2")}]")
                "insight/income/category" -> json("[]")
                "search/transactions" -> found("1", 1, """"transaction_journal_id":"71","amount":"2500","currency_code":"CZK","foreign_amount":"100.00","foreign_currency_code":"EUR","category_id":"1"""")
                else -> json("{}", 404)
            }
        }
        val day = LocalDate.of(2026, 12, 5)
        val spent = repository().categories(day, day).map { c -> c.spent.map { "${it.amount.toPlainString()} ${it.currency.code}" } }
        assertEquals(listOf(listOf("2500.00 CZK"), listOf("15.00 EUR")), spent)
    }

    @Test
    fun `expenses by budget ask for every budget so inactive ones are counted`() = runTest {
        val budgetQueries = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        route { request ->
            when (request.endpoint()) {
                "budgets" -> fixture("budgets.json")
                "insight/expense/budget" -> {
                    budgetQueries += request.requestUrl!!.queryParameterValues("budgets[]").filterNotNull()
                    json("""[{"id":"5","name":"Staré","difference":"-80","currency_id":"31","currency_code":"CZK"}]""")
                }
                "insight/expense/no-budget" -> json("""[{"difference":"-20","currency_id":"31","currency_code":"CZK"}]""")
                "currencies/primary" -> fixture("currency_primary.json")
                else -> json("{}", 404)
            }
        }
        val result = repository().expensesByBudget(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf(listOf("3", "4", "5")), budgetQueries.toList()) // budget 5 is inactive
        assertEquals(listOf("5", null), result.map { it.id })
        assertEquals(listOf(BigDecimal("80.00"), BigDecimal("20.00")), result.map { it.amount })
    }

    @Test
    fun `categories of a single day use insight sums of that day only`() = runTest {
        val paths = java.util.Collections.synchronizedList(mutableListOf<String>())
        route { request ->
            paths += request.endpoint() + "?" + request.query("start") + ".." + request.query("end")
            when (request.endpoint()) {
                "categories" -> fixture("categories.json")
                "insight/expense/category" -> json("""[{"id":"8","name":"x","difference":"-99","currency_id":"31","currency_code":"CZK"}]""")
                "insight/income/category" -> json("[]")
                "currencies/primary" -> fixture("currency_primary.json")
                else -> json("{}", 404)
            }
        }
        val day = LocalDate.of(2026, 12, 10)
        val categories = repository().categories(day, day)
        assertTrue("categories?2026-12-10..2026-12-11" in paths, paths.toString())
        assertTrue("insight/expense/category?2026-12-10..2026-12-10" in paths, paths.toString())
        assertTrue("insight/income/category?2026-12-10..2026-12-10" in paths, paths.toString())
        val withSpending = categories.filter { it.spent.isNotEmpty() }
        assertEquals(listOf("8"), withSpending.map { it.id }) // category 7's two-day list sum is not kept
        assertEquals(BigDecimal("99.00"), withSpending.single().spent.single().amount)
        assertTrue(categories.all { it.earned.isEmpty() })

        // A longer period uses the category list sums and no insight request.
        paths.clear()
        repository().categories(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf("categories?2026-12-01..2026-12-31"), paths.toList())
    }

    @Test
    fun `piggy bank change puts every linked account with the new absolute amount`() = runTest {
        val repository = repository()
        server.enqueue(fixture("piggy_bank_single.json"))
        server.enqueue(fixture("piggy_bank_single.json"))
        val changed = watchChanges(repository)

        repository.changePiggyBankAmount("1", "2", BigDecimal("500"))

        assertEquals("piggy-banks/1", take().endpoint())
        val put = take()
        assertEquals("PUT", put.method)
        assertEquals("piggy-banks/1", put.endpoint())
        assertEquals("""{"accounts":[{"account_id":"1"},{"account_id":"2","current_amount":"5500.00"}]}""", put.body.readUtf8())
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `a blank budget query lists every active budget, a search only the first suggestions`() = runTest {
        val repository = repository()
        server.enqueue(json("[]"))
        repository.autocompleteBudgets("")
        assertEquals("1000", take().query("limit"))
        server.enqueue(json("[]"))
        repository.autocompleteBudgets("jíd")
        assertEquals("20", take().query("limit"))
    }

    @Test
    fun `a blank category query lists every category, a search only the first suggestions`() = runTest {
        val repository = repository()
        val many = (1..35).joinToString(",", "[", "]") { "{\"id\":\"$it\",\"name\":\"Kategorie $it\"}" }
        server.enqueue(json(many))
        assertEquals(35, repository.autocompleteCategories("").size)
        assertEquals("1000", take().query("limit"))
        server.enqueue(json("[]"))
        repository.autocompleteCategories("pot")
        assertEquals("20", take().query("limit"))
    }

    @Test
    fun `piggy bank retry after a lost answer does not apply the change twice`() = runTest {
        val repository = repository()
        // The user started from 4500 on account 2 and added 500: stored, but the answer got lost.
        val lost = mutableListOf<BigDecimal>()
        suspend fun add() = repository.changePiggyBankAmount("1", "2", BigDecimal("500"), BigDecimal("4500"), lost.toList()) { lost += BigDecimal("500") }
        server.enqueue(savedOnSecond("4500.00"))
        server.enqueue(json("{}", 504))
        expectThrows(FireflyException::class.java) { add() }
        assertEquals(1, lost.size)
        assertEquals(listOf("GET", "PUT"), listOf(take().method, take().method))
        // The account holds 5000.00 now.
        server.enqueue(fixture("piggy_bank_single.json"))
        val changed = watchChanges(repository)
        assertEquals("1", add().id)
        assertEquals("GET", take().method)
        assertEquals(3, server.requestCount) // no second PUT
        advanceUntilIdle()
        assertTrue(changed.isCompleted)

        // Neither the starting amount nor the result: changed elsewhere, nothing is written.
        server.enqueue(fixture("piggy_bank_single.json"))
        expectThrows(FireflyException.Validation::class.java) {
            repository.changePiggyBankAmount("1", "2", BigDecimal("500"), expectedCurrent = BigDecimal("4000"))
        }
        assertEquals(4, server.requestCount)

        // Unchanged since the start: the change is applied.
        server.enqueue(fixture("piggy_bank_single.json"))
        server.enqueue(fixture("piggy_bank_single.json"))
        repository.changePiggyBankAmount("1", "2", BigDecimal("500"), expectedCurrent = BigDecimal("5000.0"))
        assertEquals(6, server.requestCount)
    }

    /** The piggy bank of the fixture with [amount] saved on account 2. */
    private fun savedOnSecond(amount: String) = json(Fixtures.read("piggy_bank_single.json").replace("5000.00", amount))

    @Test
    fun `a piggy bank change is not applied twice after an answer that cannot be read either`() = runTest {
        val repository = repository()
        val lost = mutableListOf<BigDecimal>()
        server.enqueue(savedOnSecond("4500.00"))
        server.enqueue(json(""))
        expectThrows(FireflyException::class.java) {
            repository.changePiggyBankAmount("1", "2", BigDecimal("500"), BigDecimal("4500")) { lost += BigDecimal("500") }
        }
        assertEquals(1, lost.size)
        server.enqueue(fixture("piggy_bank_single.json"))
        repository.changePiggyBankAmount("1", "2", BigDecimal("500"), BigDecimal("4500"), lost)
        assertEquals(listOf("GET", "PUT", "GET"), List(server.requestCount) { take().method })
    }

    @Test
    fun `a piggy bank change is refused when the same amount was added elsewhere`() = runTest {
        val repository = repository()
        var lost = 0
        suspend fun add() = repository.changePiggyBankAmount("1", "2", BigDecimal("500"), BigDecimal("4500")) { lost++ }
        // The list shows 4500, 500 were added on the web meanwhile.
        server.enqueue(fixture("piggy_bank_single.json"))
        expectThrows(FireflyException.Validation::class.java) { add() }
        // Neither does an attempt count that failed before anything was sent.
        server.enqueue(json("{}", 504))
        expectThrows(FireflyException::class.java) { add() }
        server.enqueue(fixture("piggy_bank_single.json"))
        expectThrows(FireflyException.Validation::class.java) { add() }
        assertEquals(0, lost)
        assertEquals(listOf("GET", "GET", "GET"), List(server.requestCount) { take().method })
    }

    @Test
    fun `piggy bank change over the target is rejected before any write`() = runTest {
        server.enqueue(fixture("piggy_bank_single.json"))
        expectThrows(FireflyException.Validation::class.java) {
            repository().changePiggyBankAmount("1", "1", BigDecimal("13000.01"))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `subscriptions use a strict range and derive the next expected date`() = runTest {
        server.enqueue(fixture("subscriptions.json"))
        val subscriptions = repository(today = LocalDate.of(2026, 12, 20))
            .subscriptions(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1))
        val request = take()
        assertEquals("subscriptions", request.endpoint())
        assertEquals("2026-12-01", request.query("start"))
        assertEquals("2026-12-02", request.query("end"))
        assertEquals(LocalDate.of(2027, 1, 3), subscriptions[1].nextExpectedMatch)
        assertTrue(subscriptions[0].payDates.isEmpty()) // 12-15 is outside the requested day
        assertTrue(subscriptions[1].paidDates.isEmpty()) // paid on 12-03, outside the requested day
        assertNull(subscriptions[0].nextExpectedMatch) // server's 12-15 is outside the day and before "today" 12-20
    }

    // ---- Server info, autocomplete ----

    @Test
    fun `server info tolerates a missing primary currency and caches it otherwise`() = runTest {
        val primaryAvailable = java.util.concurrent.atomic.AtomicBoolean(false)
        route { request ->
            when (request.endpoint()) {
                "about" -> fixture("about.json")
                "about/user" -> fixture("about_user.json")
                "currencies/primary" -> if (primaryAvailable.get()) fixture("currency_primary.json") else fixture("error_404.json", 404)
                else -> json("{}", 404)
            }
        }
        val repository = repository()
        val info = repository.serverInfo()
        assertEquals("6.7.15", info.version)
        assertEquals("demo@example.com", info.userEmail)
        assertNull(info.primaryCurrency)

        primaryAvailable.set(true)
        val before = server.requestCount
        assertEquals("CZK", repository.primaryCurrency().code)
        assertEquals("CZK", repository.primaryCurrency().code)
        assertEquals(before + 1, server.requestCount)
    }

    @Test
    fun `autocomplete joins account types without spaces`() = runTest {
        server.enqueue(fixture("autocomplete_accounts.json"))
        val suggestions = repository().autocompleteAccounts("ro", listOf("Asset account", " Expense account "))
        assertEquals(2, suggestions.size)
        val request = take()
        assertEquals("autocomplete/accounts", request.endpoint())
        assertEquals("Asset account,Expense account", request.query("types"))
        assertEquals("ro", request.query("query"))
        assertEquals("20", request.query("limit"))
        assertNotNull(suggestions[0].currency)
    }

    @Test
    fun `description suggestions are unique`() = runTest {
        server.enqueue(fixture("autocomplete_transactions.json"))
        val suggestions = repository().autocompleteDescriptions("ro")
        assertEquals(listOf("Rohlíky", "Nájem"), suggestions.map { it.name })
        assertEquals("autocomplete/transactions", take().endpoint())
    }

    /** In-memory [SettingsRepository] with mutable credentials. */
    private class FakeSettings : SettingsRepository {
        @Volatile
        var current: Credentials? = null

        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings())
        override suspend fun credentials(): Credentials? = current
        override suspend fun saveCredentials(baseUrl: String, token: String) {
            current = Credentials(baseUrl, token)
        }
        override suspend fun enableDemo() = Unit
        override suspend fun signOut() {
            current = null
        }
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override suspend fun setAppLock(enabled: Boolean) = Unit
        override suspend fun setDefaultAccountId(id: String?) = Unit
        override suspend fun setHideAmounts(enabled: Boolean) = Unit
        override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
        override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) = Unit
    }
}
