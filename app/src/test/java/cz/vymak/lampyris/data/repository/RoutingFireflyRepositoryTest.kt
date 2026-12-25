package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RoutingFireflyRepositoryTest {

    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.SERVER))
    }

    private open class Quiet : FireflyRepository by unsupported<FireflyRepository>() {
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
    }

    /** Without it the default of the interface would quietly forget the attempt. */
    @Test
    fun `the attempt of a create reaches the server and its caller`() = runTest {
        val first = CreateAttempt("a", 1, "x")
        val second = CreateAttempt("b", 2, "y")
        val group = TransactionGroup(id = "7", title = null, splits = emptyList())
        val remote = object : Quiet() {
            override suspend fun createTransaction(draft: TransactionDraft, earlier: CreateAttempt?, onSend: (CreateAttempt) -> Unit): TransactionGroup {
                assertEquals(first, earlier)
                onSend(second)
                return group
            }
        }
        val repository = RoutingFireflyRepository(settings, remote, demo = Quiet(), local = Quiet(), scope = backgroundScope)
        val kept = mutableListOf<CreateAttempt>()
        assertEquals(group, repository.createTransaction(TransactionDraft(TransactionType.WITHDRAWAL, splits = emptyList()), first) { kept += it })
        assertEquals(listOf(second), kept)
    }
}
