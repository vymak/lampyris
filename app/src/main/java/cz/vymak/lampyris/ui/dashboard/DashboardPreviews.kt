package cz.vymak.lampyris.ui.dashboard

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.insights.InsightRow
import cz.vymak.lampyris.ui.insights.InsightRowKind
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneOffset

private val PreviewCzk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
private val PreviewEur = Currency(id = "1", code = "EUR", symbol = "€", decimals = 2, name = "Euro")
private val PreviewToday: LocalDate = LocalDate.of(2026, 12, 10)

private fun previewAccount(id: String, name: String, role: String, balance: String, order: Int) = Account(
    id = id,
    name = name,
    type = AccountType.ASSET,
    role = role,
    currency = PreviewCzk,
    balance = BigDecimal(balance),
    balanceInPrimary = null,
    active = true,
    includeInNetWorth = true,
    accountNumber = null,
    iban = null,
    liabilityType = null,
    liabilityDirection = null,
    notes = null,
    lastActivity = null,
    order = order,
    groupTitle = null,
)

private fun previewGroup(
    id: String,
    type: TransactionType,
    amount: String,
    description: String,
    source: String,
    destination: String,
    category: String?,
    day: Int,
) = TransactionGroup(
    id = id,
    title = null,
    splits = listOf(
        TransactionSplit(
            journalId = id,
            type = type,
            date = OffsetDateTime.of(2026, 12, day, 12, 0, 0, 0, ZoneOffset.ofHours(1)),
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
        ),
    ),
)

private fun months(): List<YearMonth> = (5 downTo 0).map { YearMonth.from(PreviewToday).minusMonths(it.toLong()) }

private val PreviewState = DashboardUiState(
    today = PreviewToday,
    summary = LoadState.Success(
        SummaryData(
            netWorth = listOf(Money(BigDecimal("486210.55"), PreviewCzk), Money(BigDecimal("1250.00"), PreviewEur)),
            earned = Money(BigDecimal("58400.00"), PreviewCzk),
            spent = Money(BigDecimal("23718.40"), PreviewCzk),
            leftToSpend = Money(BigDecimal("8281.60"), PreviewCzk),
            unpaidBills = Money(BigDecimal("1747.00"), PreviewCzk),
        ),
    ),
    balanceTrend = LoadState.Success(
        BalanceTrend(
            values = listOf(
                "151200", "150800", "149300", "149900", "147200", "146900", "160300", "158700", "157100", "156400",
                "155800", "154200", "153900", "152100", "151000", "150200", "149800", "148300", "147900", "146100",
                "145800", "144200", "143700", "142900", "171300", "169900", "168400", "167800", "166900", "165200",
                "164400",
            ).map { BigDecimal(it) },
            currency = PreviewCzk,
        ),
    ),
    accounts = LoadState.Success(
        listOf(
            previewAccount("1", "Běžný účet", "defaultAsset", "48210.55", 1),
            previewAccount("2", "Spořicí účet", "savingAsset", "116000.00", 2),
            previewAccount("3", "Kreditní karta", "ccAsset", "-3420.00", 3),
        ),
    ),
    cashFlow = LoadState.Success(
        CashFlowData(
            months = months(),
            earned = listOf("52000", "54500", "52000", "61000", "52000", "58400").map { BigDecimal(it) },
            spent = listOf("38400", "41200", "36900", "47800", "39100", "23718.40").map { BigDecimal(it) },
            currency = PreviewCzk,
        ),
    ),
    categories = LoadState.Success(
        CategoryBreakdown(
            omittedCurrencies = listOf("EUR"),
            slices = listOf(
                CategorySlice("10", "Potraviny", BigDecimal("8420.50")),
                CategorySlice("11", "Bydlení", BigDecimal("7600.00")),
                CategorySlice("12", "Doprava", BigDecimal("2890.00")),
                CategorySlice("13", "Restaurace a kavárny", BigDecimal("2140.90")),
                CategorySlice(null, "Bez kategorie", BigDecimal("1210.00")),
                CategorySlice(null, "", BigDecimal("1457.00"), isOther = true),
            ),
            total = BigDecimal("23718.40"),
            currency = PreviewCzk,
        ),
    ),
    topMerchants = LoadState.Success(
        TopMerchants(
            rows = listOf(
                InsightRow("50", "Bytové družstvo", BigDecimal("7600.00"), 0.32f, 0),
                InsightRow("51", "Albert", BigDecimal("4210.50"), 0.18f, 1),
                InsightRow("5", "Cash account", BigDecimal("3200.00"), 0.13f, 2, InsightRowKind.CASH),
                InsightRow("52", "Lidl", BigDecimal("2890.00"), 0.12f, 3),
                InsightRow("53", "České dráhy", BigDecimal("1640.00"), 0.07f, 4),
            ),
            currency = PreviewCzk,
            more = 7,
            omittedCurrencies = listOf("EUR"),
        ),
    ),
    budgets = LoadState.Success(
        DashboardBudgets(
            limited = listOf(
                BudgetProgress("20", "Restaurace", BigDecimal("2140.90"), BigDecimal("2000"), PreviewCzk),
                BudgetProgress("21", "Potraviny", BigDecimal("8420.50"), BigDecimal("12000"), PreviewCzk),
                BudgetProgress("22", "Zábava", BigDecimal("640"), BigDecimal("1500"), PreviewCzk),
            ),
            unlimited = listOf(
                UnlimitedBudget("23", "Dárky", Money(BigDecimal("1499"), PreviewCzk)),
                UnlimitedBudget("24", "Dovolená", null),
            ),
            moreUnlimited = 2,
        ),
    ),
    upcoming = LoadState.Success(
        listOf(
            UpcomingPayment("30", "Netflix", PreviewToday.plusDays(1), BigDecimal("259.00"), PreviewCzk),
            UpcomingPayment("31", "Nájem", PreviewToday.plusDays(5), BigDecimal("16500.00"), PreviewCzk),
            UpcomingPayment("32", "Spotify", PreviewToday.plusDays(12), BigDecimal("199.00"), PreviewCzk),
        ),
    ),
    recent = LoadState.Success(
        listOf(
            previewGroup("40", TransactionType.WITHDRAWAL, "1249.90", "Nákup Albert", "Běžný účet", "Albert", "Potraviny", 10),
            previewGroup("41", TransactionType.DEPOSIT, "58400.00", "Výplata", "Zaměstnavatel", "Běžný účet", "Mzda", 9),
            previewGroup("42", TransactionType.TRANSFER, "5000.00", "Spoření", "Běžný účet", "Spořicí účet", null, 8),
        ),
    ),
)

@Composable
private fun PreviewDashboard(state: DashboardUiState, themeMode: ThemeMode) {
    LampyrisTheme(themeMode = themeMode, dynamicColor = false) {
        DashboardContent(
            state = state,
            onRefresh = {},
            onRetry = {},
            onToggleHideAmounts = {},
            onOpenAccount = {},
            onOpenTransaction = {},
            onAddTransaction = {},
            onOpenBudget = {},
            onOpenCategory = {},
            onOpenCategories = {},
            onOpenAllAccounts = {},
            onOpenAllTransactions = {},
            onOpenSubscriptions = {},
            onOpenInsights = {},
            onEditBudgetLimit = {},
        )
    }
}

@Preview(name = "Přehled", showBackground = true, heightDp = 2600)
@Composable
private fun DashboardPreview() {
    PreviewDashboard(PreviewState, ThemeMode.LIGHT)
}

@Preview(name = "Přehled (tmavý)", showBackground = true, heightDp = 2600, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DashboardDarkPreview() {
    PreviewDashboard(PreviewState, ThemeMode.DARK)
}

@Preview(name = "Načítání a chyby", showBackground = true, heightDp = 1400)
@Composable
private fun DashboardLoadingPreview() {
    PreviewDashboard(
        DashboardUiState(
            today = PreviewToday,
            summary = LoadState.Error(FireflyException.Network(java.net.SocketTimeoutException("timeout"))),
            accounts = LoadState.Success(emptyList()),
            budgets = LoadState.Success(DashboardBudgets(limited = emptyList())),
            upcoming = LoadState.Success(emptyList()),
        ),
        ThemeMode.LIGHT,
    )
}
