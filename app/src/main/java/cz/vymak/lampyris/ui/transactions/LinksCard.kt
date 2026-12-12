package cz.vymak.lampyris.ui.transactions

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MoreVert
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.TransactionTypeIcon
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/**
 * The "Propojení" card below the attachments: every link of every split as a sentence from this transaction's side
 * ("Tato transakce je (částečně) vrácena transakcí") with the other transaction's title, date and amount. Tapping a
 * row opens the other transaction, its overflow removes the link after a confirmation. Without links (or while they
 * load for the first time) only "Propojit s jinou transakcí" is shown. [enabled] is false while the transaction
 * itself is being deleted.
 */
@Composable
internal fun LinksSection(
    group: TransactionGroup,
    state: LinksUiState,
    actions: LinkActions,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = (state.content as? LoadState.Success)?.data

    if (state.content is LoadState.Loading || rows?.isEmpty() == true) {
        AddLinkButton(enabled = enabled, onClick = actions.onAdd, outlined = true, modifier = modifier)
    } else {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                LinksHeader(count = rows?.size)
                if (rows == null) {
                    LinksLoadError(onRetry = actions.onRetry)
                } else {
                    rows.forEach { row ->
                        key(row.id) {
                            LinkRowItem(
                                row = row,
                                ownSplitNumber = splitNumberOf(group, row.ownJournalId),
                                openable = row.otherGroup.id != group.id,
                                deleting = row.id in state.deletingIds,
                                enabled = enabled,
                                onOpen = { actions.onOpen(row.otherGroup.id) },
                                onDelete = { confirmDeleteId = row.id },
                            )
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                AddLinkButton(
                    enabled = enabled,
                    onClick = actions.onAdd,
                    outlined = false,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }

    val deleteId = confirmDeleteId
    if (deleteId != null) {
        val row = rows?.firstOrNull { it.id == deleteId }
        if (row == null) {
            // Removed meanwhile (e.g. the other transaction was deleted).
            LaunchedEffect(deleteId) { confirmDeleteId = null }
        } else {
            ConfirmDialog(
                title = stringResource(R.string.tx_link_delete_title),
                text = stringResource(R.string.tx_link_delete_text, otherTitle(row)),
                confirmLabel = stringResource(R.string.tx_link_delete),
                onConfirm = {
                    confirmDeleteId = null
                    actions.onDelete(deleteId)
                },
                onDismiss = { confirmDeleteId = null },
                destructive = true,
                icon = Icons.Rounded.LinkOff,
            )
        }
    }
}

/** Title of the other transaction: its group title, or the split's description when two of its splits differ. */
@Composable
internal fun otherTitle(row: LinkRow): String {
    val group = row.otherGroup
    val title = if (group.isSplit) {
        row.otherSplit.description.ifBlank { group.displayTitle }
    } else {
        group.displayTitle
    }
    return title.ifBlank { stringResource(R.string.tx_detail_no_description) }
}

@Composable
private fun LinksHeader(count: Int?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.tx_links_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        if (count != null && count > 0) {
            Text(
                text = pluralStringResource(R.plurals.tx_links_count, count, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One link: the other transaction's type icon (a progress ring while the link is removed), the sentence from this
 * transaction's side, the other title, its date (and split) and the linked split's amount, the link's note, and an
 * overflow with "Zrušit propojení". Tapping opens the other transaction unless it is this one ([openable]).
 */
@Composable
private fun LinkRowItem(
    row: LinkRow,
    ownSplitNumber: Int?,
    openable: Boolean,
    deleting: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val title = otherTitle(row)
    val other = row.otherSplit
    val otherSplitNumber = splitNumberOf(row.otherGroup, other.journalId)
    val details = buildList {
        add(formatDate(other.date.toLocalDate()))
        if (otherSplitNumber != null) {
            add(stringResource(R.string.tx_detail_split_part, otherSplitNumber, row.otherGroup.splits.size))
        }
    }.joinToString(" · ")
    val deletingText = stringResource(R.string.tx_link_deleting)
    var menuExpanded by rememberSaveable(row.id) { mutableStateOf(false) }
    // A link between two splits of this transaction has nothing to open; its texts are still read together.
    val interaction = if (openable) {
        Modifier.clickable(
            enabled = enabled && !deleting,
            onClickLabel = stringResource(R.string.tx_link_open),
            role = Role.Button,
            onClick = onOpen,
        )
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(interaction)
            .semantics { if (deleting) stateDescription = deletingText }
            .heightIn(min = 72.dp)
            .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            TransactionTypeIcon(type = other.type, size = 40.dp)
            if (deleting) CircularProgressIndicator(modifier = Modifier.size(48.dp), strokeWidth = 3.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = linkSentence(row.type, row.direction, ownSplitNumber),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.tx_link_other_quoted, title),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$details · ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                MoneyText(
                    amount = other.amount,
                    currency = other.currency,
                    type = other.type,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            row.link.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { notes ->
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }, enabled = enabled && !deleting) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.tx_link_options, title),
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                shape = MaterialTheme.shapes.large,
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tx_link_delete)) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.LinkOff, contentDescription = null) },
                    colors = MenuDefaults.itemColors(
                        textColor = MaterialTheme.colorScheme.error,
                        leadingIconColor = MaterialTheme.colorScheme.error,
                    ),
                )
            }
        }
    }
}

@Composable
private fun LinksLoadError(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.tx_links_load_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.common_retry))
        }
    }
}

/** "Propojit s jinou transakcí": outlined and full width on its own (no links), a text button inside the card. */
@Composable
private fun AddLinkButton(enabled: Boolean, onClick: () -> Unit, outlined: Boolean, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.tx_links_add)
    if (outlined) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth(),
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        ) {
            Icon(imageVector = Icons.Rounded.AddLink, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(label)
        }
    } else {
        TextButton(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Icon(imageVector = Icons.Rounded.AddLink, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(label)
        }
    }
}

// ---- Previews ----

internal fun previewLinkTypes(): List<LinkType> = listOf(
    LinkType(id = "1", name = "Related", inward = "relates to", outward = "relates to", editable = false),
    LinkType(id = "2", name = "Refund", inward = "is (partially) refunded by", outward = "(partially) refunds", editable = false),
    LinkType(id = "3", name = "Paid", inward = "is (partially) paid for by", outward = "(partially) pays for", editable = false),
    LinkType(
        id = "4",
        name = "Reimbursement",
        inward = "is (partially) reimbursed by",
        outward = "(partially) reimburses",
        editable = false,
    ),
    LinkType(id = "7", name = "Záloha", inward = "je zálohou na", outward = "má zálohu", editable = true),
)

internal fun previewLinkRows(group: TransactionGroup): List<LinkRow> {
    val types = previewLinkTypes()
    val others = previewGroups()
    val salary = others.first { it.id == "40" }
    val netflix = others.first { it.id == "38" }
    return listOf(
        LinkRow(
            link = TransactionLink(
                id = "12",
                linkTypeId = "2",
                inwardJournalId = salary.first.journalId,
                outwardJournalId = group.first.journalId,
                notes = "Vratka za reklamaci",
            ),
            type = types[1],
            direction = LinkDirection.INWARD,
            ownJournalId = group.first.journalId,
            otherGroup = salary,
            otherSplit = salary.first,
        ),
        LinkRow(
            link = TransactionLink(
                id = "15",
                linkTypeId = "1",
                inwardJournalId = group.splits.last().journalId,
                outwardJournalId = netflix.first.journalId,
                notes = null,
            ),
            type = types[0],
            direction = LinkDirection.OUTWARD,
            ownJournalId = group.splits.last().journalId,
            otherGroup = netflix,
            otherSplit = netflix.first,
        ),
    )
}

@Composable
private fun LinksPreview(state: LinksUiState, group: TransactionGroup = previewSplitGroup()) {
    LampyrisTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp)) {
            LinksSection(group = group, state = state, actions = LinkActions.None, enabled = true)
        }
    }
}

@Preview(name = "Links", showBackground = true)
@Preview(name = "Links dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun LinksSectionPreview() {
    val group = previewSplitGroup()
    LinksPreview(LinksUiState(content = LoadState.Success(previewLinkRows(group)), deletingIds = setOf("15")), group)
}

@Preview(name = "No links", showBackground = true)
@Composable
private fun LinksEmptyPreview() {
    LinksPreview(LinksUiState(content = LoadState.Success(emptyList())))
}

@Preview(name = "Links failed", showBackground = true)
@Composable
private fun LinksErrorPreview() {
    LinksPreview(LinksUiState(content = LoadState.Error(IllegalStateException())))
}
