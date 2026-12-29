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
import cz.vymak.lampyris.data.api.dto.PiggyBankUpdateRequest
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.data.api.dto.UserAttributes
import kotlinx.serialization.json.JsonElement
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Firefly III REST API v1 (verified against v6.7.15, see docs/API_NOTES.md).
 *
 * Rules for every method:
 * - The Retrofit base URL ends with `/api/v1/` (ServerUrl.apiBase) and every path here is RELATIVE (no leading
 *   slash), so installations under a sub-path (https://host/firefly) work.
 * - Dates are `yyyy-MM-dd` strings. Null query values are omitted by Retrofit.
 * - Lists are paged with `page` + `limit`; callers loop with `meta.pagination` and never follow `links.next`
 *   (it drops filters and may point to an internal host).
 * - Endpoints that answer with a bare JSON array or a dynamic object (summary, charts, insights, autocomplete)
 *   return [JsonElement]; the repository decodes the elements tolerantly (see the KDoc for the element type).
 */
interface FireflyApi {

    // ---- System ----

    @GET("about")
    suspend fun about(): AboutResponse

    @GET("about/user")
    suspend fun aboutUser(): SingleResponse<UserAttributes>

    @GET("currencies/primary")
    suspend fun primaryCurrency(): SingleResponse<CurrencyAttributes>

    // ---- Accounts ----

    /** [type]: one of asset, expense, revenue, liabilities, all (a single value; comma lists give 422). */
    @GET("accounts")
    suspend fun accounts(
        @Query("type") type: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<AccountAttributes>

    @GET("accounts/{id}")
    suspend fun account(@Path("id") id: String): SingleResponse<AccountAttributes>

    /**
     * The CSV of all accounts of all types (`application/octet-stream`). Read only for `in_net_worth`, which tells a
     * missing value from "no" (see [cz.vymak.lampyris.data.repository.NetWorthFlags]).
     */
    @Streaming
    @GET("data/export/accounts")
    suspend fun exportAccounts(@Query("type") type: String = "csv"): Response<ResponseBody>

    /**
     * [start] and [end] must be sent together (required_with) and start must be strictly before end (else 422),
     * both inclusive whole days within 1970-01-03..2038-01-16. No `types` filter is sent, so the server default
     * `all` applies (includes opening balances and reconciliations).
     */
    @GET("accounts/{id}/transactions")
    suspend fun accountTransactions(
        @Path("id") id: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
        @Query("start") start: String?,
        @Query("end") end: String?,
    ): ListResponse<TransactionGroupAttributes>

    // ---- Transactions ----

    /**
     * [type] is withdrawal, deposit, transfer or [DEFAULT_TRANSACTION_TYPES] and is always sent: without it v6.7.25 answers
     * with an empty list. Since v6.7.25 [start] and [end] are checked as in [accountTransactions].
     */
    @GET("transactions")
    suspend fun transactions(
        @Query("page") page: Int,
        @Query("limit") limit: Int,
        @Query("start") start: String?,
        @Query("end") end: String?,
        @Query("type") type: String,
    ): ListResponse<TransactionGroupAttributes>

    @GET("search/transactions")
    suspend fun searchTransactions(
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TransactionGroupAttributes>

    /** [id] is the transaction GROUP id. */
    @GET("transactions/{id}")
    suspend fun transaction(@Path("id") id: String): SingleResponse<TransactionGroupAttributes>

    /** Answers 200 (not 201) with the stored group. */
    @POST("transactions")
    suspend fun createTransaction(@Body body: TransactionWriteRequest): SingleResponse<TransactionGroupAttributes>

    /** Splits not referenced by `transaction_journal_id` in the body are DELETED by the server. */
    @PUT("transactions/{id}")
    suspend fun updateTransaction(
        @Path("id") id: String,
        @Body body: TransactionWriteRequest,
    ): SingleResponse<TransactionGroupAttributes>

    /** Answers 204 with an empty body; check [Response.isSuccessful]. */
    @DELETE("transactions/{id}")
    suspend fun deleteTransaction(@Path("id") id: String): Response<Unit>

    // ---- Dashboard ----

    /**
     * Object keyed by dynamic names ("spent-in-CZK", ...) of [cz.vymak.lampyris.data.api.dto.SummaryEntryDto],
     * or `[]` when empty. start == end is allowed.
     */
    @GET("summary/basic")
    suspend fun summaryBasic(
        @Query("start") start: String,
        @Query("end") end: String,
    ): JsonElement

    /**
     * Bare array of [ChartDataSetDto], one per account, values = end-of-day balances. [period] is 1D, 1W, 1M, 3M,
     * 6M or 1Y. [accounts] is sent as repeated `accounts[]=<id>` (PHP array syntax); `preselected` is never sent
     * (`preselected=empty` gives 422).
     */
    @GET("chart/account/overview")
    suspend fun chartAccountOverview(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("period") period: String,
        @Query("accounts[]") accounts: List<String>,
    ): JsonElement

    /** Bare array of [InsightEntryDto] totals per currency (positive). */
    @GET("insight/income/total")
    suspend fun insightIncomeTotal(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Bare array of [InsightEntryDto] totals per currency (negative). */
    @GET("insight/expense/total")
    suspend fun insightExpenseTotal(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Bare array of [InsightEntryDto] rows per (category, currency), negative, unsorted. */
    @GET("insight/expense/category")
    suspend fun insightExpenseCategory(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Bare array of [InsightEntryDto] totals per currency of withdrawals without a category (negative). */
    @GET("insight/expense/no-category")
    suspend fun insightExpenseNoCategory(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Bare array of [InsightEntryDto] rows per (category, currency) of deposits, positive, unsorted. */
    @GET("insight/income/category")
    suspend fun insightIncomeCategory(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Bare array of [InsightEntryDto] totals per currency of deposits without a category (positive). */
    @GET("insight/income/no-category")
    suspend fun insightIncomeNoCategory(@Query("start") start: String, @Query("end") end: String): JsonElement

    @GET("currencies")
    suspend fun currencies(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<CurrencyAttributes>

    /**
     * Bare array of [InsightEntryDto] rows per (budget, currency), negative, unsorted. Without [budgets] the server
     * uses only ACTIVE budgets; pass every budget id (repeated `budgets[]=<id>`) to include inactive ones.
     */
    @GET("insight/expense/budget")
    suspend fun insightExpenseBudget(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("budgets[]") budgets: List<String>?,
    ): JsonElement

    /** Bare array of [InsightEntryDto] totals per currency of withdrawals without any budget (negative). */
    @GET("insight/expense/no-budget")
    suspend fun insightExpenseNoBudget(@Query("start") start: String, @Query("end") end: String): JsonElement

    // ---- Conversion to the primary currency (see PrimaryConversion) ----

    @GET("preferences/{name}")
    suspend fun preference(@Path("name") name: String): JsonElement

    /** [key] with its dots; every user may read it. */
    @GET("configuration/{key}")
    suspend fun configuration(@Path("key") key: String): JsonElement

    // ---- Budgets and categories ----

    /** Dates are not validated here; with both, `spent` is filled (negative sums). Includes inactive budgets. */
    @GET("budgets")
    suspend fun budgets(
        @Query("start") start: String?,
        @Query("end") end: String?,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<BudgetAttributes>

    /** Limits of ACTIVE budgets overlapping the range; start must be strictly before end. Unordered. */
    @GET("budget-limits")
    suspend fun budgetLimits(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<BudgetLimitAttributes>

    @GET("budgets/{id}/transactions")
    suspend fun budgetTransactions(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TransactionGroupAttributes>

    /** Start must be strictly before end. */
    @GET("categories")
    suspend fun categories(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<CategoryAttributes>

    @GET("categories/{id}/transactions")
    suspend fun categoryTransactions(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TransactionGroupAttributes>

    // ---- Piggy banks ----

    @GET("piggy-banks")
    suspend fun piggyBanks(
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<PiggyBankAttributes>

    @GET("piggy-banks/{id}")
    suspend fun piggyBank(@Path("id") id: String): SingleResponse<PiggyBankAttributes>

    /** `accounts[].current_amount` is the new ABSOLUTE amount; every linked account must be listed. */
    @PUT("piggy-banks/{id}")
    suspend fun updatePiggyBank(
        @Path("id") id: String,
        @Body body: PiggyBankUpdateRequest,
    ): SingleResponse<PiggyBankAttributes>

    // ---- Subscriptions and tags ----

    /** `/subscriptions` and `/bills` are aliases in v6.7.15. Start must be strictly before end. */
    @GET("subscriptions")
    suspend fun subscriptions(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<SubscriptionAttributes>

    @GET("tags")
    suspend fun tags(
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TagAttributes>

    // ---- Autocomplete (bare JSON arrays) ----

    /**
     * Bare array of [AutocompleteAccountDto]. [types] is a comma-joined list WITHOUT spaces after the commas of
     * case-sensitive tokens such as "Asset account" (unknown tokens give 422); null = all non-system types.
     */
    @GET("autocomplete/accounts")
    suspend fun autocompleteAccounts(
        @Query("query") query: String,
        @Query("types") types: String?,
        @Query("limit") limit: Int,
    ): JsonElement

    /** Bare array of [AutocompleteItemDto] `{id, name}`. */
    @GET("autocomplete/categories")
    suspend fun autocompleteCategories(@Query("query") query: String, @Query("limit") limit: Int): JsonElement

    /** Bare array of [AutocompleteItemDto] `{id, name, active}` (active budgets only). */
    @GET("autocomplete/budgets")
    suspend fun autocompleteBudgets(@Query("query") query: String, @Query("limit") limit: Int): JsonElement

    /** Bare array of [AutocompleteItemDto] `{id, name, tag}`. */
    @GET("autocomplete/tags")
    suspend fun autocompleteTags(@Query("query") query: String, @Query("limit") limit: Int): JsonElement

    /** Bare array of [AutocompleteItemDto] `{id, transaction_group_id, name, description}`. */
    @GET("autocomplete/transactions")
    suspend fun autocompleteTransactions(@Query("query") query: String, @Query("limit") limit: Int): JsonElement

    companion object {
        /** Page size of every list request (`limit`). */
        const val PAGE_SIZE: Int = 50

        /** `type` of the transaction list for withdrawal + deposit + transfer (`all` would add the system types). */
        const val DEFAULT_TRANSACTION_TYPES: String = "default"

        /** Number of autocomplete suggestions requested. */
        const val AUTOCOMPLETE_LIMIT: Int = 20
    }
}
