package cz.vymak.lampyris.ui.transactions

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.rememberShimmerProgress
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Icon of an attachment kind (picture, PDF, text document, any other file). */
internal fun attachmentKindIcon(kind: AttachmentKind): ImageVector = when (kind) {
    AttachmentKind.IMAGE -> Icons.Rounded.Image
    AttachmentKind.PDF -> Icons.Rounded.PictureAsPdf
    AttachmentKind.TEXT -> Icons.Rounded.Description
    AttachmentKind.OTHER -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

/**
 * The "Přílohy" card below the split cards: the attachments of all splits (tap opens, the overflow deletes after a
 * confirmation), a running or failed upload and "Přidat přílohu". Without any attachment only the add button is
 * shown (see [showAttachmentsCard]). [enabled] is false while the transaction itself is being deleted.
 */
@Composable
internal fun AttachmentsSection(
    group: TransactionGroup,
    state: AttachmentsUiState,
    actions: AttachmentActions,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val flaggedSplits = group.splits.count { it.hasAttachments }
    val addEnabled = enabled && !state.busy
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    if (!showAttachmentsCard(state, anySplitHasAttachments = flaggedSplits > 0)) {
        AddAttachmentButton(
            enabled = addEnabled,
            onTakePhoto = actions.onTakePhoto,
            onPickFile = actions.onPickFile,
            outlined = true,
            modifier = modifier,
        )
        return
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
            val list = (state.content as? LoadState.Success)?.data
            AttachmentsHeader(count = list?.size)
            when (val content = state.content) {
                LoadState.Loading -> AttachmentSkeletonRows(rows = flaggedSplits.coerceIn(1, 3))
                is LoadState.Error -> AttachmentsLoadError(onRetry = actions.onRetryLoad)
                is LoadState.Success -> {
                    if (content.data.isEmpty() && state.uploading == null && !state.preparing) {
                        Text(
                            text = stringResource(R.string.tx_attachments_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                    content.data.forEach { attachment ->
                        key(attachment.id) {
                            AttachmentRow(
                                attachment = attachment,
                                splitNumber = splitNumberOf(group, attachment.journalId),
                                opening = attachment.id in state.openingIds,
                                deleting = attachment.id in state.deletingIds,
                                enabled = enabled,
                                onOpen = { actions.onOpen(attachment) },
                                onDelete = { confirmDeleteId = attachment.id },
                            )
                        }
                    }
                }
            }
            if (state.preparing || state.uploading != null) {
                UploadProgressRow(name = state.uploading?.name)
            }
            state.failedUpload?.let { failed ->
                FailedUploadRow(
                    name = failed.name,
                    enabled = enabled && state.uploading == null,
                    onRetry = actions.onRetryUpload,
                    onDiscard = actions.onDiscardFailed,
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            AddAttachmentButton(
                enabled = addEnabled,
                onTakePhoto = actions.onTakePhoto,
                onPickFile = actions.onPickFile,
                outlined = false,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }

    val deleteId = confirmDeleteId
    if (deleteId != null) {
        val attachment = (state.content as? LoadState.Success)?.data?.firstOrNull { it.id == deleteId }
        if (attachment == null) {
            // Deleted or gone meanwhile.
            LaunchedEffect(deleteId) { confirmDeleteId = null }
        } else {
            val name = attachmentDisplayName(attachment, fallback = stringResource(R.string.tx_attachment_unnamed))
            ConfirmDialog(
                title = stringResource(R.string.tx_attachment_delete_title),
                text = stringResource(R.string.tx_attachment_delete_text, name),
                confirmLabel = stringResource(R.string.common_delete),
                onConfirm = {
                    confirmDeleteId = null
                    actions.onDelete(deleteId)
                },
                onDismiss = { confirmDeleteId = null },
                destructive = true,
                icon = Icons.Rounded.DeleteOutline,
            )
        }
    }
}

@Composable
private fun AttachmentsHeader(count: Int?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.common_attachments),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        if (count != null && count > 0) {
            Text(
                text = pluralStringResource(R.plurals.tx_attachments_count, count, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One attachment: kind icon (with a progress ring while it downloads or is deleted), name, details, overflow. */
@Composable
private fun AttachmentRow(
    attachment: Attachment,
    splitNumber: Int?,
    opening: Boolean,
    deleting: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val name = attachmentDisplayName(attachment, fallback = stringResource(R.string.tx_attachment_unnamed))
    val kind = attachmentKind(attachment.mime, attachment.filename)
    val details = buildList {
        if (attachment.size > 0L) add(formatFileSize(attachment.size))
        attachment.createdAt?.let { add(formatDate(it.toLocalDate())) }
        if (splitNumber != null) add(stringResource(R.string.tx_attachment_split_part, splitNumber))
    }.joinToString(" · ")
    val status = when {
        opening -> stringResource(R.string.tx_attachment_downloading)
        deleting -> stringResource(R.string.tx_attachment_deleting)
        else -> null
    }
    var menuExpanded by rememberSaveable(attachment.id) { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled && !opening && !deleting,
                onClickLabel = stringResource(R.string.tx_attachment_open),
                role = Role.Button,
                onClick = onOpen,
            )
            .semantics { if (status != null) stateDescription = status }
            .heightIn(min = 64.dp)
            .padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BusyIcon(icon = attachmentKindIcon(kind), busy = opening || deleting)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val supporting = status ?: details
            if (supporting.isNotEmpty()) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }, enabled = enabled && !deleting) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.tx_attachment_options, name),
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                shape = MaterialTheme.shapes.large,
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_delete)) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
                    colors = MenuDefaults.itemColors(
                        textColor = MaterialTheme.colorScheme.error,
                        leadingIconColor = MaterialTheme.colorScheme.error,
                    ),
                )
            }
        }
    }
}

/** A tonal round icon of 40 dp in a 48 dp box; [busy] draws an indeterminate progress ring around it. */
@Composable
private fun BusyIcon(
    icon: ImageVector,
    busy: Boolean,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        CircleIcon(
            icon = icon,
            contentDescription = null,
            size = 40.dp,
            containerColor = containerColor,
            contentColor = contentColor,
        )
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(48.dp), strokeWidth = 3.dp)
        }
    }
}

/** "Nahrává se foto-….jpg…" (or "Připravuje se soubor…" while a picked document is copied). */
@Composable
private fun UploadProgressRow(name: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .heightIn(min = 64.dp)
            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BusyIcon(icon = Icons.Rounded.UploadFile, busy = true)
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (name != null) {
                stringResource(R.string.tx_attachment_uploading, name)
            } else {
                stringResource(R.string.tx_attachment_preparing)
            },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The last upload failed: the file is still on the phone, so it can be sent again or thrown away. */
@Composable
private fun FailedUploadRow(name: String, enabled: Boolean, onRetry: () -> Unit, onDiscard: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        BusyIcon(
            icon = Icons.Rounded.ErrorOutline,
            busy = false,
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.tx_attachment_upload_failed, name),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRetry, enabled = enabled) {
                    Text(stringResource(R.string.common_retry))
                }
                TextButton(
                    onClick = onDiscard,
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.tx_attachment_discard))
                }
            }
        }
    }
}

@Composable
private fun AttachmentsLoadError(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.tx_attachments_load_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.common_retry))
        }
    }
}

/** Shimmering rows in the shape of [AttachmentRow] while the list loads. */
@Composable
private fun AttachmentSkeletonRows(rows: Int) {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(modifier = Modifier.clearAndSetSemantics { contentDescription = description }) {
        repeat(rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(start = 24.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeletonBlock(modifier = Modifier.size(40.dp), shape = CircleShape, progress = progress)
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    SkeletonBlock(modifier = Modifier.fillMaxWidth(0.6f).height(16.dp), progress = progress)
                    Spacer(Modifier.height(8.dp))
                    SkeletonBlock(modifier = Modifier.fillMaxWidth(0.4f).height(12.dp), progress = progress)
                }
            }
        }
    }
}

/**
 * "Přidat přílohu" with a menu: "Vyfotit" / "Vybrat soubor". [outlined] is the stand-alone full-width button shown
 * when the transaction has no attachments; inside the card it is a text button. The launchers live at the screen root.
 */
@Composable
private fun AddAttachmentButton(
    enabled: Boolean,
    onTakePhoto: () -> Unit,
    onPickFile: () -> Unit,
    outlined: Boolean,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(modifier = if (outlined) modifier.fillMaxWidth() else modifier) {
        val label = stringResource(R.string.tx_attachments_add)
        if (outlined) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(label)
            }
        } else {
            TextButton(
                onClick = { expanded = true },
                enabled = enabled,
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(label)
            }
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tx_attachments_take_photo)) },
                onClick = {
                    expanded = false
                    onTakePhoto()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.PhotoCamera, contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tx_attachments_pick_file)) },
                onClick = {
                    expanded = false
                    onPickFile()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.FolderOpen, contentDescription = null) },
            )
        }
    }
}

/**
 * Asks which split of a split transaction gets the file [fileName]. Tapping a split chooses it; cancel (or back)
 * drops the file.
 */
@Composable
internal fun ChooseAttachmentSplitDialog(
    group: TransactionGroup,
    fileName: String,
    onChoose: (journalId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(imageVector = Icons.Rounded.AttachFile, contentDescription = null) },
        title = { Text(stringResource(R.string.tx_attachment_choose_split_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.tx_attachment_choose_split_text, fileName))
                Spacer(Modifier.height(12.dp))
                group.splits.forEachIndexed { index, split ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Button) { onChoose(split.journalId) }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.tx_detail_split_part, index + 1, group.splits.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = split.description.ifBlank { stringResource(R.string.tx_detail_no_description) },
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        MoneyText(
                            amount = split.amount,
                            currency = split.currency,
                            type = split.type,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

// ---- Previews ----

internal fun previewAttachments(group: TransactionGroup): List<Attachment> {
    val created = OffsetDateTime.of(2026, 12, 9, 18, 30, 0, 0, ZoneOffset.ofHours(1))
    return listOf(
        Attachment(
            id = "41",
            filename = "uctenka-albert.jpg",
            title = null,
            mime = "image/jpeg",
            size = 1_482_113,
            journalId = group.first.journalId,
            notes = null,
            createdAt = created,
        ),
        Attachment(
            id = "42",
            filename = "faktura-2026-118.pdf",
            title = "Faktura 2026/118",
            mime = "application/pdf",
            size = 86_016,
            journalId = group.splits.last().journalId,
            notes = null,
            createdAt = created,
        ),
    )
}

@Composable
private fun AttachmentsPreview(state: AttachmentsUiState, group: TransactionGroup = previewSplitGroup()) {
    LampyrisTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp)) {
            AttachmentsSection(group = group, state = state, actions = AttachmentActions.None, enabled = true)
        }
    }
}

@Preview(name = "Attachments", showBackground = true)
@Preview(name = "Attachments dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AttachmentsSectionPreview() {
    val group = previewSplitGroup()
    AttachmentsPreview(
        state = AttachmentsUiState(
            content = LoadState.Success(previewAttachments(group)),
            openingIds = setOf("41"),
            uploading = PendingAttachment(file = File("foto.jpg"), name = "foto-20261210-153012.jpg", journalId = "1"),
        ),
        group = group,
    )
}

@Preview(name = "Attachments loading / failed upload", showBackground = true)
@Composable
private fun AttachmentsLoadingPreview() {
    AttachmentsPreview(
        state = AttachmentsUiState(
            content = LoadState.Loading,
            failedUpload = PendingAttachment(file = File("foto.jpg"), name = "foto-20261210-153012.jpg", journalId = "1"),
        ),
    )
}

@Preview(name = "No attachments", showBackground = true)
@Composable
private fun AttachmentsEmptyPreview() {
    AttachmentsPreview(
        state = AttachmentsUiState(content = LoadState.Success(emptyList())),
        group = previewGroups().first { it.splits.none { split -> split.hasAttachments } },
    )
}
