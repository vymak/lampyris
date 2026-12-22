package cz.vymak.lampyris.domain

import kotlinx.coroutines.flow.Flow

/** Choices of the payment monitor and the emergency fund for one data source. */
data class InsightChoices(
    /** Keys of the repeating payments hidden in the payment monitor. */
    val hiddenPayments: Set<String> = emptySet(),
    /** Accounts that are not in the emergency fund. */
    val excludedAccounts: Set<String> = emptySet(),
    /** Months the emergency fund should last; null until the user picks a goal. */
    val goalMonths: Int? = null,
)

/** [InsightChoices] of the current data source (server or demo), kept on the device only. */
interface InsightPreferences {
    val choices: Flow<InsightChoices>

    suspend fun update(transform: (InsightChoices) -> InsightChoices)

    /** Forgets the choices of a data source (signing out). */
    suspend fun removeSource(sourceKey: String)
}
