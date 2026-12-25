package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.NamedAmount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Requests and mapping of [RemoteExtrasRepository] against MockWebServer (synthetic JSON and CSV in the shapes of
 * Firefly III v6.7.15; rules in docs/PHASE4_NOTES.md).
 */
class RemoteExtrasRepositoryTest {

    private lateinit var server: MockWebServer
    private val settings = FakeSettings()
    private val clock = AtomicLong(0)

    @TempDir
    lateinit var dir: File

    /** "METHOD relative/path" (no query) -> response. Unknown routes answer 404. */
    private val routes = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                routes["${request.method} ${request.endpoint()}"]?.invoke(request)
                    ?: json("""{"message":"Resource not found","exception":"NotFoundHttpException"}""", 404)
        }
        server.start()
        settings.current = Credentials(server.url("/firefly").toString().trimEnd('/'), "test-token")
        on("GET", "currencies/primary") {
            json("""{"data":{"type":"currencies","id":"31","attributes":{"code":"CZK","name":"Koruna","symbol":"Kč","decimal_places":2,"primary":true}}}""")
        }
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun repository() = RemoteExtrasRepository(
        settings = settings,
        apiFactory = { credentials -> RemoteExtrasRepository.createApis(credentials, enableHttpLogging = false) },
        nanoTime = { clock.get() },
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun on(method: String, path: String, response: (RecordedRequest) -> MockResponse) {
        routes["$method $path"] = response
    }

    private var taken = 0

    /** The requests that reached the server since the last call, in arrival order. */
    private fun requests(): List<RecordedRequest> = List(server.requestCount - taken) {
        server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("Missing request")
    }.also { taken += it.size }

    private fun RecordedRequest.endpoint(): String = requestUrl!!.encodedPath.removePrefix("/firefly/api/v1/")

    private fun RecordedRequest.line(): String = "$method ${endpoint()}"

    private fun RecordedRequest.query(name: String): String? = requestUrl!!.queryParameter(name)

    private fun RecordedRequest.jsonBody(): JsonObject = FireflyJson.parseToJsonElement(body.readUtf8()).jsonObject

    private suspend fun <T : Throwable> expectThrows(type: Class<T>, block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (type.isInstance(e)) return checkNotNull(type.cast(e))
            throw AssertionError("Expected ${type.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${type.simpleName}, nothing was thrown")
    }

    /** Runs [block] while counting the emissions of [repository]'s changes. */
    private fun withChanges(repository: RemoteExtrasRepository, block: suspend (AtomicInteger) -> Unit) = runBlocking {
        val count = AtomicInteger()
        val job = launch(Dispatchers.Unconfined) { repository.changes.collect { count.incrementAndGet() } }
        try {
            block(count)
        } finally {
            job.cancel()
        }
    }

    private fun linkTypeJson(id: String, name: String, inward: String, outward: String, editable: Boolean = false) = """
        {"type":"link_types","id":"$id","attributes":{"created_at":"2024-03-01T10:00:00+01:00",
         "updated_at":"2024-03-01T10:00:00+01:00","name":"$name","inward":"$inward","outward":"$outward",
         "editable":$editable},"links":{"self":"https://other-host/api/v1/link_types/$id","0":{"rel":"self","uri":"/link_types/$id"}}}
    """.trimIndent()

    private fun linkJson(id: String, inward: String, outward: String, type: String = "2", notes: String? = null) = """
        {"type":"transaction_links","id":"$id","attributes":{"created_at":"2026-12-10T21:15:03+01:00",
         "updated_at":"2026-12-10T21:15:03+01:00","inward_id":"$inward","outward_id":"$outward","link_type_id":"$type",
         "notes":${notes?.let { "\"$it\"" } ?: "null"}},
         "links":{"self":"https://other-host/api/v1/transaction_links/$id","0":{"rel":"self","uri":"/transaction_links/$id"}}}
    """.trimIndent()

    private fun page(items: List<String>, page: Int = 1, totalPages: Int = 1, total: Int = items.size) = json(
        """{"data":[${items.joinToString(",")}],"meta":{"pagination":{"total":$total,"count":${items.size},
           "per_page":100,"current_page":$page,"total_pages":$totalPages}},"links":{"self":"x"}}""",
    )

    private fun error422(errors: String, message: String = "The given data was invalid.") =
        json("""{"message":"$message","errors":$errors}""", 422)

    // ------------------------------------------------------------------------------------------------- link types

    @Test
    fun `link types are read from every page, sorted by name and cached`() = runBlocking<Unit> {
        on("GET", "link-types") { request ->
            when (request.query("page")) {
                "1" -> page(
                    listOf(
                        linkTypeJson("4", "Reimbursement", "is (partially) reimbursed by", "(partially) reimburses"),
                        linkTypeJson("1", "Related", "relates to", "relates to"),
                    ),
                    page = 1, totalPages = 2, total = 4,
                )
                else -> page(
                    listOf(
                        linkTypeJson("2", "Refund", "is (partially) refunded by", "(partially) refunds"),
                        linkTypeJson("3", "paid", "is (partially) paid for by", "(partially) pays for", editable = true),
                    ),
                    page = 2, totalPages = 2, total = 4,
                )
            }
        }
        val repository = repository()

        val types = repository.linkTypes()

        assertEquals(listOf("paid", "Refund", "Reimbursement", "Related"), types.map { it.name }, "by name, ignoring case")
        val refund = types.single { it.id == "2" }
        assertEquals("is (partially) refunded by", refund.inward)
        assertEquals("(partially) refunds", refund.outward)
        assertFalse(refund.editable)
        assertTrue(types.single { it.id == "3" }.editable)
        val sent = requests()
        assertEquals(listOf("GET link-types", "GET link-types"), sent.map { it.line() })
        assertEquals(listOf("1", "2"), sent.map { it.query("page") })
        assertEquals(listOf("100", "100"), sent.map { it.query("limit") })
        assertEquals("application/json", sent[0].getHeader("Accept"))
        assertEquals("Bearer test-token", sent[0].getHeader("Authorization"))

        assertEquals(types, repository.linkTypes(), "cached")
        assertTrue(requests().isEmpty(), "no request while cached")

        clock.set(TimeUnit.MINUTES.toNanos(RemoteExtrasRepository.LINK_TYPES_TTL_MINUTES) + 1)
        repository.linkTypes()
        assertEquals(2, requests().size, "loaded again after the cache expired")
    }

    // ------------------------------------------------------------------------------------------------- links

    @Test
    fun `links of a journal are read by the journal id and sorted by id`() = runBlocking<Unit> {
        on("GET", "transaction-journals/650/links") {
            page(listOf(linkJson("12", inward = "650", outward = "641", notes = "Vratka"), linkJson("3", inward = "700", outward = "650", type = "1")))
        }
        val links = repository().linksOfJournal(" 650 ")

        assertEquals(listOf("3", "12"), links.map { it.id })
        val refund = links[1]
        assertEquals("2", refund.linkTypeId)
        assertEquals("650", refund.inwardJournalId)
        assertEquals("641", refund.outwardJournalId)
        assertEquals("Vratka", refund.notes)
        assertNull(links[0].notes)
        val sent = requests().single()
        assertEquals("GET transaction-journals/650/links", sent.line())
        assertEquals("1", sent.query("page"))
        assertEquals("100", sent.query("limit"))
    }

    @Test
    fun `numeric ids in link items are read as strings`() = runBlocking<Unit> {
        on("GET", "transaction-journals/5/links") {
            page(listOf("""{"type":"transaction_links","id":7,"attributes":{"inward_id":5,"outward_id":9,"link_type_id":4,"notes":""}}"""))
        }
        val link = repository().linksOfJournal("5").single()
        assertEquals("7", link.id)
        assertEquals("5", link.inwardJournalId)
        assertEquals("9", link.outwardJournalId)
        assertEquals("4", link.linkTypeId)
        assertNull(link.notes, "an empty note is no note")
    }

    @Test
    fun `a journal id that cannot exist is NotFound without a request`() = runBlocking<Unit> {
        val repository = repository()
        expectThrows(FireflyException.NotFound::class.java) { repository.linksOfJournal("") }
        expectThrows(FireflyException.NotFound::class.java) { repository.groupOfJournal("abc") }
        expectThrows(FireflyException.NotFound::class.java) { repository.deleteLink("../1") }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the group of a journal is the whole group mapped by the transaction mappers`() = runBlocking<Unit> {
        on("GET", "transaction-journals/651") {
            json(
                """
                {"data":{"type":"transactions","id":"640","attributes":{"group_title":"Nákup","transactions":[
                  {"transaction_journal_id":"650","type":"withdrawal","date":"2026-12-10T00:00:00+01:00","order":0,
                   "currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2,
                   "amount":"100.000000000000","description":"Potraviny","source_id":"1","source_name":"Účet",
                   "source_type":"Asset account","destination_id":"8","destination_name":"Obchod","destination_type":"Expense account","tags":[]},
                  {"transaction_journal_id":"651","type":"withdrawal","date":"2026-12-10T00:00:00+01:00","order":1,
                   "currency_id":"31","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2,
                   "amount":"50.000000000000","description":"Drogerie","source_id":"1","source_name":"Účet",
                   "source_type":"Asset account","destination_id":"8","destination_name":"Obchod","destination_type":"Expense account","tags":[]}
                ]}}}
                """.trimIndent(),
            )
        }
        val group = repository().groupOfJournal("651")

        assertEquals("640", group.id, "the GROUP id, not the journal id")
        assertEquals(listOf("650", "651"), group.splits.map { it.journalId })
        assertEquals(0, BigDecimal("50.00").compareTo(group.splits[1].amount))
        assertEquals("Kč", group.first.currency.symbol)
        assertEquals("GET transaction-journals/651", requests().single().line())
    }

    @Test
    fun `creating a link sends the journal ids as JSON numbers and emits a change`() {
        on("POST", "transaction-links") { json("""{"data":${linkJson("12", inward = "650", outward = "641", notes = "Vratka za reklamaci")}}""") }
        val repository = repository()

        withChanges(repository) { changes ->
            val link = repository.createLink("2", " 650 ", "641", "  Vratka za reklamaci \n")

            assertEquals("12", link.id)
            assertEquals("650", link.inwardJournalId)
            assertEquals("641", link.outwardJournalId)
            assertEquals("2", link.linkTypeId)
            assertEquals("Vratka za reklamaci", link.notes)
            assertEquals(1, changes.get())
        }

        val sent = requests().single()
        assertEquals("POST transaction-links", sent.line())
        assertTrue(sent.getHeader("Content-Type")!!.startsWith("application/json"))
        val body = sent.jsonBody()
        for ((key, value) in mapOf("link_type_id" to "2", "inward_id" to "650", "outward_id" to "641")) {
            val primitive = body[key] as JsonPrimitive
            assertFalse(primitive.isString, "$key must be a JSON number (the server's `different` rule is strict)")
            assertEquals(value, primitive.content)
        }
        assertEquals("Vratka za reklamaci", (body["notes"] as JsonPrimitive).content)
        assertEquals(setOf("link_type_id", "inward_id", "outward_id", "notes"), body.keys)
    }

    @Test
    fun `blank notes are left out of the request`() = runBlocking<Unit> {
        on("POST", "transaction-links") { json("""{"data":${linkJson("13", inward = "1", outward = "2")}}""") }
        val repository = repository()
        repository.createLink("1", "1", "2", "   ")
        repository.createLink("1", "1", "2", null)
        for (sent in requests()) assertFalse(sent.jsonBody().containsKey("notes"))
    }

    @Test
    fun `a pair that is linked already is a Czech validation error`() {
        on("POST", "transaction-links") {
            error422(
                """{"inward_id":["Already have a link between inward and outward."],"outward_id":["Already have a link between inward and outward."]}""",
                message = "Already have a link between inward and outward. (and 1 more error)",
            )
        }
        val repository = repository()
        withChanges(repository) { changes ->
            val error = expectThrows(FireflyException.Validation::class.java) { repository.createLink("2", "650", "641") }
            assertEquals(ExtrasRules.ALREADY_LINKED, error.message)
            assertEquals(listOf(ExtrasRules.ALREADY_LINKED), error.fieldErrors["inward_id"])
            assertEquals(listOf(ExtrasRules.ALREADY_LINKED), error.fieldErrors["outward_id"])
            assertEquals(0, changes.get(), "nothing was written")
        }
        assertEquals(listOf("POST transaction-links"), requests().map { it.line() })
    }

    @Test
    fun `a linked pair is recognised from the links even when the server words the error differently`() = runBlocking<Unit> {
        on("POST", "transaction-links") {
            error422("""{"inward_id":["Mezi transakcemi už odkaz existuje."],"outward_id":["Mezi transakcemi už odkaz existuje."]}""")
        }
        on("GET", "transaction-journals/650/links") { page(listOf(linkJson("12", inward = "641", outward = "650"))) }

        val error = expectThrows(FireflyException.Validation::class.java) { repository().createLink("2", "650", "641") }

        assertEquals(ExtrasRules.ALREADY_LINKED, error.message)
        assertEquals(listOf("POST transaction-links", "GET transaction-journals/650/links"), requests().map { it.line() })
    }

    @Test
    fun `other journal errors keep the server text unless it is a hard-coded English one`() = runBlocking<Unit> {
        val repository = repository()
        on("GET", "transaction-journals/650/links") { page(emptyList()) }
        on("POST", "transaction-links") {
            error422("""{"inward_id":["The value of inward id is unknown.","Invalid inward ID."],"outward_id":["Hodnota je neplatná."]}""")
        }
        val unknown = expectThrows(FireflyException.Validation::class.java) { repository.createLink("2", "650", "641") }
        assertEquals(listOf(ExtrasRules.UNKNOWN_JOURNAL), unknown.fieldErrors["inward_id"])
        assertEquals(listOf("Hodnota je neplatná."), unknown.fieldErrors["outward_id"], "translated by the server, kept")

        on("POST", "transaction-links") { error422("""{"outward_id":["Hodnota je neplatná."]}""", message = "Hodnota je neplatná.") }
        val other = expectThrows(FireflyException.Validation::class.java) { repository.createLink("2", "650", "641") }
        assertEquals("Hodnota je neplatná.", other.message)
        assertEquals(listOf("Hodnota je neplatná."), other.fieldErrors["outward_id"])
    }

    @Test
    fun `an unknown link type gets a Czech message and drops the cached types`() = runBlocking<Unit> {
        on("GET", "link-types") { page(listOf(linkTypeJson("2", "Refund", "is (partially) refunded by", "(partially) refunds"))) }
        on("POST", "transaction-links") { error422("""{"link_type_id":["Vybraný link type id je neplatný."]}""") }
        val repository = repository()
        repository.linkTypes()

        val error = expectThrows(FireflyException.Validation::class.java) { repository.createLink("9", "650", "641") }

        assertEquals(ExtrasRules.UNKNOWN_LINK_TYPE, error.message)
        assertEquals(listOf(ExtrasRules.UNKNOWN_LINK_TYPE), error.fieldErrors["link_type_id"])
        repository.linkTypes()
        assertEquals(listOf("GET link-types", "POST transaction-links", "GET link-types"), requests().map { it.line() })
    }

    @Test
    fun `local checks reject a self-link, bad ids and too long notes without a request`() = runBlocking<Unit> {
        val repository = repository()

        val self = expectThrows(FireflyException.Validation::class.java) { repository.createLink("2", "650", " 650") }
        assertEquals(ExtrasRules.SAME_JOURNAL, self.message)
        assertEquals(setOf("inward_id", "outward_id"), self.fieldErrors.keys)

        val badIds = expectThrows(FireflyException.Validation::class.java) { repository.createLink("x", "", "-4") }
        assertEquals(setOf("link_type_id", "inward_id", "outward_id"), badIds.fieldErrors.keys)

        val notes = expectThrows(FireflyException.Validation::class.java) {
            repository.createLink("2", "650", "641", "x".repeat(ExtrasRules.MAX_NOTES_LENGTH + 1))
        }
        assertEquals(listOf(ExtrasRules.NOTES_TOO_LONG), notes.fieldErrors["notes"])
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a failed create other than 422 is mapped and emits nothing`() {
        on("POST", "transaction-links") {
            json("""{"message":"Internal Firefly III Exception: 200024: Source or destination does not exist.","exception":"UndisclosedException"}""", 500)
        }
        val repository = repository()
        withChanges(repository) { changes ->
            val error = expectThrows(FireflyException.Server::class.java) { repository.createLink("2", "650", "641") }
            assertEquals(500, error.code)
            assertEquals(0, changes.get())
        }
    }

    @Test
    fun `deleting a link sends DELETE with a content type and emits a change`() {
        on("DELETE", "transaction-links/12") { MockResponse().setResponseCode(204) }
        val repository = repository()
        withChanges(repository) { changes ->
            repository.deleteLink(" 12 ")
            assertEquals(1, changes.get())

            expectThrows(FireflyException.NotFound::class.java) { repository.deleteLink("13") }
            assertEquals(1, changes.get(), "a failed delete emits nothing")
        }
        val sent = requests()
        assertEquals(listOf("DELETE transaction-links/12", "DELETE transaction-links/13"), sent.map { it.line() })
        assertTrue(sent[0].getHeader("Content-Type")!!.startsWith("application/json"), "else 415")
    }

    // ------------------------------------------------------------------------------------------------- insights

    private fun NamedAmount.short(): String = "${id ?: "-"}:$name:${amount.toPlainString()} ${currency.code}"

    @Test
    fun `expenses by counterparty are positive, one per account and currency, without zero rows, largest first`() = runBlocking<Unit> {
        on("GET", "insight/expense/expense") {
            json(
                """[
                 {"id":"170","name":"Obchod A","difference":"-1360.000000000000","difference_float":-1360,"currency_id":"31","currency_code":"CZK"},
                 {"id":"5","name":"Cash account","difference":"-200.5","difference_float":-200.5,"currency_id":"31","currency_code":"CZK"},
                 {"id":"170","name":"Obchod A","difference":"-40.000000000000","difference_float":-40,"currency_id":"31","currency_code":"CZK"},
                 {"id":"171","name":"Hotel","difference":"-55.250000000000","difference_float":-55.25,"currency_id":"2","currency_code":"EUR"},
                 {"id":"172","name":"Nic","difference":"0","difference_float":0,"currency_id":"31","currency_code":"CZK"},
                 {"name":"bez id","difference":"-999","currency_id":"31","currency_code":"CZK"}
                ]""",
            )
        }
        // Nothing was paid with a foreign amount.
        on("GET", "search/transactions") { json("""{"data":[],"meta":{"pagination":{"total":0,"count":0,"per_page":50,"current_page":1,"total_pages":1}}}""") }
        val rows = repository().expensesByCounterparty(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))

        assertEquals(listOf("170:Obchod A:1400.00 CZK", "5:Cash account:200.50 CZK", "171:Hotel:55.25 EUR"), rows.map { it.short() })
        assertEquals("Kč", rows[0].currency.symbol, "the primary currency object")
        val insight = requests().single { it.endpoint() == "insight/expense/expense" }
        assertEquals("2026-12-01", insight.query("start"))
        assertEquals("2026-12-31", insight.query("end"))
    }

    @Test
    fun `expenses by tag drop rows without an id and add the untagged totals`() = runBlocking<Unit> {
        on("GET", "insight/expense/tag") {
            json(
                """[
                 {"id":"3","name":"dovolená","difference":"-300","currency_id":"31","currency_code":"CZK"},
                 {"id":"4","name":"auto","difference":"-1200","currency_id":"31","currency_code":"CZK"},
                 {"difference":"-12","currency_id":"2","currency_code":"EUR"}
                ]""",
            )
        }
        on("GET", "insight/expense/no-tag") {
            json("""[{"difference":"-500.000000000000","currency_id":"31","currency_code":"CZK"}]""")
        }
        val rows = repository().expensesByTag(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 10))

        assertEquals(listOf("4:auto:1200.00 CZK", "-:Bez štítku:500.00 CZK", "3:dovolená:300.00 CZK"), rows.map { it.short() })
        val sent = requests().filter { it.endpoint().startsWith("insight/") }
        assertEquals(setOf("insight/expense/tag", "insight/expense/no-tag"), sent.map { it.endpoint() }.toSet())
        for (request in sent) {
            assertEquals("2026-12-10", request.query("start"), "a single day is allowed here")
            assertEquals("2026-12-10", request.query("end"))
        }
    }

    @Test
    fun `income by revenue keeps positive rows and orders a reversed range`() = runBlocking<Unit> {
        on("GET", "insight/income/revenue") {
            json(
                """[
                 {"id":"90","name":"Zaměstnavatel","difference":"45000.000000000000","currency_id":"31","currency_code":"CZK"},
                 {"id":"91","name":"Úroky","difference":"12.300000000000","currency_id":"31","currency_code":"CZK"}
                ]""",
            )
        }
        val rows = repository().incomeByRevenue(LocalDate.of(2026, 12, 31), LocalDate.of(2026, 1, 1))

        assertEquals(listOf("90:Zaměstnavatel:45000.00 CZK", "91:Úroky:12.30 CZK"), rows.map { it.short() })
        val insight = requests().single { it.endpoint() == "insight/income/revenue" }
        assertEquals("2026-01-01", insight.query("start"))
        assertEquals("2026-12-31", insight.query("end"))
    }

    @Test
    fun `a payment with a foreign amount counts only in its own currency`() = runBlocking<Unit> {
        fun insight(sign: String) = json(
            """[
             {"id":"10","name":"Albert","difference":"${sign}12000","currency_id":"31","currency_code":"CZK"},
             {"id":"11","name":"Hotel","difference":"${sign}2500","currency_id":"31","currency_code":"CZK"},
             {"id":"11","name":"Hotel","difference":"${sign}100","currency_id":"2","currency_code":"EUR"}
            ]""",
        )
        on("GET", "insight/expense/expense") { insight("-") }
        on("GET", "insight/income/revenue") { insight("") }
        on("GET", "search/transactions") {
            json(
                """{"data":[{"type":"transactions","id":"70","attributes":{"transactions":[{"transaction_journal_id":"71","source_id":"11",
                 "destination_id":"11","amount":"2500","currency_code":"CZK","foreign_amount":"100.00","foreign_currency_code":"EUR"}]}}],
                 "meta":{"pagination":{"total":1,"count":1,"per_page":50,"current_page":1,"total_pages":1}}}""",
            )
        }
        val (start, end) = LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31)
        val own = listOf("10:Albert:12000.00 CZK", "11:Hotel:2500.00 CZK")
        assertEquals(own, repository().expensesByCounterparty(start, end).map { it.short() })
        assertEquals(own, repository().incomeByRevenue(start, end).map { it.short() })
        val rest = "foreign_amount_more:0 date_after:2026-12-01 date_before:2026-12-31"
        val searches = requests().filter { it.endpoint() == "search/transactions" }.map { it.query("query") }
        assertEquals(listOf("type:withdrawal $rest", "type:deposit $rest"), searches)
    }

    @Test
    fun `insights still work when the primary currency cannot be read`() = runBlocking<Unit> {
        on("GET", "currencies/primary") { json("""{"message":"boom","exception":"UndisclosedException"}""", 500) }
        on("GET", "insight/income/revenue") {
            json("""[{"id":"90","name":"Plat","difference":"10","currency_id":"31","currency_code":"CZK"}]""")
        }
        val row = repository().incomeByRevenue(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).single()
        assertEquals("CZK", row.currency.code)
        assertEquals(0, BigDecimal.TEN.compareTo(row.amount))
    }

    // ------------------------------------------------------------------------------------------------- export

    private val header = ExportCsv.TRANSACTION_COLUMNS.joinToString(",") + "\n"

    /** A data row of the server (52 fields: recurrence_date is never written). */
    private fun csvRow(journal: Int, date: String, description: String, amount: String, notes: String = ""): String {
        val values = MutableList(52) { "" }
        values[0] = "1"
        values[1] = journal.toString()
        values[2] = journal.toString()
        values[6] = "Withdrawal"
        values[7] = "CZK"
        values[8] = amount
        values[14] = description
        values[15] = date
        values[27] = notes
        return values.joinToString(",") + "\n"
    }

    private fun csvResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/octet-stream")
        .setHeader("Content-Disposition", "attachment; filename=2026-12-10-14-03-22-export-transactions.csv")
        .setBody(body)

    @Test
    fun `the export streams the CSV unchanged into the target with start, end and type`() = runBlocking<Unit> {
        val csv = header +
            csvRow(902, "2026-12-10T00:00:00+01:00", "\"Nákup, potraviny\"", "'-1360.00", "\"první řádek\nřádek \"\"dva\"\"\"") +
            csvRow(901, "2026-12-01T00:00:00+01:00", "Výplata", "45000.00")
        on("GET", "data/export/transactions") { csvResponse(csv) }
        val target = File(dir, "out/export.csv")

        repository().exportTransactionsCsv(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10), target)

        assertArrayEquals(csv.toByteArray(Charsets.UTF_8), target.readBytes())
        val sent = requests().single()
        assertEquals("GET data/export/transactions", sent.line())
        assertEquals("2026-12-01", sent.query("start"))
        assertEquals("2026-12-10", sent.query("end"))
        assertEquals("csv", sent.query("type"))
        assertNull(sent.query("accounts"), "never an empty filter")
        assertEquals("application/json", sent.getHeader("Accept"), "text/csv would be 406")
        assertEquals("Bearer test-token", sent.getHeader("Authorization"))
        assertTrue(dir.resolve("out").listFiles()!!.all { it.name == "export.csv" }, "no temporary file left")
    }

    @Test
    fun `a single-day export asks for the next day too and keeps only the rows of that day`() = runBlocking<Unit> {
        val day = csvRow(903, "2026-12-10T18:30:00+01:00", "\"Večeře, restaurace\"", "'-850.00", "\"poznámka\nna dva řádky\"")
        val dayEarly = csvRow(901, "2026-12-10T00:00:00+01:00", "Snídaně", "'-120.00")
        val next = csvRow(904, "2026-12-11T00:00:00+01:00", "Zítra", "'-99.00", "\"jiná, poznámka\n2026-12-10\"")
        on("GET", "data/export/transactions") { csvResponse(header + next + day + dayEarly) }
        val target = File(dir, "den.csv")

        repository().exportTransactionsCsv(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 10), target)

        assertEquals(header + day + dayEarly, target.readText(Charsets.UTF_8))
        val sent = requests().single()
        assertEquals("2026-12-10", sent.query("start"))
        assertEquals("2026-12-11", sent.query("end"), "start must be strictly before end")
    }

    @Test
    fun `an export error is mapped and leaves no file behind`() = runBlocking<Unit> {
        on("GET", "data/export/transactions") {
            json("""{"message":"The start must be a date before end.","errors":{"start":["The start must be a date before end."]}}""", 422)
        }
        val target = File(dir, "chyba.csv")

        val error = expectThrows(FireflyException.Validation::class.java) {
            repository().exportTransactionsCsv(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10), target)
        }

        assertEquals(listOf("The start must be a date before end."), error.fieldErrors["start"])
        assertFalse(target.exists())
        assertTrue(dir.listFiles()!!.isEmpty(), "no temporary file left")
    }

    @Test
    fun `a JSON answer instead of the CSV is an error`() = runBlocking<Unit> {
        on("GET", "data/export/transactions") { json("""{"data":[]}""") }
        val target = File(dir, "json.csv")
        expectThrows(FireflyException.Server::class.java) {
            repository().exportTransactionsCsv(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10), target)
        }
        assertFalse(target.exists())
    }

    @Test
    fun `an existing file is replaced only by a complete export`() = runBlocking<Unit> {
        val target = File(dir, "export.csv").apply { writeText("old") }
        on("GET", "data/export/transactions") { json("""{"message":"Internal Firefly III Exception: x","exception":"UndisclosedException"}""", 500) }
        expectThrows(FireflyException.Server::class.java) {
            repository().exportTransactionsCsv(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10), target)
        }
        assertEquals("old", target.readText())
    }

    @Test
    fun `the export client is the shared client with long timeouts`() {
        val shared = ApiClientFactory.createClient("test-token", enableHttpLogging = false)
        val export = RemoteExtrasRepository.exportClient(shared)

        assertSame(shared.connectionPool, export.connectionPool, "derived with newBuilder(), not a fresh client")
        assertSame(shared.dispatcher, export.dispatcher)
        assertEquals(shared.interceptors, export.interceptors, "token, Accept and redirect/HTML checks kept")
        assertFalse(export.followRedirects)
        assertEquals(TimeUnit.MINUTES.toMillis(RemoteExtrasRepository.EXPORT_READ_TIMEOUT_MINUTES).toInt(), export.readTimeoutMillis)
        assertEquals(TimeUnit.MINUTES.toMillis(RemoteExtrasRepository.EXPORT_CALL_TIMEOUT_MINUTES).toInt(), export.callTimeoutMillis)
        assertEquals(shared.connectTimeoutMillis, export.connectTimeoutMillis)
    }

    // ------------------------------------------------------------------------------------------------- setup

    @Test
    fun `without credentials every call is NotConfigured`() = runBlocking<Unit> {
        settings.current = null
        val repository = repository()
        expectThrows(FireflyException.NotConfigured::class.java) { repository.linkTypes() }
        expectThrows(FireflyException.NotConfigured::class.java) { repository.createLink("1", "2", "3") }
        expectThrows(FireflyException.NotConfigured::class.java) {
            repository.exportTransactionsCsv(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), File(dir, "x.csv"))
        }
        assertEquals(0, server.requestCount)
    }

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
