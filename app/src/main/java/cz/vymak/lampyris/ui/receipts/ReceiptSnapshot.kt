package cz.vymak.lampyris.ui.receipts

import cz.vymak.lampyris.ui.editor.ScannableKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/*
 * What the receipts batch keeps across a process death (SavedStateHandle): the camera, opened from the screen, is the
 * step most likely to get the process killed. The rows are stored as JSON, their files stay in the app cache. What
 * was being read is read again on request; what was being saved is NOT selected again, its outcome is checked first.
 */

@Serializable
internal data class BatchSnapshot(val rows: List<RowSnapshot>)

@Serializable
internal data class RowSnapshot(
    /** The row's key: an open edit dialog must find the same receipt again. 0 in a snapshot without keys. */
    val key: Long = 0,
    val path: String,
    val name: String,
    val kind: String,
    val mime: String? = null,
    val digest: String,
    val downscaled: Boolean,
    /** ISO date. */
    val date: String,
    /** The AI read it (the values below are its answer, edited by the user). */
    val read: Boolean = false,
    val warnings: List<String> = emptyList(),
    val amount: String = "",
    val foreignAmount: String = "",
    val foreignCurrency: String? = null,
    val receiptCurrency: String? = null,
    val edited: Boolean = false,
    val merchant: String = "",
    val merchantId: String? = null,
    val description: String = "",
    val category: String = "",
    val budgetId: String? = null,
    val accountId: String = "",
    val notes: String = "",
    val selected: Boolean? = null,
    val asNew: Boolean = false,
    val confirmedGroup: String? = null,
    val refusedGroup: String? = null,
    val attempt: AttemptSnapshot? = null,
    val createdGroup: String? = null,
    val createdJournal: String? = null,
    val savedGroup: String? = null,
    val savedAttached: Boolean = false,
    val fillFailed: Boolean = false,
)

@Serializable
internal data class AttemptSnapshot(
    val newerThan: Long,
    val date: String,
    val amount: String,
    val sourceId: String,
    val asked: Set<String> = emptySet(),
)

/** The saved state goes through a Binder transaction (1 MB for the whole app): a longer batch leaves out the notes. */
private const val MAX_SNAPSHOT_LENGTH = 200_000

private val SnapshotJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/**
 * JSON of [rows], or null for an empty batch. [saving] are the rows of a running save that are not finished: after a
 * restart they are selected only by the usual rules, so a receipt that was attached meanwhile is not attached twice.
 */
internal fun encodeBatch(rows: List<ReceiptRow>, saving: Set<Long>): String? {
    if (rows.isEmpty()) return null
    val snapshot = BatchSnapshot(rows.map { it.toSnapshot(interrupted = it.key in saving) })
    val text = SnapshotJson.encodeToString(BatchSnapshot.serializer(), snapshot)
    if (text.length <= MAX_SNAPSHOT_LENGTH) return text
    return SnapshotJson.encodeToString(BatchSnapshot.serializer(), BatchSnapshot(snapshot.rows.map { it.copy(notes = "") }))
}

/**
 * The rows in [text] with their keys (from [firstKey] when they have none). A row whose file is gone is dropped, unless its transaction is stored
 * (it stays listed). Empty for no or an unreadable snapshot.
 */
internal fun decodeBatch(text: String?, firstKey: Long): List<ReceiptRow> {
    if (text.isNullOrBlank()) return emptyList()
    val snapshot = try {
        SnapshotJson.decodeFromString(BatchSnapshot.serializer(), text)
    } catch (_: IllegalArgumentException) {
        return emptyList()
    }
    return snapshot.rows
        .filter { it.savedGroup != null || it.createdGroup != null || File(it.path).isFile }
        .mapIndexedNotNull { index, row -> row.toRow(if (row.key > 0) row.key else firstKey + index) }
        .distinctBy { it.key }
}

private fun ReceiptRow.toSnapshot(interrupted: Boolean) = RowSnapshot(
    key = key,
    path = file.absolutePath,
    name = name,
    kind = kind.name,
    mime = mime,
    digest = digest,
    downscaled = downscaled,
    date = date.toString(),
    read = scan == ScanState.DONE,
    warnings = warnings,
    amount = amount,
    foreignAmount = foreignAmount,
    foreignCurrency = foreignCurrency,
    receiptCurrency = receiptCurrency,
    edited = edited,
    merchant = merchant,
    merchantId = merchantId,
    description = description,
    category = category,
    budgetId = budgetId,
    accountId = accountId,
    notes = notes,
    selected = selected.takeUnless { interrupted },
    asNew = asNew,
    confirmedGroup = confirmedGroup,
    refusedGroup = refusedGroup,
    attempt = attempt?.let { AttemptSnapshot(it.newerThan, it.date.toString(), it.amount.toPlainString(), it.sourceId, it.asked) },
    createdGroup = created?.groupId,
    createdJournal = created?.journalId,
    savedGroup = saved?.groupId,
    savedAttached = saved?.attached == true,
    fillFailed = saved?.fillFailed == true,
)

private fun RowSnapshot.toRow(key: Long): ReceiptRow? {
    val day = isoDate(date) ?: return null
    return ReceiptRow(
        key = key,
        file = File(path),
        name = name,
        kind = ScannableKind.entries.firstOrNull { it.name == kind } ?: return null,
        mime = mime,
        digest = digest,
        downscaled = downscaled,
        date = day,
        scan = if (read) ScanState.DONE else ScanState.IDLE,
        warnings = warnings,
        amount = amount,
        foreignAmount = foreignAmount,
        foreignCurrency = foreignCurrency,
        receiptCurrency = receiptCurrency,
        edited = edited,
        merchant = merchant,
        merchantId = merchantId,
        description = description,
        category = category,
        budgetId = budgetId,
        accountId = accountId,
        notes = notes,
        selected = selected,
        asNew = asNew,
        confirmedGroup = confirmedGroup,
        refusedGroup = refusedGroup,
        attempt = attempt?.toAttempt(),
        created = createdGroup?.let { CreatedTransaction(it, createdJournal) },
        saved = savedGroup?.let { SavedReceipt(it, attached = savedAttached, fillFailed = fillFailed) },
    )
}

private fun AttemptSnapshot.toAttempt(): CreateAttempt? {
    val day = isoDate(date) ?: return null
    return CreateAttempt(newerThan, day, amount.toBigDecimalOrNull() ?: return null, sourceId, asked)
}

private fun isoDate(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()
