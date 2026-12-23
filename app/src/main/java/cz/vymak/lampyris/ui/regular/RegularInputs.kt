package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.TransactionHistory
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** What the regular payments are found in. */
internal class RegularInputs(
    val history: TransactionHistory,
    val subscriptions: List<Subscription>,
    val recurrences: List<Recurrence>,
    val primary: Currency,
)

/** [fresh]: the user asked for new data, so the kept history does not do. [quietly]: see [TransactionHistoryStore.get]. */
internal suspend fun loadRegularInputs(
    repository: FireflyRepository,
    management: ManagementRepository,
    store: TransactionHistoryStore,
    fresh: Boolean,
    quietly: Boolean = false,
): RegularInputs = coroutineScope {
    val transactions = async { store.get(fresh, quietly) }
    val primary = async { repository.primaryCurrency() }
    val recurrences = async { management.recurrences() }
    // The dates come from the history; the period does not matter.
    val month = Period.thisMonth()
    val subscriptions = async { repository.subscriptions(month.start, month.end) }
    RegularInputs(transactions.await(), subscriptions.await(), recurrences.await(), primary.await())
}
