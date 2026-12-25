package cz.vymak.lampyris.domain

import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Choices of the payment monitor, the emergency fund and the Overview's finding for one data source. */
data class InsightChoices(
    /** Keys of the repeating payments hidden in the payment monitor. */
    val hiddenPayments: Set<String> = emptySet(),
    /** Accounts that are not in the emergency fund. */
    val excludedAccounts: Set<String> = emptySet(),
    /** Months the emergency fund should last; null until the user picks a goal. */
    val goalMonths: Int? = null,
    /** What was found for the Overview; null before the first look. */
    val findings: Findings? = null,
    /** Ids of the findings the user has closed on the Overview; they never come back. */
    val closedFindings: Set<String> = emptySet(),
)

/**
 * What a look through the whole history found worth a card on the Overview, with the payments expected next. It is kept, so
 * that the app does not have to load a year of transactions again on every start.
 */
data class Findings(
    /** The day of the last look through the whole history; null when there was none yet or it has to be repeated. */
    val day: LocalDate? = null,
    /** The day of the last attempt, also a failed one. */
    val tried: LocalDate? = null,
    /** Regular payments that got dearer. */
    val dearer: List<Dearer> = emptyList(),
    /** The regular payments due about now. */
    val expected: List<Expected> = emptyList(),
    /** The payments among [expected] that did not come, each with its month: the next one that does not come is news. */
    val missing: Set<String> = emptySet(),
    /** The day [missing] was found out; on another day, or null, it says nothing. */
    val missingDay: LocalDate? = null,
    /** The day [missing] was last found out, also when a write has made it uncertain since. */
    val asked: LocalDate? = null,
    /** The years with enough transactions for a review. */
    val years: Set<Int> = emptySet(),
    /** The own accounts that are really used, to know whether a payment did not come or is not entered yet. */
    val used: List<Used> = emptyList(),
    /** What the recurring transactions make: the server enters these payments, so they say nothing about the user. */
    val booked: List<Booked> = emptyList(),
) {
    /** The last transaction of [account] was on the day [until]; without another one it is behind from the day [behindFrom], if ever. */
    data class Used(val account: String, val until: LocalDate, val behindFrom: LocalDate?)

    data class Booked(val partyId: String?, val partyName: String?, val amount: BigDecimal)

    data class Dearer(
        val id: String,
        /** Of the series or the subscription, for the payments the user has hidden. */
        val key: String,
        /** The first payment with the new price. */
        val since: LocalDate,
    )

    data class Expected(
        val id: String,
        val key: String,
        val name: String,
        val partyId: String?,
        val partyName: String?,
        val subscriptionId: String?,
        /** The own account that pays it. */
        val account: String?,
        val dues: List<LocalDate>,
        val lastPaid: LocalDate,
        /** So many days after a due date it is still worth a mention. */
        val within: Long,
        /** What the last payment cost, to tell this payment from other purchases there; null when it was not stored. */
        val amount: BigDecimal? = null,
        val currency: String? = null,
        /** How many days after its due date it usually comes. */
        val delay: Long = 0,
    )
}

/** [InsightChoices] of the current data source (server or demo), kept on the device only. */
interface InsightPreferences {
    val choices: Flow<InsightChoices>

    suspend fun update(transform: (InsightChoices) -> InsightChoices)

    /** Forgets the choices of a data source (signing out). */
    suspend fun removeSource(sourceKey: String)
}
