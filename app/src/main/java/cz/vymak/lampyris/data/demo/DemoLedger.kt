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
import cz.vymak.lampyris.domain.model.SpentAndEarned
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
import cz.vymak.lampyris.domain.model.spentInPrimary
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Collator
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/**
 * In-memory "server" of the demo and of the offline mode (data/local): the data plus everything Firefly III would
 * compute from it. Not thread-safe; [LedgerFireflyRepository] guards it with a mutex.
 *
 * Balances are never stored: an account's balance is the sum of its transactions, the one of its opening balance
 * included (LedgerOpeningBalances.kt), plus its virtual balance. Derived data
 * (balances per day, budget spending, sorted lists) lives in [index], which is built on first use and dropped by
 * [invalidate] after every change, so reads stay cheap and always consistent.
 */
internal class DemoLedger(val currencies: LedgerCurrencies = DemoCurrencies) {

    val primary: Currency = currencies.primary

    /** The time and the zone of what is written; the repository that owns the ledger sets its own. */
    var clock: Clock = Clock.systemDefaultZone()

    val accounts = mutableListOf<DemoAccount>()
    val categories = mutableListOf<DemoCategory>()
    val budgets = mutableListOf<DemoBudget>()
    /** Every limit there is; those of automatic budgets come when their period begins (LedgerAutoLimits.kt). */
    val budgetLimits = mutableListOf<DemoBudgetLimit>()
    /**
     * Only in data of versions that did not store automatic limits yet: those the user had removed, as
     * [suppressedLimitKey], until the first [createDueLimits].
     */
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
     * Occurrence date of every group created by a recurrence, also after the group was moved to another day (the server
     * keeps it in journal meta), see DemoRecurrenceTrigger.kt. Only the seeded sample transactions have none.
     */
    val triggeredOccurrences = HashMap<String, LocalDate>()

    /**
     * When the splits of a transaction were entered and last changed, by group id; see [stamp]. Nothing for sample data
     * and for what was entered before the app kept these times: they cannot be made up later.
     */
    val groupTimes = HashMap<String, GroupTimes>()

    /** Links between transactions, by journal ids. Those of deleted journals go with [dropOrphans]. */
    val links = mutableListOf<TransactionLink>()

    /**
     * What the action `update_piggy` has done: a rule that runs again on the same split does not move its money twice.
     * Goes with the piggy bank and, by [dropOrphans], with the split.
     */
    val piggyEvents = LinkedHashSet<PiggyEvent>()

    /** Attachments of the offline mode (the demo keeps its own in memory). */
    val attachments = mutableListOf<LedgerAttachment>()

    /**
     * The last day whose [runDaily] is done, for the whole ledger; null in a new one, in data of the first offline
     * version and always in the demo. It is stored and backed up with the data, so a restored backup goes on from its own
     * time.
     */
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
        get() = cachedIndex ?: DemoIndex(this).also {
            cachedIndex = it
            indexBuilds++
        }

    /** How often [index] was built. Tests watch that a save does not need it: an import saves hundreds of transactions. */
    var indexBuilds = 0
        private set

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

    /** Removes links, attachments and [piggyEvents] whose transaction or split is gone, like the server does with the journal. */
    fun dropOrphans() {
        if (links.isEmpty() && attachments.isEmpty() && piggyEvents.isEmpty()) return
        val journals = groups.flatMapTo(HashSet()) { group -> group.splits.map { it.journalId } }
        links.removeAll { it.inwardJournalId !in journals || it.outwardJournalId !in journals }
        attachments.removeAll { it.attachment.journalId !in journals }
        piggyEvents.removeAll { it.journalId !in journals }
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

    /** A budget with a monthly auto-budget ("reset"); [createDueLimits] makes its limits from the month of [autoFrom] on. */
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
        AccountListType.ALL -> account.type !in SYSTEM_ACCOUNTS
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
            virtualBalance = account.virtualBalance ?: ZERO_MONEY,
            ownBalanceInPrimary = currencies.convert(balance - (account.virtualBalance ?: ZERO_MONEY), account.currency, primary),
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

    /**
     * Balance of [account] at the end of [date] (null = after all transactions) with its virtual balance, which
     * Firefly III counts into every balance on every day; only the net worth is without it ([ownBalanceOf]).
     */
    fun balanceOf(account: DemoAccount, date: LocalDate?): BigDecimal =
        (ownBalanceOf(account, date) + (account.virtualBalance ?: BigDecimal.ZERO)).money()

    /** [balanceOf] without the virtual balance: the money that is really there. */
    fun ownBalanceOf(account: DemoAccount, date: LocalDate?): BigDecimal {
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
        paginate(listed(index.newestFirst.filter { matchesType(it, type) }) { inRange(it.date.toLocalDate(), start, end) }, page)

    fun accountTransactions(accountId: String, page: Int, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
        requireAccount(accountId)
        val touching = listed(index.groupsByAccount[accountId].orEmpty()) { split ->
            (split.sourceId == accountId || split.destinationId == accountId) && inRange(split.date.toLocalDate(), start, end)
        }
        return paginate(touching, page)
    }

    fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup> {
        if (findBudget(budgetId) == null) throw FireflyException.NotFound(AppTexts.string(R.string.demo_budget_not_found, budgetId))
        val spent = listed(index.newestFirst.filter(::isOrdinary)) { split ->
            split.budgetId == budgetId && inRange(split.date.toLocalDate(), start, end)
        }
        return paginate(spent, page)
    }

    fun categoryTransactions(categoryId: String, page: Int, start: LocalDate, end: LocalDate): Page<TransactionGroup> {
        if (findCategory(categoryId) == null) throw FireflyException.NotFound(AppTexts.string(R.string.demo_category_not_found, categoryId))
        val inCategory = listed(index.newestFirst.filter(::isOrdinary)) { split ->
            split.categoryId == categoryId && inRange(split.date.toLocalDate(), start, end)
        }
        return paginate(inCategory, page)
    }

    /**
     * What a list of the server has of [groups] (newest first): the transactions with a split that [fits], and of split
     * ones only these splits, because only they belong to the category, the day or the account. So a list adds up to the
     * figure it was opened from. Whoever edits a transaction reads it whole by its id ([transaction]).
     */
    inline fun listed(groups: List<TransactionGroup>, fits: (TransactionSplit) -> Boolean): List<TransactionGroup> {
        var moved = false
        val result = groups.mapNotNull { group ->
            val found = group.splits.filter(fits)
            when (found.size) {
                0 -> null
                group.splits.size -> group
                // Its first split gives a transaction its day, and a rule may have moved one alone to another day.
                else -> group.copy(splits = found).also { if (it.date != group.date) moved = true }
            }
        }
        return if (moved) sortedNewestFirst(result) else result
    }

    private fun matchesType(group: TransactionGroup, type: TransactionListType): Boolean = when (type) {
        TransactionListType.ALL -> isOrdinary(group)
        TransactionListType.WITHDRAWAL -> group.type == TransactionType.WITHDRAWAL
        TransactionListType.DEPOSIT -> group.type == TransactionType.DEPOSIT
        TransactionListType.TRANSFER -> group.type == TransactionType.TRANSFER
    }

    /**
     * Withdrawals, deposits and transfers: what the server lists by default (also for a category, a tag or a budget).
     * Opening balances and reconciliations are only in the list of their account and in the search.
     */
    fun isOrdinary(group: TransactionGroup): Boolean =
        group.type != TransactionType.RECONCILIATION && group.type != TransactionType.OPENING_BALANCE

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
            newestFirstItems.subList(from.toInt(), minOf(from.toInt() + DEMO_PAGE_SIZE, size)).map { converted(it) }
        }
        return Page(items = pageItems, currentPage = current, totalPages = totalPages, total = size)
    }

    /** [group] with what its splits in other currencies count for in the charts. */
    private fun converted(group: TransactionGroup): TransactionGroup {
        if (!currencies.converts || group.splits.all { it.currency.code == primary.code }) return group
        return group.copy(splits = group.splits.map { if (it.currency.code == primary.code) it else it.copy(inPrimary = inPrimary(it)) })
    }

    private fun splitsIn(start: LocalDate, end: LocalDate): List<TransactionSplit> =
        index.splitsIn(start, end).map { it.split }

    // ---------------------------------------------------------------------------------------------------------------
    // Writes

    fun createGroup(draft: TransactionDraft): TransactionGroup {
        val plans = plan(draft)
        val group = materialize(nextId(KIND_GROUP), draft, plans, existing = null)
        groups += group
        stamp(null, group)
        invalidate()
        return group
    }

    /**
     * Seeding fast path: stores a generated sample transaction without validating it (its accounts are given by id and
     * exist, it is valid by construction). The result is exactly what [createGroup] would store, but without the time
     * it was entered at.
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
        val existing = groups[index]
        val group = if (existing.type == TransactionType.OPENING_BALANCE) {
            // Its accounts, its journal and its type always stay.
            val plans = planOpeningBalance(existing, draft)
            val own = draft.copy(groupTitle = null, splits = draft.splits.map { it.copy(journalId = existing.first.journalId) })
            materialize(id, own, plans, existing)
        } else {
            materialize(id, draft, plan(draft), existing)
        }
        groups[index] = group
        stamp(existing, group)
        invalidate()
        return group
    }

    fun deleteGroup(id: String) {
        if (groups.none { it.id == id }) throw FireflyException.NotFound(AppTexts.string(R.string.demo_transaction_not_found, id))
        removeGroups(setOf(id))
    }

    /**
     * Removes the groups [ids] with everything the ledger keeps about them; every deletion of a transaction ends here.
     * An opening balance takes its hidden counterpart account along. Links and attachments go with [dropOrphans].
     */
    fun removeGroups(ids: Set<String>) {
        val counterparts = HashSet<String>()
        groups.removeAll { group ->
            val doomed = group.id in ids
            if (doomed && group.type == TransactionType.OPENING_BALANCE) {
                group.splits.forEach { split -> counterparts += listOfNotNull(split.sourceId, split.destinationId) }
            }
            doomed
        }
        if (counterparts.isNotEmpty()) accounts.removeAll { it.type == AccountType.INITIAL_BALANCE && it.id in counterparts }
        recurrenceOfGroup.keys.removeAll(ids)
        triggeredOccurrences.keys.removeAll(ids)
        groupTimes.keys.removeAll(ids)
        invalidate()
    }

    /** Replaces the group with the same id, or removes it when [replacement] has no splits left. */
    fun replaceGroup(replacement: TransactionGroup) {
        val position = groups.indexOfFirst { it.id == replacement.id }
        if (position < 0) return
        if (replacement.splits.isEmpty()) {
            removeGroups(setOf(replacement.id))
            return
        }
        stamp(groups[position], replacement)
        groups[position] = replacement
        invalidate()
    }

    /**
     * Notes the present time for the splits of [group] that are new or differ from [previous] (the group as it was,
     * null for a new one). Everything that writes a transaction calls it, so that rules can ask for these times;
     * renaming an account, a category, ... is no change of the transaction ([rewriteSplits]).
     */
    fun stamp(previous: TransactionGroup?, group: TransactionGroup) {
        val now = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        val known = groupTimes[group.id]?.journals.orEmpty()
        val before = previous?.splits.orEmpty().associateBy { it.journalId }
        val journals = LinkedHashMap<String, JournalTimes>()
        for (split in group.splits) {
            val old = before[split.journalId]
            val times = known[split.journalId]
            when {
                old == null -> journals[split.journalId] = JournalTimes(created = now, changed = now)
                // An attachment is no part of the split itself.
                old.copy(hasAttachments = split.hasAttachments) != split ->
                    journals[split.journalId] = JournalTimes(created = times?.created, changed = now)
                times != null -> journals[split.journalId] = times
            }
        }
        if (journals.isEmpty()) groupTimes.remove(group.id) else if (journals != known) groupTimes[group.id] = GroupTimes(journals)
    }

    /**
     * Applies [transform] to every split and stores the groups whose splits changed. For names and references that
     * follow another object; it does not count as a change of the transactions.
     */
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

    /** The account types [allowedPair] accepts on one side, in the order in which a name is looked up. */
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
        TransactionType.TRANSFER ->
            SideRule(listOf(AccountType.ASSET, AccountType.LIABILITY), autoCreate = null, required = true)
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

    /**
     * [plan] for an edit of the opening balance [existing]. The app's editor offers it like for every transaction, but
     * as on the server only the date, the amount and the description (and notes, tags, category) can change.
     */
    private fun planOpeningBalance(existing: TransactionGroup, draft: TransactionDraft): List<SplitPlan> {
        val errors = Errors()
        if (draft.type != TransactionType.OPENING_BALANCE || draft.splits.size != 1) {
            errors.add("transactions.0.type", AppTexts.string(R.string.demo_transaction_type_unsupported))
        }
        errors.throwIfAny()
        val amount = checkTextAndAmount("transactions.0", draft.splits.single(), errors)
        errors.throwIfAny()
        val stored = existing.first
        return listOf(
            SplitPlan(
                source = Resolved.Found(requireAccount(stored.sourceId.orEmpty())),
                destination = Resolved.Found(requireAccount(stored.destinationId.orEmpty())),
                amount = amount,
                currency = stored.currency,
                foreignAmount = null,
                foreignCurrency = null,
            ),
        )
    }

    private fun Resolved.key(): String? = when (val resolved = this) {
        is Resolved.Found -> "id:${resolved.account.id}"
        is Resolved.Create -> "new:${resolved.type}:${resolved.name.lowercase()}"
        is Resolved.Invalid -> null
    }

    private fun Resolved.type(): AccountType? = when (val resolved = this) {
        is Resolved.Found -> resolved.account.type
        is Resolved.Create -> resolved.type
        is Resolved.Invalid -> null
    }

    /** Checks what every kind of transaction needs and returns the amount. */
    private fun checkTextAndAmount(prefix: String, split: SplitDraft, errors: Errors): BigDecimal {
        val description = split.description.trim()
        if (description.isEmpty()) {
            errors.add("$prefix.description", AppTexts.string(R.string.demo_description_missing))
        } else if (description.length > 1000) {
            errors.add("$prefix.description", AppTexts.string(R.string.demo_description_too_long, 1000))
        }

        val amount = split.amount.money()
        if (amount.signum() <= 0) errors.add("$prefix.amount", AppTexts.string(R.string.demo_amount_not_positive))
        return amount
    }

    private fun planSplit(index: Int, type: TransactionType, split: SplitDraft, errors: Errors): SplitPlan {
        val prefix = "transactions.$index"
        var amount = checkTextAndAmount(prefix, split, errors)
        val (source, destination) = resolveSides(index, type, split)
        if (source is Resolved.Invalid) errors.add(source.field, source.message)
        if (destination is Resolved.Invalid) errors.add(destination.field, destination.message)
        val sourceAccount = (source as? Resolved.Found)?.account
        val destinationAccount = (destination as? Resolved.Found)?.account
        if (sourceAccount != null && sourceAccount.id == destinationAccount?.id) {
            errors.add("$prefix.destination_id", AppTexts.string(R.string.demo_accounts_must_differ))
        } else if (destinationAccount != null && source.type()?.let { allowedPair(type, it, destinationAccount.type) } == false) {
            errors.add("$prefix.destination_id", AppTexts.string(R.string.demo_account_not_destination, destinationAccount.name))
        }

        // The transaction currency is the currency of "our" account; the other side may use a foreign amount.
        val ownAccount = if (type == TransactionType.DEPOSIT) destinationAccount else sourceAccount
        val currency = ownAccount?.currency ?: primary

        var foreignAmount: BigDecimal? = null
        var foreignCurrency: Currency? = null
        var requestedForeign = split.foreignAmount
        var code = split.foreignCurrencyCode.clean()
        val borrowedIn = sourceAccount?.currency?.takeIf { type == TransactionType.DEPOSIT && sourceAccount.type == AccountType.LIABILITY }
        if (requestedForeign != null && requestedForeign.signum() > 0 &&
            borrowedIn != null && borrowedIn.code != currency.code && currency.code.equals(code, ignoreCase = true)
        ) {
            // Money borrowed in another currency the way a server wants it: the amount in the currency of the liability,
            // ours is the foreign one.
            amount = requestedForeign.money()
            requestedForeign = split.amount
            code = borrowedIn.code
        }
        if (requestedForeign != null) {
            val requestedCurrency = if (code != null) {
                currencies.foreignByCode(code)
            } else {
                destinationAccount?.currency?.takeIf { type == TransactionType.TRANSFER }
            }
            // A dinar has three decimals: the ledger's two would lose the last one.
            val requestedAmount = requestedForeign.setScale(maxOf(2, requestedCurrency?.decimals ?: 2), RoundingMode.HALF_UP)
            if (requestedAmount.signum() <= 0) {
                errors.add("$prefix.foreign_amount", AppTexts.string(R.string.demo_foreign_amount_not_positive))
            } else if (requestedCurrency == null && code != null) {
                errors.add("$prefix.foreign_currency_code", AppTexts.string(R.string.demo_currency_unknown))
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

    /**
     * Source and destination of [split]. The one given by its id comes first, else my own account: a name is then looked
     * up only among the accounts that go with it.
     */
    private fun resolveSides(index: Int, type: TransactionType, split: SplitDraft): Pair<Resolved, Resolved> {
        fun source(other: AccountType?) = resolve(index, isSource = true, type, split.sourceId, split.sourceName, other)
        fun destination(other: AccountType?) =
            resolve(index, isSource = false, type, split.destinationId, split.destinationName, other)

        val sourceFirst = when {
            split.sourceId.clean() != null -> true
            split.destinationId.clean() != null -> false
            else -> type != TransactionType.DEPOSIT
        }
        return if (sourceFirst) {
            val source = source(other = null)
            source to destination(source.type())
        } else {
            val destination = destination(other = null)
            source(destination.type()) to destination
        }
    }

    /** One side of a split; [other] is the type of the other account, null while it is not known. */
    private fun resolve(
        index: Int,
        isSource: Boolean,
        type: TransactionType,
        id: String?,
        name: String?,
        other: AccountType?,
    ): Resolved {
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
            fun goesWithOther(candidate: AccountType) = other == null ||
                (if (isSource) allowedPair(type, candidate, other) else allowedPair(type, other, candidate))

            val matches = rule.allowed.mapNotNull { allowedType ->
                accounts.firstOrNull { it.type == allowedType && it.name.equals(cleanName, ignoreCase = true) }
            }
            val match = matches.firstOrNull { goesWithOther(it.type) }
                // Nothing can be created instead: planSplit then says that this account does not go with the other one.
                ?: matches.firstOrNull().takeIf { rule.autoCreate == null }
            if (match != null) return Resolved.Found(match)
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
            val source = accountFor(plan.source)
            val destination = accountFor(plan.destination)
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

    private fun accountFor(resolved: Resolved): DemoAccount = when (resolved) {
        is Resolved.Found -> resolved.account
        is Resolved.Create -> counterparty(resolved.name, resolved.type)
        is Resolved.Invalid -> throw IllegalStateException(resolved.message)
    }

    fun categoryNamed(name: String): DemoCategory =
        categories.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: addCategory(name)

    fun tagNamed(name: String): Tag = tags.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: addTag(name)

    /**
     * The payee (EXPENSE), payer (REVENUE) or cash account with this name (ignoring case), created when missing. The only
     * way a transaction, a rule or a recurrence creates one: always in the primary currency, like on the server, where
     * these accounts have none of their own. In the currency of the first payment it would count every payment in
     * another one as 0, as there are no exchange rates offline.
     */
    fun counterparty(name: String, type: AccountType): DemoAccount {
        require(type in COUNTERPARTIES) { "$type is no counterparty" }
        if (type == AccountType.CASH) return cashAccount()
        val clean = name.trim()
        return accounts.firstOrNull { it.type == type && it.name.equals(clean, ignoreCase = true) } ?: addAccount(clean, type)
    }

    /** The only cash account, whatever the UI language (its name) was when it was created; created when missing. */
    fun cashAccount(): DemoAccount =
        accounts.firstOrNull { it.type == AccountType.CASH } ?: addAccount(DEMO_CASH_ACCOUNT_NAME, AccountType.CASH)

    // ---------------------------------------------------------------------------------------------------------------
    // Dashboard

    /** Firefly III signs: spent negative, earned positive, bills paid positive, bills unpaid negative. */
    fun summary(start: LocalDate, end: LocalDate): Summary = index.memo(listOf("summary", start, end)) { computeSummary(start, end) }

    private fun computeSummary(start: LocalDate, end: LocalDate): Summary {
        val spent = LinkedHashMap<Currency, BigDecimal>()
        val earned = LinkedHashMap<Currency, BigDecimal>()
        val billsPaid = LinkedHashMap<Currency, BigDecimal>()
        val billsUnpaid = LinkedHashMap<Currency, BigDecimal>()
        val netWorth = LinkedHashMap<Currency, BigDecimal>()

        val paidCount = HashMap<String, Int>()
        for (ref in index.splitsIn(start, end)) {
            val split = ref.split
            // As in the charts and the categories beside it.
            val money = inPrimary(split)
            when (split.type) {
                TransactionType.WITHDRAWAL -> {
                    spent.add(money.currency, money.amount.negate())
                    val subscriptionId = split.subscriptionId
                    if (subscriptionId != null) {
                        billsPaid.add(split.currency, split.amount)
                        paidCount[subscriptionId] = (paidCount[subscriptionId] ?: 0) + 1
                    }
                }
                TransactionType.DEPOSIT -> earned.add(money.currency, money.amount)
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

        for (account in accounts) {
            val counts = account.type == AccountType.ASSET || account.type == AccountType.LIABILITY
            if (counts && account.active && account.includeInNetWorth) {
                netWorth.add(account.currency, ownBalanceOf(account, end))
            }
        }

        return Summary(
            balance = moneyList(balance),
            spent = moneyList(spent),
            earned = moneyList(earned),
            billsPaid = moneyList(billsPaid),
            billsUnpaid = moneyList(billsUnpaid),
            leftToSpend = leftToSpend(start),
            // Always in the primary currency too, also as a zero: the dashboard and the year overview are built around it.
            netWorth = moneyList(netWorth + (primary to (netWorth[primary] ?: BigDecimal.ZERO))),
        )
    }

    /**
     * What is left of the limits of the active budgets in the calendar month of [day], as the server counts it: every
     * limit that reaches into the month minus the spending of its budget in the limit's own period and currency (of a
     * yearly limit the whole year counts). One entry per currency of a limit, the primary one first; empty without any
     * limit, also not a zero (see Summary).
     */
    private fun leftToSpend(day: LocalDate): List<Money> {
        val monthStart = day.withDayOfMonth(1)
        val monthEnd = day.withDayOfMonth(day.lengthOfMonth())
        val active = budgets.filter { it.active }.mapTo(HashSet()) { it.id }
        val left = LinkedHashMap<Currency, BigDecimal>()
        for (limit in budgetLimits) {
            if (limit.budgetId !in active || limit.end.isBefore(monthStart) || limit.start.isAfter(monthEnd)) continue
            left.add(limit.currency, limit.amount - index.budgetSpent(limit.budgetId, limit.currency, limit.start, limit.end))
        }
        return left.map { (currency, amount) -> Money(amount.money(), currency) }.sortedBy { it.currency.code != primary.code }
    }

    private fun MutableMap<Currency, BigDecimal>.add(currency: Currency, amount: BigDecimal) {
        this[currency] = (this[currency] ?: BigDecimal.ZERO) + amount
    }

    /**
     * The primary currency first, then the others whose amount is not zero. Like from a server, a zero stands for the
     * primary one only when there is nothing at all: next to amounts in other currencies it would be shown instead of them.
     */
    private fun moneyList(values: Map<Currency, BigDecimal>): List<Money> {
        val others = values.filter { (currency, amount) -> currency.code != primary.code && amount.signum() != 0 }
            .map { (currency, amount) -> Money(amount.money(), currency) }
        val own = values.entries.firstOrNull { it.key.code == primary.code }?.value
        return if (own == null && others.isNotEmpty()) others else listOf(Money((own ?: BigDecimal.ZERO).money(), primary)) + others
    }

    /** Positive amounts per currency, only non-zero entries. */
    private fun nonZeroMoney(values: Map<Currency, BigDecimal>): List<Money> =
        values.filter { it.value.signum() != 0 }.map { Money(it.value.money(), it.key) }

    /**
     * One series per account (id = account id): samples like the server's, each the balance at the end of its day
     * ([sampleDates]). [accountIds] null = all active asset accounts; otherwise exactly those accounts, in that order.
     */
    fun balanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>?,
    ): List<ChartSeries> = index.memo(listOf("balanceHistory", start, end, period, accountIds)) {
        val days = sampleDates(start, end, period)
        val selected = if (accountIds == null) {
            accounts.filter { it.type == AccountType.ASSET && it.active }.sortedWith(accountOrder)
        } else {
            accountIds.distinct().mapNotNull { findAccount(it) }
        }
        selected.map { account ->
            ChartSeries(
                label = account.name,
                currency = account.currency,
                points = days.map { day -> ChartPoint(date = day, value = balanceOf(account, day)) },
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
     * Amount of [split] in the primary currency (its foreign amount if that is in the primary currency). A ledger that
     * does not convert takes every amount in its own currency and leaves foreign ones out, like the server, so that the
     * charts give the same sums as [summary].
     */
    private fun inPrimary(split: TransactionSplit): Money {
        if (!currencies.converts) return Money(split.amount, split.currency)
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

    /** Withdrawals per budget, like [expensesByCategory]; those without a budget as "Bez rozpočtu". */
    fun expensesByBudget(start: LocalDate, end: LocalDate): List<NamedAmount> = index.memo(listOf("byBudget", start, end)) {
        val none = AppTexts.string(R.string.data_no_budget)
        namedAmounts(start, end) { it.budgetId to (it.budgetName ?: none) }
    }

    /** Withdrawals summed by the (id, name) of [keyOf]. */
    private fun namedAmounts(
        start: LocalDate,
        end: LocalDate,
        keyOf: (TransactionSplit) -> Pair<String?, String>,
    ): List<NamedAmount> {
        val totals = LinkedHashMap<Pair<String?, String>, NamedAmount>()
        for (split in splitsIn(start, end)) {
            if (split.type != TransactionType.WITHDRAWAL) continue
            val (id, name) = keyOf(split)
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
        val domain = Budget(
            id = budget.id,
            name = budget.name,
            active = budget.active,
            spent = spent,
            // The server lists the limits of active budgets only; they stay stored.
            limits = if (budget.active) limitsFor(budget, start, end) else emptyList(),
            autoBudgetType = if (auto) budget.autoType.apiValue else null,
            autoBudgetAmount = if (auto) budget.autoAmount else null,
            autoBudgetPeriod = if (auto) budget.autoPeriod.apiValue else null,
            notes = budget.notes,
            order = budget.order,
            autoBudgetCurrencyCode = if (auto) budget.autoCurrency.code else null,
        )
        if (!currencies.converts) return domain
        fun converted(from: LocalDate, to: LocalDate) =
            Money(expensesByBudget(from, to).firstOrNull { it.id == budget.id }?.amount ?: BigDecimal.ZERO, primary)
        val result = domain.spentInPrimary(converted(start, end), start, end)
        // Against the limits for other periods too; nothing has to be asked for here.
        return result.copy(limits = result.limits.map { limit -> limit.copy(spent = spentAgainst(limit, domain, converted(limit.start, limit.end))) })
    }

    /** What [budget] spent against [limit] of it, all of which is [converted]. */
    private fun spentAgainst(limit: BudgetLimit, budget: Budget, converted: Money): BigDecimal? =
        if (budget.limits.all { it.currency.code == converted.currency.code }) converted.amount else limit.spent

    /** Limits of [budget] overlapping [start]..[end], each with its own spent amount, sorted by start date. */
    private fun limitsFor(budget: DemoBudget, start: LocalDate, end: LocalDate): List<BudgetLimit> =
        budgetLimits.filter { it.budgetId == budget.id && !it.end.isBefore(start) && !it.start.isAfter(end) }
            .sortedWith(compareBy<DemoBudgetLimit> { it.start }.thenBy { it.currency.code })
            .map { toDomain(it) }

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

    fun categoryList(start: LocalDate, end: LocalDate): List<Category> = index.memo(listOf("categories", start, end)) {
        val spentById = HashMap<String, LinkedHashMap<Currency, BigDecimal>>()
        val earnedById = HashMap<String, LinkedHashMap<Currency, BigDecimal>>()
        for (split in splitsIn(start, end)) {
            val categoryId = split.categoryId ?: continue
            val money = inPrimary(split)
            when (split.type) {
                TransactionType.WITHDRAWAL -> spentById.getOrPut(categoryId) { LinkedHashMap() }.add(money.currency, money.amount)
                TransactionType.DEPOSIT -> earnedById.getOrPut(categoryId) { LinkedHashMap() }.add(money.currency, money.amount)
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

    fun withoutCategory(start: LocalDate, end: LocalDate): SpentAndEarned {
        val splits = splitsIn(start, end).filter { it.categoryId == null }
        fun sumOf(type: TransactionType): List<Money> {
            val totals = LinkedHashMap<Currency, BigDecimal>()
            splits.filter { it.type == type }.map(::inPrimary).forEach { totals.add(it.currency, it.amount) }
            return nonZeroMoney(totals)
        }
        return SpentAndEarned(sumOf(TransactionType.WITHDRAWAL), sumOf(TransactionType.DEPOSIT))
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
    fun freeAmount(account: DemoAccount, today: LocalDate, exceptPiggyBankId: String? = null): BigDecimal =
        balanceOf(account, today) - reservedOn(account, exceptPiggyBankId)

    /** Money of [account] saved in piggy banks. */
    fun reservedOn(account: DemoAccount, exceptPiggyBankId: String? = null): BigDecimal =
        piggyBanks.filter { it.id != exceptPiggyBankId }
            .fold(BigDecimal.ZERO) { sum, piggy -> sum + (piggy.savedByAccount[account.id] ?: BigDecimal.ZERO) }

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
                val split = it.split
                val foreign = split.foreignCurrency?.takeIf { c -> split.currency.code != subscription.currency.code && c.code == subscription.currency.code }
                val foreignAmount = split.foreignAmount.takeIf { foreign != null }
                PaidDate(
                    transactionGroupId = it.group.id,
                    transactionJournalId = split.journalId,
                    date = split.date.toLocalDate(),
                    amount = Money(foreignAmount ?: split.amount, if (foreign != null && foreignAmount != null) foreign else split.currency),
                )
            }
        // Like the server: with a payment in the range only what is expected after the last one.
        val lastPaid = paidDates.maxOfOrNull { it.date }
        val payDates = subscription.payDates(start, end).filter { lastPaid == null || it.isAfter(lastPaid) }
        // Of what lies outside the range only payments made until today: one entered ahead says nothing about the next one.
        val lastSettled = matched.map { it.split.date.toLocalDate() }.filter { inRange(it, start, end) || !it.isAfter(today) }.maxOrNull()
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
            payDates = payDates,
            paidDates = paidDates,
            nextExpectedMatch = subscription.nextExpectedMatch(payDates, lastSettled, today),
            notes = subscription.notes,
            groupTitle = group?.title,
            groupId = group?.id,
            updatedOn = subscription.updatedOn,
        )
    }

    fun tagList(): List<Tag> = tags.sortedWith { a, b -> collator.compare(a.name, b.name) }

    // ---------------------------------------------------------------------------------------------------------------
    // Autocomplete

    fun autocompleteAccounts(query: String, types: List<String>, today: LocalDate): List<AccountSuggestion> {
        val needle = query.trim()
        val wanted = types.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return accounts.asSequence()
            .filter { it.active && it.type !in SYSTEM_ACCOUNTS }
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

    /** Only active budgets, like the server. */
    fun autocompleteBudgets(query: String): List<Suggestion> =
        budgets.filter { it.active }.sortedBy { it.order }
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
            .filter { it.type != TransactionType.OPENING_BALANCE }
            .flatMap { group -> group.splits.asSequence().map { group.id to it.description } }
            .filter { (_, description) -> needle.isEmpty() || description.contains(needle, ignoreCase = true) }
            .distinctBy { (_, description) -> description.lowercase() }
            .take(DEMO_AUTOCOMPLETE_LIMIT)
            .map { (groupId, description) -> Suggestion(id = groupId, name = description) }
            .toList()
    }

    companion object {
        /** Accounts of the user: they have a currency and may have an opening balance. */
        val OWN_ACCOUNTS = setOf(AccountType.ASSET, AccountType.LIABILITY)

        /** Accounts of others: no currency of their own, always the primary one. */
        val COUNTERPARTIES = setOf(AccountType.EXPENSE, AccountType.REVENUE, AccountType.CASH)

        /** The other side of opening balances and corrections; never listed or offered. */
        private val SYSTEM_ACCOUNTS = setOf(AccountType.INITIAL_BALANCE, AccountType.RECONCILIATION)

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
    }
}
