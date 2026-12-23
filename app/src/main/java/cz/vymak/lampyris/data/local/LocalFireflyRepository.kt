package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoLedger
import cz.vymak.lampyris.data.demo.LedgerFireflyRepository
import cz.vymak.lampyris.data.demo.clockIsBehind
import cz.vymak.lampyris.data.demo.goBackTo
import cz.vymak.lampyris.data.demo.migrate
import cz.vymak.lampyris.data.demo.runDaily
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** How well the offline data is backed up. [lastBackup] null = never; [changes] = writes since then. */
data class LocalBackupStatus(val lastBackup: Instant?, val changes: Int)

/**
 * The phone shows [today], but the data has already got to [through]: due transactions and limits are made up to that
 * day. One of the two is wrong, see [clockIsBehind].
 */
data class LocalDateDoubt(val today: LocalDate, val through: LocalDate)

/**
 * The offline mode ([cz.vymak.lampyris.domain.ConnectionMode.LOCAL]): the user's own data, only in this phone and
 * encrypted ([LocalStore]). The whole ledger is kept in memory while the app runs and computes everything the server
 * would; every write is stored before it is reported as done. A write that cannot be stored throws
 * [FireflyException.LocalData] and the ledger is read from the store again, so the screens never show what is not saved.
 *
 * Data that cannot be read is never replaced or deleted without the user asking for it.
 */
class LocalFireflyRepository internal constructor(
    private val store: LocalStore,
    internal val files: LocalFiles,
    clock: Clock = DeviceClock,
) : LedgerFireflyRepository(clock) {

    private class Opened(
        val ledger: DemoLedger,
        val stored: StoredState,
        var backup: BackupMeta,
        /** See [restoredAppData]. */
        var restoredApp: Map<String, String>?,
    ) {
        /** Names of the attachments' files that belong to the stored records. */
        var fileNames: Set<String> = ledger.fileNames()

        /** The day [runAutomatic] was last done for; null before the first time and when it has to be done again. */
        var automaticDay: LocalDate? = null
    }

    /** When [runAutomatic] has failed, for the pause before it is tried again; null after a success. */
    private var automaticFailed: Instant? = null

    /** Null until first use and after a failed write. Guarded by [mutex]. */
    private var opened: Opened? = null

    private val mutableBackupStatus = MutableStateFlow<LocalBackupStatus?>(null)

    /** Null until the data has been read. */
    val backupStatus: StateFlow<LocalBackupStatus?> = mutableBackupStatus.asStateFlow()

    private val mutableRestoredAppData = MutableStateFlow<Map<String, String>?>(null)

    /**
     * What the last restored backup says about the app's own data ([LocalAppData]), until [restoredAppDataTaken]; null
     * when nothing waits. It is stored in one transaction with the restored ledger, so templates and limits of the
     * replaced data are never left with the new ids, even when the app is killed in between.
     */
    internal val restoredAppData: StateFlow<Map<String, String>?> = mutableRestoredAppData.asStateFlow()

    /**
     * Records of [restoredAppData] the app has taken over, but which could not be removed from the store: the next write
     * takes them along, and until then they are not offered again. Not in [Opened], a failed write drops that one.
     * Guarded by [mutex].
     */
    private var takenAppData: List<RecordKey> = emptyList()

    /** So many [whileRestoring] run now: [commit] takes no change meanwhile. */
    private val restoring = AtomicInteger()

    private val mutableUnreadable = MutableStateFlow(false)

    /** The stored data could not be read the last time; a restored backup or new data ends it. */
    val unreadable: StateFlow<Boolean> = mutableUnreadable.asStateFlow()

    private val mutableDateDoubt = MutableStateFlow<LocalDateDoubt?>(null)

    /**
     * Not null while the phone's date is earlier than the data ([LocalDateDoubt]): nothing is made by itself then, and
     * only the user can say that the date is right ([confirmToday]). Every use of the data keeps it current, and it ends
     * on its own when the date is right again.
     */
    val dateDoubt: StateFlow<LocalDateDoubt?> = mutableDateDoubt.asStateFlow()

    override fun openLedger(): DemoLedger {
        val current = open()
        if (current.automaticDay != today() && mayRunAutomatic()) runAutomatic(current)
        return open().ledger.also(::publishDateDoubt)
    }

    private fun publishDateDoubt(ledger: DemoLedger) {
        val today = today()
        mutableDateDoubt.value = ledger.scheduledThrough?.takeIf { ledger.clockIsBehind(today) }?.let { LocalDateDoubt(today, it) }
    }

    /**
     * The user says that the date of [doubt] is right: what was made for later days and nobody has touched goes, and the
     * automatic runs go on from here. Does nothing when the phone shows another day by now, because that is not what the
     * user has answered.
     */
    suspend fun confirmToday(doubt: LocalDateDoubt) {
        writeLedger(byUser = false) { today ->
            if (doubt == mutableDateDoubt.value && doubt.today == today) {
                goBackTo(today)
                opened?.automaticDay = null
            }
        }
        catchUp()
    }

    private fun mayRunAutomatic(): Boolean {
        val waited = Duration.between(automaticFailed ?: return true, clock.instant())
        return waited.isNegative || waited >= AUTOMATIC_RETRY // negative: the clock was set back since
    }

    /**
     * Makes what is due by now. Any read does it first; this one is for a screen that was left open and does not read
     * anything by itself.
     */
    suspend fun catchUp() {
        readLedger { }
    }

    /**
     * What the ledger does by itself before the first read after opening and of every new day: [migrate] and
     * [runDaily]. This is the only door to the data, so no failure in here may close it: then the stored state is read
     * again as it was and the next attempt comes later. Backup, restore and deletion do not go through it at all.
     */
    private fun runAutomatic(current: Opened) {
        try {
            val ledger = current.ledger
            val today = today() // once: midnight may come meanwhile
            if (current.automaticDay == null) ledger.migrate()
            val run = ledger.runDaily(today, clock.zone)
            ledger.invalidate()
            store(current, countsForBackup = run.createdAnything)
            current.automaticDay = today
            automaticFailed = null
            if (run.createdAnything) notifyChanged(byUser = false)
        } catch (e: Exception) {
            opened = null
            automaticFailed = clock.instant()
        }
    }

    private fun open(): Opened {
        opened?.let { return it }
        val stored = try {
            val records = try {
                store.load()
            } catch (e: Exception) {
                throw FireflyException.LocalData(FireflyException.LocalData.Reason.UNREADABLE, e)
            }
            opened(records)
        } catch (e: FireflyException.LocalData) {
            mutableUnreadable.value = true
            throw e
        }
        return stored.also {
            show(it)
            // What an interrupted write or deletion left behind; only now it is certain what belongs to the data.
            files.retain(it.fileNames)
        }
    }

    private fun opened(records: List<StoredRecord>): Opened = try {
        val ledger = LedgerRecords.ledgerOf(records)
        ledger.clock = clock
        Opened(ledger, StoredState.of(ledger, records), LedgerRecords.backupMetaOf(records), LedgerRecords.restoredAppDataOf(records))
    } catch (e: UnreadableStoreException) {
        throw FireflyException.LocalData(FireflyException.LocalData.Reason.UNREADABLE, e)
    }

    private fun show(value: Opened) {
        opened = value
        mutableUnreadable.value = false
        publishDateDoubt(value.ledger)
        publishStatus(value.backup)
        mutableRestoredAppData.value = value.restoredApp.takeIf { takenAppData.isEmpty() }
    }

    private fun publishStatus(meta: BackupMeta) {
        val at = meta.at?.let { runCatching { Instant.parse(it) }.getOrNull() }
        mutableBackupStatus.value = LocalBackupStatus(at, meta.changes)
    }

    override fun commit(ledger: DemoLedger) {
        if (restoring.get() > 0) {
            rollback(ledger)
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.RESTORING)
        }
        try {
            store(checkNotNull(opened), countsForBackup = true)
        } catch (e: Exception) {
            opened = null // the next read takes the last stored state
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
        }
    }

    /** Stores what changed in the ledger of [current]; [countsForBackup] false for changes nobody would miss. */
    private fun store(current: Opened, countsForBackup: Boolean) {
        val ledger = current.ledger
        ledger.dropOrphans()
        val changes = current.stored.changes(ledger)
        if (changes.isEmpty) return
        val backup = if (countsForBackup) current.backup.copy(changes = current.backup.changes + 1) else current.backup
        store.apply(changes.upserts + LedgerRecords.backupMeta(backup), changes.deletes + takenAppData)
        takenAppData = emptyList()
        changes.accept()
        current.backup = backup
        val fileNames = ledger.fileNames()
        files.delete(current.fileNames - fileNames)
        current.fileNames = fileNames
        publishStatus(backup)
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
        requireNotNull(LocalCurrencies.find(primaryCurrencyCode)) { "not a main currency" }
        replaceWith(LedgerRecords.all(LedgerRecords.newLedger(primaryCurrencyCode)) + LedgerRecords.backupMeta(BackupMeta()))
    }

    /** Throws [FireflyException.LocalData] when the data cannot be read. */
    suspend fun requireReadable() {
        locked { open() }
    }

    /**
     * Writes the whole content and [app] ([LocalAppData]) as an encrypted backup into [out] (which stays open). Returns
     * what [markBackedUp] needs. The app can be used meanwhile: the backup holds the state of its beginning.
     * [onProgress] gets the done part, 0 to 1.
     */
    suspend fun exportBackup(
        out: OutputStream,
        password: String,
        app: Map<String, String> = emptyMap(),
        onProgress: (Float) -> Unit = {},
    ): LocalBackup {
        val at = Instant.now(clock)
        // Before the snapshot: a deletion meanwhile must not take a file the snapshot speaks of.
        files.hold()
        try {
            var writes = 0
            var names = emptyList<String>()
            val records = locked {
                val current = open()
                writes = current.backup.changes
                names = current.fileNames.toList()
                LedgerRecords.all(current.ledger) + LedgerRecords.backupMeta(BackupMeta(at.toString()))
            }
            val missing = withContext(Dispatchers.IO) {
                val total = files.sizeOf(names)
                BackupFile.write(out, password, records, names, files::sealedContent, app) { done ->
                    if (total > 0) onProgress((done.toFloat() / total).coerceAtMost(1f))
                }
            }
            return LocalBackup(at, writes, missing)
        } finally {
            files.release()
        }
    }

    /**
     * Reads a backup from [input] to its very end without taking anything over: it could be restored. Throws like
     * [restore].
     */
    suspend fun checkBackup(input: InputStream, password: String) {
        withContext(Dispatchers.IO) { BackupContent().read(input, password) }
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
     * Until [block], which restores a backup, ends, every change of the user is refused ([FireflyException.LocalData],
     * RESTORING): before the replacement it would be reported as saved and then be gone, and after it a screen that is still
     * open has the ids of the replaced data. Reading and what the ledger does by itself go on. May be nested.
     */
    suspend fun <T> whileRestoring(block: suspend () -> T): T {
        restoring.incrementAndGet()
        try {
            return block()
        } finally {
            // Under the lock, so after the changes that already wait for it: they come from the time of the restore too.
            withContext(NonCancellable) { locked { restoring.decrementAndGet() } }
        }
    }

    /**
     * Replaces everything with the content of a backup. It is read in full first, so a wrong password or a damaged file
     * changes nothing. Throws [BackupException] or [FireflyException.LocalData], and IOException when [input] fails.
     * [size]: of the whole file, when it is known. What the backup says about the app's own data then waits in
     * [restoredAppData]. Nothing can be changed meanwhile, see [whileRestoring].
     *
     * A cancellation ends it at once, also while [input] hangs, and changes nothing. [onReplacing] is called when the backup
     * is read and nothing but the replacement is left, which a cancellation no longer stops; it may still throw instead.
     */
    suspend fun restore(input: InputStream, password: String, size: Long? = null, onReplacing: () -> Unit = {}) = whileRestoring {
        withContext(Dispatchers.IO) {
            if (size != null && !files.mayHaveRoomFor(size)) {
                throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED)
            }
            val content = RestoredContent()
            try {
                val app = abandonable {
                    try {
                        content.read(input, password)
                    } finally {
                        if (!isActive) sweepAfter(content) // it may have written another file since it was given up
                    }
                }
                onReplacing()
                // Older backups have no app part. Then too nothing of the replaced data may stay with the new ids.
                replaceWith(content.records.filter { it.kind != RecordKind.RESTORED_APP_DATA } + LedgerRecords.restoredAppData(app))
            } finally {
                sweepAfter(content)
            }
        }
    }

    /** After a success the files of the replaced data go, after a failure the ones [content] has written. */
    private suspend fun sweepAfter(content: RestoredContent) = withContext(NonCancellable) {
        locked {
            files.settleRestore(content)
            val current = opened
            if (current != null) files.retain(current.fileNames) else if (!store.hasData()) files.retain(emptySet())
        }
    }

    /** [restoredAppData] is in the app's own stores now. */
    internal suspend fun restoredAppDataTaken() = locked {
        val current = open()
        val waiting = current.restoredApp ?: return@locked
        // First of all: whatever happens now, what the user changes from here on must not be replaced again.
        takenAppData = LedgerRecords.restoredAppData(waiting).map { RecordKey(it.kind, it.id) }
        current.restoredApp = null
        mutableRestoredAppData.value = null
        try {
            store.apply(emptyList(), takenAppData)
            takenAppData = emptyList()
        } catch (e: Exception) {
            throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
        }
    }

    /** Reads a backup and checks that it is whole: readable records and every attachment they speak of. */
    private open class BackupContent : BackupFile.Reader {
        var records: List<StoredRecord> = emptyList()
            private set

        /** The files the records speak of. */
        private var expected: Set<String> = emptySet()

        /** Those of them the backup really has, as far as it has been read. */
        private val files = HashSet<String>()

        /** Returns the app part. */
        suspend fun read(input: InputStream, password: String): Map<String, String> {
            val summary = BackupFile.read(input, password, this)
            if (!files.containsAll(expected - summary.missing)) throw BackupException(BackupException.Reason.DAMAGED)
            return summary.app
        }

        override suspend fun records(records: List<StoredRecord>) {
            val ledger = try {
                LedgerRecords.ledgerOf(records)
            } catch (e: NewerStoreException) {
                throw BackupException(BackupException.Reason.TOO_NEW, e)
            } catch (e: UnreadableStoreException) {
                throw BackupException(BackupException.Reason.DAMAGED, e)
            }
            expected = ledger.fileNames()
            this.records = records
        }

        final override suspend fun file(name: String, content: InputStream) {
            if (name !in expected) return
            files += name
            take(name, content)
        }

        protected open suspend fun take(name: String, content: InputStream) {}
    }

    /** Takes a backup in: the records are only kept, the files are written next to the present ones. */
    private inner class RestoredContent : BackupContent() {
        override suspend fun take(name: String, content: InputStream) {
            val source = WatchedInputStream(content)
            try {
                this@LocalFireflyRepository.files.putSealed(name, source, restore = this)
            } catch (e: IOException) {
                // Reading the backup or writing to the phone? Only the latter is about free space.
                if (source.failed) throw e
                throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e)
            }
        }
    }

    private suspend fun replaceWith(records: List<StoredRecord>) {
        withContext(NonCancellable) {
            locked {
                val fresh = opened(records)
                try {
                    store.replaceAll(records)
                } catch (e: Exception) {
                    val reason = if (e is GeneralSecurityException || e is ProviderException) {
                        FireflyException.LocalData.Reason.KEY_FAILED
                    } else {
                        FireflyException.LocalData.Reason.NOT_SAVED
                    }
                    throw FireflyException.LocalData(reason, e)
                }
                takenAppData = emptyList()
                show(fresh)
                automaticFailed = null // the replaced data's failure says nothing about these
            }
            // Screens reload; a new start or a restored backup is no entry of the user.
            notifyChanged(byUser = false)
        }
    }

    /** Deletes the data and its key for good. */
    suspend fun deleteAll() = withContext(NonCancellable) {
        locked {
            opened = null
            takenAppData = emptyList()
            mutableBackupStatus.value = null
            mutableRestoredAppData.value = null
            mutableDateDoubt.value = null
            mutableUnreadable.value = false
            store.destroy()
            files.deleteAll()
        }
    }

    /** The UI language changed: names of currencies and the sorting follow it on the next read. */
    suspend fun onLanguageChanged() = locked { opened = null }

    private companion object {
        val AUTOMATIC_RETRY: Duration = Duration.ofMinutes(10)
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }
}

/** A finished backup: when it was made, how many writes it covers and how many attachments were missing or damaged. */
class LocalBackup internal constructor(internal val at: Instant, internal val writes: Int, val missingAttachments: Int)

private fun DemoLedger.fileNames(): Set<String> = attachments.mapTo(HashSet()) { it.file }

/** The phone's time in the phone's present time zone (Clock.systemDefaultZone() keeps the zone of its creation). */
internal object DeviceClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId): Clock = system(zone)

    override fun instant(): Instant = Instant.now()
}
