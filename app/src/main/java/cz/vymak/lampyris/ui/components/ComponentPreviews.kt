package cz.vymak.lampyris.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.financeColors
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

private val PreviewCzk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)

private fun previewSplit(
    type: TransactionType,
    amount: String,
    description: String,
    source: String,
    destination: String,
    category: String?,
) = TransactionSplit(
    journalId = description,
    type = type,
    date = OffsetDateTime.of(2026, 12, 10, 0, 0, 0, 0, ZoneOffset.ofHours(1)),
    amount = BigDecimal(amount),
    currency = PreviewCzk,
    foreignAmount = null,
    foreignCurrency = null,
    description = description,
    sourceId = source,
    sourceName = source,
    sourceType = null,
    destinationId = destination,
    destinationName = destination,
    destinationType = null,
    categoryId = null,
    categoryName = category,
    budgetId = null,
    budgetName = null,
    subscriptionId = null,
    subscriptionName = null,
    tags = emptyList(),
    notes = null,
    reconciled = false,
    hasAttachments = false,
    order = 0,
)

private val PreviewGroups = listOf(
    TransactionGroup(
        id = "1",
        title = null,
        splits = listOf(previewSplit(TransactionType.WITHDRAWAL, "1249.90", "Nákup Albert", "Běžný účet", "Albert", "Potraviny")),
    ),
    TransactionGroup(
        id = "2",
        title = null,
        splits = listOf(previewSplit(TransactionType.DEPOSIT, "48500", "Výplata", "Zaměstnavatel", "Běžný účet", "Mzda")),
    ),
    TransactionGroup(
        id = "3",
        title = "Velký nákup",
        splits = listOf(
            previewSplit(TransactionType.WITHDRAWAL, "800", "Drogerie", "Běžný účet", "dm", "Domácnost"),
            previewSplit(TransactionType.WITHDRAWAL, "450", "Ovoce", "Běžný účet", "dm", "Potraviny"),
        ),
    ),
    TransactionGroup(
        id = "4",
        title = null,
        splits = listOf(previewSplit(TransactionType.TRANSFER, "5000", "Spoření", "Běžný účet", "Spořicí účet", null)),
    ),
)

@Composable
private fun KitPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            PeriodSelector(
                period = Period.thisMonth(LocalDate.of(2026, 12, 10)),
                onPeriodChange = {},
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            HeroCard(modifier = Modifier.padding(16.dp)) {
                Text(text = "Čisté jmění", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                MoneyText(amount = BigDecimal("1284530.45"), currency = PreviewCzk, style = MaterialTheme.typography.amountHero)
            }
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard(
                    label = "Příjmy",
                    value = { MoneyText(amount = BigDecimal("48500"), currency = PreviewCzk, type = TransactionType.DEPOSIT) },
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    modifier = Modifier.weight(1f),
                    iconContainerColor = MaterialTheme.financeColors.incomeContainer,
                    iconContentColor = MaterialTheme.financeColors.onIncomeContainer,
                )
                StatCard(
                    label = "Výdaje",
                    value = { MoneyText(amount = BigDecimal("23145.50"), currency = PreviewCzk, type = TransactionType.WITHDRAWAL) },
                    icon = Icons.AutoMirrored.Rounded.TrendingDown,
                    modifier = Modifier.weight(1f),
                    iconContainerColor = MaterialTheme.financeColors.expenseContainer,
                    iconContentColor = MaterialTheme.financeColors.onExpenseContainer,
                )
            }
            SectionHeader(title = "Poslední transakce", actionLabel = "Zobrazit vše", onAction = {})
            DayHeader(date = LocalDate.of(2026, 12, 10), today = LocalDate.of(2026, 12, 10))
            PreviewGroups.forEach { group ->
                TransactionListItem(group = group, onClick = {})
            }
            InfoBanner(
                text = "Spojení není šifrované (http://).",
                modifier = Modifier.padding(16.dp),
                tone = BannerTone.Warning,
            )
        }
    }
}

@Preview(name = "UI kit – light", showBackground = true, heightDp = 1100)
@Composable
private fun KitLightPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) { KitPreviewContent() }
}

@Preview(name = "UI kit – dark", showBackground = true, heightDp = 1100, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun KitDarkPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) { KitPreviewContent() }
}

@Preview(name = "States", showBackground = true, heightDp = 640)
@Composable
private fun StatesPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            EmptyState(
                icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                title = "Žádné transakce",
                message = "V tomto období nejsou žádné transakce.",
            )
        }
    }
}
