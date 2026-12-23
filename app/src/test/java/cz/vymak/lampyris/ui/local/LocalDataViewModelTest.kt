package cz.vymak.lampyris.ui.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.BackupException
import cz.vymak.lampyris.data.local.LocalBackupStatus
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
        val calls = mutableListOf<String>()
        var data = false
        var writeFails: IOException? = null
        var missing = 0
        var during: () -> Unit = {}
        override suspend fun hasData() = data
        override suspend fun check() = Unit
        override suspend fun start(currencyCode: String) { calls += "start $currencyCode" }
        override suspend fun resume() { calls += "resume" }
        override suspend fun backUp(uri: String, password: String, onProgress: (Float) -> Unit): Int {
            writeFails?.let { throw it }
            onProgress(0.421f)
            during()
            calls += "backed up $uri"
            return missing
        }
        override suspend fun isBackup(uri: String) = uri != "photo"
        override suspend fun restore(uri: String, password: String, onProgress: (Float) -> Unit) {
            if (uri == "damaged") throw BackupException(BackupException.Reason.DAMAGED)
            if (password != "right") throw BackupException(BackupException.Reason.WRONG_PASSWORD_OR_DAMAGED)
            calls += "restored $uri"
        }
        override suspend fun deleteAll() { calls += "deleted" }
    }

    private val actions = Fake()
    private lateinit var viewModel: LocalDataViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = LocalDataViewModel(actions)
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
        // Cancelled, or the password was lost with the process: nothing is written.
        viewModel.backupTo("other")
        assertEquals(LocalDialog.BackupPassword, viewModel.state.value.dialog)
        assertEquals(1, actions.calls.size)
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
        actions.during = { shown += viewModel.state.value.progress }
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
