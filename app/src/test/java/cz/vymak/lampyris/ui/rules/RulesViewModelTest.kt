package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.ui.common.dataOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy

private inline fun <reified T : Any> unsupportedRules(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class EmptyManagement : ManagementRepository by unsupportedRules<ManagementRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    override suspend fun ruleGroups(): List<RuleGroup> = emptyList()
    override suspend fun rules(): List<Rule> = emptyList()
}

private fun testRule(id: String, order: Int) = Rule(
    id = id, groupId = "g", groupTitle = null, title = "Rule $id", description = null, order = order, active = true,
    strict = true, stopProcessing = false, moment = RuleTriggerMoment.STORE, triggers = emptyList(), actions = emptyList(),
)

/** Three rules in one group; [offline] fails every request. */
private class OfflineManagement : ManagementRepository by unsupportedRules<ManagementRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    var offline = false
    var duringMove: () -> Unit = {}

    private fun <T> answer(value: T): T = if (offline) throw FireflyException.Network(IOException("offline")) else value

    override suspend fun ruleGroups(): List<RuleGroup> =
        answer(listOf(RuleGroup(id = "g", title = "G", description = null, order = 1, active = true)))
    override suspend fun rules(): List<Rule> = answer((1..3).map { testRule("$it", it) })
    override suspend fun setRuleActive(id: String, active: Boolean): Rule = answer(testRule(id, 1))
    override suspend fun moveRule(id: String, delta: Int) {
        duringMove()
        answer(Unit)
    }
}

private class QuietFirefly : FireflyRepository by unsupportedRules<FireflyRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
}

@OptIn(ExperimentalCoroutinesApi::class)
class RulesViewModelTest {

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aFailedMovePutsTheOrderBackEvenWithoutAReload() {
        val management = OfflineManagement()
        val vm = RulesViewModel(management, QuietFirefly())
        val rules = { vm.state.value.content.dataOrNull!!.single().rules }
        assertEquals(listOf("1", "2", "3"), rules().map { it.id })

        management.offline = true
        management.duringMove = { vm.setRuleActive(rules().first { it.id == "2" }, false) }
        vm.moveRule(rules()[2], -1)

        assertEquals(listOf("1", "2", "3"), rules().map { it.id })
        assertTrue(vm.state.value.busyRuleIds.isEmpty())
    }

    @Test
    fun onlyTheOrderOfOneGroupIsPutBack() {
        fun section(id: String, vararg ids: String) = RuleGroupSection(
            group = RuleGroup(id = id, title = id, description = null, order = 1, active = true),
            rules = ids.map { testRule(it, 1).copy(active = it != "2") },
        )
        val restored = listOf(section("g", "3", "9", "1", "2"), section("h", "5", "4")).withRuleOrder("g", listOf("1", "2", "3"))
        assertEquals(listOf(listOf("1", "2", "3", "9"), listOf("5", "4")), restored.map { s -> s.rules.map { it.id } })
        assertFalse(restored.first().rules[1].active, "a rule switched meanwhile stays as it is")
    }

    @Test
    fun theAiTipFollowsTheStoredSettingAndHidingItIsStored() {
        val stored = MutableStateFlow(false)
        var persisted = 0
        val vm = RulesViewModel(
            EmptyManagement(),
            QuietFirefly(),
            aiTipDismissed = stored,
            persistAiTipDismissed = {
                persisted++
                stored.value = true
            },
        )
        assertFalse(vm.state.value.aiTipDismissed)

        vm.dismissAiTip()
        assertTrue(vm.state.value.aiTipDismissed)
        assertEquals(1, persisted)

        // A new visit of the screen reads the stored value: the tip stays hidden.
        val again = RulesViewModel(EmptyManagement(), QuietFirefly(), aiTipDismissed = stored)
        assertTrue(again.state.value.aiTipDismissed)
    }

    @Test
    fun aFailedWriteStillHidesTheTipOnThisScreen() {
        val stored = MutableStateFlow(false)
        val vm = RulesViewModel(
            EmptyManagement(),
            QuietFirefly(),
            aiTipDismissed = stored,
            persistAiTipDismissed = { throw IllegalStateException("disk") },
        )
        vm.dismissAiTip()
        // The stored value never caught up (it flips back to false): the tip still stays hidden here.
        stored.value = true
        stored.value = false
        assertTrue(vm.state.value.aiTipDismissed)
    }
}
