package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.Fixtures
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Request bodies and call sequences of [RemoteManagementRepository] against MockWebServer, with SYNTHETIC fixtures
 * (app/src/test/resources/fixtures/mgmt_*.json). The rules checked here are in docs/API_MANAGEMENT_NOTES.md.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteManagementRepositoryTest {

    private lateinit var server: MockWebServer
    private val settings = FakeSettings()

    /** "METHOD relative/path" (no query) -> response. Unknown routes answer 404. */
    private val routes = ConcurrentHashMap<String, () -> MockResponse>()

    /** Like [routes], for answers that depend on what was sent. */
    private val answers = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                answers["${request.method} ${request.endpoint()}"]?.invoke(request)
                    ?: routes["${request.method} ${request.endpoint()}"]?.invoke()
                    ?: json("""{"message":"Resource not found","exception":"NotFoundHttpException"}""", 404)
        }
        server.start()
        settings.current = Credentials(server.url("/firefly").toString().trimEnd('/'), "test-token")
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private val today = LocalDate.of(2026, 12, 10)

    private fun repository() = RemoteManagementRepository(
        settings = settings,
        apiFactory = { credentials -> RemoteManagementRepository.createApi(credentials, enableHttpLogging = false, slow = false) },
        clock = Clock.fixed(today.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC),
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/vnd.api+json")
        .setBody(body)

    private fun on(method: String, path: String, fixture: String, code: Int = 200) {
        val body = Fixtures.read(fixture)
        routes["$method $path"] = { json(body, code) }
    }

    private fun onNoContent(method: String, path: String) {
        routes["$method $path"] = { MockResponse().setResponseCode(204) }
    }

    private var taken = 0

    /** The requests that reached the server since the last call, in arrival order. */
    private fun requests(): List<RecordedRequest> = List(server.requestCount - taken) {
        server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("Missing request")
    }.also { taken += it.size }

    private fun List<RecordedRequest>.writes(): List<RecordedRequest> = filter { it.method != "GET" }

    private fun RecordedRequest.endpoint(): String = requestUrl!!.encodedPath.removePrefix("/firefly/api/v1/")

    private fun RecordedRequest.query(name: String): String? = requestUrl!!.queryParameter(name)

    private fun RecordedRequest.line(): String = "$method ${endpoint()}"

    private fun RecordedRequest.jsonBody(): JsonObject = FireflyJson.parseToJsonElement(body.readUtf8()).jsonObject

    private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

    private fun JsonObject.arr(key: String): JsonArray = getValue(key).jsonArray

    private suspend fun <T : Throwable> expectThrows(type: Class<T>, block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (type.isInstance(e)) return type.cast(e)
            throw AssertionError("Expected ${type.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${type.simpleName} but nothing was thrown")
    }

    private fun TestScope.watchChanges(repository: RemoteManagementRepository) =
        backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { repository.changes.first() }

    /** No explicit JSON null anywhere (rules must never send one). */
    private fun assertNoNulls(element: JsonElement, path: String = "$") {
        when (element) {
            is JsonNull -> throw AssertionError("null at $path")
            is JsonObject -> element.forEach { (key, value) -> assertNoNulls(value, "$path.$key") }
            is JsonArray -> element.forEachIndexed { index, value -> assertNoNulls(value, "$path[$index]") }
            else -> Unit
        }
    }

    // ---- Accounts ----

    @Test
    fun `asset account create sends role, currency, opening and virtual balance`() = runTest {
        on("POST", "accounts", "account_single.json")
        val repository = repository()
        val changed = watchChanges(repository)

        val account = repository.createAccount(
            AccountDraft(
                name = "  Nový účet ",
                type = AccountType.ASSET,
                role = AccountRole.SAVING,
                currencyCode = "CZK",
                iban = "CZ65 0800 0000 1920 0014 5399",
                openingBalance = BigDecimal("-120.50"),
                openingBalanceDate = LocalDate.of(2026, 1, 1),
                virtualBalance = BigDecimal("500"),
                notes = "",
                groupTitle = "Rodina",
            ),
        )

        assertEquals("1", account.id)
        val body = requests().single().jsonBody()
        assertEquals("Nový účet", body.str("name"))
        assertEquals("asset", body.str("type"))
        assertEquals("savingAsset", body.str("account_role"))
        assertEquals("CZK", body.str("currency_code"))
        assertEquals("CZ6508000000192000145399", body.str("iban"))
        assertEquals("-120.50", body.str("opening_balance"))
        assertEquals("2026-01-01", body.str("opening_balance_date"))
        assertEquals("500", body.str("virtual_balance"))
        assertEquals("Rodina", body.str("object_group_title"))
        assertEquals(JsonPrimitive(true), body["active"])
        assertEquals(JsonPrimitive(true), body["include_net_worth"])
        assertFalse(body.containsKey("notes"))
        assertFalse(body.containsKey("liability_type"))
        assertFalse(body.containsKey("object_group_id"))
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `liability create sends a positive opening balance with type and direction`() = runTest {
        on("POST", "accounts", "account_single.json")

        repository().createAccount(
            AccountDraft(
                name = "Hypotéka",
                type = AccountType.LIABILITY,
                currencyCode = "CZK",
                openingBalance = BigDecimal("1500000.00"),
                openingBalanceDate = LocalDate.of(2025, 6, 1),
                virtualBalance = BigDecimal("100"), // not for liabilities: ignored
                liabilityType = LiabilityType.MORTGAGE,
                liabilityDirection = LiabilityDirection.DEBIT,
                interest = BigDecimal("4.250"),
                interestPeriod = InterestPeriod.MONTHLY,
            ),
        )

        val body = requests().single().jsonBody()
        assertEquals("liabilities", body.str("type"))
        assertEquals("mortgage", body.str("liability_type"))
        assertEquals("debit", body.str("liability_direction"))
        assertEquals("1500000.00", body.str("opening_balance"))
        assertEquals("2025-06-01", body.str("opening_balance_date"))
        assertEquals("4.25", body.str("interest"))
        assertEquals("monthly", body.str("interest_period"))
        assertFalse(body.containsKey("account_role"))
        assertFalse(body.containsKey("virtual_balance"))
    }

    @Test
    fun `invalid account drafts are rejected before anything is sent`() = runTest {
        val repository = repository()
        val noRole = expectThrows(FireflyException.Validation::class.java) {
            repository.createAccount(AccountDraft(name = "Účet", type = AccountType.ASSET))
        }
        assertTrue(noRole.fieldErrors.containsKey("account_role"))
        val negativeDebt = expectThrows(FireflyException.Validation::class.java) {
            repository.createAccount(
                AccountDraft(
                    name = "Dluh", type = AccountType.LIABILITY, liabilityType = LiabilityType.DEBT,
                    liabilityDirection = LiabilityDirection.DEBIT, openingBalance = BigDecimal("-10"),
                    openingBalanceDate = today,
                ),
            )
        }
        assertTrue(negativeDebt.fieldErrors.containsKey("opening_balance"))
        val cash = expectThrows(FireflyException.Validation::class.java) {
            repository.createAccount(AccountDraft(name = "Hotovost", type = AccountType.CASH))
        }
        assertTrue(cash.fieldErrors.containsKey("type"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `account draft is prefilled from the stored account`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("GET", "accounts/9", "mgmt_account_liability.json")
        val repository = repository()

        val asset = repository.accountDraft("5")
        assertEquals(AccountType.ASSET, asset.type)
        assertEquals(AccountRole.DEFAULT, asset.role)
        assertEquals(BigDecimal("1000.00"), asset.openingBalance)
        assertEquals(LocalDate.of(2025, 1, 1), asset.openingBalanceDate)
        assertNull(asset.virtualBalance)
        assertEquals("Rodina", asset.groupTitle)
        assertEquals("CZK", asset.currencyCode)

        val liability = repository.accountDraft("9")
        assertEquals(AccountType.LIABILITY, liability.type)
        assertEquals(BigDecimal("50000.00"), liability.openingBalance) // positive; the direction gives the sign
        assertEquals(LiabilityType.LOAN, liability.liabilityType)
        assertEquals(LiabilityDirection.DEBIT, liability.liabilityDirection)
        assertEquals(BigDecimal("4.5"), liability.interest)
        assertEquals(InterestPeriod.MONTHLY, liability.interestPeriod)
        assertEquals("", liability.groupTitle)
    }

    @Test
    fun `account update never sends type and sends only real changes`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5")

        // A draft that claims another family must not change anything about the type.
        repository.updateAccount("5", draft.copy(name = "Přejmenovaný účet", type = AccountType.EXPENSE, notes = null))

        val put = requests().last()
        assertEquals("PUT accounts/5", put.line())
        val body = put.jsonBody()
        assertFalse(body.containsKey("type"))
        assertFalse(body.containsKey("account_type_name"))
        assertEquals("Přejmenovaný účet", body.str("name"))
        assertEquals("", body.str("notes")) // cleared
        assertFalse(body.containsKey("account_role")) // unchanged
        // Unchanged optional values are not re-sent (the opening balance journal is not rewritten).
        listOf("opening_balance", "opening_balance_date", "virtual_balance", "iban", "account_number",
            "currency_code", "object_group_title", "object_group_id", "order", "latitude").forEach {
            assertFalse(body.containsKey(it), it)
        }
    }

    /** Account 5 as the server sends it with `false`; [stored] is what its export says: "" = no value at all, "0" = left out. */
    private fun accountLeftOut(stored: String) {
        val account = Fixtures.read("mgmt_account_asset.json").replace("\"include_net_worth\": true", "\"include_net_worth\": false")
        routes["GET accounts/5"] = { json(account) }
        routes["PUT accounts/5"] = { json(account) }
        routes["GET data/export/accounts"] = {
            MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(
                "user_id,account_id,created_at,type,name,in_net_worth,interest\n" +
                    "1,4,2025-01-01,\"Asset account\",\"Jiný, účet\",1,\n" +
                    "1,5,2025-01-01,\"Asset account\",\"Běžný \"\"hlavní\"\"\",$stored,\n",
            )
        }
    }

    @Test
    fun `an edit does not take an account of the server's wizard out of the net worth`() = runTest {
        accountLeftOut(stored = "")
        val repository = repository()
        val draft = repository.accountDraft("5")
        assertTrue(draft.includeInNetWorth, "it has no value on the server, so it counts")
        requests()

        val saved = repository.updateAccount("5", draft.copy(notes = "jen poznámka"))
        assertFalse(requests().writes().single().jsonBody().containsKey("include_net_worth"))
        assertTrue(saved.includeInNetWorth)

        // The user's own choice is sent, and from then on the server's word is right.
        val left = repository.updateAccount("5", draft.copy(includeInNetWorth = false))
        assertEquals(JsonPrimitive(false), requests().writes().single().jsonBody()["include_net_worth"])
        assertFalse(left.includeInNetWorth)
    }

    @Test
    fun `an account is archived or brought back only by the user's choice`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5").let { it.copy(storedActive = it.active) }
        requests()
        suspend fun sent(draft: AccountDraft): JsonElement? {
            repository.updateAccount("5", draft)
            return requests().writes().single().jsonBody()["active"]
        }
        assertNull(sent(draft.copy(notes = "x")))
        assertEquals(JsonPrimitive(false), sent(draft.copy(active = false)))
        // Archived on the web since the form was opened: only its name changes here.
        val archived = Fixtures.read("mgmt_account_asset.json").replace("\"active\": true", "\"active\": false")
        routes["GET accounts/5"] = { json(archived) }
        assertNull(sent(draft.copy(name = "Jiný název")))
        // Not known what it was before (a save without an answer): compared with what the server has now.
        assertEquals(JsonPrimitive(true), sent(draft.copy(storedActive = null)))
        assertNull(sent(draft.copy(active = false, storedActive = null)))
    }

    @Test
    fun `an account left out by the user stays so and can be counted again`() = runTest {
        accountLeftOut(stored = "0")
        val repository = repository()
        val draft = repository.accountDraft("5")
        assertFalse(draft.includeInNetWorth)
        requests()

        repository.updateAccount("5", draft.copy(name = "Jiný název"))
        assertFalse(requests().writes().single().jsonBody().containsKey("include_net_worth"))
        repository.updateAccount("5", draft.copy(includeInNetWorth = true))
        assertEquals(JsonPrimitive(true), requests().writes().single().jsonBody()["include_net_worth"])
    }

    @Test
    fun `an edit leaves the net worth flag alone also when the export cannot be read`() = runTest {
        accountLeftOut(stored = "")
        routes["GET data/export/accounts"] = { json("""{"message":"boom"}""", 500) }
        val repository = repository()
        val draft = repository.accountDraft("5")
        assertFalse(draft.includeInNetWorth) // the server's word is all there is
        // It can be read again meanwhile: what counts is what the editor showed.
        accountLeftOut(stored = "")
        requests()
        repository.updateAccount("5", draft.copy(notes = "x"))
        assertFalse(requests().writes().single().jsonBody().containsKey("include_net_worth"))
    }

    @Test
    fun `a new credit card role is sent with the card fields`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5").copy(role = AccountRole.CREDIT_CARD)

        val missingDate = expectThrows(FireflyException.Validation::class.java) { repository.updateAccount("5", draft) }
        assertTrue(missingDate.fieldErrors.containsKey("monthly_payment_date"))
        assertTrue(requests().writes().isEmpty())

        repository.updateAccount("5", draft.copy(monthlyPaymentDate = LocalDate.of(2026, 12, 20)))
        val body = requests().writes().single().jsonBody()
        assertEquals("ccAsset", body.str("account_role"))
        assertEquals("monthlyFull", body.str("credit_card_type"))
        assertEquals("2026-12-20", body.str("monthly_payment_date"))
    }

    @Test
    fun `account update deletes a cleared opening balance and resets a cleared virtual balance`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5")

        repository.updateAccount("5", draft.copy(openingBalance = null, openingBalanceDate = null, iban = " ", groupTitle = ""))

        val body = requests().last().jsonBody()
        assertEquals(JsonNull, body["opening_balance"])
        assertFalse(body.containsKey("opening_balance_date"))
        assertEquals(JsonNull, body["iban"])
        assertEquals("", body.str("object_group_title")) // detach
        assertFalse(body.containsKey("virtual_balance")) // stored 0, still none
    }

    @Test
    fun `liability update resends the opening balance with the direction when the direction changes`() = runTest {
        on("GET", "accounts/9", "mgmt_account_liability.json")
        on("PUT", "accounts/9", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("9")

        repository.updateAccount("9", draft.copy(liabilityDirection = LiabilityDirection.CREDIT))

        val body = requests().last().jsonBody()
        assertFalse(body.containsKey("type"))
        assertEquals("credit", body.str("liability_direction"))
        assertEquals("loan", body.str("liability_type"))
        assertEquals("50000.00", body.str("opening_balance"))
        assertEquals("2025-03-01", body.str("opening_balance_date"))
        assertEquals("4.5", body.str("interest"))
        assertEquals("monthly", body.str("interest_period"))
        assertFalse(body.containsKey("virtual_balance"))
    }

    /**
     * Account 5 with a server that behaves like Firefly III 6.7.23: a new currency is stored, but the opening balance sent
     * with it is still booked in the old one.
     */
    private class CurrencyServer(var currency: String = "CZK", var booked: String = "CZK", var failOpening: Boolean = false)

    private fun currencyServer(id: String, fixture: String): CurrencyServer {
        val state = CurrencyServer()
        fun account() = json(Fixtures.read(fixture).replace("\"currency_code\": \"CZK\"", "\"currency_code\": \"${state.currency}\""))
        routes["GET accounts/$id"] = { account() }
        answers["PUT accounts/$id"] = { request ->
            val body = FireflyJson.parseToJsonElement(request.body.clone().readUtf8()).jsonObject
            val sentCurrency = body.str("currency_code")
            if (state.failOpening && sentCurrency == null && "opening_balance" in body) {
                json("""{"message":"boom"}""", 502)
            } else {
                if ("opening_balance" in body) state.booked = state.currency
                if (sentCurrency != null) state.currency = sentCurrency
                account()
            }
        }
        return state
    }

    @Test
    fun `the opening balance follows the account into another currency`() = runTest {
        val state = currencyServer("5", "mgmt_account_asset.json")
        val repository = repository()
        val draft = repository.accountDraft("5")
        requests()

        repository.updateAccount("5", draft.copy(currencyCode = "EUR"))
        val (first, second) = requests().writes().map { it.jsonBody() }.also { assertEquals(2, it.size) }
        assertEquals("EUR", first.str("currency_code"))
        assertFalse(first.containsKey("opening_balance"))
        // The time of the stored date stays: the server would add the time of now to a day alone.
        assertEquals(mapOf("opening_balance" to "1000.00", "opening_balance_date" to "2025-01-01T00:00:00+01:00"), second.keys.associateWith { second.str(it) })
        assertEquals("EUR", state.booked)

        // Nothing more to follow: the next edit is one request again.
        repository.updateAccount("5", draft.copy(currencyCode = null, notes = "x"))
        assertFalse(requests().writes().single().jsonBody().containsKey("opening_balance"))
    }

    @Test
    fun `a changed opening balance goes in both requests of a new currency`() = runTest {
        val state = currencyServer("5", "mgmt_account_asset.json")
        val repository = repository()
        val draft = repository.accountDraft("5")
        requests()
        repository.updateAccount("5", draft.copy(currencyCode = "EUR", openingBalance = BigDecimal("40.50"), openingBalanceDate = LocalDate.of(2025, 2, 1)))
        for (body in requests().writes().map { it.jsonBody() }.also { assertEquals(2, it.size) }) {
            assertEquals("40.50" to "2025-02-01", body.str("opening_balance") to body.str("opening_balance_date"))
        }
        assertEquals("EUR", state.booked)

        // Without an opening balance there is nothing to follow.
        repository.updateAccount("5", draft.copy(currencyCode = "USD", openingBalance = null, openingBalanceDate = null))
        assertEquals(JsonNull, requests().writes().single().jsonBody()["opening_balance"])
    }

    /** The server gives a new one the currency of its hidden opposite account, which may be one the account had before. */
    @Test
    fun `a new opening balance of a stored account is sent twice`() = runTest {
        val none = Fixtures.read("mgmt_account_asset.json").replace("\"opening_balance\": \"1000.00\"", "\"opening_balance\": \"0\"")
            .replace("\"opening_balance_date\": \"2025-01-01T00:00:00+01:00\"", "\"opening_balance_date\": null")
        routes["GET accounts/5"] = { json(none) }
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5")
        assertNull(draft.openingBalance)
        repository.updateAccount("5", draft.copy(notes = "x"))
        assertEquals(1, requests().writes().size)
        repository.updateAccount("5", draft.copy(openingBalance = BigDecimal("20"), openingBalanceDate = LocalDate.of(2026, 12, 1)))
        val bodies = requests().writes().map { it.jsonBody() }
        assertEquals(listOf("20", "20"), bodies.map { it.str("opening_balance") })
        assertEquals(setOf("opening_balance", "opening_balance_date"), bodies.last().keys)
    }

    @Test
    fun `the start of a debt follows with its direction`() = runTest {
        val state = currencyServer("9", "mgmt_account_liability.json")
        val repository = repository()
        val draft = repository.accountDraft("9")
        requests()
        repository.updateAccount("9", draft.copy(currencyCode = "EUR"))
        val second = requests().writes().map { it.jsonBody() }.also { assertEquals(2, it.size) }.last()
        assertEquals("debit", second.str("liability_direction"))
        assertEquals("50000.00", second.str("opening_balance"))
        assertEquals("EUR", state.booked)
    }

    @Test
    fun `an opening balance that could not follow is sent with the next save`() = runTest {
        val state = currencyServer("5", "mgmt_account_asset.json")
        val repository = repository()
        val draft = repository.accountDraft("5").copy(currencyCode = "EUR")
        state.failOpening = true
        var changes = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.changes.collect { changes++ } }
        expectThrows(FireflyException.Server::class.java) { repository.updateAccount("5", draft) }
        assertEquals("EUR" to "CZK", state.currency to state.booked)
        assertTrue(changes > 0, "the account has a new currency, so the lists load again")
        requests()

        // Saved again as it was: the currency is there already, the opening balance is not.
        state.failOpening = false
        repository.updateAccount("5", draft)
        assertEquals("EUR", state.booked)
        assertEquals(listOf(false, true), requests().writes().map { "opening_balance" in it.jsonBody() })
        repository.updateAccount("5", draft)
        assertEquals(1, requests().writes().size)
    }

    @Test
    fun `a write whose answer was lost emits a change, a refused one does not`() = runTest {
        val repository = repository()
        var changes = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.changes.collect { changes++ } }
        for ((code, expected) in listOf(502 to 1, 404 to 2, 422 to 2, 403 to 2)) {
            routes["DELETE categories/3"] = { json("""{"message":"boom"}""", code) }
            assertTrue(runCatching { repository.deleteCategory("3") }.exceptionOrNull() is FireflyException, "$code")
            assertEquals(expected, changes, "$code")
        }
    }

    @Test
    fun `account delete answers 204 and emits a change`() = runTest {
        onNoContent("DELETE", "accounts/5")
        val repository = repository()
        val changed = watchChanges(repository)

        repository.deleteAccount("5")

        val request = requests().single()
        assertEquals("DELETE accounts/5", request.line())
        assertEquals("application/json", request.getHeader("Content-Type"))
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `currencies are enabled first, then by code`() = runTest {
        on("GET", "currencies", "mgmt_currencies.json")
        assertEquals(listOf("CZK", "USD", "EUR", "GBP"), repository().currencies().map { it.code })
    }

    @Test
    fun `an unchanged negative virtual balance is left out and a cleared one is reset`() = runTest {
        val stored = Fixtures.read("mgmt_account_asset.json").replace("\"virtual_balance\": \"0.00\"", "\"virtual_balance\": \"-5000.00\"")
        routes["GET accounts/5"] = { json(stored) }
        on("PUT", "accounts/5", "account_single.json")
        val repository = repository()
        val draft = repository.accountDraft("5")
        assertEquals(0, BigDecimal("-5000").compareTo(draft.virtualBalance))

        repository.updateAccount("5", draft.copy(name = "Karta"))
        assertFalse(requests().writes().single().jsonBody().containsKey("virtual_balance"))
        repository.updateAccount("5", draft.copy(virtualBalance = null))
        assertEquals(JsonNull, requests().writes().single().jsonBody()["virtual_balance"])
    }

    // ---- Errors ----

    @Test
    fun `422 becomes a validation error with field keys and no change is emitted`() = runTest {
        on("POST", "categories", "error_422_laravel.json", code = 422)
        val repository = repository()
        val changed = watchChanges(repository)

        val error = expectThrows(FireflyException.Validation::class.java) {
            repository.createCategory(CategoryDraft(name = "Jídlo"))
        }

        assertEquals(listOf("The amount must be more than zero."), error.fieldErrors["transactions.0.amount"])
        assertTrue(error.fieldErrors.containsKey("group_title"))
        advanceUntilIdle()
        assertFalse(changed.isCompleted)
    }

    @Test
    fun `not configured without credentials`() = runTest {
        settings.current = null
        expectThrows(FireflyException.NotConfigured::class.java) { repository().ruleGroups() }
        assertEquals(0, server.requestCount)
    }

    // ---- Categories, tags, object groups ----

    @Test
    fun `category update clears notes and detaches with an empty group title`() = runTest {
        on("PUT", "categories/11", "mgmt_category_single.json")

        val category = repository().updateCategory("11", CategoryDraft(name = "Jídlo", notes = null, groupTitle = ""))

        assertEquals("3", category.groupId)
        assertEquals("Rodina", category.groupTitle)
        val body = requests().single().jsonBody()
        assertEquals("Jídlo", body.str("name"))
        assertEquals("", body.str("notes"))
        assertEquals("", body.str("object_group_title"))
        assertFalse(body.containsKey("object_group_id"))
    }

    @Test
    fun `tag update resends the stored location unchanged`() = runTest {
        on("GET", "tags/7", "mgmt_tag_located.json")
        on("PUT", "tags/7", "mgmt_tag_located.json")

        val tag = repository().updateTag("7", TagDraft(name = "výlet na hory", description = null, date = null))

        assertEquals(LocalDate.of(2026, 7, 1), tag.date)
        val (get, put) = requests()
        assertEquals("GET tags/7", get.line())
        assertEquals("PUT tags/7", put.line())
        val body = put.jsonBody()
        assertEquals("výlet na hory", body.str("tag"))
        assertEquals(JsonNull, body["date"])
        assertEquals("", body.str("description"))
        val stored = FireflyJson.parseToJsonElement(Fixtures.read("mgmt_tag_located.json")).jsonObject
            .obj("data").obj("attributes")
        assertEquals(stored["latitude"], body["latitude"])
        assertEquals(stored["longitude"], body["longitude"])
        assertEquals(stored["zoom_level"], body["zoom_level"])
    }

    @Test
    fun `tag without a location sends no location keys`() = runTest {
        on("GET", "tags/12", "mgmt_tag_twelve.json")
        on("PUT", "tags/12", "mgmt_tag_twelve.json")

        repository().updateTag("12", TagDraft(name = "dvanáctka", date = LocalDate.of(2026, 8, 1)))

        val body = requests().last().jsonBody()
        assertEquals("2026-08-01", body.str("date"))
        assertFalse(body.containsKey("latitude"))
        assertFalse(body.containsKey("longitude"))
        assertFalse(body.containsKey("zoom_level"))
    }

    @Test
    fun `a tag named like another tag's id is never written by mistake`() = runTest {
        on("GET", "tags/12", "mgmt_tag_shadow.json") // the tag NAMED "12" has id 40
        on("GET", "tags/012", "mgmt_tag_twelve.json") // the leading zero skips the name lookup
        onNoContent("DELETE", "tags/012")

        repository().deleteTag("12")

        assertEquals(listOf("GET tags/12", "GET tags/012", "DELETE tags/012"), requests().map { it.line() })
    }

    @Test
    fun `tag transactions send a period only with both bounds`() = runTest {
        on("GET", "tags/7", "mgmt_tag_located.json")
        on("GET", "tags/7/transactions", "mgmt_empty_list.json")
        val repository = repository()

        repository.tagTransactions("7", 2, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1))
        repository.tagTransactions("7", 1)

        val (_, limited, all) = requests()
        assertEquals("GET tags/7/transactions", limited.line())
        assertEquals(listOf("2026-12-01", "2026-12-01", "2"), listOf("start", "end", "page").map { limited.query(it) })
        assertEquals(listOf(null, null), listOf("start", "end").map { all.query(it) })
    }

    @Test
    fun `object groups are sorted by order`() = runTest {
        on("GET", "object-groups", "mgmt_object_groups.json")
        assertEquals(listOf("Rodina", "Práce"), repository().objectGroups().map { it.title })
    }

    @Test
    fun `object group delete detaches every member before the DELETE`() = runTest {
        on("GET", "accounts", "mgmt_accounts_grouped.json")
        on("GET", "categories", "mgmt_categories_grouped.json")
        on("GET", "object-groups/3/piggy-banks", "mgmt_object_group_piggy_banks.json")
        on("GET", "object-groups/3/bills", "mgmt_object_group_bills.json")
        on("PUT", "accounts/5", "account_single.json")
        on("PUT", "accounts/8", "account_single.json")
        on("PUT", "categories/11", "mgmt_category_single.json")
        on("PUT", "subscriptions/31", "mgmt_subscription.json")
        on("PUT", "piggy-banks/21", "piggy_bank_single.json")
        onNoContent("DELETE", "object-groups/3")
        val repository = repository()
        val changed = watchChanges(repository)

        repository.deleteObjectGroup("3")

        val all = requests()
        assertEquals("all", all.first { it.line() == "GET accounts" }.query("type"))
        val writes = all.writes()
        assertEquals("DELETE object-groups/3", writes.last().line())
        val detaches = writes.dropLast(1)
        assertEquals(
            setOf("PUT accounts/5", "PUT accounts/8", "PUT categories/11", "PUT subscriptions/31", "PUT piggy-banks/21"),
            detaches.map { it.line() }.toSet(),
        )
        assertEquals(5, detaches.size)
        detaches.forEach { request ->
            val body = request.jsonBody()
            if (request.endpoint().startsWith("piggy-banks/")) {
                assertEquals(JsonObject(mapOf("object_group_title" to JsonPrimitive(""))), body)
            } else {
                assertEquals(JsonObject(mapOf("object_group_id" to JsonPrimitive(0))), body)
            }
        }
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `object group members are filtered by group id`() = runTest {
        on("GET", "accounts", "mgmt_accounts_grouped.json")
        on("GET", "categories", "mgmt_categories_grouped.json")
        on("GET", "object-groups/3/piggy-banks", "mgmt_object_group_piggy_banks.json")
        on("GET", "object-groups/3/bills", "mgmt_object_group_bills.json")

        val members = repository().objectGroupMembers("3")

        // filter[object_group_id] returns nothing on v6.7.15 (checked live): every account is loaded and filtered here.
        val accountsRequest = requests().first { it.line() == "GET accounts" }
        assertNull(accountsRequest.query("filter[object_group_id]"))
        assertEquals("all", accountsRequest.query("type"))
        assertEquals(listOf("5", "8"), members.accounts.map { it.id })
        assertEquals(listOf("3", "3"), members.accounts.map { it.groupId })
        assertEquals(listOf("11"), members.categories.map { it.id })
        assertEquals(listOf("21"), members.piggyBanks.map { it.id })
        assertEquals("3", members.piggyBanks.single().groupId)
        assertEquals(listOf("31"), members.subscriptions.map { it.id })
        assertEquals("3", members.subscriptions.single().groupId)
    }

    // ---- Budgets ----

    @Test
    fun `setBudgetLimit updates the limit with exactly the same dates and currency`() = runTest {
        on("GET", "budgets/7/limits", "mgmt_budget_limits.json")
        on("PUT", "budgets/7/limits/101", "mgmt_budget_limit_single.json")
        val start = LocalDate.of(2026, 12, 1)
        val end = LocalDate.of(2026, 12, 31)

        val limit = repository().setBudgetLimit("7", start, end, BigDecimal("5000"), "CZK")

        assertEquals(BigDecimal("5000.00"), limit?.amount)
        val (get, put) = requests()
        assertEquals("2026-12-01", get.query("start"))
        assertEquals("2026-12-31", get.query("end"))
        assertEquals("PUT budgets/7/limits/101", put.line())
        assertEquals(JsonObject(mapOf("amount" to JsonPrimitive("5000"))), put.jsonBody())
    }

    @Test
    fun `setBudgetLimit without a currency prefers the primary currency among exact matches`() = runTest {
        on("GET", "budgets/7/limits", "mgmt_budget_limits.json")
        on("GET", "currencies/primary", "currency_primary.json")
        on("PUT", "budgets/7/limits/101", "mgmt_budget_limit_single.json")

        repository().setBudgetLimit("7", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), BigDecimal("5000"))

        assertEquals("PUT budgets/7/limits/101", requests().writes().single().line())
    }

    @Test
    fun `setBudgetLimit deletes the limit for a zero or missing amount`() = runTest {
        on("GET", "budgets/7/limits", "mgmt_budget_limits.json")
        onNoContent("DELETE", "budgets/7/limits/101")
        val repository = repository()
        val changed = watchChanges(repository)

        val result = repository.setBudgetLimit("7", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), BigDecimal.ZERO, "CZK")

        assertNull(result)
        assertEquals("DELETE budgets/7/limits/101", requests().writes().single().line())
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `setBudgetLimit creates a limit when only overlapping limits exist`() = runTest {
        on("GET", "budgets/7/limits", "mgmt_budget_limits_overlap_only.json")
        on("POST", "budgets/7/limits", "mgmt_budget_limit_single.json")

        repository().setBudgetLimit("7", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), BigDecimal("4500.50"))

        val post = requests().writes().single()
        assertEquals("POST budgets/7/limits", post.line())
        val body = post.jsonBody()
        assertEquals("2026-12-01", body.str("start"))
        assertEquals("2026-12-31", body.str("end"))
        assertEquals("4500.50", body.str("amount"))
        assertFalse(body.containsKey("currency_code"))
    }

    @Test
    fun `setBudgetLimit without a match and without an amount changes nothing`() = runTest {
        on("GET", "budgets/7/limits", "mgmt_budget_limits_overlap_only.json")
        assertNull(repository().setBudgetLimit("7", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null))
        assertTrue(requests().writes().isEmpty())
    }

    @Test
    fun `setBudgetLimit rejects a period that does not end after it starts`() = runTest {
        val error = expectThrows(FireflyException.Validation::class.java) {
            repository().setBudgetLimit("7", today, today, BigDecimal.TEN)
        }
        assertTrue(error.fieldErrors.containsKey("start"))
        assertEquals(0, server.requestCount)
    }

    // ---- Piggy banks ----

    @Test
    fun `piggy bank update lists every linked account with its current amount`() = runTest {
        on("GET", "piggy-banks/1", "piggy_bank_single.json")
        on("PUT", "piggy-banks/1", "piggy_bank_single.json")
        val repository = repository()
        val draft = repository.piggyBankDraft("1")

        repository.updatePiggyBank("1", draft.copy(name = "Dovolená u moře", accountIds = draft.accountIds + "6"))

        val body = requests().last().jsonBody()
        assertEquals("Dovolená u moře", body.str("name"))
        val accounts = body.arr("accounts").map { it.jsonObject }
        assertEquals(listOf(JsonPrimitive(1), JsonPrimitive(2), JsonPrimitive(6)), accounts.map { it["account_id"] })
        assertEquals(listOf("2000.00", "5000.00", "0"), accounts.map { it.str("current_amount") })
        assertEquals("20000.00", body.str("target_amount"))
        assertEquals("2026-01-01", body.str("start_date"))
        assertEquals("2027-06-30", body.str("target_date"))
        assertFalse(body.containsKey("transaction_currency_id")) // unchanged
    }

    @Test
    fun `piggy bank update refuses to drop saved money`() = runTest {
        on("GET", "piggy-banks/1", "piggy_bank_single.json")
        val repository = repository()
        val draft = repository.piggyBankDraft("1")

        val unlinked = expectThrows(FireflyException.Validation::class.java) {
            repository.updatePiggyBank("1", draft.copy(accountIds = listOf("1")))
        }
        assertTrue(unlinked.fieldErrors.containsKey("accounts"))
        val lowTarget = expectThrows(FireflyException.Validation::class.java) {
            repository.updatePiggyBank("1", draft.copy(targetAmount = BigDecimal("5000")))
        }
        assertTrue(lowTarget.fieldErrors.containsKey("target_amount"))
        assertTrue(requests().writes().isEmpty())
    }

    @Test
    fun `a confirmed loss of saved money is sent, the server drops the share and the excess`() = runTest {
        on("GET", "piggy-banks/1", "piggy_bank_single.json")
        on("PUT", "piggy-banks/1", "piggy_bank_single.json")
        val repository = repository()
        val draft = repository.piggyBankDraft("1")

        repository.updatePiggyBank(
            "1",
            draft.copy(accountIds = listOf("2"), targetAmount = BigDecimal("3000"), moneyRemovalConfirmed = true),
        )

        val body = requests().writes().single().jsonBody()
        // The kept account goes with what is saved on it: Firefly III itself takes the excess over the target.
        val account = body.arr("accounts").single().jsonObject
        assertEquals(JsonPrimitive(2), account["account_id"])
        assertEquals("5000.00", account.str("current_amount"))
        assertEquals("3000", body.str("target_amount"))
    }

    @Test
    fun `a piggy bank without a start date is saved without one`() = runTest {
        val stored = Fixtures.read("piggy_bank_single.json").replace(Regex("\"start_date\"\\s*:\\s*\"[^\"]*\""), "\"start_date\": null")
        routes["GET piggy-banks/1"] = { json(stored) }
        routes["PUT piggy-banks/1"] = { json(stored) }
        val repository = repository()
        val draft = repository.piggyBankDraft("1")
        assertNull(draft.startDate)

        repository.updatePiggyBank("1", draft.copy(name = "Kolo", targetDate = today.minusDays(1)))

        val body = requests().writes().single().jsonBody()
        assertFalse(body.containsKey("start_date"))
        assertEquals("2026-12-09", body.str("target_date"))
    }

    @Test
    fun `piggy bank create starts every account at zero with the currency id`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("POST", "piggy-banks", "piggy_bank_single.json")

        repository().createPiggyBank(
            cz.vymak.lampyris.domain.model.PiggyBankDraft(name = "Kolo", accountIds = listOf("5"), targetAmount = null),
        )

        val body = requests().last().jsonBody()
        assertEquals(JsonPrimitive(31), body["transaction_currency_id"])
        assertEquals("0", body.str("target_amount"))
        assertEquals(today.toString(), body.str("start_date"))
        val account = body.arr("accounts").single().jsonObject
        assertEquals(JsonPrimitive(5), account["account_id"])
        assertEquals("0", account.str("current_amount"))
    }

    // ---- Subscriptions ----

    @Test
    fun `subscription update moves the group change into a second PUT`() = runTest {
        on("GET", "subscriptions/31", "mgmt_subscription.json")
        on("PUT", "subscriptions/31", "mgmt_subscription.json")
        val repository = repository()
        val draft = repository.subscriptionDraft("31")

        repository.updateSubscription("31", draft.copy(name = "Nový název", groupTitle = "Práce"))

        val puts = requests().writes()
        assertEquals(2, puts.size)
        val first = puts[0].jsonBody()
        assertEquals("Nový název", first.str("name"))
        assertEquals(JsonPrimitive(true), first["active"])
        assertEquals("monthly", first.str("repeat_freq"))
        assertEquals("2027-12-31", first.str("end_date"))
        assertFalse(first.containsKey("object_group_title"))
        assertEquals(JsonObject(mapOf("object_group_title" to JsonPrimitive("Práce"))), puts[1].jsonBody())
    }

    @Test
    fun `a daily subscription stores whatever frequency the user chose, weekly too`() = runTest {
        val daily = Fixtures.read("mgmt_subscription.json").replace("\"repeat_freq\": \"monthly\"", "\"repeat_freq\": \"daily\"")
        routes["GET subscriptions/31"] = { json(daily) }
        on("PUT", "subscriptions/31", "mgmt_subscription.json")
        val repository = repository()
        val draft = repository.subscriptionDraft("31")
        assertEquals("daily", draft.unsupportedFrequency)

        repository.updateSubscription("31", draft.copy(repeatFrequency = RepeatFrequency.WEEKLY, groupTitle = null))

        assertEquals("weekly", requests().writes().single().jsonBody().str("repeat_freq"))
    }

    @Test
    fun `subscription end date cannot be cleared through the API`() = runTest {
        on("GET", "subscriptions/31", "mgmt_subscription.json")
        val repository = repository()
        val draft = repository.subscriptionDraft("31")
        val error = expectThrows(FireflyException.Validation::class.java) {
            repository.updateSubscription("31", draft.copy(endDate = null))
        }
        assertTrue(error.fieldErrors.containsKey("end_date"))
        assertTrue(requests().writes().isEmpty())
    }

    // ---- Rules ----

    @Test
    fun `rule descriptions are unescaped and triggers and actions keep their order`() = runTest {
        on("GET", "rules/5", "mgmt_rule.json")

        val rule = repository().rule("5")

        assertEquals("Nákup & \"test\" <3 'x' &lt;", rule.description)
        assertEquals(RuleTriggerMoment.UPDATE, rule.moment)
        assertEquals(listOf("description_contains", "amount_more", "has_any_tag"), rule.triggers.map { it.type })
        assertTrue(rule.triggers[1].prohibited)
        assertFalse(rule.triggers[2].active)
        assertEquals(listOf("set_category", "clear_budget"), rule.actions.map { it.type })
        assertTrue(rule.actions[0].stopProcessing)
    }

    @Test
    fun `rule update sends the complete triggers and actions with every key and strict`() = runTest {
        on("GET", "rules/5", "mgmt_rule.json")
        on("PUT", "rules/5", "mgmt_rule.json")
        val repository = repository()
        val rule = repository.rule("5")
        val draft = cz.vymak.lampyris.domain.model.RuleDraft(
            groupId = rule.groupId,
            title = rule.title,
            description = rule.description,
            active = rule.active,
            strict = rule.strict,
            stopProcessing = rule.stopProcessing,
            moment = rule.moment,
            triggers = rule.triggers + RuleTrigger(type = "has_no_category", value = ""),
            actions = rule.actions + RuleAction(type = "add_tag", value = "nákup"),
        )

        repository.updateRule("5", draft)

        val body = requests().last().jsonBody()
        assertNoNulls(body)
        assertEquals(JsonPrimitive(false), body["strict"])
        assertEquals(JsonPrimitive(true), body["stop_processing"])
        assertEquals("update-journal", body.str("trigger"))
        assertEquals("2", body.str("rule_group_id"))
        // The decoded text is sent; the server escapes it again (no double escaping).
        assertEquals("Nákup & \"test\" <3 'x' &lt;", body.str("description"))
        val triggers = body.arr("triggers").map { it.jsonObject }
        assertEquals(4, triggers.size)
        triggers.forEachIndexed { index, trigger ->
            assertEquals(setOf("type", "value", "prohibited", "active", "stop_processing", "order"), trigger.keys)
            assertEquals(JsonPrimitive(index + 1), trigger["order"])
        }
        assertEquals("Albert", triggers[0].str("value"))
        assertEquals(JsonPrimitive(true), triggers[1]["prohibited"])
        assertEquals(JsonPrimitive(false), triggers[2]["active"])
        assertEquals("true", triggers[3].str("value")) // no-value trigger
        val actions = body.arr("actions").map { it.jsonObject }
        assertEquals(3, actions.size)
        actions.forEach { action ->
            assertEquals(setOf("type", "value", "active", "stop_processing", "order"), action.keys)
        }
        assertEquals("", actions[1].str("value")) // clear_budget has no value, but the key is there
        assertEquals("nákup", actions[2].str("value"))
    }

    @Test
    fun `rules without an active trigger or with too long values are rejected locally`() = runTest {
        val base = cz.vymak.lampyris.domain.model.RuleDraft(
            groupId = "2",
            title = "Pravidlo",
            triggers = listOf(RuleTrigger(type = "description_contains", value = "x")),
            actions = listOf(RuleAction(type = "set_category", value = "Jídlo")),
        )
        val repository = repository()
        val inactive = expectThrows(FireflyException.Validation::class.java) {
            repository.createRule(base.copy(triggers = listOf(RuleTrigger("description_contains", "x", active = false))))
        }
        assertTrue(inactive.fieldErrors.containsKey("triggers"))
        val tooLong = expectThrows(FireflyException.Validation::class.java) {
            repository.createRule(base.copy(actions = listOf(RuleAction("set_notes", "a".repeat(256)))))
        }
        assertTrue(tooLong.fieldErrors.containsKey("actions.0.value"))
        val empty = expectThrows(FireflyException.Validation::class.java) {
            repository.createRule(base.copy(triggers = listOf(RuleTrigger("description_contains", " "))))
        }
        assertTrue(empty.fieldErrors.containsKey("triggers.0.value"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `rule apply sends the dates in the query string and an empty body`() = runTest {
        onNoContent("POST", "rules/4/trigger")
        val repository = repository()
        val changed = watchChanges(repository)

        repository.applyRule("4", LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1)) // reversed on purpose

        val request = requests().single()
        assertEquals("POST rules/4/trigger", request.line())
        assertEquals("2026-11-01", request.query("start"))
        assertEquals("2026-11-30", request.query("end"))
        assertEquals("{}", request.body.readUtf8())
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `rule group apply sends the dates in the query string`() = runTest {
        onNoContent("POST", "rule-groups/2/trigger")

        repository().applyRuleGroup("2", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))

        val request = requests().single()
        assertEquals("2026-01-01", request.query("start"))
        assertEquals("2026-12-31", request.query("end"))
        val body = request.jsonBody()
        assertTrue(body.isEmpty())
    }

    @Test
    fun `a rule group without active rules is a validation error, not a server error`() = runTest {
        routes["GET rule-groups/3/test"] = {
            json("""{"message":"Internal Firefly III Exception: 200023: No rules in this rule group.","exception":"UndisclosedException"}""", 500)
        }
        val error = expectThrows(FireflyException.Validation::class.java) {
            repository().testRuleGroup("3", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))
        }
        assertEquals(RemoteManagementRepository.NO_ACTIVE_RULES, error.message)
    }

    @Test
    fun `rule test is read-only and returns every match`() = runTest {
        on("GET", "rules/4/test", "transactions_page.json")

        val result = repository().testRule("4", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))

        assertTrue(result.isNotEmpty())
        val request = requests().single()
        assertEquals("2026-11-01", request.query("start"))
        assertEquals("2026-11-30", request.query("end"))
    }

    @Test
    fun `rules are sorted by group order, then rule order`() = runTest {
        on("GET", "rule-groups", "mgmt_rule_groups.json")
        on("GET", "rules", "mgmt_rules.json")

        val rules = repository().rules()

        // Group 2 (order 1): rules 4 (1), 5 (3), 9 (4); group 1 (order 2): rule 1; unknown group 7 last.
        assertEquals(listOf("4", "5", "9", "1", "8"), rules.map { it.id })
    }

    @Test
    fun `moveRule moves to the neighbour position even when orders have gaps`() = runTest {
        on("GET", "rules/5", "mgmt_rule.json")
        on("GET", "rule-groups/2/rules", "mgmt_rule_group_rules.json")
        on("PUT", "rules/5", "mgmt_rule.json")
        val repository = repository()

        repository.moveRule("5", -1) // positions: 4 (order 1), 5 (order 3), 9 (order 4)
        assertEquals(JsonObject(mapOf("order" to JsonPrimitive(1))), requests().writes().single().jsonBody())

        repository.moveRule("5", +1)
        assertEquals(JsonObject(mapOf("order" to JsonPrimitive(3))), requests().writes().single().jsonBody())
    }

    @Test
    fun `rule group create re-reads the stored order`() = runTest {
        on("POST", "rule-groups", "mgmt_rule_group_temp_order.json")
        on("GET", "rule-groups/15", "mgmt_rule_group.json")

        val group = repository().createRuleGroup(cz.vymak.lampyris.domain.model.RuleGroupDraft(title = "Nová skupina"))

        assertEquals(3, group.order)
        val post = requests().first()
        assertEquals("POST rule-groups", post.line())
        val body = post.jsonBody()
        assertEquals("Nová skupina", body.str("title"))
        assertFalse(body.containsKey("description"))
        assertEquals(JsonPrimitive(true), body["active"])
    }

    // ---- Recurrences ----

    private fun recurrenceDraft() = RecurrenceDraft(
        type = TransactionType.WITHDRAWAL,
        title = "Testovací nájem",
        description = "Měsíční platba",
        firstDate = LocalDate.of(2026, 1, 10),
        repetitionType = RepetitionType.MONTHLY,
        repetitionMoment = "10",
        weekend = WeekendHandling.NEXT_MONDAY,
        amount = BigDecimal("15000.00"),
        currencyCode = "CZK",
        transactionDescription = "Nájem",
        sourceId = "5",
        destinationId = "40",
        categoryId = "11",
        subscriptionId = "31",
    )

    @Test
    fun `recurrence mapping hides occurrences before the first date and of inactive recurrences`() = runTest {
        on("GET", "recurrences", "mgmt_recurrences.json")

        val recurrences = repository().recurrences()

        assertEquals(listOf("14", "12", "13"), recurrences.map { it.id }) // by next occurrence, none last
        val rent = recurrences.first { it.id == "12" }
        assertEquals(listOf(LocalDate.of(2027, 1, 11), LocalDate.of(2027, 2, 10)), rent.repetitions.single().occurrences)
        assertEquals(WeekendHandling.NEXT_MONDAY, rent.repetitions.single().weekend)
        val transaction = rent.transactions.single()
        assertEquals("18", transaction.id)
        assertEquals(BigDecimal("15000.00"), transaction.amount)
        assertNull(transaction.foreignAmount) // "" means none
        assertEquals("31", transaction.subscriptionId)
        assertTrue(recurrences.first { it.id == "13" }.repetitions.single().occurrences.isEmpty())
    }

    @Test
    fun `recurrence create sends forever as an explicit null and omits empty tags`() = runTest {
        on("POST", "recurrences", "mgmt_recurrence.json")

        repository().createRecurrence(recurrenceDraft())

        val body = requests().single().jsonBody()
        assertEquals("withdrawal", body.str("type"))
        assertEquals("2026-01-10", body.str("first_date"))
        assertEquals(JsonNull, body["repeat_until"])
        assertFalse(body.containsKey("nr_of_repetitions"))
        val repetition = body.arr("repetitions").single().jsonObject
        assertEquals(JsonPrimitive("10"), repetition["moment"]) // a JSON string
        assertEquals(JsonPrimitive(4), repetition["weekend"])
        assertEquals(JsonPrimitive(0), repetition["skip"])
        val transaction = body.arr("transactions").single().jsonObject
        assertFalse(transaction.containsKey("id"))
        assertFalse(transaction.containsKey("tags"))
        assertFalse(transaction.containsKey("budget_id"))
        assertEquals(JsonPrimitive(31), transaction["bill_id"])
        assertEquals(JsonPrimitive(5), transaction["source_id"])
        assertEquals("15000.00", transaction.str("amount"))
    }

    @Test
    fun `recurrence create without a currency uses the currency of the asset account`() = runTest {
        on("GET", "accounts/5", "mgmt_account_asset.json")
        on("POST", "recurrences", "mgmt_recurrence.json")

        repository().createRecurrence(recurrenceDraft().copy(currencyCode = null))

        val (get, post) = requests()
        assertEquals("GET accounts/5", get.line())
        assertEquals("CZK", post.jsonBody().arr("transactions").single().jsonObject.str("currency_code"))
    }

    @Test
    fun `recurrence create with a count leaves repeat_until out`() = runTest {
        on("POST", "recurrences", "mgmt_recurrence.json")

        repository().createRecurrence(recurrenceDraft().copy(nrOfRepetitions = 12, tags = listOf("bydlení", " ")))

        val body = requests().single().jsonBody()
        assertEquals(JsonPrimitive(12), body["nr_of_repetitions"])
        assertFalse(body.containsKey("repeat_until"))
        assertEquals(JsonArray(listOf(JsonPrimitive("bydlení"))), body.arr("transactions").single().jsonObject["tags"])
    }

    @Test
    fun `recurrence update always contains the stored transaction id and the full repetition`() = runTest {
        on("GET", "recurrences/12", "mgmt_recurrence.json")
        on("PUT", "recurrences/12", "mgmt_recurrence.json")

        repository().updateRecurrence(
            "12",
            recurrenceDraft().copy(description = "", amount = BigDecimal("15500"), categoryId = null, repeatUntil = LocalDate.of(2027, 12, 31)),
        )

        val put = requests().last()
        assertEquals("PUT recurrences/12", put.line())
        val body = put.jsonBody()
        assertFalse(body.containsKey("type"))
        assertFalse(body.containsKey("description")) // cannot be cleared: omitted
        assertEquals("2027-12-31", body.str("repeat_until"))
        val transaction = body.arr("transactions").single().jsonObject
        assertEquals("18", transaction.str("id"))
        assertEquals("15500", transaction.str("amount"))
        assertEquals(JsonNull, transaction["category_id"]) // removed
        assertEquals(JsonArray(emptyList()), transaction["tags"]) // [] clears on update
        val repetition = body.arr("repetitions").single().jsonObject
        assertEquals(setOf("type", "moment", "skip", "weekend"), repetition.keys)
        assertEquals("monthly", repetition.str("type"))
    }

    @Test
    fun `recurrence update sends notes only when they changed, so stored line breaks survive`() = runTest {
        val multiLine = Fixtures.read("mgmt_recurrence.json").replaceFirst("\"notes\": null", "\"notes\": \"Smlouva 123\\nVS 456\"")
        routes["GET recurrences/12"] = { json(multiLine) }
        on("PUT", "recurrences/12", "mgmt_recurrence.json")
        val repository = repository()

        repository.updateRecurrence("12", recurrenceDraft().copy(notes = "Smlouva 123\r\nVS 456", amount = BigDecimal("15500")))
        assertFalse(requests().last().jsonBody().containsKey("notes"))

        repository.updateRecurrence("12", recurrenceDraft().copy(notes = null))
        assertEquals("", requests().last().jsonBody().str("notes")) // cleared
    }

    @Test
    fun `recurrence pause sends only active and every stored transaction id`() = runTest {
        on("GET", "recurrences/12", "mgmt_recurrence.json")
        on("PUT", "recurrences/12", "mgmt_recurrence.json")

        repository().setRecurrenceActive("12", active = false)

        val body = requests().last().jsonBody()
        assertEquals(setOf("active", "transactions"), body.keys)
        assertEquals(JsonPrimitive(false), body["active"])
        assertEquals(JsonObject(mapOf("id" to JsonPrimitive("18"))), body.arr("transactions").single())
    }

    @Test
    fun `rule switch sends only active and keeps the stored triggers and actions`() = runTest {
        on("PUT", "rules/7", "mgmt_rule.json")

        repository().setRuleActive("7", active = false)

        val put = requests().single()
        assertEquals("PUT rules/7", put.line())
        assertEquals(JsonObject(mapOf("active" to JsonPrimitive(false))), put.jsonBody())
    }

    @Test
    fun `recurrence type cannot be changed by an update`() = runTest {
        on("GET", "recurrences/12", "mgmt_recurrence.json")
        val error = expectThrows(FireflyException.Validation::class.java) {
            repository().updateRecurrence("12", recurrenceDraft().copy(type = TransactionType.DEPOSIT))
        }
        assertTrue(error.fieldErrors.containsKey("type"))
        assertTrue(requests().writes().isEmpty())
    }

    // ---- Recurrence trigger ("Vytvořit teď") ----

    /** The trigger's answer when it created transaction_single.json's group: a transactions LIST of one, like the server. */
    private fun triggerCreatedBody(): String {
        val group = FireflyJson.parseToJsonElement(Fixtures.read("transaction_single.json")).jsonObject.getValue("data")
        return """{"data":[$group],"meta":{"pagination":{"total":1,"count":1,"per_page":1,"current_page":1,"total_pages":1}}}"""
    }

    @Test
    fun `recurrence trigger sends the date in the query without a body and returns the created group`() = runTest {
        val body = triggerCreatedBody()
        routes["POST recurrences/12/trigger"] = { json(body) }
        val repository = repository()
        val changed = watchChanges(repository)

        val created = repository.triggerRecurrence("12", LocalDate.of(2026, 12, 5))

        val request = requests().single()
        assertEquals("POST recurrences/12/trigger", request.line())
        assertEquals("2026-12-05", request.query("date")) // plain yyyy-MM-dd, never a timestamp
        assertEquals(0L, request.bodySize) // the date is never sent in a body
        assertEquals("application/json", request.getHeader("Content-Type")) // else 415
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals(listOf("502"), created.map { it.id })
        assertEquals(2, created.single().splits.size)
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
    }

    @Test
    fun `recurrence trigger that creates nothing returns an empty list and does not emit`() = runTest {
        on("POST", "recurrences/12/trigger", "mgmt_empty_list.json")
        val repository = repository()
        val changed = watchChanges(repository)

        assertTrue(repository.triggerRecurrence("12", LocalDate.of(2026, 12, 4)).isEmpty())

        assertEquals(1, requests().size)
        advanceUntilIdle()
        assertFalse(changed.isCompleted)
    }

    @Test
    fun `recurrence trigger rejects a date outside the server range and an unknown recurrence without emitting`() = runTest {
        val repository = repository()
        val changed = watchChanges(repository)

        val error = expectThrows(FireflyException.Validation::class.java) {
            repository.triggerRecurrence("12", LocalDate.of(2038, 1, 17))
        }
        assertTrue(error.fieldErrors.containsKey("date"))
        assertTrue(requests().isEmpty())

        expectThrows(FireflyException.NotFound::class.java) { repository.triggerRecurrence("99", LocalDate.of(2026, 12, 5)) }
        assertEquals("POST recurrences/99/trigger", requests().single().line())
        advanceUntilIdle()
        assertFalse(changed.isCompleted)
    }

    @Test
    fun `recurrence trigger that fails on the server still emits, the transaction may exist`() = runTest {
        routes["POST recurrences/12/trigger"] = {
            json("""{"message":"Internal Firefly III Exception: boom","exception":"UndisclosedException"}""", 500)
        }
        val repository = repository()
        val changed = watchChanges(repository)

        val error = expectThrows(FireflyException.Server::class.java) {
            repository.triggerRecurrence("12", LocalDate.of(2026, 12, 5))
        }
        assertEquals(500, error.code)
        assertEquals(1, requests().size) // never retried
        advanceUntilIdle()
        assertTrue(changed.isCompleted)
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
