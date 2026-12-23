package cz.vymak.lampyris.ui.plus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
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
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/** Whether Lampyris Plus is open here; null until it is read from the device (show neither the details nor an offer). */
@Composable
internal fun rememberPlusAccess(): PlusAccess? {
    val access by plusSource().access.collectAsStateWithLifecycle()
    return access
}

/** The filled "PLUS": this user owns Lampyris Plus. Never an advertisement: others see nothing in its place. */
@Composable
internal fun PlusBadge(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.plus_owned_title)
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
    val label = stringResource(R.string.plus_label_description)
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
internal fun PlusOfferCard(title: String, text: String, offers: PlusOffers, modifier: Modifier = Modifier) {
    InsightCard(title = title, modifier = modifier) {
        PlusLabel()
        Placeholders()
        Text(text, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = offers.onOpenPlus) { Text(stringResource(R.string.plus_offer_action)) }
            TextButton(onClick = offers.onOpenExample) { Text(stringResource(R.string.plus_offer_example)) }
        }
    }
}

/** Above a function that is open only in the demo or as an example: what is seen here is not free. */
internal fun LazyListScope.plusNote(access: PlusAccess?, modifier: Modifier = Modifier) {
    if (access != PlusAccess.DEMO) return
    item(key = "plus-note") {
        val example = LocalPlusExample.current != null
        InfoBanner(
            text = stringResource(if (example) R.string.plus_example_note else R.string.plus_demo_note),
            icon = Icons.Rounded.Science,
            modifier = modifier,
        )
    }
}

/** Widths of the bars, always the same: they say nothing about the data. */
private val BarWidths = listOf(0.55f to 72.dp, 0.4f to 56.dp, 0.65f to 64.dp)

@Composable
private fun Placeholders() {
    // Stronger than the loading skeleton and with a lock: nothing is on its way here.
    val color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    Row(
        modifier = Modifier.clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BarWidths.forEach { (name, amount) ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Bar(Modifier.fillMaxWidth(name), color)
                    Bar(Modifier.width(amount), color)
                }
            }
        }
        Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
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
            PlusOfferCard(title = "Which payments they are", text = "Plus shows each payment.", offers = PlusOffers.None)
        }
    }
}
