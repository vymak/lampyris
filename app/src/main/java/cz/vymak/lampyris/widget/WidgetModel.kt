package cz.vymak.lampyris.widget

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.dashboard.SummaryData
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/*
 * The home screen widget "Přehled měsíce": what it stores and what it shows. Pure logic without Android types, so it
 * is unit-testable; LampyrisWidget draws it, WidgetUpdater fills it.
 */

/** An amount as stored in [WidgetSnapshot] (BigDecimal as a plain string, never a double). */
@Serializable
data class WidgetMoney(val amount: String, val code: String, val symbol: String, val decimals: Int) {
    fun toMoney(): Money = Money(BigDecimal(amount), Currency(id = "", code = code, symbol = symbol, decimals = decimals))

    companion object {
        fun of(money: Money): WidgetMoney =
            WidgetMoney(money.amount.toPlainString(), money.currency.code, money.currency.symbol, money.currency.decimals)
    }
}

/**
 * This month's figures of one data source ([dataSourceKey], AppSettings.dataSourceKey) as last loaded at [updatedAt]
 * (epoch millis): the same numbers as the Overview's tiles.
 */
@Serializable
data class WidgetSnapshot(
    val dataSourceKey: String,
    /** The month the figures belong to, "2026-12". */
    val month: String,
    val leftToSpend: WidgetMoney? = null,
    val spent: WidgetMoney? = null,
    val earned: WidgetMoney? = null,
    val updatedAt: Long,
)

/** The snapshot of [summary] and [leftToSpend] (null without budget limits) for [month] of [dataSourceKey]. */
fun widgetSnapshotOf(
    summary: SummaryData,
    leftToSpend: Money?,
    dataSourceKey: String,
    month: YearMonth,
    updatedAt: Long,
): WidgetSnapshot =
    WidgetSnapshot(
        dataSourceKey = dataSourceKey,
        month = month.toString(),
        leftToSpend = leftToSpend?.let(WidgetMoney::of),
        spent = summary.spent?.let(WidgetMoney::of),
        earned = summary.earned?.let(WidgetMoney::of),
        updatedAt = updatedAt,
    )

/** What the widget shows. */
sealed interface WidgetView {
    /** Not connected yet (or signed out): a tap opens the app. */
    data object NotConnected : WidgetView

    /** Nothing loaded yet for this data source and month. */
    data object NoData : WidgetView

    /**
     * The month's figures: [headline] is "Zbývá utratit" with budget limits, else "Utraceno tento měsíc". [hidden]
     * masks every amount (Hide amounts or the app lock is on: the home screen is visible to anyone holding the phone).
     */
    data class Figures(
        val headline: Headline,
        val main: Money?,
        val spent: Money?,
        val earned: Money?,
        val updatedAt: LocalDateTime,
        val demo: Boolean,
        val hidden: Boolean,
    ) : WidgetView

    enum class Headline { LEFT_TO_SPEND, SPENT_THIS_MONTH }
}

/**
 * The view for [settings] and the stored [snapshot] at [now]. A snapshot of another data source (after switching to
 * the demo or another server) or of another month (the first days of a month before the next refresh) is not shown.
 */
fun widgetView(
    settings: AppSettings,
    snapshot: WidgetSnapshot?,
    now: LocalDateTime,
    zone: ZoneId = ZoneId.systemDefault(),
): WidgetView {
    val key = settings.dataSourceKey ?: return WidgetView.NotConnected
    if (snapshot == null || snapshot.dataSourceKey != key || snapshot.month != YearMonth.from(now).toString()) {
        return WidgetView.NoData
    }
    val left = snapshot.leftToSpend?.toMoney()
    val spent = snapshot.spent?.toMoney()
    return WidgetView.Figures(
        headline = if (left != null) WidgetView.Headline.LEFT_TO_SPEND else WidgetView.Headline.SPENT_THIS_MONTH,
        main = left ?: spent,
        spent = spent,
        earned = snapshot.earned?.toMoney(),
        updatedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(snapshot.updatedAt), zone),
        demo = settings.connectionMode == ConnectionMode.DEMO,
        hidden = settings.hidesAmountsOutsideApp,
    )
}
