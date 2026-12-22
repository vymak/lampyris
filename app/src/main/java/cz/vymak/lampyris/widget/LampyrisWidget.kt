package cz.vymak.lampyris.widget

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.components.CircleIconButton
import androidx.glance.appwidget.components.FilledButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import cz.vymak.lampyris.LampyrisApp
import cz.vymak.lampyris.MainActivity
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.ui.editor.EditorAutoStart
import cz.vymak.lampyris.ui.format.formatDateShort
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatTime
import cz.vymak.lampyris.ui.shell.AppShortcuts
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.theme.accentColorScheme
import cz.vymak.lampyris.ui.theme.darkFinanceColors
import cz.vymak.lampyris.ui.theme.lightFinanceColors
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Home screen widget "Přehled měsíce": "Zbývá utratit" (or "Utraceno tento měsíc" without budget limits) and a quick
 * new expense; wider, also this month's expenses and income and, with the AI set up, "Účtenka". A tap elsewhere opens
 * the app. Amounts are masked while Hide amounts or the app lock is on.
 */
class LampyrisWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT, WIDE))

    /**
     * The settings, the AI readiness and the stored figures are collected inside the composition: while the widget's
     * session lives, `updateAll` only recomposes it (provideGlance is not called again), so values read before
     * provideContent would stay stale.
     */
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as LampyrisApp).container
        val settingsFlow = container.settingsRepository.settings.catch { emit(AppSettings()) }
        val aiReadyFlow = container.ai.settings.map { it.isReady }.catch { emit(false) }
        val initialSettings = settingsFlow.first()
        val initialAiReady = aiReadyFlow.first()
        val initialSnapshot = container.widgets.snapshot()
        val openApp = actionStartActivity(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        val newExpense = actionStartActivity(
            AppShortcuts.intentFor(context, LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL)),
        )
        val receipt = actionStartActivity(
            AppShortcuts.intentFor(
                context,
                LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL, EditorAutoStart.RECEIPT_CAMERA),
            ),
        )
        provideContent {
            val settings by settingsFlow.collectAsState(initialSettings)
            val aiReady by aiReadyFlow.collectAsState(initialAiReady)
            val snapshot by container.widgets.snapshots.collectAsState(initialSnapshot)
            // A redraw (hourly, a language switch) works out again what no state holds: the month and the texts.
            val redraw by container.widgets.redraws.collectAsState()
            val now = remember(redraw, snapshot, settings) { LocalDateTime.now() }
            val view = widgetView(settings, snapshot, now)
            // Texts in the app's language (Android 8–12 need the wrapped context; 13+ apply it themselves).
            val texts = remember(redraw) { WidgetTexts.of(AppLanguage.wrap(context)) }
            val actions = WidgetActions(openApp = openApp, newExpense = newExpense, receipt = receipt.takeIf { aiReady })
            val dynamic = settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            GlanceTheme(colors = if (dynamic) GlanceTheme.colors else brandColors(settings.themeMode, settings.accentColor)) {
                WidgetContent(view = view, texts = texts, actions = actions, money = moneyColors(settings.themeMode))
            }
        }
    }

    companion object {
        /** Two lines and the add button (2 × 1 cells and up). */
        val COMPACT = DpSize(110.dp, 72.dp)

        /** All figures and both buttons (about 3 × 2 cells). */
        val WIDE = DpSize(220.dp, 140.dp)
    }
}

/** Places [LampyrisWidget]; keeps its hourly refresh scheduled only while a widget exists. */
class LampyrisWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LampyrisWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val container = (context.applicationContext as LampyrisApp).container
        container.widgets.schedulePeriodic()
        container.backgroundScope.launch { container.widgets.refreshSoon(delaySeconds = 0) }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val container = (context.applicationContext as LampyrisApp).container
        container.widgets.cancelAll()
        // Nothing shows the figures any more, so they do not stay on the device either.
        container.backgroundScope.launch { runCatching { container.widgets.clearSnapshot() } }
    }
}

/** The brand colours of the theme the app uses (the widget follows the app, not only the system). */
/** The app's colours (the brand colours, or another accent from Settings → Barva) for the theme the app uses. */
private fun brandColors(mode: ThemeMode, accent: AccentColor): androidx.glance.color.ColorProviders {
    val dark = accentColorScheme(accent, dark = true)
    val light = accentColorScheme(accent, dark = false)
    return when (mode) {
        ThemeMode.DARK -> ColorProviders(scheme = dark)
        ThemeMode.LIGHT -> ColorProviders(scheme = light)
        ThemeMode.SYSTEM -> ColorProviders(light = light, dark = dark)
    }
}

/** Income and expense colours (ui/theme FinanceColors) for the theme the app uses. */
private fun moneyColors(mode: ThemeMode): MoneyColors {
    val dark = darkFinanceColors()
    val light = lightFinanceColors()
    return when (mode) {
        ThemeMode.DARK -> MoneyColors(ColorProvider(dark.income), ColorProvider(dark.expense))
        ThemeMode.LIGHT -> MoneyColors(ColorProvider(light.income), ColorProvider(light.expense))
        ThemeMode.SYSTEM -> MoneyColors(
            income = androidx.glance.color.ColorProvider(day = light.income, night = dark.income),
            expense = androidx.glance.color.ColorProvider(day = light.expense, night = dark.expense),
        )
    }
}

private class MoneyColors(val income: ColorProvider, val expense: ColorProvider)

private class WidgetActions(val openApp: Action, val newExpense: Action, val receipt: Action?)

/** The widget's texts, read once per draw in the app's language. */
private class WidgetTexts(
    val leftToSpend: String,
    val leftToSpendCaption: String,
    val spentThisMonth: String,
    val spent: String,
    val income: String,
    val newExpense: String,
    val newExpenseLong: String,
    val receipt: String,
    val updated: String,
    val notConnected: String,
    val noData: String,
    val demo: String,
) {
    /** "14:05" today, else the date ("11. 12."). */
    fun updatedShort(time: LocalDateTime): String =
        if (time.toLocalDate() == LocalDate.now()) formatTime(time.toLocalTime()) else formatDateShort(time.toLocalDate())

    /** "Aktualizováno 14:05". */
    fun updatedAt(time: LocalDateTime): String = updated.format(updatedShort(time))

    companion object {
        fun of(context: Context) = WidgetTexts(
            leftToSpend = context.getString(R.string.common_left_to_spend),
            leftToSpendCaption = context.getString(R.string.dashboard_kpi_left_to_spend_caption),
            spentThisMonth = context.getString(R.string.widget_spent_this_month),
            spent = context.getString(R.string.common_spent),
            income = context.getString(R.string.common_income),
            newExpense = context.getString(R.string.shell_shortcut_expense),
            newExpenseLong = context.getString(R.string.shell_shortcut_expense_long),
            receipt = context.getString(R.string.shell_shortcut_receipt),
            updated = context.getString(R.string.widget_updated),
            notConnected = context.getString(R.string.widget_not_connected),
            noData = context.getString(R.string.widget_no_data),
            demo = context.getString(R.string.widget_demo),
        )
    }
}

@Composable
private fun WidgetContent(view: WidgetView, texts: WidgetTexts, actions: WidgetActions, money: MoneyColors) {
    val wide = LocalSize.current.width >= LampyrisWidget.WIDE.width && LocalSize.current.height >= LampyrisWidget.WIDE.height
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clickable(actions.openApp),
    ) {
        when (view) {
            WidgetView.NotConnected -> Message(texts.notConnected)
            WidgetView.NoData -> Message(texts.noData)
            is WidgetView.Figures -> Figures(view, texts, money, wide)
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        Buttons(texts = texts, actions = actions, wide = wide)
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text = text,
        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
        maxLines = 3,
    )
}

@Composable
private fun Figures(view: WidgetView.Figures, texts: WidgetTexts, money: MoneyColors, wide: Boolean) {
    val headline = when (view.headline) {
        WidgetView.Headline.LEFT_TO_SPEND -> texts.leftToSpend
        WidgetView.Headline.SPENT_THIS_MONTH -> texts.spentThisMonth
    }
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = headline,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        // Wide: when the figures were loaded ("14:05" today, else the date); the full sentence for screen readers.
        if (wide) {
            Text(
                text = texts.updatedShort(view.updatedAt),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                maxLines = 1,
                modifier = GlanceModifier.semantics { contentDescription = texts.updatedAt(view.updatedAt) },
            )
        }
        if (view.demo) {
            Spacer(modifier = GlanceModifier.width(8.dp))
            Text(
                text = texts.demo,
                style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
            )
        }
    }
    Text(
        text = amountText(view.main, view.hidden),
        style = TextStyle(
            color = if (view.main?.amount?.signum() == -1) money.expense else GlanceTheme.colors.onSurface,
            fontSize = if (wide) 28.sp else 22.sp,
            fontWeight = FontWeight.Bold,
        ),
        maxLines = 1,
    )
    if (wide) {
        if (view.headline == WidgetView.Headline.LEFT_TO_SPEND) {
            Text(
                text = texts.leftToSpendCaption,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                maxLines = 1,
            )
        }
        Spacer(modifier = GlanceModifier.height(8.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            if (view.headline == WidgetView.Headline.LEFT_TO_SPEND) {
                Figure(label = texts.spent, value = amountText(view.spent, view.hidden), color = money.expense)
                Spacer(modifier = GlanceModifier.width(16.dp))
            }
            Figure(label = texts.income, value = amountText(view.earned, view.hidden), color = money.income)
        }
    }
}

@Composable
private fun Figure(label: String, value: String, color: ColorProvider) {
    Column {
        Text(text = label, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
        Text(text = value, style = TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun Buttons(texts: WidgetTexts, actions: WidgetActions, wide: Boolean) {
    val colors = ButtonDefaults.buttonColors(
        backgroundColor = GlanceTheme.colors.secondary,
        contentColor = GlanceTheme.colors.onSecondary,
    )
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (wide) {
            FilledButton(
                text = texts.newExpense,
                onClick = actions.newExpense,
                icon = ImageProvider(R.drawable.ic_widget_add),
                colors = colors,
            )
            actions.receipt?.let { receipt ->
                Spacer(modifier = GlanceModifier.width(8.dp))
                CircleIconButton(
                    imageProvider = ImageProvider(R.drawable.ic_widget_receipt),
                    contentDescription = texts.receipt,
                    onClick = receipt,
                    backgroundColor = GlanceTheme.colors.secondaryContainer,
                    contentColor = GlanceTheme.colors.onSecondaryContainer,
                )
            }
        } else {
            CircleIconButton(
                imageProvider = ImageProvider(R.drawable.ic_widget_add),
                contentDescription = texts.newExpenseLong,
                onClick = actions.newExpense,
                backgroundColor = GlanceTheme.colors.secondary,
                contentColor = GlanceTheme.colors.onSecondary,
            )
        }
    }
}

/** An amount through ui/format, masked while amounts are hidden; "—" when unknown. */
private fun amountText(money: Money?, hidden: Boolean): String = when {
    money == null -> "—"
    hidden -> formatMaskedMoney(money.currency)
    else -> formatMoney(money)
}
