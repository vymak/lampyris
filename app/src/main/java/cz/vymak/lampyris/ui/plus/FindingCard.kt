package cz.vymak.lampyris.ui.plus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.cardBorder
import cz.vymak.lampyris.ui.regular.Finding
import cz.vymak.lampyris.ui.theme.LampyrisTheme

/**
 * The card of the Overview that something was found ([Finding]). It opens the function with the free answer, not the
 * purchase. A missing payment is named, because it may be a problem; the names of the dearer ones are a part of Plus.
 * Closing it is for good.
 */
@Composable
internal fun FindingCard(finding: Finding, onOpen: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val count = finding.ids.size
    val title = when (finding) {
        is Finding.Dearer -> pluralStringResource(R.plurals.plus_finding_dearer, count, count)
        is Finding.Missing -> pluralStringResource(R.plurals.plus_finding_missing, count, count)
        is Finding.Review -> stringResource(R.string.plus_finding_review, finding.year.toString())
    }
    val text = when (finding) {
        is Finding.Dearer -> stringResource(R.string.plus_finding_dearer_text)
        is Finding.Missing -> (finding.names + pluralStringResource(R.plurals.regular_missing_notes, count)).joinToString("\n")
        is Finding.Review -> stringResource(R.string.plus_finding_review_text)
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = cardBorder(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClickLabel = stringResource(R.string.plus_finding_open), role = Role.Button, onClick = onOpen)
                    .padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircleIcon(
                    icon = if (finding is Finding.Review) Icons.Rounded.Celebration else Icons.Rounded.Radar,
                    contentDescription = null,
                    size = 40.dp,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.plus_finding_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Preview
@Composable
private fun FindingCardPreview() {
    LampyrisTheme {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FindingCard(Finding.Missing(setOf("a"), listOf("Rent")), onOpen = {}, onClose = {})
            FindingCard(Finding.Review(2026, finished = true), onOpen = {}, onClose = {})
        }
    }
}
