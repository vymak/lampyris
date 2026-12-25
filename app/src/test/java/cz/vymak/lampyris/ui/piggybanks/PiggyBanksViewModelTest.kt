package cz.vymak.lampyris.ui.piggybanks

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

/** One piggy bank with [saved] on the server; the list shows it as it was loaded. */
private class PiggyServer(var saved: BigDecimal) : FireflyRepository by notUsed<FireflyRepository>() {
    private val czk = Currency("1", "CZK", "Kč")
    override val changes = MutableSharedFlow<Unit>()

    /** What the app told about each change: the amount it started from and the changes without an answer. */
    val asked = mutableListOf<Pair<BigDecimal?, List<BigDecimal>>>()

    /** What happens to the next change instead of an answer; `true` = it was sent before. */
    var failure: Pair<FireflyException, Boolean>? = null

    private fun piggyBank() = PiggyBank(
        id = "7", name = "Dovolená", currency = czk, targetAmount = null, currentAmount = saved, leftToSave = null, percentage = null,
        startDate = null, targetDate = null, groupTitle = null, notes = null, active = true, order = null,
        accounts = listOf(PiggyBankAccount("2", "Spoření", saved)),
    )

    override suspend fun primaryCurrency() = czk
    override suspend fun piggyBanks() = listOf(piggyBank())
    override suspend fun changePiggyBankAmount(
        piggyBankId: String,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
        lost: List<BigDecimal>,
        onLost: () -> Unit,
    ): PiggyBank {
        asked += expectedCurrent to lost
        failure?.let { (error, isSent) ->
            failure = null
            if (isSent) onLost()
            throw error
        }
        saved += delta
        return piggyBank()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PiggyBanksViewModelTest {

    private val today = LocalDate.of(2026, 12, 10)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun big(value: Int) = BigDecimal(value)

    @Test
    fun `a retry says what was lost, and from where it started`() {
        val server = PiggyServer(big(4500))
        val vm = PiggyBanksViewModel(server) { today }
        vm.openAmountSheet("7", PiggyAmountMode.ADD)
        server.failure = FireflyException.Network(IOException()) to true
        vm.submitAmount("2", big(500))
        server.failure = FireflyException.Network(IOException()) to true
        vm.submitAmount("2", big(300))
        vm.submitAmount("2", big(500))
        assertEquals(listOf(big(4500) to emptyList(), big(4500) to listOf(big(500)), big(4500) to listOf(big(500), big(300))), server.asked)
        assertTrue(vm.uiState.value.amountSheet!!.completed)
    }

    @Test
    fun `a new sheet knows of no lost change`() {
        val server = PiggyServer(big(1000))
        val vm = PiggyBanksViewModel(server) { today }
        vm.openAmountSheet("7", PiggyAmountMode.WITHDRAW)
        server.failure = FireflyException.Network(IOException()) to true
        vm.submitAmount("2", big(500))
        vm.dismissAmountSheet()
        vm.openAmountSheet("7", PiggyAmountMode.WITHDRAW)
        vm.submitAmount("2", big(500))
        assertEquals(big(1000) to emptyList<BigDecimal>(), server.asked.last())
    }

    @Test
    fun `a refused change starts from the amount loaded again`() {
        val server = PiggyServer(big(1000))
        val vm = PiggyBanksViewModel(server) { today }
        vm.openAmountSheet("7", PiggyAmountMode.ADD)
        server.saved = big(1500) // added elsewhere
        server.failure = FireflyException.Validation("changed", emptyMap()) to false
        vm.submitAmount("2", big(500))
        assertTrue(vm.uiState.value.amountSheet!!.error is FireflyException.Validation)
        vm.submitAmount("2", big(500))
        assertEquals(listOf(big(1000), big(1500)), server.asked.map { it.first })
        assertEquals(big(2000), server.saved)
    }

    @Test
    fun `the starting point stays only while the answer to a change is missing`() {
        val starts = mapOf("a" to PiggyStart(big(10), listOf(big(5))), "b" to PiggyStart(big(500)))
        assertEquals(starts, starts.afterError("a", starts["a"], rejected = false))
        // Refused: it was changed elsewhere, the next attempt starts from the reloaded amount.
        assertEquals(setOf("b"), starts.afterError("a", starts["a"], rejected = true).keys)
        // Nothing was sent (the read before the write failed).
        assertEquals(setOf("a"), starts.afterError("b", starts["b"], rejected = false).keys)
        assertEquals(emptyMap<String, PiggyStart>(), emptyMap<String, PiggyStart>().afterError("a", null, rejected = false))
    }
}
