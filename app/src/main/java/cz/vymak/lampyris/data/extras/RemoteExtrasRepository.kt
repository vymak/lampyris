package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.attachments.copyCancellable
import cz.vymak.lampyris.data.attachments.limitedTo
import cz.vymak.lampyris.data.attachments.writeAtomically
import cz.vymak.lampyris.data.extras.ExtrasApi.Companion.EXPORT_TYPE_CSV
import cz.vymak.lampyris.data.extras.ExtrasRules.connects
import cz.vymak.lampyris.data.repository.CurrencyResolver
import cz.vymak.lampyris.data.repository.InsightBreakdown
import cz.vymak.lampyris.data.repository.PrimaryConversion
import cz.vymak.lampyris.data.repository.decodeElements
import cz.vymak.lampyris.data.repository.mayHaveForeignAmounts
import cz.vymak.lampyris.data.repository.toApi
import cz.vymak.lampyris.data.repository.toCurrency
import cz.vymak.lampyris.data.repository.toTransactionGroup
import cz.vymak.lampyris.data.repository.withoutForeignAmounts
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import retrofit2.HttpException
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * [ExtrasRepository] over the Firefly III REST API v1 (verified against the v6.7.15 source; docs/PHASE4_NOTES.md,
 * whose reviewer corrections override).
 *
 * Structured like the other remote repositories: the Retrofit services are created per [Credentials] (read from
 * [SettingsRepository] on every call), every call runs on the IO dispatcher inside [ApiErrors.call], so only
 * [FireflyException] escapes, and every successful link write emits on [changes].
 *
 * - Links join JOURNALS (split ids), never groups; ids are sent as JSON numbers. Creating a link for a pair that is
 *   linked already (either direction, any type) is a [FireflyException.Validation] with a Czech message.
 * - Link types are global and change only by the site owner: they are cached per server and token for
 *   [LINK_TYPES_TTL_MINUTES] minutes (an unknown type id from the server drops the cache).
 * - Insight charts: positive amounts, one entry per (object, currency), largest first.
 * - The CSV export uses the same OkHttp client as every other call ([ApiClientFactory.createClient], so the bearer
 *   token, the JSON Accept header and the redirect and HTML checks stay) derived with `newBuilder()` for long
 *   timeouts: the server builds the whole CSV in memory before sending the first byte.
 */
class RemoteExtrasRepository internal constructor(
    private val settings: SettingsRepository,
    private val apiFactory: (Credentials) -> ExtrasApis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nanoTime: () -> Long = System::nanoTime,
    private val conversion: PrimaryConversion = PrimaryConversion(),
) : ExtrasRepository {

    constructor(settings: SettingsRepository, enableHttpLogging: Boolean, conversion: PrimaryConversion = PrimaryConversion()) : this(
        settings = settings,
        apiFactory = { credentials -> createApis(credentials, enableHttpLogging) },
        conversion = conversion,
    )

    /** The services of one server and token: [api] for everything here, [export] (long timeouts) for the CSV export, [main] for the rest. */
    internal class ExtrasApis(val api: ExtrasApi, val export: ExtrasApi, val main: FireflyApi)

    private class CachedLinkTypes(val types: List<LinkType>, val loadedAt: Long)

    private class Session(val credentials: Credentials, val apis: ExtrasApis) {
        @Volatile
        var primaryCurrency: Currency? = null

        @Volatile
        var linkTypes: CachedLinkTypes? = null
    }

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    private val sessionLock = Mutex()

    @Volatile
    private var session: Session? = null

    private suspend fun session(): Session {
        val credentials = settings.credentials() ?: throw FireflyException.NotConfigured()
        session?.let { if (it.credentials == credentials) return it }
        return sessionLock.withLock {
            session?.takeIf { it.credentials == credentials }
                ?: Session(credentials, apiFactory(credentials)).also { session = it }
        }
    }

    private suspend fun <T> call(block: suspend (Session) -> T): T = withContext(ioDispatcher) {
        ApiErrors.call { block(session()) }
    }

    private fun notifyChanged() {
        mutableChanges.tryEmit(Unit)
    }

    // ---- Transaction links ----

    override suspend fun linkTypes(): List<LinkType> = call { s -> linkTypes(s) }

    private suspend fun linkTypes(s: Session): List<LinkType> {
        val now = nanoTime()
        s.linkTypes?.takeIf { now - it.loadedAt in 0 until LINK_TYPES_TTL_NANOS }?.let { return it.types }
        val types = allPages { page -> s.apis.api.linkTypes(page, LIST_LIMIT) }
            .mapNotNull { it.toLinkType() }
            .sortedWith(ExtrasRules.linkTypeOrder)
        s.linkTypes = CachedLinkTypes(types, now)
        return types
    }

    override suspend fun linksOfJournal(journalId: String): List<TransactionLink> = call { s ->
        journalLinks(s, journalPathId(journalId))
    }

    private suspend fun journalLinks(s: Session, journalId: String): List<TransactionLink> =
        allPages { page -> s.apis.api.journalLinks(journalId, page, LIST_LIMIT) }
            .mapNotNull { it.toTransactionLink() }
            .sortedWith(ExtrasRules.linkOrder)

    override suspend fun groupOfJournal(journalId: String): TransactionGroup = call { s ->
        val id = journalPathId(journalId)
        s.apis.api.groupOfJournal(id).data.toTransactionGroup()
            ?: throw FireflyException.Server(0, "The transaction of journal $id has no readable split")
    }

    override suspend fun createLink(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ): TransactionLink {
        val request = ExtrasRules.storeRequest(linkTypeId, inwardJournalId, outwardJournalId, notes)
        return call { s ->
            val created = try {
                s.apis.api.createLink(request)
            } catch (e: HttpException) {
                if (e.code() != HTTP_UNPROCESSABLE) throw e
                throw linkValidationError(s, request, e.response()?.errorBody()?.string())
            }
            notifyChanged()
            // Stored: an unreadable item must not turn the success into an error.
            created.data.toTransactionLink() ?: TransactionLink(
                id = created.data.id,
                linkTypeId = request.linkTypeId.toString(),
                inwardJournalId = request.inwardId.toString(),
                outwardJournalId = request.outwardId.toString(),
                notes = request.notes,
            )
        }
    }

    /**
     * The 422 of `POST transaction-links` with Czech messages where the server's are hard-coded English:
     * - a pair that is linked already: by the after-hook message, or (if a later server words it differently) by
     *   looking the pair up in the links of the inward journal;
     * - an unknown link type (the cached types are dropped);
     * - a journal that does not exist any more.
     * Other messages (translated by the server into the user's language) are kept.
     */
    private suspend fun linkValidationError(
        s: Session,
        request: TransactionLinkStoreRequest,
        body: String?,
    ): FireflyException {
        val error = ApiErrors.fromHttp(HTTP_UNPROCESSABLE, body)
        if (error !is FireflyException.Validation) return error
        val fields = error.fieldErrors
        val journalMessages = fields[ExtrasRules.FIELD_INWARD].orEmpty() + fields[ExtrasRules.FIELD_OUTWARD].orEmpty()
        if (journalMessages.any(ExtrasRules::isAlreadyLinkedMessage)) return ExtrasRules.alreadyLinked()
        if (fields.containsKey(ExtrasRules.FIELD_LINK_TYPE)) {
            s.linkTypes = null
            return ExtrasRules.unknownLinkType()
        }
        if (journalMessages.isNotEmpty() && isLinked(s, request)) return ExtrasRules.alreadyLinked()
        if (journalMessages.any(ExtrasRules::isUnknownJournalMessage)) {
            val mapped = fields.mapValues { (field, messages) ->
                val journalField = field == ExtrasRules.FIELD_INWARD || field == ExtrasRules.FIELD_OUTWARD
                val unknown = journalField && messages.any(ExtrasRules::isUnknownJournalMessage)
                if (unknown) listOf(ExtrasRules.UNKNOWN_JOURNAL) else messages
            }
            return ExtrasRules.validation(mapped)
        }
        return error
    }

    /** Whether the two journals of [request] are linked (either direction); false when that cannot be read. */
    private suspend fun isLinked(s: Session, request: TransactionLinkStoreRequest): Boolean = try {
        val inward = request.inwardId.toString()
        val outward = request.outwardId.toString()
        journalLinks(s, inward).any { it.connects(inward, outward) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    override suspend fun deleteLink(linkId: String) = call { s ->
        val id = ExtrasRules.idOf(linkId)?.toString() ?: throw FireflyException.NotFound()
        val response = s.apis.api.deleteLink(id)
        if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        notifyChanged()
    }

    // ---- Insight charts ----

    override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount> =
        insight(start, end, InsightBreakdown.EXPENSE_ACCOUNT) { api, from, to -> api.insightExpenseByExpenseAccount(from, to) }

    override suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount> = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val rows = async { s.apis.api.insightExpenseByTag(from.toApi(), to.toApi()).insightRows() }
            val untagged = async { s.apis.api.insightExpenseNoTag(from.toApi(), to.toApi()).insightRows() }
            val primary = async { primaryOrNull(s) }
            insightAmounts(rows.await(), untagged.await(), ExtrasRules.NO_TAG_NAME, CurrencyResolver(primary.await()))
        }
    }

    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> =
        insight(start, end, InsightBreakdown.REVENUE_ACCOUNT) { api, from, to -> api.insightIncomeByRevenue(from, to) }

    /** One group endpoint without a "none" entry; a payment counts only in its own currency, as in the totals. */
    private suspend fun insight(
        start: LocalDate,
        end: LocalDate,
        breakdown: InsightBreakdown,
        fetch: suspend (ExtrasApi, start: String, end: String) -> JsonElement,
    ): List<NamedAmount> = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val primary = async { primaryOrNull(s) }
            val all = fetch(s.apis.api, from.toApi(), to.toApi()).insightRows()
            // A server that converts has every payment in the primary currency: other rows are only its foreign amounts.
            val converted = all.mayHaveForeignAmounts() && conversion.isOn(s.credentials, s.apis.main, ::notifyChanged)
            val rows = if (converted) {
                primary.await()?.let { own -> all.filter { it.currencyCode == own.code } } ?: all
            } else {
                s.apis.main.withoutForeignAmounts(all, breakdown, from, to)
            }
            insightAmounts(rows, emptyList(), "", CurrencyResolver(primary.await()))
        }
    }

    /** The primary currency (cached per session), only to show primary-currency rows with their symbol. */
    private suspend fun primaryOrNull(s: Session): Currency? {
        s.primaryCurrency?.let { return it }
        return try {
            val resource = s.apis.api.primaryCurrency().data
            resource.attributes.toCurrency(resource.id)?.also { s.primaryCurrency = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    // ---- Export ----

    override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) = call { s ->
        val (from, to) = ordered(start, end)
        // The export needs start strictly BEFORE end: one day is asked as day..day+1 and the next day's rows dropped.
        val singleDay = from == to
        val response = s.apis.export.exportTransactions(
            start = from.toApi(),
            end = (if (singleDay) to.plusDays(1) else to).toApi(),
            type = EXPORT_TYPE_CSV,
        )
        if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        val body = response.body() ?: throw FireflyException.Server(response.code(), "Empty export")
        body.use {
            // Success is application/octet-stream; JSON here would be an error or not the export at all.
            if (body.contentType()?.subtype?.contains("json", ignoreCase = true) == true) {
                throw FireflyException.Server(response.code(), "JSON instead of the CSV export")
            }
            writeAtomically(target) { output ->
                body.byteStream().limitedTo(MAX_EXPORT_BYTES).use { input ->
                    if (singleDay) ExportCsv.copyRowsOfDay(input, output, from) else copyCancellable(input, output)
                }
            }
        }
    }

    // ---- Helpers ----

    private fun JsonElement.insightRows(): List<InsightEntryDto> = decodeElements(this, InsightEntryDto.serializer())

    /** The journal id for a path: digits only, otherwise the journal cannot exist ([FireflyException.NotFound]). */
    private fun journalPathId(journalId: String): String =
        ExtrasRules.idOf(journalId)?.toString() ?: throw FireflyException.NotFound()

    private fun ordered(start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> =
        if (end.isBefore(start)) end to start else start to end

    /** Every page of a list by `meta.pagination` (never `links.next`), duplicate ids dropped. */
    private suspend fun <T> allPages(fetch: suspend (page: Int) -> ListResponse<T>): List<Resource<T>> {
        val items = ArrayList<Resource<T>>()
        var page = 1
        while (true) {
            val response = fetch(page)
            items += response.data
            if (response.data.isEmpty() || page >= response.meta.pagination.totalPages || page >= MAX_PAGES) break
            page++
        }
        return items.distinctBy { it.id }
    }

    internal companion object {
        /** Page size of the link and link type lists (the server allows up to 65536). */
        const val LIST_LIMIT = 100

        /**
         * Largest CSV export the app stores (200 MiB; a row is a few hundred bytes, so far beyond any real ledger).
         * The export has no size the app could check first, so a response without an end must not fill the storage.
         */
        const val MAX_EXPORT_BYTES: Long = 200L * 1024 * 1024

        /** Safety stop for paging loops. */
        private const val MAX_PAGES = 200

        private const val HTTP_UNPROCESSABLE = 422

        const val LINK_TYPES_TTL_MINUTES = 15L
        private val LINK_TYPES_TTL_NANOS = TimeUnit.MINUTES.toNanos(LINK_TYPES_TTL_MINUTES)

        /** Read timeout of the export: the server sends nothing until the whole CSV is built. */
        const val EXPORT_READ_TIMEOUT_MINUTES = 5L

        /** Upper bound of a whole export call (connect, server work and download). */
        const val EXPORT_CALL_TIMEOUT_MINUTES = 10L

        /**
         * The services of one server and token, all on ONE client of [ApiClientFactory.createClient] (bearer token,
         * JSON Accept header, no redirects, one-shot writes, Authorization redacted in debug logs at BASIC level, so
         * the CSV is never logged).
         */
        fun createApis(credentials: Credentials, enableHttpLogging: Boolean): ExtrasApis {
            val baseUrl = ServerUrl.apiBase(credentials.baseUrl)
            val client = ApiClientFactory.createClient(credentials.token, enableHttpLogging, credentials.headers)
            val retrofit = ApiClientFactory.createRetrofit(baseUrl, client)
            return ExtrasApis(
                api = retrofit.create(ExtrasApi::class.java),
                main = retrofit.create(FireflyApi::class.java),
                export = ApiClientFactory.createRetrofit(baseUrl, exportClient(client)).create(ExtrasApi::class.java),
            )
        }

        /**
         * [client] with the export's long timeouts. Derived with `newBuilder()`, never built fresh: it keeps the
         * interceptors (token, Accept, redirect/HTML checks), the connection pool and the dispatcher.
         */
        fun exportClient(client: OkHttpClient): OkHttpClient = client.newBuilder()
            .readTimeout(EXPORT_READ_TIMEOUT_MINUTES, TimeUnit.MINUTES)
            .callTimeout(EXPORT_CALL_TIMEOUT_MINUTES, TimeUnit.MINUTES)
            .build()
    }
}
