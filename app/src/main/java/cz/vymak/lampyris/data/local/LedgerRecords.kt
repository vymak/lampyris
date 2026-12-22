package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoAccount
import cz.vymak.lampyris.data.demo.DemoCategory
import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.DemoObjectGroup
import cz.vymak.lampyris.data.demo.displayType
import cz.vymak.lampyris.data.demo.money
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * The stored shapes of the offline data, kept apart from the ledger's classes so that these can change freely. Amounts
 * and dates are strings. Names of accounts and categories are not repeated in transactions (only ids); they are put
 * back when the ledger is built. Both the database and the backup file use these records.
 */

/** Version of the shapes below; data of a newer version is refused instead of being read in part. */
internal const val LOCAL_SCHEMA = 1

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

internal object RecordKind {
    const val META = "meta"
    const val ACCOUNT = "account"
    const val CATEGORY = "category"
    const val TAG = "tag"
    const val OBJECT_GROUP = "object_group"
    const val TRANSACTION = "transaction"
}

private const val META_LEDGER = "ledger"
private const val META_IDS = "ids"
private const val META_BACKUP = "backup"

@Serializable
private data class LedgerMeta(val schema: Int, val primaryCurrency: String)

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
)

internal object LedgerRecords {

    fun newLedger(primaryCode: String): DemoLedger = DemoLedger(LocalCurrencies(primaryCode))

    fun backupMeta(meta: BackupMeta): StoredRecord = StoredRecord(RecordKind.META, META_BACKUP, json.encodeToString(meta))

    fun backupMetaOf(records: List<StoredRecord>): BackupMeta =
        records.firstOrNull { it.kind == RecordKind.META && it.id == META_BACKUP }?.let { decode { json.decodeFromString(it.json) } }
            ?: BackupMeta()

    fun idsRecord(ids: Map<String, Int>): StoredRecord = StoredRecord(RecordKind.META, META_IDS, json.encodeToString(ids))

    /** Every record of [ledger], without the backup note. */
    fun all(ledger: DemoLedger): List<StoredRecord> = buildList {
        add(StoredRecord(RecordKind.META, META_LEDGER, json.encodeToString(LedgerMeta(LOCAL_SCHEMA, ledger.primary.code))))
        add(idsRecord(ledger.lastIds))
        forEachEntity(ledger) { key, entity -> add(encode(key, entity)) }
    }

    inline fun forEachEntity(ledger: DemoLedger, action: (RecordKey, Any) -> Unit) {
        for (item in ledger.accounts) action(RecordKey(RecordKind.ACCOUNT, item.id), item)
        for (item in ledger.categories) action(RecordKey(RecordKind.CATEGORY, item.id), item)
        for (item in ledger.tags) action(RecordKey(RecordKind.TAG, item.id), item)
        for (item in ledger.objectGroups) action(RecordKey(RecordKind.OBJECT_GROUP, item.id), item)
        for (item in ledger.groups) action(RecordKey(RecordKind.TRANSACTION, item.id), item)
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
            else -> error("no stored shape for ${entity::class}")
        },
    )

    /** Builds the ledger from [records]. Throws [UnreadableStoreException] when they are damaged or too new. */
    fun ledgerOf(records: List<StoredRecord>): DemoLedger = decode {
        val byKind = records.groupBy { it.kind }
        fun metaOf(id: String) = byKind[RecordKind.META].orEmpty().firstOrNull { it.id == id }
            ?: throw UnreadableStoreException("missing record $id")
        val meta = json.decodeFromString<LedgerMeta>(metaOf(META_LEDGER).json)
        if (meta.schema > LOCAL_SCHEMA) throw UnreadableStoreException("data of a newer version of the app")
        val ledger = newLedger(meta.primaryCurrency)
        fun currency(code: String): Currency =
            ledger.currencies.byCode(code) ?: throw UnreadableStoreException("unknown currency")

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
        val accounts = ledger.accounts.associateBy { it.id }
        val categories = ledger.categories.associateBy { it.id }
        byKind[RecordKind.TRANSACTION].orEmpty().mapTo(ledger.groups) {
            val record = json.decodeFromString<TransactionRecord>(it.json)
            if (record.splits.isEmpty()) throw UnreadableStoreException("transaction without splits")
            TransactionGroup(it.id, record.title, record.splits.map { split -> split.toSplit(accounts, categories, ::currency) })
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
        )
        return stored + used.mapValues { (kind, id) -> maxOf(id, stored[kind] ?: 0) }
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
    )

    private fun SplitRecord.toSplit(
        accounts: Map<String, DemoAccount>,
        categories: Map<String, DemoCategory>,
        currencyOf: (String) -> Currency,
    ): TransactionSplit {
        val source = sourceId?.let { accounts[it] }
        val destination = destinationId?.let { accounts[it] }
        val category = categoryId?.let { categories[it] }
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
            budgetId = null,
            budgetName = null,
            subscriptionId = null,
            subscriptionName = null,
            tags = tags,
            notes = notes,
            reconciled = reconciled,
            hasAttachments = false,
            order = order,
            externalId = externalId,
        )
    }
}

/** What the store holds, to find out what a write changed: objects are immutable, so identity settles most of them. */
internal class StoredState {
    private val entities = HashMap<RecordKey, Any>()
    private var ids: Map<String, Int> = emptyMap()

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
        val deletes = entities.keys.filter { it !in present }
        val lastIds = ledger.lastIds
        val upserts = changed.mapTo(ArrayList()) { (key, entity) -> LedgerRecords.encode(key, entity) }
        if (lastIds != ids) upserts += LedgerRecords.idsRecord(lastIds)
        return Changes(upserts, deletes) {
            for ((key, entity) in changed) entities[key] = entity
            for (key in deletes) entities.remove(key)
            ids = lastIds
        }
    }

    companion object {
        /** The state of a store that holds exactly [ledger]. */
        fun of(ledger: DemoLedger) = StoredState().apply { changes(ledger).accept() }
    }
}
