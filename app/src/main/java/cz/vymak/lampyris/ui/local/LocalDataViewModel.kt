package cz.vymak.lampyris.ui.local

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import cz.vymak.lampyris.data.local.BackupFile
import cz.vymak.lampyris.data.local.LocalBackupStatus
import cz.vymak.lampyris.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** What the offline mode's screens need from the app ([AppContainer]); a fake in tests. */
internal interface LocalDataActions {
    val backupStatus: Flow<LocalBackupStatus?>
    suspend fun hasData(): Boolean

    /** Reads the data once; throws when it cannot be read. */
    suspend fun check()
    suspend fun start(currencyCode: String)

    /** Switches to the data that is in the phone already. */
    suspend fun resume()

    /** Writes a backup and reads it back: it counts only when the file really holds it. Throws [IOException]. */
    suspend fun backUp(uri: String, password: String)

    /** Whether the file is a Lampyris backup. Throws [IOException]. */
    suspend fun isBackup(uri: String): Boolean

    /** Throws [BackupException], [IOException] or FireflyException.LocalData; then nothing has changed. */
    suspend fun restore(uri: String, password: String)
    suspend fun deleteAll()
}

internal class ContainerLocalDataActions(private val container: AppContainer) : LocalDataActions {
    private val local get() = container.localRepository
    private val context: Context get() = container.appContext

    override val backupStatus get() = local.backupStatus
    override suspend fun hasData() = local.hasData()
    override suspend fun check() {
        local.primaryCurrency()
    }
    override suspend fun start(currencyCode: String) = container.startLocal(currencyCode)
    override suspend fun resume() = container.settingsRepository.enableLocal()
    override suspend fun deleteAll() = container.deleteLocalData()

    override suspend fun backUp(uri: String, password: String) = withContext(Dispatchers.IO) {
        val written = MessageDigest.getInstance("SHA-256")
        // "wt": a shorter file must not keep the end of the one it replaces.
        val target = provider { context.contentResolver.openOutputStream(Uri.parse(uri), "wt") }
        val backup = target.use { stream ->
            val out = DigestOutputStream(stream.buffered(), written)
            io { local.exportBackup(out, password) }.also { io { out.flush() } }
        }
        val stored = MessageDigest.getInstance("SHA-256")
        openInput(uri).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = io { input.read(buffer) }
                if (count < 0) break
                stored.update(buffer, 0, count)
            }
        }
        if (!written.digest().contentEquals(stored.digest())) throw IOException("the written file differs")
        local.markBackedUp(backup)
    }

    override suspend fun isBackup(uri: String): Boolean =
        withContext(Dispatchers.IO) { openInput(uri).use { io { BackupFile.isBackup(it) } } }

    override suspend fun restore(uri: String, password: String) = withContext(Dispatchers.IO) {
        openInput(uri).buffered().use { container.restoreLocal(it, password) }
    }

    private fun openInput(uri: String): InputStream = provider { context.contentResolver.openInputStream(Uri.parse(uri)) }

    private inline fun <T : Any> provider(open: () -> T?): T = io { open() ?: throw FileNotFoundException() }

    /** A document provider is another app: opening and using its files can fail with more than an [IOException]. */
    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw IOException(e)
    } catch (e: IllegalArgumentException) {
        throw IOException(e)
    } catch (e: IllegalStateException) {
        if (e is CancellationException) throw e
        throw IOException(e)
    }
}

internal sealed interface LocalDialog {
    data object Currency : LocalDialog
    data object BackupPassword : LocalDialog

    /** @param replaces there is data the restored backup will replace. */
    data class RestorePassword(val replaces: Boolean) : LocalDialog
    data object Delete : LocalDialog
}

/** Exactly one of [text] and [error]. */
internal data class LocalMessage(@param:StringRes val text: Int? = null, val error: Throwable? = null)

internal data class LocalDataUiState(
    val busy: Boolean = false,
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
 * Start, backup, restore and deletion of the offline mode, used by onboarding and by Settings. Passwords stay in memory
 * only: after a process death the user simply starts again.
 */
internal class LocalDataViewModel(private val actions: LocalDataActions) : ViewModel() {

    private val _state = MutableStateFlow(LocalDataUiState())
    val state: StateFlow<LocalDataUiState> = _state.asStateFlow()

    val backupStatus: Flow<LocalBackupStatus?> = actions.backupStatus

    private var backupPassword: String? = null
    private var restoreFile: String? = null

    /** Settings: finds out whether the data can be read (and fills [backupStatus]). */
    fun check() {
        viewModelScope.launch {
            val unreadable = try {
                actions.check()
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            _state.update { it.copy(unreadable = unreadable) }
        }
    }

    /** "Use without a server": asks for the currency, or goes on with data that is in the phone already. */
    fun startClicked() = run {
        if (actions.hasData()) actions.resume() else _state.update { it.copy(dialog = LocalDialog.Currency) }
    }

    fun start(currencyCode: String) {
        _state.update { it.copy(dialog = null) }
        run { actions.start(currencyCode) }
    }

    fun backupClicked() = _state.update { it.copy(dialog = LocalDialog.BackupPassword) }

    fun backupPasswordEntered(password: String) {
        backupPassword = password
        _state.update { it.copy(dialog = null, chooseTarget = true) }
    }

    fun targetRequested() = _state.update { it.copy(chooseTarget = false) }

    /** The place for the backup was chosen (null = cancelled). */
    fun backupTo(uri: String?) {
        val password = backupPassword
        backupPassword = null
        if (uri == null) return
        if (password == null) {
            // The process was restarted while the system's dialog was open: the password is gone, start again.
            backupClicked()
            return
        }
        run {
            // Leaving the screen must not leave half a file behind.
            withContext(NonCancellable) { actions.backUp(uri, password) }
            show(R.string.local_message_backed_up)
        }
    }

    /** A file to restore was chosen (null = cancelled). */
    fun restoreFrom(uri: String?) {
        if (uri == null) return
        run {
            if (!actions.isBackup(uri)) throw BackupException(BackupException.Reason.NOT_A_BACKUP)
            restoreFile = uri
            val replaces = actions.hasData()
            _state.update { it.copy(dialog = LocalDialog.RestorePassword(replaces)) }
        }
    }

    fun restore(password: String) {
        val file = restoreFile ?: return
        _state.update { it.copy(dialog = null) }
        run {
            try {
                actions.restore(file, password)
            } catch (e: BackupException) {
                // Most likely a typo: ask again without choosing the file again.
                if (e.reason == BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED) {
                    val replaces = actions.hasData()
                    _state.update { it.copy(dialog = LocalDialog.RestorePassword(replaces)) }
                } else {
                    restoreFile = null
                }
                throw e
            }
            restoreFile = null
            _state.update { it.copy(unreadable = false) }
            show(R.string.local_message_restored)
        }
    }

    fun deleteClicked() = _state.update { it.copy(dialog = LocalDialog.Delete) }

    fun delete() {
        _state.update { it.copy(dialog = null) }
        run {
            actions.deleteAll()
            _state.update { it.copy(deleted = true) }
        }
    }

    fun deletedHandled() = _state.update { it.copy(deleted = false) }

    fun dismissDialog() {
        if (_state.value.dialog is LocalDialog.RestorePassword) restoreFile = null
        _state.update { it.copy(dialog = null) }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun show(@StringRes text: Int) = _state.update { it.copy(message = LocalMessage(text = text)) }

    /** One action at a time; a failure becomes the message. */
    private fun run(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                show(R.string.local_message_file)
            } catch (e: BackupException) {
                show(
                    when (e.reason) {
                        BackupException.Reason.NOT_A_BACKUP -> R.string.local_message_not_a_backup
                        BackupException.Reason.TOO_NEW -> R.string.local_message_too_new
                        BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED -> R.string.local_message_wrong_password
                        BackupException.Reason.FILE -> R.string.local_message_file
                    },
                )
            } catch (e: Exception) {
                _state.update { it.copy(message = LocalMessage(error = e)) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
