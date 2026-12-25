package cz.vymak.lampyris.ui.year

import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.ui.charts.BarChart
import cz.vymak.lampyris.ui.charts.BarGroup
import cz.vymak.lampyris.ui.charts.BudgetProgressBar
import cz.vymak.lampyris.ui.charts.ChartLegend
import cz.vymak.lampyris.ui.charts.LegendItem
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LocalHideAmounts
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.StatCard
import cz.vymak.lampyris.ui.components.categoryColor
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.components.moneyString
import cz.vymak.lampyris.ui.export.ContentUriSaveTarget
import cz.vymak.lampyris.ui.export.ExportSaveException
import cz.vymak.lampyris.ui.export.exportDirectory
import cz.vymak.lampyris.ui.export.exportShareIntent
import cz.vymak.lampyris.ui.export.saveErrorText
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatMoneyCompact
import cz.vymak.lampyris.ui.format.formatMonthShort
import cz.vymak.lampyris.ui.format.formatMonthYear
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.weekdayName
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.history.InsightScreen
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.history.ValueRow
import cz.vymak.lampyris.ui.insights.isCashAccount
import cz.vymak.lampyris.ui.insights.label
import cz.vymak.lampyris.ui.months.Change
import cz.vymak.lampyris.ui.plus.LocalPlusExample
import cz.vymak.lampyris.ui.plus.PlusOfferCard
import cz.vymak.lampyris.ui.plus.PlusOffers
import cz.vymak.lampyris.ui.plus.plusNote
import cz.vymak.lampyris.ui.plus.plusSource
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.amountHero
import cz.vymak.lampyris.ui.theme.amountListItem
import cz.vymak.lampyris.ui.theme.financeColors
import java.io.File
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PNG_MIME_TYPE = "image/png"

/**
 * "Rok v číslech": what a year brought, cost and saved, with its favourites and a picture to share. A category
 * ([onOpenCategory]), a merchant ([onOpenMerchant]) and the largest payment ([onOpenTransaction]) can be opened.
 */
@Composable
fun YearScreen(
    onBack: () -> Unit,
    onOpenCategory: (categoryId: String, period: Period) -> Unit,
    onOpenMerchant: (merchant: NamedAmount, period: Period) -> Unit,
    onOpenTransaction: (transactionId: String) -> Unit,
    offers: PlusOffers,
) {
    val container = LocalAppContainer.current
    val source = plusSource()
    // The rows of an example lead nowhere: their records are not among the user's.
    val example = LocalPlusExample.current != null
    val context = LocalContext.current
    val resources = LocalResources.current
    val viewModel: YearViewModel = viewModel {
        YearViewModel(
            repository = source.repository,
            extras = source.extras,
            history = source.history,
            savedState = createSavedStateHandle(),
            pictureDir = exportDirectory(container.appContext),
            drawPicture = ::writeYearPicture,
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val notice = state.notice
    val noticeText = notice?.let { yearNoticeText(it) }
    LaunchedEffect(notice) {
        if (noticeText != null) {
            snackbarHostState.showSnackbar(noticeText)
            viewModel.onNoticeShown()
        }
    }

    // Remembered, because the picker's result may come after process death.
    var savingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PNG_MIME_TYPE)) { uri ->
        val path = savingPath
        savingPath = null
        if (uri != null && path != null) {
            viewModel.savePicture(File(path), ContentUriSaveTarget(container.appContext.contentResolver, uri))
        }
    }

    val access = rememberPlusAccess()
    InsightScreen(
        title = stringResource(R.string.year_title),
        content = if (access == null) LoadState.Loading else state.content,
        refreshing = state.refreshing,
        reloadError = null,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        onReloadErrorShown = {},
        actions = {
            val ready = state.content.dataOrNull?.isEmpty == false
            if (!example) IconButton(onClick = viewModel::makePicture, enabled = ready) {
                Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.year_share))
            }
        },
        header = {
            plusNote(access)
            item(key = "year") {
                YearSwitcher(state, onPrevious = { viewModel.move(-1) }, onNext = { viewModel.move(1) })
            }
        },
    ) { review ->
        yearItems(
            review = review,
            plus = access?.isOpen == true,
            links = YearLinks(
                onOpenCategory = { onOpenCategory(it, review.range) },
                onOpenMerchant = { onOpenMerchant(it, review.range) },
                onOpenTransaction = onOpenTransaction,
            ).takeUnless { example },
            onShare = viewModel::makePicture.takeUnless { example },
            offers = offers,
        )
    }

    state.picture?.let { file ->
        PictureSheet(
            file = file,
            onDismiss = viewModel::closePicture,
            onShare = {
                try {
                    context.startActivity(
                        exportShareIntent(
                            context = context,
                            file = file,
                            mimeType = PNG_MIME_TYPE,
                            subject = resources.getString(R.string.year_title),
                            chooserTitle = resources.getString(R.string.year_share),
                        ),
                    )
                } catch (e: ActivityNotFoundException) {
                    viewModel.onNoApp()
                }
            },
            onSave = {
                try {
                    savingPath = file.absolutePath
                    createDocument.launch(file.name)
                } catch (e: ActivityNotFoundException) {
                    savingPath = null
                    viewModel.onNoApp()
                }
            },
        )
    }
}

@Composable
private fun yearNoticeText(notice: YearNotice): String = when (notice) {
    is YearNotice.NotReloaded -> errorMessage(notice.error)
    YearNotice.PictureFailed -> stringResource(R.string.year_share_failed)
    YearNotice.PictureSaved -> stringResource(R.string.export_saved)
    is YearNotice.PictureNotSaved ->
        saveErrorText(LocalResources.current, (notice.error as? ExportSaveException)?.reason ?: notice.error)
    YearNotice.NoApp -> stringResource(R.string.export_no_share_app)
}

@Composable
private fun YearSwitcher(state: YearUiState, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = stringResource(R.string.year_previous))
        }
        Text(
            text = state.year.toString(),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        IconButton(onClick = onNext, enabled = state.canGoNext) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = stringResource(R.string.year_next))
        }
    }
}

/** Where the rows of the details lead; null in an example. */
private class YearLinks(
    val onOpenCategory: (String) -> Unit,
    val onOpenMerchant: (NamedAmount) -> Unit,
    val onOpenTransaction: (String) -> Unit,
)

private fun LazyListScope.yearItems(
    review: YearReview,
    plus: Boolean,
    links: YearLinks?,
    onShare: (() -> Unit)?,
    offers: PlusOffers,
) {
    if (review.isEmpty) {
        item(key = "empty") {
            EmptyState(
                icon = Icons.Rounded.CalendarMonth,
                title = stringResource(if (review.nothingYet) R.string.year_none_title else R.string.year_empty_title),
                message = if (review.nothingYet) null else stringResource(R.string.year_empty_message),
            )
        }
        return
    }
    val free = review.free()
    item(key = "hero") { Hero(free) }
    item(key = "totals") { Totals(free) }
    if (!free.complete) {
        item(key = "incomplete") { InfoBanner(text = stringResource(R.string.year_incomplete), tone = BannerTone.Warning) }
    }
    if (plus) details(review, links) else figures(free)
    if (free.otherCurrencies.isNotEmpty()) {
        item(key = "currencies") { NoteText(stringResource(R.string.insights_other_currencies, free.currency.label())) }
    }
    if (onShare != null) item(key = "share") {
        Button(onClick = onShare, modifier = Modifier.fillMaxWidth(), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.year_share))
        }
    }
    if (!plus) offer(free, offers)
}

private fun LazyListScope.figures(free: FreeYear) {
    if (free.card.hasFigures) item(key = "figures") { Figures(free.card) }
}

/** Promises only what this year has. */
private fun LazyListScope.offer(free: FreeYear, offers: PlusOffers) = item(key = "plus") {
    val text = listOfNotNull(
        stringResource(R.string.plus_offer_year),
        stringResource(R.string.plus_offer_year_moments).takeIf { free.hasMoments },
        stringResource(R.string.plus_offer_year_worth).takeIf { free.hasNetWorth },
        stringResource(R.string.plus_offer_year_compare, (free.year - 1).toString()).takeIf { free.canCompare },
    ).joinToString(" ")
    PlusOfferCard(stringResource(R.string.plus_offer_year_title), text, offers)
}

/** What the year was made of: the part of Lampyris Plus. */
private fun LazyListScope.details(
    review: YearReview,
    links: YearLinks?,
) {
    item(key = "months") { Months(review) }
    if (review.categories.isNotEmpty()) {
        item(key = "categories") {
            InsightCard(title = stringResource(R.string.year_categories)) {
                review.categories.forEach { category ->
                    AmountBar(category.name, category, review, links?.let { { category.id?.let(it.onOpenCategory) } })
                }
            }
        }
    }
    if (review.merchants.isNotEmpty()) {
        item(key = "merchants") {
            InsightCard(title = stringResource(R.string.year_merchants)) {
                review.merchants.forEach { merchant ->
                    val name = if (merchant.isCashAccount()) stringResource(R.string.insights_cash_account) else merchant.name
                    AmountBar(name, merchant, review, links?.let { { it.onOpenMerchant(merchant) } })
                }
            }
        }
    }
    if (review.more != null || review.less != null) item(key = "movers") { Movers(review) }
    review.moments?.let { moments -> item(key = "moments") { Moments(review, moments, links?.onOpenTransaction) } }
    if (review.netWorthStart != null && review.netWorthEnd != null) {
        item(key = "worth") { NetWorth(review, review.netWorthStart, review.netWorthEnd) }
    }
}

@Composable
private fun Hero(review: FreeYear) {
    val saving = review.saved.signum() >= 0
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        val label = stringResource(if (saving) R.string.year_saved else R.string.year_overspent)
        Text(
            text = if (review.isWholeYear) label else stringResource(R.string.year_until, formatDate(review.range.end)) + " · " + label,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        MoneyText(review.saved.abs(), review.currency, style = MaterialTheme.typography.amountHero)
        val rate = review.savingsRate
        if (saving && rate != null) {
            Text(stringResource(R.string.year_saved_share, formatPercent(rate * 100)), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Totals(review: FreeYear) {
    val finance = MaterialTheme.financeColors
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatCard(
            label = stringResource(R.string.common_income),
            value = { MoneyText(review.income, review.currency, maxLines = 2) },
            icon = Icons.AutoMirrored.Rounded.TrendingUp,
            modifier = Modifier.weight(1f),
            iconContainerColor = finance.incomeContainer,
            iconContentColor = finance.onIncomeContainer,
            supporting = changeText(review, review.incomeChange)?.let { { Text(it) } },
        )
        StatCard(
            label = stringResource(R.string.common_expenses),
            value = { MoneyText(review.expenses, review.currency, maxLines = 2) },
            icon = Icons.AutoMirrored.Rounded.TrendingDown,
            modifier = Modifier.weight(1f),
            iconContainerColor = finance.expenseContainer,
            iconContentColor = finance.onExpenseContainer,
            supporting = changeText(review, review.expensesChange)?.let { { Text(it) } },
        )
    }
}

/** What the picture says, also on the screen: it is free there, so it is free here too. */
@Composable
private fun Figures(card: YearCard) {
    val style = MaterialTheme.typography.amountListItem
    InsightCard(title = stringResource(R.string.year_figures)) {
        card.topCategory?.let { name ->
            ValueRow(stringResource(R.string.year_figures_top), supporting = name) {
                card.topCategoryPercent?.let { Text(formatPercent(it), style = style) }
            }
        }
        card.busiestWeekday?.let {
            ValueRow(stringResource(R.string.year_busiest_weekday)) {
                Text(weekdayName(it).replaceFirstChar(Char::uppercase), style = style)
            }
        }
        card.freeDays?.let {
            ValueRow(stringResource(R.string.year_free_days)) { Text(formatNumber(BigDecimal(it), 0), style = style) }
        }
        card.transactions?.let {
            ValueRow(stringResource(R.string.year_transactions)) { Text(formatNumber(BigDecimal(it), 0), style = style) }
        }
    }
}

/** "+12 % compared to 2025"; null when there is nothing to compare with. */
@Composable
private fun changeText(review: FreeYear, change: Change?): String? {
    val ratio = (change as? Change.By)?.ratio ?: return null
    val percent = formatPercent(ratio * 100)
    val signed = if (ratio > 0 && !percent.startsWith("0")) "+$percent" else percent
    review.comparedMonths?.let { (first, last) ->
        val months = listOf(first, last).distinct().joinToString("–") { formatMonthShort(it) }
        return stringResource(R.string.year_vs_last_months, signed, (review.year - 1).toString(), months)
    }
    val text = if (review.isWholeYear) R.string.year_vs_last else R.string.year_vs_last_range
    return stringResource(text, signed, (review.year - 1).toString())
}

@Composable
private fun Months(review: YearReview) {
    val finance = MaterialTheme.financeColors
    val hidden = LocalHideAmounts.current
    val income = stringResource(R.string.common_income)
    val expenses = stringResource(R.string.common_expenses)
    val groups = remember(review) {
        review.months.map { BarGroup(formatMonthShort(it.month), listOf(it.income.toDouble(), it.expenses.toDouble())) }
    }
    InsightCard(title = stringResource(R.string.year_months)) {
        BarChart(
            groups = groups,
            seriesColors = listOf(finance.income, finance.expense),
            seriesLabels = listOf(income, expenses),
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            yLabelFormatter = { if (hidden) "" else formatMoneyCompact(it) },
            tooltipFormatter = {
                if (hidden || !it.isFinite()) formatMaskedMoney(review.currency) else formatMoney(BigDecimal.valueOf(it), review.currency)
            },
        )
        ChartLegend(items = listOf(LegendItem(income, finance.income), LegendItem(expenses, finance.expense)), horizontal = true)
        review.dearestMonth?.let { MonthRow(stringResource(R.string.year_dearest_month), it, review) }
        review.cheapestMonth?.let { MonthRow(stringResource(R.string.year_cheapest_month), it, review) }
    }
}

@Composable
private fun MonthRow(label: String, row: YearMonthRow, review: YearReview) {
    ValueRow(label = label, supporting = formatMonthYear(row.month, capitalize = true)) {
        MoneyText(row.expenses, review.currency, style = MaterialTheme.typography.amountListItem)
    }
}

/** A name with its amount and its share of all expenses as a bar. */
@Composable
private fun AmountBar(name: String, item: NamedAmount, review: YearReview, onClick: (() -> Unit)?) {
    val share = review.shareOf(item.amount)
    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = item.id != null && onClick != null, onClick = { onClick?.invoke() })
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            NoteText(formatPercent(share * 100))
            MoneyText(item.amount, review.currency, style = MaterialTheme.typography.amountListItem)
        }
        BudgetProgressBar(fraction = share.toFloat().coerceAtMost(1f), height = 6.dp, color = categoryColor(item.name))
    }
}

@Composable
private fun Movers(review: YearReview) {
    InsightCard(title = stringResource(R.string.year_changes)) {
        review.more?.let { MoverRow(stringResource(R.string.year_more_on), it, review) }
        review.less?.let { MoverRow(stringResource(R.string.year_less_on), it, review) }
    }
}

@Composable
private fun MoverRow(label: String, mover: YearMover, review: YearReview) {
    ValueRow(label = mover.name, supporting = label) {
        MoneyText(mover.difference, review.currency, style = MaterialTheme.typography.amountListItem, showPlusSign = true)
    }
}

@Composable
private fun Moments(review: YearReview, moments: YearMoments, onOpenTransaction: ((String) -> Unit)?) {
    val valueStyle = MaterialTheme.typography.amountListItem
    InsightCard(title = stringResource(R.string.year_moments)) {
        moments.largest?.let { largest ->
            ValueRow(
                label = stringResource(R.string.year_largest),
                supporting = largest.title + " · " + formatDate(largest.date),
                modifier = Modifier.clickable(enabled = onOpenTransaction != null) { onOpenTransaction?.invoke(largest.groupId) },
            ) { MoneyText(largest.amount, review.currency, style = valueStyle) }
        }
        moments.dearestDay?.let {
            ValueRow(stringResource(R.string.year_dearest_day), supporting = formatDate(it.date)) {
                MoneyText(it.amount, review.currency, style = valueStyle)
            }
        }
        ValueRow(stringResource(R.string.year_per_day)) { MoneyText(moments.perDay, review.currency, style = valueStyle) }
        if (moments.subscriptions.signum() > 0) {
            ValueRow(
                label = stringResource(R.string.year_subscriptions),
                supporting = stringResource(R.string.year_subscriptions_share, formatPercent(review.shareOf(moments.subscriptions) * 100)),
            ) { MoneyText(moments.subscriptions, review.currency, style = valueStyle) }
        }
        moments.favourite?.let {
            ValueRow(stringResource(R.string.year_most_visited), supporting = pluralStringResource(R.plurals.year_visits, it.visits, it.visits)) {
                Text(it.name, style = valueStyle, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            }
        }
        moments.busiestWeekday?.let {
            ValueRow(stringResource(R.string.year_busiest_weekday)) {
                Text(weekdayName(it).replaceFirstChar(Char::uppercase), style = valueStyle)
            }
        }
        ValueRow(
            label = stringResource(R.string.year_free_days),
            supporting = pluralStringResource(R.plurals.year_longest_run, moments.longestFreeRun, moments.longestFreeRun)
                .takeIf { moments.longestFreeRun > 0 },
        ) { Text(formatNumber(BigDecimal(moments.freeDays), 0), style = valueStyle) }
        ValueRow(stringResource(R.string.year_transactions)) {
            Text(formatNumber(BigDecimal(moments.transactions), 0), style = valueStyle)
        }
    }
}

@Composable
private fun NetWorth(review: YearReview, start: BigDecimal, end: BigDecimal) {
    InsightCard(title = stringResource(R.string.year_net_worth)) {
        MoneyText(end - start, review.currency, style = MaterialTheme.typography.amountHero, colorBySign = true, showPlusSign = true)
        NoteText(stringResource(R.string.year_net_worth_from_to, moneyString(start, review.currency), moneyString(end, review.currency)))
    }
}

/** The picture before it goes anywhere, with what may be done with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PictureSheet(file: File, onDismiss: () -> Unit, onShare: () -> Unit, onSave: () -> Unit) {
    val picture by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.year_share_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            picture?.let {
                Image(
                    bitmap = it,
                    contentDescription = stringResource(R.string.year_card_heading),
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .fillMaxWidth()
                        .aspectRatio(PICTURE_WIDTH.toFloat() / PICTURE_HEIGHT)
                        .clip(MaterialTheme.shapes.large),
                )
            }
            NoteText(stringResource(R.string.year_share_note))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onSave) { Text(stringResource(R.string.year_share_save)) }
                Button(onClick = onShare) { Text(stringResource(R.string.year_share)) }
            }
        }
    }
}
