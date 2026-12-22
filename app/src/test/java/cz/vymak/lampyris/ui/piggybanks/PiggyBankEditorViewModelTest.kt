package cz.vymak.lampyris.ui.piggybanks

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private inline fun <reified T : Any> unsupportedPiggy(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class PiggyFirefly(private val piggyBank: PiggyBank) : FireflyRepository by unsupportedPiggy<FireflyRepository>() {
    override suspend fun accounts(type: AccountListType): List<Account> = emptyList()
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

    override suspend fun updatePiggyBank(id: String, draft: PiggyBankDraft): PiggyBank {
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
}
