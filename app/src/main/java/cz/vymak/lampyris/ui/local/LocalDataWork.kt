package cz.vymak.lampyris.ui.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

internal data class LocalWorkState(
    val running: Boolean = false,
    /** Percent done of a backup or restore that takes a while, else null. */
    val progress: Int? = null,
    /** What runs only reads a file so far, maybe from a slow or dead cloud drive, and [LocalDataWork.cancel] ends it. */
    val cancellable: Boolean = false,
    /** How the last action ended, until somebody has seen it. */
    val message: LocalMessage? = null,
)

/** What an action in [LocalDataWork] says about itself while it runs. */
internal interface RunningWork {
    /** The done part, 0 to 1. Called often and from any thread; after the end it does nothing. */
    fun progress(done: Float)

    /** What is left is short and cannot be cancelled any more. Throws [CancellationException] when it already has been. */
    fun finishing()
}

/**
 * Runs what is done with the whole offline data (start, backup, restore, deletion), one action at a time for the whole
 * app. It lives as long as the process and not as a screen: a restore must not stop because the user looked at another
 * screen, a deletion must not start under a backup, and a result nobody has seen is shown the next time.
 */
internal class LocalDataWork(private val scope: CoroutineScope) {

    private val mutableState = MutableStateFlow(LocalWorkState())
    val state: StateFlow<LocalWorkState> = mutableState.asStateFlow()

    @Volatile
    private var current: Running? = null

    /**
     * Starts [block] unless something runs already. What it returns, or its failure, becomes the message. A [cancellable]
     * one can be cancelled until it calls [RunningWork.finishing], so it must not change anything before that, and it must
     * end at once when its coroutine is cancelled.
     */
    fun run(cancellable: Boolean = false, block: suspend (RunningWork) -> LocalMessage?) {
        val previous = mutableState.getAndUpdate { if (it.running) it else LocalWorkState(running = true, cancellable = cancellable) }
        if (previous.running) return
        val running = Running(cancellable)
        var message: LocalMessage? = null
        running.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                message = block(running)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = messageOf(e)
            } catch (e: OutOfMemoryError) {
                // Data too large for the phone: whatever stores it has taken it back, and the app goes on.
                message = LocalMessage(error = FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED, e))
            }
        }
        current = running
        // Not at the end of the block, which does not run when it is cancelled early enough.
        running.job.invokeOnCompletion {
            running.ended = true
            mutableState.value = LocalWorkState(message = if (running.isCancelled) LocalMessage(R.string.local_message_cancelled) else message)
        }
        running.job.start()
    }

    /** Ends what runs, with nothing changed. Does nothing when it is too late for that. */
    fun cancel() {
        current?.cancel()
    }

    /** Something small beside the actions whose result nobody waits for. */
    fun runQuietly(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    fun messageShown() = mutableState.update { it.copy(message = null) }

    private enum class Phase { CANCELLABLE, CANCELLED, FINISHING }

    private inner class Running(cancellable: Boolean) : RunningWork {
        lateinit var job: Job

        /** Between a cancellation and the changes only one can be first. */
        private val phase = AtomicReference(if (cancellable) Phase.CANCELLABLE else Phase.FINISHING)
        val isCancelled: Boolean get() = phase.get() == Phase.CANCELLED

        @Volatile
        var ended = false

        /** Only whole percents make a new state. A read that was given up may still report something. */
        override fun progress(done: Float) = mutableState.update {
            if (ended) it else it.copy(progress = (done * 100).toInt().coerceIn(0, 100))
        }

        override fun finishing() {
            phase.compareAndSet(Phase.CANCELLABLE, Phase.FINISHING)
            if (isCancelled) throw CancellationException("cancelled by the user")
            mutableState.update { it.copy(cancellable = false) }
        }

        fun cancel() {
            if (!phase.compareAndSet(Phase.CANCELLABLE, Phase.CANCELLED)) return
            mutableState.update { it.copy(cancellable = false) }
            job.cancel()
        }
    }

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
