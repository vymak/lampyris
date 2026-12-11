package cz.vymak.lampyris.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.permissions.LocalMissingLocalNetworkPermission
import cz.vymak.lampyris.ui.permissions.LocalShowLocalNetworkPermission

/**
 * Loading placeholder that fills the available space: a centred progress indicator, or with [skeleton] a shimmering
 * list of [skeletonRows] placeholder rows (looks like a transaction list while it loads).
 */
@Composable
fun LoadingState(
    modifier: Modifier = Modifier,
    skeleton: Boolean = false,
    skeletonRows: Int = 8,
) {
    if (skeleton) {
        SkeletonList(modifier = modifier.fillMaxSize(), rows = skeletonRows)
    } else {
        val description = stringResource(R.string.common_loading)
        Box(
            modifier = modifier
                .fillMaxSize()
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
    }
}

/** A shimmering list of placeholder rows (round icon, two text lines, an amount). */
@Composable
fun SkeletonList(modifier: Modifier = Modifier, rows: Int = 8) {
    val progress = rememberShimmerProgress()
    val description = stringResource(R.string.common_loading)
    Column(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
    ) {
        repeat(rows) { index ->
            SkeletonRow(progress = progress, wide = index % 3 != 1)
        }
    }
}

/**
 * One shimmering block (e.g. for a card while its data loads). Give it a size with [modifier]. Several blocks on a
 * screen can share one [progress] from [rememberShimmerProgress] so they shimmer in sync.
 */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    progress: State<Float> = rememberShimmerProgress(),
) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.colorScheme.surfaceContainerLow
    Box(modifier = modifier.shimmer(progress, base, highlight, shape))
}

/** Animation progress (0..1, repeating) shared by shimmering skeleton blocks. */
@Composable
fun rememberShimmerProgress(): State<Float> {
    val transition = rememberInfiniteTransition(label = "shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerProgress",
    )
}

@Composable
private fun SkeletonRow(progress: State<Float>, wide: Boolean) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.colorScheme.surfaceContainerLow
    val line = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).shimmer(progress, base, highlight, CircleShape))
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(if (wide) 0.7f else 0.5f).height(14.dp).shimmer(progress, base, highlight, line))
            Box(Modifier.fillMaxWidth(if (wide) 0.45f else 0.6f).height(12.dp).shimmer(progress, base, highlight, line))
        }
        Spacer(Modifier.width(16.dp))
        Box(Modifier.width(72.dp).height(16.dp).shimmer(progress, base, highlight, line))
    }
}

private fun Modifier.shimmer(progress: State<Float>, base: Color, highlight: Color, shape: Shape): Modifier =
    this
        .clip(shape)
        .drawBehind {
            drawRect(base)
            val width = size.width.coerceAtLeast(1f)
            // The highlight sweeps from left (outside) to right (outside).
            val x = -width + 2f * width * progress.value
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, highlight.copy(alpha = 0.7f), Color.Transparent),
                    start = Offset(x, 0f),
                    end = Offset(x + width, size.height),
                ),
            )
        }

/**
 * Full-screen error with an illustration, a Czech title and message from [errorTitle]/[errorMessage] and a
 * "Zkusit znovu" button. When the error may be the missing Android 17 local network permission, a second button
 * opens the permission dialog again ([LocalShowLocalNetworkPermission]). Fills the available space; inside a
 * LazyColumn (pull-to-refresh) pass `Modifier.fillParentMaxSize()`.
 */
@Composable
fun ErrorState(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showPermission = LocalShowLocalNetworkPermission.current
        ?.takeIf { LocalMissingLocalNetworkPermission.current && mayBeLocalNetworkBlock(error) }
    MessageState(
        icon = errorIcon(error),
        iconContainerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
        title = errorTitle(error),
        message = errorMessage(error),
        modifier = modifier,
        action = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showPermission != null) {
                    Button(onClick = showPermission) {
                        Text(stringResource(R.string.perm_local_network_allow_access))
                    }
                }
                FilledTonalButton(
                    onClick = onRetry,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.common_retry))
                }
            }
        },
    )
}

/**
 * Empty content (no transactions, nothing found, ...) with a large tonal icon, a title, an optional message and an
 * optional [action] (e.g. a button "Přidat transakci"). Fills the available space; inside a LazyColumn pass
 * `Modifier.fillParentMaxSize()`.
 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    MessageState(
        icon = icon,
        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        title = title,
        message = message,
        modifier = modifier,
        action = action,
    )
}

@Composable
private fun MessageState(
    icon: ImageVector,
    iconContainerColor: Color,
    iconContentColor: Color,
    title: String,
    message: String?,
    modifier: Modifier,
    action: (@Composable () -> Unit)?,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircleIcon(
            icon = icon,
            contentDescription = null,
            size = 96.dp,
            containerColor = iconContainerColor,
            contentColor = iconContentColor,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(max = 480.dp)
                .semantics { heading() },
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 480.dp),
            )
        }
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            action()
        }
    }
}

/**
 * An icon centred in a tonal circle, used for avatars of accounts, transaction types and empty/error states.
 * The icon takes about 45 % of [size].
 */
@Composable
fun CircleIcon(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(size * 0.45f),
        )
    }
}
