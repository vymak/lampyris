package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoAccount
import cz.vymak.lampyris.data.demo.DemoBudget
import cz.vymak.lampyris.data.demo.DemoBudgetLimit
import cz.vymak.lampyris.data.demo.DemoCategory
import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.DemoObjectGroup
import cz.vymak.lampyris.data.demo.DemoPiggyBank
import cz.vymak.lampyris.data.demo.DemoRecurrence
import cz.vymak.lampyris.data.demo.DemoRecurrenceTransaction
import cz.vymak.lampyris.data.demo.DemoRepetition
import cz.vymak.lampyris.data.demo.DemoRule
import cz.vymak.lampyris.data.demo.DemoRuleGroup
import cz.vymak.lampyris.data.demo.DemoSubscription
import cz.vymak.lampyris.data.demo.GroupTimes
import cz.vymak.lampyris.data.demo.JournalTimes
import cz.vymak.lampyris.data.demo.LedgerAttachment
import cz.vymak.lampyris.data.demo.PiggyEvent
import cz.vymak.lampyris.data.demo.displayType
import cz.vymak.lampyris.data.demo.money
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 * The stored shapes of the offline data, kept apart from the ledger's classes so that these can change freely. Amounts
 * and dates are strings. Names of accounts and categories are not repeated in transactions (only ids); they are put
 * back when the ledger is built. Both the database and the backup file use these records.
 */

/**
 * Version of the shapes below; data of a newer version is refused instead of being read in part. Data of an older
 * version is read as it is and gets this version with its next write.
 * 1: accounts, categories, tags, object groups, transactions. 2: everything else.
 */
internal const val LOCAL_SCHEMA = 2

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

internal object RecordKind {
    const val META = "meta"
    const val ACCOUNT = "account"
    const val CATEGORY = "category"
    const val TAG = "tag"
    const val OBJECT_GROUP = "object_group"
    const val TRANSACTION = "transaction"
    const val BUDGET = "budget"
    const val BUDGET_LIMIT = "budget_limit"
    const val PIGGY_BANK = "piggy_bank"

    /** A rule has already changed this piggy bank for this split. */
    const val PIGGY_EVENT = "piggy_event"
    const val SUBSCRIPTION = "subscription"
    const val RULE_GROUP = "rule_group"
    const val RULE = "rule"
    const val RECURRENCE = "recurrence"

    /** Which recurrence created a transaction; the id is the transaction group's. */
    const val RECURRENCE_ORIGIN = "recurrence_origin"

    /** When a transaction was entered and last changed; the id is the transaction group's. */
    const val TRANSACTION_TIMES = "transaction_times"
    const val LINK = "link"
    const val ATTACHMENT = "attachment"

    /** What a restored backup says about the app's own data, until the app has taken it over; no part of the ledger. */
    const val RESTORED_APP_DATA = "restored_app_data"
}

private const val META_LEDGER = "ledger"
private const val META_IDS = "ids"
private const val META_BACKUP = "backup"
private const val META_SCHEDULE = "schedule"

/** Only written by versions that did not store automatic limits yet; goes when the first run has stored them. */
private const val META_SUPPRESSED_LIMITS = "suppressed_limits"
private const val APP_MARKER = "waiting"
private const val APP_DOCUMENT = "document/"

@Serializable
private data class LedgerMeta(val schema: Int, val primaryCurrency: String)

/** @param through the last day whose automatic transactions and limits are made. */
@Serializable
private data class ScheduleMeta(val through: String? = null)

/** @param at when the last backup was made (ISO instant), null = never. @param changes writes since then. */
@Serializable
internal data class BackupMeta(val at: String? = null, val changes: Int = 0)

@Serializable
private data class AccountRecord(
    val name: String,
    val type: String,
    val currency: String,
    val role: String? = null,
    val openingBalance: String = "0",
    val openingBalanceDate: String? = null,
    val active: Boolean = true,
    val includeInNetWorth: Boolean = true,
    val accountNumber: String? = null,
    val iban: String? = null,
    val bic: String? = null,
    val liabilityType: String? = null,
    val liabilityDirection: String? = null,
    val interest: String? = null,
    val interestPeriod: String? = null,
    val virtualBalance: String? = null,
    val monthlyPaymentDate: String? = null,
    val notes: String? = null,
    val order: Int? = null,
    val groupId: String? = null,
)

@Serializable
private data class CategoryRecord(val name: String, val notes: String? = null, val groupId: String? = null)

@Serializable
private data class TagRecord(val name: String, val description: String? = null, val date: String? = null)

@Serializable
private data class ObjectGroupRecord(val title: String, val order: Int)

@Serializable
private data class TransactionRecord(val title: String? = null, val splits: List<SplitRecord>)

@Serializable
private data class SplitRecord(
    val journalId: String,
    val type: String,
    val date: String,
    val amount: String,
    val currency: String,
    val foreignAmount: String? = null,
    val foreignCurrency: String? = null,
    val description: String,
    val sourceId: String? = null,
    val destinationId: String? = null,
    val categoryId: String? = null,
    val tags: List<String> = emptyList(),
    val notes: String? = null,
    val reconciled: Boolean = false,
    val order: Int = 0,
    val externalId: String? = null,
    val budgetId: String? = null,
    val subscriptionId: String? = null,
)

@Serializable
private data class BudgetRecord(
    val name: String,
    val active: Boolean = true,
    val notes: String? = null,
    val order: Int,
    val autoType: String = AutoBudgetType.NONE.name,
    val autoAmount: String? = null,
    val autoPeriod: String = BudgetPeriod.MONTHLY.name,
    val autoCurrency: String,
    val autoFrom: String? = null,
)

@Serializable
private data class BudgetLimitRecord(
    val budgetId: String,
    val start: String,
    val end: String,
    val amount: String,
    val currency: String,
    val automatic: Boolean = false,
)

@Serializable
private data class PiggyBankRecord(
    val name: String,
    val currency: String,
    val targetAmount: String? = null,
    val startDate: String? = null,
    val targetDate: String? = null,
    /** In link order. */
    val saved: List<SavedRecord>,
    val notes: String? = null,
    val order: Int,
    val groupId: String? = null,
)

@Serializable
private data class SavedRecord(val accountId: String, val amount: String)

@Serializable
private data class PiggyEventRecord(val piggyBankId: String, val journalId: String)

@Serializable
private data class SubscriptionRecord(
    val name: String,
    val currency: String,
    val amountMin: String,
    val amountMax: String,
    val date: String,
    val endDate: String? = null,
    val extensionDate: String? = null,
    val repeatFrequency: String,
    val skip: Int = 0,
    val notes: String? = null,
    val active: Boolean = true,
    val order: Int = 0,
    val groupId: String? = null,
    val updatedOn: String? = null,
)

@Serializable
private data class RuleGroupRecord(val title: String, val description: String? = null, val order: Int, val active: Boolean = true)

@Serializable
private data class RuleRecord(
    val groupId: String,
    val title: String,
    val description: String? = null,
    val order: Int,
    val active: Boolean = true,
    val strict: Boolean = true,
    val stopProcessing: Boolean = false,
    val moment: String,
    val triggers: List<TriggerRecord>,
    val actions: List<ActionRecord>,
)

@Serializable
private data class TriggerRecord(
    val type: String,
    val value: String = "",
    val prohibited: Boolean = false,
    val active: Boolean = true,
    val stopProcessing: Boolean = false,
)

@Serializable
private data class ActionRecord(
    val type: String,
    val value: String = "",
    val active: Boolean = true,
    val stopProcessing: Boolean = false,
)

@Serializable
private data class RecurrenceRecord(
    val type: String,
    val title: String,
    val description: String? = null,
    val firstDate: String,
    val latestDate: String? = null,
    val repeatUntil: String? = null,
    val nrOfRepetitions: Int? = null,
    val applyRules: Boolean = true,
    val active: Boolean = true,
    val notes: String? = null,
    val repetitions: List<RepetitionRecord>,
    val transactions: List<RecurrenceTransactionRecord>,
    val updatedOn: String? = null,
)

@Serializable
private data class RepetitionRecord(val id: String, val type: String, val moment: String = "", val skip: Int = 0, val weekend: String)

@Serializable
private data class RecurrenceTransactionRecord(
    val id: String,
    val amount: String,
    val currency: String,
    val foreignAmount: String? = null,
    val foreignCurrency: String? = null,
    val description: String,
    val sourceId: String,
    val destinationId: String,
    val categoryId: String? = null,
    val budgetId: String? = null,
    val subscriptionId: String? = null,
    val piggyBankId: String? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
private data class OriginRecord(val recurrenceId: String? = null, val occurrence: String? = null)

/** The recurrence that created a transaction and the occurrence it stands for (null = the day it is dated). */
internal data class RecurrenceOrigin(val recurrenceId: String?, val occurrence: LocalDate?)

/** By journal id. */
@Serializable
private data class TimesRecord(val journals: Map<String, JournalTimesRecord>)

/** ISO instants. @param created null = not known. @param changed null = not since [created]. */
@Serializable
private data class JournalTimesRecord(val created: String? = null, val changed: String? = null)

@Serializable
private data class LinkRecord(val typeId: String, val inward: String, val outward: String, val notes: String? = null)

@Serializable
private data class AttachmentRecord(
    val journalId: String,
    val filename: String,
    val title: String? = null,
    val mime: String? = null,
    val size: Long,
    val notes: String? = null,
    val createdAt: String? = null,
    val file: String,
    val key: String,
)

internal object LedgerRecords {

    fun newLedger(primaryCode: String): DemoLedger = DemoLedger(LocalCurrencies(primaryCode))

    fun backupMeta(meta: BackupMeta): StoredRecord = StoredRecord(RecordKind.META, META_BACKUP, json.encodeToString(meta))

    fun backupMetaOf(records: List<StoredRecord>): BackupMeta =
        records.firstOrNull { it.kind == RecordKind.META && it.id == META_BACKUP }?.let { decode { json.decodeFromString(it.json) } }
            ?: BackupMeta()

    /** What the ledger holds besides its objects, one record each. */
    fun singles(ledger: DemoLedger): List<StoredRecord> = listOfNotNull(
        StoredRecord(
            RecordKind.META,
            META_LEDGER,
            json.encodeToString(LedgerMeta(LOCAL_SCHEMA, ledger.primary.code)),
        ),
        StoredRecord(RecordKind.META, META_IDS, json.encodeToString(ledger.lastIds.toSortedMap().toMap())),
        StoredRecord(RecordKind.META, META_SCHEDULE, json.encodeToString(ScheduleMeta(ledger.scheduledThrough?.toString()))),
        ledger.suppressedAutoLimits.takeIf { it.isNotEmpty() }
            ?.let { StoredRecord(RecordKind.META, META_SUPPRESSED_LIMITS, json.encodeToString(it.sorted())) },
    )

    /** The records of [singles] among [records]; the others of their kind are no part of the ledger. */
    fun storedSingles(records: List<StoredRecord>): List<StoredRecord> =
        records.filter { it.kind == RecordKind.META && it.id != META_BACKUP }

    /** The version of the shapes. */
    fun isVersion(record: StoredRecord): Boolean = record.kind == RecordKind.META && record.id == META_LEDGER

    /**
     * The documents of a restored backup's app part ([LocalAppData]) as records, stored together with its ledger. One
     * record each, because a record has a size limit. The marker is there even when the backup had no such part.
     */
    fun restoredAppData(documents: Map<String, String>): List<StoredRecord> =
        documents.map { (name, text) -> StoredRecord(RecordKind.RESTORED_APP_DATA, APP_DOCUMENT + name, text) } +
            StoredRecord(RecordKind.RESTORED_APP_DATA, APP_MARKER, "{}")

    /** What [restoredAppData] stored and the app has not taken over yet, or null. */
    fun restoredAppDataOf(records: List<StoredRecord>): Map<String, String>? {
        val waiting = records.filter { it.kind == RecordKind.RESTORED_APP_DATA }.ifEmpty { return null }
        return waiting.filter { it.id.startsWith(APP_DOCUMENT) }.associate { it.id.removePrefix(APP_DOCUMENT) to it.json }
    }

    /** Every record of [ledger], without the backup note. */
    fun all(ledger: DemoLedger): List<StoredRecord> = buildList {
        addAll(singles(ledger))
        forEachEntity(ledger) { key, entity -> add(encode(key, entity)) }
    }

    inline fun forEachEntity(ledger: DemoLedger, action: (RecordKey, Any) -> Unit) {
        for (item in ledger.accounts) action(RecordKey(RecordKind.ACCOUNT, item.id), item)
        for (item in ledger.categories) action(RecordKey(RecordKind.CATEGORY, item.id), item)
        for (item in ledger.tags) action(RecordKey(RecordKind.TAG, item.id), item)
        for (item in ledger.objectGroups) action(RecordKey(RecordKind.OBJECT_GROUP, item.id), item)
        for (item in ledger.groups) action(RecordKey(RecordKind.TRANSACTION, item.id), item)
        for (item in ledger.budgets) action(RecordKey(RecordKind.BUDGET, item.id), item)
        for (item in ledger.budgetLimits) action(RecordKey(RecordKind.BUDGET_LIMIT, item.id), item)
        for (item in ledger.piggyBanks) action(RecordKey(RecordKind.PIGGY_BANK, item.id), item)
        for (item in ledger.piggyEvents) action(RecordKey(RecordKind.PIGGY_EVENT, "${item.piggyBankId}/${item.journalId}"), item)
        for (item in ledger.subscriptions) action(RecordKey(RecordKind.SUBSCRIPTION, item.id), item)
        for (item in ledger.ruleGroups) action(RecordKey(RecordKind.RULE_GROUP, item.id), item)
        for (item in ledger.rules) action(RecordKey(RecordKind.RULE, item.id), item)
        for (item in ledger.recurrences) action(RecordKey(RecordKind.RECURRENCE, item.id), item)
        // Also of deleted recurrences: the occurrence says that nobody typed the transaction (takeBackFutureTransactions).
        for (groupId in ledger.recurrenceOfGroup.keys + ledger.triggeredOccurrences.keys) {
            val origin = RecurrenceOrigin(ledger.recurrenceOfGroup[groupId], ledger.triggeredOccurrences[groupId])
            action(RecordKey(RecordKind.RECURRENCE_ORIGIN, groupId), origin)
        }
        for ((groupId, times) in ledger.groupTimes) action(RecordKey(RecordKind.TRANSACTION_TIMES, groupId), times)
        for (item in ledger.links) action(RecordKey(RecordKind.LINK, item.id), item)
        for (item in ledger.attachments) action(RecordKey(RecordKind.ATTACHMENT, item.attachment.id), item)
    }

    fun encode(key: RecordKey, entity: Any): StoredRecord = StoredRecord(
        kind = key.kind,
        id = key.id,
        json = when (entity) {
            is DemoAccount -> json.encodeToString(entity.toRecord())
            is DemoCategory -> json.encodeToString(CategoryRecord(entity.name, entity.notes, entity.groupId))
            is Tag -> json.encodeToString(TagRecord(entity.name, entity.description, entity.date?.toString()))
            is DemoObjectGroup -> json.encodeToString(ObjectGroupRecord(entity.title, entity.order))
            is TransactionGroup -> json.encodeToString(TransactionRecord(entity.title, entity.splits.map { it.toRecord() }))
            is DemoBudget -> json.encodeToString(entity.toRecord())
            is DemoBudgetLimit -> json.encodeToString(
                BudgetLimitRecord(
                    budgetId = entity.budgetId,
                    start = entity.start.toString(),
                    end = entity.end.toString(),
                    amount = entity.amount.toPlainString(),
                    currency = entity.currency.code,
                    automatic = entity.automatic,
                ),
            )
            is DemoPiggyBank -> json.encodeToString(entity.toRecord())
            is PiggyEvent -> json.encodeToString(PiggyEventRecord(entity.piggyBankId, entity.journalId))
            is DemoSubscription -> json.encodeToString(entity.toRecord())
            is DemoRuleGroup -> json.encodeToString(RuleGroupRecord(entity.title, entity.description, entity.order, entity.active))
            is DemoRule -> json.encodeToString(entity.toRecord())
            is DemoRecurrence -> json.encodeToString(entity.toRecord())
            is RecurrenceOrigin -> json.encodeToString(OriginRecord(entity.recurrenceId, entity.occurrence?.toString()))
            is GroupTimes -> json.encodeToString(entity.toRecord())
            is TransactionLink -> json.encodeToString(
                LinkRecord(entity.linkTypeId, entity.inwardJournalId, entity.outwardJournalId, entity.notes),
            )
            is LedgerAttachment -> json.encodeToString(entity.toRecord())
            else -> error("no stored shape for ${entity::class}")
        },
    )

    /** Builds the ledger from [records]. Throws [UnreadableStoreException] when they are damaged or too new. */
    fun ledgerOf(records: List<StoredRecord>): DemoLedger = decode {
        val byKind = records.groupBy { it.kind }
        fun metaOf(id: String) = byKind[RecordKind.META].orEmpty().firstOrNull { it.id == id }
            ?: throw UnreadableStoreException("missing record $id")
        val meta = json.decodeFromString<LedgerMeta>(metaOf(META_LEDGER).json)
        if (meta.schema > LOCAL_SCHEMA) throw NewerStoreException("data of a newer version of the app")
        val currencies = LocalCurrencies(meta.primaryCurrency)
        val ledger = DemoLedger(currencies)
        fun currency(code: String): Currency = currencies.stored(code) ?: throw UnreadableStoreException("unknown currency")

        byKind[RecordKind.OBJECT_GROUP].orEmpty().mapTo(ledger.objectGroups) {
            val record = json.decodeFromString<ObjectGroupRecord>(it.json)
            DemoObjectGroup(it.id, record.title, record.order)
        }
        byKind[RecordKind.ACCOUNT].orEmpty().mapTo(ledger.accounts) {
            json.decodeFromString<AccountRecord>(it.json).toAccount(it.id, ::currency)
        }
        byKind[RecordKind.CATEGORY].orEmpty().mapTo(ledger.categories) {
            val record = json.decodeFromString<CategoryRecord>(it.json)
            DemoCategory(it.id, record.name, record.notes, record.groupId)
        }
        byKind[RecordKind.TAG].orEmpty().mapTo(ledger.tags) {
            val record = json.decodeFromString<TagRecord>(it.json)
            Tag(it.id, record.name, record.description, record.date?.let(LocalDate::parse))
        }
        byKind[RecordKind.BUDGET].orEmpty().mapTo(ledger.budgets) {
            json.decodeFromString<BudgetRecord>(it.json).toBudget(it.id, ::currency)
        }
        byKind[RecordKind.BUDGET_LIMIT].orEmpty().mapTo(ledger.budgetLimits) {
            val record = json.decodeFromString<BudgetLimitRecord>(it.json)
            DemoBudgetLimit(
                id = it.id,
                budgetId = record.budgetId,
                start = LocalDate.parse(record.start),
                end = LocalDate.parse(record.end),
                amount = BigDecimal(record.amount).money(),
                currency = currency(record.currency),
                automatic = record.automatic,
            )
        }
        byKind[RecordKind.PIGGY_BANK].orEmpty().mapTo(ledger.piggyBanks) {
            json.decodeFromString<PiggyBankRecord>(it.json).toPiggyBank(it.id, ::currency)
        }
        byKind[RecordKind.PIGGY_EVENT].orEmpty().mapTo(ledger.piggyEvents) {
            val record = json.decodeFromString<PiggyEventRecord>(it.json)
            PiggyEvent(record.piggyBankId, record.journalId)
        }
        byKind[RecordKind.SUBSCRIPTION].orEmpty().mapTo(ledger.subscriptions) {
            json.decodeFromString<SubscriptionRecord>(it.json).toSubscription(it.id, ::currency)
        }
        byKind[RecordKind.RULE_GROUP].orEmpty().mapTo(ledger.ruleGroups) {
            val record = json.decodeFromString<RuleGroupRecord>(it.json)
            DemoRuleGroup(it.id, record.title, record.description, record.order, record.active)
        }
        byKind[RecordKind.RULE].orEmpty().mapTo(ledger.rules) { json.decodeFromString<RuleRecord>(it.json).toRule(it.id) }
        byKind[RecordKind.RECURRENCE].orEmpty().mapTo(ledger.recurrences) {
            json.decodeFromString<RecurrenceRecord>(it.json).toRecurrence(it.id, ::currency)
        }
        byKind[RecordKind.RECURRENCE_ORIGIN].orEmpty().forEach {
            val record = json.decodeFromString<OriginRecord>(it.json)
            if (record.recurrenceId != null) ledger.recurrenceOfGroup[it.id] = record.recurrenceId
            if (record.occurrence != null) ledger.triggeredOccurrences[it.id] = LocalDate.parse(record.occurrence)
        }
        byKind[RecordKind.LINK].orEmpty().mapTo(ledger.links) {
            val record = json.decodeFromString<LinkRecord>(it.json)
            TransactionLink(it.id, record.typeId, record.inward, record.outward, record.notes)
        }
        byKind[RecordKind.ATTACHMENT].orEmpty().mapTo(ledger.attachments) {
            json.decodeFromString<AttachmentRecord>(it.json).toAttachment(it.id)
        }
        byKind[RecordKind.META].orEmpty().firstOrNull { it.id == META_SUPPRESSED_LIMITS }?.let {
            ledger.suppressedAutoLimits += json.decodeFromString<List<String>>(it.json)
        }
        byKind[RecordKind.META].orEmpty().firstOrNull { it.id == META_SCHEDULE }?.let {
            ledger.scheduledThrough = json.decodeFromString<ScheduleMeta>(it.json).through?.let(LocalDate::parse)
        }
        val names = Names(
            accounts = ledger.accounts.associateBy { it.id },
            categories = ledger.categories.associateBy { it.id },
            budgets = ledger.budgets.associateBy { it.id },
            subscriptions = ledger.subscriptions.associateBy { it.id },
            withAttachments = ledger.attachments.mapNotNullTo(HashSet()) { it.attachment.journalId },
        )
        byKind[RecordKind.TRANSACTION].orEmpty().mapTo(ledger.groups) {
            val record = json.decodeFromString<TransactionRecord>(it.json)
            if (record.splits.isEmpty()) throw UnreadableStoreException("transaction without splits")
            TransactionGroup(it.id, record.title, record.splits.map { split -> split.toSplit(names, ::currency) })
        }
        byKind[RecordKind.TRANSACTION_TIMES].orEmpty().forEach {
            ledger.groupTimes[it.id] = json.decodeFromString<TimesRecord>(it.json).toTimes()
        }
        ledger.lastIds = lastIds(ledger, json.decodeFromString(metaOf(META_IDS).json))
        ledger.invalidate()
        ledger
    }

    /** The stored last ids, never below an id in use (a new object must not replace an old one). */
    private fun lastIds(ledger: DemoLedger, stored: Map<String, Int>): Map<String, Int> {
        fun highest(ids: Sequence<String>) = ids.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0
        val used = mapOf(
            DemoLedger.KIND_ACCOUNT to highest(ledger.accounts.asSequence().map { it.id }),
            DemoLedger.KIND_CATEGORY to highest(ledger.categories.asSequence().map { it.id }),
            DemoLedger.KIND_TAG to highest(ledger.tags.asSequence().map { it.id }),
            DemoLedger.KIND_OBJECT_GROUP to highest(ledger.objectGroups.asSequence().map { it.id }),
            DemoLedger.KIND_GROUP to highest(ledger.groups.asSequence().map { it.id }),
            DemoLedger.KIND_JOURNAL to highest(ledger.groups.asSequence().flatMap { it.splits }.map { it.journalId }),
            DemoLedger.KIND_BUDGET to highest(ledger.budgets.asSequence().map { it.id }),
            DemoLedger.KIND_BUDGET_LIMIT to highest(ledger.budgetLimits.asSequence().map { it.id }),
            DemoLedger.KIND_PIGGY_BANK to highest(ledger.piggyBanks.asSequence().map { it.id }),
            DemoLedger.KIND_SUBSCRIPTION to highest(ledger.subscriptions.asSequence().map { it.id }),
            DemoLedger.KIND_RULE_GROUP to highest(ledger.ruleGroups.asSequence().map { it.id }),
            DemoLedger.KIND_RULE to highest(ledger.rules.asSequence().map { it.id }),
            DemoLedger.KIND_RECURRENCE to highest(ledger.recurrences.asSequence().map { it.id }),
            DemoLedger.KIND_REPETITION to
                highest(ledger.recurrences.asSequence().flatMap { it.repetitions }.map { it.id }),
            DemoLedger.KIND_RECURRENCE_TRANSACTION to
                highest(ledger.recurrences.asSequence().flatMap { it.transactions }.map { it.id }),
            DemoLedger.KIND_LINK to highest(ledger.links.asSequence().map { it.id }),
            DemoLedger.KIND_ATTACHMENT to highest(ledger.attachments.asSequence().map { it.attachment.id }),
        )
        return stored + used.filterValues { it > 0 }.mapValues { (kind, id) -> maxOf(id, stored[kind] ?: 0) }
    }

    /** Turns every way a record can be malformed into [UnreadableStoreException]. */
    private inline fun <T> decode(block: () -> T): T = try {
        block()
    } catch (e: SerializationException) {
        throw UnreadableStoreException("malformed record", e)
    } catch (e: IllegalArgumentException) { // enum names, amounts
        throw UnreadableStoreException("malformed value", e)
    } catch (e: java.time.DateTimeException) {
        throw UnreadableStoreException("malformed date", e)
    }

    private fun DemoAccount.toRecord() = AccountRecord(
        name = name,
        type = type.name,
        currency = currency.code,
        role = role,
        openingBalance = openingBalance.toPlainString(),
        openingBalanceDate = openingBalanceDate?.toString(),
        active = active,
        includeInNetWorth = includeInNetWorth,
        accountNumber = accountNumber,
        iban = iban,
        bic = bic,
        liabilityType = liabilityType,
        liabilityDirection = liabilityDirection,
        interest = interest?.toPlainString(),
        interestPeriod = interestPeriod,
        virtualBalance = virtualBalance?.toPlainString(),
        monthlyPaymentDate = monthlyPaymentDate?.toString(),
        notes = notes,
        order = order,
        groupId = groupId,
    )

    private fun AccountRecord.toAccount(id: String, currencyOf: (String) -> Currency) = DemoAccount(
        id = id,
        name = name,
        type = AccountType.valueOf(type),
        role = role,
        currency = currencyOf(currency),
        openingBalance = BigDecimal(openingBalance).money(),
        openingBalanceDate = openingBalanceDate?.let(LocalDate::parse),
        active = active,
        includeInNetWorth = includeInNetWorth,
        accountNumber = accountNumber,
        iban = iban,
        bic = bic,
        liabilityType = liabilityType,
        liabilityDirection = liabilityDirection,
        interest = interest?.let(::BigDecimal),
        interestPeriod = interestPeriod,
        virtualBalance = virtualBalance?.let(::BigDecimal),
        monthlyPaymentDate = monthlyPaymentDate?.let(LocalDate::parse),
        notes = notes,
        order = order,
        groupId = groupId,
    )

    private fun TransactionSplit.toRecord() = SplitRecord(
        journalId = journalId,
        type = type.name,
        date = date.toString(),
        amount = amount.toPlainString(),
        currency = currency.code,
        foreignAmount = foreignAmount?.toPlainString(),
        foreignCurrency = foreignCurrency?.code,
        description = description,
        sourceId = sourceId,
        destinationId = destinationId,
        categoryId = categoryId,
        tags = tags,
        notes = notes,
        reconciled = reconciled,
        order = order,
        externalId = externalId,
        budgetId = budgetId,
        subscriptionId = subscriptionId,
    )

    /** What the splits only refer to by id. */
    private class Names(
        val accounts: Map<String, DemoAccount>,
        val categories: Map<String, DemoCategory>,
        val budgets: Map<String, DemoBudget>,
        val subscriptions: Map<String, DemoSubscription>,
        /** Journal ids. */
        val withAttachments: Set<String>,
    )

    private fun SplitRecord.toSplit(names: Names, currencyOf: (String) -> Currency): TransactionSplit {
        val source = sourceId?.let { names.accounts[it] }
        val destination = destinationId?.let { names.accounts[it] }
        val category = categoryId?.let { names.categories[it] }
        val budget = budgetId?.let { names.budgets[it] }
        val subscription = subscriptionId?.let { names.subscriptions[it] }
        return TransactionSplit(
            journalId = journalId,
            type = TransactionType.valueOf(type),
            date = OffsetDateTime.parse(date),
            amount = BigDecimal(amount),
            currency = currencyOf(currency),
            foreignAmount = foreignAmount?.let(::BigDecimal),
            foreignCurrency = foreignCurrency?.let(currencyOf),
            description = description,
            sourceId = source?.id,
            sourceName = source?.name,
            sourceType = source?.displayType(),
            destinationId = destination?.id,
            destinationName = destination?.name,
            destinationType = destination?.displayType(),
            categoryId = category?.id,
            categoryName = category?.name,
            budgetId = budget?.id,
            budgetName = budget?.name,
            subscriptionId = subscription?.id,
            subscriptionName = subscription?.name,
            tags = tags,
            notes = notes,
            reconciled = reconciled,
            hasAttachments = journalId in names.withAttachments,
            order = order,
            externalId = externalId,
        )
    }

    private fun GroupTimes.toRecord() = TimesRecord(
        journals.mapValues { (_, times) ->
            JournalTimesRecord(times.created?.toString(), times.changed.takeIf { it != times.created }?.toString())
        },
    )

    private fun TimesRecord.toTimes() = GroupTimes(
        journals.mapValues { (_, record) ->
            val created = record.created?.let(Instant::parse)
            val changed = record.changed?.let(Instant::parse) ?: created
            JournalTimes(created, changed ?: throw UnreadableStoreException("transaction times without a time"))
        },
    )

    private fun DemoBudget.toRecord() = BudgetRecord(
        name = name,
        active = active,
        notes = notes,
        order = order,
        autoType = autoType.name,
        autoAmount = autoAmount?.toPlainString(),
        autoPeriod = autoPeriod.name,
        autoCurrency = autoCurrency.code,
        autoFrom = autoFrom?.toString(),
    )

    private fun BudgetRecord.toBudget(id: String, currencyOf: (String) -> Currency) = DemoBudget(
        id = id,
        name = name,
        active = active,
        notes = notes,
        order = order,
        autoType = AutoBudgetType.valueOf(autoType),
        autoAmount = autoAmount?.let(::BigDecimal),
        autoPeriod = BudgetPeriod.valueOf(autoPeriod),
        autoCurrency = currencyOf(autoCurrency),
        autoFrom = autoFrom?.let(LocalDate::parse),
    )

    private fun DemoPiggyBank.toRecord() = PiggyBankRecord(
        name = name,
        currency = currency.code,
        targetAmount = targetAmount?.toPlainString(),
        startDate = startDate?.toString(),
        targetDate = targetDate?.toString(),
        saved = savedByAccount.map { (accountId, amount) -> SavedRecord(accountId, amount.toPlainString()) },
        notes = notes,
        order = order,
        groupId = groupId,
    )

    private fun PiggyBankRecord.toPiggyBank(id: String, currencyOf: (String) -> Currency) = DemoPiggyBank(
        id = id,
        name = name,
        currency = currencyOf(currency),
        targetAmount = targetAmount?.let(::BigDecimal),
        startDate = startDate?.let(LocalDate::parse),
        targetDate = targetDate?.let(LocalDate::parse),
        savedByAccount = saved.associateTo(LinkedHashMap()) { it.accountId to BigDecimal(it.amount).money() },
        notes = notes,
        order = order,
        groupId = groupId,
    )

    private fun DemoSubscription.toRecord() = SubscriptionRecord(
        name = name,
        currency = currency.code,
        amountMin = amountMin.toPlainString(),
        amountMax = amountMax.toPlainString(),
        date = date.toString(),
        endDate = endDate?.toString(),
        extensionDate = extensionDate?.toString(),
        repeatFrequency = repeatFrequency,
        skip = skip,
        notes = notes,
        active = active,
        order = order,
        groupId = groupId,
        updatedOn = updatedOn?.toString(),
    )

    private fun SubscriptionRecord.toSubscription(id: String, currencyOf: (String) -> Currency) = DemoSubscription(
        id = id,
        name = name,
        currency = currencyOf(currency),
        amountMin = BigDecimal(amountMin),
        amountMax = BigDecimal(amountMax),
        date = LocalDate.parse(date),
        endDate = endDate?.let(LocalDate::parse),
        extensionDate = extensionDate?.let(LocalDate::parse),
        repeatFrequency = repeatFrequency,
        skip = skip,
        notes = notes,
        active = active,
        order = order,
        groupId = groupId,
        updatedOn = updatedOn?.let(LocalDate::parse),
    )

    private fun DemoRule.toRecord() = RuleRecord(
        groupId = groupId,
        title = title,
        description = description,
        order = order,
        active = active,
        strict = strict,
        stopProcessing = stopProcessing,
        moment = moment.name,
        triggers = triggers.map { TriggerRecord(it.type, it.value, it.prohibited, it.active, it.stopProcessing) },
        actions = actions.map { ActionRecord(it.type, it.value, it.active, it.stopProcessing) },
    )

    private fun RuleRecord.toRule(id: String) = DemoRule(
        id = id,
        groupId = groupId,
        title = title,
        description = description,
        order = order,
        active = active,
        strict = strict,
        stopProcessing = stopProcessing,
        moment = RuleTriggerMoment.valueOf(moment),
        triggers = triggers.map { RuleTrigger(it.type, it.value, it.prohibited, it.active, it.stopProcessing) },
        actions = actions.map { RuleAction(it.type, it.value, it.active, it.stopProcessing) },
    )

    private fun DemoRecurrence.toRecord() = RecurrenceRecord(
        type = type.name,
        title = title,
        description = description,
        firstDate = firstDate.toString(),
        latestDate = latestDate?.toString(),
        updatedOn = updatedOn?.toString(),
        repeatUntil = repeatUntil?.toString(),
        nrOfRepetitions = nrOfRepetitions,
        applyRules = applyRules,
        active = active,
        notes = notes,
        repetitions = repetitions.map { RepetitionRecord(it.id, it.type.name, it.moment, it.skip, it.weekend.name) },
        transactions = transactions.map {
            RecurrenceTransactionRecord(
                id = it.id,
                amount = it.amount.toPlainString(),
                currency = it.currency.code,
                foreignAmount = it.foreignAmount?.toPlainString(),
                foreignCurrency = it.foreignCurrency?.code,
                description = it.description,
                sourceId = it.sourceId,
                destinationId = it.destinationId,
                categoryId = it.categoryId,
                budgetId = it.budgetId,
                subscriptionId = it.subscriptionId,
                piggyBankId = it.piggyBankId,
                tags = it.tags,
            )
        },
    )

    private fun RecurrenceRecord.toRecurrence(id: String, currencyOf: (String) -> Currency) = DemoRecurrence(
        id = id,
        type = TransactionType.valueOf(type),
        title = title,
        description = description,
        firstDate = LocalDate.parse(firstDate),
        latestDate = latestDate?.let(LocalDate::parse),
        updatedOn = updatedOn?.let(LocalDate::parse),
        repeatUntil = repeatUntil?.let(LocalDate::parse),
        nrOfRepetitions = nrOfRepetitions,
        applyRules = applyRules,
        active = active,
        notes = notes,
        repetitions = repetitions.map {
            DemoRepetition(it.id, RepetitionType.valueOf(it.type), it.moment, it.skip, WeekendHandling.valueOf(it.weekend))
        },
        transactions = transactions.map {
            DemoRecurrenceTransaction(
                id = it.id,
                amount = BigDecimal(it.amount),
                currency = currencyOf(it.currency),
                foreignAmount = it.foreignAmount?.let(::BigDecimal),
                foreignCurrency = it.foreignCurrency?.let(currencyOf),
                description = it.description,
                sourceId = it.sourceId,
                destinationId = it.destinationId,
                categoryId = it.categoryId,
                budgetId = it.budgetId,
                subscriptionId = it.subscriptionId,
                piggyBankId = it.piggyBankId,
                tags = it.tags,
            )
        },
    )

    private fun LedgerAttachment.toRecord() = AttachmentRecord(
        journalId = attachment.journalId.orEmpty(),
        filename = attachment.filename,
        title = attachment.title,
        mime = attachment.mime,
        size = attachment.size,
        notes = attachment.notes,
        createdAt = attachment.createdAt?.toString(),
        file = file,
        key = key,
    )

    private fun AttachmentRecord.toAttachment(id: String): LedgerAttachment {
        if (!LocalFiles.isName(file)) throw UnreadableStoreException("invalid file name")
        return LedgerAttachment(
            attachment = Attachment(
                id = id,
                filename = filename,
                title = title,
                mime = mime,
                size = size,
                journalId = journalId,
                notes = notes,
                createdAt = createdAt?.let(OffsetDateTime::parse),
            ),
            file = file,
            key = key,
        )
    }
}

/** What the store holds, to find out what a write changed: objects are immutable, so identity settles most of them. */
internal class StoredState private constructor() {
    private val entities = HashMap<RecordKey, Any>()
    private var singles: Map<RecordKey, String> = emptyMap()

    class Changes(val upserts: List<StoredRecord>, val deletes: List<RecordKey>, val accept: () -> Unit) {
        val isEmpty: Boolean get() = upserts.isEmpty() && deletes.isEmpty()
    }

    /** The difference between [ledger] and the store; [Changes.accept] once it has been stored. */
    fun changes(ledger: DemoLedger): Changes {
        val changed = ArrayList<Pair<RecordKey, Any>>()
        val present = HashSet<RecordKey>(entities.size * 2)
        LedgerRecords.forEachEntity(ledger) { key, entity ->
            present += key
            val stored = entities[key]
            if (stored !== entity && stored != entity) changed += key to entity
        }
        val current = LedgerRecords.singles(ledger)
        val deletes = entities.keys.filter { it !in present } +
            singles.keys.filter { key -> current.none { it.kind == key.kind && it.id == key.id } }
        val upserts = changed.mapTo(ArrayList()) { (key, entity) -> LedgerRecords.encode(key, entity) }
        // The version alone is no change: it is stored together with the first real one.
        val changedSingles = current.filter { singles[RecordKey(it.kind, it.id)] != it.json }
        if (upserts.isNotEmpty() || deletes.isNotEmpty() || changedSingles.any { !LedgerRecords.isVersion(it) }) {
            upserts += changedSingles
        }
        return Changes(upserts, deletes) {
            for ((key, entity) in changed) entities[key] = entity
            for (key in deletes) entities.remove(key)
            singles = current.associate { RecordKey(it.kind, it.id) to it.json }
        }
    }

    companion object {
        /** The state of a store that holds [records], from which [ledger] was built. */
        fun of(ledger: DemoLedger, records: List<StoredRecord>) = StoredState().apply {
            LedgerRecords.forEachEntity(ledger) { key, entity -> entities[key] = entity }
            singles = LedgerRecords.storedSingles(records).associate { RecordKey(it.kind, it.id) to it.json }
        }
    }
}
