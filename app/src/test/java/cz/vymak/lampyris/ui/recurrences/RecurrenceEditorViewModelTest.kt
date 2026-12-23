package cz.vymak.lampyris.ui.recurrences

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** The editor of recurring transactions over the data of the offline mode: instalments and a killed app. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecurrenceEditorViewModelTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private var saved = SavedStateHandle()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /** The data is read and written on other threads, the editor lives on the test's one. */
    private fun TestScope.waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        advanceUntilIdle()
        while (!condition()) {
            check(System.nanoTime() < end) { "still waiting for: $what" }
            Thread.sleep(2)
            advanceUntilIdle()
        }
    }

    private fun TestScope.collected(vm: RecurrenceEditorViewModel): Channel<RecurrenceEditorEvent> {
        val received = Channel<RecurrenceEditorEvent>(Channel.UNLIMITED)
        CoroutineScope(StandardTestDispatcher(testScheduler)).launch { vm.events.collect { received.send(it) } }
        return received
    }

    private fun TestScope.next(events: Channel<RecurrenceEditorEvent>): RecurrenceEditorEvent {
        var event: RecurrenceEditorEvent? = null
        waitFor("an event") { events.tryReceive().getOrNull()?.also { event = it } != null }
        return event!!
    }

    /**
     * A loaded editor. With the same [saved], the second one is the editor after Android has stopped the app, so the first
     * one must have nothing left to do.
     */
    private fun TestScope.editor(
        id: String? = null,
        server: FireflyRepository? = null,
        management: ManagementRepository = phone.management,
    ): RecurrenceEditorViewModel {
        val vm = RecurrenceEditorViewModel(
            server ?: phone.repository, management, recurrenceId = id, today = { phone.today }, offline = server == null,
            savedState = saved, server = server != null,
        )
        waitFor("the editor") { vm.state.value.isLoaded && vm.state.value.primaryCurrency != null }
        return vm
    }

    private val RecurrenceEditorViewModel.form get() = state.value.form

    private fun TestScope.offered(vm: RecurrenceEditorViewModel, target: PickerTarget): List<PickerOption> {
        vm.onOpenPicker(target)
        waitFor("the accounts") { vm.state.value.picker?.results is LoadState.Success }
        return vm.state.value.picker?.results?.dataOrNull.orEmpty()
    }

    private suspend fun loan(name: String, currency: String = "CZK"): Account = phone.management.createAccount(
        AccountDraft(
            name = name, type = AccountType.LIABILITY, liabilityType = LiabilityType.LOAN, liabilityDirection = LiabilityDirection.DEBIT,
            currencyCode = currency, openingBalance = BigDecimal("100000"), openingBalanceDate = LocalDate.of(2026, 1, 1),
        ),
    )

    // ---- Instalments ----

    /** Set up in the web interface of a server, with a foreign amount the app keeps. */
    @Test
    fun `an instalment of a loan in another currency can move to another account of the same currency`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val newBank = phone.account("Nová banka")
        val dollars = phone.account("Dolary", currency = "USD")
        val loan = loan("Půjčka")
        val euroLoan = loan("Úvěr", "EUR")
        val stored = phone.management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "Splátka", firstDate = phone.today.plusDays(1), repetitionType = RepetitionType.DAILY,
                repetitionMoment = "", amount = BigDecimal("100"), transactionDescription = "Splátka", sourceId = bank.id, destinationId = loan.id,
            ),
        )
        val server = object : ManagementRepository by phone.management {
            override suspend fun recurrence(id: String) = stored.copy(
                transactions = stored.transactions.map { it.copy(destinationId = euroLoan.id, destinationName = euroLoan.name) },
            )
        }
        val vm = editor(stored.id, server = phone.repository, management = server)
        fun pick(account: Account) = vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == account.id })
        pick(newBank)
        assertEquals(newBank.id to euroLoan.id, vm.form.source?.id to vm.form.destination?.id)
        assertNull(vm.state.value.errors[RecurrenceField.DESTINATION])
        pick(dollars)
        assertEquals(FieldError.Local(R.string.recur_error_currency_mismatch), vm.state.value.errors[RecurrenceField.DESTINATION])
    }

    @Test
    fun `an instalment repeats and a second loan does not pay the first one`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val loan = loan("Půjčka")
        val other = loan("Hypotéka")
        val vm = editor()
        val events = collected(vm)
        vm.onTitleChange("Splátka")
        vm.onAmountChange("5000")
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == bank.id })
        val payees = offered(vm, PickerTarget.DESTINATION)
        assertEquals(setOf(loan.id, other.id), payees.map { it.id }.toSet())
        assertEquals("loan", payees.first().account?.liabilityType)
        assertEquals(EmptyAccounts.NO_COUNTERPARTY, vm.state.value.emptyAccounts(), "a loan is no payee")
        vm.onPick(PickerTarget.DESTINATION, payees.single { it.id == loan.id })

        // The own account changed to a loan: there is no such payment.
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == other.id })
        assertNull(vm.form.destination)
        assertTrue(offered(vm, PickerTarget.DESTINATION).isEmpty())
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == bank.id })
        vm.onPick(PickerTarget.DESTINATION, offered(vm, PickerTarget.DESTINATION).single { it.id == loan.id })

        vm.onSave()
        val event = next(events)
        assertTrue(event is RecurrenceEditorEvent.Saved, "$event ${vm.state.value.errors}")
        phone.restart()
        val stored = phone.management.recurrences().single()
        assertEquals(bank.id to loan.id, stored.transactions.single().let { it.sourceId to it.destinationId })

        saved = SavedStateHandle()
        val edit = editor(stored.id)
        assertEquals(loan.id to AccountKind.LIABILITY, edit.form.destination?.let { it.id to it.kind })
        assertTrue(edit.state.value.errors.isEmpty())
    }

    @Test
    fun `borrowed money comes to an account, not to another loan`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val loan = loan("Půjčka")
        val other = loan("Hypotéka")
        val vm = editor()
        vm.onTypeChange(TransactionType.DEPOSIT)
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == loan.id })
        vm.onPick(PickerTarget.DESTINATION, offered(vm, PickerTarget.DESTINATION).single { it.id == bank.id })
        assertEquals(loan.id to bank.id, vm.form.source?.id to vm.form.destination?.id)
        vm.onPick(PickerTarget.DESTINATION, offered(vm, PickerTarget.DESTINATION).single { it.id == other.id })
        assertEquals(null to other.id, vm.form.source?.id to vm.form.destination?.id)
    }

    @Test
    fun `an instalment in another currency is refused before saving`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val euros = loan("Půjčka", currency = "EUR")
        val vm = editor()
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == bank.id })
        vm.onPick(PickerTarget.DESTINATION, offered(vm, PickerTarget.DESTINATION).single { it.id == euros.id })
        assertEquals(FieldError.Local(R.string.demo_recurrence_transfer_currencies), vm.state.value.error(RecurrenceField.DESTINATION))
    }

    @Test
    fun `many payees of a server do not hide the loans`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val payees = (1..4).map { phone.management.createAccount(AccountDraft(name = "Obchod $it", type = AccountType.EXPENSE)).id }
        val loan = loan("Půjčka")
        val asked = ArrayList<List<String>>()
        var broken: Set<String> = emptySet()
        // Like a server: sorted by type in the order they are asked for and cut off.
        val server = object : FireflyRepository by phone.repository {
            override suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion> {
                asked.add(types)
                if (types.any { it in broken }) throw FireflyException.Server(500, "broken")
                return types.flatMap { phone.repository.autocompleteAccounts(query, listOf(it)) }.take(3)
            }
        }
        val vm = editor(server = server)
        vm.onPick(PickerTarget.SOURCE, offered(vm, PickerTarget.SOURCE).single { it.id == bank.id })
        assertEquals(listOf(API_OWN_ACCOUNT_TYPES), asked, "my own accounts: one request")
        assertEquals(payees.take(3) + loan.id, offered(vm, PickerTarget.DESTINATION).map { it.id })

        // One request that fails does not hide what the other one has found; two are an error to try again.
        broken = setOf(API_EXPENSE_ACCOUNT)
        assertEquals(listOf(loan.id), offered(vm, PickerTarget.DESTINATION).map { it.id })
        broken = setOf(API_EXPENSE_ACCOUNT, "Loan")
        vm.onOpenPicker(PickerTarget.DESTINATION)
        waitFor("the failure") { vm.state.value.picker?.results is LoadState.Error }
    }

    // ---- A process death ----

    @Test
    fun `the form and the new payer survive a process death`() = runTest {
        phone.repository.create("CZK")
        editor().apply {
            onTypeChange(TransactionType.DEPOSIT)
            onTitleChange("Výplata")
            onAmountChange("30000")
        }
        val payer = phone.management.createAccount(AccountDraft(name = "Firma", type = AccountType.REVENUE))
        val again = editor()
        again.onAccountCreated(PickerTarget.SOURCE, payer.id)
        waitFor("the payer") { again.form.source != null }
        assertEquals(TransactionType.DEPOSIT to payer.id, again.form.type to again.form.source?.id)
        assertEquals("Výplata" to "30000", again.form.title to again.form.amount)
        assertTrue(again.state.value.dirty)
    }

    @Test
    fun `the type alone is kept, a saved form is not`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val payer = phone.management.createAccount(AccountDraft(name = "Firma", type = AccountType.REVENUE))
        editor().onTypeChange(TransactionType.DEPOSIT)
        val vm = editor()
        assertEquals(TransactionType.DEPOSIT, vm.form.type)
        assertFalse(vm.state.value.dirty)

        val events = collected(vm)
        vm.onTitleChange("Výplata")
        vm.onAmountChange("30000")
        vm.onAccountCreated(PickerTarget.SOURCE, payer.id)
        vm.onAccountCreated(PickerTarget.DESTINATION, bank.id)
        waitFor("the accounts") { vm.form.source != null && vm.form.destination != null }
        vm.onSave()
        val event = next(events)
        assertTrue(event is RecurrenceEditorEvent.Saved, "$event ${vm.state.value.errors}")
        assertEquals("" to TransactionType.WITHDRAWAL, editor().form.let { it.title to it.type })

        // An existing one: the input comes back over the stored values, which stay what it is compared with.
        val id = (event as RecurrenceEditorEvent.Saved).recurrenceId
        val edit = editor(id)
        assertFalse(edit.state.value.dirty)
        edit.onNotesChange("od ledna víc")
        val restored = editor(id)
        assertEquals("Výplata" to "od ledna víc", restored.form.title to restored.form.notes)
        assertEquals("", restored.state.value.originalNotes)
        assertTrue(restored.state.value.dirty)
        restored.onNotesChange("")
        assertFalse(restored.state.value.dirty)
        assertNull(saved.get<String>("recurrenceEditorForm"))
    }

    @Test
    fun `an account that does not fit the field is not dropped silently`() = runTest {
        phone.repository.create("CZK")
        val payer = phone.management.createAccount(AccountDraft(name = "Firma", type = AccountType.REVENUE))
        val vm = editor()
        val events = collected(vm)
        vm.onAccountCreated(PickerTarget.SOURCE, payer.id)
        assertEquals(RecurrenceEditorEvent.Message(R.string.editor_new_account_not_fitting), next(events))
        assertNull(vm.form.source)
    }
}
