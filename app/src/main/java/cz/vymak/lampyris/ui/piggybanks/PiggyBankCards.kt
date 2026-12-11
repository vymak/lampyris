package cz.vymak.lampyris.ui.piggybanks

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.charts.ProgressRing
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.amountSmall
import cz.vymak.lampyris.ui.theme.financeColors
import cz.vymak.lampyris.ui.theme.tabular
import java.time.LocalDate
import kotlin.math.floor

/** Hero card with the total saved and the progress towards all targets (one currency). */
@Composable
internal fun PiggyBanksSummaryCard(summary: PiggyBanksSummary, modifier: Modifier = Modifier) {
    HeroCard(modifier = modifier.fillMaxWidth()) {
        val secondary = LocalContentColor.current.copy(alpha = 0.78f)
        Text(
            text = stringResource(R.string.piggy_summary_saved),
            style = MaterialTheme.typography.titleSmall,
            color = secondary,
        )
        Spacer(Modifier.height(4.dp))
        MoneyText(
            amount = summary.saved,
            currency = summary.currency,
            style = MaterialTheme.typography.amountHero,
        )
        val fraction = summary.fraction
        val savedTowards = summary.savedTowardsTargets
        val targetTotal = summary.targetTotal
        if (fraction != null && savedTowards != null && targetTotal != null) {
            val percentText = formatPercent(floor(fraction * 100.0))
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.piggy_summary_goals),
                    style = MaterialTheme.typography.labelLarge,
                    color = secondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = percentText,
                    style = MaterialTheme.typography.labelLarge.tabular,
                )
            }
            Spacer(Modifier.height(8.dp))
            BudgetProgressBar(
                fraction = fraction,
                overspent = false,
                color = MaterialTheme.colorScheme.primary,
                trackColor = LocalContentColor.current.copy(alpha = 0.14f),
                contentDescription = stringResource(R.string.piggy_summary_progress_description, percentText),
            )
            Spacer(Modifier.height(8.dp))
            FlowRow {
                MoneyText(
                    amount = savedTowards,
                    currency = summary.currency,
                    style = MaterialTheme.typography.amountSmall,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(
                    text = " " + stringResource(R.string.piggy_amount_of) + " ",
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondary,
                    modifier = Modifier.alignByBaseline(),
                )
                MoneyText(
                    amount = targetTotal,
                    currency = summary.currency,
                    style = MaterialTheme.typography.amountSmall,
                    color = secondary,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        val countText = pluralStringResource(R.plurals.piggy_count, summary.count, summary.count)
        // "3 pokladničky · 2 s cílem": the goal progress above counts only the piggy banks with a target.
        val withTargetText = if (fraction != null && summary.withTargetCount < summary.count) {
            pluralStringResource(R.plurals.piggy_summary_with_target, summary.withTargetCount, summary.withTargetCount)
        } else {
            null
        }
        val reachedText = if (summary.reachedCount > 0) {
            pluralStringResource(R.plurals.piggy_reached_count, summary.reachedCount, summary.reachedCount)
        } else {
            null
        }
        Text(
            text = listOfNotNull(countText, withTargetText, reachedText).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = secondary,
        )
        if (summary.hasOtherCurrencies) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.piggy_summary_other_currencies),
                style = MaterialTheme.typography.bodySmall,
                color = secondary,
            )
        }
    }
}

/**
 * One piggy bank: progress ring (or a savings icon without a target), name, saved of target, target date with the
 * monthly amount needed, linked accounts, notes and the add/withdraw actions (only those that can succeed). With
 * [onEdit] the header gets an edit button.
 */
@Composable
internal fun PiggyBankCard(
    item: PiggyBankUi,
    today: LocalDate,
    onAdd: () -> Unit,
    onWithdraw: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
) {
    val piggy = item.piggyBank
    val currency = piggy.currency
    val target = piggy.targetAmount?.takeIf { it.signum() > 0 }
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier
                .animateContentSize()
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PiggyProgressIndicator(item)
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = piggy.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    if (target != null) {
                        FlowRow {
                            MoneyText(
                                amount = piggy.currentAmount,
                                currency = currency,
                                style = MaterialTheme.typography.amountListItem,
                                color = if (item.reached) reachedGoalColor() else Color.Unspecified,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Text(
                                text = " " + stringResource(R.string.piggy_amount_of) + " ",
                                style = MaterialTheme.typography.bodyMedium,
                                color = variant,
                                modifier = Modifier.alignByBaseline(),
                            )
                            MoneyText(
                                amount = target,
                                currency = currency,
                                style = MaterialTheme.typography.amountSmall,
                                color = variant,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                    } else {
                        MoneyText(
                            amount = piggy.currentAmount,
                            currency = currency,
                            style = MaterialTheme.typography.amountListItem,
                        )
                        Text(
                            text = stringResource(R.string.piggy_no_target),
                            style = MaterialTheme.typography.bodySmall,
                            color = variant,
                        )
                    }
                    if (item.reached) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Celebration,
                                contentDescription = null,
                                tint = reachedGoalColor(),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.piggy_goal_reached),
                                style = MaterialTheme.typography.labelLarge,
                                color = reachedGoalColor(),
                            )
                        }
                    }
                }
                if (onEdit != null) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .align(Alignment.Top)
                            .offset(x = 8.dp, y = (-8).dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.piggy_edit_description, piggy.name),
                            tint = variant,
                        )
                    }
                }
            }

            PiggyBankDetails(item = item, today = today, currency = currency)

            if (item.canAdd || item.canWithdraw) {
                Spacer(Modifier.height(16.dp))
                PiggyBankActions(item = item, onAdd = onAdd, onWithdraw = onWithdraw)
            }
        }
    }
}

@Composable
private fun PiggyProgressIndicator(item: PiggyBankUi) {
    val fraction = item.fraction
    if (fraction == null) {
        CircleIcon(
            icon = Icons.Rounded.Savings,
            contentDescription = null,
            size = 64.dp,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        return
    }
    val scheme = MaterialTheme.colorScheme
    ProgressRing(
        fraction = fraction,
        size = 64.dp,
        stroke = 7.dp,
        color = if (item.reached) reachedGoalColor() else scheme.primary,
        trackColor = if (item.reached) scheme.tertiaryContainer else scheme.surfaceContainerHighest,
        contentDescription = if (item.reached) stringResource(R.string.piggy_goal_reached) else null,
    ) {
        if (item.reached) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = reachedGoalColor(),
                modifier = Modifier.size(28.dp),
            )
        } else {
            Text(
                text = formatPercent((item.percent ?: 0).toDouble()),
                style = MaterialTheme.typography.labelLarge.tabular,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

@Composable
private fun PiggyBankDetails(item: PiggyBankUi, today: LocalDate, currency: Currency) {
    val piggy = item.piggyBank
    val variant = MaterialTheme.colorScheme.onSurfaceVariant
    val lines = mutableListOf<@Composable () -> Unit>()

    val targetDate = piggy.targetDate
    if (targetDate != null && !item.reached && item.fraction != null) {
        lines += {
            DetailLine(
                icon = Icons.Rounded.Event,
                text = stringResource(R.string.piggy_target_date, formatDate(targetDate), formatRelativeDays(targetDate, today)),
                color = if (item.targetDatePassed) MaterialTheme.financeColors.warning else variant,
            )
        }
    }
    val monthly = item.monthlyNeeded
    val left = item.leftToSave
    if (monthly != null) {
        lines += {
            DetailLine(
                icon = Icons.AutoMirrored.Rounded.TrendingUp,
                text = stringResource(R.string.piggy_save_monthly, moneyString(monthly, currency)),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    } else if (left != null && left.signum() > 0) {
        lines += {
            DetailLine(
                icon = Icons.Rounded.Flag,
                text = stringResource(R.string.piggy_left_to_save, moneyString(left, currency)),
                color = variant,
            )
        }
    }
    val accounts = piggy.accounts
    if (accounts.size == 1) {
        lines += {
            DetailLine(icon = Icons.Rounded.AccountBalance, text = accounts.first().accountName, color = variant)
        }
    } else if (accounts.size > 1) {
        lines += {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalance,
                    contentDescription = null,
                    tint = variant,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    accounts.forEach { account ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = account.accountName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = variant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            MoneyText(
                                amount = account.currentAmount,
                                currency = currency,
                                style = MaterialTheme.typography.amountSmall,
                                color = variant,
                            )
                        }
                    }
                }
            }
        }
    }
    val notes = piggy.notes
    if (!notes.isNullOrBlank()) {
        lines += {
            DetailLine(icon = Icons.AutoMirrored.Rounded.Notes, text = notes, color = variant, maxLines = 3)
        }
    }

    if (lines.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lines.forEach { it() }
        }
    }
}

@Composable
private fun DetailLine(icon: ImageVector, text: String, color: Color, maxLines: Int = 2) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PiggyBankActions(item: PiggyBankUi, onAdd: () -> Unit, onWithdraw: () -> Unit) {
    val name = item.piggyBank.name
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (item.canWithdraw) {
            val description = stringResource(R.string.piggy_withdraw_description, name)
            OutlinedButton(
                onClick = onWithdraw,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.piggy_withdraw))
            }
        }
        if (item.canAdd) {
            val description = stringResource(R.string.piggy_add_description, name)
            FilledTonalButton(
                onClick = onAdd,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.common_add))
            }
        }
    }
}

@Preview(name = "Karta pokladničky", showBackground = true)
@Composable
private fun PiggyBankCardPreview() {
    LampyrisTheme(dynamicColor = false) {
        val data = buildPiggyBanksData(piggyBankPreviewData(), null, PiggyPreviewToday)
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            data.summary?.let { PiggyBanksSummaryCard(it) }
            data.sections.flatMap { it.items }.forEach { item ->
                PiggyBankCard(item = item, today = PiggyPreviewToday, onAdd = {}, onWithdraw = {}, onEdit = {})
            }
        }
    }
}

/**
 * Colour of a reached goal (amount, "Cíl splněn", icon, ring). The brand dark tertiary Electric Teal #00888B is for
 * graphics only (3.8:1 as text on cards, 2.3:1 on its container), so dark themes use the lighter tertiaryFixedDim
 * (brand #4FD2D6: 8.8:1 on cards, 5.5:1 on tertiaryContainer); light themes keep tertiary.
 */
@Composable
@ReadOnlyComposable
private fun reachedGoalColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (MaterialTheme.financeColors.isDark) scheme.tertiaryFixedDim else scheme.tertiary
}
