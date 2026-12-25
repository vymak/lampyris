package cz.vymak.lampyris.ui.receipts

import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import java.time.LocalDate

/** Stored withdrawals loaded for the dates [ranges]. */
@Immutable
internal data class StoredTransactions(val ranges: List<DateRange>, val groups: List<TransactionGroup>)

/** Whether the rows were compared with the stored transactions; nothing is saved before [Ready]. */
internal sealed interface StoredCheck {
    data object Ready : StoredCheck
    data object Loading : StoredCheck
    data class Failed(val error: Throwable) : StoredCheck
}

@Immutable
internal data class SaveProgress(val done: Int, val total: Int)

/** How the last save ended: new transactions, receipts attached to stored ones, rows that failed. */
@Immutable
internal data class SaveSummary(val created: Int, val attached: Int, val failed: Int)

/**
 * State of the receipts screen. [matches], [duplicates] and [check] are derived from the rows and the stored
 * transactions ([derived]); whether a row is attached, selected or needs a decision follows from them.
 */
@Immutable
internal data class ReceiptsUiState(
    val accounts: LoadState<List<Account>> = LoadState.Loading,
    val budgets: List<Suggestion> = emptyList(),
    /** Null until the AI settings are read. */
    val ai: AiSettings? = null,
    val rows: List<ReceiptRow> = emptyList(),
    /** Files being copied into the batch. */
    val adding: Int = 0,
    /** Rows the receipt consent is asked for (its dialog is open). */
    val consentFor: List<Long>? = null,
    val stored: StoredTransactions? = null,
    /** Something was written since [stored] was loaded. */
    val storedStale: Boolean = false,
    /** The dates that could not be loaded, and why. */
    val storedFailure: Pair<List<DateRange>, Throwable>? = null,
    /** Non-null while saving. */
    val progress: SaveProgress? = null,
    val savingKey: Long? = null,
    val stopping: Boolean = false,
    val summary: SaveSummary? = null,
    val matches: Map<Long, ReceiptMatch> = emptyMap(),
    val duplicates: Map<Long, Long> = emptyMap(),
    val check: StoredCheck = StoredCheck.Ready,
) {
    val saving: Boolean get() = progress != null
    val aiReady: Boolean get() = ai?.isReady == true
    val accountList: List<Account> get() = (accounts as? LoadState.Success)?.data.orEmpty()

    /** Known to have no account to pay from (not while they are being loaded). */
    val hasNoAccount: Boolean get() = (accounts as? LoadState.Success)?.data?.isEmpty() == true

    /** The stored transaction the receipt will be attached to; null = a new transaction. */
    fun attachTo(row: ReceiptRow): ReceiptMatch? = if (row.asNew || row.isStored) null else matches[row.key]

    fun isSelectable(row: ReceiptRow): Boolean = row.canSave(attach = attachTo(row) != null)

    /** Selectable without a decision about an uncertain match. */
    fun isSettled(row: ReceiptRow): Boolean {
        val match = attachTo(row)
        return isSelectable(row) && (match == null || row.isSettled(match))
    }

    /**
     * Whether the row goes into "Save selected": the user's choice, else complete and nothing to check. A tick from
     * before the match was known does not decide about an uncertain one.
     */
    fun isSelected(row: ReceiptRow): Boolean {
        if (!isSettled(row)) return false
        return row.selected ?: !isFlagged(row)
    }

    /**
     * It may be a second copy of something, or a new transaction with values the AI is not sure about: never selected
     * without the user's own tick.
     */
    fun isFlagged(row: ReceiptRow): Boolean =
        attachTo(row)?.hasAttachments ?: (row.key in matches || row.key in duplicates || row.needsCheck)

    /** Rows "select all" ticks: nothing about them waits for the user's decision. */
    val plainRows: List<ReceiptRow> get() = rows.filter { isSettled(it) && !isFlagged(it) }

    val selectedRows: List<ReceiptRow> get() = rows.filter(::isSelected)

    /** Rows the AI could read now. */
    val readableRows: List<ReceiptRow>
        get() = if (aiReady) rows.filter { it.isReadable } else emptyList()

    /** Rows "read all" reads: not the ones the user filled in by hand. */
    val unreadRows: List<ReceiptRow> get() = readableRows.filterNot { it.edited }

    val canSave: Boolean get() = !saving && check == StoredCheck.Ready && selectedRows.isNotEmpty()

    /** The state with everything that follows from the rows and the stored transactions computed again. */
    fun derived(): ReceiptsUiState {
        val needed = neededRanges(rows)
        val failure = storedFailure?.takeIf { it.first == needed }
        return copy(
            // Without the accounts the currency of the amounts is unknown, and so is every match.
            matches = if (accounts is LoadState.Success) findMatches(rows, stored?.groups.orEmpty()) else emptyMap(),
            duplicates = batchDuplicates(rows),
            check = when {
                needed.isEmpty() -> StoredCheck.Ready
                accounts is LoadState.Error -> StoredCheck.Failed(accounts.error)
                accounts is LoadState.Loading -> StoredCheck.Loading
                failure != null -> StoredCheck.Failed(failure.second)
                stored != null && !storedStale && rangesCover(stored.ranges, needed) -> StoredCheck.Ready
                else -> StoredCheck.Loading
            },
        )
    }
}

/** One-shot messages of the receipts screen. */
internal sealed interface ReceiptsEvent {
    data class Rejected(val files: List<RejectedFile>) : ReceiptsEvent
    data class AddedFromShare(val count: Int) : ReceiptsEvent
}

/** What the edit dialog changes in a row. */
@Immutable
internal data class ReceiptEdit(
    val date: LocalDate,
    val amount: String,
    val foreignAmount: String,
    val foreignCurrency: String? = null,
    val merchant: String,
    val merchantId: String?,
    val description: String,
    val accountId: String,
    val category: String,
    val budgetId: String?,
    val notes: String,
)
