package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionListType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Sends every call to the server, to demo data or to the offline data, depending on the current [ConnectionMode].
 * [changes] also fires when the connection changes (another server, demo on/off), so every screen reloads.
 */
class RoutingFireflyRepository(
    private val settings: SettingsRepository,
    private val remote: FireflyRepository,
    private val demo: FireflyRepository,
    private val local: FireflyRepository,
    /** Further write notifications to merge into [changes] (e.g. ManagementRepository.changes). */
    additionalChanges: List<Flow<Unit>> = emptyList(),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : FireflyRepository {

    private val connectionChanges = settings.settings
        .map { it.connectionMode to it.serverUrl }
        .distinctUntilChanged()
        .drop(1)
        .map { }

    override val changes: SharedFlow<Unit> =
        merge(remote.changes, demo.changes, local.changes, connectionChanges, *additionalChanges.toTypedArray())
            .shareIn(scope, SharingStarted.Eagerly)

    private suspend fun target(): FireflyRepository = when (settings.settings.first().connectionMode) {
        ConnectionMode.SERVER -> remote
        ConnectionMode.DEMO -> demo
        ConnectionMode.LOCAL -> local
        ConnectionMode.NONE -> throw FireflyException.NotConfigured()
    }

    override suspend fun serverInfo() = target().serverInfo()
    override suspend fun primaryCurrency() = target().primaryCurrency()

    override suspend fun accounts(type: AccountListType) = target().accounts(type)
    override suspend fun account(id: String) = target().account(id)
    override suspend fun accountTransactions(accountId: String, page: Int, start: LocalDate?, end: LocalDate?) =
        target().accountTransactions(accountId, page, start, end)

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?) =
        target().transactions(page, type, start, end)

    override suspend fun searchTransactions(query: String, page: Int) = target().searchTransactions(query, page)
    override suspend fun transaction(id: String) = target().transaction(id)
    override suspend fun createTransaction(draft: TransactionDraft) = target().createTransaction(draft)
    override suspend fun createTransaction(draft: TransactionDraft, earlier: CreateAttempt?, onSend: (CreateAttempt) -> Unit) =
        target().createTransaction(draft, earlier, onSend)

    override suspend fun updateTransaction(id: String, draft: TransactionDraft) = target().updateTransaction(id, draft)
    override suspend fun deleteTransaction(id: String) = target().deleteTransaction(id)
    override suspend fun reconciliationAccountId(account: Account) = target().reconciliationAccountId(account)

    override suspend fun updateTransactions(ids: List<String>, change: BulkChange, options: BulkOptions) =
        target().updateTransactions(ids, change, options)

    override suspend fun deleteTransactions(ids: List<String>, options: BulkOptions) =
        target().deleteTransactions(ids, options)

    override suspend fun summary(start: LocalDate, end: LocalDate) = target().summary(start, end)
    override suspend fun accountBalanceHistory(
        start: LocalDate,
        end: LocalDate,
        period: ChartPeriod,
        accountIds: List<String>?,
    ) = target().accountBalanceHistory(start, end, period, accountIds)

    override suspend fun incomeExpenseHistory(start: LocalDate, end: LocalDate, period: ChartPeriod) =
        target().incomeExpenseHistory(start, end, period)

    override suspend fun expensesByCategory(start: LocalDate, end: LocalDate) = target().expensesByCategory(start, end)
    override suspend fun expensesByBudget(start: LocalDate, end: LocalDate) = target().expensesByBudget(start, end)

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?) =
        target().budgets(start, end, limitSpendingFrom)
    override suspend fun budgetTransactions(budgetId: String, page: Int, start: LocalDate, end: LocalDate) =
        target().budgetTransactions(budgetId, page, start, end)

    override suspend fun categories(start: LocalDate, end: LocalDate) = target().categories(start, end)
    override suspend fun withoutCategory(start: LocalDate, end: LocalDate) = target().withoutCategory(start, end)
    override suspend fun categoryTransactions(categoryId: String, page: Int, start: LocalDate, end: LocalDate) =
        target().categoryTransactions(categoryId, page, start, end)

    override suspend fun piggyBanks() = target().piggyBanks()
    override suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
        lost: List<BigDecimal>,
        onLost: () -> Unit,
    ) = target().changePiggyBankAmount(piggyBankId, accountId, delta, expectedCurrent, lost, onLost)

    override suspend fun subscriptions(start: LocalDate, end: LocalDate) = target().subscriptions(start, end)
    override suspend fun tags() = target().tags()

    override suspend fun autocompleteAccounts(query: String, types: List<String>) =
        target().autocompleteAccounts(query, types)

    override suspend fun autocompleteCategories(query: String) = target().autocompleteCategories(query)
    override suspend fun autocompleteBudgets(query: String) = target().autocompleteBudgets(query)
    override suspend fun autocompleteTags(query: String) = target().autocompleteTags(query)
    override suspend fun autocompleteDescriptions(query: String) = target().autocompleteDescriptions(query)
}
