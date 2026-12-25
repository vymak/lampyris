package cz.vymak.lampyris.ui.piggybanks

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.format.evaluateAmount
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
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

/** Direction of a manual piggy bank change. */
enum class PiggyAmountMode { ADD, WITHDRAW }

/** A piggy bank prepared for display. */
@Immutable
data class PiggyBankUi(
    val piggyBank: PiggyBank,
    /** Saved / target in 0..1; null without a target. */
    val fraction: Float?,
    /** Whole percent for the ring label (floored, 100 only when reached); null without a target. */
    val percent: Int?,
    /** The target is set and fully saved. */
    val reached: Boolean,
    /** What is still missing to the target (never negative); null without a target. */
    val leftToSave: BigDecimal?,
    /** Amount to save per month to reach the target on its target date; null when not applicable. */
    val monthlyNeeded: BigDecimal?,
    /** The target date has passed and the target is not reached. */
    val targetDatePassed: Boolean,
) {
    val id: String get() = piggyBank.id

    /** Money can be added: there is a linked account and the target (if any) is not reached yet. */
    val canAdd: Boolean get() = piggyBank.accounts.isNotEmpty() && !reached

    /** Money can be withdrawn: some linked account holds a saved amount. */
    val canWithdraw: Boolean get() = piggyBank.accounts.any { it.currentAmount.signum() > 0 }
}

/** Piggy banks of one object group; [title] null = not in a group. */
@Immutable
data class PiggyBankSection(val title: String?, val items: List<PiggyBankUi>)

/** Totals for the summary card, in one [currency] (the primary currency when any piggy bank uses it). */
@Immutable
data class PiggyBanksSummary(
    val currency: Currency,
    /** Saved in all piggy banks of [currency], with or without a target. */
    val saved: BigDecimal,
    /** Saved towards the targets (each piggy bank counted up to its target); null when no piggy bank has a target. */
    val savedTowardsTargets: BigDecimal?,
    /** Sum of the targets; null when no piggy bank has a target. */
    val targetTotal: BigDecimal?,
    /** [savedTowardsTargets] / [targetTotal] in 0..1; null without targets. */
    val fraction: Float?,
    val count: Int,
    /** Piggy banks of [currency] with a target (the ones [fraction] counts). */
    val withTargetCount: Int,
    val reachedCount: Int,
    /** Some piggy banks use another currency and are not part of the totals. */
    val hasOtherCurrencies: Boolean,
)

@Immutable
data class PiggyBanksData(
    val today: LocalDate,
    val primaryCurrency: Currency?,
    /** Raw list as returned by the repository (server order). */
    val piggyBanks: List<PiggyBank>,
    val sections: List<PiggyBankSection>,
    val summary: PiggyBanksSummary?,
)

/** What an open add/withdraw sheet started from on one account. */
@Immutable
data class PiggyStart(
    /** The saved amount at the first attempt. */
    val amount: BigDecimal,
    /** Changes sent since whose answer was lost: any of them may be stored. */
    val lost: List<BigDecimal> = emptyList(),
)

/** The add/withdraw sheet. [session] distinguishes reopened sheets so late results do not leak into a new one. */
@Immutable
data class AmountSheetState(
    val piggyBankId: String,
    val mode: PiggyAmountMode,
    val session: Int,
    val saving: Boolean = false,
    val error: Throwable? = null,
    /** The change was saved; the sheet animates away and then calls dismiss. */
    val completed: Boolean = false,
    /** Per account, what the first submit of this sheet started from; a retry after a lost answer sends the same. */
    val starts: Map<String, PiggyStart> = emptyMap(),
)

@Immutable
data class PiggyBanksUiState(
    val content: LoadState<PiggyBanksData> = LoadState.Loading,
    val isRefreshing: Boolean = false,
    val amountSheet: AmountSheetState? = null,
)

/** One-off messages for the snackbar. */
sealed interface PiggyBanksEvent {
    data class AmountChanged(
        val piggyBankName: String,
        val amount: BigDecimal,
        val currency: Currency,
        val mode: PiggyAmountMode,
    ) : PiggyBanksEvent

    /** A background reload or a change whose sheet was already closed failed. */
    data class Failed(val error: Throwable) : PiggyBanksEvent
}

class PiggyBanksViewModel(
    private val repository: FireflyRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _uiState = MutableStateFlow(PiggyBanksUiState())
    val uiState: StateFlow<PiggyBanksUiState> = _uiState.asStateFlow()

    private val _events = Channel<PiggyBanksEvent>(Channel.BUFFERED)
    val events: Flow<PiggyBanksEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var amountJob: Job? = null
    private var sheetSession = 0

    /** Reloads on repository changes while the screen is visible, else once when it is shown again. */
    internal val changeGate: ChangeGate

    init {
        changeGate = ChangeGate(viewModelScope, repository.changes, today) { load(LoadMode.SILENT) }
        load(LoadMode.INITIAL)
    }

    /** Pull-to-refresh. */
    fun refresh() = load(LoadMode.PULL)

    /** "Zkusit znovu" on the error state. */
    fun retry() = load(LoadMode.INITIAL)

    fun openAmountSheet(piggyBankId: String, mode: PiggyAmountMode) {
        // One change at a time: each one is a read-modify-write of the absolute amount, so two running changes
        // would overwrite each other.
        if (amountJob?.isActive == true) return
        sheetSession++
        _uiState.update { it.copy(amountSheet = AmountSheetState(piggyBankId, mode, sheetSession)) }
    }

    fun dismissAmountSheet() {
        // While the request runs the sheet stays (it also blocks swiping): leaving would hide whether it was stored.
        _uiState.update { if (it.amountSheet?.saving == true) it else it.copy(amountSheet = null) }
    }

    /** The user edited the input: hide the previous server error. */
    fun clearAmountError() {
        _uiState.update { state ->
            val sheet = state.amountSheet
            if (sheet?.error == null) state else state.copy(amountSheet = sheet.copy(error = null))
        }
    }

    /** Adds or withdraws [amount] (positive) on [accountId] for the piggy bank of the open sheet. */
    fun submitAmount(accountId: String, amount: BigDecimal) {
        val state = _uiState.value
        val sheet = state.amountSheet ?: return
        if (sheet.saving || sheet.completed || amount.signum() <= 0 || amountJob?.isActive == true) return
        val start = sheet.starts[accountId] ?: state.savedAmount(sheet.piggyBankId, accountId)?.let { PiggyStart(it) }
        _uiState.update { it.copy(amountSheet = sheet.copy(saving = true, error = null)) }
        amountJob = viewModelScope.launch {
            val delta = if (sheet.mode == PiggyAmountMode.ADD) amount else amount.negate()
            var lost = start?.lost.orEmpty()
            try {
                val updated = repository.changePiggyBankAmount(
                    sheet.piggyBankId, accountId, delta, expectedCurrent = start?.amount, lost = lost, onLost = { lost = lost + delta },
                )
                _uiState.update { state ->
                    val content = state.content
                    val patched = if (content is LoadState.Success) {
                        LoadState.Success(content.data.withUpdated(updated, today()))
                    } else {
                        content
                    }
                    val current = state.amountSheet
                    state.copy(
                        content = patched,
                        amountSheet = if (current?.session == sheet.session) {
                            current.copy(saving = false, completed = true)
                        } else {
                            current
                        },
                    )
                }
                _events.send(PiggyBanksEvent.AmountChanged(updated.name, amount, updated.currency, sheet.mode))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A rejected change wrote nothing: the amounts on the screen are loaded again.
                val rejected = e is FireflyException.Validation
                val stillOpen = _uiState.value.amountSheet?.session == sheet.session
                if (stillOpen) {
                    _uiState.update { state ->
                        state.copy(
                            amountSheet = state.amountSheet?.copy(
                                saving = false,
                                error = e,
                                starts = sheet.starts.afterError(accountId, start?.copy(lost = lost), rejected),
                            ),
                        )
                    }
                } else {
                    _events.send(PiggyBanksEvent.Failed(e))
                }
                if (rejected) load(LoadMode.SILENT)
            }
        }
    }

    /** Saved amount of [accountId] in the loaded piggy bank, or null when it is not loaded. */
    private fun PiggyBanksUiState.savedAmount(piggyBankId: String, accountId: String): BigDecimal? =
        (content as? LoadState.Success)?.data?.piggyBanks
            ?.firstOrNull { it.id == piggyBankId }
            ?.accounts?.firstOrNull { it.accountId == accountId }
            ?.currentAmount

    private fun load(mode: LoadMode) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                when (mode) {
                    LoadMode.INITIAL -> it.copy(content = LoadState.Loading, isRefreshing = false)
                    LoadMode.PULL -> it.copy(isRefreshing = true)
                    LoadMode.SILENT -> it
                }
            }
            try {
                val data = coroutineScope {
                    val primary = async { primaryCurrencyOrNull() }
                    val piggyBanks = repository.piggyBanks()
                    buildPiggyBanksData(piggyBanks, primary.await(), today())
                }
                _uiState.update { it.copy(content = LoadState.Success(data), isRefreshing = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changeGate.onFailed()
                val hasContent = _uiState.value.content is LoadState.Success
                _uiState.update {
                    if (hasContent) it.copy(isRefreshing = false) else it.copy(content = LoadState.Error(e), isRefreshing = false)
                }
                if (hasContent) _events.send(PiggyBanksEvent.Failed(e))
            }
        }
    }

    /** The primary currency only decides which currency the summary shows, so a failure is not fatal. */
    private suspend fun primaryCurrencyOrNull(): Currency? = try {
        repository.primaryCurrency()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private enum class LoadMode { INITIAL, PULL, SILENT }
}

// ---------------------------------------------------------------------------------------------------------------
// Pure helpers (no Android), kept here so they can be unit-tested.

/**
 * What a sheet starts from (by account) after an attempt on [accountId] from [start] has failed. The starting point stays
 * only while an answer is missing, so that a retry can tell its own change; after a refused attempt ([rejected]) or one that
 * was not even sent, the next one starts from the amount shown then.
 */
internal fun Map<String, PiggyStart>.afterError(accountId: String, start: PiggyStart?, rejected: Boolean): Map<String, PiggyStart> =
    if (!rejected && start != null && start.lost.isNotEmpty()) this + (accountId to start) else this - accountId

/** Groups and summarises [piggyBanks] for display. Groups keep the server order; ungrouped ones come last. */
internal fun buildPiggyBanksData(piggyBanks: List<PiggyBank>, primary: Currency?, today: LocalDate): PiggyBanksData {
    val items = piggyBanks.map { it.toUi(today) }
    val grouped = LinkedHashMap<String?, MutableList<PiggyBankUi>>()
    for (item in items) {
        val title = item.piggyBank.groupTitle?.trim()?.takeIf { it.isNotEmpty() }
        grouped.getOrPut(title) { mutableListOf() }.add(item)
    }
    val sections = grouped.entries
        .sortedBy { it.key == null } // stable: groups first in server order, then the ungrouped ones
        .map { PiggyBankSection(it.key, it.value) }
    return PiggyBanksData(
        today = today,
        primaryCurrency = primary,
        piggyBanks = piggyBanks,
        sections = sections,
        summary = buildSummary(items, primary),
    )
}

/** Replaces one piggy bank (e.g. the result of a change) and rebuilds the derived data. */
internal fun PiggyBanksData.withUpdated(updated: PiggyBank, today: LocalDate): PiggyBanksData =
    buildPiggyBanksData(piggyBanks.map { if (it.id == updated.id) updated else it }, primaryCurrency, today)

internal fun PiggyBank.toUi(today: LocalDate): PiggyBankUi {
    val target = targetAmount?.takeIf { it.signum() > 0 }
    val left = target?.let { (leftToSave ?: it.subtract(currentAmount)).max(BigDecimal.ZERO) }
    val reached = target != null && (left!!.signum() <= 0 || currentAmount >= target)
    val ratio = target?.let { currentAmount.toDouble() / it.toDouble() }
    val fraction = ratio?.let { if (it.isFinite()) it.toFloat().coerceIn(0f, 1f) else 0f }
    val percent = when {
        target == null -> null
        reached -> 100
        else -> {
            val raw = percentage ?: ((ratio ?: 0.0) * 100.0)
            (if (raw.isFinite()) floor(raw).toInt() else 0).coerceIn(0, 99)
        }
    }
    val date = targetDate
    val monthly = if (target == null || reached || date == null || date.isBefore(today)) {
        null
    } else {
        // Like Firefly III's suggested monthly amount: whole months from today (or a future start date).
        val from = startDate?.takeIf { it.isAfter(today) } ?: today
        val months = ChronoUnit.MONTHS.between(from, date)
        val remaining = left!!
        if (months > 0) {
            remaining.divide(BigDecimal.valueOf(months), currency.decimals.coerceIn(0, 8), RoundingMode.CEILING)
        } else {
            remaining
        }
    }
    return PiggyBankUi(
        piggyBank = this,
        fraction = fraction,
        percent = percent,
        reached = reached,
        leftToSave = left,
        monthlyNeeded = monthly?.takeIf { it.signum() > 0 },
        targetDatePassed = target != null && !reached && date != null && date.isBefore(today),
    )
}

private fun buildSummary(items: List<PiggyBankUi>, primary: Currency?): PiggyBanksSummary? {
    if (items.isEmpty()) return null
    val currency = primary?.let { p -> items.firstOrNull { it.piggyBank.currency.code == p.code }?.piggyBank?.currency }
        ?: items.first().piggyBank.currency
    val inCurrency = items.filter { it.piggyBank.currency.code == currency.code }
    val saved = inCurrency.fold(BigDecimal.ZERO) { acc, item -> acc + item.piggyBank.currentAmount }
    val targeted = inCurrency.filter { it.piggyBank.targetAmount?.signum() == 1 }
    val targetTotal = targeted.fold(BigDecimal.ZERO) { acc, item -> acc + item.piggyBank.targetAmount!! }
    val savedTowards = targeted.fold(BigDecimal.ZERO) { acc, item ->
        acc + item.piggyBank.currentAmount.max(BigDecimal.ZERO).min(item.piggyBank.targetAmount!!)
    }
    val hasTargets = targetTotal.signum() > 0
    val fraction = if (hasTargets) {
        (savedTowards.toDouble() / targetTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        null
    }
    return PiggyBanksSummary(
        currency = currency,
        saved = saved,
        savedTowardsTargets = if (hasTargets) savedTowards else null,
        targetTotal = if (hasTargets) targetTotal else null,
        fraction = fraction,
        count = items.size,
        withTargetCount = targeted.size,
        reachedCount = items.count { it.reached },
        hasOtherCurrencies = inCurrency.size < items.size,
    )
}

/** Result of checking the amount typed in the add/withdraw sheet. */
internal sealed interface AmountValidation {
    data object Empty : AmountValidation
    data object Invalid : AmountValidation
    data object NotPositive : AmountValidation
    data class TooManyDecimals(val maxDecimals: Int) : AmountValidation
    data class OverTarget(val max: BigDecimal) : AmountValidation
    data class OverSaved(val max: BigDecimal) : AmountValidation
    data class Valid(val amount: BigDecimal) : AmountValidation
}

/**
 * Checks [text] for a change of [piggyBank] on [account]: a positive amount with at most the currency's decimals,
 * at most what is left to the target when adding, and at most what is saved on the account when withdrawing. The
 * server also checks the free balance of the account when adding.
 */
internal fun validateAmount(
    text: String,
    mode: PiggyAmountMode,
    piggyBank: PiggyBank,
    account: PiggyBankAccount?,
): AmountValidation {
    if (text.isBlank()) return AmountValidation.Empty
    val decimals = piggyBank.currency.decimals.coerceIn(0, 12)
    val amount = evaluateAmount(text, maxFractionDigits = decimals) ?: return AmountValidation.Invalid
    if (amount.signum() <= 0) return AmountValidation.NotPositive
    if (amount.stripTrailingZeros().scale() > decimals) return AmountValidation.TooManyDecimals(decimals)
    return when (mode) {
        PiggyAmountMode.ADD -> {
            val target = piggyBank.targetAmount?.takeIf { it.signum() > 0 }
            val left = target?.let { (piggyBank.leftToSave ?: it.subtract(piggyBank.currentAmount)).max(BigDecimal.ZERO) }
            if (left != null && amount > left) AmountValidation.OverTarget(left) else AmountValidation.Valid(amount)
        }
        PiggyAmountMode.WITHDRAW -> {
            val saved = account?.currentAmount?.max(BigDecimal.ZERO) ?: BigDecimal.ZERO
            if (amount > saved) AmountValidation.OverSaved(saved) else AmountValidation.Valid(amount)
        }
    }
}

/** Preselected account: the first one for adding, the one with the most money for withdrawing. */
internal fun defaultAccountId(piggyBank: PiggyBank, mode: PiggyAmountMode): String? = when (mode) {
    PiggyAmountMode.ADD -> piggyBank.accounts.firstOrNull()?.accountId
    PiggyAmountMode.WITHDRAW -> piggyBank.accounts.maxByOrNull { it.currentAmount }?.accountId
}
