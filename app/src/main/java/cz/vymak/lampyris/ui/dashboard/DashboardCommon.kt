package cz.vymak.lampyris.ui.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.SkeletonBlock
import cz.vymak.lampyris.ui.components.errorIcon
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.errorTitle
import cz.vymak.lampyris.ui.components.rememberShimmerProgress

/** Horizontal margin of dashboard cards. */
internal val DashboardHorizontalPadding: Dp = 16.dp

/**
 * A dashboard section container: full width (minus the page margin), large rounded shape on surfaceContainerLow.
 * Size changes between loading and data are animated by [SectionContent] inside it.
 */
@Composable
internal fun DashboardCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DashboardHorizontalPadding),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Cross-fades between the loading, error and data states of one section and animates the size change. Data updates
 * within the success state are not animated (only a change of the kind of state is).
 */
@Composable
internal fun <T> SectionContent(
    state: LoadState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loading: @Composable () -> Unit,
    error: @Composable (Throwable) -> Unit = { SectionError(error = it, onRetry = onRetry) },
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        modifier = modifier,
        transitionSpec = { fadeIn(tween(durationMillis = 220)) togetherWith fadeOut(tween(durationMillis = 120)) },
        contentKey = { it.kind },
        label = "dashboardSection",
    ) { target ->
        when (target) {
            is LoadState.Loading -> loading()
            is LoadState.Error -> error(target.error)
            is LoadState.Success -> content(target.data)
        }
    }
}

private val LoadState<*>.kind: Int
    get() = when (this) {
        is LoadState.Loading -> 0
        is LoadState.Error -> 1
        is LoadState.Success -> 2
    }

/** Compact error of one section: icon, Czech title and message, and a "Zkusit znovu" button. */
@Composable
internal fun SectionError(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                icon = errorIcon(error),
                contentDescription = null,
                size = 40.dp,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = errorTitle(error),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = errorMessage(error),
                    style = MaterialTheme.typography.bodySmall,
                    color = textColor,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TextButton(
            onClick = onRetry,
            modifier = Modifier.align(Alignment.End),
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                modifier = Modifier.padding(end = ButtonDefaults.IconSpacing),
            )
            Text(stringResource(R.string.common_retry))
        }
    }
}

/** A short inline message of a section (empty data) with a tonal icon. */
@Composable
internal fun SectionMessage(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIcon(icon = icon, contentDescription = null, size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/** One shimmering text-like line. */
@Composable
internal fun SkeletonLine(
    width: Dp,
    height: Dp,
    progress: State<Float>,
    modifier: Modifier = Modifier,
) {
    SkeletonBlock(
        modifier = modifier
            .width(width)
            .height(height),
        shape = RoundedCornerShape(6.dp),
        progress = progress,
    )
}

/** Shimmering rows (title, bar, caption) used while a list-like card loads. */
@Composable
internal fun SkeletonRows(rows: Int, modifier: Modifier = Modifier) {
    val progress = rememberShimmerProgress()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        repeat(rows) { index ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonLine(width = if (index % 2 == 0) 140.dp else 110.dp, height = 14.dp, progress = progress)
                SkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                    shape = RoundedCornerShape(5.dp),
                    progress = progress,
                )
                SkeletonLine(width = 180.dp, height = 12.dp, progress = progress)
            }
        }
    }
}

/** The same money rounded to whole units (e.g. "12 346 Kč"), for tight tiles. */
internal fun Money.wholeUnits(): Money = Money(amount, currency.wholeUnits())

internal fun Currency.wholeUnits(): Currency = if (decimals == 0) this else copy(decimals = 0)
