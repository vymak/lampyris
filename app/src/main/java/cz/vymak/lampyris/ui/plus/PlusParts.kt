package cz.vymak.lampyris.ui.plus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Whether Lampyris Plus is open here; null until it is read from the device (show neither the details nor an offer). */
@Composable
internal fun rememberPlusAccess(): PlusAccess? {
    val flow: Flow<PlusAccess> = LocalAppContainer.current.plusAccess
    val access by remember(flow) {
        flow.map<PlusAccess, PlusAccess?> { it }.catch { emit(PlusAccess.LOCKED) }
    }.collectAsStateWithLifecycle(initialValue = null)
    return access
}

/** The filled "PLUS": this user owns Lampyris Plus. Never an advertisement: others see nothing in its place. */
@Composable
internal fun PlusBadge(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.plus_title)
    Surface(
        modifier = modifier.clearAndSetSemantics { contentDescription = label },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondary,
        contentColor = MaterialTheme.colorScheme.onSecondary,
    ) {
        Text(
            text = stringResource(R.string.plus_badge),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** The outlined "Plus": this function belongs to Lampyris Plus. */
@Composable
internal fun PlusLabel(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.plus_title)
    Surface(
        modifier = modifier.clearAndSetSemantics { contentDescription = label },
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Text(
            text = stringResource(R.string.plus_label),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/**
 * What Lampyris Plus adds to a free screen: shown only below a true result. Grey bars stand for the details, which are
 * not rendered at all, so neither a screenshot nor a screen reader can reveal them. The price is on the Plus screen.
 */
@Composable
internal fun PlusOfferCard(title: String, text: String, onOpenPlus: () -> Unit, modifier: Modifier = Modifier) {
    InsightCard(title = title, modifier = modifier) {
        PlusLabel()
        Placeholders()
        Text(text, style = MaterialTheme.typography.bodyMedium)
        FilledTonalButton(onClick = onOpenPlus) { Text(stringResource(R.string.plus_offer_action)) }
    }
}

/** Widths of the bars, always the same: they say nothing about the data. */
private val BarWidths = listOf(0.55f to 72.dp, 0.4f to 56.dp, 0.65f to 64.dp)

@Composable
private fun Placeholders() {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier = Modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BarWidths.forEach { (name, amount) ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Bar(Modifier.fillMaxWidth(name), color)
                Bar(Modifier.width(amount), color)
            }
        }
    }
}

@Composable
private fun Bar(modifier: Modifier, color: Color) {
    Box(
        modifier
            .height(12.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Preview
@Composable
private fun PlusPartsPreview() {
    LampyrisTheme {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlusBadge()
            PlusLabel()
            PlusOfferCard(title = "Which payments they are", text = "Plus shows each payment.", onOpenPlus = {})
        }
    }
}
