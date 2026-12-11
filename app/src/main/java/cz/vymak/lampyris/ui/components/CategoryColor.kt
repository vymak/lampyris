package cz.vymak.lampyris.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import cz.vymak.lampyris.ui.theme.chartPalette

/**
 * A stable colour for a category (or budget, tag, account) name: the same name always gets the same slot of
 * [chartPalette], independent of list order, so a category keeps its colour across screens and filters.
 */
@Composable
@ReadOnlyComposable
fun categoryColor(name: String): Color {
    val palette = chartPalette()
    return palette[stableColorIndex(name, palette.size)]
}

/**
 * Deterministic index in 0 until [size] for [key] (FNV-1a hash of the trimmed, lower-cased key), the same on every
 * device and run.
 */
fun stableColorIndex(key: String, size: Int): Int {
    require(size > 0) { "size must be positive" }
    var hash = 0x811C9DC5.toInt()
    for (char in key.trim().lowercase()) {
        hash = hash xor char.code
        hash *= 0x01000193
    }
    return ((hash.toLong() and 0xFFFFFFFFL) % size).toInt()
}
