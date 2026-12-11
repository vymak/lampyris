package cz.vymak.lampyris.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Attachment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.theme.financeColors

/*
 * Receipt scanning and attachments in the transaction editor: the "Načíst z účtenky" card, the tip shown without an
 * AI key, the result card with undo (also after "Zadat větou"), the "Přílohy" section, the upload progress bar and the
 * notice about failed uploads. Stateless; the ActivityResult launchers live at the screen root.
 */

/** Callbacks of the screen's launchers and the screen-only tip state; no-ops in previews. */
@Immutable
internal data class EditorMediaActions(
    val onScanWithCamera: () -> Unit = {},
    val onScanFromGallery: () -> Unit = {},
    val onAddFile: () -> Unit = {},
    val onTakeAttachmentPhoto: () -> Unit = {},
    /** The "AI can read receipts" tip was not dismissed yet (shown only without an AI key). */
    val showAiTip: Boolean = false,
    val onDismissAiTip: () -> Unit = {},
    /** "Vyplnit" of "Zadat větou" (the screen asks for the consent first). */
    val onFillFromSentence: () -> Unit = {},
    /** The microphone of "Zadat větou" (the system speech recognizer). */
    val onVoiceInput: () -> Unit = {},
)

// ---- Receipt ----

/** "Načíst z účtenky" with "Vyfotit" / "Z galerie"; while a receipt is read, a progress row with "Zrušit". */
@Composable
internal fun ReceiptScanCard(
    scanning: Boolean,
    enabled: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        AnimatedContent(
            targetState = scanning,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "receiptScan",
        ) { reading ->
            if (reading) {
                ReceiptReadingRow(onCancel = onCancel)
            } else {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.editor_receipt_title),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                text = stringResource(R.string.editor_receipt_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalContentColor.current.copy(alpha = 0.8f),
                            )
                        }
                    }
                    // Labels wrap instead of being cut ("Z galer") at a large font scale; both buttons stay as tall
                    // as the taller one.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.height(IntrinsicSize.Min),
                    ) {
                        Button(
                            onClick = onCamera,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoCamera,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(text = stringResource(R.string.editor_receipt_camera), textAlign = TextAlign.Center)
                        }
                        OutlinedButton(
                            onClick = onGallery,
                            enabled = enabled,
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(text = stringResource(R.string.editor_receipt_gallery), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptReadingRow(onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 3.dp,
            color = LocalContentColor.current,
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.editor_receipt_reading), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.editor_receipt_reading_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = 0.8f),
            )
        }
        TextButton(
            onClick = onCancel,
            colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
        ) {
            Text(stringResource(R.string.common_cancel))
        }
    }
}

/** Small dismissible hint shown when no AI key is set up. */
@Composable
internal fun AiReceiptTip(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.editor_ai_tip),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.editor_ai_tip_dismiss),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * "Vyplněno z účtenky" / "Vyplněno z věty": what to check, the AI's warnings, a currency warning, the tags that were
 * left out and "Vrátit".
 */
@Composable
internal fun ReceiptResultCard(
    result: ReceiptResult,
    enabled: Boolean,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val finance = MaterialTheme.financeColors
    val warn = result.warnings.isNotEmpty() || result.receiptCurrency != null || result.skippedTags.isNotEmpty()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (warn) finance.warningContainer else finance.incomeContainer,
        contentColor = if (warn) finance.onWarningContainer else finance.onIncomeContainer,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (warn) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(
                        when (result.source) {
                            AiFillSource.RECEIPT -> R.string.editor_receipt_filled_title
                            AiFillSource.SENTENCE -> R.string.editor_sentence_filled_title
                        },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.editor_receipt_hide),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(start = 36.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(text = stringResource(R.string.editor_receipt_filled_text), style = MaterialTheme.typography.bodyMedium)
                val currency = result.receiptCurrency
                if (currency != null) {
                    val mismatchRes = when {
                        result.source == AiFillSource.RECEIPT -> R.string.editor_receipt_currency_mismatch
                        result.foreignFilled -> R.string.editor_sentence_currency_foreign
                        else -> R.string.editor_sentence_currency_mismatch
                    }
                    BulletText(stringResource(mismatchRes, currency, result.accountCurrency.orEmpty()))
                }
                result.warnings.forEach { BulletText(it) }
                if (result.skippedTags.isNotEmpty()) {
                    BulletText(
                        stringResource(R.string.editor_sentence_skipped_tags, result.skippedTags.joinToString(", ")),
                    )
                }
            }
            if (result.canUndo) {
                TextButton(
                    onClick = onUndo,
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.editor_receipt_undo))
                }
            } else {
                Spacer(Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun BulletText(text: String) {
    Row {
        Text(text = "•", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---- Attachments ----

/**
 * "Přílohy": the files that are uploaded after saving (the receipt photo with its switch), the number of files the
 * edited transaction already has, and "Přidat soubor" / "Vyfotit přílohu".
 */
@Composable
internal fun AttachmentsSection(
    pending: List<PendingAttachment>,
    attachReceipt: Boolean,
    existingCount: Int?,
    preparing: Boolean,
    enabled: Boolean,
    onAttachReceiptChange: (Boolean) -> Unit,
    onRemove: (id: Long) -> Unit,
    onAddFile: () -> Unit,
    onTakePhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorSection(modifier = modifier, title = stringResource(R.string.common_attachments)) {
        if (existingCount != null && existingCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Attachment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = pluralStringResource(R.plurals.editor_existing_attachments, existingCount, existingCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        pending.forEach { item ->
            key(item.id) {
                if (item.isReceipt) {
                    ReceiptPhotoRow(
                        item = item,
                        attach = attachReceipt,
                        enabled = enabled,
                        onAttachChange = onAttachReceiptChange,
                    )
                } else {
                    PendingAttachmentRow(item = item, enabled = enabled, onRemove = { onRemove(item.id) })
                }
            }
        }
        if (preparing) {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(16.dp))
                Text(
                    text = stringResource(R.string.editor_attachments_preparing),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Text(
            text = stringResource(
                if (pending.isEmpty()) R.string.editor_attachments_hint_empty else R.string.editor_attachments_hint_pending,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onAddFile,
                enabled = enabled,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    text = stringResource(R.string.editor_attachments_add_file),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onTakePhoto,
                enabled = enabled,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(
                    text = stringResource(R.string.editor_attachments_take_photo),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun attachmentIcon(mime: String?): ImageVector {
    val type = mime?.lowercase().orEmpty()
    return when {
        type.startsWith("image/") -> Icons.Rounded.Image
        type == "application/pdf" -> Icons.Rounded.PictureAsPdf
        else -> Icons.Rounded.Description
    }
}

@Composable
private fun PendingAttachmentRow(item: PendingAttachment, enabled: Boolean, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = attachmentIcon(item.mime),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                text = formatFileSize(item.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove, enabled = enabled) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.editor_attachment_remove, item.name),
            )
        }
    }
}

/** The scanned receipt's photo: "Přiložit fotku účtenky" with a switch (the whole row toggles it). */
@Composable
private fun ReceiptPhotoRow(
    item: PendingAttachment,
    attach: Boolean,
    enabled: Boolean,
    onAttachChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = attach, enabled = enabled, role = Role.Switch, onValueChange = onAttachChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.editor_attachment_receipt_switch),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = "${item.name} · ${formatFileSize(item.size)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        // The row is the toggle (one accessible switch); the Switch only shows the state.
        Switch(checked = attach, onCheckedChange = null, enabled = enabled)
    }
}

// ---- Upload ----

/** Bottom bar while the pending files are uploaded after the save. */
@Composable
internal fun UploadProgressBar(progress: UploadProgress, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.editor_uploading, progress.current, progress.total),
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The transaction is saved but [UploadFailure.failed] files are missing; [onConfirm] closes the editor. */
@Composable
internal fun UploadFailureDialog(failure: UploadFailure, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onConfirm,
        icon = { Icon(imageVector = Icons.Rounded.Warning, contentDescription = null) },
        title = { Text(text = stringResource(R.string.editor_upload_failed_title)) },
        text = {
            Text(text = pluralStringResource(R.plurals.editor_upload_failed_text, failure.failed, failure.failed))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(text = stringResource(R.string.common_ok)) }
        },
    )
}
