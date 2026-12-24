package cz.vymak.lampyris.data.api

import cz.vymak.lampyris.data.api.dto.AccountAttributes
import cz.vymak.lampyris.data.api.dto.AccountDetailAttributes
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitStoreRequest
import cz.vymak.lampyris.data.api.dto.BudgetLimitUpdateRequest
import cz.vymak.lampyris.data.api.dto.CategoryAttributes
import cz.vymak.lampyris.data.api.dto.CurrencyAttributes
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.ObjectGroupAttributes
import cz.vymak.lampyris.data.api.dto.ObjectGroupUpdateRequest
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.RecurrenceAttributes
import cz.vymak.lampyris.data.api.dto.RuleAttributes
import cz.vymak.lampyris.data.api.dto.RuleGroupAttributes
import cz.vymak.lampyris.data.api.dto.RuleGroupWriteRequest
import cz.vymak.lampyris.data.api.dto.RuleActiveRequest
import cz.vymak.lampyris.data.api.dto.RuleOrderRequest
import cz.vymak.lampyris.data.api.dto.RuleWriteRequest
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.SubscriptionDetailAttributes
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TagDetailAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import kotlinx.serialization.json.JsonObject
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
 * Write side of the Firefly III REST API v1 (phase 2: management), verified against v6.7.15; the server rules are in
 * docs/API_MANAGEMENT_NOTES.md. Same conventions as [FireflyApi]: RELATIVE paths under `.../api/v1/`, `yyyy-MM-dd`
 * dates, paging by `page` + `limit` with `meta.pagination` (never `links.next`: several of these endpoints build
 * wrong pagination links).
 *
 * - POST answers 200 with the stored object; DELETE (and the rule triggers) answer 204 with an empty body: check
 *   [Response.isSuccessful].
 * - Bodies typed as [JsonObject] distinguish an omitted key (unchanged) from an explicit JSON null (clear), which
 *   matters on PUT; they are built by `data/repository/ManagementWriteRequests`.
 */
interface ManagementApi {

    // ---- Accounts ----

    /** [type]: one value of asset, expense, revenue, liabilities, all. Includes inactive accounts. */
    @GET("accounts")
    suspend fun accounts(
        @Query("type") type: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<AccountAttributes>

    @GET("accounts/{id}")
    suspend fun accountDetail(@Path("id") id: String): SingleResponse<AccountDetailAttributes>

    /** As [FireflyApi.exportAccounts]. */
    @Streaming
    @GET("data/export/accounts")
    suspend fun exportAccounts(@Query("type") type: String = "csv"): Response<ResponseBody>

    @POST("accounts")
    suspend fun createAccount(@Body body: JsonObject): SingleResponse<AccountAttributes>

    /** Never send `type` (it triggers required_if rules and changes the uniqueness scope). */
    @PUT("accounts/{id}")
    suspend fun updateAccount(@Path("id") id: String, @Body body: JsonObject): SingleResponse<AccountAttributes>

    /** Deletes every transaction touching the account (also transfers) and every recurrence referencing it. */
    @DELETE("accounts/{id}")
    suspend fun deleteAccount(@Path("id") id: String): Response<Unit>

    // ---- Currencies ----

    /** All currencies; `enabled` tells whether the user's administration uses it. */
    @GET("currencies")
    suspend fun currencies(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<CurrencyAttributes>

    @GET("currencies/primary")
    suspend fun primaryCurrency(): SingleResponse<CurrencyAttributes>

    // ---- Categories ----

    /** Without dates: spent/earned are null. */
    @GET("categories")
    suspend fun categories(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<CategoryAttributes>

    @POST("categories")
    suspend fun createCategory(@Body body: JsonObject): SingleResponse<CategoryAttributes>

    @PUT("categories/{id}")
    suspend fun updateCategory(@Path("id") id: String, @Body body: JsonObject): SingleResponse<CategoryAttributes>

    @DELETE("categories/{id}")
    suspend fun deleteCategory(@Path("id") id: String): Response<Unit>

    // ---- Tags ----
    // {tag} is resolved by the server by NAME first, then by id: a tag named "12" shadows the tag with id 12. The
    // repository verifies data.id of GET tags/{tag} before using a path for writes.

    @GET("tags/{tag}")
    suspend fun tag(@Path("tag") tag: String): SingleResponse<TagDetailAttributes>

    @POST("tags")
    suspend fun createTag(@Body body: JsonObject): SingleResponse<TagAttributes>

    /** Without latitude/longitude/zoom_level the server DELETES the stored location: always send them back. */
    @PUT("tags/{tag}")
    suspend fun updateTag(@Path("tag") tag: String, @Body body: JsonObject): SingleResponse<TagAttributes>

    @DELETE("tags/{tag}")
    suspend fun deleteTag(@Path("tag") tag: String): Response<Unit>

    @GET("tags/{tag}/transactions")
    suspend fun tagTransactions(
        @Path("tag") tag: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
        @Query("start") start: String? = null,
        @Query("end") end: String? = null,
    ): ListResponse<TransactionGroupAttributes>

    // ---- Object groups (no POST: groups are created by giving an object a new object_group_title) ----

    /** Side effect on the server: renumbers the group order to 1..n. */
    @GET("object-groups")
    suspend fun objectGroups(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<ObjectGroupAttributes>

    @GET("object-groups/{id}")
    suspend fun objectGroup(@Path("id") id: String): SingleResponse<ObjectGroupAttributes>

    @PUT("object-groups/{id}")
    suspend fun updateObjectGroup(
        @Path("id") id: String,
        @Body body: ObjectGroupUpdateRequest,
    ): SingleResponse<ObjectGroupAttributes>

    /** Detaches only piggy banks: accounts, categories and subscriptions must be detached BEFORE (else orphans). */
    @DELETE("object-groups/{id}")
    suspend fun deleteObjectGroup(@Path("id") id: String): Response<Unit>

    @GET("object-groups/{id}/piggy-banks")
    suspend fun objectGroupPiggyBanks(
        @Path("id") id: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<PiggyBankAttributes>

    @GET("object-groups/{id}/bills")
    suspend fun objectGroupSubscriptions(
        @Path("id") id: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<SubscriptionAttributes>

    // ---- Budgets and budget limits ----

    @GET("budgets/{id}")
    suspend fun budget(@Path("id") id: String): SingleResponse<BudgetAttributes>

    @POST("budgets")
    suspend fun createBudget(@Body body: JsonObject): SingleResponse<BudgetAttributes>

    /** auto_budget_* changes are applied only when auto_budget_type is in the body. */
    @PUT("budgets/{id}")
    suspend fun updateBudget(@Path("id") id: String, @Body body: JsonObject): SingleResponse<BudgetAttributes>

    /** Also hard-deletes every budget limit of the budget. */
    @DELETE("budgets/{id}")
    suspend fun deleteBudget(@Path("id") id: String): Response<Unit>

    /** With both dates: limits OVERLAPPING the range (not only exact matches). Order is not validated here. */
    @GET("budgets/{id}/limits")
    suspend fun budgetLimits(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<BudgetLimitAttributes>

    /** 422 on `start` when a limit with the same budget, dates and currency exists. */
    @POST("budgets/{id}/limits")
    suspend fun createBudgetLimit(
        @Path("id") id: String,
        @Body body: BudgetLimitStoreRequest,
    ): SingleResponse<BudgetLimitAttributes>

    @PUT("budgets/{id}/limits/{limitId}")
    suspend fun updateBudgetLimit(
        @Path("id") id: String,
        @Path("limitId") limitId: String,
        @Body body: BudgetLimitUpdateRequest,
    ): SingleResponse<BudgetLimitAttributes>

    @DELETE("budgets/{id}/limits/{limitId}")
    suspend fun deleteBudgetLimit(@Path("id") id: String, @Path("limitId") limitId: String): Response<Unit>

    // ---- Subscriptions (formerly bills; /subscriptions and /bills are aliases) ----

    @GET("subscriptions/{id}")
    suspend fun subscription(@Path("id") id: String): SingleResponse<SubscriptionDetailAttributes>

    /** Always send `active` (the server default is FALSE). */
    @POST("subscriptions")
    suspend fun createSubscription(@Body body: JsonObject): SingleResponse<SubscriptionAttributes>

    @PUT("subscriptions/{id}")
    suspend fun updateSubscription(
        @Path("id") id: String,
        @Body body: JsonObject,
    ): SingleResponse<SubscriptionAttributes>

    @DELETE("subscriptions/{id}")
    suspend fun deleteSubscription(@Path("id") id: String): Response<Unit>

    // ---- Piggy banks ----

    @GET("piggy-banks/{id}")
    suspend fun piggyBank(@Path("id") id: String): SingleResponse<PiggyBankAttributes>

    @POST("piggy-banks")
    suspend fun createPiggyBank(@Body body: JsonObject): SingleResponse<PiggyBankAttributes>

    /** A non-empty `accounts` list REPLACES the linked accounts (unlisted ones lose their saved amount). */
    @PUT("piggy-banks/{id}")
    suspend fun updatePiggyBank(@Path("id") id: String, @Body body: JsonObject): SingleResponse<PiggyBankAttributes>

    @DELETE("piggy-banks/{id}")
    suspend fun deletePiggyBank(@Path("id") id: String): Response<Unit>

    // ---- Rule groups ----

    @GET("rule-groups")
    suspend fun ruleGroups(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<RuleGroupAttributes>

    @GET("rule-groups/{id}")
    suspend fun ruleGroup(@Path("id") id: String): SingleResponse<RuleGroupAttributes>

    @POST("rule-groups")
    suspend fun createRuleGroup(@Body body: RuleGroupWriteRequest): SingleResponse<RuleGroupAttributes>

    @PUT("rule-groups/{id}")
    suspend fun updateRuleGroup(
        @Path("id") id: String,
        @Body body: RuleGroupWriteRequest,
    ): SingleResponse<RuleGroupAttributes>

    /** Soft-deletes EVERY rule of the group too. */
    @DELETE("rule-groups/{id}")
    suspend fun deleteRuleGroup(@Path("id") id: String): Response<Unit>

    /** Unordered; includes inactive rules. */
    @GET("rule-groups/{id}/rules")
    suspend fun ruleGroupRules(
        @Path("id") id: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<RuleAttributes>

    /**
     * Read-only dry run of the group's ACTIVE rules: every match on ONE page (page/limit are ignored). Dates are
     * inclusive and read from the query string only. 500 when the group has no active rule.
     */
    @GET("rule-groups/{id}/test")
    suspend fun testRuleGroup(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
    ): ListResponse<TransactionGroupAttributes>

    /**
     * APPLIES the group's rules to existing transactions, synchronously, then answers 204. [start]/[end] MUST be
     * query parameters: in the body they are ignored and the actions run over the whole history. [body] is `{}`.
     */
    @POST("rule-groups/{id}/trigger")
    suspend fun triggerRuleGroup(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
        @Body body: JsonObject,
    ): Response<Unit>

    // ---- Rules ----

    /** Unordered (no ORDER BY on the server). */
    @GET("rules")
    suspend fun rules(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<RuleAttributes>

    @GET("rules/{id}")
    suspend fun rule(@Path("id") id: String): SingleResponse<RuleAttributes>

    @POST("rules")
    suspend fun createRule(@Body body: RuleWriteRequest): SingleResponse<RuleAttributes>

    /** `triggers` and `actions` in the body REPLACE the stored lists. */
    @PUT("rules/{id}")
    suspend fun updateRule(@Path("id") id: String, @Body body: RuleWriteRequest): SingleResponse<RuleAttributes>

    /** Only `active` (partial update: the stored triggers and actions stay). */
    @PUT("rules/{id}")
    suspend fun updateRuleActive(@Path("id") id: String, @Body body: RuleActiveRequest): SingleResponse<RuleAttributes>

    /** Moves the rule to a 1-based position in its group; the server shifts the others. */
    @PUT("rules/{id}")
    suspend fun updateRuleOrder(@Path("id") id: String, @Body body: RuleOrderRequest): SingleResponse<RuleAttributes>

    @DELETE("rules/{id}")
    suspend fun deleteRule(@Path("id") id: String): Response<Unit>

    /** Read-only dry run (also of inactive rules): every match on ONE page. Dates from the query string only. */
    @GET("rules/{id}/test")
    suspend fun testRule(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
    ): ListResponse<TransactionGroupAttributes>

    /** APPLIES the rule (see [triggerRuleGroup]: dates in the QUERY, never in the body); 204. */
    @POST("rules/{id}/trigger")
    suspend fun triggerRule(
        @Path("id") id: String,
        @Query("start") start: String,
        @Query("end") end: String,
        @Body body: JsonObject,
    ): Response<Unit>

    // ---- Recurring transactions ----

    @GET("recurrences")
    suspend fun recurrences(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<RecurrenceAttributes>

    @GET("recurrences/{id}")
    suspend fun recurrence(@Path("id") id: String): SingleResponse<RecurrenceAttributes>

    @POST("recurrences")
    suspend fun createRecurrence(@Body body: JsonObject): SingleResponse<RecurrenceAttributes>

    /** Every PUT needs `transactions` with the existing recurrence-transaction id. */
    @PUT("recurrences/{id}")
    suspend fun updateRecurrence(@Path("id") id: String, @Body body: JsonObject): SingleResponse<RecurrenceAttributes>

    /** Transactions it already created stay. */
    @DELETE("recurrences/{id}")
    suspend fun deleteRecurrence(@Path("id") id: String): Response<Unit>

    /** Its pagination links point to /transactions: page with our own parameters only. */
    @GET("recurrences/{id}/transactions")
    suspend fun recurrenceTransactions(
        @Path("id") id: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TransactionGroupAttributes>

    /**
     * Creates the transaction of the occurrence on [date] NOW ("create now", Firefly III >= 6.4.0; docs/PHASE4_NOTES.md
     * topic D). [date] is a plain `yyyy-MM-dd` in the QUERY (without it the server answers 500; a full timestamp with
     * another offset silently matches nothing). No body: HeadersInterceptor adds the Content-Type the server demands
     * on every POST (else 415). 200 with the created group, or 200 with `data: []` when nothing was created (not an
     * occurrence, outside first_date / latest_date / repeat_until, inactive, count reached, already created).
     * Never send two of these in parallel: concurrent triggers of one date can both create a transaction.
     */
    @POST("recurrences/{id}/trigger")
    suspend fun triggerRecurrence(
        @Path("id") id: String,
        @Query("date") date: String,
    ): ListResponse<TransactionGroupAttributes>
}
