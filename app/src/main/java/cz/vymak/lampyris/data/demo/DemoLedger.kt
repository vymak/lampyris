package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.text.Collator
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * In-memory "server" of the demo and of the offline mode (data/local): the data plus everything Firefly III would
 * compute from it. Not thread-safe; [LedgerFireflyRepository] guards it with a mutex.
 *
 * Balances are never stored: an account's balance is its opening balance plus all its transactions. Derived data
 * (balances per day, budget spending, sorted lists) lives in [index], which is built on first use and dropped by
 * [invalidate] after every change, so reads stay cheap and always consistent.
 */
internal class DemoLedger(val currencies: LedgerCurrencies = DemoCurrencies) {

    val primary: Currency = currencies.primary

    val accounts = mutableListOf<DemoAccount>()
    val categories = mutableListOf<DemoCategory>()
    val budgets = mutableListOf<DemoBudget>()
    /** Explicit budget limits; auto-budgets add generated ones on the fly (see [limitsFor]). */
    val budgetLimits = mutableListOf<DemoBudgetLimit>()
    /** Generated auto-budget limits that were deleted, as [autoLimitKey]. */
    val suppressedAutoLimits = HashSet<String>()
    val piggyBanks = mutableListOf<DemoPiggyBank>()
    val subscriptions = mutableListOf<DemoSubscription>()
    val tags = mutableListOf<Tag>()
    val groups = mutableListOf<TransactionGroup>()
    val objectGroups = mutableListOf<DemoObjectGroup>()
    val ruleGroups = mutableListOf<DemoRuleGroup>()
    val rules = mutableListOf<DemoRule>()
    val recurrences = mutableListOf<DemoRecurrence>()
    /** Transaction group id -> id of the recurrence that created it. */
    val recurrenceOfGroup = HashMap<String, String>()
    /**
     * Occurrence date of every group created by triggering a recurrence (the server keeps it in journal meta), see
     * DemoRecurrenceTrigger.kt.
     */
    val triggeredOccurrences = HashMap<String, LocalDate>()

    /** Links between transactions, by journal ids. Those of deleted journals go with [dropOrphans]. */
    val links = mutableListOf<TransactionLink>()

    /** Attachments of the offline mode (the demo keeps its own in memory). */
    val attachments = mutableListOf<LedgerAttachment>()

    /** The last day whose [runDaily] is done; null in a new ledger. */
    var scheduledThrough: LocalDate? = null

    /** First day of the generated history. */
    var historyStart: LocalDate = LocalDate.of(2000, 1, 1)

    private val sequences = HashMap<String, Int>()

    /** Sorts names by the rules of the UI language at the time the ledger was created (seeding). */
    val collator: Collator = Collator.getInstance(demoLocale())

    val accountOrder: Comparator<DemoAccount> = compareBy<DemoAccount> { typeRank(it.type) }
        .thenBy { it.order ?: Int.MAX_VALUE }
        .thenComparator { a, b -> collator.compare(a.name, b.name) }

    private var cachedIndex: DemoIndex? = null

    /** Derived data of the current state; rebuilt lazily after [invalidate]. */
    val index: DemoIndex
        get() = cachedIndex ?: DemoIndex(this).also { cachedIndex = it }

    /** Drops all derived data. Every change of the ledger calls it. */
    fun invalidate() {
        cachedIndex = null
    }

    /** Next id of a kind of object ("account", "category", ...): "1", "2", ... per kind, like database ids. */
    fun nextId(kind: String): String {
        val next = (sequences[kind] ?: 0) + 1
        sequences[kind] = next
        return next.toString()
    }

    /** The last used id per kind of object, to store and restore the ledger (data/local). */
    var lastIds: Map<String, Int>
        get() = sequences.toMap()
        set(value) {
            sequences.clear()
            sequences.putAll(value)
        }

    /**
     * Makes the ids of objects created from now on continue after those of [previous] (a ledger this one replaces),
     * so an id is never given to two different objects: demo attachments and transaction links that are kept outside
     * the ledger and point to objects of [previous] cannot attach to new ones. Seeded ids stay as they were.
     */
    fun continueIdsAfter(previous: DemoLedger) {
        for ((kind, last) in previous.sequences) {
            sequences[kind] = maxOf(sequences[kind] ?: 0, last)
        }
    }

    /** Removes links and attachments whose transaction or split is gone, like the server does with the journal. */
    fun dropOrphans() {
        if (links.isEmpty() && attachments.isEmpty()) return
        val journals = groups.flatMapTo(HashSet()) { group -> group.splits.map { it.journalId } }
        links.removeAll { it.inwardJournalId !in journals || it.outwardJournalId !in journals }
        attachments.removeAll { it.attachment.journalId !in journals }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Seeding

    fun addAccount(
        name: String,
        type: AccountType,
        currency: Currency = primary,
        role: String? = null,
        openingBalance: BigDecimal = ZERO_MONEY,
        includeInNetWorth: Boolean = true,
        liabilityType: String? = null,
        liabilityDirection: String? = null,
        notes: String? = null,
        order: Int? = null,
        groupId: String? = null,
    ): DemoAccount {
        val account = DemoAccount(
            id = nextId(KIND_ACCOUNT),
            name = name,
            type = type,
            role = role,
            currency = currency,
            openingBalance = openingBalance.money(),
            active = true,
            includeInNetWorth = includeInNetWorth,
            accountNumber = null,
            iban = null,
            liabilityType = liabilityType,
            liabilityDirection = liabilityDirection,
            notes = notes,
            order = order,
            groupId = groupId,
        )
        accounts += account
        invalidate()
        return account
    }

    /** The account of [id]'s reconciliation corrections, created on first use. */
    fun reconciliationAccount(id: String): DemoAccount {
        val account = requireAccount(id)
        val name = AppTexts.string(R.string.reconcile_demo_account, account.name, account.currency.code)
        return accounts.firstOrNull { it.type == AccountType.RECONCILIATION && it.name == name }
            ?: addAccount(name, AccountType.RECONCILIATION, account.currency, includeInNetWorth = false)
    }

    /** Replaces the account [id] with [transform] of it (seeding and editing). */
    fun replaceAccount(id: String, transform: (DemoAccount) -> DemoAccount) {
        val position = accounts.indexOfFirst { it.id == id }
        if (position < 0) return
        accounts[position] = transform(accounts[position])
        invalidate()
    }

    fun addCategory(name: String, notes: String? = null, groupId: String? = null): DemoCategory {
        val category = DemoCategory(id = nextId(KIND_CATEGORY), name = name, notes = notes, groupId = groupId)
        categories += category
        invalidate()
        return category
    }

    /** A budget with a monthly auto-budget ("reset") whose limits start in the month of [autoFrom]. */
    fun addBudget(name: String, monthlyLimit: BigDecimal, notes: String? = null, autoFrom: LocalDate? = null): DemoBudget {
        val budget = DemoBudget(
            id = nextId(KIND_BUDGET),
            name = name,
            notes = notes,
            order = (budgets.maxOfOrNull { it.order } ?: 0) + 1,
            autoType = AutoBudgetType.RESET,
            autoAmount = monthlyLimit.money(),
            autoPeriod = BudgetPeriod.MONTHLY,
            autoCurrency = primary,
            autoFrom = (autoFrom ?: historyStart).withDayOfMonth(1),
        )
        budgets += budget
        invalidate()
        return budget
    }

    fun addTag(name: String, description: String? = null, date: LocalDate? = null): Tag {
        val tag = Tag(id = nextId(KIND_TAG), name = name, description = description, date = date)
        tags += tag
        invalidate()
        return tag
    }

    fun addPiggyBank(
        name: String,
        targetAmount: BigDecimal?,
        startDate: LocalDate?,
        targetDate: LocalDate?,
        savedByAccount: Map<String, BigDecimal>,
        notes: String? = null,
        groupId: String? = null,
        currency: Currency = primary,
    ): DemoPiggyBank {
        val piggyBank = DemoPiggyBank(
            id = nextId(KIND_PIGGY_BANK),
            name = name,
            currency = currency,
            targetAmount = targetAmount?.money(),
            startDate = startDate,
            targetDate = targetDate,
            savedByAccount = LinkedHashMap(savedByAccount.mapValues { it.value.money() }),
            notes = notes,
            order = (piggyBanks.maxOfOrNull { it.order } ?: 0) + 1,
            groupId = groupId,
        )
        piggyBanks += piggyBank
        invalidate()
        return piggyBank
    }

    fun addSubscription(
        name: String,
        amount: BigDecimal,
        date: LocalDate,
        repeatFrequency: String,
        notes: String? = null,
        groupId: String? = null,
    ): DemoSubscription {
        val subscription = DemoSubscription(
            id = nextId(KIND_SUBSCRIPTION),
            name = name,
            currency = primary,
            amountMin = amount.money(),
            amountMax = amount.money(),
            date = date,
            endDate = null,
            repeatFrequency = repeatFrequency,
            skip = 0,
            notes = notes,
            active = true,
            order = (subscriptions.maxOfOrNull { it.order } ?: 0) + 1,
            groupId = groupId,
        )
        subscriptions += subscription
        invalidate()
        return subscription
    }

    /** Finds the object group with this title (exact, else ignoring case) or creates it at the end. */
    fun objectGroupNamed(title: String): DemoObjectGroup {
        val clean = title.trim()
        objectGroups.firstOrNull { it.title == clean }?.let { return it }
        objectGroups.firstOrNull { it.title.equals(clean, ignoreCase = true) }?.let { return it }
        val group = DemoObjectGroup(
            id = nextId(KIND_OBJECT_GROUP),
            title = clean.take(255),
            order = (objectGroups.maxOfOrNull { it.order } ?: 0) + 1,
        )
        objectGroups += group
        invalidate()
        return group
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Lookups

    fun findAccount(id: String): DemoAccount? = accounts.firstOrNull { it.id == id }

    fun findBudget(id: String): DemoBudget? = budgets.firstOrNull { it.id == id }

    fun findCategory(id: String): DemoCategory? = categories.firstOrNull { it.id == id }

    fun findSubscription(id: String): DemoSubscription? = subscriptions.firstOrNull { it.id == id }

    fun findPiggyBank(id: String): DemoPiggyBank? = piggyBanks.firstOrNull { it.id == id }

    fun findObjectGroup(id: String?): DemoObjectGroup? = id?.let { wanted -> objectGroups.firstOrNull { it.id == wanted } }

    fun requireAccount(id: String): DemoAccount =
        findAccount(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_account_not_found, id))

    // ---------------------------------------------------------------------------------------------------------------
    // Accounts

    fun accountList(type: AccountListType, today: LocalDate): List<Account> = index.memo(listOf("accounts", type, today)) {
        val activity = index.lastActivity
        accounts.filter { matches(it, type) }
            .sortedWith(accountOrder)
            .map { toDomain(it, balanceOf(it, today), activity[it.id]) }
    }

    fun account(id: String, today: LocalDate): Account {
        val account = requireAccount(id)
        return toDomain(account, balanceOf(account, today), index.lastActivity[account.id])
    }

    private fun matches(account: DemoAccount, type: AccountListType): Boolean = when (type) {
        AccountListType.ASSET -> account.type == AccountType.ASSET
        AccountListType.EXPENSE -> account.type == AccountType.EXPENSE
        AccountListType.REVENUE -> account.type == AccountType.REVENUE
        AccountListType.LIABILITIES -> account.type == AccountType.LIABILITY
        // Like the remote repository, which leaves the system accounts out.
        AccountListType.ALL -> account.type != AccountType.RECONCILIATION
    }

    private fun typeRank(type: AccountType): Int = when (type) {
        AccountType.ASSET -> 0
        AccountType.LIABILITY -> 1
        AccountType.EXPENSE -> 2
        AccountType.REVENUE -> 3
        AccountType.CASH -> 4
        else -> 5
    }

    fun toDomain(account: DemoAccount, balance: BigDecimal, lastActivity: OffsetDateTime?): Account {
        val group = findObjectGroup(account.groupId)
        return Account(
            id = account.id,
            name = account.name,
            type = account.type,
            role = account.role,
            currency = account.currency,
            balance = balance,
            balanceInPrimary = currencies.convert(balance, account.currency, primary),
            active = account.active,
            includeInNetWorth = account.includeInNetWorth,
            accountNumber = account.accountNumber,
            iban = account.iban,
            liabilityType = account.liabilityType,
            liabilityDirection = account.liabilityDirection,
            notes = account.notes,
            lastActivity = lastActivity,
            order = account.order,
            groupTitle = group?.title,
            groupId = group?.id,
        )
    }

    /** The part of [split] that moves money on an account in [currency] (the foreign amount for the other side). */
    fun amountIn(split: TransactionSplit, currency: Currency): BigDecimal {
        if (split.currency.code == currency.code) return split.amount
        val foreign = split.foreignAmount
        if (foreign != null && split.foreignCurrency?.code == currency.code) return foreign
        // Without an exchange rate only a counterparty (its balance is informative) can get here, see planSplit.
        return currencies.convert(split.amount, split.currency, currency) ?: BigDecimal.ZERO
    }

    /** Balance of [account] at the end of [date] (null = after all transactions). */
    fun balanceOf(account: DemoAccount, date: LocalDate?): BigDecimal {
        val openingDate = account.openingBalanceDate
        val opening = if (date == null || openingDate == null || !openingDate.isAfter(date)) {
            account.openingBalance
        } else {
            BigDecimal.ZERO
        }
        return (opening + index.accountChangeUpTo(account.id, date)).money()
    }

    /** Balance of every account at the end of [date] (null = all transactions). */
    fun balancesAt(date: LocalDate?): Map<String, BigDecimal> {
        val result = HashMap<String, BigDecimal>(accounts.size * 2)
        for (account in accounts) result[account.id] = balanceOf(account, date)
        return result
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Transaction lists

    fun transaction(id: String): TransactionGroup =
        index.groupById[id] ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_transaction_not_found, id))

    fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> =
        paginate(
            index.newestFirst.filter { matchesType(it, type) && inRange(it.date.toLocalDate(), start, end) },
            page,
        )

    fun accountTransactions(accountId: String, page: Int, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
        requireAccount(accountId)
        val touching = index.groupsByAccount[accountId].orEmpty()
        return paginate(
            if (start == null && end == null) touching else touching.filter { inRange(it.date.toLocalDate(), start, end) },
            page,
        )
    }

    fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup> {
        if (findBudget(budgetId) == null) throw FireflyException.NotFound(AppTexts.string(R.string.demo_budget_not_found, budgetId))
        return paginate(
            index.newestFirst.filter { group ->
                inRange(group.date.toLocalDate(), start, end) && group.splits.any { it.budgetId == budgetId }
            },
            page,
        )
    }

    fun categoryTransactions(categoryId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup> {
        if (findCategory(categoryId) == null) throw FireflyException.NotFound(AppTexts.string(R.string.demo_category_not_found, categoryId))
        return paginate(
            index.newestFirst.filter { group ->
                inRange(group.date.toLocalDate(), start, end) && group.splits.any { it.categoryId == categoryId }
            },
            page,
        )
    }

    fun search(query: String, page: Int): Page<TransactionGroup> {
        val predicates = DemoSearch.parse(query)
            ?: return Page(items = emptyList(), currentPage = page.coerceAtLeast(1), totalPages = 1, total = 0)
        return paginate(
            index.newestFirst.filter { group -> group.splits.any { split -> predicates.all { it(group, split) } } },
            page,
        )
    }

    private fun matchesType(group: TransactionGroup, type: TransactionListType): Boolean = when (type) {
        // Like the server, which lists withdrawals, deposits and transfers.
        TransactionListType.ALL -> group.type != TransactionType.RECONCILIATION
        TransactionListType.WITHDRAWAL -> group.type == TransactionType.WITHDRAWAL
        TransactionListType.DEPOSIT -> group.type == TransactionType.DEPOSIT
        TransactionListType.TRANSFER -> group.type == TransactionType.TRANSFER
    }

    fun inRange(date: LocalDate, start: LocalDate?, end: LocalDate?): Boolean =
        (start == null || !date.isBefore(start)) && (end == null || !date.isAfter(end))

    /** [DEMO_PAGE_SIZE] per page, pages 1-based. [newestFirstItems] must already be sorted newest first. */
    fun paginate(newestFirstItems: List<TransactionGroup>, page: Int): Page<TransactionGroup> {
        val current = page.coerceAtLeast(1)
        val size = newestFirstItems.size
        val totalPages = maxOf(1, (size + DEMO_PAGE_SIZE - 1) / DEMO_PAGE_SIZE)
        val from = (current - 1).toLong() * DEMO_PAGE_SIZE
        val pageItems = if (from >= size) {
            emptyList()
        } else {
            newestFirstItems.subList(from.toInt(), minOf(from.toInt() + DEMO_PAGE_SIZE, size)).toList()
        }
        return Page(items = pageItems, currentPage = current, totalPages = totalPages, total = size)
    }

    private fun splitsIn(start: LocalDate, end: LocalDate): List<TransactionSplit> =
        index.splitsIn(start, end).map { it.split }

    // ---------------------------------------------------------------------------------------------------------------
    // Writes

    fun createGroup(draft: TransactionDraft): TransactionGroup {
        val plans = plan(draft)
        val group = materialize(nextId(KIND_GROUP), draft, plans, existing = null)
        groups += group
        invalidate()
        return group
    }

    /**
     * Seeding fast path: stores a generated sample transaction without validating it (its accounts are given by id and
     * exist, it is valid by construction). The result is exactly what [createGroup] would store.
     */
    fun createTrustedGroup(draft: TransactionDraft): TransactionGroup {
        val plans = draft.splits.map { split ->
            val source = requireNotNull(split.sourceId?.let { findAccount(it) }) { "seed source ${split.sourceId}" }
            val destination = requireNotNull(split.destinationId?.let { findAccount(it) }) { "seed destination ${split.destinationId}" }
            val own = if (draft.type == TransactionType.DEPOSIT) destination else source
            val foreignAmount = split.foreignAmount?.money()
            SplitPlan(
                source = Resolved.Found(source),
                destination = Resolved.Found(destination),
                amount = split.amount.money(),
                currency = own.currency,
                foreignAmount = foreignAmount,
                foreignCurrency = foreignAmount?.let { currencies.byCode(split.foreignCurrencyCode) ?: destination.currency },
            )
        }
        val group = materialize(nextId(KIND_GROUP), draft, plans, existing = null)
        groups += group
        invalidate()
        return group
    }

    fun updateGroup(id: String, draft: TransactionDraft): TransactionGroup {
        val index = groups.indexOfFirst { it.id == id }
        if (index < 0) throw FireflyException.NotFound(AppTexts.string(R.string.demo_transaction_not_found, id))
        val plans = plan(draft)
        val group = materialize(id, draft, plans, existing = groups[index])
        groups[index] = group
        invalidate()
        return group
    }

    fun deleteGroup(id: String) {
        if (!groups.removeAll { it.id == id }) throw FireflyException.NotFound(AppTexts.string(R.string.demo_transaction_not_found, id))
        recurrenceOfGroup.remove(id)
        invalidate()
    }

    /** Replaces the group with the same id, or removes it when [replacement] has no splits left. */
    fun replaceGroup(replacement: TransactionGroup) {
        val position = groups.indexOfFirst { it.id == replacement.id }
        if (position < 0) return
        if (replacement.splits.isEmpty()) {
            groups.removeAt(position)
            recurrenceOfGroup.remove(replacement.id)
        } else {
            groups[position] = replacement
        }
        invalidate()
    }

    /** Applies [transform] to every split and stores the groups whose splits changed. */
    fun rewriteSplits(transform: (TransactionSplit) -> TransactionSplit) {
        var changed = false
        for (position in groups.indices) {
            val group = groups[position]
            val splits = group.splits.map(transform)
            if (splits != group.splits) {
                groups[position] = group.copy(splits = splits)
                changed = true
            }
        }
        if (changed) invalidate()
    }

    /** Validation errors collected per API field key, thrown as one [FireflyException.Validation]. */
    class Errors {
        val fields = LinkedHashMap<String, MutableList<String>>()

        fun add(field: String, message: String) {
            fields.getOrPut(field) { mutableListOf() }.add(message)
        }

        fun throwIfAny() {
            if (fields.isEmpty()) return
            throw FireflyException.Validation(
                message = fields.values.first().first(),
                fieldErrors = fields.mapValues { it.value.toList() },
            )
        }
    }

    private sealed interface Resolved {
        data class Found(val account: DemoAccount) : Resolved
        data class Create(val name: String, val type: AccountType) : Resolved
        data class Invalid(val field: String, val message: String) : Resolved
    }

    private class SideRule(val allowed: List<AccountType>, val autoCreate: AccountType?, val required: Boolean)

    private class SplitPlan(
        val source: Resolved,
        val destination: Resolved,
        val amount: BigDecimal,
        val currency: Currency,
        val foreignAmount: BigDecimal?,
        val foreignCurrency: Currency?,
    )

    private fun sideRule(type: TransactionType, isSource: Boolean): SideRule = when (type) {
        TransactionType.WITHDRAWAL -> if (isSource) {
            SideRule(listOf(AccountType.ASSET, AccountType.LIABILITY), autoCreate = null, required = true)
        } else {
            SideRule(listOf(AccountType.EXPENSE, AccountType.LIABILITY, AccountType.CASH), AccountType.EXPENSE, false)
        }
        TransactionType.DEPOSIT -> if (isSource) {
            SideRule(listOf(AccountType.REVENUE, AccountType.LIABILITY, AccountType.CASH), AccountType.REVENUE, false)
        } else {
            SideRule(listOf(AccountType.ASSET, AccountType.LIABILITY), autoCreate = null, required = true)
        }
        TransactionType.TRANSFER -> SideRule(listOf(AccountType.ASSET), autoCreate = null, required = true)
        TransactionType.RECONCILIATION ->
            SideRule(listOf(AccountType.ASSET, AccountType.RECONCILIATION), autoCreate = null, required = true)
        else -> throw IllegalStateException("Unsupported transaction type $type")
    }

    /** Validates the draft like the server would, without changing anything. Throws [FireflyException.Validation]. */
    private fun plan(draft: TransactionDraft): List<SplitPlan> {
        val errors = Errors()
        val type = draft.type
        if (type != TransactionType.WITHDRAWAL && type != TransactionType.DEPOSIT && type != TransactionType.TRANSFER &&
            type != TransactionType.RECONCILIATION
        ) {
            errors.add("transactions.0.type", AppTexts.string(R.string.demo_transaction_type_unsupported))
        }
        if (draft.splits.isEmpty()) errors.add("transactions", AppTexts.string(R.string.demo_transaction_no_splits))
        if (draft.splits.size > 1 && draft.groupTitle.isNullOrBlank()) {
            errors.add("group_title", AppTexts.string(R.string.demo_transaction_split_title_missing))
        }
        errors.throwIfAny()

        val plans = draft.splits.mapIndexed { index, split -> planSplit(index, type, split, errors) }

        if (plans.size > 1) {
            val firstSource = plans.first().source.key()
            val firstDestination = plans.first().destination.key()
            plans.forEachIndexed { index, plan ->
                if (index == 0) return@forEachIndexed
                val source = plan.source.key()
                val destination = plan.destination.key()
                val sameSourceNeeded = type == TransactionType.WITHDRAWAL || type == TransactionType.TRANSFER
                val sameDestinationNeeded = type == TransactionType.DEPOSIT || type == TransactionType.TRANSFER
                if (sameSourceNeeded && firstSource != null && source != null && source != firstSource) {
                    errors.add("transactions.$index.source_id", AppTexts.string(R.string.demo_transaction_splits_same_source))
                }
                if (sameDestinationNeeded && firstDestination != null && destination != null &&
                    destination != firstDestination
                ) {
                    errors.add("transactions.$index.destination_id", AppTexts.string(R.string.demo_transaction_splits_same_destination))
                }
            }
        }
        errors.throwIfAny()
        return plans
    }

    private fun Resolved.key(): String? = when (val resolved = this) {
        is Resolved.Found -> "id:${resolved.account.id}"
        is Resolved.Create -> "new:${resolved.type}:${resolved.name.lowercase()}"
        is Resolved.Invalid -> null
    }

    private fun planSplit(index: Int, type: TransactionType, split: SplitDraft, errors: Errors): SplitPlan {
        val prefix = "transactions.$index"

        val description = split.description.trim()
        if (description.isEmpty()) {
            errors.add("$prefix.description", AppTexts.string(R.string.demo_description_missing))
        } else if (description.length > 1000) {
            errors.add("$prefix.description", AppTexts.string(R.string.demo_description_too_long, 1000))
        }

        val amount = split.amount.money()
        if (amount.signum() <= 0) errors.add("$prefix.amount", AppTexts.string(R.string.demo_amount_not_positive))

        val source = resolve(index, isSource = true, type = type, id = split.sourceId, name = split.sourceName)
        val destination =
            resolve(index, isSource = false, type = type, id = split.destinationId, name = split.destinationName)
        if (source is Resolved.Invalid) errors.add(source.field, source.message)
        if (destination is Resolved.Invalid) errors.add(destination.field, destination.message)
        val sourceAccount = (source as? Resolved.Found)?.account
        val destinationAccount = (destination as? Resolved.Found)?.account
        if (sourceAccount != null && sourceAccount.id == destinationAccount?.id) {
            errors.add("$prefix.destination_id", AppTexts.string(R.string.demo_accounts_must_differ))
        }

        // The transaction currency is the currency of "our" account; the other side may use a foreign amount.
        val ownAccount = if (type == TransactionType.DEPOSIT) destinationAccount else sourceAccount
        val currency = ownAccount?.currency ?: primary

        var foreignAmount: BigDecimal? = null
        var foreignCurrency: Currency? = null
        val requestedForeign = split.foreignAmount
        if (requestedForeign != null) {
            val requestedAmount = requestedForeign.money()
            val requestedCurrency = currencies.byCode(split.foreignCurrencyCode)
                ?: destinationAccount?.currency?.takeIf { type == TransactionType.TRANSFER }
            if (requestedAmount.signum() <= 0) {
                errors.add("$prefix.foreign_amount", AppTexts.string(R.string.demo_foreign_amount_not_positive))
            } else if (requestedCurrency == null) {
                errors.add("$prefix.foreign_currency_code", AppTexts.string(R.string.demo_foreign_currency_missing))
            } else if (requestedCurrency.code == currency.code) {
                errors.add("$prefix.foreign_currency_code", AppTexts.string(R.string.demo_foreign_currency_same))
            } else {
                foreignAmount = requestedAmount
                foreignCurrency = requestedCurrency
            }
        }
        // Both sides are my accounts in different currencies: only the foreign amount says what the other one gets.
        val needsForeignAmount = sourceAccount != null && destinationAccount != null &&
            sourceAccount.currency.code != destinationAccount.currency.code && (
                type == TransactionType.TRANSFER || (
                    sourceAccount.type in OWN_ACCOUNTS && destinationAccount.type in OWN_ACCOUNTS &&
                        currencies.convert(BigDecimal.ONE, sourceAccount.currency, destinationAccount.currency) == null
                    )
                )
        if (needsForeignAmount && sourceAccount != null && destinationAccount != null) {
            val otherAccount = if (type == TransactionType.DEPOSIT) sourceAccount else destinationAccount
            val chosenForeignCurrency = foreignCurrency
            if (requestedForeign == null) {
                errors.add(
                    "$prefix.foreign_amount",
                    AppTexts.string(R.string.demo_transfer_foreign_amount_missing),
                )
            } else if (chosenForeignCurrency != null &&
                chosenForeignCurrency.code != otherAccount.currency.code
            ) {
                errors.add(
                    "$prefix.foreign_currency_code",
                    AppTexts.string(R.string.demo_transfer_foreign_currency_wrong, otherAccount.currency.code),
                )
            }
        }

        if (type == TransactionType.WITHDRAWAL) {
            val budgetId = split.budgetId?.trim()?.takeIf { it.isNotEmpty() }
            if (budgetId != null && findBudget(budgetId) == null) {
                errors.add("$prefix.budget_id", AppTexts.string(R.string.demo_budget_unknown))
            }
            val subscriptionId = split.subscriptionId?.trim()?.takeIf { it.isNotEmpty() }
            if (subscriptionId != null && findSubscription(subscriptionId) == null) {
                errors.add("$prefix.bill_id", AppTexts.string(R.string.demo_subscription_unknown))
            }
        }

        return SplitPlan(
            source = source,
            destination = destination,
            amount = amount,
            currency = currency,
            foreignAmount = foreignAmount,
            foreignCurrency = foreignCurrency,
        )
    }

    private fun resolve(index: Int, isSource: Boolean, type: TransactionType, id: String?, name: String?): Resolved {
        val field = "transactions.$index.${if (isSource) "source" else "destination"}"
        val rule = sideRule(type, isSource)
        val cleanId = id?.trim()?.takeIf { it.isNotEmpty() }
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanId != null) {
            val account = findAccount(cleanId)
                ?: return Resolved.Invalid("${field}_id", AppTexts.string(R.string.demo_account_id_not_found, cleanId))
            if (account.type in rule.allowed) return Resolved.Found(account)
            val message = if (isSource) {
                AppTexts.string(R.string.demo_account_not_source, account.name)
            } else {
                AppTexts.string(R.string.demo_account_not_destination, account.name)
            }
            return Resolved.Invalid("${field}_id", message)
        }
        if (cleanName != null) {
            for (allowedType in rule.allowed) {
                val match = accounts.firstOrNull { it.type == allowedType && it.name.equals(cleanName, ignoreCase = true) }
                if (match != null) return Resolved.Found(match)
            }
            val createType = rule.autoCreate
                ?: return Resolved.Invalid("${field}_name", AppTexts.string(R.string.demo_account_name_not_found, cleanName))
            return Resolved.Create(cleanName, createType)
        }
        if (rule.required) {
            val message = AppTexts.string(if (isSource) R.string.demo_source_missing else R.string.demo_destination_missing)
            return Resolved.Invalid("${field}_id", message)
        }
        return Resolved.Create(DEMO_CASH_ACCOUNT_NAME, AccountType.CASH)
    }

    /** Builds the group from a validated draft, creating missing accounts, categories and tags. */
    private fun materialize(
        groupId: String,
        draft: TransactionDraft,
        plans: List<SplitPlan>,
        existing: TransactionGroup?,
    ): TransactionGroup {
        val previousSplits = existing?.splits.orEmpty().associateBy { it.journalId }
        val reusedJournalIds = HashSet<String>()
        val isWithdrawal = draft.type == TransactionType.WITHDRAWAL
        val splits = draft.splits.mapIndexed { index, split ->
            val plan = plans[index]
            val source = accountFor(plan.source, plan.currency)
            val destination = accountFor(plan.destination, plan.currency)
            val previous = split.journalId?.let { previousSplits[it] }?.takeIf { reusedJournalIds.add(it.journalId) }
            val category = split.categoryName?.trim()?.takeIf { it.isNotEmpty() }?.let { categoryNamed(it) }
            val budget = if (isWithdrawal) {
                split.budgetId?.trim()?.takeIf { it.isNotEmpty() }?.let { findBudget(it) }
            } else {
                null
            }
            val subscription = if (isWithdrawal) {
                split.subscriptionId?.trim()?.takeIf { it.isNotEmpty() }?.let { findSubscription(it) }
            } else {
                null
            }
            val tagNames = split.tags.map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .map { tagNamed(it).name }
            TransactionSplit(
                journalId = previous?.journalId ?: nextId(KIND_JOURNAL),
                type = draft.type,
                date = split.date,
                amount = plan.amount,
                currency = plan.currency,
                foreignAmount = plan.foreignAmount,
                foreignCurrency = plan.foreignCurrency,
                description = split.description.trim(),
                sourceId = source.id,
                sourceName = source.name,
                sourceType = source.displayType(),
                destinationId = destination.id,
                destinationName = destination.name,
                destinationType = destination.displayType(),
                categoryId = category?.id,
                categoryName = category?.name,
                budgetId = budget?.id,
                budgetName = budget?.name,
                subscriptionId = subscription?.id,
                subscriptionName = subscription?.name,
                tags = tagNames,
                notes = split.notes?.trim()?.takeIf { it.isNotEmpty() },
                reconciled = previous?.reconciled ?: split.reconciled,
                hasAttachments = previous?.hasAttachments ?: false,
                order = index,
                externalId = split.externalId?.trim()?.takeIf { it.isNotEmpty() } ?: previous?.externalId,
            )
        }
        return TransactionGroup(id = groupId, title = draft.groupTitle?.trim()?.takeIf { it.isNotEmpty() }, splits = splits)
    }

    private fun accountFor(resolved: Resolved, currency: Currency): DemoAccount = when (resolved) {
        is Resolved.Found -> resolved.account
        is Resolved.Create ->
            accounts.firstOrNull {
                // One cash account, whatever the UI language (its name) was when it was created.
                it.type == resolved.type && (it.type == AccountType.CASH || it.name.equals(resolved.name, ignoreCase = true))
            } ?: addAccount(name = resolved.name, type = resolved.type, currency = currency)
        is Resolved.Invalid -> throw IllegalStateException(resolved.message)
    }

    fun categoryNamed(name: String): DemoCategory =
        categories.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: addCategory(name)

    fun tagNamed(name: String): Tag = tags.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: addTag(name)

    /** The account of [type] with this name (ignoring case), created in [currency] when missing. */
    fun accountNamed(name: String, type: AccountType, currency: Currency = primary): DemoAccount =
        accounts.firstOrNull { it.type == type && it.name.equals(name, ignoreCase = true) }
            ?: addAccount(name = name, type = type, currency = if (type == AccountType.ASSET) currency else primary)

    // ---------------------------------------------------------------------------------------------------------------
    // Dashboard

    /** Firefly III signs: spent negative, earned positive, bills paid positive, bills unpaid negative. */
    fun summary(start: LocalDate, end: LocalDate): Summary = index.memo(listOf("summary", start, end)) { computeSummary(start, end) }

    private fun computeSummary(start: LocalDate, end: LocalDate): Summary {
        val spent = LinkedHashMap<Currency, BigDecimal>()
        val earned = LinkedHashMap<Currency, BigDecimal>()
        val billsPaid = LinkedHashMap<Currency, BigDecimal>()
        val billsUnpaid = LinkedHashMap<Currency, BigDecimal>()
        val budgetedSpent = LinkedHashMap<Currency, BigDecimal>()
        val budgeted = LinkedHashMap<Currency, BigDecimal>()
        val netWorth = LinkedHashMap<Currency, BigDecimal>()

        val paidCount = HashMap<String, Int>()
        for (ref in index.splitsIn(start, end)) {
            val split = ref.split
            when (split.type) {
                TransactionType.WITHDRAWAL -> {
                    spent.add(split.currency, split.amount.negate())
                    val subscriptionId = split.subscriptionId
                    if (subscriptionId != null) {
                        billsPaid.add(split.currency, split.amount)
                        paidCount[subscriptionId] = (paidCount[subscriptionId] ?: 0) + 1
                    }
                    if (split.budgetId != null) budgetedSpent.add(split.currency, split.amount)
                }
                TransactionType.DEPOSIT -> earned.add(split.currency, split.amount)
                else -> Unit
            }
        }
        val balance = LinkedHashMap<Currency, BigDecimal>()
        earned.forEach { (currency, amount) -> balance.add(currency, amount) }
        spent.forEach { (currency, amount) -> balance.add(currency, amount) }

        for (subscription in subscriptions) {
            if (!subscription.active) continue
            val expected = subscription.payDates(start, end).size
            val missing = expected - (paidCount[subscription.id] ?: 0)
            if (missing > 0) {
                val average = (subscription.amountMin + subscription.amountMax).divide(BigDecimal(2))
                billsUnpaid.add(subscription.currency, average.multiply(BigDecimal(missing)).negate())
            }
        }

        for (budget in budgets) {
            for (limit in limitsFor(budget, start, end)) budgeted.add(limit.currency, limit.amount)
        }
        val leftToSpend = LinkedHashMap<Currency, BigDecimal>()
        budgeted.forEach { (currency, amount) -> leftToSpend.add(currency, amount) }
        budgetedSpent.forEach { (currency, amount) -> leftToSpend.add(currency, amount.negate()) }

        for (account in accounts) {
            val counts = account.type == AccountType.ASSET || account.type == AccountType.LIABILITY
            if (counts && account.active && account.includeInNetWorth) {
                netWorth.add(account.currency, balanceOf(account, end))
            }
        }

        return Summary(
            balance = moneyList(balance),
            spent = moneyList(spent),
            earned = moneyList(earned),
            billsPaid = moneyList(billsPaid),
            billsUnpaid = moneyList(billsUnpaid),
            // Without budgets there is nothing "left to spend", also not a zero (see Summary).
            leftToSpend = if (budgets.isEmpty()) emptyList() else moneyList(leftToSpend),
            netWorth = moneyList(netWorth),
        )
    }

    private fun MutableMap<Currency, BigDecimal>.add(currency: Currency, amount: BigDecimal) {
        this[currency] = (this[currency] ?: BigDecimal.ZERO) + amount
    }

    /** The primary currency always, other currencies when their amount is not zero. */
    private fun moneyList(values: Map<Currency, BigDecimal>): List<Money> {
        val result = mutableListOf(Money((values[primary] ?: BigDecimal.ZERO).money(), primary))
        for ((currency, amount) in values) {
            if (currency.code != primary.code && amount.signum() != 0) result += Money(amount.money(), currency)
        }
        return result
    }

    /** Positive amounts per currency, only non-zero entries. */
    private fun nonZeroMoney(values: Map<Currency, BigDecimal>): List<Money> =
        values.filter { it.value.signum() != 0 }.map { Money(it.value.money(), it.key) }

    /**
     * One series per account (id = account id), the balance at the end of each bucket, dated by the bucket start.
     * [accountIds] null = all active asset accounts; otherwise exactly those accounts, in that order.
     */
    fun balanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>?,
    ): List<ChartSeries> = index.memo(listOf("balanceHistory", start, end, period, accountIds)) {
        val buckets = demoBuckets(start, end, period)
        val selected = if (accountIds == null) {
            accounts.filter { it.type == AccountType.ASSET && it.active }.sortedWith(accountOrder)
        } else {
            accountIds.distinct().mapNotNull { findAccount(it) }
        }
        selected.map { account ->
            ChartSeries(
                label = account.name,
                currency = account.currency,
                points = buckets.map { bucket -> ChartPoint(date = bucket.start, value = balanceOf(account, bucket.end)) },
                id = account.id,
            )
        }
    }

    /**
     * Withdrawals and deposits in the primary currency; transfers are left out. Amounts without an exchange rate stay
     * in their own currency, as further "earned"/"spent" pairs (see FireflyRepository.incomeExpenseHistory).
     */
    fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> =
        index.memo(listOf("incomeExpense", start, end, period)) { computeIncomeExpense(start, end, period) }

    private fun computeIncomeExpense(start: LocalDate, end: LocalDate, period: ChartPeriod): List<ChartSeries> {
        class Totals(size: Int) {
            val earned = MutableList(size) { BigDecimal.ZERO }
            val spent = MutableList(size) { BigDecimal.ZERO }
            val sum: BigDecimal get() = (earned + spent).fold(BigDecimal.ZERO) { total, value -> total + value }
        }

        val buckets = demoBuckets(start, end, period)
        val byCurrency = HashMap<String, Totals>()
        val used = HashMap<String, Currency>()
        for (ref in index.splitsIn(start, end)) {
            val split = ref.split
            if (split.type != TransactionType.WITHDRAWAL && split.type != TransactionType.DEPOSIT) continue
            val position = buckets.indexOfDate(split.date.toLocalDate())
            if (position < 0) continue
            val money = inPrimary(split)
            used[money.currency.code] = money.currency
            val totals = byCurrency.getOrPut(money.currency.code) { Totals(buckets.size) }
            val side = if (split.type == TransactionType.WITHDRAWAL) totals.spent else totals.earned
            side[position] = side[position] + money.amount
        }
        // The main pair: the primary currency when there is anything in it, else the one with the largest totals.
        val main = when {
            byCurrency.isEmpty() || primary.code in byCurrency -> primary.code
            else -> byCurrency.maxBy { it.value.sum }.key
        }
        val codes = listOf(main) + byCurrency.keys.filter { it != main }.sorted()
        return codes.flatMap { code ->
            val currency = used[code] ?: primary
            val totals = byCurrency[code] ?: Totals(buckets.size)
            listOf("earned" to totals.earned, "spent" to totals.spent).map { (label, values) ->
                ChartSeries(
                    label = label,
                    currency = currency,
                    points = buckets.mapIndexed { i, bucket -> ChartPoint(bucket.start, values[i].money()) },
                )
            }
        }
    }

    /**
     * Amount of [split] in the primary currency (its foreign amount if that is in the primary currency), or in its
     * own currency when there is no exchange rate.
     */
    private fun inPrimary(split: TransactionSplit): Money {
        if (split.currency.code == primary.code) return Money(split.amount, primary)
        val foreign = split.foreignAmount
        if (foreign != null && split.foreignCurrency?.code == primary.code) return Money(foreign, primary)
        val converted = currencies.convert(split.amount, split.currency, primary) ?: return Money(split.amount, split.currency)
        return Money(converted, primary)
    }

    /** Withdrawals per category (and currency without an exchange rate), largest first; uncategorised as "Bez kategorie". */
    fun expensesByCategory(start: LocalDate, end: LocalDate): List<NamedAmount> = index.memo(listOf("byCategory", start, end)) {
        namedAmounts(start, end) { it.categoryId to (it.categoryName ?: DEMO_NO_CATEGORY) }
    }

    /** Withdrawals per budget, like [expensesByCategory]; spending without a budget is left out. */
    fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount> = index.memo(listOf("byBudget", start, end)) {
        namedAmounts(start, end) { split -> split.budgetId?.let { it to (split.budgetName ?: it) } }
    }

    /** Withdrawals summed by the (id, name) of [keyOf], null = left out. */
    private fun namedAmounts(
        start: LocalDate,
        end: LocalDate,
        keyOf: (TransactionSplit) -> Pair<String?, String>?,
    ): List<NamedAmount> {
        val totals = LinkedHashMap<Pair<String?, String>, NamedAmount>()
        for (split in splitsIn(start, end)) {
            if (split.type != TransactionType.WITHDRAWAL) continue
            val (id, name) = keyOf(split) ?: continue
            val money = inPrimary(split)
            val key = id to money.currency.code
            val sum = (totals[key]?.amount ?: BigDecimal.ZERO) + money.amount
            totals[key] = NamedAmount(id = id, name = name, amount = sum, currency = money.currency)
        }
        return totals.values.filter { it.amount.signum() > 0 }
            .map { it.copy(amount = it.amount.money()) }
            .sortedWith(compareBy<NamedAmount> { it.currency.code != primary.code }.thenByDescending { it.amount })
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Budgets, categories, piggy banks, subscriptions, tags

    fun budgetList(start: LocalDate, end: LocalDate): List<Budget> = index.memo(listOf("budgets", start, end)) {
        budgets.sortedBy { it.order }.map { budget -> toDomain(budget, start, end) }
    }

    fun toDomain(budget: DemoBudget, start: LocalDate, end: LocalDate): Budget {
        val spent = index.budgetSpentByCurrency(budget.id, start, end)
            .map { (code, amount) -> Money(amount.money(), currencies.byCode(code) ?: primary) }
            .sortedWith(compareBy<Money> { it.currency.code != primary.code }.thenBy { it.currency.code })
        val auto = budget.autoType != AutoBudgetType.NONE
        return Budget(
            id = budget.id,
            name = budget.name,
            active = budget.active,
            spent = spent,
            limits = limitsFor(budget, start, end),
            autoBudgetType = if (auto) budget.autoType.apiValue else null,
            autoBudgetAmount = if (auto) budget.autoAmount else null,
            autoBudgetPeriod = if (auto) budget.autoPeriod.apiValue else null,
            notes = budget.notes,
            order = budget.order,
            autoBudgetCurrencyCode = if (auto) budget.autoCurrency.code else null,
        )
    }

    /**
     * Limits of [budget] overlapping [start]..[end], each with its own spent amount: the explicit ones plus, for an
     * active auto-budget, one generated limit per period from [DemoBudget.autoFrom] on (except where an explicit limit
     * has the same dates or the generated one was deleted). Sorted by start date.
     */
    fun limitsFor(budget: DemoBudget, start: LocalDate, end: LocalDate): List<BudgetLimit> {
        if (end.isBefore(start)) return emptyList()
        val explicit = budgetLimits.filter { it.budgetId == budget.id }
        val result = explicit.filter { !it.end.isBefore(start) && !it.start.isAfter(end) }.toMutableList()
        result += generatedLimits(budget, start, end, explicit)
        return result.sortedWith(compareBy<DemoBudgetLimit> { it.start }.thenBy { it.currency.code })
            .map { toDomain(it) }
    }

    fun toDomain(limit: DemoBudgetLimit): BudgetLimit = BudgetLimit(
        id = limit.id,
        budgetId = limit.budgetId,
        start = limit.start,
        end = limit.end,
        amount = limit.amount,
        currency = limit.currency,
        spent = index.budgetSpent(limit.budgetId, limit.currency, limit.start, limit.end).money(),
        period = BudgetPeriod.entries
            .firstOrNull { it.startOf(limit.start) == limit.start && it.next(limit.start).minusDays(1) == limit.end }
            ?.apiValue,
    )

    /** Key of a generated auto-budget limit in [suppressedAutoLimits]. */
    fun autoLimitKey(budgetId: String, start: LocalDate, end: LocalDate): String = "$budgetId|$start|$end"

    /** Id of a generated limit: budget id followed by the start date (yyyyMMdd); explicit limits use short ids. */
    fun generatedLimitId(budgetId: String, start: LocalDate): String =
        budgetId + (start.year * 10_000 + start.monthValue * 100 + start.dayOfMonth).toString().padStart(8, '0')

    /** Generated (not stored) auto-budget limits of the periods overlapping [start]..[end]. */
    fun generatedLimits(
        budget: DemoBudget,
        start: LocalDate,
        end: LocalDate,
        explicit: List<DemoBudgetLimit> = budgetLimits.filter { it.budgetId == budget.id },
    ): List<DemoBudgetLimit> {
        val from = budget.autoFrom ?: return emptyList()
        if (budget.autoType == AutoBudgetType.NONE || !budget.active || budget.autoAmount == null) return emptyList()
        if (end.isBefore(from)) return emptyList()
        val period = budget.autoPeriod
        val taken = explicit.mapTo(HashSet()) { it.start to it.end }
        val result = ArrayList<DemoBudgetLimit>()
        var periodStart = period.startOf(if (start.isBefore(from)) from else start)
        if (periodStart.isBefore(from)) periodStart = period.next(periodStart)
        var guard = 0
        while (!periodStart.isAfter(end) && guard++ < MAX_GENERATED_LIMITS) {
            val periodEnd = period.next(periodStart).minusDays(1)
            if ((periodStart to periodEnd) !in taken && autoLimitKey(budget.id, periodStart, periodEnd) !in suppressedAutoLimits) {
                result += DemoBudgetLimit(
                    id = generatedLimitId(budget.id, periodStart),
                    budgetId = budget.id,
                    start = periodStart,
                    end = periodEnd,
                    amount = autoLimitAmount(budget, periodStart, explicit),
                    currency = budget.autoCurrency,
                )
            }
            periodStart = period.next(periodStart)
        }
        return result
    }

    /**
     * Amount the auto-budget gives the period starting at [periodStart]: "reset" = the amount; "rollover" adds what
     * was left of the previous period; "adjusted" = previous limit + amount - previous spending (at least 1).
     */
    private fun autoLimitAmount(budget: DemoBudget, periodStart: LocalDate, explicit: List<DemoBudgetLimit>): BigDecimal {
        val amount = budget.autoAmount ?: return ZERO_MONEY
        val from = budget.autoFrom ?: return amount
        if (budget.autoType == AutoBudgetType.RESET || budget.autoType == AutoBudgetType.NONE) return amount
        val period = budget.autoPeriod
        var current = from
        var limit: BigDecimal = amount
        var guard = 0
        while (current.isBefore(periodStart) && guard++ < MAX_GENERATED_LIMITS) {
            val currentEnd = period.next(current).minusDays(1)
            val actual = explicit.firstOrNull {
                it.start == current && it.end == currentEnd && it.currency.code == budget.autoCurrency.code
            }?.amount ?: limit.takeIf { autoLimitKey(budget.id, current, currentEnd) !in suppressedAutoLimits }
            val spent = index.budgetSpent(budget.id, budget.autoCurrency, current, currentEnd)
            limit = when {
                actual == null -> amount
                budget.autoType == AutoBudgetType.ROLLOVER -> {
                    val left = actual - spent
                    if (left.signum() > 0) amount + left else amount
                }
                else -> {
                    val adjusted = actual + amount - spent
                    if (adjusted.signum() > 0) adjusted else BigDecimal.ONE
                }
            }
            current = period.next(current)
        }
        return limit.money()
    }

    fun categoryList(start: LocalDate, end: LocalDate): List<Category> = index.memo(listOf("categories", start, end)) {
        val spentById = HashMap<String, LinkedHashMap<Currency, BigDecimal>>()
        val earnedById = HashMap<String, LinkedHashMap<Currency, BigDecimal>>()
        for (split in splitsIn(start, end)) {
            val categoryId = split.categoryId ?: continue
            when (split.type) {
                TransactionType.WITHDRAWAL -> spentById.getOrPut(categoryId) { LinkedHashMap() }.add(split.currency, split.amount)
                TransactionType.DEPOSIT -> earnedById.getOrPut(categoryId) { LinkedHashMap() }.add(split.currency, split.amount)
                else -> Unit
            }
        }
        categories.sortedWith { a, b -> collator.compare(a.name, b.name) }.map { category ->
            toDomain(
                category,
                spent = nonZeroMoney(spentById[category.id].orEmpty()),
                earned = nonZeroMoney(earnedById[category.id].orEmpty()),
            )
        }
    }

    fun toDomain(category: DemoCategory, spent: List<Money>, earned: List<Money>): Category {
        val group = findObjectGroup(category.groupId)
        return Category(
            id = category.id,
            name = category.name,
            spent = spent,
            earned = earned,
            notes = category.notes,
            groupId = group?.id,
            groupTitle = group?.title,
        )
    }

    fun piggyBankList(): List<PiggyBank> = piggyBanks.sortedBy { it.order }.map { toDomain(it) }

    fun toDomain(piggyBank: DemoPiggyBank): PiggyBank {
        val current = piggyBank.savedByAccount.values.fold(BigDecimal.ZERO) { sum, amount -> sum + amount }.money()
        val target = piggyBank.targetAmount
        val percentage = target?.takeIf { it.signum() > 0 }?.let {
            val raw = current.toDouble() / it.toDouble() * 100.0
            Math.round(raw.coerceIn(0.0, 100.0) * 100.0) / 100.0
        }
        val group = findObjectGroup(piggyBank.groupId)
        return PiggyBank(
            id = piggyBank.id,
            name = piggyBank.name,
            currency = piggyBank.currency,
            targetAmount = target,
            currentAmount = current,
            leftToSave = target?.let { (it - current).max(BigDecimal.ZERO).money() },
            percentage = percentage,
            startDate = piggyBank.startDate,
            targetDate = piggyBank.targetDate,
            accounts = piggyBank.savedByAccount.map { (accountId, amount) ->
                PiggyBankAccount(accountId = accountId, accountName = findAccount(accountId)?.name ?: "", currentAmount = amount)
            },
            groupTitle = group?.title,
            notes = piggyBank.notes,
            active = true,
            order = piggyBank.order,
            groupId = group?.id,
        )
    }

    /** Money of [account] not saved in any piggy bank, at the end of [today]. */
    fun freeAmount(account: DemoAccount, today: LocalDate, exceptPiggyBankId: String? = null): BigDecimal {
        val reserved = piggyBanks.filter { it.id != exceptPiggyBankId }
            .fold(BigDecimal.ZERO) { sum, piggy -> sum + (piggy.savedByAccount[account.id] ?: BigDecimal.ZERO) }
        return balanceOf(account, today) - reserved
    }

    fun changePiggyBankAmount(piggyBankId: String, accountId: String, delta: BigDecimal, today: LocalDate): PiggyBank {
        val position = piggyBanks.indexOfFirst { it.id == piggyBankId }
        if (position < 0) throw FireflyException.NotFound(AppTexts.string(R.string.demo_piggy_bank_not_found, piggyBankId))
        val piggyBank = piggyBanks[position]
        val account = requireAccount(accountId)
        val currency = piggyBank.currency
        val saved = piggyBank.savedByAccount[account.id] ?: throw validation(
            "accounts",
            AppTexts.string(R.string.demo_piggy_not_linked, piggyBank.name, account.name),
        )
        val change = delta.money()
        val newSaved = saved + change
        val newTotal = piggyBank.savedByAccount.values.fold(BigDecimal.ZERO) { sum, amount -> sum + amount } + change
        if (newSaved.signum() < 0) {
            throw validation(
                "amount",
                AppTexts.string(R.string.demo_piggy_remove_too_much, formatDemoMoney(saved, currency)),
            )
        }
        val target = piggyBank.targetAmount
        if (target != null && target.signum() > 0 && newTotal > target) {
            val left = (target - (newTotal - change)).max(BigDecimal.ZERO)
            throw validation(
                "amount",
                AppTexts.string(R.string.demo_piggy_over_target, formatDemoMoney(left, currency)),
            )
        }
        if (change.signum() > 0) {
            val free = freeAmount(account, today)
            if (change > free) {
                throw validation(
                    "amount",
                    AppTexts.string(
                        R.string.demo_piggy_not_enough_free,
                        account.name,
                        formatDemoMoney(free.max(BigDecimal.ZERO), account.currency),
                    ),
                )
            }
        }
        val updated = piggyBank.copy(
            savedByAccount = LinkedHashMap(piggyBank.savedByAccount).apply { put(account.id, newSaved.money()) },
        )
        piggyBanks[position] = updated
        invalidate()
        return toDomain(updated)
    }

    fun validation(field: String, message: String) =
        FireflyException.Validation(message = message, fieldErrors = mapOf(field to listOf(message)))

    fun subscriptionList(start: LocalDate, end: LocalDate, today: LocalDate): List<Subscription> =
        index.memo(listOf("subscriptions", start, end, today)) {
            subscriptions.sortedWith { a, b -> collator.compare(a.name, b.name) }.map { toDomain(it, start, end, today) }
        }

    fun toDomain(subscription: DemoSubscription, start: LocalDate, end: LocalDate, today: LocalDate): Subscription {
        val matched = index.subscriptionMatches[subscription.id].orEmpty()
        val paidDates = matched
            .filter { inRange(it.split.date.toLocalDate(), start, end) }
            .sortedBy { it.split.date.toInstant() }
            .map {
                PaidDate(transactionGroupId = it.group.id, transactionJournalId = it.split.journalId, date = it.split.date.toLocalDate())
            }
        val group = findObjectGroup(subscription.groupId)
        return Subscription(
            id = subscription.id,
            name = subscription.name,
            currency = subscription.currency,
            amountMin = subscription.amountMin,
            amountMax = subscription.amountMax,
            date = subscription.date,
            endDate = subscription.endDate,
            repeatFrequency = subscription.repeatFrequency,
            skip = subscription.skip,
            active = subscription.active,
            payDates = subscription.payDates(start, end),
            paidDates = paidDates,
            nextExpectedMatch = subscription.nextExpectedMatch(today, matched.map { it.split.date.toLocalDate() }),
            notes = subscription.notes,
            groupTitle = group?.title,
            groupId = group?.id,
        )
    }

    fun tagList(): List<Tag> = tags.sortedWith { a, b -> collator.compare(a.name, b.name) }

    // ---------------------------------------------------------------------------------------------------------------
    // Autocomplete

    fun autocompleteAccounts(query: String, types: List<String>, today: LocalDate): List<AccountSuggestion> {
        val needle = query.trim()
        val wanted = types.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return accounts.asSequence()
            .filter { it.active }
            .filter { wanted.isEmpty() || it.displayType().lowercase() in wanted }
            .filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
            .sortedWith(accountOrder)
            .take(DEMO_AUTOCOMPLETE_LIMIT)
            .map { account ->
                val withBalance = account.type == AccountType.ASSET || account.type == AccountType.LIABILITY
                AccountSuggestion(
                    id = account.id,
                    name = account.name,
                    nameWithBalance = if (withBalance) {
                        "${account.name} (${formatDemoMoney(balanceOf(account, today), account.currency)})"
                    } else {
                        account.name
                    },
                    type = account.displayType(),
                    currency = account.currency,
                )
            }
            .toList()
    }

    fun autocompleteCategories(query: String): List<Suggestion> =
        categories.sortedWith { a, b -> collator.compare(a.name, b.name) }
            .filter { it.name.contains(query.trim(), ignoreCase = true) }
            .take(if (query.isBlank()) Int.MAX_VALUE else DEMO_AUTOCOMPLETE_LIMIT)
            .map { Suggestion(id = it.id, name = it.name) }

    fun autocompleteBudgets(query: String): List<Suggestion> =
        budgets.sortedBy { it.order }
            .filter { it.name.contains(query.trim(), ignoreCase = true) }
            .take(if (query.isBlank()) Int.MAX_VALUE else DEMO_AUTOCOMPLETE_LIMIT)
            .map { Suggestion(id = it.id, name = it.name) }

    fun autocompleteTags(query: String): List<Suggestion> =
        tagList()
            .filter { it.name.contains(query.trim(), ignoreCase = true) }
            .take(DEMO_AUTOCOMPLETE_LIMIT)
            .map { Suggestion(id = it.id, name = it.name) }

    /** Distinct descriptions of earlier transactions, newest first; the id is the transaction group id. */
    fun autocompleteDescriptions(query: String): List<Suggestion> {
        val needle = query.trim()
        return index.newestFirst.asSequence()
            .flatMap { group -> group.splits.asSequence().map { group.id to it.description } }
            .filter { (_, description) -> needle.isEmpty() || description.contains(needle, ignoreCase = true) }
            .distinctBy { (_, description) -> description.lowercase() }
            .take(DEMO_AUTOCOMPLETE_LIMIT)
            .map { (groupId, description) -> Suggestion(id = groupId, name = description) }
            .toList()
    }

    companion object {
        private val OWN_ACCOUNTS = setOf(AccountType.ASSET, AccountType.LIABILITY)

        const val KIND_ACCOUNT = "account"
        const val KIND_CATEGORY = "category"
        const val KIND_BUDGET = "budget"
        const val KIND_BUDGET_LIMIT = "budget_limit"
        const val KIND_PIGGY_BANK = "piggy_bank"
        const val KIND_SUBSCRIPTION = "subscription"
        const val KIND_TAG = "tag"
        const val KIND_GROUP = "transaction_group"
        const val KIND_JOURNAL = "transaction_journal"
        const val KIND_LINK = "transaction_link"
        const val KIND_ATTACHMENT = "attachment"
        const val KIND_OBJECT_GROUP = "object_group"
        const val KIND_RULE_GROUP = "rule_group"
        const val KIND_RULE = "rule"
        const val KIND_RECURRENCE = "recurrence"
        const val KIND_REPETITION = "recurrence_repetition"
        const val KIND_RECURRENCE_TRANSACTION = "recurrence_transaction"

        /** Upper bound of generated budget periods per query (e.g. daily limits over several years). */
        private const val MAX_GENERATED_LIMITS = 5_000
    }
}
