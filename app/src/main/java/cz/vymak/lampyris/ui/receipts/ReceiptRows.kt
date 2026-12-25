package cz.vymak.lampyris.ui.receipts

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.editor.ScannableKind
import cz.vymak.lampyris.ui.format.decimalsOfCode
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.theme.financeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import kotlin.math.max

/** Callbacks of one receipt row. */
@Immutable
internal class ReceiptRowActions(
    val onSelect: (key: Long, selected: Boolean) -> Unit = { _, _ -> },
    val onEdit: (key: Long) -> Unit = {},
    val onRead: (key: Long) -> Unit = {},
    val onRemove: (key: Long) -> Unit = {},
    val onAsNew: (key: Long, asNew: Boolean) -> Unit = { _, _ -> },
    val onOpenTransaction: (id: String) -> Unit = {},
)

/**
 * One receipt of the batch: the tick, a thumbnail, what the AI or the user filled in, the state of reading, matching
 * and saving, the choice between a matching stored transaction and a new one, and the actions.
 */
@Composable
internal fun ReceiptRowCard(row: ReceiptRow, state: ReceiptsUiState, actions: ReceiptRowActions, modifier: Modifier = Modifier) {
    val busy = state.saving
    val editable = !busy && !row.isReading && !row.isStored && row.attempt == null
    val match = state.matches[row.key]?.takeIf { !row.isStored }
    val attachTo = state.attachTo(row)
    val problems = if (row.isStored || row.isReading || attachTo != null) emptyList() else row.problems()
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                val selectLabel = stringResource(R.string.receipts_select_row, row.name)
                Checkbox(
                    checked = state.isSelected(row),
                    onCheckedChange = { actions.onSelect(row.key, it) },
                    enabled = !busy && state.isSelectable(row),
                    modifier = Modifier.semantics { contentDescription = selectLabel },
                )
                val editLabel = stringResource(R.string.receipts_edit_row, row.name)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = editable, onClickLabel = editLabel) { actions.onEdit(row.key) }
                        .padding(vertical = 4.dp),
                ) {
                    ReceiptThumbnail(row)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = rowDetails(row, state),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (row.title != row.name) {
                            Text(
                                text = row.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    RowAmounts(row)
                }
            }
            Column(
                modifier = Modifier.padding(start = 12.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RowStatus(row = row, state = state, attachTo = attachTo, hasProblems = problems.isNotEmpty())
                if (match != null) {
                    MatchChoice(row = row, match = match, enabled = !busy && !row.isReading, actions = actions)
                }
                RowMessages(row = row, attaching = attachTo != null, problems = problems)
                RowButtons(row = row, state = state, editable = editable, actions = actions)
            }
        }
    }
}

/** "Albert · 10. 12. 2026 · Běžný účet · Potraviny" (without the merchant when it is the title). */
@Composable
private fun rowDetails(row: ReceiptRow, state: ReceiptsUiState): String = listOfNotNull(
    row.merchant.trim().takeIf { it.isNotEmpty() && it != row.title },
    formatDate(row.date),
    state.accountList.firstOrNull { it.id == row.accountId }?.name,
    row.category.trim().ifEmpty { null },
    state.budgets.firstOrNull { it.id == row.budgetId }?.name,
).joinToString(" · ")

@Composable
private fun RowAmounts(row: ReceiptRow) {
    Column(horizontalAlignment = Alignment.End) {
        val amount = row.parsedAmount()
        val currency = row.currency
        if (amount != null && currency != null) {
            MoneyText(amount = amount, currency = currency, type = TransactionType.WITHDRAWAL, style = MaterialTheme.typography.titleMedium)
        }
        val foreign = row.parsedForeignAmount()
        if (foreign != null && row.foreignCurrency != null && !LocalHideAmounts.current) {
            Text(
                text = stringResource(R.string.receipts_foreign_amount, formatNumber(foreign, decimalsOfCode(row.foreignCurrency)), row.foreignCurrency),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RowStatus(row: ReceiptRow, state: ReceiptsUiState, attachTo: ReceiptMatch?, hasProblems: Boolean) {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun neutral(res: Int) = StatusPill(stringResource(res), scheme.surfaceContainerHighest, scheme.onSurfaceVariant)

        @Composable
        fun good(res: Int) = StatusPill(stringResource(res), finance.incomeContainer, finance.onIncomeContainer)

        @Composable
        fun warning(res: Int) = StatusPill(stringResource(res), finance.warningContainer, finance.onWarningContainer)

        val match = state.matches[row.key]
        when {
            state.savingKey == row.key -> BusyLabel(stringResource(R.string.common_saving))
            row.saved != null -> good(if (row.saved.attached) R.string.receipts_status_attached else R.string.common_saved)
            row.created != null -> warning(R.string.receipts_status_not_attached)
            row.scan == ScanState.READING -> BusyLabel(stringResource(R.string.editor_receipt_reading))
            row.scan == ScanState.QUEUED -> neutral(R.string.receipts_status_waiting)
            row.scan == ScanState.ERROR ->
                StatusPill(stringResource(R.string.receipts_status_not_read), scheme.errorContainer, scheme.onErrorContainer)
            attachTo != null -> Unit
            !hasProblems && row.needsCheck -> warning(R.string.receipts_status_check)
            !hasProblems -> good(R.string.receipts_status_ready)
            !state.aiReady || row.scan == ScanState.IDLE -> neutral(R.string.receipts_status_manual)
        }
        if (row.isStored) return@FlowRow
        when {
            match != null && attachTo == null -> warning(R.string.receipts_status_stored_twin)
            match != null && match.sure -> good(R.string.receipts_status_match)
            match != null -> warning(R.string.receipts_status_maybe)
            row.key in state.duplicates -> warning(R.string.receipts_status_batch_duplicate)
        }
    }
}

@Composable
private fun StatusPill(text: String, container: Color, content: Color) {
    Surface(shape = CircleShape, color = container, contentColor = content) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun BusyLabel(text: String) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The stored transaction that may be this payment (a tap opens it) and what to do with the receipt. */
@Composable
private fun MatchChoice(row: ReceiptRow, match: ReceiptMatch, enabled: Boolean, actions: ReceiptRowActions) {
    val split = match.split
    val matched = match.matched
    Column {
        TextButton(
            onClick = { actions.onOpenTransaction(match.group.id) },
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(
                stringResource(
                    R.string.receipts_match_link,
                    matched.displayTitle,
                    moneyString(matched.totalAmount, split.currency),
                    formatDate(split.date.toLocalDate()),
                    split.sourceName.orEmpty(),
                ),
            )
        }
        if (match.hasAttachments) WarningText(stringResource(R.string.receipts_match_has_attachment))
        // An uncertain match has no choice made yet, so neither chip pretends to be one.
        val attaching = !row.asNew && row.isSettled(match)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = attaching,
                onClick = { actions.onAsNew(row.key, false) },
                label = { Text(stringResource(R.string.receipts_match_attach)) },
                enabled = enabled,
            )
            FilterChip(
                selected = row.asNew,
                onClick = { actions.onAsNew(row.key, true) },
                label = { Text(stringResource(R.string.receipts_match_new)) },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun RowMessages(row: ReceiptRow, attaching: Boolean, problems: List<RowProblem>) {
    row.scanError?.let { ErrorText(stringResource(it.res, *it.args.toTypedArray())) }
    if (row.created != null) ErrorText(stringResource(R.string.receipts_attachment_failed))
    when (val error = row.saveError) {
        null -> Unit
        is SaveError.Failure -> ErrorText(
            if (row.created != null) errorMessage(error.error) else stringResource(R.string.receipts_save_failed, errorMessage(error.error)),
        )
        SaveError.OutcomeUnknown -> ErrorText(stringResource(R.string.receipts_save_unknown))
        SaveError.PossibleCopy -> ErrorText(stringResource(R.string.receipts_status_maybe))
        SaveError.FileMissing -> ErrorText(stringResource(R.string.receipts_file_missing))
    }
    if (row.saved?.fillFailed == true) WarningText(stringResource(R.string.receipts_fill_failed))
    if (row.isStored) return
    val currency = row.currency
    if (row.foreignCurrency != null && currency != null && !attaching) {
        WarningText(stringResource(R.string.editor_receipt_currency_mismatch, row.foreignCurrency, currency.code))
    }
    row.warnings.forEach { WarningText(it) }
    if (problems.isNotEmpty()) {
        val names = problems.map {
            stringResource(
                when (it) {
                    RowProblem.AMOUNT -> R.string.receipts_problem_amount
                    RowProblem.DESCRIPTION -> R.string.receipts_problem_description
                    RowProblem.ACCOUNT -> R.string.receipts_problem_account
                },
            )
        }
        Text(
            text = stringResource(R.string.receipts_missing, names.joinToString(", ")),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorText(text: String) =
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable
private fun WarningText(text: String) =
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.financeColors.warning)

@Composable
private fun RowButtons(row: ReceiptRow, state: ReceiptsUiState, editable: Boolean, actions: ReceiptRowActions) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        row.storedGroupId?.let { id ->
            TextButton(onClick = { actions.onOpenTransaction(id) }) { Text(stringResource(R.string.receipts_open_transaction)) }
        }
        Spacer(Modifier.weight(1f))
        if (state.aiReady && row.isReadable) {
            IconButton(onClick = { actions.onRead(row.key) }, enabled = !state.saving) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = stringResource(R.string.receipts_read_row, row.name))
            }
        }
        if (!row.isStored) {
            IconButton(onClick = { actions.onEdit(row.key) }, enabled = editable) {
                Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.receipts_edit_row, row.name))
            }
        }
        IconButton(onClick = { actions.onRemove(row.key) }, enabled = !state.saving) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.receipts_remove_row, row.name))
        }
    }
}

// ---- Pictures ----

private const val THUMBNAIL_EDGE = 240

@Composable
private fun ReceiptThumbnail(row: ReceiptRow) {
    val bitmap = rememberReceiptImage(row, THUMBNAIL_EDGE)
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.receipts_preview, row.name),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = receiptIcon(row.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun receiptIcon(kind: ScannableKind) = if (kind == ScannableKind.PDF) Icons.Rounded.PictureAsPdf else Icons.Rounded.Image

/** The photo of [row] decoded at about [edge] px; null for a PDF, while loading and when it cannot be decoded. */
@Composable
internal fun rememberReceiptImage(row: ReceiptRow, edge: Int): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, row.file, edge) {
        value = if (row.kind == ScannableKind.IMAGE) withContext(Dispatchers.IO) { decodeImage(row.file, edge) } else null
    }
    return bitmap
}

private fun decodeImage(file: File, edge: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = MediaFiles.sampleSize(max(bounds.outWidth, bounds.outHeight), edge)
    }
    BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
} catch (_: OutOfMemoryError) {
    null
}
