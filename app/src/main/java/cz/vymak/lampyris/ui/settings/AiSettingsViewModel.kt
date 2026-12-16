package cz.vymak.lampyris.ui.settings

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.billing.AiUnlock
import cz.vymak.lampyris.billing.AiUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import cz.vymak.lampyris.domain.ai.AiModel
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which flow the AI sheet runs. */
enum class AiSheetMode {
    /** No key saved yet: enter and verify a key, pick a model, save (smoke test). */
    ADD_KEY,

    /** Replace the saved key: the same steps as [ADD_KEY]. */
    CHANGE_KEY,

    /** Pick another model for the saved key. */
    CHANGE_MODEL,
}

enum class AiSheetStep { KEY, MODEL }

/**
 * Message under the key field. The key format is not documented (docs/AI_ATTACHMENTS_NOTES.md §1), so only what can
 * never be a key is rejected locally.
 */
enum class AiKeyFieldMessage { EMPTY, INVALID_CHARACTERS, TOO_LONG, CLIPBOARD_EMPTY }

/**
 * The open AI sheet. The typed key lives only here, in memory: never in saved state, never logged ([toString] is
 * redacted), and dropped once it is saved or the sheet closes.
 */
data class AiSheetState(
    /** Identifies one opening; results of an earlier opening are ignored. */
    val session: Long,
    val mode: AiSheetMode,
    val step: AiSheetStep = if (mode == AiSheetMode.CHANGE_MODEL) AiSheetStep.MODEL else AiSheetStep.KEY,
    val key: String = "",
    val keyMessage: AiKeyFieldMessage? = null,
    /** models.list with the typed key is running. */
    val verifying: Boolean = false,
    /** Models for the saved key are loading ([AiSheetMode.CHANGE_MODEL]). */
    val loadingModels: Boolean = false,
    /** Usable models, the recommended one first. */
    val models: List<AiModel> = emptyList(),
    val selectedModelId: String? = null,
    /** saveKey / setModel (with its smoke test) is running; the sheet cannot be closed meanwhile. */
    val saving: Boolean = false,
    /** Done: the sheet animates away and then calls [AiSettingsViewModel.closeSheet]. */
    val completed: Boolean = false,
    /** Last failure of verifying the key, loading the models or saving. */
    val error: Throwable? = null,
) {
    val busy: Boolean get() = verifying || saving || completed
    val selectedModel: AiModel? get() = models.firstOrNull { it.id == selectedModelId }

    override fun toString(): String =
        "AiSheetState(session=$session, mode=$mode, step=$step, key=<${if (key.isEmpty()) "empty" else "redacted"}>, " +
            "keyMessage=$keyMessage, verifying=$verifying, loadingModels=$loadingModels, models=${models.size}, " +
            "selectedModelId=$selectedModelId, saving=$saving, completed=$completed, " +
            "error=${error?.javaClass?.simpleName})"
}

/** One-shot confirmations shown in a snackbar. */
sealed interface AiSettingsEvent {
    data object KeySaved : AiSettingsEvent
    data class ModelChanged(val displayName: String) : AiSettingsEvent
    data object KeyRemoved : AiSettingsEvent

    /** A purchase started here has just unlocked the AI features. */
    data object Unlocked : AiSettingsEvent
}

data class AiSettingsUiState(
    /** Null until the repository delivers the first value. */
    val settings: AiSettings? = null,
    /** The open add-key / change-model sheet, or null. */
    val sheet: AiSheetState? = null,
    val removing: Boolean = false,
    /** Shown once in a snackbar, then [AiSettingsViewModel.eventShown]. */
    val event: AiSettingsEvent? = null,
    /** A failed write (remove key, consent), shown once in a snackbar, then [AiSettingsViewModel.messageShown]. */
    val message: Throwable? = null,
    /** What Google Play says about the purchase that unlocks the AI ([AiSettings.unlocked] is what counts). */
    val unlock: AiUnlockState = AiUnlockState.Checking,
    /** The purchase sheet is being prepared (product details); the outcome arrives later in [unlock]. */
    val purchasing: Boolean = false,
    /** Debug builds: Settings offers to lock the AI again. */
    val canLockForTesting: Boolean = false,
    /** A purchase that did not happen, shown once in a snackbar, then [AiSettingsViewModel.purchaseProblemShown]. */
    val purchaseProblem: PurchaseProblem? = null,
)

/** Longest text the key field takes; anything longer is not an API key (a whole paragraph pasted by mistake). */
internal const val MAX_AI_KEY_LENGTH = 512

/** The key without whitespace: copying from a browser often adds spaces or a line break around it. */
internal fun sanitizeAiKey(value: String): String = value.filterNot { it.isWhitespace() }

/**
 * Local check of a sanitized key: empty, too long, or with characters that cannot be sent in an HTTP header (only
 * printable ASCII can). The key format itself is not validated.
 */
internal fun aiKeyFieldMessage(key: String): AiKeyFieldMessage? = when {
    key.isEmpty() -> AiKeyFieldMessage.EMPTY
    key.length > MAX_AI_KEY_LENGTH -> AiKeyFieldMessage.TOO_LONG
    key.any { it !in '!'..'~' } -> AiKeyFieldMessage.INVALID_CHARACTERS
    else -> null
}

/** Model preselected in the picker: [preferredId] when it is listed, else the first (recommended) one. */
internal fun preselectModel(models: List<AiModel>, preferredId: String?): String? =
    models.firstOrNull { it.id == preferredId }?.id ?: models.firstOrNull()?.id

/**
 * AI section of the settings: the purchase that unlocks the AI ([AiUnlock]), the saved state ([AiSettings], the key
 * itself is never exposed), the add-key and change-model sheet, removing the key and the consent to send receipts to
 * Google.
 */
class AiSettingsViewModel(private val ai: AiRepository, private val unlock: AiUnlock) : ViewModel() {

    private val _state = MutableStateFlow(AiSettingsUiState(canLockForTesting = unlock.canLockForTesting))
    val state: StateFlow<AiSettingsUiState> = _state.asStateFlow()

    private var sheetJob: Job? = null
    private var nextSession = 1L

    /** The user started a purchase here: its unlock is confirmed with [AiSettingsEvent.Unlocked]. */
    private var awaitingPurchase = false

    init {
        viewModelScope.launch {
            ai.settings
                .catch { e ->
                    if (e !is Exception) throw e
                    _state.update { it.copy(settings = it.settings ?: AiSettings(), message = e) }
                }
                .collect { settings ->
                    val justUnlocked = awaitingPurchase && settings.unlocked && _state.value.settings?.unlocked == false
                    if (settings.unlocked) awaitingPurchase = false
                    _state.update {
                        it.copy(settings = settings, event = if (justUnlocked) AiSettingsEvent.Unlocked else it.event)
                    }
                }
        }
        viewModelScope.launch {
            unlock.state.collect { unlockState -> _state.update { it.copy(unlock = unlockState) } }
        }
        viewModelScope.launch {
            unlock.problems.collect { problem ->
                awaitingPurchase = false
                _state.update { it.copy(purchaseProblem = problem) }
            }
        }
    }

    /** Opens Google Play's purchase sheet over [activity] (only while it sells the purchase). */
    fun purchase(activity: Activity) {
        val current = _state.value
        if (current.purchasing || current.unlock !is AiUnlockState.Locked || current.settings?.unlocked == true) return
        awaitingPurchase = true
        _state.update { it.copy(purchasing = true) }
        viewModelScope.launch {
            try {
                unlock.purchase(activity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                awaitingPurchase = false
                _state.update { it.copy(purchaseProblem = PurchaseProblem.FAILED) }
            } finally {
                _state.update { it.copy(purchasing = false) }
            }
        }
    }

    /** Asks Google Play again (no answer, a pending payment, a promo code redeemed in the Play Store). */
    fun retryUnlock() {
        unlock.refresh()
    }

    /** Debug builds only: forgets the simulated purchase. */
    fun lockForTesting() {
        if (!unlock.canLockForTesting) return
        viewModelScope.launch {
            try {
                unlock.lockForTesting()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun purchaseProblemShown() {
        _state.update { it.copy(purchaseProblem = null) }
    }

    /** Opens the key flow: "add" without a saved key, "change" with one. */
    fun openAddKey() {
        if (_state.value.sheet?.saving == true) return
        sheetJob?.cancel()
        val mode = if (_state.value.settings?.hasKey == true) AiSheetMode.CHANGE_KEY else AiSheetMode.ADD_KEY
        _state.update { it.copy(sheet = AiSheetState(session = nextSession++, mode = mode)) }
    }

    /** Opens the model picker for the saved key and loads its models. */
    fun openChangeModel() {
        if (_state.value.sheet?.saving == true) return
        sheetJob?.cancel()
        _state.update {
            it.copy(
                sheet = AiSheetState(
                    session = nextSession++,
                    mode = AiSheetMode.CHANGE_MODEL,
                    selectedModelId = it.settings?.modelId,
                ),
            )
        }
        loadSavedKeyModels()
    }

    fun retryModels() {
        val sheet = _state.value.sheet ?: return
        if (sheet.mode == AiSheetMode.CHANGE_MODEL && !sheet.busy && !sheet.loadingModels) loadSavedKeyModels()
    }

    /** The saved key stopped working while changing the model: enter a new key in the same sheet instead. */
    fun switchToNewKey() {
        val sheet = _state.value.sheet ?: return
        if (sheet.busy) return
        sheetJob?.cancel()
        _state.update { it.copy(sheet = AiSheetState(session = nextSession++, mode = AiSheetMode.CHANGE_KEY)) }
    }

    fun onKeyChange(value: String) {
        if (value.length > MAX_AI_KEY_LENGTH) return
        updateSheet { sheet ->
            if (sheet.busy || sheet.step != AiSheetStep.KEY) sheet else sheet.copy(key = value, keyMessage = null, error = null)
        }
    }

    /** Text from the clipboard, cleaned of whitespace; null or blank when the clipboard holds no text. */
    fun onKeyPasted(value: String?) {
        val key = sanitizeAiKey(value.orEmpty())
        updateSheet { sheet ->
            when {
                sheet.busy || sheet.step != AiSheetStep.KEY -> sheet
                key.isEmpty() -> sheet.copy(keyMessage = AiKeyFieldMessage.CLIPBOARD_EMPTY, error = null)
                key.length > MAX_AI_KEY_LENGTH -> sheet.copy(keyMessage = AiKeyFieldMessage.TOO_LONG, error = null)
                else -> sheet.copy(key = key, keyMessage = null, error = null)
            }
        }
    }

    /** Checks the typed key with Google (models.list) and moves on to the model picker. */
    fun verifyKey() {
        val sheet = _state.value.sheet ?: return
        if (sheet.busy || sheet.step != AiSheetStep.KEY) return
        val key = sanitizeAiKey(sheet.key)
        val local = aiKeyFieldMessage(key)
        if (local != null) {
            updateSheet { it.copy(key = key, keyMessage = local, error = null) }
            return
        }
        val session = sheet.session
        // When replacing a key, keep the current model selected if the new key offers it.
        val preferred = if (sheet.mode == AiSheetMode.CHANGE_KEY) _state.value.settings?.modelId else null
        sheetJob?.cancel()
        updateSheet { it.copy(key = key, keyMessage = null, error = null, verifying = true) }
        sheetJob = viewModelScope.launch {
            try {
                val models = ai.listModels(key)
                updateSheet(session) {
                    it.copy(
                        verifying = false,
                        step = AiSheetStep.MODEL,
                        models = models,
                        selectedModelId = preselectModel(models, preferred),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSheet(session) { it.copy(verifying = false, error = e) }
            }
        }
    }

    fun selectModel(modelId: String) {
        updateSheet { sheet ->
            if (sheet.busy || sheet.models.none { it.id == modelId }) sheet else sheet.copy(selectedModelId = modelId, error = null)
        }
    }

    /** From the model step back to the key (add / change key only); the typed key stays. */
    fun backToKey() {
        val sheet = _state.value.sheet ?: return
        if (sheet.busy || sheet.mode == AiSheetMode.CHANGE_MODEL || sheet.step != AiSheetStep.MODEL) return
        sheetJob?.cancel()
        updateSheet { it.copy(step = AiSheetStep.KEY, models = emptyList(), selectedModelId = null, error = null) }
    }

    /**
     * Saves the selected model: with a new key through [AiRepository.saveKey], else [AiRepository.setModel]. Both run
     * a smoke test first and store nothing when it fails. An unchanged model just closes the sheet.
     */
    fun save() {
        val current = _state.value
        val sheet = current.sheet ?: return
        if (sheet.busy || sheet.step != AiSheetStep.MODEL) return
        val model = sheet.selectedModel ?: return
        val changeModel = sheet.mode == AiSheetMode.CHANGE_MODEL
        if (changeModel && model.id == current.settings?.modelId) {
            updateSheet { it.copy(completed = true) }
            return
        }
        val session = sheet.session
        val key = sheet.key
        sheetJob?.cancel()
        updateSheet { it.copy(saving = true, error = null) }
        sheetJob = viewModelScope.launch {
            try {
                if (changeModel) ai.setModel(model) else ai.saveKey(key, model)
                _state.update { state ->
                    state.copy(
                        sheet = state.sheet?.let {
                            if (it.session == session) it.copy(saving = false, completed = true, key = "") else it
                        },
                        event = if (changeModel) AiSettingsEvent.ModelChanged(model.displayName) else AiSettingsEvent.KeySaved,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSheet(session) { it.copy(saving = false, error = e) }
            }
        }
    }

    /** Closes the sheet and forgets the typed key; ignored while saving (the result must not get lost). */
    fun closeSheet() {
        val sheet = _state.value.sheet ?: return
        if (sheet.saving) return
        sheetJob?.cancel()
        sheetJob = null
        _state.update { it.copy(sheet = null) }
    }

    /** Forgets the key, the model and the consent. */
    fun removeKey() {
        if (_state.value.removing) return
        _state.update { it.copy(removing = true) }
        viewModelScope.launch {
            try {
                ai.removeKey()
                _state.update { it.copy(removing = false, event = AiSettingsEvent.KeyRemoved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(removing = false, message = e) }
            }
        }
    }

    fun setConsent(given: Boolean) {
        viewModelScope.launch {
            try {
                ai.setConsent(given)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun setTextEntryConsent(given: Boolean) {
        viewModelScope.launch {
            try {
                ai.setTextEntryConsent(given)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun setImportConsent(given: Boolean) = setConsent { ai.setImportConsent(given) }

    fun setMailConsent(given: Boolean) = setConsent { ai.setMailConsent(given) }

    private fun setConsent(store: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                store()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun setChatConsent(given: Boolean) {
        viewModelScope.launch {
            try {
                ai.setChatConsent(given)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun setAutoExtractShared(enabled: Boolean) {
        viewModelScope.launch {
            try {
                ai.setAutoExtractShared(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e) }
            }
        }
    }

    fun eventShown() {
        _state.update { it.copy(event = null) }
    }

    fun messageShown() {
        _state.update { it.copy(message = null) }
    }

    private fun loadSavedKeyModels() {
        val session = _state.value.sheet?.session ?: return
        sheetJob?.cancel()
        updateSheet { it.copy(loadingModels = true, error = null) }
        sheetJob = viewModelScope.launch {
            try {
                val models = ai.listModelsWithSavedKey()
                updateSheet(session) {
                    it.copy(
                        loadingModels = false,
                        models = models,
                        selectedModelId = preselectModel(models, it.selectedModelId),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSheet(session) { it.copy(loadingModels = false, error = e) }
            }
        }
    }

    /** Updates the open sheet; with [session], only when that opening is still the open one. */
    private fun updateSheet(session: Long? = null, transform: (AiSheetState) -> AiSheetState) {
        _state.update { state ->
            val sheet = state.sheet
            if (sheet == null || (session != null && sheet.session != session)) state else state.copy(sheet = transform(sheet))
        }
    }
}
