package cz.vymak.lampyris.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.ui.budgets.formatShare
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.SectionHeader
import cz.vymak.lampyris.ui.components.SkeletonList
import cz.vymak.lampyris.ui.insights.InsightRow
import cz.vymak.lampyris.ui.insights.InsightRowKind
import cz.vymak.lampyris.ui.insights.InsightsMode
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.tabular

/**
 * "Top obchodníci": the five largest expense accounts of this month with their share of all merchants' expenses.
 * A row opens its account ([onOpenAccount]); "Vše" opens the statistics screen ([onOpenInsights]).
 */
@Composable
internal fun TopMerchantsSection(
    state: LoadState<TopMerchants?>,
    onOpenAccount: (accountId: String) -> Unit,
    onOpenInsights: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.dashboard_top_merchants_title),
            actionLabel = stringResource(R.string.common_all),
            onAction = onOpenInsights,
        )
        DashboardCard(contentPadding = PaddingValues(vertical = 8.dp)) {
            SectionContent(
                state = state,
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
                loading = { SkeletonList(rows = 3) },
                error = { error -> SectionError(error = error, onRetry = onRetry, modifier = Modifier.padding(16.dp)) },
            ) { data ->
                if (data == null) {
                    SectionMessage(
                        icon = Icons.Rounded.Storefront,
                        text = stringResource(R.string.dashboard_top_merchants_empty),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                } else {
                    Column {
                        data.rows.forEachIndexed { index, row ->
                            key(row.id ?: "n$index") {
                                TopMerchantRow(
                                    rank = index + 1,
                                    row = row,
                                    currency = data.currency,
                                    onClick = if (row.opensAccount(InsightsMode.MERCHANTS)) {
                                        { row.id?.let(onOpenAccount) }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        if (data.more > 0) {
                            Text(
                                text = pluralStringResource(R.plurals.dashboard_top_merchants_more, data.more, data.more),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                            )
                        }
                        if (data.omittedCurrencies.isNotEmpty()) {
                            OmittedCurrenciesNote(
                                currencyCode = data.currency.code.ifBlank { data.currency.symbol },
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Rank badge, name, a bar of the share of all merchants with the percentage, and the amount. */
@Composable
private fun TopMerchantRow(rank: Int, row: InsightRow, currency: Currency, onClick: (() -> Unit)?) {
    val name = when (row.kind) {
        InsightRowKind.CASH -> stringResource(R.string.insights_cash_account)
        else -> row.name.ifBlank { stringResource(R.string.common_unknown) }
    }
    ListItem(
        modifier = if (onClick != null) {
            Modifier.clickable(onClickLabel = stringResource(R.string.common_open_detail), onClick = onClick)
        } else {
            Modifier
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { RankBadge(rank = rank, cash = row.kind == InsightRowKind.CASH) },
        // Same layout as the list on the statistics screen: the amount next to the name, and the bar with the
        // percentage below across the full width, so every row's bar and percentage line up whatever the amount.
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                MoneyText(amount = row.amount, currency = currency, style = MaterialTheme.typography.amountListItem)
            }
        },
        supportingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 6.dp),
            ) {
                MerchantShareBar(share = row.share, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(
                    text = formatShare(row.share),
                    style = MaterialTheme.typography.labelMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.widthIn(min = 40.dp),
                )
            }
        },
    )
}

/** The rank in a tonal circle (a wallet for the cash account); decorative, the order is read from the list. */
@Composable
private fun RankBadge(rank: Int, cash: Boolean) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        if (cash) {
            Icon(
                imageVector = Icons.Rounded.Payments,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp),
            )
        } else {
            Text(
                text = rank.toString(),
                style = MaterialTheme.typography.titleSmall.tabular,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** Thin rounded bar filled to [share] (0..1) in the primary colour. */
@Composable
private fun MerchantShareBar(share: Float, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(targetValue = share.coerceIn(0f, 1f), label = "merchantShare")
    Box(
        modifier = modifier
            .height(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
