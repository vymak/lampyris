package cz.vymak.lampyris.ui.subscriptions

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate

private inline fun <reified T : Any> unsupportedSubs(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private val CZK = Currency("1", "CZK", "Kč")

private class SubsFirefly : FireflyRepository by unsupportedSubs<FireflyRepository>() {
    override suspend fun primaryCurrency(): Currency = CZK
}

/** [stored] tells whether a failing createRule keeps the rule (a lost answer) or not. */
private class SubsManagement(private val stored: Boolean) : ManagementRepository by unsupportedSubs<ManagementRepository>() {
    val rules = mutableListOf<Rule>()
    var failures = 1

    override suspend fun currencies(): List<Currency> = listOf(CZK)
    override suspend fun ruleGroups() = listOf(RuleGroup(id = "g", title = "G", description = null, order = 1, active = true))
    override suspend fun rules(): List<Rule> = rules.toList()

    override suspend fun createSubscription(draft: SubscriptionDraft) = Subscription(
        id = "s", name = draft.name, currency = CZK, amountMin = draft.amountMin, amountMax = draft.amountMax, date = draft.date,
        endDate = null, repeatFrequency = "monthly", skip = 0, active = true, payDates = emptyList(), paidDates = emptyList(),
        nextExpectedMatch = null, notes = null, groupTitle = null,
    )

    override suspend fun createRule(draft: RuleDraft): Rule {
        val fails = failures-- > 0
        val rule = Rule(
            id = "r${rules.size + 1}", groupId = draft.groupId, groupTitle = null, title = draft.title, description = null,
            order = 1, active = true, strict = true, stopProcessing = false, moment = draft.moment,
            triggers = draft.triggers, actions = draft.actions,
        )
        if (!fails || stored) rules += rule
        if (fails) throw FireflyException.Network(IOException("offline"))
        return rule
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionEditorViewModelTest {

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a payment that repeats fills in a new subscription`() {
        val vm = SubscriptionEditorViewModel(
            management = SubsManagement(stored = false),
            repository = SubsFirefly(),
            subscriptionId = null,
            ruleTexts = MatchingRuleTexts("Předplatné: %1\$s", "", "Pravidla", ""),
            prefill = SubscriptionPrefill(" Energy ", BigDecimal("3450.00"), "czk", LocalDate.of(2027, 1, 18), RepeatFrequency.WEEKLY, every = 2),
        )
        val state = vm.state.value
        assertEquals("Energy" to "Energy", state.form.name to state.form.ruleText)
        assertEquals("3450", state.form.amountMin.filter { it.isDigit() }.take(4))
        assertEquals(state.form.amountMin, state.form.effectiveAmountMax)
        assertEquals(LocalDate.of(2027, 1, 18), state.form.date)
        assertEquals(RepeatFrequency.WEEKLY to 2, state.form.frequency to state.form.every)
        assertEquals("CZK", state.form.currencyCode)
        // Nothing the user typed is lost by leaving it.
        assertEquals(false, state.dirty)
        assertEquals(true, state.canSave)
    }

    private fun retried(management: SubsManagement): SubscriptionEditorViewModel {
        val vm = SubscriptionEditorViewModel(
            management = management,
            repository = SubsFirefly(),
            subscriptionId = null,
            ruleTexts = MatchingRuleTexts("Předplatné: %1\$s", "", "Pravidla", ""),
            today = { LocalDate.of(2026, 12, 10) },
        )
        vm.onNameChange("Netflix")
        vm.onAmountMinChange("259")
        vm.onSave()
        assertNotNull(vm.state.value.ruleFailure)
        vm.retryRule()
        assertNull(vm.state.value.ruleFailure)
        return vm
    }

    @Test
    fun `a retry after a lost answer keeps the one matching rule`() {
        val management = SubsManagement(stored = true)
        retried(management)
        assertEquals(listOf("Předplatné: Netflix"), management.rules.map { it.title })
    }

    @Test
    fun `a retry after a real failure creates the rule`() {
        val management = SubsManagement(stored = false)
        retried(management)
        assertEquals(listOf("Předplatné: Netflix"), management.rules.map { it.title })
    }
}
