# UI kit and charts: public API

Generated from the UI-foundation build + review. Use these exact signatures. Read the source files when in doubt.

## Review result: ui/theme, ui/format, ui/common, ui/components, ui/charts, strings, tests

I found no compile errors and fixed 6 real problems (listed below). I did not run Gradle. Instead I compiled and tested the code in the scratchpad.

**How I checked it**
- Script `C:/Users/vymet/AppData/Local/Temp/claude/s/869204229452/scratchpad/review/build.sh` compiles domain + ui/{theme,format,common,components,charts} with Kotlin 2.4.21, the Compose compiler plugin and `-Werror`. It uses the cached material3 1.4.0, ui/foundation 1.12.1 and icons-extended 1.7.8 jars plus android-37 `android.jar`.
- The build passes both before and after my fixes. It uses an `R` stub generated from the real `strings*.xml`, with non-const fields like AGP's.
- A test probe confirmed that a missing opt-in shows up as a compile error, so the clean build means no `@OptIn` is missing. `FlowRow`, `Card(onClick)`, `DropdownMenu(shape)`, `LocalResources`, `ButtonDefaults.ButtonWithIconContentPadding` and `DateRangePicker` compile with no opt-in.
- Script `.../review/test.sh` runs FormattersTest, PeriodTest and ChartMathTest against a JUnit 5 shim with JUnit's exact overloads and float/double semantics. All 58 pass (56 original + 2 new). The tests don't depend on the default locale.
- Script `.../review/xmlcheck.py` checks the strings: no duplicates, no unescaped `'`, no stray `%`, every `R.string`/`R.plurals` reference exists, and all are well-formed. 210 names.

### Fixed
1. **`ui/components/Errors.kt:44, 68, 81`**: `FireflyException.NotFireflyApi` fell through to "Došlo k neočekávané chybě". The data layer (`ApiClientFactory`/`ApiErrors`) throws it for redirects and HTML pages, which is exactly what an Authelia gate or a wrong URL produces. It now has its own message (with or without the HTTP code), title and icon (`Icons.Rounded.Language`).
2. **`strings_common.xml:183, 197–198`**: added `common_error_title_not_firefly_api`, `common_error_not_firefly_api` (`%1$d`) and `common_error_not_firefly_api_no_code`.
   - **`:195`**: `common_error_server` repeated the title "Chyba serveru". It is now "Server vrátil chybu (HTTP %1$d). Zkuste to prosím později."
3. **`Errors.kt:108`**: the validation message showed both the server's top-level 422 message and the field error. Per `docs/API_NOTES.md`, the top-level message just repeats the first field error, so the text was doubled and could mix languages. It now shows "Server odmítl zadané údaje." plus the first non-blank field error; the server message appears only when there are no field errors. Blank field messages are skipped.
4. **`ui/format/Formatters.kt:147–165`**: `parseAmount` rejected every amount with more than 2 decimals, so currencies with 3 or more decimals (e.g. BTC) could not be typed.
   - Added `maxFractionDigits: Int = 2`, clamped to 2..12. The default behaviour is unchanged.
   - Test added at `FormattersTest.kt:156`.
5. **`ui/format/DateFormatters.kt:100`**: added the overload `czechPlural(count: Int, …)`. Kotlin doesn't widen an `Int` variable to `Long`, so callers passing an Int would not compile. Test added near `FormattersTest.kt:250`.
6. **`ui/charts/ChartMath.kt:199–208`**: `shareFractions` returned exactly 0 for a positive slice that rounds to 0 %, so the legend showed "0 %" instead of "< 1 %". Such slices now get 0.001. Test added at `ChartMathTest.kt:251`.
   - **`ui/charts/DonutChart.kt:222`**: the accessibility summary also says "< 1 %" for these slices now.

**API change (the only one):** **`ui/components/Cards.kt:212`** — `InfoBanner` now has `modifier` as its first optional parameter (Compose ModifierParameter convention). No callers exist yet.

### Checked and OK, no change needed
- **Package boundaries:** ui/charts imports nothing from ui/theme or ui/format.
- **Czech texts:** strings and plurals are correct (one/few/many/other). Month and weekday names and short forms are correct. Number, money and date formatting uses NBSP correctly, and the chart percentage strings already contain a literal NBSP.
- **Formatter and chart maths:** traced by hand, and the tests pass.
- **Gestures in scrolling lists:** the LineChart scrubbing gives up on a mostly vertical drag over touch slop. It also checks in the Final pass whether the parent consumed the move, so a parent `LazyColumn` still scrolls. Bar and Donut charts use `detectTapGestures`, which does not consume moves. Scrubbing starts only on a long press or a horizontal drag.

### Not fixed (outside my files, or a design choice)
- `MainActivity` still uses plain `MaterialTheme`. The AppRoot owner must wrap the app in `LampyrisTheme(settings.themeMode, settings.dynamicColor)` and provide `LocalHideAmounts`.
- There are two compact number formatters:
  - `formatMoneyCompact` in ui/format: at most 1 decimal.
  - `ChartDefaults.compactFormatter` in ui/charts: at most 2 decimals.
  For consistent axes, screens can pass `{ formatMoneyCompact(it) }` as `yLabelFormatter`.
- `parseAmount` with `maxFractionDigits >= 3` reads "1.234" as 1.234, not 1234. This is documented and opt-in.

## Final public API (for screen authors)

### `cz.vymak.lampyris.ui.theme`
```kotlin
@Composable fun LampyrisTheme(themeMode: ThemeMode = ThemeMode.DARK, dynamicColor: Boolean = false, content: @Composable () -> Unit)
val LampyrisDarkColorScheme: ColorScheme; val LampyrisLightColorScheme: ColorScheme
// Brand tokens (Color.kt): DeepBase, SurfaceDark, SurfaceElevated, SurfaceHighest, GlowCyan, ElectricTeal, AmberGold,
// AmberWarm, LightIce, MutedIce, IncomeMint, ExpenseCoral, TransferCyan: Color
@Immutable data class FinanceColors(income, onIncome, incomeContainer, onIncomeContainer, expense, onExpense, expenseContainer, onExpenseContainer, transfer, onTransfer, transferContainer, onTransferContainer, neutral, onNeutral, neutralContainer, onNeutralContainer, warning, onWarning, warningContainer, onWarningContainer: Color, isDark: Boolean) {
  fun forType(type: TransactionType): Color; fun containerForType(type: TransactionType): Color; fun onContainerForType(type: TransactionType): Color }
fun lightFinanceColors(scheme: ColorScheme = LampyrisLightColorScheme): FinanceColors
fun darkFinanceColors(scheme: ColorScheme = LampyrisDarkColorScheme): FinanceColors
val LocalFinanceColors: ProvidableCompositionLocal<FinanceColors>   // default darkFinanceColors()
val MaterialTheme.financeColors: FinanceColors            // @Composable @ReadOnlyComposable get
@Composable @ReadOnlyComposable fun chartPalette(): List<Color>   // 8 colours, fixed order; do not cycle
@Composable @ReadOnlyComposable fun chartOtherColor(): Color      // dedicated neutral slate (not outline)
const val BUDGET_WARNING_FRACTION: Float = 0.8f
@Composable @ReadOnlyComposable fun budgetProgressColor(fraction: Float): Color  // >1 expense, >=0.8 secondary, else primary
@Composable @ReadOnlyComposable fun budgetProgressTrackColor(): Color            // surfaceContainerHigh
const val TABULAR_NUMBERS_FEATURE: String = "tnum"
val LampyrisTypography: Typography
fun TextStyle.tabularNumbers(): TextStyle;  val TextStyle.tabular: TextStyle
val Typography.amountHero / amountLarge / amountMedium / amountListItem / amountSmall: TextStyle
val LampyrisShapes: Shapes   // 8/10/12/16/20 dp (large = cards, FAB; extraLarge = hero, dialogs, sheets)
```

### `cz.vymak.lampyris.ui.format` (pure Kotlin; NBSP between digit groups, before the unit and inside dates)
```kotlin
const val NBSP: Char
fun currencySymbol(currency: Currency): String
fun formatMoney(amount: BigDecimal, currency: Currency, showPlusSign: Boolean = false): String
fun formatMoney(money: Money, showPlusSign: Boolean = false): String
fun formatMoneyList(items: List<Money>, separator: String = " · ", showPlusSign: Boolean = false): String
fun formatMaskedMoney(currency: Currency?): String
fun formatNumber(value: BigDecimal, decimals: Int, grouping: Boolean = true): String
fun formatMoneyCompact(value: BigDecimal, currency: Currency? = null): String
fun formatMoneyCompact(value: Double, currency: Currency? = null): String
fun formatMoneyCompact(value: Float, currency: Currency? = null): String
fun formatAmountPlain(amount: BigDecimal, decimals: Int = 2): String
fun parseAmount(text: String, maxFractionDigits: Int = 2): BigDecimal?   // pass currency.decimals for 3+ decimal currencies
fun formatPercent(value: Double, decimals: Int = 0): String
fun monthName(month: Month): String; fun monthNameGenitive(month: Month): String; fun monthNameShort(month: Month): String
fun weekdayName(day: DayOfWeek): String; fun weekdayNameShort(day: DayOfWeek): String
fun formatDate(date: LocalDate): String; fun formatDateShort(date: LocalDate): String; fun formatDateLong(date: LocalDate): String
fun formatDayHeader(date: LocalDate, today: LocalDate = LocalDate.now()): String
fun formatMonthYear(month: YearMonth, capitalize: Boolean = false): String
fun formatMonthShort(month: YearMonth, withYear: Boolean = false): String
fun czechPlural(count: Long, one: String, few: String, other: String): String
fun czechPlural(count: Int, one: String, few: String, other: String): String
fun formatRelativeDays(target: LocalDate, today: LocalDate = LocalDate.now()): String
fun formatPeriod(start: LocalDate, end: LocalDate): String
fun formatTime(time: LocalTime): String
fun formatTime(dateTime: OffsetDateTime): String?        // null at midnight
fun formatDateTime(dateTime: OffsetDateTime): String
```

### `cz.vymak.lampyris.ui.common`
```kotlin
data class Period(val start: LocalDate, val end: LocalDate) {   // inclusive; require(end >= start)
  val isWholeMonth: Boolean; val isMonthAligned: Boolean; val isWholeYear: Boolean; val yearMonth: YearMonth?
  val lengthInDays: Long; val monthCount: Int; val label: String
  operator fun contains(date: LocalDate): Boolean
  fun shift(steps: Int): Period
  companion object { fun thisMonth(today: LocalDate = LocalDate.now()): Period; fun lastMonth(today: LocalDate = LocalDate.now()): Period
    fun last30Days(today: LocalDate = LocalDate.now()): Period; fun last12Months(today: LocalDate = LocalDate.now()): Period
    fun thisYear(today: LocalDate = LocalDate.now()): Period; fun month(month: YearMonth): Period; fun year(year: Int): Period } }
fun Period.shiftMonths(n: Int): Period
sealed interface LoadState<out T> { Loading; Success<T>(data: T); Error(error: Throwable) };  val <T> LoadState<T>.dataOrNull: T?
```

### `cz.vymak.lampyris.ui.components`
```kotlin
val LocalHideAmounts: ProvidableCompositionLocal<Boolean>
@Composable fun MoneyText(amount: BigDecimal, currency: Currency, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, colorBySign: Boolean = false, showPlusSign: Boolean = false, type: TransactionType? = null, color: Color = Color.Unspecified, textAlign: TextAlign? = null, maxLines: Int = 1)
@Composable fun MoneyText(money: Money, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, colorBySign: Boolean = false, showPlusSign: Boolean = false, type: TransactionType? = null, color: Color = Color.Unspecified, textAlign: TextAlign? = null, maxLines: Int = 1)
@Composable fun moneyString(amount: BigDecimal, currency: Currency, showPlusSign: Boolean = false): String
@Composable @ReadOnlyComposable fun errorMessage(error: Throwable): String
fun errorMessage(resources: Resources, error: Throwable): String
@Composable @ReadOnlyComposable fun errorTitle(error: Throwable): String
@StringRes fun errorTitleRes(error: Throwable): Int
fun errorIcon(error: Throwable): ImageVector
@Composable fun LoadingState(modifier: Modifier = Modifier, skeleton: Boolean = false, skeletonRows: Int = 8)
@Composable fun SkeletonList(modifier: Modifier = Modifier, rows: Int = 8)
@Composable fun SkeletonBlock(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.medium, progress: State<Float> = rememberShimmerProgress())
@Composable fun rememberShimmerProgress(): State<Float>
@Composable fun ErrorState(error: Throwable, onRetry: () -> Unit, modifier: Modifier = Modifier)
@Composable fun EmptyState(icon: ImageVector, title: String, message: String?, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null)
@Composable fun CircleIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 40.dp, containerColor: Color = MaterialTheme.colorScheme.secondaryContainer, contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer)
@Composable fun SectionHeader(title: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null, contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 4.dp, top = 16.dp, bottom = 4.dp))
@Composable fun StatCard(label: String, value: @Composable () -> Unit, icon: ImageVector, modifier: Modifier = Modifier, containerColor: Color = surfaceContainer, contentColor: Color = onSurface, iconContainerColor: Color = secondaryContainer, iconContentColor: Color = onSecondaryContainer, supporting: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null, border: BorderStroke? = cardBorder())
@Composable @ReadOnlyComposable fun cardBorder(): BorderStroke?   // 1 dp outlineVariant in dark, null in light
@Composable fun HeroCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, gradient: List<Color> = listOf(primaryContainer, tertiaryContainer), contentColor: Color = onPrimaryContainer, contentPadding: PaddingValues = PaddingValues(24.dp), content: @Composable ColumnScope.() -> Unit)
enum class BannerTone { Info, Success, Warning, Error }
@Composable fun InfoBanner(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tone: BannerTone = BannerTone.Info, title: String? = null, action: (@Composable () -> Unit)? = null)
@Composable fun TransactionListItem(group: TransactionGroup, onClick: () -> Unit, modifier: Modifier = Modifier, perspectiveAccountId: String? = null, showDate: Boolean = false)
@Composable fun SplitBadge(count: Int, modifier: Modifier = Modifier)
@Composable fun TransactionTypeIcon(type: TransactionType, modifier: Modifier = Modifier, size: Dp = 40.dp)
fun transactionTypeIcon(type: TransactionType): ImageVector
@Composable fun DayHeader(date: LocalDate, modifier: Modifier = Modifier, today: LocalDate = LocalDate.now(), containerColor: Color = MaterialTheme.colorScheme.surface, trailing: (@Composable () -> Unit)? = null)
fun TransactionGroup.signedAmount(perspectiveAccountId: String? = null): BigDecimal
fun TransactionSplit.signedAmount(perspectiveAccountId: String? = null): BigDecimal
fun counterpartyText(split: TransactionSplit, perspectiveAccountId: String? = null): String?
@StringRes fun transactionTypeLabelRes(type: TransactionType): Int;  @Composable fun transactionTypeLabel(type: TransactionType): String
@StringRes fun transactionListTypeLabelRes(type: TransactionListType): Int
@StringRes fun accountTypeLabelRes(type: AccountType): Int;  @Composable fun accountTypeLabel(type: AccountType): String
@StringRes fun accountListTypeLabelRes(type: AccountListType): Int
@StringRes fun accountRoleLabelRes(role: String?): Int?;  @Composable fun accountRoleLabel(role: String?): String?
@StringRes fun liabilityTypeLabelRes(liabilityType: String?): Int?;  @Composable fun liabilityTypeLabel(liabilityType: String?): String?
@Composable fun accountSubtitle(account: Account): String
@StringRes fun repeatFrequencyLabelRes(frequency: String?): Int?;  @Composable fun repeatFrequencyLabel(frequency: String): String
fun accountIcon(account: Account): ImageVector
fun accountIcon(type: AccountType, role: String? = null, liabilityType: String? = null): ImageVector
@Composable fun AccountTypeIcon(account: Account, modifier: Modifier = Modifier, size: Dp = 40.dp, containerColor: Color = <tertiaryContainer for LIABILITY else secondaryContainer>, contentColor: Color = <matching on-colour>, contentDescription: String? = null)
@Composable fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false, dismissLabel: String? = null, icon: ImageVector? = null)
@Composable fun DateRangePickerDialog(initial: Period?, onDismiss: () -> Unit, onConfirm: (Period) -> Unit)
@Composable fun SingleDatePickerDialog(initial: LocalDate, onDismiss: () -> Unit, onConfirm: (LocalDate) -> Unit)
fun LocalDate.toUtcMillis(): Long;  fun Long.utcMillisToLocalDate(): LocalDate
@Composable @ReadOnlyComposable fun categoryColor(name: String): Color
fun stableColorIndex(key: String, size: Int): Int
@Composable fun PeriodSelector(period: Period, onPeriodChange: (Period) -> Unit, modifier: Modifier = Modifier, today: LocalDate = LocalDate.now())
```
- The dialogs never close themselves: callers set their own `show` flag to false in both `onConfirm` and `onDismiss`.
- The state composables fill the available space; inside a LazyColumn, pass `Modifier.fillParentMaxSize()`.
- `errorMessage` now covers every `FireflyException` subtype, including `NotFireflyApi`.

### `cz.vymak.lampyris.ui.charts` (independent of ui/theme and ui/format)
```kotlin
@Immutable data class LineSeries(val label: String, val color: Color, val values: List<Double>)   // NaN = gap
@Composable fun LineChart(series: List<LineSeries>, modifier: Modifier = Modifier, xLabels: (index: Int) -> String = { (it + 1).toString() }, yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(), tooltipFormatter: (Double) -> String = yLabelFormatter, tooltipXLabel: (index: Int) -> String = xLabels, showArea: Boolean = true, animate: Boolean = true, onPointSelected: ((index: Int) -> Unit)? = null, emptyText: String = stringResource(R.string.charts_empty))
@Composable fun LineChart(series: List<LineSeries>, dates: List<LocalDate>, modifier: Modifier = Modifier, dateLabelFormatter: (LocalDate) -> String = ChartDefaults.axisDateFormatter(), tooltipDateFormatter: (LocalDate) -> String = ChartDefaults.tooltipDateFormatter(), yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(), tooltipFormatter: (Double) -> String = yLabelFormatter, showArea: Boolean = true, animate: Boolean = true, onPointSelected: ((index: Int) -> Unit)? = null, emptyText: String = stringResource(R.string.charts_empty))
@Immutable data class BarGroup(val label: String, val values: List<Double>)
@Composable fun BarChart(groups: List<BarGroup>, seriesColors: List<Color>, seriesLabels: List<String>, modifier: Modifier = Modifier, yLabelFormatter: (Double) -> String = ChartDefaults.compactFormatter(), tooltipFormatter: (Double) -> String = yLabelFormatter, animate: Boolean = true, onGroupSelected: ((index: Int?) -> Unit)? = null, emptyText: String = stringResource(R.string.charts_empty))
@Immutable data class DonutSlice(val label: String, val value: Double, val color: Color)
@Composable fun DonutChart(slices: List<DonutSlice>, modifier: Modifier = Modifier, thickness: Dp = 28.dp, selectedIndex: Int? = null, onSliceSelected: (Int?) -> Unit = {}, animate: Boolean = true, roundedCaps: Boolean = false, gap: Dp = 2.dp, trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest, centerContent: @Composable (selected: Int?) -> Unit = {})
@Immutable data class LegendItem(val label: String, val color: Color, val valueText: String? = null, val share: Float? = null)
@Composable fun ChartLegend(items: List<LegendItem>, modifier: Modifier = Modifier, selectedIndex: Int? = null, onItemClick: ((Int) -> Unit)? = null, horizontal: Boolean = false)
@Composable fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true, strokeWidth: Dp = 2.dp, showEndDot: Boolean = true, contentDescription: String? = null)
@Composable fun BudgetProgressBar(fraction: Float, modifier: Modifier = Modifier, overspent: Boolean = fraction > 1f, height: Dp = 10.dp, color: Color = MaterialTheme.colorScheme.primary, trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh, overColor: Color = MaterialTheme.colorScheme.error, overStripeColor: Color = MaterialTheme.colorScheme.onError.copy(alpha = 0.3f), animate: Boolean = true, contentDescription: String? = null)
@Composable fun ProgressRing(fraction: Float, modifier: Modifier = Modifier, size: Dp = 56.dp, stroke: Dp = 6.dp, color: Color = MaterialTheme.colorScheme.primary, trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh, animate: Boolean = true, contentDescription: String? = null, content: @Composable () -> Unit = {})
enum class RiverStreamStyle { SOLID, RESERVED, HATCHED }   // flowed money; expected or reserved; a shortfall
@Immutable data class RiverStream(val key: String, val value: Double, val label: String, val valueText: String, val color: Color, val style: RiverStreamStyle = RiverStreamStyle.SOLID, val hatchedFraction: Float = 0f, val children: List<RiverStream> = emptyList())
@Immutable data class RiverChartColors(val label: Color, val value: Color, val pill: Color, val pillBorder: Color, val leader: Color, val hatch: Color, val particle: Color)
@Composable fun riverChartColors(): RiverChartColors
@Composable fun RiverFlowChart(sources: List<RiverStream>, outflows: List<RiverStream>, trunkColor: Color, contentDescription: String, modifier: Modifier = Modifier, trunkLabel: String? = null, trunkValueText: String? = null, expandedKey: String? = null, selectedKey: String? = null, onStreamSelected: (String?) -> Unit = {}, revealKey: Any? = null, animate: Boolean = true, flowAnimation: Boolean = true, colors: RiverChartColors = riverChartColors())
object ChartDefaults { val NumberLocale: Locale; val LineStrokeWidth: Dp; val MinChartHeight: Dp; const val TabularFigures: String
  @Composable fun compactFormatter(): (Double) -> String; @Composable fun axisDateFormatter(): (LocalDate) -> String; @Composable fun tooltipDateFormatter(): (LocalDate) -> String
  @Composable @ReadOnlyComposable fun seriesColors(): List<Color> /* primary, tertiary, secondary, error, onSurfaceVariant */; @Composable @ReadOnlyComposable fun axisLabelStyle(): TextStyle }
fun niceStep(raw: Double): Double
fun niceTicks(min: Double, max: Double, maxTicks: Int = 5): List<Double>
fun monotoneTangents(xs: FloatArray, ys: FloatArray): FloatArray
fun monotoneControlPoints(xs: FloatArray, ys: FloatArray): FloatArray
fun percentageShares(values: List<Double>): List<Int>
fun shareFractions(values: List<Double>): List<Float>    // tiny positive shares -> 0.001 (legend shows "< 1 %")
fun clockwiseAngleFromTop(dx: Float, dy: Float): Float
class DonutAngles(val starts: FloatArray, val sweeps: FloatArray, val gap: Float)
fun donutAngles(values: List<Double>, gapDegrees: Float = 0f): DonutAngles
fun donutSliceAt(angles: DonutAngles, angle: Float): Int
fun labelStride(slotWidth: Float, labelWidth: Float, minGap: Float): Int
data class FiniteStats(val min: Double, val max: Double, val last: Double)
fun finiteStats(values: List<Double>): FiniteStats?
class CompactNumberFormatter(locale: Locale, thousands: String, millions: String, billions: String) : (Double) -> String
```
- **Sizing:** give LineChart and BarChart a size, e.g. `Modifier.fillMaxWidth().height(200.dp)`; the minimum height is 160 dp. DonutChart is square, so give it a width.
- **Donut with legend:** keep one `selected: Int?` and pass it to both `DonutChart` and `ChartLegend`. Use `shareFractions(...)` for `LegendItem.share`.
- **Money values:** convert `BigDecimal` to `Double` only for chart geometry, and pass `formatMoney`-based text as `tooltipFormatter`.
- **River:** Σ `sources` should equal Σ `outflows` (add a deficit source when needed); the outflow named `expandedKey` shows its `children` as a cascade under a pill. The chart sizes its own height from its width, draws texts on the canvas (give `contentDescription` and list the streams elsewhere) and keeps the selection hoisted (`selectedKey`). Layout maths: `RiverFlowLayout.kt` (internal, tested).

Changed files (all under `C:/Users/vymet/AndroidStudio/firefly-iii/app/src/`):
- `main/java/cz/vymak/lampyris/ui/components/Errors.kt`
- `main/java/cz/vymak/lampyris/ui/components/Cards.kt`
- `main/java/cz/vymak/lampyris/ui/format/Formatters.kt`
- `main/java/cz/vymak/lampyris/ui/format/DateFormatters.kt`
- `main/java/cz/vymak/lampyris/ui/charts/ChartMath.kt`
- `main/java/cz/vymak/lampyris/ui/charts/DonutChart.kt`
- `main/res/values/strings_common.xml`
- `test/java/cz/vymak/lampyris/ui/format/FormattersTest.kt`
- `test/java/cz/vymak/lampyris/ui/charts/ChartMathTest.kt`