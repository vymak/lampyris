package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.TestScreens
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class AccountEditorViewModelTest {

    @JvmField
    @RegisterExtension
    val screens = TestScreens()

    private val today = LocalDate.of(2026, 12, 25)
    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val stored = AccountDraft(
        name = "Účet", type = AccountType.ASSET, role = AccountRole.DEFAULT, currencyCode = "CZK", openingBalance = BigDecimal("1000"),
        openingBalanceDate = today, storedInNetWorth = true, groupTitle = "Rodina",
    )

    private val sent = mutableListOf<AccountDraft>()
    private var failure: FireflyException? = null

    private val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
        override suspend fun primaryCurrency() = czk
    }
    private val management = object : ManagementRepository by unsupported<ManagementRepository>() {
        override suspend fun currencies() = listOf(czk, Currency(id = "2", code = "EUR", symbol = "€"))
        override suspend fun accountDraft(id: String) = stored
        override suspend fun updateAccount(id: String, draft: AccountDraft): Account {
            sent += draft
            failure?.let { throw it }
            return Account(
                id = id, name = draft.name, type = AccountType.ASSET, role = null, currency = czk, balance = BigDecimal.ZERO,
                balanceInPrimary = null, active = true, includeInNetWorth = true, accountNumber = null, iban = null, liabilityType = null,
                liabilityDirection = null, notes = null, lastActivity = null, order = null, groupTitle = null,
            )
        }
    }

    /** The server may have stored the new currency before the connection was lost, so the old one is a change then. */
    @Test
    fun `after a save that failed on the way every choice is sent, also one put back`() = runTest {
        val vm = screens.open(AccountEditorViewModel(management, repository, accountId = "5", initialType = null, today = { today }))
        advanceUntilIdle()
        assertFalse(vm.state.value.canSave)

        vm.onCurrencyChange("EUR")
        failure = FireflyException.Network(IOException("lost"))
        vm.onSave()
        advanceUntilIdle()
        assertEquals("EUR" to null, sent.last().let { it.currencyCode to it.groupTitle })
        assertEquals(true, sent.last().storedActive, "not changed: not sent")

        vm.onCurrencyChange("CZK")
        assertTrue(vm.state.value.canSave)
        failure = null
        vm.onSave()
        advanceUntilIdle()
        assertEquals("CZK" to "Rodina", sent.last().let { it.currencyCode to it.groupTitle })
        assertEquals(null to null, sent.last().let { it.storedInNetWorth to it.storedActive })
    }

    /** For an account of the server's wizard the server says "left out" when it only has no value: the choice must be sent. */
    @Test
    fun `an account taken out of the net worth stays a choice after a failed save`() = runTest {
        val vm = screens.open(AccountEditorViewModel(management, repository, accountId = "5", initialType = null, today = { today }))
        advanceUntilIdle()
        vm.onIncludeInNetWorthChange(false)
        failure = FireflyException.Network(IOException("lost"))
        vm.onSave()
        advanceUntilIdle()
        failure = null
        vm.onSave()
        advanceUntilIdle()
        assertEquals(2, sent.size)
        assertTrue(sent.all { !it.includeInNetWorth && it.storedInNetWorth == true })
    }

    @Test
    fun `a refused save has stored nothing, so the unchanged account is not sent`() = runTest {
        val vm = screens.open(AccountEditorViewModel(management, repository, accountId = "5", initialType = null, today = { today }))
        advanceUntilIdle()
        vm.onCurrencyChange("EUR")
        failure = FireflyException.Validation("no", mapOf("currency_code" to listOf("no")))
        vm.onSave()
        advanceUntilIdle()
        vm.onCurrencyChange("CZK")
        assertFalse(vm.state.value.canSave)
    }
}
