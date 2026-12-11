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
import cz.vymak.lampyris.data.api.dto.ErrorResponse
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.UserAttributes
import cz.vymak.lampyris.data.repository.CurrencyResolver
import cz.vymak.lampyris.data.repository.balanceSeries
import cz.vymak.lampyris.data.repository.budgetsOf
import cz.vymak.lampyris.data.repository.decodeElements
import cz.vymak.lampyris.data.repository.namedAmounts
import cz.vymak.lampyris.data.repository.summaryOf
import cz.vymak.lampyris.data.repository.toAccount
import cz.vymak.lampyris.data.repository.toAccountSuggestion
import cz.vymak.lampyris.data.repository.toCategory
import cz.vymak.lampyris.data.repository.toCurrency
import cz.vymak.lampyris.data.repository.toDescriptionSuggestion
import cz.vymak.lampyris.data.repository.toPiggyBank
import cz.vymak.lampyris.data.repository.toSubscription
import cz.vymak.lampyris.data.repository.toSuggestion
import cz.vymak.lampyris.data.repository.toTag
import cz.vymak.lampyris.data.repository.toTransactionPage
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.time.LocalDate

/**
 * Decodes REAL responses captured from a Firefly III server with the DTOs and runs the mappers over them.
 *
 * The samples hold private financial data and are never part of the repository: point the environment variable
 * FIREFLY_SAMPLES_DIR at the directory (file names as listed below) to run it; without it the test is skipped.
 * Failure messages contain only file names, counts and exception types, never response content.
 */
class SampleResponsesParsingTest {

    private val samplesDir: File? = System.getenv("FIREFLY_SAMPLES_DIR")
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
        ?.takeIf { it.isDirectory }

    private fun <T> list(serializer: KSerializer<T>, text: String): ListResponse<T> =
        FireflyJson.decodeFromString(ListResponse.serializer(serializer), text)

    private fun <T> single(serializer: KSerializer<T>, text: String): SingleResponse<T> =
        FireflyJson.decodeFromString(SingleResponse.serializer(serializer), text)

    private fun <T> bare(serializer: KSerializer<T>, text: String): List<T> =
        decodeElements(FireflyJson.parseToJsonElement(text), serializer)

    private fun accounts(text: String) {
        val response = list(AccountAttributes.serializer(), text)
        assertEquals(response.data.size, response.data.map { it.toAccount() }.size)
    }

    private fun transactions(text: String) {
        val response = list(TransactionGroupAttributes.serializer(), text)
        val page = response.toTransactionPage()
        val rawSplits = response.data.distinctBy { it.id }.sumOf { it.attributes.transactions.size }
        assertEquals(rawSplits, page.items.sumOf { it.splits.size }, "splits lost while mapping")
    }

    private fun balanceChart(text: String) {
        val datasets = bare(ChartDataSetDto.serializer(), text)
        val series = balanceSeries(datasets, datasets.indices.map { it.toString() }, emptyMap())
        series.zip(datasets).forEach { (s, d) -> assertEquals(d.entries.size, s.points.size, "chart points lost") }
    }

    private fun insights(text: String) {
        val rows = bare(InsightEntryDto.serializer(), text)
        namedAmounts(rows, emptyList(), "none", CurrencyResolver(null))
    }

    private fun subscriptions(text: String) {
        val response = list(SubscriptionAttributes.serializer(), text)
        val today = LocalDate.now()
        response.data.forEach { it.toSubscription(today.withDayOfMonth(1), today.plusMonths(1), today) }
    }

    private fun items(text: String) {
        bare(AutocompleteItemDto.serializer(), text).forEach { assertNotNull(it.toSuggestion()) }
    }

    /** Sample file name -> check. Files that are missing in the directory are skipped. */
    private val checks: Map<String, (String) -> Any?> = linkedMapOf<String, (String) -> Any?>(
        "about.json" to { text -> assertTrue(FireflyJson.decodeFromString(AboutResponse.serializer(), text).data.version!!.isNotBlank()) },
        "about_user.json" to { text -> single(UserAttributes.serializer(), text) },
        "currencies_primary.json" to { text ->
            single(CurrencyAttributes.serializer(), text).data.let { assertNotNull(it.attributes.toCurrency(it.id)) }
        },
        "currencies_default.json" to { text -> single(CurrencyAttributes.serializer(), text) },
        "currencies_native.json" to { text -> assertNotNull(FireflyJson.decodeFromString(ErrorResponse.serializer(), text).message) },
        "currencies.json" to { text -> list(CurrencyAttributes.serializer(), text) },
        "accounts_asset.json" to ::accounts,
        "accounts_all.json" to ::accounts,
        "accounts_expense.json" to ::accounts,
        "accounts_revenue.json" to ::accounts,
        "accounts_liab.json" to ::accounts,
        "account_tx.json" to ::transactions,
        "transactions.json" to ::transactions,
        "search_tx.json" to ::transactions,
        "summary_basic.json" to { text -> summaryOf(FireflyJson.parseToJsonElement(text), CurrencyResolver(null)) },
        "chart_account_overview.json" to ::balanceChart,
        "chart_overview_1d.json" to ::balanceChart,
        "chart_overview_pref.json" to ::balanceChart,
        "chart_balance.json" to { text -> bare(ChartDataSetDto.serializer(), text) },
        "chart_category.json" to { text -> bare(ChartDataSetDto.serializer(), text) },
        "chart_budget.json" to { text -> bare(ChartDataSetDto.serializer(), text) },
        "insight_expense_category.json" to ::insights,
        "insight_expense_total.json" to ::insights,
        "insight_income_total.json" to ::insights,
        "insight_expense_budget.json" to ::insights,
        "budgets.json" to { text -> budgetsOf(list(BudgetAttributes.serializer(), text).data, emptyList()) },
        "budget_limits.json" to { text -> budgetsOf(emptyList(), list(BudgetLimitAttributes.serializer(), text).data) },
        "available_budgets.json" to { text -> list(JsonObject.serializer(), text) },
        "categories.json" to { text -> list(CategoryAttributes.serializer(), text).data.forEach { it.toCategory() } },
        "piggy_banks.json" to { text -> list(PiggyBankAttributes.serializer(), text).data.forEach { it.toPiggyBank() } },
        "subscriptions.json" to ::subscriptions,
        "subscriptions_dated.json" to ::subscriptions,
        "bills.json" to ::subscriptions,
        "tags.json" to { text -> list(TagAttributes.serializer(), text).data.forEach { it.toTag() } },
        "autocomplete_accounts.json" to { text ->
            bare(AutocompleteAccountDto.serializer(), text).forEach { assertNotNull(it.toAccountSuggestion()) }
        },
        "autocomplete_budgets.json" to ::items,
        "autocomplete_categories.json" to ::items,
        "autocomplete_tags.json" to ::items,
        "autocomplete_tx.json" to { text ->
            bare(AutocompleteItemDto.serializer(), text).forEach { assertNotNull(it.toDescriptionSuggestion()) }
        },
    )

    @TestFactory
    fun `real responses decode and map`(): List<DynamicTest> {
        assumeTrue(samplesDir != null, "FIREFLY_SAMPLES_DIR is not set; skipping the real-sample test")
        val dir = samplesDir ?: return emptyList()
        return checks.mapNotNull { (name, check) ->
            val file = File(dir, name)
            if (!file.isFile) return@mapNotNull null
            DynamicTest.dynamicTest(name) {
                try {
                    check(file.readText(Charsets.UTF_8))
                } catch (e: AssertionError) {
                    fail<Unit>("$name: ${e.message}")
                } catch (e: Exception) {
                    // Only the type: exception messages of the JSON parser may quote private response content.
                    fail<Unit>("$name could not be decoded or mapped: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}
