package cz.vymak.lampyris.ui.search

import androidx.compose.ui.graphics.vector.ImageVector
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.accountIcon
import cz.vymak.lampyris.ui.components.accountRoleLabelRes
import cz.vymak.lampyris.ui.components.accountTypeLabelRes
import cz.vymak.lampyris.ui.components.liabilityTypeLabelRes
import cz.vymak.lampyris.ui.components.repeatFrequencyLabelRes
import cz.vymak.lampyris.ui.components.transactionTypeLabelRes
import cz.vymak.lampyris.ui.format.formatDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/** A record the quick search can find. */
internal data class SearchEntity(
    val kind: SearchEntityKind,
    val id: String,
    override val title: String,
    val subtitle: String? = null,
    /** Account numbers, groups and rule descriptions. */
    override val keywords: List<String> = emptyList(),
    val icon: ImageVector = kind.icon,
    /** Shown at the end of the row (respects Hide amounts). */
    val money: Money? = null,
    /** Inactive records rank lower. */
    override val boost: Int = 0,
) : Rankable

/**
 * What the quick search looks through, kept for the life of the process (AppContainer), so opening the search again
 * is instant:
 * - the records of every [SearchEntityKind], loaded once per kind; a kind that failed is loaded again next time;
 * - the first page of the server's transaction search, per query (a failed search is not kept).
 *
 * [FireflyRepository.changes] (a write, another connection, another language) drops everything; [dropped] then tells
 * the open search to load again. Loads run in [scope], so leaving the search does not throw away a finished answer.
 */
class SearchCache(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = LocalDate::now,
    /** The templates of this device; read again on every search (they change without [FireflyRepository.changes]). */
    private val templates: TemplateRepository? = null,
) {
    private val lock = Any()
    private val entityLoads = HashMap<SearchEntityKind, Deferred<Result<List<SearchEntity>>>>()

    /** The most recently used searches. */
    private val searches = object : LinkedHashMap<String, Deferred<Result<Page<TransactionGroup>>>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Deferred<Result<Page<TransactionGroup>>>>?,
        ): Boolean = size > MAX_SEARCHES
    }

    private val mutableDropped = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** Emits after the cache was emptied. */
    val dropped: SharedFlow<Unit> = mutableDropped.asSharedFlow()

    init {
        // Undispatched: subscribed before anything is loaded.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { repository.changes.collect { drop() } }
    }

    /** Forgets everything that was loaded. */
    fun drop() {
        synchronized(lock) {
            entityLoads.clear()
            searches.clear()
        }
        mutableDropped.tryEmit(Unit)
    }

    /** Every searchable record of [kind]. */
    internal suspend fun entities(kind: SearchEntityKind): List<SearchEntity> =
        if (kind == SearchEntityKind.TEMPLATE) {
            load(kind)
        } else {
            loadOnce(entityLoads, kind) { load(kind) }.await().getOrThrow()
        }

    /** The first page of the server's search for [query] (Firefly III search syntax works as typed). */
    suspend fun searchTransactions(query: String): Page<TransactionGroup> {
        val text = query.trim()
        return loadOnce(searches, text) { repository.searchTransactions(text, 1) }.await().getOrThrow()
    }

    /** The load of [key] kept in [loads], started now when there is none. A failed one removes itself. */
    private fun <K, T> loadOnce(
        loads: MutableMap<K, Deferred<Result<T>>>,
        key: K,
        block: suspend () -> T,
    ): Deferred<Result<T>> = synchronized(lock) {
        loads[key] ?: run {
            lateinit var load: Deferred<Result<T>>
            load = scope.async(start = CoroutineStart.LAZY) {
                runCatching { block() }.onFailure {
                    synchronized(lock) { if (loads[key] === load) loads.remove(key) }
                }
            }
            loads[key] = load
            load.start()
            load
        }
    }

    private suspend fun load(kind: SearchEntityKind): List<SearchEntity> = when (kind) {
        SearchEntityKind.ACCOUNT -> coroutineScope {
            val assets = async { repository.accounts(AccountListType.ASSET) }
            val liabilities = async { repository.accounts(AccountListType.LIABILITIES) }
            (assets.await() + liabilities.await()).map { account ->
                SearchEntity(
                    kind = kind,
                    id = account.id,
                    title = account.name,
                    subtitle = subtitle(accountDescription(account), account.active),
                    keywords = listOfNotNull(account.iban, account.accountNumber, account.groupTitle),
                    icon = accountIcon(account),
                    money = Money(account.balance, account.currency),
                    boost = boost(account.active),
                )
            }
        }

        SearchEntityKind.CATEGORY -> repository.autocompleteCategories("").mapNotNull { category ->
            category.id?.let { SearchEntity(kind = kind, id = it, title = category.name) }
        }

        SearchEntityKind.BUDGET -> repository.autocompleteBudgets("").mapNotNull { budget ->
            budget.id?.let { SearchEntity(kind = kind, id = it, title = budget.name) }
        }

        SearchEntityKind.TAG -> repository.tags().map { tag ->
            SearchEntity(kind = kind, id = tag.id, title = tag.name, subtitle = tag.description?.ifBlank { null })
        }

        SearchEntityKind.PIGGY_BANK -> repository.piggyBanks().map { piggyBank ->
            SearchEntity(
                kind = kind,
                id = piggyBank.id,
                title = piggyBank.name,
                subtitle = subtitle(piggyBank.accounts.joinToString(", ") { it.accountName }, piggyBank.active),
                keywords = listOfNotNull(piggyBank.groupTitle),
                money = Money(piggyBank.currentAmount, piggyBank.currency),
                boost = boost(piggyBank.active),
            )
        }

        SearchEntityKind.SUBSCRIPTION -> {
            val month = Period.thisMonth(today())
            repository.subscriptions(month.start, month.end).map { subscription ->
                val frequency = repeatFrequencyLabelRes(subscription.repeatFrequency)?.let { AppTexts.string(it) }
                SearchEntity(
                    kind = kind,
                    id = subscription.id,
                    title = subscription.name,
                    subtitle = subtitle(frequency ?: subscription.repeatFrequency, subscription.active),
                    keywords = listOfNotNull(subscription.groupTitle),
                    money = Money(subscription.amountMax, subscription.currency),
                    boost = boost(subscription.active),
                )
            }
        }

        SearchEntityKind.RECURRENCE -> management.recurrences().map { recurrence ->
            val next = recurrence.nextOccurrence.takeIf { recurrence.active }
            val description = listOfNotNull(
                AppTexts.string(transactionTypeLabelRes(recurrence.type)),
                next?.let { AppTexts.string(R.string.search_next_on, formatDate(it)) },
            ).joinToString(" · ")
            SearchEntity(
                kind = kind,
                id = recurrence.id,
                title = recurrence.title,
                subtitle = subtitle(description, recurrence.active),
                keywords = listOfNotNull(recurrence.description),
                boost = boost(recurrence.active),
            )
        }

        SearchEntityKind.TEMPLATE -> (templates?.templates?.first() ?: emptyList()).map { template ->
            SearchEntity(
                kind = kind,
                id = template.id,
                title = template.name,
                subtitle = listOf(AppTexts.string(transactionTypeLabelRes(template.type)), template.description)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                keywords = listOfNotNull(template.categoryName, template.otherAccountName),
            )
        }

        SearchEntityKind.COUNTERPARTY -> coroutineScope {
            val expense = async { repository.accounts(AccountListType.EXPENSE) }
            val revenue = async { repository.accounts(AccountListType.REVENUE) }
            (expense.await() + revenue.await()).map { account ->
                SearchEntity(
                    kind = kind,
                    id = account.id,
                    title = account.name,
                    subtitle = subtitle(AppTexts.string(accountTypeLabelRes(account.type)), account.active),
                    keywords = listOfNotNull(account.iban, account.accountNumber),
                    icon = accountIcon(account),
                    boost = boost(account.active),
                )
            }
        }

        SearchEntityKind.GROUP -> management.objectGroups().map { group ->
            SearchEntity(kind = kind, id = group.id, title = group.title)
        }

        SearchEntityKind.RULE -> management.rules().map { rule ->
            SearchEntity(
                kind = kind,
                id = rule.id,
                title = rule.title,
                subtitle = subtitle(rule.groupTitle, rule.active),
                keywords = listOfNotNull(rule.description),
                boost = boost(rule.active),
            )
        }
    }

    /** The account's role or liability type, unless it only repeats its name. */
    private fun accountDescription(account: Account): String? {
        val specific = when (account.type) {
            AccountType.ASSET -> accountRoleLabelRes(account.role)
            AccountType.LIABILITY -> liabilityTypeLabelRes(account.liabilityType)
            else -> null
        }
        return AppTexts.string(specific ?: accountTypeLabelRes(account.type))
            .takeUnless { it.equals(account.name.trim(), ignoreCase = true) }
    }

    private fun subtitle(text: String?, active: Boolean): String? =
        listOfNotNull(
            text?.ifBlank { null },
            if (active) null else AppTexts.string(R.string.search_inactive),
        ).joinToString(" · ").ifEmpty { null }

    private fun boost(active: Boolean): Int = if (active) 0 else INACTIVE_BOOST

    private companion object {
        const val INACTIVE_BOOST = -25
        const val MAX_SEARCHES = 30
    }
}
