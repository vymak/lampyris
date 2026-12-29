package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.data.api.FireflyApi.Companion.AUTOCOMPLETE_LIMIT
import cz.vymak.lampyris.data.api.FireflyApi.Companion.DEFAULT_TRANSACTION_TYPES
import cz.vymak.lampyris.data.api.FireflyApi.Companion.PAGE_SIZE
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.ServerClock
import cz.vymak.lampyris.data.api.dto.AutocompleteAccountDto
import cz.vymak.lampyris.data.api.dto.AutocompleteItemDto
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.ChartDataSetDto
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkPlan
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.MAX_LIMIT_PERIODS
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.SpentAndEarned
import cz.vymak.lampyris.domain.planBulkChange
import cz.vymak.lampyris.domain.runBulk
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.spentInPart
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import retrofit2.HttpException
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * [FireflyRepository] over the Firefly III REST API v1 (verified against v6.7.15; details in docs/API_NOTES.md).
 *
 * The Retrofit service is created per [Credentials] (read from [SettingsRepository] on every call) and rebuilt when
 * they change. Every call runs on the IO dispatcher inside [ApiErrors.call], so only [FireflyException] escapes.
 *
 * Transaction lists: Firefly III pages by SPLIT rows (ordered by date, split order, id), so a page may hold fewer
 * groups than the page size and the splits of one group can land on several, even non-adjacent pages. Copies of a
 * group inside one page are merged here; callers that append pages must MERGE groups across pages by group id and
 * journal id with [cz.vymak.lampyris.domain.model.mergePage] (deduplicating keeps a partial group), and open
 * details with [transaction].
 */
class RemoteFireflyRepository internal constructor(
    private val settings: SettingsRepository,
    private val apiFactory: (Credentials) -> FireflyApi,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val netWorthFlags: NetWorthFlags = NetWorthFlags(),
    private val conversion: PrimaryConversion = PrimaryConversion(),
) : FireflyRepository {

    constructor(
        settings: SettingsRepository,
        enableHttpLogging: Boolean,
        netWorthFlags: NetWorthFlags = NetWorthFlags(),
        conversion: PrimaryConversion = PrimaryConversion(),
    ) : this(
        settings = settings,
        apiFactory = { credentials -> ApiClientFactory.create(credentials, enableHttpLogging) },
        netWorthFlags = netWorthFlags,
        conversion = conversion,
    )

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    /** The service of one server + token, with the primary currency cached for it. */
    private class Session(val credentials: Credentials, val api: FireflyApi) {
        @Volatile
        var primaryCurrency: Currency? = null

        /** Transactions the server has confirmed as created, with [CreateAttempt.sentAt] of the attempt each one comes from. */
        val confirmed = ConcurrentHashMap<String, Long>()
    }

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

    /**
     * [call] for a change of a stored transaction. Without an answer it may have been made, and one that is gone is
     * still in the lists: they have to load again as after a success.
     */
    private suspend fun <T> writing(block: suspend (Session) -> T): T = try {
        call(block)
    } catch (e: FireflyException) {
        if (e.writeOutcomeUnknown || e is FireflyException.NotFound) notifyChanged()
        throw e
    }

    // ---- Server ----

    override suspend fun serverInfo(): ServerInfo = call { s ->
        coroutineScope {
            val about = async { s.api.about() }
            val user = async { s.api.aboutUser() }
            val currency = async { primaryOrNull(s) }
            val data = about.await().data
            ServerInfo(
                version = data.version.orEmpty(),
                apiVersion = data.apiVersion.orEmpty(),
                userEmail = user.await().data.attributes.email,
                primaryCurrency = currency.await(),
            )
        }
    }

    override suspend fun primaryCurrency(): Currency = call { s -> primary(s) }

    private suspend fun primary(s: Session): Currency {
        s.primaryCurrency?.let { return it }
        val resource = s.api.primaryCurrency().data
        val currency = resource.attributes.toCurrency(resource.id)
            ?: throw FireflyException.Server(0, "The primary currency has no code")
        s.primaryCurrency = currency
        return currency
    }

    /** The primary currency, or null when it cannot be loaded (used only to label rows without full currency data). */
    private suspend fun primaryOrNull(s: Session): Currency? = try {
        primary(s)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** The server converts other currencies to the primary one. */
    private suspend fun converts(s: Session): Boolean = conversion.isOn(s.credentials, s.api)

    // ---- Accounts ----

    override suspend fun accounts(type: AccountListType): List<Account> = call { s -> loadAccounts(s, type).withNetWorthFlags(s) }

    private suspend fun List<Account>.withNetWorthFlags(s: Session): List<Account> =
        netWorthFlags.correct(s.credentials, this) { s.api.exportAccounts() }

    private suspend fun loadAccounts(s: Session, type: AccountListType): List<Account> =
        allPages { page -> s.api.accounts(type.apiValue, page, PAGE_SIZE) }
            .filter { type != AccountListType.ALL || !isSystemAccountType(it.attributes.type) }
            .map { it.toAccount() }

    override suspend fun account(id: String): Account = call { s ->
        listOf(s.api.account(id).data.toAccount()).withNetWorthFlags(s).single()
    }

    /**
     * Whose account it is says its transactions: the server creates it with the first correction, between the two
     * accounts. The name ("<account> reconciliation (CZK)", in the language and with the account's name of that
     * moment) only decides where to look first, and for an account whose corrections were all deleted.
     */
    override suspend fun reconciliationAccountId(account: Account): String? = call { s ->
        coroutineScope {
            val own = async { loadAccounts(s, AccountListType.ASSET) }
            val found = allPages { page -> s.api.accounts("reconciliation", page, PAGE_SIZE) }.map { it.toAccount() }
            val assets = own.await()
            // "Cash" is also in the name of the one of "Cash EU": the longest account name in it counts.
            fun isNamedAfter(candidate: Account) =
                assets.filter { it.name in candidate.name }.maxByOrNull { it.name.length }?.id == account.id
            found.filter { it.currency.code == account.currency.code }
                .sortedByDescending { isNamedAfter(it) }
                .firstOrNull { candidate ->
                    val splits = s.api.accountTransactions(candidate.id, 1, 1, null, null).toTransactionPage().items.flatMap { it.splits }
                    if (splits.isEmpty()) isNamedAfter(candidate) else splits.any { it.sourceId == account.id || it.destinationId == account.id }
                }?.id
        }
    }

    /** Same paging caveat as [transactions]; includes opening balances and reconciliations of the account. */
    override suspend fun accountTransactions(
        accountId: String,
        page: Int,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = call { s ->
        // The API needs start and end together and start strictly before end (DateRangeRequest); no `types` filter.
        // A missing bound is open-ended (the API's date window); a single day is requested as day..day+1 and the
        // splits of the extra day are dropped again.
        val days = bothBounds(start, end)
        val range = days?.let { (from, to) -> strictRange(from, to) }
        val result = s.api.accountTransactions(accountId, page.coerceAtLeast(1), PAGE_SIZE, range?.first, range?.second)
            .toTransactionPage()
        if (days != null && days.first == days.second) result.splitsBetween(days.first, days.second) else result
    }

    // ---- Transactions ----

    /**
     * One page of transaction groups (newest first). Pages count SPLITS: a page may hold fewer groups than the page
     * size and a split group may appear again on later pages with other splits, so callers appending pages must
     * merge them with [cz.vymak.lampyris.domain.model.mergePage] (by group id and journal id, not just dedupe).
     */
    override suspend fun transactions(
        page: Int,
        type: TransactionListType,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = call { s ->
        val apiType = if (type == TransactionListType.ALL) DEFAULT_TRANSACTION_TYPES else type.apiValue
        // Since v6.7.25 this list wants its dates like accountTransactions. A single day is requested with the day BEFORE it:
        // the list is newest first, so the wanted splits come first and callers that stop at an empty page miss none.
        val days = bothBounds(start, end)
        val singleDay = days?.first?.takeIf { it == days.second }
        val from = singleDay?.minusDays(1) ?: days?.first
        coroutineScope {
            val converted = async { converts(s) }
            val result = s.api.transactions(page.coerceAtLeast(1), PAGE_SIZE, from?.toApi(), days?.second?.toApi(), apiType)
                .toTransactionPage(converted.await())
            if (singleDay != null) result.onlyDay(singleDay, PAGE_SIZE) else result
        }
    }

    /**
     * [query] is passed unchanged (Firefly III search syntax; results are not type-filtered). The server answers an
     * unparsable query with HTTP 500, which is reported as [FireflyException.Validation] on the field "query".
     * Same paging caveat as [transactions].
     */
    override suspend fun searchTransactions(query: String, page: Int): Page<TransactionGroup> = call { s ->
        val response = try {
            s.api.searchTransactions(query, page.coerceAtLeast(1), PAGE_SIZE)
        } catch (e: HttpException) {
            // Firefly III answers an unparsable query (e.g. a stray operator or quote) with HTTP 500.
            if (e.code() == 500) {
                throw FireflyException.Validation(SEARCH_QUERY_ERROR, mapOf("query" to listOf(SEARCH_QUERY_ERROR)))
            }
            throw e
        }
        response.toTransactionPage()
    }

    override suspend fun transaction(id: String): TransactionGroup = call { s ->
        s.api.transaction(id).data.toTransactionGroup()
            ?: throw FireflyException.Server(0, "Transaction $id has no readable split")
    }

    /** The last create of [createTransaction] without a caller that keeps it whose outcome is unknown. */
    private class PendingCreate(val credentials: Credentials, val draft: TransactionDraft, val attempt: CreateAttempt)

    @Volatile
    private var pendingCreate: PendingCreate? = null

    /**
     * The same draft right after an unknown outcome is that attempt again, see the other [createTransaction]. Only the last
     * one is remembered, and only as long as the process lives. A changed draft is a new create.
     */
    override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup {
        val credentials = settings.credentials()
        val pending = pendingCreate?.takeIf { it.draft == draft && it.credentials == credentials }
        var sent = pending?.attempt
        try {
            return createTransaction(draft, sent) { sent = it }.also { pendingCreate = null }
        } catch (e: FireflyException) {
            val attempt = sent
            when {
                e.writeOutcomeUnknown && credentials != null && attempt != null ->
                    pendingCreate = PendingCreate(credentials, draft, attempt)
                pending != null && e is FireflyException.Validation -> pendingCreate = null
            }
            throw e
        }
    }

    /**
     * A first attempt sends error_if_duplicate_hash=false (two real identical purchases are allowed). When it fails
     * in a way that may have stored it anyway ([writeOutcomeUnknown]: timeout while rules run, connection reset,
     * proxy 502/504, 5xx), [earlier] resends its exact body (same names, ids and date string, so the same hash) with
     * error_if_duplicate_hash=true. The server's 422 "Duplicate of transaction #N." then means the first attempt was
     * stored: group N is returned as the result, unless N is another transaction (two equal tickets of one day), see
     * [isAnother] and [storedSince]. The hash does not change when a rule or the user edits the stored transaction.
     */
    override suspend fun createTransaction(
        draft: TransactionDraft,
        earlier: CreateAttempt?,
        onSend: (CreateAttempt) -> Unit,
    ): TransactionGroup {
        val session = call { it }
        val server = session.credentials.baseUrl
        val repeated = earlier?.takeIf { it.server == server }?.body()
        val body = repeated ?: WriteRequests.createTransaction(draft)
        val attempt = earlier?.takeIf { repeated != null } ?: newAttempt(session, body).also(onSend)
        try {
            return call { s ->
                val response = s.api.createTransaction(body.copy(errorIfDuplicateHash = repeated != null))
                notifyChanged()
                s.confirmed[response.data.id] = attempt.sentAt
                response.data.toTransactionGroup() ?: throw FireflyException.Server(0, "Stored transaction has no split")
            }
        } catch (e: FireflyException) {
            val duplicateOf = if (repeated != null && e is FireflyException.Validation) duplicateGroupId(e) else null
            if (duplicateOf == null) {
                // The lists show the transaction if it was stored after all.
                if (e.writeOutcomeUnknown) withContext(ioDispatcher) { notifyChanged() }
                throw e
            }
            // The first attempt was stored as group N. A failing read leaves everything open, so another Save still
            // cannot create a duplicate.
            val stored = call { s ->
                val twin = try {
                    s.api.transaction(duplicateOf).data
                } catch (e: HttpException) {
                    // Deleted: the hash lookup finds those too.
                    if (e.code() == 404) null else throw e
                }
                // The server compares split by split, so the twin may have more or fewer of them.
                val lost = twin?.takeUnless { isAnother(s, it, attempt) || it.attributes.transactions.size != body.transactions.size }
                    ?: storedSince(s, duplicateOf, body, attempt)
                lost?.let {
                    s.confirmed[it.id] = attempt.sentAt
                    notifyChanged()
                    it.toTransactionGroup() ?: throw FireflyException.Server(0, "Transaction ${it.id} has no readable split")
                }
            }
            // Only another equal one is stored (or was), so the first attempt was not: this is a payment of its own.
            return stored ?: createTransaction(draft, earlier = null, onSend)
        }
    }

    /** [body] about to be sent for the first time. */
    private fun newAttempt(s: Session, body: TransactionWriteRequest): CreateAttempt {
        val now = ServerClock.now()
        val recent = now.minus(RECENTLY_CONFIRMED).toEpochMilli()
        return CreateAttempt(
            server = s.credentials.baseUrl,
            sentAt = now.toEpochMilli(),
            request = FireflyJson.encodeToString(body),
            others = s.confirmed.filterValues { it >= recent }.keys.toSet(),
        )
    }

    /** The request of an attempt; null when it cannot be read (e.g. kept by another version of the app). */
    private fun CreateAttempt.body(): TransactionWriteRequest? = try {
        FireflyJson.decodeFromString<TransactionWriteRequest>(request)
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * [found] is not the transaction of [attempt], whose answer never came: it was in Firefly III before (unknown counts as
     * not; the margin covers what the clocks may differ), or it was confirmed as the transaction of another attempt, like a
     * ticket that was copied right after it was stored.
     */
    private fun isAnother(s: Session, found: Resource<TransactionGroupAttributes>, attempt: CreateAttempt): Boolean {
        val confirmed = s.confirmed[found.id]
        val before = Instant.ofEpochMilli(attempt.sentAt).minus(CLOCK_MARGIN)
        return found.id in attempt.others || (confirmed != null && confirmed != attempt.sentAt) ||
            parseOffsetDateTime(found.attributes.createdAt)?.toInstant()?.isBefore(before) == true
    }

    /**
     * The transaction stored from [body] by [attempt]: the server names the oldest duplicate ([twinId]), also when the
     * lost attempt was stored as well, and also when that oldest one is deleted. The description is not compared, a rule
     * may have changed it.
     */
    private suspend fun storedSince(
        s: Session,
        twinId: String,
        body: TransactionWriteRequest,
        attempt: CreateAttempt,
    ): Resource<TransactionGroupAttributes>? {
        val day = parseLocalDate(body.transactions.first().date) ?: return null
        fun isStored(found: Resource<TransactionGroupAttributes>): Boolean {
            val splits = found.toTransactionGroup()?.splits ?: return false
            return found.id != twinId && !isAnother(s, found, attempt) && splits.size == body.transactions.size &&
                splits.zip(body.transactions).all { (stored, sent) ->
                    isSentDate(stored.date, sent.date) && sent.amount?.let { stored.amount.compareTo(BigDecimal(it)) } == 0 &&
                        (sent.sourceId.isNullOrBlank() || stored.sourceId == sent.sourceId) &&
                        (sent.destinationId.isNullOrBlank() || stored.destinationId == sent.destinationId)
                }
        }
        for (page in 1..MAX_TWIN_PAGES) {
            // In the server's time zone it may be the day before or after.
            val response = s.api.transactions(
                page, PAGE_SIZE, day.minusDays(1).toApi(), day.plusDays(1).toApi(), DEFAULT_TRANSACTION_TYPES,
            )
            response.data.firstOrNull(::isStored)?.let { return it }
            if (!response.toTransactionPage().hasMore) return null
        }
        return null
    }

    /** Whether the server made [stored] of the [sent] date: the same moment, or the day alone (a request without a time). */
    private fun isSentDate(stored: OffsetDateTime, sent: String?): Boolean {
        val moment = sent?.takeIf { 'T' in it }?.let(::parseOffsetDateTime)
        return if (moment != null) stored.isEqual(moment) else stored.toLocalDate() == parseLocalDate(sent)
    }

    /** Group id of a 422 "Duplicate of transaction #N." (untranslated server text), or null. */
    private fun duplicateGroupId(e: FireflyException.Validation): String? =
        (sequenceOf(e.message.orEmpty()) + e.fieldErrors.values.asSequence().flatten())
            .firstNotNullOfOrNull { DUPLICATE_PATTERN.find(it)?.groupValues?.get(1) }

    /**
     * On PUT the server silently skips a NEW split (no journal id) that fails its account checks and still answers
     * 200, so the stored split count is compared with the draft: fewer splits are reported as
     * [FireflyException.Validation] on "transactions" (the rest of the update is stored; saving again is safe).
     */
    override suspend fun updateTransaction(id: String, draft: TransactionDraft): TransactionGroup {
        val body = WriteRequests.updateTransaction(draft)
        return writing { s ->
            val response = s.api.updateTransaction(id, body)
            notifyChanged()
            val group = response.data.toTransactionGroup()
                ?: throw FireflyException.Server(0, "Updated transaction has no split")
            requireEverySplit(group, draft.splits.size)
            group
        }
    }

    override suspend fun deleteTransaction(id: String) {
        writing { s ->
            s.deleteTransaction(id)
            notifyChanged()
        }
    }

    /**
     * One GET + PUT per group. The GET matters: the server deletes every split missing from the body, so the body is
     * always built from the stored group, never from a (possibly partial) copy of a paged list.
     */
    override suspend fun updateTransactions(
        ids: List<String>,
        change: BulkChange,
        options: BulkOptions,
    ): BulkResult {
        val newNames = NewNames()
        return runBulk(ids, options, onMayHaveChanged = ::notifyChanged) { id ->
            val group = transaction(id)
            when (val plan = planBulkChange(group, change)) {
                BulkPlan.Unchanged -> BulkItemResult(id, BulkStatus.UNCHANGED)
                is BulkPlan.Skipped -> BulkItemResult(id, BulkStatus.SKIPPED, reason = plan.reason)
                is BulkPlan.Change -> {
                    val body = WriteRequests.patchTransaction(group, plan.patches)
                    newNames.write(change.namesIn(plan)) {
                        call { s ->
                            val stored = s.api.updateTransaction(id, body).data.toTransactionGroup()
                                ?: throw FireflyException.Server(0, "Updated transaction has no split")
                            requireEverySplit(stored, group.splits.size)
                        }
                    }
                    BulkItemResult(id, BulkStatus.DONE)
                }
            }
        }
    }

    /** The category or the tags this change writes with [plan]; the server creates those it does not know. */
    private fun BulkChange.namesIn(plan: BulkPlan.Change): Set<String> {
        val names = when (this) {
            is BulkChange.SetCategory -> listOfNotNull(categoryName)
            is BulkChange.AddTags -> tags
            is BulkChange.SetBudget, is BulkChange.RemoveTags, is BulkChange.SetReconciled -> emptyList()
        }
        return names.map { it.trim() }.filterTo(HashSet()) { name ->
            name.isNotEmpty() && plan.patches.any { it.categoryName == name || name in it.tags.orEmpty() }
        }
    }

    /**
     * The names one bulk edit may bring to the server. Several requests at once would each create the category or tag they
     * do not find, and the transactions would end up spread among them. So only one request with a name goes at a time
     * until one of them has been stored; from then on the name exists and the others go in parallel.
     */
    private class NewNames {
        private val lock = Mutex()
        private val stored: MutableSet<String> = ConcurrentHashMap.newKeySet()

        suspend fun write(names: Set<String>, request: suspend () -> Unit) {
            if (!stored.containsAll(names)) {
                val first = lock.withLock {
                    // The one before may have brought them meanwhile.
                    val missing = !stored.containsAll(names)
                    if (missing) {
                        request()
                        stored += names
                    }
                    missing
                }
                if (first) return
            }
            request()
        }
    }

    override suspend fun deleteTransactions(ids: List<String>, options: BulkOptions): BulkResult =
        runBulk(ids, options, onMayHaveChanged = ::notifyChanged) { id ->
            try {
                call { s -> s.deleteTransaction(id) }
                BulkItemResult(id, BulkStatus.DONE)
            } catch (_: FireflyException.NotFound) {
                BulkItemResult(id, BulkStatus.SKIPPED, reason = BulkSkipReason.ALREADY_DELETED)
            }
        }

    private suspend fun Session.deleteTransaction(id: String) {
        val response = api.deleteTransaction(id)
        if (!response.isSuccessful) {
            throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        }
    }

    /** Reports splits the server dropped without an error (it answers 200 anyway). */
    private fun requireEverySplit(stored: TransactionGroup, expected: Int) {
        if (stored.splits.size >= expected) return
        val message = AppTexts.string(R.string.data_tx_splits_not_saved, stored.splits.size, expected)
        throw FireflyException.Validation(message, mapOf("transactions" to listOf(message)))
    }

    // ---- Dashboard ----

    override suspend fun summary(start: LocalDate, end: LocalDate): Summary = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val converted = async {
                if (!converts(s)) return@async null
                val income = async { s.api.insightIncomeTotal(from.toApi(), to.toApi()).insightRows() }
                s.api.insightExpenseTotal(from.toApi(), to.toApi()).insightRows().let { expenses -> income.await() to expenses }
            }
            val element = s.api.summaryBasic(from.toApi(), to.toApi())
            val summary = summaryOf(element, CurrencyResolver(primaryOrNull(s)))
            converted.await()?.let { (income, expenses) -> summary.withInsightTotals(income, expenses) } ?: summary
        }
    }

    override suspend fun accountBalanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>?,
    ): List<ChartSeries> = call { s ->
        val (from, to) = ordered(start, end)
        val ids: List<String>
        var namesById: Map<String, String> = emptyMap()
        if (accountIds == null) {
            val assets = loadAccounts(s, AccountListType.ASSET).filter { it.active }
            ids = assets.map { it.id }
            namesById = assets.associate { it.id to it.name }
        } else {
            ids = accountIds.filter { it.isNotBlank() }.distinct()
        }
        // Never call the chart without accounts[]: it would fall back to the user's frontpage preference.
        if (ids.isEmpty()) return@call emptyList()
        val datasets = decodeElements(
            s.api.chartAccountOverview(from.toApi(), to.toApi(), period.apiValue, ids),
            ChartDataSetDto.serializer(),
        )
        if (namesById.isEmpty() && ids.size > 1 && datasets.size != ids.size) {
            // Some ids were skipped by the server, so the order no longer matches: match datasets by name.
            namesById = accountNames(s, ids)
        }
        val series = balanceSeries(datasets, ids, namesById)
        // The server samples at start + n * period and includes `to` only when a step lands on it: add the balance
        // at `to` (a one-day request, start == end is allowed) so the last point is always the balance at the end.
        if (series.none { it.points.isNotEmpty() && it.points.last().date.isBefore(to) }) return@call series
        val endDatasets = decodeElements(
            s.api.chartAccountOverview(to.toApi(), to.toApi(), ChartPeriod.DAY.apiValue, ids),
            ChartDataSetDto.serializer(),
        )
        withEndPoints(series, balanceSeries(endDatasets, ids, namesById), to)
    }

    private suspend fun accountNames(s: Session, ids: List<String>): Map<String, String> = coroutineScope {
        val semaphore = Semaphore(CONCURRENCY)
        ids.map { id ->
            async {
                semaphore.withPermit {
                    try {
                        id to s.api.account(id).data.attributes.name.orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull().toMap()
    }

    override suspend fun incomeExpenseHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
    ): List<ChartSeries> = call { s ->
        // Pure income vs expense (no transfers): insight totals per calendar bucket. chart/balance/balance is not
        // used: it counts transfers and reconciliations, and its 3M/6M buckets are broken in 6.7.15.
        val buckets = ChartBuckets.plan(start, end, period)
        val semaphore = Semaphore(CONCURRENCY)
        val totals = coroutineScope {
            buckets.map { bucket ->
                val from = bucket.start.toApi()
                val to = bucket.end.toApi()
                val income = async {
                    semaphore.withPermit { decodeElements(s.api.insightIncomeTotal(from, to), InsightEntryDto.serializer()) }
                }
                val expense = async {
                    semaphore.withPermit { decodeElements(s.api.insightExpenseTotal(from, to), InsightEntryDto.serializer()) }
                }
                income to expense
            }.map { (income, expense) -> income.await() to expense.await() }
        }
        val primary = primaryOrNull(s)
        incomeExpenseSeries(buckets, totals, CurrencyResolver(primary), primary)
    }

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val rows = async { s.expensesByCategory(from, to) }
            val none = async { s.expensesWithoutCategory(from, to) }
            val primary = async { primaryOrNull(s) }
            namedAmounts(rows.await(), none.await(), NO_CATEGORY_NAME, CurrencyResolver(primary.await()))
        }
    }

    /** The rows by category add up to the totals: without the foreign amounts. */
    private suspend fun Session.expensesByCategory(from: LocalDate, to: LocalDate): List<InsightEntryDto> =
        api.withoutForeignAmounts(api.insightExpenseCategory(from.toApi(), to.toApi()).insightRows(), InsightBreakdown.CATEGORY, from, to)

    private suspend fun Session.expensesWithoutCategory(from: LocalDate, to: LocalDate): List<InsightEntryDto> =
        api.withoutForeignAmounts(api.insightExpenseNoCategory(from.toApi(), to.toApi()).insightRows(), InsightBreakdown.NO_CATEGORY, from, to)

    override suspend fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount> = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val rows = async {
                // A server that converts does so in no-budget and in every total, but never in insight/expense/budget.
                if (converts(s)) return@async budgetSpentRows(allPages { page -> s.api.budgets(from.toApi(), to.toApi(), page, PAGE_SIZE) })
                // Without budgets[] the server counts only ACTIVE budgets, and no-budget only withdrawals without any
                // budget: spending on inactive budgets would be in neither row. So ask for every budget explicitly.
                val budgetIds = allPages { page -> s.api.budgets(null, null, page, PAGE_SIZE) }.map { it.id }
                s.api.insightExpenseBudget(from.toApi(), to.toApi(), budgetIds.ifEmpty { null }).insightRows()
            }
            val none = async {
                s.api.withoutForeignAmounts(
                    s.api.insightExpenseNoBudget(from.toApi(), to.toApi()).insightRows(), InsightBreakdown.NO_BUDGET, from, to,
                )
            }
            val primary = async { primaryOrNull(s) }
            namedAmounts(rows.await(), none.await(), NO_BUDGET_NAME, CurrencyResolver(primary.await()))
        }
    }

    // ---- Budgets, categories ----

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> = call { s ->
        val (from, to) = ordered(start, end)
        val limitRange = strictRange(from, to)
        val loaded = coroutineScope {
            val budgets = async { allPages { page -> s.api.budgets(from.toApi(), to.toApi(), page, PAGE_SIZE) } }
            val limits = async {
                allPages { page -> s.api.budgetLimits(limitRange.first, limitRange.second, page, PAGE_SIZE) }
            }
            // The limit range may be one day wider than asked (strict start < end): keep only overlapping limits.
            budgetsOf(s, budgets, limits.await(), from, to)
        }
        if (limitSpendingFrom == null) return@call loaded
        withLimitSpending(s, loaded) { (it.start != from || it.end != to) && !it.end.isBefore(limitSpendingFrom) }
    }

    /** The [budgets] asked for [from]..[to], converted when the server converts. */
    private suspend fun budgetsOf(
        s: Session,
        budgets: Deferred<List<Resource<BudgetAttributes>>>,
        limits: List<Resource<BudgetLimitAttributes>>,
        from: LocalDate,
        to: LocalDate,
    ): List<Budget> {
        val converted = converts(s)
        val resources = budgets.await()
        val result = budgetsOf(resources, limits, from, to)
        return if (converted) result.zip(resources) { budget, resource -> budget.withPrimarySpent(resource.attributes, from, to) } else result
    }

    /**
     * [budgets] with everything spent against their [wanted] limits, for other periods than the one asked for. What the
     * server holds against a limit ends with the midnight its last day begins with and is never converted; what was
     * spent from the budget in the period of the limit has it all.
     */
    private suspend fun withLimitSpending(
        s: Session,
        budgets: List<Budget>,
        wanted: (BudgetLimit) -> Boolean,
    ): List<Budget> = coroutineScope {
        val periods = budgets.flatMap { it.limits }.filter(wanted).map { it.start to it.end }.distinct()
        if (periods.size > MAX_LIMIT_PERIODS) {
            // Each makes the server sum all budgets. What it holds against such short limits is far from right: unknown.
            return@coroutineScope budgets.map { b -> b.copy(limits = b.limits.map { if (wanted(it)) it.copy(spent = null) else it }) }
        }
        val semaphore = Semaphore(CONCURRENCY)
        val parts = periods.associateWith { (start, end) ->
            async {
                semaphore.withPermit {
                    val resources = async { allPages { page -> s.api.budgets(start.toApi(), end.toApi(), page, PAGE_SIZE) } }
                    budgetsOf(s, resources, emptyList(), start, end).associateBy { it.id }
                }
            }
        }.mapValues { it.value.await() }
        budgets.map { budget ->
            budget.copy(
                limits = budget.limits.map { limit ->
                    val part = parts[limit.start to limit.end]?.get(budget.id)
                    if (part == null) limit else limit.copy(spent = budget.spentInPart(part, limit.currency))
                },
            )
        }
    }

    override suspend fun budgetTransactions(
        budgetId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val converted = async { converts(s) }
            s.api.budgetTransactions(budgetId, from.toApi(), to.toApi(), page.coerceAtLeast(1), PAGE_SIZE)
                .toTransactionPage(converted.await())
        }
    }

    override suspend fun categories(start: LocalDate, end: LocalDate): List<Category> = call { s ->
        val (from, to) = ordered(start, end)
        val range = strictRange(from, to)
        suspend fun list(): List<Category> = coroutineScope {
            val converted = async { converts(s) }
            allPages { page -> s.api.categories(range.first, range.second, page, PAGE_SIZE) }.map { it.toCategory(converted.await()) }
        }
        if (from != to) return@call list()
        // A single day: the category list needs start < end, so its sums would include the next day. Spent and
        // earned of the day come from the insight endpoints instead (start == end is allowed there).
        coroutineScope {
            val categories = async { list() }
            val expenses = async { s.expensesByCategory(from, to) }
            val income = async { s.api.insightIncomeCategory(from.toApi(), to.toApi()).insightRows() }
            val primary = async { primaryOrNull(s) }
            withInsightSums(categories.await(), expenses.await(), income.await(), CurrencyResolver(primary.await()))
        }
    }

    override suspend fun withoutCategory(start: LocalDate, end: LocalDate): SpentAndEarned = call { s ->
        val (from, to) = ordered(start, end)
        coroutineScope {
            val expenses = async { s.expensesWithoutCategory(from, to) }
            val income = async { s.incomeWithoutCategory(from, to) }
            val primary = primaryOrNull(s)
            // The rows have only a code: the symbol and the decimals of another currency are in the list of currencies.
            val codes = (expenses.await() + income.await()).mapNotNull { it.currencyCode?.trim()?.uppercase() }.toSet()
            val known = if (codes.all { it == primary?.code }) emptyMap() else currenciesByCode(s)
            fun sums(rows: List<InsightEntryDto>): List<Money> = namedAmounts(emptyList(), rows, "", CurrencyResolver(primary)).map { sum ->
                val currency = if (sum.currency.code == primary?.code) sum.currency else known[sum.currency.code] ?: sum.currency
                Money(sum.amount.scaledTo(currency.decimals), currency)
            }
            SpentAndEarned(sums(expenses.await()), sums(income.await()))
        }
    }

    /**
     * A server that converts to the primary currency leaves insight/income/no-category in the original ones, unlike the
     * income of the categories and in total: then it is what the categories do not have of the total.
     */
    private suspend fun Session.incomeWithoutCategory(from: LocalDate, to: LocalDate): List<InsightEntryDto> = coroutineScope {
        val converted = async { converts(this@incomeWithoutCategory) }
        val rows = api.insightIncomeNoCategory(from.toApi(), to.toApi()).insightRows()
        if (rows.isEmpty() || !converted.await()) return@coroutineScope rows
        val total = async { api.insightIncomeTotal(from.toApi(), to.toApi()).insightRows() }
        val named = api.insightIncomeCategory(from.toApi(), to.toApi()).insightRows()
        total.await() + named.map { it.copy(difference = it.difference.toDecimalOrNull()?.negate()?.toPlainString()) }
    }

    private suspend fun currenciesByCode(s: Session): Map<String, Currency> = try {
        allPages { page -> s.api.currencies(page, PAGE_SIZE) }.mapNotNull { it.attributes.toCurrency(it.id) }.associateBy { it.code.uppercase() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyMap()
    }

    override suspend fun categoryTransactions(
        categoryId: String,
        page: Int,
        start: LocalDate,
        end: LocalDate,
    ): Page<TransactionGroup> = call { s ->
        val (from, to) = ordered(start, end)
        s.api.categoryTransactions(categoryId, from.toApi(), to.toApi(), page.coerceAtLeast(1), PAGE_SIZE)
            .toTransactionPage()
    }

    // ---- Piggy banks ----

    override suspend fun piggyBanks(): List<PiggyBank> = call { s ->
        allPages { page -> s.api.piggyBanks(page, PAGE_SIZE) }.map { it.toPiggyBank() }
    }

    /**
     * Read-modify-write: the server takes the NEW ABSOLUTE amount, so it is computed from a fresh read. With
     * [expectedCurrent] and [lost] a retry after a lost answer does not apply [delta] twice (see [FireflyRepository]). A
     * failed read is no lost answer: nothing was sent.
     */
    override suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
        lost: List<BigDecimal>,
        onLost: () -> Unit,
    ): PiggyBank {
        var isSent = false
        return try {
            call { s ->
                val current = s.api.piggyBank(piggyBankId).data.toPiggyBank()
                when (WriteRequests.piggyBankRetryCheck(current, accountId, delta, expectedCurrent, lost)) {
                    WriteRequests.PiggyRetry.ALREADY_APPLIED -> {
                        notifyChanged()
                        return@call current
                    }
                    WriteRequests.PiggyRetry.APPLY -> Unit
                }
                val body = WriteRequests.piggyBankAmount(current, accountId, delta) // validates locally
                if (delta.signum() == 0) return@call current
                isSent = true
                val response = s.api.updatePiggyBank(piggyBankId, body)
                notifyChanged()
                response.data.toPiggyBank()
            }
        } catch (e: FireflyException) {
            if (isSent && e.writeOutcomeUnknown) onLost()
            throw e
        }
    }

    // ---- Subscriptions, tags ----

    override suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription> = call { s ->
        val (from, to) = ordered(start, end)
        // A single day is requested as day..day+1; toSubscription drops dates outside from..to again.
        val range = strictRange(from, to)
        val today = LocalDate.now(clock)
        allPages { page -> s.api.subscriptions(range.first, range.second, page, PAGE_SIZE) }
            .map { it.toSubscription(from, to, today) }
    }

    override suspend fun tags(): List<Tag> = call { s ->
        allPages { page -> s.api.tags(page, PAGE_SIZE) }.map { it.toTag() }
    }

    // ---- Autocomplete ----

    override suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion> =
        call { s ->
            // Comma-joined WITHOUT spaces: the server splits on "," and does not trim (" Loan" gives 422).
            val typesParam = types.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                .joinToString(",").takeIf { it.isNotEmpty() }
            decodeElements(
                s.api.autocompleteAccounts(query.trim(), typesParam, AUTOCOMPLETE_LIMIT),
                AutocompleteAccountDto.serializer(),
            ).mapNotNull { it.toAccountSuggestion() }
        }

    override suspend fun autocompleteCategories(query: String): List<Suggestion> = call { s ->
        // A blank query lists every category (pickers and the AI receipt prompt need the whole list).
        val text = query.trim()
        s.api.autocompleteCategories(text, if (text.isEmpty()) ALL_CATEGORIES_LIMIT else AUTOCOMPLETE_LIMIT)
            .suggestions()
    }

    override suspend fun autocompleteBudgets(query: String): List<Suggestion> = call { s ->
        val text = query.trim()
        s.api.autocompleteBudgets(text, if (text.isEmpty()) ALL_BUDGETS_LIMIT else AUTOCOMPLETE_LIMIT).suggestions()
    }

    override suspend fun autocompleteTags(query: String): List<Suggestion> = call { s ->
        s.api.autocompleteTags(query.trim(), AUTOCOMPLETE_LIMIT).suggestions()
    }

    override suspend fun autocompleteDescriptions(query: String): List<Suggestion> = call { s ->
        decodeElements(s.api.autocompleteTransactions(query.trim(), AUTOCOMPLETE_LIMIT), AutocompleteItemDto.serializer())
            .mapNotNull { it.toDescriptionSuggestion() }
            .distinctBy { it.name }
    }

    // ---- Helpers ----

    private fun JsonElement.insightRows(): List<InsightEntryDto> = decodeElements(this, InsightEntryDto.serializer())

    private fun JsonElement.suggestions(): List<Suggestion> =
        decodeElements(this, AutocompleteItemDto.serializer()).mapNotNull { it.toSuggestion() }

    /**
     * Loads every page of a list endpoint by `meta.pagination` (never `links.next`) and drops duplicate ids
     * (items can shift between pages while paging).
     */
    private suspend fun <T> allPages(fetch: suspend (page: Int) -> ListResponse<T>): List<Resource<T>> {
        val items = ArrayList<Resource<T>>()
        var page = 1
        while (true) {
            val response = fetch(page)
            items += response.data
            val totalPages = response.meta.pagination.totalPages
            if (response.data.isEmpty() || page >= totalPages || page >= MAX_PAGES) break
            page++
        }
        return items.distinctBy { it.id }
    }

    private fun ordered(start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> =
        if (end.isBefore(start)) end to start else start to end

    /** DateRangeRequest wants both dates or none: a missing one is open-ended (the API's date window). */
    private fun bothBounds(start: LocalDate?, end: LocalDate?): Pair<LocalDate, LocalDate>? =
        if (start == null && end == null) null else ordered(start ?: MIN_API_DATE, end ?: MAX_API_DATE)

    /**
     * Dates for endpoints validated by DateRangeRequest, where start must be STRICTLY before end (same day -> 422):
     * when end is not after start, end = start + 1 day. Both bounds are inclusive whole days, so every caller must
     * drop the data of that extra day again (see accountTransactions, budgets, categories, subscriptions).
     */
    private fun strictRange(start: LocalDate, end: LocalDate): Pair<String, String> {
        val fixedEnd = if (end.isAfter(start)) end else start.plusDays(1)
        return start.toApi() to fixedEnd.toApi()
    }

    internal companion object {
        /** Safety stop for paging loops (10 000 items at 50 per page). */
        private const val MAX_PAGES = 200

        /** Parallel requests for charts built from several calls. */
        private const val CONCURRENCY = 4

        /** Limit of the unfiltered budget list (every active budget; the server accepts up to 131337). */
        private const val ALL_BUDGETS_LIMIT = 1000

        /** Limit of the unfiltered category list (every category; the AI receipt prompt trims it itself). */
        private const val ALL_CATEGORIES_LIMIT = 1000

        /** How far the clocks of this device and the server may still differ (ServerClock knows whole seconds). */
        private val CLOCK_MARGIN: Duration = Duration.ofMinutes(1)

        /** Longer than [CLOCK_MARGIN] and the slowest answer together. */
        private val RECENTLY_CONFIRMED: Duration = Duration.ofMinutes(5)

        /** Pages of one day's transactions searched for a lost one. */
        private const val MAX_TWIN_PAGES = 10

        /** 422 of error_if_duplicate_hash: "Duplicate of transaction #N." (sprintf, not translated). */
        private val DUPLICATE_PATTERN = Regex("""Duplicate of transaction #(\d+)""")

        /** Date window of DateRangeRequest (after:1970-01-02, before:2038-01-17), used for open-ended ranges. */
        private val MIN_API_DATE: LocalDate = LocalDate.of(1970, 1, 3)
        private val MAX_API_DATE: LocalDate = LocalDate.of(2038, 1, 16)

        /** Display name of the "no category" row (its id is null, the name is only a label in the UI language). */
        val NO_CATEGORY_NAME: String get() = AppTexts.string(R.string.data_no_category)

        /** Display name of the "no budget" row (its id is null, the name is only a label in the UI language). */
        val NO_BUDGET_NAME: String get() = AppTexts.string(R.string.data_no_budget)

        val SEARCH_QUERY_ERROR: String get() = AppTexts.string(R.string.data_search_query_error)
    }
}
