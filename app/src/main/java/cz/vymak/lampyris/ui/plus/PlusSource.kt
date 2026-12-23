package cz.vymak.lampyris.ui.plus

import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.regular.FindingsKeeper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** What the functions of Lampyris Plus read: the user's data, or sample data when one of them is shown as an example. */
class PlusSource(
    val repository: FireflyRepository,
    val management: ManagementRepository,
    val extras: ExtrasRepository,
    val history: TransactionHistoryStore,
    val preferences: InsightPreferences,
    /** Null until it is read from the device. */
    val access: StateFlow<PlusAccess?>,
    /** Null for an example: it must not touch what was found in the user's data. */
    val findings: FindingsKeeper?,
) {
    /** Whether Plus is open, once it is known. */
    val open: Flow<Boolean> = access.filterNotNull().map { it.isOpen }.distinctUntilChanged()
}

/** Set around a function that is shown as an example. */
val LocalPlusExample = staticCompositionLocalOf<PlusSource?> { null }

@Composable
internal fun plusSource(): PlusSource = LocalPlusExample.current ?: LocalAppContainer.current.plusSource

/** The functions with a part in Lampyris Plus, as examples. An argument of a route, which finds the class by its name. */
@Keep
enum class PlusFunction { OUTLOOK, PAYMENT_MONITOR, RESERVE, YEAR, MONTHLY, CALENDAR }

/** Where the offer below a free screen leads. */
class PlusOffers(
    val onOpenPlus: () -> Unit,
    /** The same screen with sample data and everything open; the user stays with the own data. */
    val onOpenExample: () -> Unit,
) {
    companion object {
        /** For an example, which offers nothing. */
        val None = PlusOffers({}, {})
    }
}

/** The choices made in an example: forgotten with the process. */
class ExamplePreferences : InsightPreferences {
    private val state = MutableStateFlow(InsightChoices())
    override val choices: Flow<InsightChoices> = state
    override suspend fun update(transform: (InsightChoices) -> InsightChoices) = state.update(transform)
    override suspend fun removeSource(sourceKey: String) = state.update { InsightChoices() }
}
