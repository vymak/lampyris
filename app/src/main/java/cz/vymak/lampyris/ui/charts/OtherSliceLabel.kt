package cz.vymak.lampyris.ui.charts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R

/**
 * Whether the label of the slice that sums up the smallest items would clash with a real item's name, e.g. a
 * category the user called "Ostatní". Compared trimmed and case-insensitively.
 */
internal fun otherLabelClashes(plainLabel: String, realNames: List<String>): Boolean =
    realNames.any { it.trim().equals(plainLabel.trim(), ignoreCase = true) }

/**
 * Label of the aggregated "other" slice of a donut and its legend: "Ostatní", or "Ostatní dohromady" when one of
 * [realNames] (the names of the real slices) is already "Ostatní", so the legend never shows the same name twice.
 */
@Composable
fun otherSliceLabel(realNames: List<String>): String {
    val plain = stringResource(R.string.common_other)
    return if (otherLabelClashes(plain, realNames)) stringResource(R.string.charts_other_combined) else plain
}
