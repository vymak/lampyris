package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.LedgerFireflyRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant

/** How well the offline data is backed up. [lastBackup] null = never; [changes] = writes since then. */
data class LocalBackupStatus(val lastBackup: Instant?, val changes: Int)

/**
 * The offline mode ([cz.vymak.lampyris.domain.ConnectionMode.LOCAL]): the user's own data, only in this phone and
 * encrypted ([LocalStore]). The whole ledger is kept in memory while the app runs and computes everything the server
 * would; every write is stored before it is reported as done. A write that cannot be stored throws
 * [FireflyException.LocalData] and the ledger is read from the store again, so the screens never show what is not saved.
 *
 * Budgets, piggy banks, subscriptions, rules and recurring transactions do not exist here (see
 * [LocalManagementRepository]). Data that cannot be read is never replaced or deleted without the user asking for it.
 */
class LocalFireflyRepository internal constructor(
    private val store: LocalStore,
    clock: Clock = Clock.systemDefaultZone(),
) : LedgerFireflyRepository(clock) {

    private class Opened(val ledger: DemoLedger, val stored: StoredState, var backup: BackupMeta)

    /** Null until first use and after a failed write. Guarded by [mutex]. */
    private var opened: Opened? = null

    private val mutableBackupStatus = MutableStateFlow<LocalBackupStatus?>(null)

    /** Null until the data has been read. */
    val backupStatus: StateFlow<LocalBackupStatus?> = mutableBackupStatus.asStateFlow()

    override fun openLedger(): DemoLedger = open().ledger

    private fun open(): Opened {
        opened?.let { return it }
        val records = try {
            store.load()
        } catch (e: Exception) {
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.UNREADABLE, e)
        }
        return opened(records).also(::show)
    }

    private fun opened(records: List<StoredRecord>): Opened = try {
        val ledger = LedgerRecords.ledgerOf(records)
        Opened(ledger, StoredState.of(ledger), LedgerRecords.backupMetaOf(records))
    } catch (e: UnreadableStoreException) {
        throw FireflyException.LocalData(FireflyException.LocalData.Reason.UNREADABLE, e)
    }

    private fun show(value: Opened) {
        opened = value
        publishStatus(value.backup)
    }

    private fun publishStatus(meta: BackupMeta) {
        val at = meta.at?.let { runCatching { Instant.parse(it) }.getOrNull() }
        mutableBackupStatus.value = LocalBackupStatus(at, meta.changes)
    }

    override fun commit(ledger: DemoLedger) {
        val current = checkNotNull(opened)
        try {
            // The store has no shape for these; losing them silently would be worse than failing.
            check(
                ledger.budgets.isEmpty() && ledger.piggyBanks.isEmpty() && ledger.subscriptions.isEmpty() &&
                    ledger.rules.isEmpty() && ledger.ruleGroups.isEmpty() && ledger.recurrences.isEmpty(),
            ) { "objects the offline mode does not store" }
            val changes = current.stored.changes(ledger)
            if (changes.isEmpty) return
            val backup = current.backup.copy(changes = current.backup.changes + 1)
            store.apply(changes.upserts + LedgerRecords.backupMeta(backup), changes.deletes)
            changes.accept()
            current.backup = backup
            publishStatus(backup)
        } catch (e: Exception) {
            opened = null // the next read takes the last stored state
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
        }
    }

    override fun rollback(ledger: DemoLedger) {
        val current = opened ?: return
        // Almost every failure is a validation before any change; only a half-done change needs a fresh copy.
        if (!current.stored.changes(ledger).isEmpty) opened = null
    }

    override suspend fun serverInfo(): ServerInfo =
        ServerInfo(version = "local", apiVersion = "local", userEmail = null, primaryCurrency = primaryCurrency())

    // ---- Start, backup, restore, delete ----

    /** There is data in the phone already, also when it cannot be read. It is never replaced without asking. */
    suspend fun hasData(): Boolean = locked { store.hasData() }

    /** Starts with no data and [primaryCurrencyCode] as the main currency. Whatever was stored before is replaced. */
    suspend fun create(primaryCurrencyCode: String) {
        replaceWith(LedgerRecords.all(LedgerRecords.newLedger(primaryCurrencyCode)) + LedgerRecords.backupMeta(BackupMeta()))
    }

    /** The whole content as an encrypted backup file and the time of its making for [markBackedUp]. */
    suspend fun exportBackup(password: String): LocalBackup {
        val at = Instant.now(clock)
        val (records, writes) = locked {
            val current = open()
            LedgerRecords.all(current.ledger) + LedgerRecords.backupMeta(BackupMeta(at.toString())) to current.backup.changes
        }
        val bytes = withContext(Dispatchers.Default) { BackupFile.write(records, password) }
        return LocalBackup(bytes, at, writes)
    }

    /** [backup] has been written to its place: remembers it. Writes made meanwhile still count as not backed up. */
    suspend fun markBackedUp(backup: LocalBackup) = locked {
        val current = open()
        val meta = BackupMeta(backup.at.toString(), (current.backup.changes - backup.writes).coerceAtLeast(0))
        try {
            store.apply(listOf(LedgerRecords.backupMeta(meta)), emptyList())
        } catch (e: Exception) {
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
        }
        current.backup = meta
        publishStatus(meta)
    }

    /**
     * Replaces everything with the content of a backup file. It is decrypted and read in full first, so a wrong
     * password or a damaged file changes nothing. Throws [BackupException] or [FireflyException.LocalData].
     */
    suspend fun restore(file: ByteArray, password: String) {
        val records = withContext(Dispatchers.Default) {
            val records = BackupFile.read(file, password)
            try {
                LedgerRecords.ledgerOf(records)
            } catch (e: UnreadableStoreException) {
                throw BackupException(BackupException.Reason.TOO_NEW, e)
            }
            records
        }
        replaceWith(records)
    }

    private suspend fun replaceWith(records: List<StoredRecord>) {
        withContext(NonCancellable) {
            locked {
                val fresh = opened(records)
                try {
                    store.replaceAll(records)
                } catch (e: Exception) {
                    throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
                }
                show(fresh)
            }
            notifyChanged()
        }
    }

    /** Deletes the data and its key for good. */
    suspend fun deleteAll() = withContext(NonCancellable) {
        locked {
            opened = null
            mutableBackupStatus.value = null
            store.destroy()
        }
    }

    /** The UI language changed: names of currencies and the sorting follow it on the next read. */
    suspend fun onLanguageChanged() = locked { opened = null }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }
}

/** A finished backup file ([bytes]) with the state it holds. */
class LocalBackup internal constructor(val bytes: ByteArray, internal val at: Instant, internal val writes: Int)
