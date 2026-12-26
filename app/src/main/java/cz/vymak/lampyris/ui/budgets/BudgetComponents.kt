package cz.vymak.lampyris.ui.budgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.components.stableColorIndex
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.NBSP
import java.math.BigDecimal

/*
 * Small building blocks shared by the budget screens. The category screens (ui/categories) reuse them too, so they
 * look and behave the same; keep them feature-neutral.
 */

/** Gap between the rows of a grouped list. */
internal val GroupGap = 3.dp

/**
 * Shape of row [index] of [count] in a grouped list: large outer corners for the first and the last row, small
 * corners between rows (Material 3 expressive list style).
 */
internal fun groupedShape(index: Int, count: Int): Shape {
    val large = 24.dp
    val small = 6.dp
    val top = if (index == 0) large else small
    val bottom = if (index == count - 1) large else small
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * Applies the Scaffold's [padding] except the bottom, which lists add to their content padding instead (so they
 * scroll behind the navigation bar, edge to edge).
 */
internal fun Modifier.paddingExceptBottom(padding: PaddingValues, layoutDirection: LayoutDirection): Modifier =
    this.padding(
        start = padding.calculateStartPadding(layoutDirection),
        top = padding.calculateTopPadding(),
        end = padding.calculateEndPadding(layoutDirection),
    )

/** Identity of the kind of a [LoadState], for animating between loading, error and content only. */
internal val LoadState<*>.kind: Int
    get() = when (this) {
        is LoadState.Loading -> 0
        is LoadState.Error -> 1
        is LoadState.Success -> 2
    }

/** A thin indeterminate progress bar under the period selector while another period loads. */
@Composable
internal fun UpdatingIndicator(visible: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().height(4.dp)) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
    }
}

/** Shows [error] once in a snackbar, then calls [onShown]. */
@Composable
internal fun TransientErrorEffect(error: Throwable?, snackbarHostState: SnackbarHostState, onShown: () -> Unit) {
    if (error == null) return
    val message = errorMessage(error)
    val currentOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(error) {
        snackbarHostState.showSnackbar(message)
        currentOnShown()
    }
}

/** Calls [onLoadMore] when the list is a few items from its end and more can be loaded. */
@Composable
internal fun LoadMoreEffect(listState: LazyListState, canLoadMore: Boolean, onLoadMore: () -> Unit) {
    val nearEnd by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index
            last != null && last >= info.totalItemsCount - 5
        }
    }
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(nearEnd, canLoadMore) {
        if (nearEnd && canLoadMore) currentOnLoadMore()
    }
}

/** Footer of a paged list: a progress indicator while loading, or an error with a retry button. */
@Composable
internal fun PagingFooter(loading: Boolean, error: Throwable?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        } else if (error != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.budgets_load_more_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.common_retry))
                }
            }
        }
    }
}

/**
 * "Zbývá 21 dní, tj. 476 Kč na den" in a tonal pill (or "Limit je vyčerpaný…" when nothing is left), without the days when
 * the budgets do not have the same ones ([spreadLeft]). Shown only while the period contains today.
 */
@Composable
internal fun DaysLeftChip(daysLeft: Long?, perDay: BigDecimal?, currency: Currency, modifier: Modifier = Modifier) {
    val count = daysLeft?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
    val text = when {
        count == null -> stringResource(R.string.budgets_per_day, moneyString(perDay ?: return, currency))
        count <= 0 -> return
        perDay != null -> pluralStringResource(R.plurals.budgets_days_left_per_day, count, count, moneyString(perDay, currency))
        else -> pluralStringResource(R.plurals.budgets_days_left_exhausted, count, count)
    }
    val content = LocalContentColor.current
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = content.copy(alpha = 0.08f),
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text = text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Why [remaining] is not [limit] minus [spent]: some of the limits are over (see [BudgetRow]). Nothing when it is. */
@Composable
internal fun LeftNote(limit: BigDecimal, spent: BigDecimal, remaining: BigDecimal, color: Color, modifier: Modifier = Modifier) {
    if (limit.subtract(spent).compareTo(remaining) == 0) return
    Text(
        text = stringResource(R.string.budgets_left_running),
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = modifier.padding(top = 12.dp),
    )
}

/** "Období limitu: 2026" beside the figures of limits for another period than the one shown ([BudgetRow.limitPeriod]). */
@Composable
internal fun LimitPeriodText(period: Period, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = stringResource(R.string.budgets_limit_period, period.label),
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = modifier,
    )
}

/** "Další měny: 50,00 € · 12,00 $" for spending outside the main currency; nothing when there is none. */
@Composable
internal fun OtherCurrenciesText(items: List<Money>, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    if (items.isEmpty()) return
    val parts = items.map { moneyString(it.amount, it.currency) }
    Text(
        text = stringResource(R.string.budgets_other_currencies, parts.joinToString(" · ")),
        style = MaterialTheme.typography.bodySmall,
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color,
        modifier = modifier,
    )
}

/**
 * Distinct colours for chart slices: each name gets its stable palette slot ([stableColorIndex], the same as
 * `categoryColor`) unless an earlier slice took it, then the next free slot. The "Ostatní" slices get [otherColor].
 */
internal fun assignSliceColors(names: List<String>, isOther: List<Boolean>, palette: List<Color>, otherColor: Color): List<Color> {
    val used = HashSet<Int>()
    return names.mapIndexed { i, name ->
        if (isOther.getOrElse(i) { false } || palette.isEmpty()) {
            otherColor
        } else {
            var index = stableColorIndex(name, palette.size)
            var tries = 0
            while (index in used && tries < palette.size) {
                index = (index + 1) % palette.size
                tries++
            }
            used += index
            palette[index]
        }
    }
}

/** Y axis labels of money charts ("12,5 tis."); empty while amounts are hidden. */
@Composable
internal fun rememberAxisFormatter(): (Double) -> String {
    val hidden = LocalHideAmounts.current
    return remember(hidden) {
        val format: (Double) -> String = if (hidden) {
            { _ -> "" }
        } else {
            { value -> formatMoneyCompact(value) }
        }
        format
    }
}

/** Full money text for chart tooltips; masked while amounts are hidden. */
@Composable
internal fun rememberTooltipFormatter(currency: Currency): (Double) -> String {
    val hidden = LocalHideAmounts.current
    return remember(hidden, currency) {
        val format: (Double) -> String = if (hidden) {
            { _ -> formatMaskedMoney(currency) }
        } else {
            { value -> if (value.isFinite()) formatMoney(BigDecimal.valueOf(value), currency) else "–" }
        }
        format
    }
}

/** Compact amount for the hole of a donut ("12,5 tis.", "125 tis. Kč" with [currency]); masked while amounts are hidden. */
@Composable
internal fun compactAmountText(amount: BigDecimal, currency: Currency? = null): String =
    if (LocalHideAmounts.current) formatMaskedMoney(currency) else formatMoneyCompact(amount, currency)

/** A share 0..1 as "23 %"; a positive share below half a percent reads "< 1 %". */
internal fun formatShare(share: Float): String =
    if (share > 0f && share < 0.005f) "<$NBSP${formatPercent(1.0)}" else formatPercent(share * 100.0)
