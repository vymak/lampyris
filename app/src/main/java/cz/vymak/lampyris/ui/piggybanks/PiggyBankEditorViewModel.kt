package cz.vymak.lampyris.ui.piggybanks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.formatAmountPlain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

/** Callbacks of the stateless editor UI (implemented by the ViewModel, no-op in previews). */
internal interface PiggyBankEditorActions {
    fun onRetryLoad()
    fun onSave()
    fun onNameChange(text: String)
    fun onToggleAccount(accountId: String)
    fun onHasTargetChange(enabled: Boolean)
    fun onTargetAmountChange(text: String)
    fun onStartDateChange(date: LocalDate?)
    fun onTargetDateChange(date: LocalDate?)
    fun onNotesChange(text: String)
    fun onGroupChange(text: String)
}

/**
 * Create, edit and delete one piggy bank ([piggyBankId] null = new). Money is not moved here (that stays on the list
 * screen); unlinking an account that holds money or lowering the target below the saved amount is confirmed first. What
 * was typed survives a process death (see PiggyBankFormSnapshot.kt).
 */
class PiggyBankEditorViewModel(
    private val management: ManagementRepository,
    private val repository: FireflyRepository,
    private val piggyBankId: String?,
    private val today: () -> LocalDate = { LocalDate.now() },
    /** Keeps the typed form across a process death. */
    private val savedState: SavedStateHandle? = null,
) : ViewModel(), PiggyBankEditorActions {

    private val _state = MutableStateFlow(
        PiggyBankEditorUiState(isNew = piggyBankId == null, form = PiggyBankForm(startDate = today()), today = today()),
    )
    val state: StateFlow<PiggyBankEditorUiState> = _state.asStateFlow()

    private val _events = Channel<PiggyBankEditorEvent>(Channel.BUFFERED)
    val events: Flow<PiggyBankEditorEvent> = _events.receiveAsFlow()

    /** Set while the "these changes remove saved money" dialog is open. */
    private val _confirmation = MutableStateFlow<SaveConfirmation?>(null)
    val confirmation: StateFlow<SaveConfirmation?> = _confirmation.asStateFlow()

    private var showAllErrors = false
    private var serverErrors: Map<PiggyField, PiggyFieldError> = emptyMap()
    private var loadJob: Job? = null

    /** What was typed before the system stopped the app; taken over once the form is loaded. */
    private var pendingRestore: PiggyBankForm? = decodePiggyBankForm(savedState?.get<String>(FORM_KEY))

    init {
        load()
    }

    // ---- Loading ----

    override fun onRetryLoad() = load()

    private fun load() {
        loadJob?.cancel()
        _state.update { it.copy(load = LoadState.Loading) }
        loadJob = viewModelScope.launch {
            try {
                if (piggyBankId == null) loadNew() else loadExisting(piggyBankId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(load = LoadState.Error(e)) }
            }
        }
    }

    private suspend fun loadNew() {
        val options = repository.accounts(AccountListType.ASSET)
            .filter { it.active }
            .map { it.toOption(saved = null) }
        // With a single account there is nothing to choose.
        val form = PiggyBankForm(startDate = today(), accountIds = if (options.size == 1) listOf(options.first().id) else emptyList())
        val shown = restoredFormOr(form, options)
        _state.update {
            it.copy(load = LoadState.Success(Unit), form = shown, initialForm = form, accounts = options).withErrors()
        }
    }

    /**
     * The form kept across a process death instead of [loaded] (once), without accounts that are gone; [loaded] stays the
     * initial form, so the restored input counts as unsaved changes.
     */
    private fun restoredFormOr(loaded: PiggyBankForm, accounts: List<PiggyAccountOption>): PiggyBankForm {
        val restored = pendingRestore ?: return loaded
        pendingRestore = null
        return restored.copy(accountIds = restored.accountIds.filter { id -> accounts.any { it.id == id } })
    }

    private suspend fun loadExisting(id: String) = coroutineScope {
        val accounts = async { repository.accounts(AccountListType.ASSET) }
        val piggyBanks = async { repository.piggyBanks() }
        val draft = management.piggyBankDraft(id)
        val piggy = piggyBanks.await().firstOrNull { it.id == id } ?: throw FireflyException.NotFound()
        val options = buildOptions(accounts.await(), draft, piggy)
        val decimals = piggy.currency.decimals
        val target = draft.targetAmount?.takeIf { it.signum() > 0 }
        val form = PiggyBankForm(
            name = draft.name,
            accountIds = options.filter { it.saved != null || it.id in draft.accountIds }.map { it.id },
            hasTarget = target != null,
            targetAmount = target?.let { formatAmountPlain(it, decimals) }.orEmpty(),
            // Without a stored start date the field stays empty: today's date would be written with any other change.
            startDate = draft.startDate ?: piggy.startDate,
            targetDate = draft.targetDate,
            notes = draft.notes.orEmpty(),
            group = draft.groupTitle.orEmpty(),
        )
        val shown = restoredFormOr(form, options)
        _state.update {
            it.copy(
                load = LoadState.Success(Unit),
                form = shown,
                initialForm = form,
                accounts = options,
                storedCurrency = piggy.currency,
                savedTotal = piggy.currentAmount,
            ).withErrors()
        }
    }

    /**
     * Active asset accounts plus every linked account, also inactive ones and linked accounts that are not asset
     * accounts (e.g. a liability linked in the web UI): a non-empty account list replaces all links on the server,
     * so a linked account missing here would be unlinked silently.
     */
    private fun buildOptions(assets: List<Account>, draft: PiggyBankDraft, piggy: PiggyBank): List<PiggyAccountOption> {
        val savedById = piggy.accounts.associate { it.accountId to it.currentAmount }
        val linkedIds = (piggy.accounts.map { it.accountId } + draft.accountIds).distinct()
        val fromAssets = assets
            .filter { it.active || it.id in linkedIds }
            .map { it.toOption(saved = savedById[it.id] ?: if (it.id in linkedIds) BigDecimal.ZERO else null) }
        val missing = linkedIds
            .filter { id -> fromAssets.none { it.id == id } }
            .map { id ->
                val linked = piggy.accounts.firstOrNull { it.accountId == id }
                PiggyAccountOption(
                    id = id,
                    name = linked?.accountName ?: id,
                    currency = piggy.currency,
                    active = true,
                    saved = linked?.currentAmount ?: BigDecimal.ZERO,
                )
            }
        return fromAssets + missing
    }

    private fun Account.toOption(saved: BigDecimal?) =
        PiggyAccountOption(id = id, name = name, currency = currency, active = active, saved = saved)

    // ---- Form changes ----

    private fun updateForm(vararg cleared: PiggyField, transform: (PiggyBankForm) -> PiggyBankForm) {
        if (cleared.isNotEmpty()) serverErrors = serverErrors - cleared.toSet()
        _state.update { state ->
            if (!state.isLoaded || state.busy) state else state.copy(form = transform(state.form)).withErrors()
        }
        keepForm()
    }

    /** Keeps the typed form for a new process, and nothing once it is stored or being stored. */
    private fun keepForm() {
        val handle = savedState ?: return
        val state = _state.value
        // Until the form is loaded, what waits to be restored stays.
        if (!state.isLoaded) return
        if (state.saving || !state.dirty) handle.remove<String>(FORM_KEY) else handle[FORM_KEY] = state.form.encode()
    }

    override fun onNameChange(text: String) = updateForm(PiggyField.NAME) { it.copy(name = text) }

    override fun onToggleAccount(accountId: String) {
        val state = _state.value
        val option = state.accounts.firstOrNull { it.id == accountId } ?: return
        val selected = accountId in state.form.accountIds
        // One currency per piggy bank: accounts in another currency cannot be added.
        if (!selected && !isCompatible(option, state.selectedAccounts)) return
        updateForm(PiggyField.ACCOUNTS, PiggyField.TARGET_AMOUNT) { form ->
            form.copy(accountIds = if (selected) form.accountIds - accountId else form.accountIds + accountId)
        }
    }

    /**
     * The account the user created because there was none to link: it is offered and linked, the form stays. One that
     * cannot be linked is left out and the user is told.
     */
    fun onAccountCreated(accountId: String) {
        viewModelScope.launch {
            loadJob?.join()
            val account = try {
                repository.account(accountId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(PiggyBankEditorEvent.Failure(e))
                return@launch
            }
            // Only what buildOptions would offer.
            if (account.type != AccountType.ASSET || !account.active) {
                _events.send(PiggyBankEditorEvent.Message(R.string.editor_new_account_not_fitting))
                return@launch
            }
            val option = account.toOption(saved = null)
            _state.update { state ->
                if (state.accounts.any { it.id == accountId }) state else state.copy(accounts = state.accounts + option)
            }
            if (accountId !in _state.value.form.accountIds) onToggleAccount(accountId)
        }
    }

    override fun onHasTargetChange(enabled: Boolean) =
        updateForm(PiggyField.TARGET_AMOUNT) { it.copy(hasTarget = enabled) }

    override fun onTargetAmountChange(text: String) =
        updateForm(PiggyField.TARGET_AMOUNT) { it.copy(targetAmount = text) }

    override fun onStartDateChange(date: LocalDate?) =
        updateForm(PiggyField.START_DATE, PiggyField.TARGET_DATE) { it.copy(startDate = date) }

    override fun onTargetDateChange(date: LocalDate?) =
        updateForm(PiggyField.TARGET_DATE) { it.copy(targetDate = date) }

    override fun onNotesChange(text: String) = updateForm(PiggyField.NOTES) { it.copy(notes = text) }

    override fun onGroupChange(text: String) = updateForm(PiggyField.GROUP) { it.copy(group = text) }

    private fun PiggyBankEditorUiState.withErrors(): PiggyBankEditorUiState {
        val problems = validatePiggyBank(form, accounts, currency?.decimals ?: 2)
        return copy(errors = visiblePiggyErrors(problems, serverErrors, showAllErrors))
    }

    // ---- Save ----

    override fun onSave() {
        val current = _state.value
        if (!current.canSave || _confirmation.value != null) return
        val decimals = current.currency?.decimals ?: 2
        val problems = validatePiggyBank(current.form, current.accounts, decimals)
        if (problems.isNotEmpty()) {
            showAllErrors = true
            _state.update { it.withErrors() }
            viewModelScope.launch { _events.send(PiggyBankEditorEvent.Message(R.string.piggy_editor_fix_errors)) }
            return
        }
        val confirmation = saveConfirmation(current, decimals)
        if (confirmation != null) {
            _confirmation.value = confirmation
            return
        }
        save(moneyRemovalConfirmed = false)
    }

    /** "Uložit" in the confirmation dialog. */
    fun confirmSave() {
        if (_confirmation.value == null) return
        _confirmation.value = null
        save(moneyRemovalConfirmed = true)
    }

    fun dismissConfirmation() {
        _confirmation.value = null
    }

    /** What saving would take out of the piggy bank (edit only), or null when nothing is lost. */
    private fun saveConfirmation(state: PiggyBankEditorUiState, decimals: Int): SaveConfirmation? {
        if (state.isNew) return null
        val removed = state.removedWithMoney
        val removedAmount = removed.fold(BigDecimal.ZERO) { acc, option -> acc + (option.saved ?: BigDecimal.ZERO) }
        val keptSaved = state.savedTotal.subtract(removedAmount).max(BigDecimal.ZERO)
        val target = if (state.form.hasTarget) (checkTarget(state.form.targetAmount, decimals) as? TargetCheck.Valid)?.amount else null
        val excess = target?.let { keptSaved.subtract(it) }?.takeIf { it.signum() > 0 }
        if (removed.isEmpty() && excess == null) return null
        val currency = state.currency ?: return null
        return SaveConfirmation(
            removedAccounts = removed.map { it.name },
            removedAmount = removedAmount.takeIf { removed.isNotEmpty() },
            excessOverTarget = excess,
            currency = currency,
        )
    }

    private fun save(moneyRemovalConfirmed: Boolean) {
        val current = _state.value
        if (!current.canSave) return
        val decimals = current.currency?.decimals ?: 2
        val draft = current.form.toDraft(
            accounts = current.accounts,
            decimals = decimals,
            initial = if (current.isNew) null else current.initialForm,
            storedCurrency = current.storedCurrency,
            moneyRemovalConfirmed = moneyRemovalConfirmed,
        )
        serverErrors = emptyMap()
        _state.update { it.copy(saving = true).withErrors() }
        keepForm()
        viewModelScope.launch {
            try {
                val saved = if (piggyBankId == null) {
                    management.createPiggyBank(draft)
                } else {
                    management.updatePiggyBank(piggyBankId, draft)
                }
                _events.send(PiggyBankEditorEvent.Saved(saved.id))
                // "saving" stays true: the screen closes and must not accept a second tap meanwhile.
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                handleValidation(e)
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                keepForm()
                _events.send(PiggyBankEditorEvent.Failure(e))
            }
        }
    }

    private suspend fun handleValidation(e: FireflyException.Validation) {
        val mapped = LinkedHashMap<PiggyField, PiggyFieldError>()
        val unmapped = LinkedHashMap<String, List<String>>()
        e.fieldErrors.forEach { (key, messages) ->
            val field = piggyFieldForServerKey(key)
            val message = messages.firstOrNull { it.isNotBlank() }
            if (field != null && message != null) {
                mapped.putIfAbsent(field, PiggyFieldError.Server(message))
            } else {
                unmapped[key] = messages
            }
        }
        serverErrors = mapped
        showAllErrors = true
        _state.update { it.copy(saving = false).withErrors() }
        keepForm()
        when {
            unmapped.isNotEmpty() -> _events.send(
                PiggyBankEditorEvent.Failure(FireflyException.Validation(e.message.orEmpty(), unmapped)),
            )
            mapped.isNotEmpty() -> _events.send(PiggyBankEditorEvent.Message(R.string.piggy_editor_fix_errors))
            else -> _events.send(PiggyBankEditorEvent.Failure(e))
        }
    }

    // ---- Delete ----

    /** Deletes the piggy bank (after the screen's confirmation). The money on the accounts stays. */
    fun delete() {
        val id = piggyBankId ?: return
        val current = _state.value
        if (!current.isLoaded || current.busy) return
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            try {
                management.deletePiggyBank(id)
                _events.send(PiggyBankEditorEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.send(PiggyBankEditorEvent.Failure(e))
            }
        }
    }

    private companion object {
        /** SavedStateHandle key of the typed form. */
        const val FORM_KEY = "piggyBankEditorForm"
    }
}

/**
 * Consequences of saving that the user confirms first: linked accounts holding money are unlinked (their saved
 * share is dropped), and/or the target is below what stays saved (Firefly III removes the excess).
 */
data class SaveConfirmation(
    val removedAccounts: List<String>,
    val removedAmount: BigDecimal?,
    val excessOverTarget: BigDecimal?,
    val currency: cz.vymak.lampyris.domain.model.Currency,
)
