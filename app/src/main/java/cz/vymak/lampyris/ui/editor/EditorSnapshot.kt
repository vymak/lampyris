package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/*
 * What the transaction editor keeps across a process death (SavedStateHandle). The camera is the step most likely to
 * get the process killed, so without it the typed form and the files picked so far would be lost, and their cache
 * copies orphaned. Only the user's input is kept: the form as typed and the pending attachments (their cache files
 * stay on disk). Derived state, errors, suggestions and the receipt undo are not. A form that was sent to the server and
 * not answered yet keeps that attempt too: saved again after the restart, it must not be stored twice. Pure Kotlin, unit
 * tested.
 */

/** The editor's input as one JSON-serializable value. */
@Serializable
internal data class EditorSnapshot(
    val form: FormSnapshot,
    val attachments: List<AttachmentSnapshot> = emptyList(),
    val attachReceipt: Boolean = true,
    /** This very form was sent and nobody knows whether it was stored. */
    val attempt: AttemptSnapshot? = null,
)

@Serializable
internal data class AttemptSnapshot(val server: String, val sentAt: Long, val request: String, val others: Set<String> = emptySet())

@Serializable
internal data class FormSnapshot(
    val type: String,
    val groupTitle: String = "",
    val asset: AccountSnapshot = AccountSnapshot(),
    val destination: AccountSnapshot = AccountSnapshot(),
    /** ISO date, e.g. "2026-12-10". */
    val date: String,
    /** ISO time ("14:35"); null = no time. */
    val time: String? = null,
    /** The version before this one did not say it: its date stays as it was. */
    val dateChosen: Boolean = true,
    val splits: List<SplitSnapshot>,
)

@Serializable
internal data class AccountSnapshot(
    val text: String = "",
    val id: String? = null,
    val type: String? = null,
    val currency: CurrencySnapshot? = null,
    val balanceLabel: String? = null,
    /** BigDecimal as plain text. */
    val balance: String? = null,
)

@Serializable
internal data class CurrencySnapshot(
    val id: String,
    val code: String,
    val symbol: String,
    val decimals: Int = 2,
    val name: String = code,
)

@Serializable
internal data class ReplacedSnapshot(
    val filled: String,
    val currencyCode: String? = null,
    val amount: String = "",
    val templateAmount: String? = null,
    val foreignAmount: String = "",
    val foreignCurrencyCode: String = "",
    val knownForeignCurrency: CurrencySnapshot? = null,
)

@Serializable
internal data class SplitSnapshot(
    val key: Long,
    val journalId: String? = null,
    val amount: String = "",
    val templateAmount: String? = null,
    val replaced: ReplacedSnapshot? = null,
    val description: String = "",
    val counterparty: AccountSnapshot = AccountSnapshot(),
    val category: String = "",
    val budgetId: String? = null,
    val budgetName: String? = null,
    val tags: List<String> = emptyList(),
    val tagInput: String = "",
    val notes: String = "",
    val foreignAmount: String = "",
    val foreignCurrencyCode: String = "",
    val knownForeignCurrency: CurrencySnapshot? = null,
    val subscriptionId: String? = null,
    val subscriptionName: String? = null,
)

/** A pending file: its cache copy by absolute path. */
@Serializable
internal data class AttachmentSnapshot(
    val path: String,
    val name: String,
    val mime: String? = null,
    val size: Long,
    val isReceipt: Boolean = false,
)

private val SnapshotJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

internal fun EditorSnapshot.encode(): String = SnapshotJson.encodeToString(EditorSnapshot.serializer(), this)

/** The snapshot in [text], or null when there is none or it cannot be read (e.g. written by an older version). */
internal fun decodeEditorSnapshot(text: String?): EditorSnapshot? {
    if (text.isNullOrBlank()) return null
    return try {
        SnapshotJson.decodeFromString(EditorSnapshot.serializer(), text).takeIf { it.form.toForm() != null }
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException.
        null
    }
}

internal fun editorSnapshotOf(
    form: EditorForm,
    attachments: List<PendingAttachment>,
    attachReceipt: Boolean,
    attempt: CreateAttempt? = null,
) = EditorSnapshot(
    form = form.toSnapshot(),
    attachments = attachments.map {
        AttachmentSnapshot(
            path = it.file.absolutePath,
            name = it.name,
            mime = it.mime,
            size = it.size,
            isReceipt = it.isReceipt,
        )
    },
    attachReceipt = attachReceipt,
    attempt = attempt?.let { AttemptSnapshot(it.server, it.sentAt, it.request, it.others) },
)

internal fun AttemptSnapshot.toAttempt() = CreateAttempt(server = server, sentAt = sentAt, request = request, others = others)

/**
 * The input worth keeping for a new process; null when nothing differs from [baseline], or it is being stored. A form with
 * only the type changed is not [EditorUiState.dirty] but kept too: the account created meanwhile must still fit. With an
 * [attempt] (this form was sent and not answered) it is kept in any case, also while it is still being saved.
 */
internal fun EditorUiState.inputToKeep(baseline: EditorForm?, attempt: CreateAttempt? = null): EditorSnapshot? =
    if (attempt == null && (saving || (form == baseline && pendingAttachments.isEmpty()))) {
        null
    } else {
        editorSnapshotOf(form, pendingAttachments, attachReceipt, attempt)
    }

internal fun EditorForm.toSnapshot() = FormSnapshot(
    type = type.name,
    groupTitle = groupTitle,
    asset = asset.toSnapshot(),
    destination = destination.toSnapshot(),
    date = date.toString(),
    time = time?.toString(),
    dateChosen = dateChosen,
    splits = splits.map { it.toSnapshot() },
)

/** The form, or null when the snapshot is malformed (unknown type, bad date, no split). */
internal fun FormSnapshot.toForm(): EditorForm? {
    val type = TransactionType.entries.firstOrNull { it.name == type } ?: return null
    val date = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val time = time?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
    if (splits.isEmpty()) return null
    return EditorForm(
        type = type,
        groupTitle = groupTitle,
        asset = asset.toField(),
        destination = destination.toField(),
        date = date,
        time = time,
        dateChosen = dateChosen,
        splits = splits.map { it.toForm() },
    )
}

/** The pending attachments whose cache files still exist, numbered from [firstId]. */
internal fun EditorSnapshot.existingAttachments(firstId: Long): List<PendingAttachment> =
    attachments.map { File(it.path) to it }
        .filter { (file, _) -> file.isFile }
        .mapIndexed { index, (file, item) ->
            PendingAttachment(
                id = firstId + index,
                file = file,
                name = item.name,
                mime = item.mime,
                size = item.size,
                isReceipt = item.isReceipt,
            )
        }

private fun AccountField.toSnapshot() = AccountSnapshot(
    text = text,
    id = id,
    type = type,
    currency = currency?.toSnapshot(),
    balanceLabel = balanceLabel,
    balance = balance?.toPlainString(),
)

private fun AccountSnapshot.toField() = AccountField(
    text = text,
    id = id,
    type = type,
    currency = currency?.toCurrency(),
    balanceLabel = balanceLabel,
    balance = balance?.toBigDecimalOrNull(),
)

internal fun Currency.toSnapshot() = CurrencySnapshot(id = id, code = code, symbol = symbol, decimals = decimals, name = name)

internal fun CurrencySnapshot.toCurrency() = Currency(id = id, code = code, symbol = symbol, decimals = decimals, name = name)

private fun ReplacedAmount.toSnapshot() = ReplacedSnapshot(
    filled = filled,
    currencyCode = currencyCode,
    amount = amount,
    templateAmount = templateAmount,
    foreignAmount = foreignAmount,
    foreignCurrencyCode = foreignCurrencyCode,
    knownForeignCurrency = knownForeignCurrency?.toSnapshot(),
)

private fun ReplacedSnapshot.toReplaced() = ReplacedAmount(
    filled = filled,
    currencyCode = currencyCode,
    amount = amount,
    templateAmount = templateAmount,
    foreignAmount = foreignAmount,
    foreignCurrencyCode = foreignCurrencyCode,
    knownForeignCurrency = knownForeignCurrency?.toCurrency(),
)

private fun SplitForm.toSnapshot() = SplitSnapshot(
    key = key,
    journalId = journalId,
    amount = amount,
    templateAmount = templateAmount,
    replaced = replaced?.toSnapshot(),
    description = description,
    counterparty = counterparty.toSnapshot(),
    category = category,
    budgetId = budgetId,
    budgetName = budgetName,
    tags = tags,
    tagInput = tagInput,
    notes = notes,
    foreignAmount = foreignAmount,
    foreignCurrencyCode = foreignCurrencyCode,
    knownForeignCurrency = knownForeignCurrency?.toSnapshot(),
    subscriptionId = subscriptionId,
    subscriptionName = subscriptionName,
)

private fun SplitSnapshot.toForm() = SplitForm(
    key = key,
    journalId = journalId,
    amount = amount,
    templateAmount = templateAmount,
    replaced = replaced?.toReplaced(),
    description = description,
    counterparty = counterparty.toField(),
    category = category,
    budgetId = budgetId,
    budgetName = budgetName,
    tags = tags,
    tagInput = tagInput,
    notes = notes,
    foreignAmount = foreignAmount,
    foreignCurrencyCode = foreignCurrencyCode,
    knownForeignCurrency = knownForeignCurrency?.toCurrency(),
    subscriptionId = subscriptionId,
    subscriptionName = subscriptionName,
)
