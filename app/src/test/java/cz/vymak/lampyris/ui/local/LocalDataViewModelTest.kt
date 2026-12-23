package cz.vymak.lampyris.ui.local

import androidx.lifecycle.ViewModelStore
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import cz.vymak.lampyris.data.local.LocalBackupStatus
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LocalDataViewModelTest {

    private class Fake : LocalDataActions {
        override val backupStatus = MutableStateFlow<LocalBackupStatus?>(null)
        override val unreadable = MutableStateFlow(false)
        val calls = mutableListOf<String>()
        var data = false
        var writeFails: IOException? = null
        var missing = 0
        var during: () -> Unit = {}

        /** A backup or restore waits for it, like for a slow storage. */
        var gate: CompletableDeferred<Unit>? = null

        /** Opening a file waits for it. */
        var opening: CompletableDeferred<Unit>? = null

        /** What a restore that was given up still calls. */
        var late: (Float) -> Unit = {}
        var error: Error? = null
        override suspend fun hasData() = data
        override suspend fun check() {
            if (unreadable.value) throw IOException()
        }
        override suspend fun start(currencyCode: String) { calls += "start $currencyCode" }
        override suspend fun resume() { calls += "resume" }
        override suspend fun backUp(uri: String, password: String, onProgress: (Float) -> Unit): Int {
            gate?.await()
            writeFails?.let { throw it }
            onProgress(0.421f)
            during()
            calls += "backed up $uri"
            return missing
        }
        override suspend fun discardEmpty(uri: String) { calls += "discarded $uri" }
        override suspend fun isBackup(uri: String): Boolean {
            opening?.await()
            return uri != "photo"
        }
        override suspend fun restore(uri: String, password: String, onProgress: (Float) -> Unit, onReplacing: () -> Unit) {
            late = onProgress
            error?.let { throw it }
            if (uri == "damaged") throw BackupException(BackupException.Reason.DAMAGED)
            if (password != "right") throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED)
            onProgress(0.4f)
            gate?.await()
            onReplacing()
            during()
            unreadable.value = false
            calls += "restored $uri"
        }
        override suspend fun deleteAll() { calls += "deleted" }
    }

    private val actions = Fake()
    private lateinit var work: LocalDataWork
    private lateinit var viewModel: LocalDataViewModel

    /** The back stack entry of Settings; [leave] goes back from it. */
    private var entry = ViewModelStore()

    private fun open(onFirstScreen: Boolean = false) =
        LocalDataViewModel(actions, work, onFirstScreen).also { entry.put("local_data", it) }

    private fun leave() {
        entry.clear()
        entry = ViewModelStore()
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        work = LocalDataWork(CoroutineScope(UnconfinedTestDispatcher()))
        viewModel = open()
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a new start asks for the currency, data already there is kept`() {
        viewModel.startClicked()
        assertEquals(LocalDialog.Currency, viewModel.state.value.dialog)
        viewModel.start("EUR")
        actions.data = true
        viewModel.startClicked()
        assertNull(viewModel.state.value.dialog)
        assertEquals(listOf("start EUR", "resume"), actions.calls)
    }

    @Test
    fun `only a file that was really written counts as a backup`() {
        viewModel.backupPasswordEntered("password")
        actions.writeFails = IOException()
        viewModel.backupTo("place")
        assertEquals(R.string.local_message_file, viewModel.state.value.message?.text)
        assertTrue(actions.calls.isEmpty())
        actions.writeFails = BackupFailedException(fileLeft = true, IOException())
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo("place")
        assertEquals(R.string.local_message_backup_failed, viewModel.state.value.message?.text)
        assertTrue(actions.calls.isEmpty())
        actions.writeFails = null
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo("place")
        assertEquals(listOf("backed up place"), actions.calls)
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo(null) // cancelled
        assertEquals(1, actions.calls.size)
    }

    /** The system had its "save as" open, creates an empty file there, and starts the app again without the password. */
    @Test
    fun `a place chosen before the process ended is used, or left without a file`() {
        viewModel.backupTo("place")
        assertEquals(LocalDialog.BackupPassword(placeChosen = true), viewModel.state.value.dialog)
        assertTrue(actions.calls.isEmpty())
        viewModel.backupPasswordEntered("password")
        assertFalse(viewModel.state.value.chooseTarget)
        assertEquals(listOf("backed up place"), actions.calls)
        viewModel.backupTo("other")
        viewModel.dismissDialog()
        assertEquals("discarded other", actions.calls.last())
        viewModel.backupTo("third")
        leave()
        assertEquals("discarded third", actions.calls.last())
        assertEquals(3, actions.calls.size)
    }

    @Test
    fun `a backup goes on without the screen and its result waits for the next one`() {
        actions.gate = CompletableDeferred()
        actions.writeFails = BackupFailedException(fileLeft = true, IOException())
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo("place")
        leave()
        val again = open()
        assertTrue(again.state.value.busy)
        again.delete() // waits for nothing and does nothing: one action at a time
        assertTrue(actions.calls.isEmpty())
        leave()
        actions.gate?.complete(Unit)
        // Settings are open, but the section with the message was scrolled away: nobody has seen it.
        val unseen = open()
        assertEquals(R.string.local_message_backup_failed, unseen.state.value.message?.text)
        leave()
        open().run { messageSeen(checkNotNull(state.value.message)) }
        leave()
        assertNull(open().state.value.message, "shown once")
    }

    @Test
    fun `Settings opened again during a restore know that the data can be read again`() {
        actions.unreadable.value = true
        actions.gate = CompletableDeferred()
        viewModel.restoreFrom("file")
        viewModel.restore("right")
        leave()
        val again = open()
        again.check()
        assertTrue(again.state.value.unreadable)
        actions.gate?.complete(Unit)
        assertEquals(R.string.local_message_restored, again.state.value.message?.text)
        assertFalse(again.state.value.unreadable)
    }

    @Test
    fun `a restore goes on without the screen`() {
        actions.gate = CompletableDeferred()
        viewModel.restoreFrom("file")
        viewModel.restore("right")
        assertEquals(40, viewModel.state.value.progress)
        leave()
        actions.gate?.complete(Unit)
        assertEquals(listOf("restored file"), actions.calls)
        assertEquals(R.string.local_message_restored, open().state.value.message?.text)
    }

    /** The restore closes the Settings it was started from; the notice at the root of the app says how it ended. */
    @Test
    fun `a screen closed by the restore does not take the message with it`() {
        viewModel.restoreFrom("file")
        viewModel.restore("right")
        viewModel.messageSeen(checkNotNull(viewModel.state.value.message))
        leave()
        assertEquals(R.string.local_message_restored, work.state.value.message?.text)
        work.messageShown()
        assertNull(open().state.value.message)
    }

    /** Its view model stays with the activity: the user may be back after deleting everything. */
    @Test
    fun `the first screen does not say later that a backup was restored`() {
        val first = open(onFirstScreen = true)
        first.restoreFrom("file")
        first.restore("right")
        assertEquals(listOf("restored file"), actions.calls)
        assertNull(first.state.value.message)
        assertNull(work.state.value.message, "nor do the Settings")
        first.restoreFrom("file")
        first.restore("wrong")
        assertEquals(R.string.local_message_wrong_password, first.state.value.message?.text)
        first.messageShown() // the first screen goes
        assertNull(first.state.value.message)
    }

    @Test
    fun `a wrong password asks again and warns about replaced data`() {
        viewModel.restoreFrom("photo")
        assertEquals(R.string.local_message_not_a_backup, viewModel.state.value.message?.text)
        assertNull(viewModel.state.value.dialog)
        actions.data = true
        viewModel.restoreFrom("file")
        assertEquals(LocalDialog.RestorePassword(replaces = true), viewModel.state.value.dialog)
        viewModel.restore("wrong")
        assertEquals(LocalDialog.RestorePassword(replaces = true), viewModel.state.value.dialog)
        assertEquals(R.string.local_message_wrong_password, viewModel.state.value.message?.text)
        viewModel.restore("right")
        assertNull(viewModel.state.value.dialog)
        assertEquals(listOf("restored file"), actions.calls)
    }

    @Test
    fun `a restore can be cancelled while its file is read, and nothing changes`() {
        actions.gate = CompletableDeferred()
        viewModel.restoreFrom("file")
        assertFalse(viewModel.state.value.cancellable)
        viewModel.restore("right")
        assertTrue(viewModel.state.value.cancellable)
        viewModel.cancel()
        val ended = LocalWorkState(message = LocalMessage(R.string.local_message_cancelled))
        assertEquals(ended, work.state.value)
        assertFalse(viewModel.state.value.busy)
        // The read that was given up is still there.
        actions.late(0.8f)
        actions.gate?.complete(Unit)
        assertEquals(ended, work.state.value)
        assertTrue(actions.calls.isEmpty())
        viewModel.cancel() // nothing runs
        assertEquals(ended, work.state.value)
        // And it says nothing into the next one.
        actions.gate = CompletableDeferred()
        val late = actions.late
        viewModel.restoreFrom("file")
        viewModel.restore("right")
        late(0.9f)
        assertEquals(40, viewModel.state.value.progress)
        actions.gate?.complete(Unit)
        assertEquals(listOf("restored file"), actions.calls)
    }

    @Test
    fun `opening a file that hangs can be cancelled too`() {
        actions.opening = CompletableDeferred()
        viewModel.restoreFrom("file")
        assertTrue(viewModel.state.value.cancellable)
        viewModel.cancel()
        assertEquals(R.string.local_message_cancelled, viewModel.state.value.message?.text)
        actions.opening?.complete(Unit)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a restore that already replaces the data cannot be cancelled`() {
        viewModel.restoreFrom("file")
        actions.during = {
            assertFalse(work.state.value.cancellable)
            viewModel.cancel()
        }
        viewModel.restore("right")
        assertEquals(listOf("restored file"), actions.calls)
        assertEquals(R.string.local_message_restored, viewModel.state.value.message?.text)
        // Nor can a backup.
        actions.during = {}
        actions.gate = CompletableDeferred()
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo("place")
        assertFalse(viewModel.state.value.cancellable)
        viewModel.cancel()
        actions.gate?.complete(Unit)
        assertEquals("backed up place", actions.calls.last())
    }

    @Test
    fun `a backup too large for the memory is not restored, and the app goes on`() {
        actions.error = OutOfMemoryError()
        viewModel.restoreFrom("file")
        viewModel.restore("right")
        val error = viewModel.state.value.message?.error as FireflyException.LocalData
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, error.reason)
        assertFalse(viewModel.state.value.busy)
    }

    @Test
    fun `a damaged file does not ask for the password again`() {
        viewModel.restoreFrom("damaged")
        viewModel.restore("right")
        assertNull(viewModel.state.value.dialog)
        assertEquals(R.string.local_message_damaged, viewModel.state.value.message?.text)
        viewModel.restore("right") // the file is forgotten
        assertTrue(actions.calls.isEmpty())
    }

    @Test
    fun `a long backup shows how far it is and says what is missing`() {
        val shown = mutableListOf<Int?>()
        actions.missing = 3
        actions.during = { shown += work.state.value.progress }
        viewModel.backupPasswordEntered("password")
        viewModel.backupTo("place")
        assertEquals(listOf<Int?>(42), shown)
        assertNull(viewModel.state.value.progress)
        assertEquals(LocalMessage(R.string.local_message_backed_up, missingAttachments = 3), viewModel.state.value.message)
    }

    @Test
    fun `deleting always asks first`() {
        viewModel.deleteClicked()
        viewModel.dismissDialog()
        assertTrue(actions.calls.isEmpty())
        viewModel.deleteClicked()
        viewModel.delete()
        assertEquals(listOf("deleted"), actions.calls)
        assertTrue(viewModel.state.value.deleted)
    }

    @Test
    fun `a backup is due after 30 days with changes`() {
        val now = Instant.parse("2026-12-22T10:00:00Z")
        assertFalse(LocalBackupStatus(null, 0).isDue(now))
        assertTrue(LocalBackupStatus(null, 1).isDue(now))
        assertFalse(LocalBackupStatus(now - Duration.ofDays(29), 5).isDue(now))
        assertTrue(LocalBackupStatus(now - Duration.ofDays(31), 5).isDue(now))
        assertFalse(LocalBackupStatus(now - Duration.ofDays(31), 0).isDue(now))
        assertFalse(LocalBackupStatus(now + Duration.ofHours(2), 5).isDue(now), "a clock corrected a little")
        assertTrue(LocalBackupStatus(now + Duration.ofDays(365), 5).isDue(now), "made with a wrong clock")
    }
}
