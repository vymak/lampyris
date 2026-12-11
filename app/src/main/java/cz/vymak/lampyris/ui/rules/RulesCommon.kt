package cz.vymak.lampyris.ui.rules

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.ui.common.LoadState

/** Gap between the rows of one grouped list section. */
internal val RulesRowGap = 3.dp

/** Shape of row [index] of [count] in a grouped list: large outer corners, small corners between rows. */
internal fun rulesGroupedShape(index: Int, count: Int): Shape {
    val large = 24.dp
    val small = 6.dp
    val top = if (index == 0) large else small
    val bottom = if (index == count - 1) large else small
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The Scaffold's [padding] except the bottom, which lists add to their content padding (edge to edge). */
internal fun Modifier.rulesPaddingExceptBottom(padding: PaddingValues, layoutDirection: LayoutDirection): Modifier =
    this.padding(
        start = padding.calculateStartPadding(layoutDirection),
        top = padding.calculateTopPadding(),
        end = padding.calculateEndPadding(layoutDirection),
    )

/** Identity of the kind of a [LoadState], for animating between loading, error and content only. */
internal val LoadState<*>.rulesKind: Int
    get() = when (this) {
        is LoadState.Loading -> 0
        is LoadState.Error -> 1
        is LoadState.Success -> 2
    }

/** Replaces the current snackbar with [message]. */
internal suspend fun SnackbarHostState.showRulesMessage(message: String, long: Boolean = false) {
    currentSnackbarData?.dismiss()
    showSnackbar(
        message = message,
        withDismissAction = long,
        duration = if (long) SnackbarDuration.Long else SnackbarDuration.Short,
    )
}

/**
 * Runs [block]; coroutine cancellation is rethrown, any other exception (normally a [FireflyException]) becomes a
 * failure to show.
 */
internal inline fun <T> rulesCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
