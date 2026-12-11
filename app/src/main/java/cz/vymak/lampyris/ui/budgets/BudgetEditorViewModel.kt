package cz.vymak.lampyris.ui.budgets

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.formatAmountPlain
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
import kotlin.coroutines.cancellation.CancellationException

/** Longest budget name the server accepts on update (create allows 255, update only 100). */
internal const val MAX_BUDGET_NAME = 100

/** Longest budget note the server accepts. */
internal const val MAX_BUDGET_NOTES = 32768

/** What the user edits; amounts as typed. */
@Immutable
data class BudgetForm(
    val name: String = "",
    val active: Boolean = true,
    val notes: String = "",
    val autoType: AutoBudgetType = AutoBudgetType.NONE,
    val autoAmount: String = "",
    val autoPeriod: BudgetPeriod = BudgetPeriod.MONTHLY,
    /** Null = the primary currency. */
    val autoCurrencyCode: String? = null,
)

/** Fields that can show an error. */
enum class BudgetField { NAME, NOTES, AUTO_AMOUNT, AUTO_PERIOD, AUTO_CURRENCY }

/** Hint about how the server treats the auto-budget change being made (see docs/API_MANAGEMENT_NOTES.md). */
enum class AutoBudgetHint {
    /** A new budget with an auto-budget: the server creates the current period's limit right away. */
    NEW,

    /** An existing budget gets an auto-budget: limits only start with the next period. */
    ENABLE,

    /** An existing auto-budget changes: existing limits (also the current period's) keep their amount. */
    CHANGE,

    /** The auto-budget is switched off: existing limits stay. */
    DISABLE,
}

/**
 * State of [BudgetEditorScreen].
 *
 * @param original the loaded (or empty) form; [dirty] compares against it.
 * @param serverErrors messages of a rejected save, by field; cleared when the field changes.
 */
data class BudgetEditorUiState(
    val isNew: Boolean,
    val load: LoadState<Unit> = LoadState.Loading,
    val form: BudgetForm = BudgetForm(),
    val original: BudgetForm = BudgetForm(),
    val currencies: List<Currency> = emptyList(),
    val primary: Currency? = null,
    val saving: Boolean = false,
    val deleting: Boolean = false,
    /** A save was attempted: missing values are shown as errors from now on. */
    val attempted: Boolean = false,
    val serverErrors: Map<BudgetField, String> = emptyMap(),
) {
    val isLoaded: Boolean get() = load is LoadState.Success
    val busy: Boolean get() = saving || deleting
    val dirty: Boolean get() = isLoaded && form != original

    /** Currency of the auto-budget amount: the chosen one, else the primary currency. */
    val autoCurrency: Currency?
        get() = form.autoCurrencyCode?.let { code -> currencies.firstOrNull { it.code == code } } ?: primary

    /** Currencies for the picker: the loaded ones, plus the selected and the primary one when missing. */
    val currencyOptions: List<Currency>
        get() {
            val options = LinkedHashMap<String, Currency>()
            primary?.let { options[it.code] = it }
            currencies.forEach { options.putIfAbsent(it.code, it) }
            val selected = form.autoCurrencyCode
            if (selected != null && selected !in options) {
                options[selected] = Currency(id = "", code = selected, symbol = selected)
            }
            return options.values.toList()
        }

    val autoHint: AutoBudgetHint?
        get() = when {
            isNew -> if (form.autoType != AutoBudgetType.NONE) AutoBudgetHint.NEW else null
            original.autoType == AutoBudgetType.NONE ->
                if (form.autoType != AutoBudgetType.NONE) AutoBudgetHint.ENABLE else null
            form.autoType == AutoBudgetType.NONE -> AutoBudgetHint.DISABLE
            form.autoType != original.autoType ||
                form.autoPeriod != original.autoPeriod ||
                form.autoCurrencyCode != original.autoCurrencyCode ||
                !sameAmount(form.autoAmount, original.autoAmount, autoCurrency?.decimals ?: 2) -> AutoBudgetHint.CHANGE
            else -> null
        }
}

/** Whether two typed amounts mean the same value ("100" and "100,00"); unparsable texts compare as typed. */
internal fun sameAmount(a: String, b: String, decimals: Int): Boolean {
    val x = parseAmountInput(a, decimals)
    val y = parseAmountInput(b, decimals)
    return if (x is AmountInput.Valid && y is AmountInput.Valid) x.amount.compareTo(y.amount) == 0 else a.trim() == b.trim()
}

/** A message under a field: a local check (string resource) or the server's own text. */
sealed interface BudgetFieldError {
    data class Local(@StringRes val res: Int) : BudgetFieldError
    data class Amount(val input: AmountInput) : BudgetFieldError
    data class Server(val message: String) : BudgetFieldError
}

/** One-shot events for the editor screen. */
sealed interface BudgetEditorEvent {
    data class Saved(val budgetId: String) : BudgetEditorEvent
    data object Deleted : BudgetEditorEvent
    data class Failure(val error: Throwable) : BudgetEditorEvent
    data class Message(@StringRes val res: Int) : BudgetEditorEvent
}

/** Local checks of [form]; missing values count only when [attempted]. */
internal fun validateBudgetForm(form: BudgetForm, decimals: Int, attempted: Boolean): Map<BudgetField, BudgetFieldError> {
    val errors = LinkedHashMap<BudgetField, BudgetFieldError>()
    val name = form.name.trim()
    when {
        name.isEmpty() -> if (attempted) errors[BudgetField.NAME] = BudgetFieldError.Local(R.string.budgets_editor_name_required)
        name.length > MAX_BUDGET_NAME -> errors[BudgetField.NAME] = BudgetFieldError.Local(R.string.budgets_editor_name_too_long)
    }
    if (form.autoType != AutoBudgetType.NONE) {
        when (val input = parseAmountInput(form.autoAmount, decimals)) {
            is AmountInput.Valid -> Unit
            AmountInput.Blank -> if (attempted) errors[BudgetField.AUTO_AMOUNT] = BudgetFieldError.Amount(input)
            else -> errors[BudgetField.AUTO_AMOUNT] = BudgetFieldError.Amount(input)
        }
    }
    return errors
}

/** Notes as the server stores budget notes: one line (it strips line breaks, which would join words). */
internal fun singleLineNotes(notes: String): String =
    notes.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

/**
 * The draft to send. Blank notes are sent as null when creating (the server rejects an empty note) and as "" when
 * an existing note was cleared, so the server removes it.
 */
internal fun BudgetForm.toDraft(isNew: Boolean, original: BudgetForm, decimals: Int): BudgetDraft {
    val notesLine = singleLineNotes(notes)
    val notesValue = when {
        notesLine.isNotEmpty() -> notesLine
        isNew || original.notes.isBlank() -> null
        else -> ""
    }
    val auto = autoType != AutoBudgetType.NONE
    return BudgetDraft(
        name = name.trim(),
        active = active,
        notes = notesValue,
        autoBudgetType = autoType,
        autoBudgetAmount = if (auto) (parseAmountInput(autoAmount, decimals) as? AmountInput.Valid)?.amount else null,
        autoBudgetPeriod = autoPeriod,
        autoBudgetCurrencyCode = if (auto) autoCurrencyCode else null,
    )
}

internal fun BudgetDraft.toForm(decimals: Int): BudgetForm = BudgetForm(
    name = name,
    active = active,
    notes = notes.orEmpty(),
    autoType = autoBudgetType,
    autoAmount = autoBudgetAmount?.let { formatAmountPlain(it, decimals) }.orEmpty(),
    autoPeriod = autoBudgetPeriod,
    autoCurrencyCode = autoBudgetCurrencyCode?.takeIf { it.isNotBlank() },
)

/** Maps server field keys of a rejected save to editor fields; keys it does not know stay in the second map. */
internal fun mapBudgetServerErrors(
    fieldErrors: Map<String, List<String>>,
): Pair<Map<BudgetField, String>, Map<String, List<String>>> {
    val mapped = LinkedHashMap<BudgetField, String>()
    val unmapped = LinkedHashMap<String, List<String>>()
    for ((key, messages) in fieldErrors) {
        val message = messages.firstOrNull { it.isNotBlank() }?.trim() ?: continue
        val field = when (key) {
            "name" -> BudgetField.NAME
            "notes" -> BudgetField.NOTES
            "auto_budget_amount", "auto_budget_type" -> BudgetField.AUTO_AMOUNT
            "auto_budget_period" -> BudgetField.AUTO_PERIOD
            "auto_budget_currency_code", "auto_budget_currency_id" -> BudgetField.AUTO_CURRENCY
            else -> null
        }
        if (field != null) mapped.putIfAbsent(field, message) else unmapped[key] = messages
    }
    return mapped to unmapped
}

/**
 * Loads (for [budgetId]), validates, saves and deletes a budget. Saving and deleting go through
 * [ManagementRepository], which emits on its changes flow, so the lists reload on their own.
 */
class BudgetEditorViewModel(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val budgetId: String?,
) : ViewModel() {

    private val _state = MutableStateFlow(BudgetEditorUiState(isNew = budgetId == null))
    val state: StateFlow<BudgetEditorUiState> = _state.asStateFlow()

    private val _events = Channel<BudgetEditorEvent>(Channel.BUFFERED)
    val events: Flow<BudgetEditorEvent> = _events.receiveAsFlow()

    init {
        load()
    }

    fun retry() = load()

    private fun load() {
        _state.update { it.copy(load = LoadState.Loading) }
        viewModelScope.launch {
            try {
                val (draft, primary, currencies) = coroutineScope {
                    val draft = async { budgetId?.let { management.budgetDraft(it) } }
                    val primary = async { optional { repository.primaryCurrency() } }
                    val currencies = async { optional { management.currencies() }.orEmpty() }
                    Triple(draft.await(), primary.await(), currencies.await())
                }
                val code = draft?.autoBudgetCurrencyCode
                val decimals = (currencies.firstOrNull { it.code == code } ?: primary)?.decimals ?: 2
                val form = draft?.toForm(decimals) ?: BudgetForm()
                _state.update {
                    it.copy(
                        load = LoadState.Success(Unit),
                        form = form,
                        original = form,
                        primary = primary,
                        currencies = currencies,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(load = LoadState.Error(e)) }
            }
        }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun edit(field: BudgetField?, change: (BudgetForm) -> BudgetForm) {
        _state.update { s ->
            if (s.busy || !s.isLoaded) return@update s
            s.copy(form = change(s.form), serverErrors = if (field == null) s.serverErrors else s.serverErrors - field)
        }
    }

    fun onNameChange(value: String) = edit(BudgetField.NAME) { it.copy(name = value.replace('\n', ' ')) }

    fun onActiveChange(value: Boolean) = edit(null) { it.copy(active = value) }

    fun onNotesChange(value: String) = edit(BudgetField.NOTES) { it.copy(notes = value.take(MAX_BUDGET_NOTES)) }

    fun onAutoTypeChange(value: AutoBudgetType) = edit(BudgetField.AUTO_AMOUNT) { it.copy(autoType = value) }

    fun onAutoAmountChange(value: String) {
        if (value.length > 20 || !value.all { it.isDigit() || it in ",. " }) return
        edit(BudgetField.AUTO_AMOUNT) { it.copy(autoAmount = value) }
    }

    fun onAutoPeriodChange(value: BudgetPeriod) = edit(BudgetField.AUTO_PERIOD) { it.copy(autoPeriod = value) }

    fun onAutoCurrencyChange(code: String) = edit(BudgetField.AUTO_CURRENCY) { form ->
        val primary = _state.value.primary
        form.copy(autoCurrencyCode = code.takeUnless { primary != null && it == primary.code && form.autoCurrencyCode == null })
    }

    fun save() {
        val s = _state.value
        if (!s.isLoaded || s.busy) return
        val decimals = s.autoCurrency?.decimals ?: 2
        val errors = validateBudgetForm(s.form, decimals, attempted = true)
        if (errors.isNotEmpty()) {
            _state.update { it.copy(attempted = true) }
            _events.trySend(BudgetEditorEvent.Message(R.string.budgets_editor_fix_errors))
            return
        }
        val draft = s.form.toDraft(isNew = s.isNew, original = s.original, decimals = decimals)
        _state.update { it.copy(attempted = true, saving = true, serverErrors = emptyMap()) }
        viewModelScope.launch {
            try {
                val saved = if (budgetId == null) management.createBudget(draft) else management.updateBudget(budgetId, draft)
                // Stay in the saving state: the screen closes now and must not allow a second save.
                _state.update { it.copy(original = it.form) }
                _events.send(BudgetEditorEvent.Saved(saved.id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: FireflyException.Validation) {
                val (mapped, unmapped) = mapBudgetServerErrors(e.fieldErrors)
                _state.update { it.copy(saving = false, serverErrors = mapped) }
                when {
                    unmapped.isNotEmpty() ->
                        _events.send(BudgetEditorEvent.Failure(FireflyException.Validation(e.message.orEmpty(), unmapped)))
                    mapped.isNotEmpty() -> _events.send(BudgetEditorEvent.Message(R.string.budgets_editor_fix_errors))
                    else -> _events.send(BudgetEditorEvent.Failure(e))
                }
            } catch (e: Exception) {
                _state.update { it.copy(saving = false) }
                _events.send(BudgetEditorEvent.Failure(e))
            }
        }
    }

    /** Deletes the budget (after the screen's destructive confirmation). */
    fun delete() {
        val id = budgetId ?: return
        val s = _state.value
        if (s.busy) return
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            try {
                management.deleteBudget(id)
                _state.update { it.copy(original = it.form) }
                _events.send(BudgetEditorEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false) }
                _events.send(BudgetEditorEvent.Failure(e))
            }
        }
    }
}
