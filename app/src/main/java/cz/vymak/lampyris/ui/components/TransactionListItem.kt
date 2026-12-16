package cz.vymak.lampyris.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CreditScore
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatDayHeader
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The shared row of every transaction list.
 *
 * - leading: [TransactionTypeIcon] (withdrawal / deposit / transfer in finance colours)
 * - headline: [TransactionGroup.displayTitle]
 * - supporting: counter-party ("→ destination" for withdrawals, "← source" for deposits, "source → destination" for
 *   transfers) · category (· date when [showDate])
 * - trailing: total amount (withdrawals negative, deposits "+"), a split badge for split transactions or the
 *   foreign amount of a single split.
 *
 * With [perspectiveAccountId] (account detail) the amount is signed from that account's point of view: money
 * arriving (e.g. a transfer INTO the account) is positive, money leaving is negative, and a transfer only names the
 * other account.
 *
 * Multiple selection: [onLongClick] starts it (screen readers get it as the action "Vybrat"); while it is running,
 * [selected] is not null: the row acts as a checkbox and [onClick] toggles it.
 */
@Composable
fun TransactionListItem(
    group: TransactionGroup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    perspectiveAccountId: String? = null,
    showDate: Boolean = false,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val first = group.first
    val type = group.type
    val finance = MaterialTheme.financeColors

    val counterparty = counterpartyText(first, perspectiveAccountId)
    val categories = group.splits.mapNotNull { it.categoryName?.takeIf(String::isNotBlank) }.distinct()
    val categoryText = when {
        categories.size > 1 -> stringResource(R.string.common_multiple_categories)
        else -> categories.firstOrNull()
    }
    val supporting = listOfNotNull(
        counterparty,
        categoryText,
        if (showDate) formatDateShort(group.date.toLocalDate()) else null,
    ).joinToString(" · ")

    val selectLabel = stringResource(R.string.common_select)
    ListItem(
        modifier = modifier
            .semantics {
                if (selected != null) {
                    toggleableState = ToggleableState(selected)
                } else if (onLongClick != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(selectLabel) {
                            onLongClick()
                            true
                        },
                    )
                }
            }
            // One click modifier in both modes (the long press that starts the selection ends in the same gesture).
            // It vibrates on a long press by itself.
            .combinedClickable(
                role = if (selected != null) Role.Checkbox else null,
                onClickLabel = if (selected == null) stringResource(R.string.common_open_detail) else null,
                onLongClickLabel = selectLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        // Grows into the detail's big icon when the row is opened (shared element).
        leadingContent = {
            if (selected == true) {
                CircleIcon(
                    icon = Icons.Rounded.Check,
                    contentDescription = transactionTypeLabel(type),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                TransactionTypeIcon(type = type, modifier = Modifier.sharedElementOrSelf(transactionIconKey(group.id)))
            }
        },
        headlineContent = {
            Text(
                text = group.displayTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = if (supporting.isNotEmpty()) {
            {
                Text(
                    text = supporting,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            null
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (perspectiveAccountId != null) {
                    MoneyText(
                        amount = group.signedAmount(perspectiveAccountId),
                        currency = first.currency,
                        style = MaterialTheme.typography.amountListItem,
                        showPlusSign = true,
                        color = finance.forType(type),
                    )
                } else {
                    MoneyText(
                        amount = group.totalAmount,
                        currency = first.currency,
                        style = MaterialTheme.typography.amountListItem,
                        type = type,
                    )
                }
                val foreignAmount = first.foreignAmount
                val foreignCurrency = first.foreignCurrency
                if (group.isSplit) {
                    SplitBadge(count = group.splits.size)
                } else if (foreignAmount != null && foreignCurrency != null && foreignAmount.signum() != 0) {
                    MoneyText(
                        amount = foreignAmount,
                        currency = foreignCurrency,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

/** Small "⑂ 3" badge for split transactions, read as "Rozdělená transakce, 3 části". */
@Composable
fun SplitBadge(count: Int, modifier: Modifier = Modifier) {
    val description = pluralStringResource(R.plurals.common_split_badge_description, count, count)
    Badge(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.CallSplit,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
        )
        Spacer(Modifier.width(2.dp))
        Text(text = count.toString())
    }
}

/**
 * Round icon of a transaction type in its finance container colour: outgoing arrow for withdrawals, incoming arrow
 * for deposits, swap for transfers. Its content description is the type name ("Výdaj", ...).
 */
@Composable
fun TransactionTypeIcon(
    type: TransactionType,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val finance = MaterialTheme.financeColors
    CircleIcon(
        icon = transactionTypeIcon(type),
        contentDescription = transactionTypeLabel(type),
        modifier = modifier,
        size = size,
        containerColor = finance.containerForType(type),
        contentColor = finance.onContainerForType(type),
    )
}

/** Icon of a transaction type (no colours). */
fun transactionTypeIcon(type: TransactionType): ImageVector = when (type) {
    TransactionType.WITHDRAWAL -> Icons.Rounded.NorthEast
    TransactionType.DEPOSIT -> Icons.Rounded.SouthWest
    TransactionType.TRANSFER -> Icons.Rounded.SwapHoriz
    TransactionType.RECONCILIATION -> Icons.Rounded.Balance
    TransactionType.OPENING_BALANCE -> Icons.Rounded.Flag
    TransactionType.LIABILITY_CREDIT -> Icons.Rounded.CreditScore
    TransactionType.OTHER -> Icons.Rounded.Receipt
}

/**
 * Sticky-friendly header of one day in a transaction list ("Dnes", "Včera", "Středa 9. prosince"). It has an opaque
 * [containerColor] so it can be used with `stickyHeader`, and an optional [trailing] slot (e.g. the day's total).
 */
@Composable
fun DayHeader(
    date: LocalDate,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    containerColor: Color = MaterialTheme.colorScheme.surface,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor)
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatDayHeader(date, today),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        if (trailing != null) {
            trailing()
        }
    }
}

/**
 * Total of the group's splits in the first split's currency, signed: from the point of view of
 * [perspectiveAccountId] when given (positive = arriving to that account, negative = leaving it), otherwise
 * withdrawals negative and everything else positive.
 */
fun TransactionGroup.signedAmount(perspectiveAccountId: String? = null): BigDecimal {
    val currencyCode = first.currency.code
    return splits
        .filter { it.currency.code == currencyCode }
        .fold(BigDecimal.ZERO) { acc, split -> acc + split.signedAmount(perspectiveAccountId) }
}

/** Amount of this split, signed like [TransactionGroup.signedAmount]. */
fun TransactionSplit.signedAmount(perspectiveAccountId: String? = null): BigDecimal {
    val positive = amount.abs()
    return when {
        perspectiveAccountId != null && destinationId == perspectiveAccountId -> positive
        perspectiveAccountId != null && sourceId == perspectiveAccountId -> positive.negate()
        type == TransactionType.WITHDRAWAL -> positive.negate()
        else -> positive
    }
}

/**
 * Counter-party line of a split: "→ destination" for withdrawals, "← source" for deposits, "source → destination"
 * for transfers and other types. With [perspectiveAccountId] only the other account is named, with an arrow showing
 * the direction. Null when no account names are known.
 */
fun counterpartyText(split: TransactionSplit, perspectiveAccountId: String? = null): String? {
    val source = split.sourceName?.takeIf { it.isNotBlank() }
    val destination = split.destinationName?.takeIf { it.isNotBlank() }
    if (perspectiveAccountId != null) {
        if (split.sourceId == perspectiveAccountId) return destination?.let { "→ $it" }
        if (split.destinationId == perspectiveAccountId) return source?.let { "← $it" }
    }
    return when (split.type) {
        TransactionType.WITHDRAWAL -> destination?.let { "→ $it" }
        TransactionType.DEPOSIT -> source?.let { "← $it" }
        else -> when {
            source != null && destination != null -> "$source → $destination"
            destination != null -> "→ $destination"
            source != null -> "← $source"
            else -> null
        }
    }
}
