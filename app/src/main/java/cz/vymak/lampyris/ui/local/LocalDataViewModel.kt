package cz.vymak.lampyris.ui.local

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import cz.vymak.lampyris.data.local.BackupFile
import cz.vymak.lampyris.data.local.LocalBackupStatus
import cz.vymak.lampyris.data.local.abandonable
import cz.vymak.lampyris.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** What the offline mode's screens need from the app ([AppContainer]); a fake in tests. */
internal interface LocalDataActions {
    val backupStatus: Flow<LocalBackupStatus?>

    /** The data exists but could not be read the last time. */
    val unreadable: Flow<Boolean>
    suspend fun hasData(): Boolean

    /** Reads the data once, which brings [backupStatus] and [unreadable] up to date; throws when it cannot be read. */
    suspend fun check()
    suspend fun start(currencyCode: String)

    /** Switches to the data that is in the phone already. */
    suspend fun resume()

    /**
     * Writes a backup and reads it back: it counts only when it could really be restored. Throws [IOException]
     * ([BackupFailedException]) or FireflyException.LocalData. [onProgress] gets the done part, 0 to 1. Returns how many
     * attachments are not in it, because their files are missing or cannot be read in the phone.
     */
    suspend fun backUp(uri: String, password: String, onProgress: (Float) -> Unit): Int

    /** Whether the file is a Lampyris backup. Throws [IOException]; a cancellation ends it at once. */
    suspend fun isBackup(uri: String): Boolean

    /** Deletes the document at [uri] when it is empty: the system creates it before anything is written. Never throws. */
    suspend fun discardEmpty(uri: String)

    /**
     * Throws [BackupException], [IOException] or FireflyException.LocalData; then nothing has changed. A cancellation ends it
     * at once, also with nothing changed, until [onReplacing] is called; that one may throw instead.
     */
    suspend fun restore(uri: String, password: String, onProgress: (Float) -> Unit, onReplacing: () -> Unit)
    suspend fun deleteAll()
}

internal class ContainerLocalDataActions(private val container: AppContainer) : LocalDataActions {
    private val local get() = container.localRepository
    private val context: Context get() = container.appContext

    override val backupStatus get() = local.backupStatus
    override val unreadable get() = local.unreadable
    override suspend fun hasData() = local.hasData()
    override suspend fun check() {
        local.primaryCurrency()
    }
    override suspend fun start(currencyCode: String) = container.startLocal(currencyCode)
    override suspend fun resume() = container.settingsRepository.enableLocal()
    override suspend fun deleteAll() = container.deleteLocalData()

    override suspend fun backUp(uri: String, password: String, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        // Data that cannot be read is found out before the document, maybe the last good backup, is emptied.
        local.requireReadable()
        val backup = ProviderDocument(context, uri).writeBackup(
            onProgress = onProgress,
            write = { out, onWritten -> container.backUpLocal(out, password, onWritten) },
            check = { input -> local.checkBackup(input, password) },
        )
        local.markBackedUp(backup)
        backup.missingAttachments
    }

    override suspend fun isBackup(uri: String): Boolean =
        ProviderDocument(context, uri).reading { input, _ -> abandonable { BackupFile.isBackup(input) } }

    override suspend fun discardEmpty(uri: String) {
        withContext(Dispatchers.IO) { ProviderDocument(context, uri).discardEmpty() }
    }

    override suspend fun restore(uri: String, password: String, onProgress: (Float) -> Unit, onReplacing: () -> Unit) =
        withContext(Dispatchers.IO) {
            // Also while the file is opened: a cloud drive may download all of it first.
            local.whileRestoring {
                ProviderDocument(context, uri).reading(onProgress) { input, size ->
                    container.restoreLocal(input, password, size, onReplacing)
                }
            }
        }
}

internal sealed interface LocalDialog {
    data object Currency : LocalDialog

    /**
     * @param placeChosen the process was restarted while the system's "save as" was open: the place is known, only the
     *   password is gone.
     */
    data class BackupPassword(val placeChosen: Boolean = false) : LocalDialog

    /** @param replaces there is data the restored backup will replace. */
    data class RestorePassword(val replaces: Boolean) : LocalDialog
    data object Delete : LocalDialog
}

/** Exactly one of [text] and [error]. [missingAttachments]: so many files are not in the backup just made. */
internal data class LocalMessage(
    @param:StringRes val text: Int? = null,
    val error: Throwable? = null,
    val missingAttachments: Int = 0,
)

internal data class LocalDataUiState(
    /** Something runs, maybe started from another screen ([LocalDataWork]). */
    val busy: Boolean = false,
    /** Percent done of a backup or restore that takes a while, else null. */
    val progress: Int? = null,
    /** What runs can still be cancelled ([LocalDataViewModel.cancel]). */
    val cancellable: Boolean = false,
    val dialog: LocalDialog? = null,
    val message: LocalMessage? = null,
    /** The data exists but cannot be read. */
    val unreadable: Boolean = false,
    /** One-shot: open the system's "save as" for the backup. */
    val chooseTarget: Boolean = false,
    /** One-shot: the data was deleted. */
    val deleted: Boolean = false,
)

/**
 * Start, backup, restore and deletion of the offline mode, used by onboarding and by Settings. The actions run in [work],
 * which outlives this screen; here are only its dialogs. Passwords stay in memory only: after a process death they are
 * asked for again.
 *
 * @param onFirstScreen a successful restore says nothing: the app opens with the data. In Settings [RestoredNotice] says it.
 */
internal class LocalDataViewModel(
    private val actions: LocalDataActions,
    private val work: LocalDataWork,
    private val onFirstScreen: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(LocalDataUiState())
    val state: StateFlow<LocalDataUiState> = _state.asStateFlow()

    val backupStatus: Flow<LocalBackupStatus?> = actions.backupStatus

    private var backupPassword: String? = null

    /** The place of [LocalDialog.BackupPassword.placeChosen]; the system has already created an empty file there. */
    private var backupPlace: String? = null
    private var restoreFile: String? = null

    /** The message that was really on the screen. */
    private var seen: LocalMessage? = null

    init {
        viewModelScope.launch {
            work.state.collect { now ->
                _state.update {
                    it.copy(busy = now.running, progress = now.progress, cancellable = now.cancellable, message = now.message)
                }
            }
        }
        viewModelScope.launch { actions.unreadable.collect { now -> _state.update { it.copy(unreadable = now) } } }
    }

    /** Settings: finds out whether the data can be read (and fills [backupStatus]). */
    fun check() {
        viewModelScope.launch {
            try {
                actions.check()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Known from [LocalDataActions.unreadable].
            }
        }
    }

    /** "Use only on this phone": asks for the currency, or goes on with data that is in the phone already. */
    fun startClicked() = work.run {
        if (actions.hasData()) actions.resume() else show(LocalDialog.Currency)
        null
    }

    fun start(currencyCode: String) {
        show(null)
        work.run {
            actions.start(currencyCode)
            null
        }
    }

    fun backupClicked() = show(LocalDialog.BackupPassword())

    fun backupPasswordEntered(password: String) {
        val place = backupPlace
        backupPlace = null
        backupPassword = password
        _state.update { it.copy(dialog = null, chooseTarget = place == null) }
        if (place != null) backupTo(place)
    }

    fun targetRequested() = _state.update { it.copy(chooseTarget = false) }

    /** The place for the backup was chosen (null = cancelled). */
    fun backupTo(uri: String?) {
        val password = backupPassword
        backupPassword = null
        if (uri == null) return
        if (password == null) {
            backupPlace = uri
            show(LocalDialog.BackupPassword(placeChosen = true))
            return
        }
        work.run { running ->
            LocalMessage(R.string.local_message_backed_up, missingAttachments = actions.backUp(uri, password, running::progress))
        }
    }

    /** A file to restore was chosen (null = cancelled). */
    fun restoreFrom(uri: String?) {
        if (uri == null) return
        work.run(cancellable = true) { running ->
            if (!actions.isBackup(uri)) throw BackupException(BackupException.Reason.NOT_A_BACKUP)
            val replaces = actions.hasData()
            running.finishing()
            restoreFile = uri
            show(LocalDialog.RestorePassword(replaces))
            null
        }
    }

    fun restore(password: String) {
        val file = restoreFile ?: return
        show(null)
        work.run(cancellable = true) { running ->
            try {
                actions.restore(file, password, running::progress, running::finishing)
            } catch (e: BackupException) {
                // Most likely a typo: ask again without choosing the file again. Another password cannot help the rest.
                if (e.reason == BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED) {
                    val replaces = actions.hasData()
                    running.finishing()
                    show(LocalDialog.RestorePassword(replaces))
                } else {
                    restoreFile = null
                }
                throw e
            }
            restoreFile = null
            if (onFirstScreen) null else LocalMessage(R.string.local_message_restored)
        }
    }

    /** Ends a restore whose file is still being read. */
    fun cancel() = work.cancel()

    fun deleteClicked() = show(LocalDialog.Delete)

    fun delete() {
        show(null)
        work.run {
            actions.deleteAll()
            _state.update { it.copy(deleted = true) }
            null
        }
    }

    fun deletedHandled() = _state.update { it.copy(deleted = false) }

    fun dismissDialog() {
        if (_state.value.dialog is LocalDialog.RestorePassword) restoreFile = null
        discardBackupPlace()
        show(null)
    }

    /**
     * [message] is on the screen. A result that arrives while the section is scrolled away or in the background is not. A
     * restored backup closes this screen, so that message stays until [RestoredNotice] has told it.
     */
    fun messageSeen(message: LocalMessage) {
        if (message.text != R.string.local_message_restored) seen = message
    }

    /** The first screen has gone, but its view model stays with the activity: the next visit begins without old news. */
    fun messageShown() = work.messageShown()

    /** The screen was left for good: what it has shown is seen, what still runs goes on. */
    override fun onCleared() {
        discardBackupPlace()
        if (seen != null && seen === work.state.value.message) work.messageShown() // the same one, not an equal one
    }

    private fun discardBackupPlace() {
        val place = backupPlace ?: return
        backupPlace = null
        work.runQuietly { actions.discardEmpty(place) }
    }

    private fun show(dialog: LocalDialog?) = _state.update { it.copy(dialog = dialog) }
}
