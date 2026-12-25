package cz.vymak.lampyris.ui.subscriptions

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.categoryColor
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.repeatFrequencyLabelRes
import cz.vymak.lampyris.ui.format.NBSP
import cz.vymak.lampyris.ui.format.currencySymbol
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatDateLong
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountLarge
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountMedium
import cz.vymak.lampyris.ui.theme.amountSmall
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabularNumbers
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

// ---------------------------------------------------------------------------------------------------------------
// Summary

/**
 * Totals of the period for the main currency (expected, paid with a progress bar, remaining, overdue warning) and
 * the normalised monthly cost of all active subscriptions; other currencies follow as compact lines.
 */
@Composable
internal fun SubscriptionsSummaryCard(summaries: List<SubscriptionsSummary>, modifier: Modifier = Modifier) {
    val main = summaries.firstOrNull() ?: return
    val finance = MaterialTheme.financeColors
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = stringResource(R.string.subs_summary_expected),
                style = MaterialTheme.typography.labelLarge,
                color = variant,
            )
            Spacer(Modifier.height(4.dp))
            MoneyText(
                amount = main.expected,
                currency = main.currency,
                style = MaterialTheme.typography.amountLarge,
            )
            val fraction = main.paidFraction
            if (fraction != null) {
                Spacer(Modifier.height(14.dp))
                BudgetProgressBar(
                    fraction = fraction,
                    overspent = false,
                    color = finance.income,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentDescription = stringResource(
                        R.string.subs_summary_progress_description,
                        formatPercent(floor(fraction * 100.0)),
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SummaryFigure(
                    label = stringResource(R.string.subs_summary_paid),
                    amount = main.paid,
                    currency = main.currency,
                    dotColor = finance.income,
                    modifier = Modifier.weight(1f),
                )
                SummaryFigure(
                    label = stringResource(R.string.subs_summary_remaining),
                    amount = main.remaining,
                    currency = main.currency,
                    dotColor = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f),
                )
            }
            if (main.overdueCount > 0) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = pluralStringResource(R.plurals.subs_overdue_count, main.overdueCount, main.overdueCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.subs_summary_monthly),
                        style = MaterialTheme.typography.labelLarge,
                        color = variant,
                    )
                    Text(
                        text = stringResource(
                            R.string.subs_summary_yearly,
                            moneyString(main.monthlyTotal.multiply(BigDecimal(12)), main.currency),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = variant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                MoneyText(
                    amount = main.monthlyTotal,
                    currency = main.currency,
                    style = MaterialTheme.typography.amountMedium,
                )
            }
            summaries.drop(1).forEach { other ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        R.string.subs_summary_other_currency,
                        other.currency.code,
                        moneyString(other.expected, other.currency),
                        moneyString(other.remaining, other.currency),
                        moneyString(other.monthlyTotal, other.currency),
                    ),
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = variant,
                )
            }
        }
    }
}

@Composable
private fun SummaryFigure(
    label: String,
    amount: BigDecimal,
    currency: Currency,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(2.dp))
        MoneyText(amount = amount, currency = currency, style = MaterialTheme.typography.amountListItem)
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Row

/**
 * One subscription: letter avatar, name, frequency with the next date, amount (or min–max range) and a status chip.
 * Tapping expands the payments of the period (each opens its transaction), further details and, with [onEdit], an
 * "Upravit" button.
 */
@Composable
internal fun SubscriptionCard(
    item: SubscriptionItem,
    expanded: Boolean,
    today: LocalDate,
    onToggle: () -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
) {
    val subscription = item.subscription
    val inactive = item.status == SubscriptionStatus.INACTIVE
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "subscriptionChevron")
    val actionLabel = stringResource(if (expanded) R.string.common_collapse else R.string.common_expand)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .clickable(onClickLabel = actionLabel, onClick = onToggle)
                .animateContentSize()
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LetterAvatar(name = subscription.name, muted = inactive)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = subscription.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle(item, today),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (item.status == SubscriptionStatus.OVERDUE) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    SubscriptionAmount(
                        subscription = subscription,
                        style = MaterialTheme.typography.amountListItem,
                        color = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    )
                    if (!inactive) {
                        Spacer(Modifier.height(6.dp))
                        StatusChip(status = item.status, dueSoon = isDueSoon(item, today))
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .graphicsLayer { rotationZ = rotation },
                )
            }
            if (expanded) {
                SubscriptionDetails(item = item, today = today, onOpenTransaction = onOpenTransaction, onEdit = onEdit)
            }
        }
    }
}

/** "Měsíčně · platba za 5 dní", "Měsíčně · splatné před 3 dny", "Ročně · další za 52 dní". */
@Composable
private fun subtitle(item: SubscriptionItem, today: LocalDate): String {
    val frequency = frequencyLabel(item.subscription)
    val next = item.nextDate ?: return frequency
    val relative = formatRelativeDays(next, today)
    val due = when (item.status) {
        SubscriptionStatus.OVERDUE -> stringResource(R.string.subs_due_overdue, relative)
        SubscriptionStatus.EXPECTED -> stringResource(R.string.subs_due_expected, relative)
        else -> stringResource(R.string.subs_due_next, relative)
    }
    return stringResource(R.string.subs_line, frequency, due)
}

/** Czech repeat frequency including skip, capitalised: "Měsíčně", "Každé 2 měsíce", "Každých 5 týdnů". */
@Composable
internal fun frequencyLabel(subscription: Subscription): String =
    frequencyLabel(subscription.repeatFrequency, subscription.skip)

/** [frequency] (API value) with [skip], capitalised, as in [frequencyLabel] of a subscription. */
@Composable
internal fun frequencyLabel(frequency: String, skip: Int): String {
    val text = when (val f = frequencyText(frequency, skip)) {
        is FrequencyText.Plain -> repeatFrequencyLabelRes(f.frequency)?.let { stringResource(it) } ?: f.frequency
        is FrequencyText.EveryDays -> pluralStringResource(R.plurals.subs_freq_every_days, f.count, f.count)
        is FrequencyText.EveryWeeks -> pluralStringResource(R.plurals.subs_freq_every_weeks, f.count, f.count)
        is FrequencyText.EveryMonths -> pluralStringResource(R.plurals.subs_freq_every_months, f.count, f.count)
        is FrequencyText.EveryYears -> pluralStringResource(R.plurals.subs_freq_every_years, f.count, f.count)
        is FrequencyText.Raw -> f.value
    }
    return text.replaceFirstChar { it.titlecase() }
}

@Composable
private fun LetterAvatar(name: String, muted: Boolean) {
    val accent = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else categoryColor(name)
    val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.titleMedium,
            color = accent,
        )
    }
}

/** The amount, or "449,00–520,00 Kč" when the minimum and maximum differ; masked while amounts are hidden. */
@Composable
private fun SubscriptionAmount(
    subscription: Subscription,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    if (subscription.amountMin.compareTo(subscription.amountMax) == 0) {
        MoneyText(
            amount = subscription.amountMax,
            currency = subscription.currency,
            style = style,
            color = color,
            modifier = modifier,
        )
        return
    }
    val hidden = LocalHideAmounts.current
    val hiddenDescription = stringResource(R.string.common_hidden_amount)
    Text(
        text = if (hidden) {
            formatMaskedMoney(subscription.currency)
        } else {
            formatAmountRange(subscription.amountMin, subscription.amountMax, subscription.currency)
        },
        style = style.tabularNumbers(),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (hidden) modifier.semantics { contentDescription = hiddenDescription } else modifier,
    )
}

/**
 * "449,00–520,00 Kč" (NBSP before the symbol, as [formatMoney] does). Where [formatMoney] puts the symbol first
 * (English "$449.00"), both ends carry it: "$449.00–$520.00".
 */
internal fun formatAmountRange(min: BigDecimal, max: BigDecimal, currency: Currency): String {
    val decimals = currency.decimals.coerceIn(0, 8)
    val symbol = currencySymbol(currency)
    if (formatMoney(BigDecimal.ONE, currency).startsWith(symbol)) {
        return formatMoney(min, currency) + "–" + formatMoney(max, currency)
    }
    return formatNumber(min, decimals) + "–" + formatNumber(max, decimals) + NBSP + symbol
}

private data class ChipStyle(val container: Color, val content: Color, val icon: ImageVector, val label: String)

/** Days ahead within which an expected payment gets the warning (amber) chip. */
private const val DUE_SOON_DAYS = 3L

/** An expected payment due today or within [DUE_SOON_DAYS] days. */
private fun isDueSoon(item: SubscriptionItem, today: LocalDate): Boolean {
    if (item.status != SubscriptionStatus.EXPECTED) return false
    val next = item.nextDate ?: return false
    return ChronoUnit.DAYS.between(today, next) in 0..DUE_SOON_DAYS
}

/** The status of the period; an expected payment that is [dueSoon] uses the warning colours instead of neutral ones. */
@Composable
private fun StatusChip(status: SubscriptionStatus, dueSoon: Boolean, modifier: Modifier = Modifier) {
    val finance = MaterialTheme.financeColors
    val scheme = MaterialTheme.colorScheme
    val style = when (status) {
        SubscriptionStatus.PAID -> ChipStyle(
            finance.incomeContainer,
            finance.onIncomeContainer,
            Icons.Rounded.Check,
            stringResource(R.string.subs_status_paid),
        )
        SubscriptionStatus.EXPECTED -> ChipStyle(
            if (dueSoon) finance.warningContainer else scheme.secondaryContainer,
            if (dueSoon) finance.onWarningContainer else scheme.onSecondaryContainer,
            Icons.Rounded.Schedule,
            stringResource(R.string.subs_status_expected),
        )
        SubscriptionStatus.OVERDUE -> ChipStyle(
            scheme.errorContainer,
            scheme.onErrorContainer,
            Icons.Rounded.PriorityHigh,
            stringResource(R.string.subs_status_overdue),
        )
        SubscriptionStatus.NOT_DUE -> ChipStyle(
            scheme.surfaceContainerHighest,
            scheme.onSurfaceVariant,
            Icons.Rounded.EventBusy,
            stringResource(R.string.subs_status_not_due),
        )
        SubscriptionStatus.INACTIVE -> ChipStyle(
            scheme.surfaceContainerHighest,
            scheme.onSurfaceVariant,
            Icons.Rounded.EventBusy,
            stringResource(R.string.common_inactive),
        )
    }
    Surface(
        shape = CircleShape,
        color = style.container,
        contentColor = style.content,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = style.icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(text = style.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Expanded details

@Composable
private fun SubscriptionDetails(
    item: SubscriptionItem,
    today: LocalDate,
    onOpenTransaction: (transactionId: String) -> Unit,
    onEdit: (() -> Unit)?,
) {
    val subscription = item.subscription
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = Modifier.padding(top = 12.dp, end = 4.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))

        // Paid a few days before or after the period: such a payment is shown too, or "paid" would have no reason.
        val payments = (item.paidDates + item.paidAround).sortedBy { it.date }
        if (payments.isNotEmpty()) {
            DetailsHeader(stringResource(if (item.paidAround.isEmpty()) R.string.subs_paid_header else R.string.subs_status_paid))
            payments.forEach { paid -> PaidDateRow(paid = paid, onOpenTransaction = onOpenTransaction) }
        }
        if (item.unpaidDates.isNotEmpty()) {
            DetailsHeader(stringResource(R.string.subs_expected_header))
            item.unpaidDates.forEach { date -> ExpectedDateRow(date = date, today = today) }
        }
        if (payments.isEmpty() && item.unpaidDates.isEmpty() && item.status != SubscriptionStatus.INACTIVE) {
            Text(
                text = stringResource(R.string.subs_nothing_in_period),
                style = MaterialTheme.typography.bodyMedium,
                color = variant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        Spacer(Modifier.height(4.dp))
        FactRow(label = stringResource(R.string.subs_detail_frequency), value = frequencyLabel(subscription))
        val next = item.nextDate
        if (next != null && item.unpaidDates.isEmpty()) {
            FactRow(
                label = stringResource(R.string.subs_detail_next),
                value = formatDate(next) + " · " + formatRelativeDays(next, today),
            )
        }
        if (item.hasRange) {
            FactRow(
                label = stringResource(R.string.subs_detail_average),
                value = moneyString(item.averageAmount, subscription.currency),
            )
        }
        val monthly = item.monthlyCost
        if (monthly != null && frequencyText(subscription.repeatFrequency, subscription.skip) != FrequencyText.Plain("monthly")) {
            FactRow(
                label = stringResource(R.string.subs_detail_monthly),
                value = moneyString(monthly, subscription.currency),
            )
        }
        subscription.endDate?.let { end ->
            FactRow(label = stringResource(R.string.subs_detail_end), value = formatDate(end))
        }
        val notes = subscription.notes
        if (!notes.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Notes,
                    contentDescription = stringResource(R.string.common_notes),
                    tint = variant,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(text = notes, style = MaterialTheme.typography.bodyMedium, color = variant)
            }
        }
        if (onEdit != null) {
            val editDescription = stringResource(R.string.subs_edit_description, subscription.name)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onEdit,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    modifier = Modifier.semantics { contentDescription = editDescription },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.common_edit))
                }
            }
        }
    }
}

@Composable
private fun DetailsHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun PaidDateRow(paid: PaidDate, onOpenTransaction: (transactionId: String) -> Unit) {
    val groupId = paid.transactionGroupId
    val openLabel = stringResource(R.string.subs_open_transaction)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .then(
                if (groupId != null) {
                    Modifier.clickable(onClickLabel = openLabel) { onOpenTransaction(groupId) }
                } else {
                    Modifier
                },
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.financeColors.income,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = formatDateLong(paid.date),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (groupId != null) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpectedDateRow(date: LocalDate, today: LocalDate) {
    val overdue = date.isBefore(today)
    val color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (overdue) Icons.Rounded.ErrorOutline else Icons.Rounded.Schedule,
            contentDescription = null,
            tint = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = formatDateLong(date),
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatRelativeDays(date, today),
            style = MaterialTheme.typography.bodySmall,
            color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FactRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.amountSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Preview(name = "Řádek pravidelné platby", showBackground = true)
@Composable
private fun SubscriptionCardPreview() {
    LampyrisTheme(dynamicColor = false) {
        val period = Period.thisMonth(SubscriptionsPreviewToday)
        val data = buildSubscriptionsData(subscriptionsPreviewData(), period, SubscriptionsPreviewToday, null)
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SubscriptionsSummaryCard(data.summaries)
            data.active.forEachIndexed { index, item ->
                SubscriptionCard(
                    item = item,
                    expanded = index == 1,
                    today = SubscriptionsPreviewToday,
                    onToggle = {},
                    onOpenTransaction = {},
                    onEdit = {},
                )
            }
            data.inactive.forEach { item ->
                SubscriptionCard(
                    item = item,
                    expanded = false,
                    today = SubscriptionsPreviewToday,
                    onToggle = {},
                    onOpenTransaction = {},
                    modifier = Modifier.alpha(0.9f),
                )
            }
        }
    }
}
