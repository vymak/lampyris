package cz.vymak.lampyris.ui.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

internal data class LocalWorkState(
    val running: Boolean = false,
    /** Percent done of a backup or restore that takes a while, else null. */
    val progress: Int? = null,
    /** How the last action ended, until somebody has seen it. */
    val message: LocalMessage? = null,
)

/**
 * Runs what is done with the whole offline data (start, backup, restore, deletion), one action at a time for the whole
 * app. It lives as long as the process and not as a screen: a restore must not stop because the user looked at another
 * screen, a deletion must not start under a backup, and a result nobody has seen is shown the next time.
 */
internal class LocalDataWork(private val scope: CoroutineScope) {

    private val mutableState = MutableStateFlow(LocalWorkState())
    val state: StateFlow<LocalWorkState> = mutableState.asStateFlow()

    /** Starts [block] unless something runs already. What it returns, or its failure, becomes the message. */
    fun run(block: suspend (onProgress: (Float) -> Unit) -> LocalMessage?) {
        val previous = mutableState.getAndUpdate { if (it.running) it else LocalWorkState(running = true) }
        if (previous.running) return
        scope.launch {
            var message: LocalMessage? = null
            try {
                message = block(::showProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = messageOf(e)
            } finally {
                mutableState.value = LocalWorkState(message = message)
            }
        }
    }

    /** Something small beside the actions whose result nobody waits for. */
    fun runQuietly(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    fun messageShown() = mutableState.update { it.copy(message = null) }

    /** Called often and from another thread: only whole percents make a new state. */
    private fun showProgress(done: Float) = mutableState.update { it.copy(progress = (done * 100).toInt().coerceIn(0, 100)) }

    private fun messageOf(e: Exception): LocalMessage = when (e) {
        is BackupFailedException -> LocalMessage(if (e.fileLeft) R.string.local_message_backup_failed else R.string.local_message_file)
        is IOException -> LocalMessage(R.string.local_message_file)
        is BackupException -> LocalMessage(
            when (e.reason) {
                BackupException.Reason.NOT_A_BACKUP -> R.string.local_message_not_a_backup
                BackupException.Reason.TOO_NEW -> R.string.local_message_too_new
                BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED -> R.string.local_message_wrong_password
                BackupException.Reason.DAMAGED -> R.string.local_message_damaged
                BackupException.Reason.FILE -> R.string.local_message_file
            },
        )
        else -> LocalMessage(error = e)
    }
}
