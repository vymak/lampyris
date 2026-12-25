package cz.vymak.lampyris.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Everything the editor UI can do; implemented by [AccountEditorViewModel] (and a no-op object in previews). */
interface AccountEditorActions {
    fun onRetryLoad()
    fun onSave()
    fun onTypeChange(type: AccountType)
    fun onNameChange(text: String)
    fun onRoleChange(role: AccountRole)
    fun onMonthlyPaymentDateChange(date: LocalDate)
    fun onCurrencyChange(code: String)
    fun onRetryCurrencies()
    fun onOpeningBalanceChange(text: String)
    fun onOpeningBalanceDateChange(date: LocalDate)
    fun onVirtualBalanceChange(text: String)
    fun onAccountNumberChange(text: String)
    fun onIbanChange(text: String)
    fun onBicChange(text: String)
    fun onLiabilityTypeChange(type: LiabilityType)
    fun onLiabilityDirectionChange(direction: LiabilityDirection)
    fun onInterestChange(text: String)
    fun onInterestPeriodChange(period: InterestPeriod)
    fun onIncludeInNetWorthChange(value: Boolean)
    fun onActiveChange(value: Boolean)
    fun onNotesChange(text: String)
    fun onGroupChange(text: String)
    /** The user left a text field: its "required"/"incomplete" errors become visible. */
    fun onFieldBlur(field: AccountFormField)
    fun onDeleteRequest()
    fun onDeleteDismiss()
    fun onDeleteConfirm()
}

/**
 * Create ([accountId] null) or edit an account through [ManagementRepository]. A new account starts with the family
 * from [initialType] (AccountType name, default ASSET); the family of an existing account cannot change. Delete is
 * offered only when editing and runs only after [onDeleteConfirm].
 */
class AccountEditorViewModel(
    private val management: ManagementRepository,
    private val repository: FireflyRepository,
    private val accountId: String?,
    initialType: String?,
    allowedTypes: List<AccountType> = EDITABLE_ACCOUNT_TYPES,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel(), AccountEditorActions {

    private val mode = if (accountId == null) AccountEditorMode.NEW else AccountEditorMode.EDIT

    /** The form as loaded (or the empty new form); the form is dirty when it differs. */
    private var baseline: AccountForm = newAccountForm(parseAccountType(initialType), today())

    /** The stored account (edit mode). */
    private var original: AccountDraft? = null

    /**
     * A save failed on the way, so the server may have stored all of it, a part or nothing: a value put back to what it was
     * when the account was loaded is a change too.
     */
    private var storedUnknown = false

    private val _state = MutableStateFlow(
        derive(
            AccountEditorUiState(
                mode = mode,
                load = if (mode == AccountEditorMode.NEW) LoadState.Success(Unit) else LoadState.Loading,
                form = baseline,
                allowedTypes = allowedTypes,
            ),
        ),
    )
    val state: StateFlow<AccountEditorUiState> = _state.asStateFlow()

    private val _events = Channel<AccountEditorEvent>(Channel.BUFFERED)
    val events: Flow<AccountEditorEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var currenciesJob: Job? = null
    private var impactJob: Job? = null

    init {
        loadPrimaryCurrency()
        loadCurrencies()
        if (mode == AccountEditorMode.EDIT) loadAccount()
    }

    // ---- Loading ----

    private fun loadAccount() {
        val id = accountId ?: return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val draft = management.accountDraft(id)
                val form = draft.toForm(today())
                original = draft
                baseline = form
                setState {
                    it.copy(
                        load = LoadState.Success(Unit),
                        form = form,
                        storedName = draft.name,
                        storedCurrencyCode = draft.currencyCode,
                        storedHasOpeningBalance = draft.openingBalance?.signum()?.let { sign -> sign != 0 } == true,
                        touched = emptySet(),
                        serverErrors = emptyMap(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(load = LoadState.Error(e)) }
            }
        }
    }

    private fun loadPrimaryCurrency() {
        viewModelScope.launch {
            try {
                val primary = repository.primaryCurrency()
                setState { it.copy(primaryCurrency = primary) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Only a display default; the currency menu still works.
            }
        }
    }

    private fun loadCurrencies() {
        currenciesJob?.cancel()
        setState { it.copy(currencies = LoadState.Loading) }
        currenciesJob = viewModelScope.launch {
            try {
                val currencies = management.currencies()
                setState { it.copy(currencies = LoadState.Success(currencies)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(currencies = LoadState.Error(e)) }
            }
        }
    }

    override fun onRetryLoad() {
        setState { it.copy(load = LoadState.Loading) }
        loadAccount()
        if (_state.value.currencies is LoadState.Error) loadCurrencies()
        if (_state.value.primaryCurrency == null) loadPrimaryCurrency()
    }

    override fun onRetryCurrencies() {
        loadCurrencies()
        if (_state.value.primaryCurrency == null) loadPrimaryCurrency()
    }

    // ---- State ----

    private fun setState(transform: (AccountEditorUiState) -> AccountEditorUiState) {
        _state.update { derive(transform(it)) }
    }

    /** Recomputes the derived fields: dirty, visible errors and whether Save is enabled. */
    private fun derive(state: AccountEditorUiState): AccountEditorUiState {
        val local = state.form.validate(state.fractionDigits)
        val dirty = state.isLoaded && (storedUnknown || state.form.differsFrom(baseline, mode))
        return state.copy(
            dirty = dirty,
            errors = visibleAccountErrors(state.form, local, state.touched, state.serverErrors),
            // An unchanged existing account is not sent again (every PUT has server-side side effects).
            canSave = state.isLoaded && !state.busy && (mode == AccountEditorMode.NEW || dirty),
        )
    }

    /** Changes the form unless it is busy; the server errors of [fields] are dropped. */
    private fun updateForm(vararg fields: AccountFormField, transform: (AccountForm) -> AccountForm) {
        setState { state ->
            if (!state.isLoaded || state.busy) {
                state
            } else {
                state.copy(form = transform(state.form), serverErrors = state.serverErrors - fields.toSet())
            }
        }
    }

    // ---- Fields ----

    override fun onTypeChange(type: AccountType) {
        if (mode != AccountEditorMode.NEW || type !in _state.value.allowedTypes) return
        setState { state ->
            if (state.busy) state else state.copy(form = state.form.copy(type = type), serverErrors = emptyMap())
        }
    }

    override fun onNameChange(text: String) {
        updateForm(AccountFormField.NAME) { it.copy(name = text.take(MAX_NAME_LENGTH + 1)) }
    }

    override fun onRoleChange(role: AccountRole) {
        updateForm(AccountFormField.ROLE, AccountFormField.MONTHLY_PAYMENT_DATE) { form ->
            form.copy(
                role = role,
                // A credit card needs a payment date; start with today so the field is never empty by surprise.
                monthlyPaymentDate = if (role == AccountRole.CREDIT_CARD) form.monthlyPaymentDate ?: today() else form.monthlyPaymentDate,
            )
        }
    }

    override fun onMonthlyPaymentDateChange(date: LocalDate) {
        updateForm(AccountFormField.MONTHLY_PAYMENT_DATE) { it.copy(monthlyPaymentDate = date) }
    }

    override fun onCurrencyChange(code: String) {
        updateForm(AccountFormField.CURRENCY, AccountFormField.OPENING_BALANCE, AccountFormField.VIRTUAL_BALANCE) {
            it.copy(currencyCode = code)
        }
    }

    override fun onOpeningBalanceChange(text: String) {
        updateForm(AccountFormField.OPENING_BALANCE, AccountFormField.OPENING_BALANCE_DATE) {
            it.copy(openingBalance = text.take(MAX_AMOUNT_LENGTH))
        }
    }

    override fun onOpeningBalanceDateChange(date: LocalDate) {
        updateForm(AccountFormField.OPENING_BALANCE_DATE, AccountFormField.OPENING_BALANCE) {
            it.copy(openingBalanceDate = date)
        }
    }

    override fun onVirtualBalanceChange(text: String) {
        updateForm(AccountFormField.VIRTUAL_BALANCE) { it.copy(virtualBalance = text.take(MAX_AMOUNT_LENGTH)) }
    }

    override fun onAccountNumberChange(text: String) {
        updateForm(AccountFormField.ACCOUNT_NUMBER) {
            it.copy(accountNumber = text.take(MAX_ACCOUNT_NUMBER_LENGTH + 1))
        }
    }

    override fun onIbanChange(text: String) {
        updateForm(AccountFormField.IBAN) { it.copy(iban = text.uppercase().take(MAX_IBAN_INPUT_LENGTH)) }
    }

    override fun onBicChange(text: String) {
        updateForm(AccountFormField.BIC) { it.copy(bic = text.uppercase().take(MAX_BIC_INPUT_LENGTH)) }
    }

    override fun onLiabilityTypeChange(type: LiabilityType) {
        updateForm(AccountFormField.LIABILITY_TYPE) { it.copy(liabilityType = type) }
    }

    override fun onLiabilityDirectionChange(direction: LiabilityDirection) {
        updateForm(AccountFormField.LIABILITY_DIRECTION, AccountFormField.OPENING_BALANCE) {
            it.copy(liabilityDirection = direction)
        }
    }

    override fun onInterestChange(text: String) {
        updateForm(AccountFormField.INTEREST) { it.copy(interest = text.take(MAX_AMOUNT_LENGTH)) }
    }

    override fun onInterestPeriodChange(period: InterestPeriod) {
        updateForm(AccountFormField.INTEREST_PERIOD) { it.copy(interestPeriod = period) }
    }

    override fun onIncludeInNetWorthChange(value: Boolean) {
        updateForm(AccountFormField.INCLUDE_NET_WORTH) { it.copy(includeInNetWorth = value) }
    }

    override fun onActiveChange(value: Boolean) {
        updateForm(AccountFormField.ACTIVE) { it.copy(active = value) }
    }

    override fun onNotesChange(text: String) {
        updateForm(AccountFormField.NOTES) { it.copy(notes = text.take(MAX_NOTES_LENGTH + 1)) }
    }

    override fun onGroupChange(text: String) {
        updateForm(AccountFormField.GROUP) { it.copy(groupTitle = text.take(MAX_GROUP_LENGTH + 1)) }
    }

    override fun onFieldBlur(field: AccountFormField) {
        setState { state -> if (field in state.touched) state else state.copy(touched = state.touched + field) }
    }

    // ---- Save ----

    override fun onSave() {
        val state = _state.value
        if (!state.isLoaded || state.busy) return
        val local = state.form.validate(state.fractionDigits)
        if (local.isNotEmpty()) {
            setState { it.copy(touched = it.touched + local.keys) }
            _events.trySend(AccountEditorEvent.Message(R.string.accounts_editor_fix_errors))
            return
        }
        if (mode == AccountEditorMode.EDIT && !state.dirty) return
        val form = state.form
        val draft = form.toDraft(original, state.fractionDigits, storedUnknown)
        setState { it.copy(saving = true, serverErrors = emptyMap()) }
        viewModelScope.launch {
            try {
                val saved = if (accountId != null) {
                    management.updateAccount(accountId, draft)
                } else {
                    management.createAccount(draft)
                }
                // Stay in the saving state: the screen closes now and must not allow a second save.
                baseline = form
                storedUnknown = false
                setState { it }
                _events.send(AccountEditorEvent.Saved(saved.id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val mapped = mapAccountServerErrors(e.fieldErrors, form)
                setState { it.copy(saving = false, serverErrors = mapped.fields) }
                when {
                    mapped.unmapped.isNotEmpty() -> _events.send(
                        AccountEditorEvent.Failure(FireflyException.Validation(e.message.orEmpty(), mapped.unmapped)),
                    )
                    mapped.fields.isNotEmpty() -> _events.send(AccountEditorEvent.Message(R.string.accounts_editor_fix_errors))
                    else -> _events.send(AccountEditorEvent.Failure(e))
                }
            } catch (e: Exception) {
                storedUnknown = mode == AccountEditorMode.EDIT
                setState { it.copy(saving = false) }
                _events.send(AccountEditorEvent.Failure(e))
            }
        }
    }

    // ---- Delete ----

    override fun onDeleteRequest() {
        val state = _state.value
        if (accountId == null || !state.isLoaded || state.busy) return
        setState { it.copy(showDeleteDialog = true) }
        if (state.deleteImpact == null && impactJob?.isActive != true) loadDeleteImpact(accountId)
    }

    override fun onDeleteDismiss() {
        setState { it.copy(showDeleteDialog = false) }
    }

    /** Deletes the account. Only called from the confirmation dialog. */
    override fun onDeleteConfirm() {
        val id = accountId ?: return
        val state = _state.value
        if (!state.isLoaded || state.busy) return
        setState { it.copy(showDeleteDialog = false, deleting = true) }
        viewModelScope.launch {
            try {
                management.deleteAccount(id)
                // Stay in the deleting state: the screen closes now.
                _events.send(AccountEditorEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { it.copy(deleting = false) }
                _events.send(AccountEditorEvent.Failure(e))
            }
        }
    }

    /** How many transactions and which piggy banks the delete takes with it (best effort, for the dialog text). */
    private fun loadDeleteImpact(id: String) {
        impactJob = viewModelScope.launch {
            val count = async {
                try {
                    repository.accountTransactions(accountId = id, page = 1).total
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            val piggyBanks = async {
                try {
                    repository.piggyBanks()
                        .filter { piggy -> piggy.accounts.any { it.accountId == id } }
                        .map { it.name }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            val impact = AccountDeleteImpact(transactionCount = count.await(), piggyBanks = piggyBanks.await())
            setState { it.copy(deleteImpact = impact) }
        }
    }
}
