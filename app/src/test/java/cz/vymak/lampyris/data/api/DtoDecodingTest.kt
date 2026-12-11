package cz.vymak.lampyris.data.api

import cz.vymak.lampyris.data.api.dto.AboutResponse
import cz.vymak.lampyris.data.api.dto.AccountAttributes
import cz.vymak.lampyris.data.api.dto.AutocompleteAccountDto
import cz.vymak.lampyris.data.api.dto.AutocompleteItemDto
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.CategoryAttributes
import cz.vymak.lampyris.data.api.dto.ChartDataSetDto
import cz.vymak.lampyris.data.api.dto.CurrencyAttributes
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.SummaryEntryDto
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.UserAttributes
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Decoding of the synthetic fixtures with the DTOs (shapes as captured from Firefly III v6.7.15). */
class DtoDecodingTest {

    private fun <T> decode(serializer: KSerializer<T>, fixture: String): T =
        FireflyJson.decodeFromString(serializer, Fixtures.read(fixture))

    private fun <T> list(serializer: KSerializer<T>, fixture: String): ListResponse<T> =
        decode(ListResponse.serializer(serializer), fixture)

    private fun <T> bareArray(serializer: KSerializer<T>, fixture: String): List<T> =
        FireflyJson.decodeFromJsonElement(
            FlexibleListSerializer(serializer),
            FireflyJson.parseToJsonElement(Fixtures.read(fixture)),
        )

    @Test
    fun `about is plain json without json-api envelope`() {
        val about = decode(AboutResponse.serializer(), "about.json")
        assertEquals("6.7.15", about.data.version)
        assertEquals("6.7.15", about.data.apiVersion)
        assertEquals("pgsql", about.data.driver)
    }

    @Test
    fun `single resources ignore links with a numeric key`() {
        val user = decode(SingleResponse.serializer(UserAttributes.serializer()), "about_user.json")
        assertEquals("1", user.data.id)
        assertEquals("demo@example.com", user.data.attributes.email)

        val currency = decode(SingleResponse.serializer(CurrencyAttributes.serializer()), "currency_primary.json")
        assertEquals("31", currency.data.id)
        assertEquals("CZK", currency.data.attributes.code)
        assertEquals(2, currency.data.attributes.decimalPlaces)
        assertEquals(true, currency.data.attributes.primary)
    }

    @Test
    fun `account list with pagination and nullable fields`() {
        val page = list(AccountAttributes.serializer(), "accounts_asset_page1.json")
        assertEquals(2, page.data.size)
        assertEquals(1, page.meta.pagination.currentPage)
        assertEquals(2, page.meta.pagination.totalPages)
        val first = page.data.first().attributes
        assertEquals("asset", first.type)
        assertEquals("15230.40", first.currentBalance)
        assertNull(first.pcCurrentBalance)
        assertEquals("CZK", first.currencyCode)
        assertEquals(2, first.currencyDecimalPlaces)
    }

    @Test
    fun `transaction groups with splits tags and nulls`() {
        val page = list(TransactionGroupAttributes.serializer(), "transactions_page.json")
        assertEquals(5, page.data.size)
        val split = page.data.first().attributes.transactions.single()
        assertEquals("901", split.transactionJournalId)
        assertEquals(listOf("nákup", "víkend"), split.tags)
        assertEquals("123.450000000000", split.amount)
        assertNull(split.foreignAmount)
        val foreign = page.data.last().attributes.transactions.single()
        assertEquals("EUR", foreign.foreignCurrencyCode)
        assertEquals("8", foreign.subscriptionId)
        assertEquals(true, foreign.hasAttachments)
    }

    @Test
    fun `malformed optional values do not fail the list`() {
        val json = """
            {"data":[{"type":"transactions","id":"1","attributes":{"group_title":null,"transactions":[
              {"transaction_journal_id":"1","type":"withdrawal","date":"2026-12-01T10:00:00+01:00","amount":12.5,"tags":"jedna","order":0},
              {"transaction_journal_id":"2","type":"withdrawal","date":"2026-12-01T10:00:00+01:00","amount":"1","order":"not a number"}
            ]}}, {"type":"transactions","id":"2","attributes":{"transactions":null}}],
             "meta":{"pagination":{"total":2,"count":2,"per_page":50,"current_page":1,"total_pages":1}}}
        """.trimIndent()
        val page = FireflyJson.decodeFromString(ListResponse.serializer(TransactionGroupAttributes.serializer()), json)
        val splits = page.data.first().attributes.transactions
        // The split with an unreadable "order" is skipped; the number amount is read as a string; a string
        // instead of the tags array becomes an empty list.
        assertEquals(1, splits.size)
        assertEquals("12.5", splits.single().amount)
        assertEquals(emptyList<String>(), splits.single().tags)
        assertEquals(emptyList<Any>(), page.data[1].attributes.transactions)
    }

    @Test
    fun `chart entries accept both an object and an empty array`() {
        val datasets = bareArray(ChartDataSetDto.serializer(), "chart_account_overview.json")
        assertEquals(2, datasets.size)
        assertEquals(3, datasets[0].entries.size)
        assertEquals("15230.400000000000", datasets[0].entries["2026-12-10T00:00:00+01:00"])
        assertTrue(datasets[0].pcEntries.isEmpty())
        assertTrue(datasets[1].entries.isEmpty())
        assertEquals("1D", datasets[0].period)
    }

    @Test
    fun `insight rows and bare arrays`() {
        val rows = bareArray(InsightEntryDto.serializer(), "insight_expense_category.json")
        assertEquals(4, rows.size)
        assertEquals("7", rows[0].id)
        assertEquals("-1360.000000000000", rows[0].difference)
        val totals = bareArray(InsightEntryDto.serializer(), "insight_expense_no_category.json")
        assertNull(totals.single().id)
        // `{}` instead of `[]` and non-object elements are tolerated.
        assertEquals(emptyList<InsightEntryDto>(), decodeBare(InsightEntryDto.serializer(), "{}"))
        assertEquals(1, decodeBare(InsightEntryDto.serializer(), """[{"difference":"-1"}, 5, "x"]""").size)
    }

    private fun <T> decodeBare(serializer: KSerializer<T>, json: String): List<T> =
        FireflyJson.decodeFromJsonElement(FlexibleListSerializer(serializer), FireflyJson.parseToJsonElement(json))

    @Test
    fun `budgets with numeric currency ids and null spent`() {
        val page = list(BudgetAttributes.serializer(), "budgets.json")
        val spent = page.data[0].attributes.spent.single()
        assertEquals("31", spent.currencyId) // a JSON number in the response
        assertEquals("-2350.750000000000", spent.sum)
        assertEquals(emptyList<Any>(), page.data[1].attributes.spent) // null -> empty
        assertEquals(false, page.data[2].attributes.active)
    }

    @Test
    fun `budget limits with included budgets relationships and empty spent`() {
        val page = list(BudgetLimitAttributes.serializer(), "budget_limits.json")
        assertEquals(3, page.data.size)
        assertEquals("3", page.data[0].attributes.budgetId)
        assertEquals("31", page.data[0].attributes.spent!!.single().currencyId) // a string here
        assertEquals(emptyList<Any>(), page.data[1].attributes.spent) // [] = nothing spent, not null
        assertEquals("", page.data[1].attributes.period)
    }

    @Test
    fun `categories with numeric currency ids and carbon last activity`() {
        val page = list(CategoryAttributes.serializer(), "categories.json")
        val first = page.data[0].attributes
        assertEquals("31", first.spent.single().currencyId)
        assertEquals("2026-12-08T13:35:00.000000Z", first.lastActivity)
        assertEquals("", first.color)
        assertEquals("45000.000000000000", page.data[1].attributes.earned.single().sum)
        assertTrue(page.data[2].attributes.spent.isEmpty())
    }

    @Test
    fun `piggy banks with several accounts and numeric ids`() {
        val page = list(PiggyBankAttributes.serializer(), "piggy_banks.json")
        val holiday = page.data[0].attributes
        assertEquals("35", holiday.percentage)
        assertEquals(2, holiday.accounts.size)
        assertEquals("5000.00", holiday.accounts[1].currentAmount)
        assertEquals("2", page.data[1].attributes.accounts.single().accountId) // number in JSON
        assertNull(page.data[1].attributes.targetAmount)
    }

    @Test
    fun `subscriptions keep type bills and dates`() {
        val page = list(SubscriptionAttributes.serializer(), "subscriptions.json")
        assertEquals("bills", page.data[0].type)
        val internet = page.data[1].attributes
        assertEquals(listOf("2027-01-03T00:00:00+01:00"), internet.payDates)
        assertNull(internet.nextExpectedMatch)
        assertEquals("480", internet.paidDates.single().transactionGroupId)
        assertEquals("half-year", page.data[2].attributes.repeatFreq)
    }

    @Test
    fun `tags and autocomplete`() {
        val tags = list(TagAttributes.serializer(), "tags.json")
        assertEquals("dovolená", tags.data[0].attributes.tag)
        assertEquals("2026-07-01", tags.data[0].attributes.date)
        val accounts = bareArray(AutocompleteAccountDto.serializer(), "autocomplete_accounts.json")
        assertEquals("Asset account", accounts[0].type)
        assertEquals("CZK", accounts[0].accountCurrencyCode)
        val transactions = bareArray(AutocompleteItemDto.serializer(), "autocomplete_transactions.json")
        assertEquals("501", transactions[0].transactionGroupId)
    }

    @Test
    fun `summary is an object of entries or an empty array`() {
        val empty: JsonElement = FireflyJson.parseToJsonElement(Fixtures.read("summary_empty.json"))
        assertTrue(empty is JsonArray)
        val summary = FireflyJson.parseToJsonElement(Fixtures.read("summary_basic.json")).jsonObject
        val spent = FireflyJson.decodeFromJsonElement(SummaryEntryDto.serializer(), summary.getValue("spent-in-CZK"))
        assertEquals("-3250.500000000000", spent.monetaryValue)
        val netWorth = FireflyJson.decodeFromJsonElement(SummaryEntryDto.serializer(), summary.getValue("net-worth-in-CZK"))
        assertEquals("125000.75", netWorth.monetaryValue) // a JSON number in the response
        assertEquals("31", netWorth.currencyId)
        val left = FireflyJson.decodeFromJsonElement(SummaryEntryDto.serializer(), summary.getValue("left-to-spend-in-CZK"))
        assertEquals(false, left.noAvailableBudgets)
    }

    @Test
    fun `422 bodies with array and string error values`() {
        val laravel = ApiErrors.fromHttp(422, Fixtures.read("error_422_laravel.json"))
        assertTrue(laravel is FireflyException.Validation)
        laravel as FireflyException.Validation
        assertEquals(listOf("The amount must be more than zero."), laravel.fieldErrors["transactions.0.amount"])
        assertEquals(2, laravel.fieldErrors.size)

        val firefly = ApiErrors.fromHttp(422, Fixtures.read("error_422_firefly.json"))
        assertTrue(firefly is FireflyException.Validation)
        firefly as FireflyException.Validation
        assertEquals(listOf("Field is invalid"), firefly.fieldErrors["field"])
        assertEquals("Validation exception: The amount is invalid.", firefly.message)
    }

    @Test
    fun `other error bodies`() {
        assertTrue(ApiErrors.fromHttp(401, Fixtures.read("error_401.json")) is FireflyException.Unauthorized)
        assertTrue(ApiErrors.fromHttp(404, Fixtures.read("error_404.json")) is FireflyException.NotFound)
        val server = ApiErrors.fromHttp(500, "<html>oops</html>")
        assertTrue(server is FireflyException.Server)
        assertEquals(500, (server as FireflyException.Server).code)
    }
}
