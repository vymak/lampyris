package cz.vymak.lampyris.ui.accounts

import android.net.Uri
import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.LocalManagementRepository
import cz.vymak.lampyris.data.local.MemoryStore
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.accounts.AccountEditorEvent
import cz.vymak.lampyris.ui.accounts.AccountEditorViewModel
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.editor.EditorFiles
import cz.vymak.lampyris.ui.editor.TransactionEditorViewModel
import cz.vymak.lampyris.ui.editor.emptyPicker
import cz.vymak.lampyris.ui.piggybanks.PiggyBankEditorViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import cz.vymak.lampyris.ui.editor.PickerTarget as EditorTarget

/**
 * "New account" from the empty picker of a new expense opens the account editor, where the type can still be changed.
 * Somebody who enters an expense may well choose "Expense account": it must not become the account the money comes from.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewAccountTypeTest {
    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.now(), zone)

    @TempDir
    lateinit var directory: File
    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository

    private val settings = object : SettingsRepository by none<SettingsRepository>() {
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.LOCAL))
    }
    private val ai = object : AiRepository by none<AiRepository>() {
        override val settings: Flow<AiSettings> = MutableStateFlow(AiSettings())
    }

    private object NoFiles : EditorFiles {
        override fun uriFor(file: File): Uri = throw UnsupportedOperationException()
        override suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File = throw UnsupportedOperationException()
        override suspend fun copyToCache(uri: Uri): CachedFile = throw UnsupportedOperationException()
        override fun cleanCache(keep: Set<File>) = Unit
        override val attachmentMimeTypes = arrayOf("application/pdf")
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        repository = LocalFireflyRepository(MemoryStore(), LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        advanceUntilIdle()
        while (!condition()) {
            check(System.nanoTime() < end) { "still waiting for: $what" }
            Thread.sleep(2)
            advanceUntilIdle()
        }
    }

    /** What AccountEditorScreen does for AccountEditorRoute(type = ASSET, forScreenBelow = true). */
    private fun TestScope.createdInTheAccountEditor(name: String, picked: AccountType): String {
        val editor = AccountEditorViewModel(management, repository, accountId = null, initialType = AccountType.ASSET.name)
        val events = Channel<AccountEditorEvent>(Channel.UNLIMITED)
        CoroutineScope(StandardTestDispatcher(testScheduler)).launch { editor.events.collect { events.send(it) } }
        editor.onNameChange(name)
        editor.onTypeChange(picked)
        editor.onSave()
        var saved: AccountEditorEvent? = null
        waitFor("the saved account") { events.tryReceive().getOrNull()?.also { saved = it } != null }
        return (saved as AccountEditorEvent.Saved).accountId
    }

    @Test
    fun expenseAccountAsTheSourceOfAnExpense() = runTest {
        repository.create("CZK")
        val vm = TransactionEditorViewModel(
            repository = repository, settingsRepository = settings, ai = ai, attachments = none<AttachmentRepository>(), files = NoFiles,
            transactionId = null, initialType = TransactionType.WITHDRAWAL.name, initialAccountId = null, duplicateOf = null,
        )
        val key = vm.state.value.form.splits.single().key
        vm.onAmountChange(key, "249")
        vm.onDescriptionChange(key, "Oběd")
        vm.onOpenAccountPicker(EditorTarget.ASSET)
        waitFor("the accounts") { vm.state.value.picker?.results is LoadState.Success }
        vm.onAccountPickerDismiss()
        val id = createdInTheAccountEditor("Restaurace", AccountType.EXPENSE)
        vm.onAccountCreated(EditorTarget.ASSET, id)
        repeat(100) { advanceUntilIdle(); Thread.sleep(2) }
        vm.onSave()
        repeat(100) { advanceUntilIdle(); Thread.sleep(2) }
        assertTrue(vm.state.value.form.asset.isBlank, "an expense account was chosen as the source: ${vm.state.value.form.asset}")
    }

    @Test
    fun expenseAccountInAPiggyBank() = runTest {
        repository.create("CZK")
        val vm = PiggyBankEditorViewModel(management, repository, piggyBankId = null)
        waitFor("the form") { vm.state.value.isLoaded }
        vm.onNameChange("Dovolená")
        vm.onHasTargetChange(false)
        val id = createdInTheAccountEditor("Cestovka", AccountType.EXPENSE)
        vm.onAccountCreated(id)
        repeat(100) { advanceUntilIdle(); Thread.sleep(2) }
        vm.onSave()
        repeat(100) { advanceUntilIdle(); Thread.sleep(2) }
        assertTrue(vm.state.value.accounts.isEmpty(), "an expense account is offered: ${vm.state.value.accounts}")
    }
}

private inline fun <reified T : Any> none(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T
