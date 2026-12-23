package cz.vymak.lampyris.ui.piggybanks

import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private inline fun <reified T : Any> unsupportedPiggy(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class PiggyFirefly(private val piggyBank: PiggyBank, val accounts: MutableList<Account> = mutableListOf()) :
    FireflyRepository by unsupportedPiggy<FireflyRepository>() {
    override suspend fun accounts(type: AccountListType): List<Account> = accounts.filter { it.type == AccountType.ASSET }
    override suspend fun account(id: String): Account = accounts.single { it.id == id }
    override suspend fun piggyBanks(): List<PiggyBank> = listOf(piggyBank)
}

private class PiggyManagement(private val piggyBank: PiggyBank) : ManagementRepository by unsupportedPiggy<ManagementRepository>() {
    val updates = mutableListOf<PiggyBankDraft>()

    override suspend fun piggyBankDraft(id: String) = PiggyBankDraft(
        name = piggyBank.name,
        accountIds = piggyBank.accounts.map { it.accountId },
        targetAmount = piggyBank.targetAmount,
        startDate = piggyBank.startDate,
        targetDate = piggyBank.targetDate,
    )

    var refusal: Exception? = null

    override suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft): PiggyBank {
        refusal?.let { throw it }
        updates += draft
        return piggyBank
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PiggyBankEditorViewModelTest {

    private val czk = Currency("1", "CZK", "Kč")
    private val today = LocalDate.of(2026, 12, 10)

    private fun piggyBank(startDate: LocalDate? = LocalDate.of(2026, 1, 1)) = PiggyBank(
        id = "1", name = "Dovolená", currency = czk, targetAmount = BigDecimal("10000"), currentAmount = BigDecimal("7000"),
        leftToSave = null, percentage = null, startDate = startDate, targetDate = null, groupTitle = null, notes = null,
        active = true, order = null,
        accounts = listOf(
            PiggyBankAccount("1", "Běžný účet", BigDecimal("2000")),
            PiggyBankAccount("2", "Spoření", BigDecimal("5000")),
        ),
    )

    private fun editor(piggyBank: PiggyBank): Pair<PiggyBankEditorViewModel, PiggyManagement> {
        val management = PiggyManagement(piggyBank)
        return PiggyBankEditorViewModel(management, PiggyFirefly(piggyBank), "1", today = { today }) to management
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the confirmation goes with the draft, other changes are sent without it`() {
        val (vm, management) = editor(piggyBank())
        vm.onNameChange("Moře")
        vm.onSave()
        assertFalse(management.updates.single().moneyRemovalConfirmed)

        val (unlinking, other) = editor(piggyBank())
        unlinking.onToggleAccount("1")
        unlinking.onTargetAmountChange("4000")
        unlinking.onSave()
        assertTrue(other.updates.isEmpty(), "asked first")
        val confirmation = unlinking.confirmation.value!!
        assertEquals(BigDecimal("2000"), confirmation.removedAmount)
        assertEquals(0, BigDecimal("1000").compareTo(confirmation.excessOverTarget))

        unlinking.confirmSave()
        val draft = other.updates.single()
        assertTrue(draft.moneyRemovalConfirmed)
        assertEquals(listOf("2"), draft.accountIds)
        assertEquals(0, BigDecimal("4000").compareTo(draft.targetAmount))
    }

    @Test
    fun `a missing start date stays empty and does not block the target date`() {
        val (vm, management) = editor(piggyBank(startDate = null))
        assertNull(vm.state.value.form.startDate)
        assertTrue(vm.state.value.canClearStartDate)
        vm.onTargetDateChange(today) // not after today, which used to be filled in as the start
        assertNull(vm.state.value.error(PiggyField.TARGET_DATE))
        vm.onSave()
        assertNull(management.updates.single().startDate)
        assertEquals(today, management.updates.single().targetDate)

        val (dated, sent) = editor(piggyBank(startDate = null))
        dated.onStartDateChange(today)
        dated.onSave()
        assertEquals(today, sent.updates.single().startDate)

        assertFalse(editor(piggyBank()).first.state.value.canClearStartDate, "a stored start date cannot be cleared")
    }

    // ---- A process death ----

    private fun account(id: String, name: String, type: AccountType = AccountType.ASSET) = Account(
        id = id, name = name, type = type, role = null, currency = czk, balance = BigDecimal.ZERO, balanceInPrimary = null, active = true,
        includeInNetWorth = true, accountNumber = null, iban = null, liabilityType = null, liabilityDirection = null, notes = null,
        lastActivity = null, order = null, groupTitle = null,
    )

    @Test
    fun `the form of a new piggy bank and its new account survive a process death`() {
        val firefly = PiggyFirefly(piggyBank())
        val saved = SavedStateHandle()
        fun editor() = PiggyBankEditorViewModel(PiggyManagement(piggyBank()), firefly, null, today = { today }, savedState = saved)
        editor().apply {
            onNameChange("Kolo")
            onTargetAmountChange("12000")
            onTargetDateChange(LocalDate.of(2027, 6, 1))
            onNotesChange("horské")
            onGroupChange("Sport")
            onStartDateChange(null)
        }
        firefly.accounts += account("5", "Banka")
        val again = editor()
        again.onAccountCreated("5")
        val form = again.state.value.form
        assertEquals(
            PiggyBankForm("Kolo", listOf("5"), hasTarget = true, "12000", null, LocalDate.of(2027, 6, 1), "horské", "Sport"),
            form,
        )
        assertTrue(again.state.value.dirty)
    }

    @Test
    fun `the input of a stored piggy bank comes back over its values and goes once it is saved`() {
        val management = PiggyManagement(piggyBank())
        val saved = SavedStateHandle()
        fun editor() = PiggyBankEditorViewModel(management, PiggyFirefly(piggyBank()), "1", today = { today }, savedState = saved)
        editor().onNameChange("Moře")
        val again = editor()
        assertEquals("Moře" to "Dovolená", again.state.value.let { it.form.name to it.initialForm.name })
        assertEquals(listOf("1", "2"), again.state.value.form.accountIds)

        // A refused save keeps the input, a stored one does not.
        management.refusal = IllegalStateException("refused")
        again.onSave()
        assertEquals("Moře", editor().state.value.form.name)
        management.refusal = null
        again.onSave()
        assertEquals("Moře", management.updates.single().name)
        assertFalse(editor().state.value.dirty)
    }

    @Test
    fun `an account that cannot be linked is not dropped silently`() = runTest {
        val firefly = PiggyFirefly(piggyBank(), mutableListOf(account("6", "Cestovka", AccountType.EXPENSE)))
        val vm = PiggyBankEditorViewModel(PiggyManagement(piggyBank()), firefly, null, today = { today })
        vm.onAccountCreated("6")
        assertEquals(PiggyBankEditorEvent.Message(R.string.editor_new_account_not_fitting), vm.events.first())
        assertTrue(vm.state.value.form.accountIds.isEmpty())
    }
}
