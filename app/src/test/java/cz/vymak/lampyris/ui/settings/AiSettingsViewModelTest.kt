package cz.vymak.lampyris.ui.settings

import android.app.Activity
import cz.vymak.lampyris.billing.AiUnlock
import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiModel
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.CategorySuggestion
import cz.vymak.lampyris.domain.ai.ChatAnswer
import cz.vymak.lampyris.domain.ai.ChatContext
import cz.vymak.lampyris.domain.ai.ChatHistory
import cz.vymak.lampyris.domain.ai.ChatToolbox
import cz.vymak.lampyris.domain.ai.MailPayment
import cz.vymak.lampyris.domain.ai.ParsedTransaction
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.ai.RuleSuggestion
import cz.vymak.lampyris.domain.ai.TransactionParseContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

private fun model(id: String) = AiModel(id = id, displayName = "Model $id")

/** In-memory [AiRepository] that records calls; a set [gate] suspends saveKey/setModel until completed. */
private class FakeAiRepository(initial: AiSettings = AiSettings()) : AiRepository {
    val state = MutableStateFlow(initial)
    override val settings: Flow<AiSettings> = state

    var models = listOf(model("lite"), model("hydrogen"))
    var listError: Exception? = null
    var saveError: Exception? = null
    var removeError: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    var listGate: CompletableDeferred<Unit>? = null

    val listedKeys = mutableListOf<String>()
    var savedKeyListings = 0
    val savedKeys = mutableListOf<Pair<String, String>>()
    val setModels = mutableListOf<String>()
    var removeCalls = 0
    val consents = mutableListOf<Boolean>()
    val textEntryConsents = mutableListOf<Boolean>()

    override suspend fun listModels(apiKey: String): List<AiModel> {
        listedKeys += apiKey
        listGate?.await()
        listError?.let { throw it }
        return models
    }

    override suspend fun listModelsWithSavedKey(): List<AiModel> {
        savedKeyListings++
        listError?.let { throw it }
        return models
    }

    override suspend fun saveKey(apiKey: String, model: AiModel) {
        gate?.await()
        saveError?.let { throw it }
        savedKeys += apiKey to model.id
        state.value = AiSettings(hasKey = true, modelId = model.id, modelDisplayName = model.displayName)
    }

    override suspend fun setModel(model: AiModel) {
        gate?.await()
        saveError?.let { throw it }
        setModels += model.id
        state.update { it.copy(modelId = model.id, modelDisplayName = model.displayName) }
    }

    override suspend fun removeKey() {
        removeCalls++
        removeError?.let { throw it }
        state.value = AiSettings()
    }

    override suspend fun setConsent(given: Boolean) {
        consents += given
        state.update { it.copy(consentGiven = given) }
    }

    override suspend fun setTextEntryConsent(given: Boolean) {
        textEntryConsents += given
        state.update { it.copy(textEntryConsentGiven = given) }
    }

    override suspend fun setChatConsent(given: Boolean) {
        state.update { it.copy(chatConsentGiven = given) }
    }

    override suspend fun setImportConsent(given: Boolean) {
        state.update { it.copy(importConsentGiven = given) }
    }

    override suspend fun setMailConsent(given: Boolean) {
        state.update { it.copy(mailConsentGiven = given) }
    }

    override suspend fun suggestCategories(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<CategorySuggestion> = throw UnsupportedOperationException()

    override suspend fun readMailPayments(text: String): List<MailPayment> = throw UnsupportedOperationException()

    override suspend fun setAutoExtractShared(enabled: Boolean) {
        state.update { it.copy(autoExtractShared = enabled) }
    }

    override suspend fun chat(
        history: ChatHistory,
        message: String,
        context: ChatContext,
        toolbox: ChatToolbox,
        onToolCall: (name: String) -> Unit,
    ): ChatAnswer = throw UnsupportedOperationException()

    override suspend fun scanReceipt(
        document: ByteArray,
        categories: List<String>,
        preferredCurrency: String?,
        mimeType: String,
    ): ReceiptScan =
        throw UnsupportedOperationException()

    override suspend fun parseTransaction(text: String, context: TransactionParseContext): ParsedTransaction =
        throw UnsupportedOperationException()

    override suspend fun suggestRules(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<RuleSuggestion> = throw UnsupportedOperationException()
}

/** Google Play as the test sets it; [purchase] counts the purchase sheets opened. */
private class FakeAiUnlock(initial: AiUnlockState = AiUnlockState.Locked("50,00 Kč")) : AiUnlock {
    override val unlocked = MutableStateFlow(false)
    override val state = MutableStateFlow(initial)
    override val problems = MutableSharedFlow<PurchaseProblem>(extraBufferCapacity = 1)
    var purchases = 0
    var refreshes = 0

    override fun start() = Unit

    override fun refresh() {
        refreshes++
    }

    override suspend fun purchase(activity: Activity) {
        purchases++
    }
}

class AiSettingsLogicTest {

    @Test
    fun `sanitizing removes every whitespace around and inside the pasted key`() {
        assertEquals("AIzaSyAbc123", sanitizeAiKey("  AIzaSy Abc123\n"))
        assertEquals("abc", sanitizeAiKey("\ta\r\nb c "))
        assertEquals("", sanitizeAiKey(" \n "))
    }

    @Test
    fun `key format is not validated, only what cannot be sent in a header`() {
        assertNull(aiKeyFieldMessage("AIzaSyAbc123"))
        assertNull(aiKeyFieldMessage("x")) // new auth keys have an undocumented format
        assertNull(aiKeyFieldMessage("a-b_c.d~e!f"))
        assertEquals(AiKeyFieldMessage.EMPTY, aiKeyFieldMessage(""))
        assertEquals(AiKeyFieldMessage.INVALID_CHARACTERS, aiKeyFieldMessage("klíč"))
        assertEquals(AiKeyFieldMessage.INVALID_CHARACTERS, aiKeyFieldMessage("„AIza“"))
        assertEquals(AiKeyFieldMessage.INVALID_CHARACTERS, aiKeyFieldMessage("a\u0007b"))
        assertNull(aiKeyFieldMessage("a".repeat(MAX_AI_KEY_LENGTH)))
        assertEquals(AiKeyFieldMessage.TOO_LONG, aiKeyFieldMessage("a".repeat(MAX_AI_KEY_LENGTH + 1)))
    }

    @Test
    fun `preselection keeps a listed model and falls back to the recommended first one`() {
        val models = listOf(model("lite"), model("hydrogen"))
        assertEquals("hydrogen", preselectModel(models, "hydrogen"))
        assertEquals("lite", preselectModel(models, "gone"))
        assertEquals("lite", preselectModel(models, null))
        assertNull(preselectModel(emptyList(), "lite"))
    }

    @Test
    fun `sheet state never prints the key`() {
        val text = AiSheetState(session = 1, mode = AiSheetMode.ADD_KEY, key = "SECRET-KEY-123").toString()
        assertFalse(text.contains("SECRET"), text)
        assertTrue(text.contains("redacted"), text)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AiSettingsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `adding a key verifies it, preselects the recommended model and saves both`() {
        val ai = FakeAiRepository()
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        assertEquals(AiSettings(), vm.state.value.settings)

        vm.openAddKey()
        assertEquals(AiSheetMode.ADD_KEY, vm.state.value.sheet?.mode)
        assertEquals(AiSheetStep.KEY, vm.state.value.sheet?.step)

        vm.onKeyPasted("  AIzaKEY\n")
        assertEquals("AIzaKEY", vm.state.value.sheet?.key)
        vm.verifyKey()
        assertEquals(listOf("AIzaKEY"), ai.listedKeys)
        val sheet = vm.state.value.sheet!!
        assertEquals(AiSheetStep.MODEL, sheet.step)
        assertFalse(sheet.verifying)
        assertEquals("lite", sheet.selectedModelId)

        vm.selectModel("hydrogen")
        vm.save()
        assertEquals(listOf("AIzaKEY" to "hydrogen"), ai.savedKeys)
        val done = vm.state.value
        val doneSheet = done.sheet!!
        assertTrue(doneSheet.completed)
        assertEquals("", doneSheet.key) // dropped from memory once saved
        assertEquals(AiSettingsEvent.KeySaved, done.event)
        assertTrue(done.settings!!.hasKey)

        vm.closeSheet()
        vm.eventShown()
        assertNull(vm.state.value.sheet)
        assertNull(vm.state.value.event)
    }

    @Test
    fun `typed key is trimmed and checked locally before anything is sent`() {
        val ai = FakeAiRepository()
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        vm.onKeyChange("   ")
        vm.verifyKey()
        assertEquals(AiKeyFieldMessage.EMPTY, vm.state.value.sheet?.keyMessage)
        vm.onKeyChange("klíč")
        vm.verifyKey()
        assertEquals(AiKeyFieldMessage.INVALID_CHARACTERS, vm.state.value.sheet?.keyMessage)
        assertTrue(ai.listedKeys.isEmpty())

        vm.onKeyPasted("   ")
        assertEquals(AiKeyFieldMessage.CLIPBOARD_EMPTY, vm.state.value.sheet?.keyMessage)
        vm.onKeyChange(" abc ")
        assertNull(vm.state.value.sheet?.keyMessage)
        vm.verifyKey()
        assertEquals(listOf("abc"), ai.listedKeys)
    }

    @Test
    fun `invalid key stays on the key step with the error`() {
        val ai = FakeAiRepository().apply { listError = AiException.InvalidKey() }
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        vm.onKeyChange("bad")
        vm.verifyKey()
        val sheet = vm.state.value.sheet!!
        assertEquals(AiSheetStep.KEY, sheet.step)
        assertFalse(sheet.verifying)
        assertInstanceOf(AiException.InvalidKey::class.java, sheet.error)
        assertTrue(isAiKeyProblem(sheet.error))

        vm.onKeyChange("better")
        assertNull(vm.state.value.sheet?.error)
    }

    @Test
    fun `failed smoke test stores nothing and keeps the sheet open`() {
        val ai = FakeAiRepository().apply { saveError = AiException.PermissionDenied("Your API key was reported as leaked.") }
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        vm.onKeyChange("key")
        vm.verifyKey()
        vm.save()
        val sheet = vm.state.value.sheet!!
        assertFalse(sheet.saving)
        assertFalse(sheet.completed)
        assertInstanceOf(AiException.PermissionDenied::class.java, sheet.error)
        assertNull(vm.state.value.event)
        assertFalse(vm.state.value.settings!!.hasKey)

        vm.backToKey()
        assertEquals(AiSheetStep.KEY, vm.state.value.sheet?.step)
        assertEquals("key", vm.state.value.sheet?.key)
    }

    @Test
    fun `sheet cannot be closed while saving`() {
        val gate = CompletableDeferred<Unit>()
        val ai = FakeAiRepository().apply { this.gate = gate }
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        vm.onKeyChange("key")
        vm.verifyKey()
        vm.save()
        assertTrue(vm.state.value.sheet!!.saving)

        vm.closeSheet()
        vm.selectModel("hydrogen")
        assertTrue(vm.state.value.sheet!!.saving)
        assertEquals("lite", vm.state.value.sheet!!.selectedModelId)

        gate.complete(Unit)
        assertTrue(vm.state.value.sheet!!.completed)
        assertEquals(listOf("key" to "lite"), ai.savedKeys)
    }

    @Test
    fun `changing the key keeps the current model selected when the new key offers it`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "hydrogen", modelDisplayName = "Model hydrogen"))
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        assertEquals(AiSheetMode.CHANGE_KEY, vm.state.value.sheet?.mode)
        vm.onKeyChange("new")
        vm.verifyKey()
        assertEquals("hydrogen", vm.state.value.sheet?.selectedModelId)
    }

    @Test
    fun `changing the model uses the saved key and skips an unchanged choice`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "hydrogen", modelDisplayName = "Model hydrogen"))
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openChangeModel()
        val sheet = vm.state.value.sheet!!
        assertEquals(AiSheetMode.CHANGE_MODEL, sheet.mode)
        assertEquals(AiSheetStep.MODEL, sheet.step)
        assertEquals(1, ai.savedKeyListings)
        assertEquals("hydrogen", sheet.selectedModelId)

        vm.save()
        assertTrue(ai.setModels.isEmpty())
        assertTrue(vm.state.value.sheet!!.completed)
        assertNull(vm.state.value.event)
        vm.closeSheet()

        vm.openChangeModel()
        vm.selectModel("lite")
        vm.save()
        assertEquals(listOf("lite"), ai.setModels)
        assertEquals(AiSettingsEvent.ModelChanged("Model lite"), vm.state.value.event)
        assertEquals("lite", vm.state.value.settings?.modelId)
    }

    @Test
    fun `revoked saved key offers entering a new one`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "lite")).apply {
            listError = AiException.PermissionDenied(null)
        }
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openChangeModel()
        val sheet = vm.state.value.sheet!!
        assertFalse(sheet.loadingModels)
        assertTrue(sheet.models.isEmpty())
        assertTrue(isAiKeyProblem(sheet.error))

        ai.listError = null
        vm.retryModels()
        assertEquals(2, vm.state.value.sheet!!.models.size)

        vm.switchToNewKey()
        val newKey = vm.state.value.sheet!!
        assertEquals(AiSheetMode.CHANGE_KEY, newKey.mode)
        assertEquals(AiSheetStep.KEY, newKey.step)
        assertTrue(newKey.session > sheet.session)
    }

    @Test
    fun `closing during verification drops the late result`() {
        val listGate = CompletableDeferred<Unit>()
        val ai = FakeAiRepository().apply { this.listGate = listGate }
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.openAddKey()
        vm.onKeyChange("key")
        vm.verifyKey()
        assertTrue(vm.state.value.sheet!!.verifying)
        vm.closeSheet()
        assertNull(vm.state.value.sheet)

        vm.openAddKey()
        listGate.complete(Unit)
        val sheet = vm.state.value.sheet!!
        assertEquals(AiSheetStep.KEY, sheet.step)
        assertEquals("", sheet.key)
        assertFalse(sheet.verifying)
        assertTrue(sheet.models.isEmpty())
    }

    @Test
    fun `removing the key reports success or the failure`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "lite", consentGiven = true))
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.removeKey()
        assertEquals(1, ai.removeCalls)
        assertEquals(AiSettingsEvent.KeyRemoved, vm.state.value.event)
        assertFalse(vm.state.value.removing)
        assertFalse(vm.state.value.settings!!.hasKey)

        ai.removeError = IllegalStateException("disk")
        vm.removeKey()
        assertInstanceOf(IllegalStateException::class.java, vm.state.value.message)
        assertFalse(vm.state.value.removing)
    }

    @Test
    fun `consent switch writes through`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "lite"))
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.setConsent(true)
        vm.setConsent(false)
        assertEquals(listOf(true, false), ai.consents)
        assertFalse(vm.state.value.settings!!.consentGiven)
    }

    @Test
    fun `the text-entry consent switch writes through on its own`() {
        val ai = FakeAiRepository(AiSettings(hasKey = true, modelId = "lite", consentGiven = true))
        val vm = AiSettingsViewModel(ai, FakeAiUnlock())
        vm.setTextEntryConsent(true)
        assertEquals(listOf(true), ai.textEntryConsents)
        assertTrue(ai.consents.isEmpty())
        assertTrue(vm.state.value.settings!!.textEntryConsentGiven)
        assertTrue(vm.state.value.settings!!.consentGiven)
        vm.setTextEntryConsent(false)
        assertFalse(vm.state.value.settings!!.textEntryConsentGiven)
    }

    @Test
    fun `a purchase started here confirms the unlock once Google Play delivers it`() {
        val ai = FakeAiRepository()
        val unlock = FakeAiUnlock()
        val vm = AiSettingsViewModel(ai, unlock)
        assertEquals(AiUnlockState.Locked("50,00 Kč"), vm.state.value.unlock)

        vm.purchase(Activity())
        assertEquals(1, unlock.purchases)
        assertFalse(vm.state.value.purchasing)
        assertNull(vm.state.value.event)

        ai.state.value = AiSettings(unlocked = true)
        assertEquals(AiSettingsEvent.Unlocked, vm.state.value.event)
        vm.eventShown()
        ai.state.value = AiSettings(unlocked = false)
        ai.state.value = AiSettings(unlocked = true)
        assertNull(vm.state.value.event, "only the purchase started here is confirmed")
    }

    @Test
    fun `no purchase sheet unless Google Play sells it and the AI is still locked`() {
        val unlock = FakeAiUnlock(AiUnlockState.NotOffered)
        val vm = AiSettingsViewModel(FakeAiRepository(), unlock)
        vm.purchase(Activity())
        unlock.state.value = AiUnlockState.Pending
        vm.purchase(Activity())
        assertEquals(0, unlock.purchases)

        unlock.state.value = AiUnlockState.Locked("2,00 €")
        val unlocked = AiSettingsViewModel(FakeAiRepository(AiSettings(unlocked = true)), unlock)
        unlocked.purchase(Activity())
        assertEquals(0, unlock.purchases)
    }

    @Test
    fun `a failed purchase is shown once and retry asks Google Play again`() {
        val ai = FakeAiRepository()
        val unlock = FakeAiUnlock()
        val vm = AiSettingsViewModel(ai, unlock)
        vm.purchase(Activity())
        unlock.problems.tryEmit(PurchaseProblem.NETWORK)
        assertEquals(PurchaseProblem.NETWORK, vm.state.value.purchaseProblem)
        vm.purchaseProblemShown()
        assertNull(vm.state.value.purchaseProblem)

        // The failed attempt no longer waits for an unlock: a later one (e.g. a promo code) is not "confirmed" here.
        ai.state.value = AiSettings(unlocked = true)
        assertNull(vm.state.value.event)

        vm.retryUnlock()
        assertEquals(1, unlock.refreshes)
        assertFalse(vm.state.value.canLockForTesting)
    }
}
