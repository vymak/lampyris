package cz.vymak.lampyris.domain

import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/** Choices of the payment monitor, the emergency fund and the Overview's finding for one data source. */
data class InsightChoices(
    /** Keys of the repeating payments hidden in the payment monitor. */
    val hiddenPayments: Set<String> = emptySet(),
    /** Accounts that are not in the emergency fund. */
    val excludedAccounts: Set<String> = emptySet(),
    /** Months the emergency fund should last; null until the user picks a goal. */
    val goalMonths: Int? = null,
    /** What the last daily check found for the Overview; null before the first one. */
    val findings: DayFindings? = null,
    /** Keys of the findings the user has closed on the Overview; they never come back. */
    val closedFindings: Set<String> = emptySet(),
)

/**
 * What the check of [day] found worth a card on the Overview. Only keys, so that the app does not have to load a year of
 * transactions again on every start.
 */
data class DayFindings(
    val day: LocalDate,
    /** Regular payments that got dearer. */
    val dearer: Set<String> = emptySet(),
    /** Regular payments that did not come. */
    val missing: Set<String> = emptySet(),
    /** The year whose review is worth a look now. */
    val reviewYear: Int? = null,
)

/** [InsightChoices] of the current data source (server or demo), kept on the device only. */
interface InsightPreferences {
    val choices: Flow<InsightChoices>

    suspend fun update(transform: (InsightChoices) -> InsightChoices)

    /** Forgets the choices of a data source (signing out). */
    suspend fun removeSource(sourceKey: String)
}
