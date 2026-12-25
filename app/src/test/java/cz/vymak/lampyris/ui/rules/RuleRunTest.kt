package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate

private inline fun <reified T : Any> unsupportedRun(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class DinarFirefly : FireflyRepository by unsupportedRun<FireflyRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    override suspend fun primaryCurrency() = Currency(id = "9", code = "KWD", symbol = "KD", decimals = 3)
}

/** One active rule, which matches [matches] in every period. */
private class RunManagement : ManagementRepository by unsupportedRun<ManagementRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    val rule = Rule(
        id = "1", groupId = "g", groupTitle = null, title = "Nákupy", description = null, order = 1, active = true, strict = true,
        stopProcessing = false, moment = RuleTriggerMoment.STORE,
        triggers = listOf(RuleTrigger("amount_more", "1.250")), actions = listOf(RuleAction("set_amount", "1.250")),
    )
    var matches = listOf(suggestGroup("501", suggestSplit("1")), suggestGroup("502", suggestSplit("2")))
    var testError: Exception? = null
    var testGate: CompletableDeferred<Unit>? = null
    var applyError: Exception? = null
    val applied = mutableListOf<Period>()
    var saved: RuleDraft? = null

    override suspend fun ruleGroups() = listOf(RuleGroup(id = "g", title = "G", description = null, order = 1, active = true))
    override suspend fun rule(id: String) = rule
    override suspend fun updateRule(id: String, draft: RuleDraft): Rule = rule.also { saved = draft }

    override suspend fun testRule(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> {
        testGate?.await()
        testError?.let { throw it }
        return matches
    }

    override suspend fun applyRule(id: String, start: LocalDate, end: LocalDate) {
        applied += Period(start, end)
        applyError?.let { throw it }
    }
}

/** The rule test, applying rules to existing transactions, and the amounts of a stored rule in the editor. */
@OptIn(ExperimentalCoroutinesApi::class)
class RuleRunTest {

    private val today = LocalDate.of(2026, 12, 10)
    private val autumn = defaultRulePeriod(today)
    private val year = Period(LocalDate.of(2026, 1, 1), today)
    private val management = RunManagement()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun ruleTest() = RuleTestViewModel(management, DinarFirefly(), ruleId = "1", groupId = null, today = { today })

    @Test
    fun `a test is applied to the period it was run for`() {
        val vm = ruleTest()
        assertEquals(autumn, vm.state.value.result.dataOrNull?.period)
        vm.applyToResults()
        val confirm = vm.apply.flow.value as ApplyFlow.Confirm
        assertEquals(autumn to 2, confirm.period to confirm.count)
    }

    /** A failed refresh left the old result under the new period, and applied the rule to days nobody had tested. */
    @Test
    fun `the result of another period does not stay after a failed refresh`() {
        val vm = ruleTest()
        management.testGate = CompletableDeferred()
        vm.setPeriod(year)
        // While the new period loads, the old result is only dimmed and cannot be applied.
        assertTrue(vm.state.value.isUpdating)
        vm.applyToResults()
        assertNull(vm.apply.flow.value)

        management.testGate = null
        management.testError = FireflyException.Network(IOException())
        vm.refresh()
        assertInstanceOf(LoadState.Error::class.java, vm.state.value.result)
        vm.applyToResults()
        assertNull(vm.apply.flow.value)

        management.testError = null
        vm.retry()
        assertEquals(year, vm.state.value.result.dataOrNull?.period)
        // A failed refresh of the same period keeps its result.
        management.testError = FireflyException.Network(IOException())
        vm.refresh()
        assertEquals(year, vm.state.value.result.dataOrNull?.period)
        assertInstanceOf(FireflyException.Network::class.java, vm.state.value.transientError)
    }

    @Test
    fun `a run without an answer does not invite to repeat it`() {
        val vm = ruleTest()
        val lost = FireflyException.Network(SocketTimeoutException())
        management.applyError = lost
        vm.applyToResults()
        vm.apply.confirm()
        assertEquals(lost, (vm.apply.flow.value as ApplyFlow.Unknown).error)
        vm.apply.dismiss()
        assertNull(vm.apply.flow.value)

        // A refusal is an ordinary failure: nothing ran.
        management.applyError = FireflyException.Forbidden()
        vm.applyToResults()
        vm.apply.confirm()
        assertNull(vm.apply.flow.value)
        assertEquals(listOf(autumn, autumn), management.applied)
    }

    @Test
    fun `an outcome is unknown unless the run never left or was refused`() {
        fun unknown(cause: Exception) = applyOutcomeUnknown(FireflyException.Network(cause))
        assertTrue(unknown(SocketTimeoutException()))
        assertTrue(unknown(IOException("unexpected end of stream")))
        assertTrue(applyOutcomeUnknown(FireflyException.NotFireflyApi(504)))
        assertTrue(applyOutcomeUnknown(FireflyException.Server(500, "")))
        assertFalse(unknown(UnknownHostException()))
        assertFalse(unknown(ConnectException()))
        // The connection was lost while the rules ran, and there was none for the second attempt of the HTTP client.
        assertTrue(unknown(ConnectException().apply { addSuppressed(IOException("reset")) }))
        assertFalse(unknown(ConnectException().apply { addSuppressed(ConnectException()) }))
        assertFalse(applyOutcomeUnknown(FireflyException.NotFound()))
        assertFalse(applyOutcomeUnknown(FireflyException.Validation("", emptyMap())))
        assertFalse(applyOutcomeUnknown(IllegalStateException()))
    }

    @Test
    fun `the editor reads the amounts of a rule with the decimals of the primary currency`() {
        val vm = RuleEditorViewModel(management, DinarFirefly(), ruleId = "1", initialGroupId = null, today = { today })
        assertEquals("1.250", vm.state.value.form.triggers.single().value)
        vm.onTitleChange("Jinak")
        vm.onSave()
        val sent = requireNotNull(management.saved)
        assertEquals("1.250" to "1.250", sent.triggers.single().value to sent.actions.single().value)
    }
}
