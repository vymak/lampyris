package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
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
