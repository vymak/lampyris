package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.api.FireflyApi.Companion.PAGE_SIZE
import cz.vymak.lampyris.data.api.ManagementApi
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitStoreRequest
import cz.vymak.lampyris.data.api.dto.BudgetLimitUpdateRequest
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.ObjectGroupUpdateRequest
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.api.dto.RuleActiveRequest
import cz.vymak.lampyris.data.api.dto.RuleOrderRequest
import cz.vymak.lampyris.data.api.dto.TagDetailAttributes
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.ObjectGroupMembers
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import kotlinx.serialization.json.JsonObject
import retrofit2.HttpException
import retrofit2.Response
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * [ManagementRepository] over the Firefly III REST API v1 (verified against v6.7.15; server rules in
 * docs/API_MANAGEMENT_NOTES.md, request bodies in [ManagementWriteRequests]).
 *
 * Structured like [RemoteFireflyRepository]: the Retrofit service is created per [Credentials] (read from
 * [SettingsRepository] on every call) and rebuilt when they change; every call runs on the IO dispatcher inside
 * [ApiErrors.call], so only [FireflyException] escapes. Every successful write emits on [changes] (also when a
 * multi-step write fails after its first request already changed the server).
 *
 * Several writes READ the stored object first, because the API needs values the draft does not carry or would lose
 * data otherwise: account (only real changes, never `type`), tag (location and name-vs-id addressing), subscription
 * (end dates that cannot be cleared, frequency the API cannot write), piggy bank (the full account list with the
 * CURRENT saved amounts), recurrence (stored transaction id, single repetition/transaction, unchanged type).
 *
 * Applying rules uses a separate client with a long read timeout: the server runs the actions synchronously.
 */
class RemoteManagementRepository internal constructor(
    private val settings: SettingsRepository,
    private val apiFactory: (Credentials) -> ManagementApi,
    private val slowApiFactory: (Credentials) -> ManagementApi = apiFactory,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val netWorthFlags: NetWorthFlags = NetWorthFlags(),
) : ManagementRepository {

    constructor(settings: SettingsRepository, enableHttpLogging: Boolean, netWorthFlags: NetWorthFlags = NetWorthFlags()) : this(
        settings = settings,
        apiFactory = { credentials -> createApi(credentials, enableHttpLogging, slow = false) },
        slowApiFactory = { credentials -> createApi(credentials, enableHttpLogging, slow = true) },
        netWorthFlags = netWorthFlags,
    )

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    /** The services of one server + token. [tagPaths] caches verified path segments of tag ids ([verifiedTag]). */
    private inner class Session(val credentials: Credentials) {
        val api: ManagementApi = apiFactory(credentials)
        val slowApi: ManagementApi by lazy { slowApiFactory(credentials) }
        val tagPaths = ConcurrentHashMap<String, String>()
    }

    private val sessionLock = Mutex()

    @Volatile
    private var session: Session? = null

    private suspend fun session(): Session {
        val credentials = settings.credentials() ?: throw FireflyException.NotConfigured()
        session?.let { if (it.credentials == credentials) return it }
        return sessionLock.withLock {
            session?.takeIf { it.credentials == credentials } ?: Session(credentials).also { session = it }
        }
    }

    private suspend fun <T> call(block: suspend (Session) -> T): T = withContext(ioDispatcher) {
        ApiErrors.call { block(session()) }
    }

    private fun notifyChanged() {
        mutableChanges.tryEmit(Unit)
    }

    /**
     * [call] for a write. Without an answer it may have been stored, and what is gone is still in the lists: they have
     * to load again as after a success.
     */
    private suspend fun <T> writing(block: suspend (Session) -> T): T = try {
        call(block)
    } catch (e: FireflyException) {
        if (e.writeOutcomeUnknown || e is FireflyException.NotFound) notifyChanged()
        throw e
    }

    private fun today(): LocalDate = LocalDate.now(clock)

    // ---- Accounts ----

    /** The net worth flag is asked for again: what the editor shows is what a change is measured against. */
    override suspend fun accountDraft(id: String): AccountDraft = call { s ->
        val draft = s.api.accountDetail(id).data.toAccountDraft()
        val own = draft.type == AccountType.ASSET || draft.type == AccountType.LIABILITY
        if (!own || draft.includeInNetWorth) return@call draft
        val counts = id in netWorthFlags.countedAmong(s.credentials, setOf(id), fresh = true) { s.api.exportAccounts() }
        if (counts) draft.copy(includeInNetWorth = true, storedInNetWorth = true) else draft
    }

    override suspend fun createAccount(draft: AccountDraft): Account {
        val body = ManagementWriteRequests.createAccount(draft)
        return writing { s ->
            val response = s.api.createAccount(body)
            notifyChanged()
            response.data.toAccount()
        }
    }

    /** Accounts whose opening balance may still be booked in the currency they had before, see [updateAccount]. */
    private val openingBalancesLeft: MutableSet<Pair<Credentials, String>> = ConcurrentHashMap.newKeySet()

    /**
     * Reads the account first and sends only real changes (see [ManagementWriteRequests.updateAccount]). After a change of
     * the currency the opening balance follows in a second request ([ManagementWriteRequests.openingBalanceAgain]), and so
     * does a new one: it may be booked in a currency the account had before. When the second request fails, the next save
     * of the account sends it (as long as the app runs).
     */
    override suspend fun updateAccount(id: String, draft: AccountDraft): Account = writing { s ->
        val current = s.api.accountDetail(id).data.attributes
        val body = ManagementWriteRequests.updateAccount(draft, current)
        val hasFlag = "include_net_worth" in body
        val account = s.credentials to id
        val newOpening = "opening_balance" in body && current.openingBalanceAmount() == null
        if ("currency_code" in body || newOpening) openingBalancesLeft += account
        var response = try {
            s.api.updateAccount(id, body)
        } catch (e: Exception) {
            // Without an answer it may have been stored.
            if (hasFlag) withContext(NonCancellable) { netWorthFlags.written(s.credentials, id, stored = false) }
            throw e
        }
        if (hasFlag) netWorthFlags.written(s.credentials, id, stored = true)
        notifyChanged()
        if (account in openingBalancesLeft) {
            val opening = ManagementWriteRequests.openingBalanceAgain(draft, current)
            if (opening != null) {
                response = withContext(NonCancellable) { s.api.updateAccount(id, opening) }
                notifyChanged()
            }
            openingBalancesLeft -= account
        }
        netWorthFlags.correct(s.credentials, listOf(response.data.toAccount())) { s.api.exportAccounts() }.single()
    }

    override suspend fun deleteAccount(id: String) = writing { s ->
        s.api.deleteAccount(id).requireSuccess()
        notifyChanged()
    }

    override suspend fun currencies(): List<Currency> = call { s ->
        currenciesOf(allPages { page -> s.api.currencies(page, PAGE_SIZE) })
    }

    // ---- Categories ----

    override suspend fun createCategory(draft: CategoryDraft): Category {
        val body = ManagementWriteRequests.createCategory(draft)
        return writing { s ->
            val response = s.api.createCategory(body)
            notifyChanged()
            response.data.toCategory()
        }
    }

    override suspend fun updateCategory(id: String, draft: CategoryDraft): Category {
        val body = ManagementWriteRequests.updateCategory(draft)
        return writing { s ->
            val response = s.api.updateCategory(id, body)
            notifyChanged()
            response.data.toCategory()
        }
    }

    override suspend fun deleteCategory(id: String) = writing { s ->
        s.api.deleteCategory(id).requireSuccess()
        notifyChanged()
    }

    // ---- Tags ----

    override suspend fun createTag(draft: TagDraft): Tag {
        val body = ManagementWriteRequests.createTag(draft)
        return writing { s ->
            val response = s.api.createTag(body)
            s.tagPaths.clear() // the new name may shadow the id of another tag
            notifyChanged()
            response.data.toTag()
        }
    }

    /** Reads the tag first (verified by id) and sends its location back unchanged. */
    override suspend fun updateTag(id: String, draft: TagDraft): Tag = writing { s ->
        val (path, current) = verifiedTag(s, id)
        val body = ManagementWriteRequests.updateTag(draft, current)
        val response = s.api.updateTag(path, body)
        s.tagPaths.clear() // a rename may change which path resolves to which tag
        notifyChanged()
        response.data.toTag()
    }

    override suspend fun deleteTag(id: String) = writing { s ->
        val (path, _) = verifiedTag(s, id)
        s.api.deleteTag(path).requireSuccess()
        s.tagPaths.clear()
        notifyChanged()
    }

    override suspend fun tagTransactions(
        tagId: String,
        page: Int,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = call { s ->
        val path = s.tagPaths[tagId.trim()] ?: verifiedTag(s, tagId).first
        // Unlike DateRangeRequest endpoints, this one takes a single day (start == end) as it is.
        val range = if (start != null && end != null) ordered(start, end) else null
        s.api.tagTransactions(path, page.coerceAtLeast(1), PAGE_SIZE, range?.first?.toApi(), range?.second?.toApi())
            .toTransactionPage()
    }

    /**
     * The server resolves tags/{x} by NAME first and only then by id, so a tag named like another tag's id ("12")
     * shadows it. This finds a path segment that really resolves to [id] (the id itself, else the id with leading
     * zeros, which no name lookup matches unless such a name exists too) by checking `data.id` of GET tags/{x}, and
     * returns it with the stored tag. Writes always check again; only [tagTransactions] reuses a cached path.
     */
    private suspend fun verifiedTag(s: Session, id: String): Pair<String, TagDetailAttributes> {
        val wanted = id.trim()
        for (path in listOf(wanted, "0$wanted", "00$wanted")) {
            val resource = s.api.tag(path).data
            if (resource.id.trim() == wanted) {
                s.tagPaths[wanted] = path
                return path to resource.attributes
            }
        }
        throw FireflyException.Validation(TAG_NOT_ADDRESSABLE, mapOf("tag" to listOf(TAG_NOT_ADDRESSABLE)))
    }

    // ---- Object groups ----

    override suspend fun objectGroups(): List<ObjectGroup> = call { s ->
        allPages { page -> s.api.objectGroups(page, PAGE_SIZE) }
            .map { it.toObjectGroup() }
            .sortedWith(compareBy({ it.order }, { it.title.lowercase() }))
    }

    override suspend fun objectGroupMembers(id: String): ObjectGroupMembers = call { s -> loadMembers(s, id) }

    /**
     * There is no endpoint for a group's accounts or categories: all accounts and categories are loaded and filtered
     * by object_group_id here. `filter[object_group_id]` on /accounts is accepted by v6.7.15 but returns no account
     * even for the right group (checked live), so it cannot be used. Every account page makes the server compute
     * balances and users who import statements have thousands of expense accounts, so the account pages after the
     * first are loaded in parallel. Piggy banks and subscriptions have their own endpoints.
     */
    private suspend fun loadMembers(s: Session, id: String): ObjectGroupMembers = coroutineScope {
        val today = today()
        val accounts = async {
            allPagesParallel { page -> s.api.accounts(AccountListType.ALL.apiValue, page, PAGE_SIZE) }
                .filter { it.attributes.objectGroupId?.trim() == id }
                .map { it.toAccount() }
        }
        val categories = async {
            allPages { page -> s.api.categories(page, PAGE_SIZE) }
                .filter { it.attributes.objectGroupId?.trim() == id }
                .map { it.toCategory() }
        }
        val piggyBanks = async { allPages { page -> s.api.objectGroupPiggyBanks(id, page, PAGE_SIZE) }.map { it.toPiggyBank() } }
        val subscriptions = async {
            allPages { page -> s.api.objectGroupSubscriptions(id, page, PAGE_SIZE) }.map { it.toSubscription(today, today, today) }
        }
        ObjectGroupMembers(
            accounts = accounts.await(),
            categories = categories.await(),
            piggyBanks = piggyBanks.await(),
            subscriptions = subscriptions.await(),
        )
    }

    /** Re-reads the group after the PUT (the PUT response may hold the order from before the server renumbered). */
    override suspend fun updateObjectGroup(id: String, title: String, order: Int?): ObjectGroup {
        val name = title.trim()
        if (name.isEmpty()) {
            throw ManagementWriteRequests.validation("title", AppTexts.string(R.string.data_group_title_required))
        }
        if (name.length > MAX_GROUP_TITLE_LENGTH) {
            throw ManagementWriteRequests.validation(
                "title",
                AppTexts.string(R.string.data_group_title_too_long, MAX_GROUP_TITLE_LENGTH),
            )
        }
        if (order != null && order < 1) {
            throw ManagementWriteRequests.validation("order", AppTexts.string(R.string.data_group_order_min))
        }
        return writing { s ->
            val response = s.api.updateObjectGroup(id, ObjectGroupUpdateRequest(title = name, order = order))
            notifyChanged()
            runCatchingRead { s.api.objectGroup(id).data.toObjectGroup() } ?: response.data.toObjectGroup()
        }
    }

    /**
     * Detaches every member first (accounts, categories and subscriptions with `object_group_id: 0`, piggy banks with
     * an empty title), then deletes the group: the server itself detaches only piggy banks and would leave orphan
     * links that break later account and category reads. Nothing but the group membership changes.
     */
    override suspend fun deleteObjectGroup(id: String) = writing { s ->
        val members = loadMembers(s, id)
        var wrote = false
        try {
            val detach = ManagementWriteRequests.detachFromGroupById()
            members.accounts.forEach { s.api.updateAccount(it.id, detach); wrote = true }
            members.categories.forEach { s.api.updateCategory(it.id, detach); wrote = true }
            members.subscriptions.forEach { s.api.updateSubscription(it.id, detach); wrote = true }
            val detachPiggy = ManagementWriteRequests.detachPiggyBankFromGroup()
            members.piggyBanks.forEach { s.api.updatePiggyBank(it.id, detachPiggy); wrote = true }
            s.api.deleteObjectGroup(id).requireSuccess()
            wrote = true
        } finally {
            if (wrote) notifyChanged()
        }
    }

    // ---- Budgets ----

    override suspend fun budget(id: String): Budget = call { s -> s.api.budget(id).data.toBudget() }

    override suspend fun budgetDraft(id: String): BudgetDraft = call { s -> s.api.budget(id).data.toBudgetDraft() }

    override suspend fun createBudget(draft: BudgetDraft): Budget {
        val body = ManagementWriteRequests.createBudget(draft)
        return writing { s ->
            val response = s.api.createBudget(body)
            notifyChanged()
            response.data.toBudget()
        }
    }

    override suspend fun updateBudget(id: String, draft: BudgetDraft): Budget {
        val body = ManagementWriteRequests.updateBudget(draft)
        return writing { s ->
            val response = s.api.updateBudget(id, body)
            notifyChanged()
            response.data.toBudget()
        }
    }

    override suspend fun deleteBudget(id: String) = writing { s ->
        s.api.deleteBudget(id).requireSuccess()
        notifyChanged()
    }

    /**
     * Upsert of the limit with EXACTLY [start]..[end] (the list endpoint also returns limits that only overlap):
     * found + amount > 0 -> PUT, found + null/zero -> DELETE, not found + amount > 0 -> POST. With [currencyCode]
     * only a limit in that currency matches; without it a single date match is taken (several: the one in the
     * primary currency). [start] must be strictly before [end] (the API cannot store one-day limits).
     */
    override suspend fun setBudgetLimit(
        budgetId: String,
        start: LocalDate,
        end: LocalDate,
        amount: BigDecimal?,
        currencyCode: String?,
    ): BudgetLimit? {
        val newAmount = ManagementWriteRequests.budgetLimitAmount(start, end, amount)
        val code = currencyCode?.trim()?.takeIf { it.isNotEmpty() }
        return writing { s ->
            val sameDates = allPages { page -> s.api.budgetLimits(budgetId, start.toApi(), end.toApi(), page, PAGE_SIZE) }
                .filter { parseLocalDate(it.attributes.start) == start && parseLocalDate(it.attributes.end) == end }
            val existing = pickLimit(s, sameDates, code)
            when {
                newAmount == null -> {
                    if (existing != null) {
                        s.api.deleteBudgetLimit(budgetId, existing.id).requireSuccess()
                        notifyChanged()
                    }
                    null
                }
                existing != null -> {
                    val response = s.api.updateBudgetLimit(budgetId, existing.id, BudgetLimitUpdateRequest(newAmount))
                    notifyChanged()
                    response.data.toBudgetLimit() ?: throw FireflyException.Server(0, "Updated budget limit is unreadable")
                }
                else -> {
                    val request = BudgetLimitStoreRequest(start.toApi(), end.toApi(), newAmount, code)
                    val response = s.api.createBudgetLimit(budgetId, request)
                    notifyChanged()
                    response.data.toBudgetLimit() ?: throw FireflyException.Server(0, "Stored budget limit is unreadable")
                }
            }
        }
    }

    private suspend fun pickLimit(
        s: Session,
        candidates: List<Resource<BudgetLimitAttributes>>,
        code: String?,
    ): Resource<BudgetLimitAttributes>? {
        if (code != null) return candidates.firstOrNull { it.attributes.currencyCode.equals(code, ignoreCase = true) }
        if (candidates.size <= 1) return candidates.firstOrNull()
        val primary = s.api.primaryCurrency().data.attributes.code
        return candidates.firstOrNull { it.attributes.currencyCode.equals(primary, ignoreCase = true) } ?: candidates.first()
    }

    // ---- Subscriptions ----

    override suspend fun subscriptionDraft(id: String): SubscriptionDraft = call { s ->
        s.api.subscription(id).data.toSubscriptionDraft(fallbackDate = today())
    }

    override suspend fun createSubscription(draft: SubscriptionDraft): Subscription {
        val body = ManagementWriteRequests.createSubscription(draft)
        return writing { s ->
            val response = s.api.createSubscription(body)
            notifyChanged()
            val today = today()
            response.data.toSubscription(today, today, today)
        }
    }

    /**
     * Reads the subscription first; a group change goes into a SECOND PUT (in the same PUT the server would skip
     * renaming the rules that point to the subscription).
     */
    override suspend fun updateSubscription(id: String, draft: SubscriptionDraft): Subscription = writing { s ->
        val current = s.api.subscription(id).data.attributes
        val body = ManagementWriteRequests.updateSubscription(draft, current)
        var response = s.api.updateSubscription(id, body)
        notifyChanged()
        ManagementWriteRequests.subscriptionGroupUpdate(draft, response.data.attributes.objectGroupTitle)?.let { groupBody ->
            response = s.api.updateSubscription(id, groupBody)
            notifyChanged()
        }
        val today = today()
        response.data.toSubscription(today, today, today)
    }

    override suspend fun deleteSubscription(id: String) = writing { s ->
        s.api.deleteSubscription(id).requireSuccess()
        notifyChanged()
    }

    // ---- Piggy banks ----

    override suspend fun piggyBankDraft(id: String): PiggyBankDraft = call { s -> s.api.piggyBank(id).data.toPiggyBankDraft() }

    /** Without [PiggyBankDraft.currencyId] the currency of the first linked account is used. */
    override suspend fun createPiggyBank(draft: PiggyBankDraft): PiggyBank {
        ManagementWriteRequests.createPiggyBank(draft, currencyId = "0", today = today()) // validates before any request
        return createPiggyBankChecked(draft)
    }

    private suspend fun createPiggyBankChecked(draft: PiggyBankDraft): PiggyBank = writing { s ->
        val firstAccount = draft.accountIds.first { it.isNotBlank() }
        val currencyId = draft.currencyId?.trim()?.takeIf { it.isNotEmpty() }
            ?: s.api.accountDetail(firstAccount.trim()).data.attributes.currencyId?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ManagementWriteRequests.validation(
                "transaction_currency_id",
                AppTexts.string(R.string.data_piggy_currency_required),
            )
        val body = ManagementWriteRequests.createPiggyBank(draft, currencyId, today())
        val response = s.api.createPiggyBank(body)
        notifyChanged()
        response.data.toPiggyBank()
    }

    /** Reads the piggy bank first: the account list it sends keeps every linked account's CURRENT saved amount. */
    override suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft): PiggyBank = writing { s ->
        val current = s.api.piggyBank(id).data.attributes
        val body = ManagementWriteRequests.updatePiggyBank(draft, current)
        val response = s.api.updatePiggyBank(id, body)
        notifyChanged()
        response.data.toPiggyBank()
    }

    override suspend fun deletePiggyBank(id: String) = writing { s ->
        s.api.deletePiggyBank(id).requireSuccess()
        notifyChanged()
    }

    // ---- Rule groups ----

    override suspend fun ruleGroups(): List<RuleGroup> = call { s -> loadRuleGroups(s) }

    private suspend fun loadRuleGroups(s: Session): List<RuleGroup> =
        allPages { page -> s.api.ruleGroups(page, PAGE_SIZE) }
            .map { it.toRuleGroup() }
            .sortedWith(compareBy({ it.order }, { it.id.toLongOrNull() ?: Long.MAX_VALUE }))

    /** Re-reads the group: the POST response can carry a temporary order. */
    override suspend fun createRuleGroup(draft: RuleGroupDraft): RuleGroup {
        val body = ManagementWriteRequests.createRuleGroup(draft)
        return writing { s ->
            val created = s.api.createRuleGroup(body).data
            notifyChanged()
            runCatchingRead { s.api.ruleGroup(created.id).data.toRuleGroup() } ?: created.toRuleGroup()
        }
    }

    override suspend fun updateRuleGroup(id: String, draft: RuleGroupDraft): RuleGroup {
        val body = ManagementWriteRequests.updateRuleGroup(draft)
        return writing { s ->
            val response = s.api.updateRuleGroup(id, body)
            notifyChanged()
            response.data.toRuleGroup()
        }
    }

    override suspend fun deleteRuleGroup(id: String) = writing { s ->
        s.api.deleteRuleGroup(id).requireSuccess()
        notifyChanged()
    }

    // ---- Rules ----

    override suspend fun rules(): List<Rule> = call { s ->
        coroutineScope {
            val groups = async { loadRuleGroups(s) }
            val rules = async { allPages { page -> s.api.rules(page, PAGE_SIZE) }.map { it.toRule() } }
            sortRules(rules.await(), groups.await().associate { it.id to it.order })
        }
    }

    override suspend fun rule(id: String): Rule = call { s -> s.api.rule(id).data.toRule() }

    override suspend fun createRule(draft: RuleDraft): Rule {
        val body = ManagementWriteRequests.rule(draft)
        return writing { s ->
            val response = s.api.createRule(body)
            notifyChanged()
            response.data.toRule()
        }
    }

    override suspend fun updateRule(id: String, draft: RuleDraft): Rule {
        val body = ManagementWriteRequests.rule(draft)
        return writing { s ->
            val response = s.api.updateRule(id, body)
            notifyChanged()
            response.data.toRule()
        }
    }

    /** Partial PUT with only `active`: without `triggers`/`actions` keys the server keeps the stored lists. */
    override suspend fun setRuleActive(id: String, active: Boolean): Rule = writing { s ->
        val response = s.api.updateRuleActive(id, RuleActiveRequest(active = active))
        notifyChanged()
        response.data.toRule()
    }

    override suspend fun deleteRule(id: String) = writing { s ->
        s.api.deleteRule(id).requireSuccess()
        notifyChanged()
    }

    /**
     * Moves the rule one position up (delta < 0) or down (delta > 0) among the rules of its group. The target is the
     * neighbour's POSITION in the server's own order (stored orders can have gaps, and the server renumbers the
     * group 1..n before it moves the rule); nothing is sent at either end of the group.
     */
    override suspend fun moveRule(id: String, delta: Int) = writing { s ->
        if (delta == 0) return@writing
        val rule = s.api.rule(id).data
        val groupId = rule.attributes.ruleGroupId?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw FireflyException.Server(0, "Rule $id has no group")
        val siblings = allPages { page -> s.api.ruleGroupRules(groupId, page, PAGE_SIZE) }.sortedWith(SERVER_RULE_ORDER)
        val index = siblings.indexOfFirst { it.id == rule.id }
        if (index < 0) throw FireflyException.NotFound("Rule $id is not in group $groupId")
        val target = index + delta.coerceIn(-1, 1)
        if (target !in siblings.indices) return@writing
        s.api.updateRuleOrder(id, RuleOrderRequest(order = target + 1))
        notifyChanged()
    }

    /** Read-only. All matches come on one page. */
    override suspend fun testRule(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> {
        val (from, to) = ordered(start, end)
        return call { s -> s.slowApi.testRule(id, from.toApi(), to.toApi()).toTransactionPage().items }
    }

    /** Runs the rule's actions on [start]..[end] (dates in the QUERY string; the body is `{}`). Irreversible. */
    override suspend fun applyRule(id: String, start: LocalDate, end: LocalDate) {
        val (from, to) = ordered(start, end)
        call { s ->
            try {
                s.slowApi.triggerRule(id, from.toApi(), to.toApi(), JsonObject(emptyMap())).requireSuccess()
            } finally {
                // Even a failed or timed-out run may have changed transactions: let every screen reload.
                notifyChanged()
            }
        }
    }

    /** A group without an ACTIVE rule is reported as [FireflyException.Validation] on "rules" (the server: 500). */
    override suspend fun testRuleGroup(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> {
        val (from, to) = ordered(start, end)
        return call { s ->
            val response = try {
                s.slowApi.testRuleGroup(id, from.toApi(), to.toApi())
            } catch (e: HttpException) {
                throw groupRunError(e.code(), e.response()?.errorBody()?.string())
            }
            response.toTransactionPage().items
        }
    }

    override suspend fun applyRuleGroup(id: String, start: LocalDate, end: LocalDate) {
        val (from, to) = ordered(start, end)
        call { s ->
            try {
                val response = s.slowApi.triggerRuleGroup(id, from.toApi(), to.toApi(), JsonObject(emptyMap()))
                if (!response.isSuccessful) throw groupRunError(response.code(), response.errorBody()?.string())
            } finally {
                notifyChanged()
            }
        }
    }

    /** Firefly III answers a rule group without active rules with 500 "200023: No rules in this rule group." */
    private fun groupRunError(code: Int, body: String?): FireflyException =
        if (code == 500 && body?.contains("200023") == true) {
            ManagementWriteRequests.validation("rules", NO_ACTIVE_RULES)
        } else {
            ApiErrors.fromHttp(code, body)
        }

    // ---- Recurrences ----

    override suspend fun recurrences(): List<Recurrence> = call { s ->
        sortRecurrences(allPages { page -> s.api.recurrences(page, PAGE_SIZE) }.mapNotNull { it.toRecurrence() })
    }

    override suspend fun recurrence(id: String): Recurrence = call { s ->
        s.api.recurrence(id).data.toRecurrence() ?: throw FireflyException.Server(0, "Recurrence $id has no first date")
    }

    /**
     * Without [RecurrenceDraft.currencyCode] the currency of the asset-side account (the source; for deposits the
     * destination) is sent: the server would otherwise use the primary currency whatever the account currency is.
     */
    override suspend fun createRecurrence(draft: RecurrenceDraft): Recurrence {
        ManagementWriteRequests.createRecurrence(draft) // validates before any request
        return writing { s ->
            val withCurrency = if (draft.currencyCode.isNullOrBlank()) {
                val assetSide = if (draft.type == TransactionType.DEPOSIT) draft.destinationId else draft.sourceId
                val account = s.api.accountDetail(assetSide.trim()).data.attributes
                val code = account.currencyCode?.trim()
                    ?.takeIf { it.isNotEmpty() && account.objectHasCurrencySetting != false }
                draft.copy(currencyCode = code)
            } else {
                draft
            }
            val response = s.api.createRecurrence(ManagementWriteRequests.createRecurrence(withCurrency))
            notifyChanged()
            response.data.toRecurrence() ?: throw FireflyException.Server(0, "Stored recurrence is unreadable")
        }
    }

    /** Reads the recurrence first (stored transaction id; one repetition and one transaction; same type). */
    override suspend fun updateRecurrence(id: String, draft: RecurrenceDraft): Recurrence = writing { s ->
        val current = s.api.recurrence(id).data.attributes
        val body = ManagementWriteRequests.updateRecurrence(draft, current)
        val response = s.api.updateRecurrence(id, body)
        notifyChanged()
        response.data.toRecurrence() ?: throw FireflyException.Server(0, "Updated recurrence is unreadable")
    }

    override suspend fun setRecurrenceActive(id: String, active: Boolean): Recurrence = writing { s ->
        val current = s.api.recurrence(id).data.attributes
        val response = s.api.updateRecurrence(id, ManagementWriteRequests.recurrenceActive(active, current))
        notifyChanged()
        response.data.toRecurrence() ?: throw FireflyException.Server(0, "Updated recurrence is unreadable")
    }

    override suspend fun deleteRecurrence(id: String) = writing { s ->
        s.api.deleteRecurrence(id).requireSuccess()
        notifyChanged()
    }

    override suspend fun recurrenceTransactions(id: String, page: Int): Page<TransactionGroup> = call { s ->
        s.api.recurrenceTransactions(id, page.coerceAtLeast(1), PAGE_SIZE).toTransactionPage()
    }

    /**
     * POST recurrences/{id}/trigger?date=yyyy-MM-dd (docs/PHASE4_NOTES.md topic D, API_MANAGEMENT_NOTES G8/G18).
     *
     * The server creates the occurrence only when [date] is a weekend-adjusted occurrence of a repetition, not before
     * first_date, strictly AFTER latest_date, not after repeat_until, the recurrence is active, its repetition count is
     * not reached and nothing was created for that occurrence yet (by the cron or an earlier trigger). Otherwise it
     * answers 200 with `data: []`, returned here as an empty list. The created transaction is dated NOW, not [date]
     * (the occurrence date is kept only in meta the API does not expose); store rules and webhooks run on it, and
     * latest_date stays as it was, so the date keeps showing among the occurrences.
     *
     * Never retried: two concurrent triggers of one date can both create a transaction, a sequential repeat answers
     * `[]`. [changes] emits when something was created, and also when the outcome is unknown (network error, 5xx,
     * unreadable answer), because the group may have been stored before the failure.
     */
    override suspend fun triggerRecurrence(id: String, date: LocalDate): List<TransactionGroup> {
        if (date.isBefore(TRIGGER_MIN_DATE) || date.isAfter(TRIGGER_MAX_DATE)) {
            throw ManagementWriteRequests.validation("date", TRIGGER_DATE_RANGE)
        }
        return call { s ->
            var maybeCreated = true
            try {
                val response = s.api.triggerRecurrence(id, date.toApi())
                maybeCreated = response.data.isNotEmpty()
                val groups = response.toTransactionPage().items
                if (maybeCreated && groups.isEmpty()) throw FireflyException.Server(0, "Created transaction is unreadable")
                groups
            } catch (e: HttpException) {
                // 4xx: rejected before anything was stored (404 unknown recurrence, 422 date, 415 headers).
                if (e.code() in 400..499) maybeCreated = false
                throw e
            } finally {
                if (maybeCreated) notifyChanged()
            }
        }
    }

    // ---- Helpers ----

    private fun Response<Unit>.requireSuccess() {
        if (!isSuccessful) throw ApiErrors.fromHttp(code(), errorBody()?.string())
    }

    /** A follow-up read after a successful write; its failure must not hide that the write succeeded. */
    private suspend fun <T> runCatchingRead(block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Every page of a list by `meta.pagination` (never `links.next`), duplicate ids dropped. */
    /**
     * Like [allPages], but once page 1 tells the page count, pages 2..N are loaded in parallel (at most
     * [PAGE_CONCURRENCY] at a time). For long lists whose pages are expensive for the server (accounts with balances).
     */
    private suspend fun <T> allPagesParallel(fetch: suspend (page: Int) -> ListResponse<T>): List<Resource<T>> = coroutineScope {
        val first = fetch(1)
        val totalPages = first.meta.pagination.totalPages.coerceAtMost(MAX_PAGES)
        if (first.data.isEmpty() || totalPages <= 1) return@coroutineScope first.data.distinctBy { it.id }
        val permits = Semaphore(PAGE_CONCURRENCY)
        val rest = (2..totalPages).map { page -> async { permits.withPermit { fetch(page).data } } }.awaitAll()
        (first.data + rest.flatten()).distinctBy { it.id }
    }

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

    internal companion object {
        /** Safety stop for paging loops (10 000 items at 50 per page). */
        private const val MAX_PAGES = 200

        /** Longest object group title the server accepts. */
        private const val MAX_GROUP_TITLE_LENGTH = 255

        /** Parallel page requests of [allPagesParallel]. */
        private const val PAGE_CONCURRENCY = 4

        /** Read timeout for rule test/apply: the server runs every action synchronously inside the request. */
        const val SLOW_READ_TIMEOUT_MINUTES = 10L

        val NO_ACTIVE_RULES: String get() = AppTexts.string(R.string.data_rule_group_no_active_rules)

        /** The trigger's `date` rule is `after:1970-01-02|before:2038-01-17` (DateRequest). */
        val TRIGGER_MIN_DATE: LocalDate = LocalDate.of(1970, 1, 3)
        val TRIGGER_MAX_DATE: LocalDate = LocalDate.of(2038, 1, 16)
        val TRIGGER_DATE_RANGE: String get() = AppTexts.string(R.string.data_recurrence_trigger_date_range)

        val TAG_NOT_ADDRESSABLE: String get() = AppTexts.string(R.string.data_tag_not_addressable)

        /** The Retrofit service of one server and token; [slow] = long read timeout for rule runs. */
        fun createApi(credentials: Credentials, enableHttpLogging: Boolean, slow: Boolean): ManagementApi {
            val client = ApiClientFactory.createClient(credentials.token, enableHttpLogging, credentials.headers).let { base ->
                if (slow) base.newBuilder().readTimeout(SLOW_READ_TIMEOUT_MINUTES, TimeUnit.MINUTES).build() else base
            }
            return ApiClientFactory.createRetrofit(ServerUrl.apiBase(credentials.baseUrl), client)
                .create(ManagementApi::class.java)
        }
    }
}
