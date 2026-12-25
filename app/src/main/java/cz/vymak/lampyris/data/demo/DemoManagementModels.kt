package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.math.BigDecimal
import java.time.LocalDate

/*
 * Internal records of the demo data for the management features (phase 2): object groups, rules and recurring
 * transactions. Like the other demo records they hold ids, never copies of names, so renames show up everywhere.
 */

/** An attachment of the offline mode: its description and where its sealed content is ([file], [key]; data/local). */
internal data class LedgerAttachment(val attachment: Attachment, val file: String, val key: String)

/** A rule has already moved the money of this split into or out of this piggy bank, see [DemoLedger.piggyEvents]. */
internal data class PiggyEvent(val piggyBankId: String, val journalId: String)

/** Object group ("Skupina") of accounts, categories, piggy banks and subscriptions. */
internal data class DemoObjectGroup(val id: String, val title: String, val order: Int)

internal data class DemoRuleGroup(
    val id: String,
    val title: String,
    val description: String?,
    /** 1-based, global. */
    val order: Int,
    val active: Boolean,
)

internal data class DemoRule(
    val id: String,
    val groupId: String,
    val title: String,
    val description: String?,
    /** 1-based inside the group. */
    val order: Int,
    val active: Boolean,
    val strict: Boolean,
    val stopProcessing: Boolean,
    val moment: RuleTriggerMoment,
    val triggers: List<RuleTrigger>,
    val actions: List<RuleAction>,
)

internal data class DemoRepetition(
    val id: String,
    val type: RepetitionType,
    val moment: String,
    val skip: Int,
    val weekend: WeekendHandling,
)

internal data class DemoRecurrenceTransaction(
    val id: String,
    val amount: BigDecimal,
    val currency: Currency,
    val foreignAmount: BigDecimal?,
    val foreignCurrency: Currency?,
    val description: String,
    val sourceId: String,
    val destinationId: String,
    val categoryId: String?,
    val budgetId: String?,
    val subscriptionId: String?,
    val piggyBankId: String?,
    val tags: List<String>,
)

internal data class DemoRecurrence(
    val id: String,
    val type: TransactionType,
    val title: String,
    val description: String?,
    val firstDate: LocalDate,
    /** Date of the last occurrence that created a transaction, null if none did. */
    val latestDate: LocalDate?,
    val repeatUntil: LocalDate?,
    val nrOfRepetitions: Int?,
    val applyRules: Boolean,
    val active: Boolean,
    val notes: String?,
    val repetitions: List<DemoRepetition>,
    val transactions: List<DemoRecurrenceTransaction>,
    /** The day the user last changed it; null for one stored before that was kept. */
    val updatedOn: LocalDate? = null,
)
