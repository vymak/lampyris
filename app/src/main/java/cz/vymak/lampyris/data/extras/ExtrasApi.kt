package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.api.dto.CurrencyAttributes
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import kotlinx.serialization.json.JsonElement
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Phase 4 endpoints of the Firefly III REST API v1: transaction links, the insight charts the main API does not use
 * and the transactions CSV export (verified against the v6.7.15 source, see docs/PHASE4_NOTES.md).
 *
 * Every path is RELATIVE to `.../api/v1/` and served by the normal Firefly client of
 * [cz.vymak.lampyris.data.api.ApiClientFactory]: bearer token, `Accept: application/json` on every request (also on
 * the export, which needs it: `text/csv` gives 406 and errors must come back as JSON), `Content-Type:
 * application/json` on every non-GET request.
 */
internal interface ExtrasApi {

    @GET("currencies/primary")
    suspend fun primaryCurrency(): SingleResponse<CurrencyAttributes>

    // ---- Transaction links ----

    /** Global link types (no user scope), sorted by name. Paged by `page` + `limit` with `meta.pagination`. */
    @GET("link-types")
    suspend fun linkTypes(@Query("page") page: Int, @Query("limit") limit: Int): ListResponse<LinkTypeAttributes>

    /**
     * Links where the JOURNAL [journalId] is the inward side (first) or the outward side (then). 404 for a deleted
     * or foreign journal. Unlike `GET transaction-links` it does not hide links to soft-deleted journals.
     */
    @GET("transaction-journals/{id}/links")
    suspend fun journalLinks(
        @Path("id") journalId: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<TransactionLinkAttributes>

    /** The whole transaction GROUP that contains the JOURNAL [journalId] (data.id is the group id). */
    @GET("transaction-journals/{id}")
    suspend fun groupOfJournal(@Path("id") journalId: String): SingleResponse<TransactionGroupAttributes>

    /**
     * Answers 200 (not 201). 422 when a link between the two journals exists already (in either direction and of
     * any type), for unknown journals or an unknown type.
     */
    @POST("transaction-links")
    suspend fun createLink(@Body body: TransactionLinkStoreRequest): SingleResponse<TransactionLinkAttributes>

    /** 204 with an empty body; a hard delete. */
    @DELETE("transaction-links/{id}")
    suspend fun deleteLink(@Path("id") id: String): Response<Unit>

    // ---- Insight (bare JSON arrays of InsightEntryDto, no paging, unsorted; start == end is allowed) ----

    /** Rows per (destination account, currency), negative; plus a row in the foreign currency of foreign amounts. */
    @GET("insight/expense/expense")
    suspend fun insightExpenseByExpenseAccount(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Rows per (tag, currency), negative; a journal with N tags counts N times; foreign rows lack id and name. */
    @GET("insight/expense/tag")
    suspend fun insightExpenseByTag(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Totals per currency of withdrawals without any tag, negative. */
    @GET("insight/expense/no-tag")
    suspend fun insightExpenseNoTag(@Query("start") start: String, @Query("end") end: String): JsonElement

    /** Rows per (source account, currency), positive; plus a row in the foreign currency of foreign amounts. */
    @GET("insight/income/revenue")
    suspend fun insightIncomeByRevenue(@Query("start") start: String, @Query("end") end: String): JsonElement

    // ---- Export ----

    /**
     * The CSV of every journal (split) dated [start]..[end] (both inclusive). [start] must be STRICTLY before [end]
     * (equal dates give 422) and both must be sent (start alone gives 422). Success is 200 with
     * `application/octet-stream`; the CSV is built in memory on the server before the first byte is sent.
     */
    @Streaming
    @GET("data/export/transactions")
    suspend fun exportTransactions(
        @Query("start") start: String,
        @Query("end") end: String,
        @Query("type") type: String,
    ): Response<ResponseBody>

    companion object {
        /** The only export format (`in:csv`, lower case). */
        const val EXPORT_TYPE_CSV = "csv"
    }
}
