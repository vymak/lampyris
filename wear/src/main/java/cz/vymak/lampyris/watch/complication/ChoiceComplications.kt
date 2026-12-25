package cz.vymak.lampyris.watch.complication

import android.content.Context
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.watch.AccountRow
import cz.vymak.lampyris.watch.BudgetRow
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.watch.WatchView
import cz.vymak.lampyris.watch.chosenByName
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.watchView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDateTime

/*
 * Complications with one budget, one account's balance and today's spending. The budget and the account are chosen
 * when the complication is added to a watch face (ComplicationConfigActivity); without a choice the first one shows.
 * A watch face shows them to anyone who looks: with hidden amounts they show "•••" (and no gauge).
 */

internal fun previewCurrency(): Currency = if (AppTexts.isCzech) {
    Currency(id = "", code = "CZK", symbol = "Kč", decimals = 2)
} else {
    Currency(id = "", code = "USD", symbol = "$", decimals = 2)
}

private fun previewView(
    budgets: List<BudgetRow> = emptyList(),
    accounts: List<AccountRow> = emptyList(),
    spentToday: Money? = null,
) = WatchView.Ready(
    headline = WatchView.Headline.LEFT_TO_SPEND,
    main = null,
    spent = null,
    earned = null,
    hidden = false,
    demo = false,
    stale = false,
    updatedAt = LocalDateTime.now(),
    transactions = emptyList(),
    accounts = accounts,
    budgets = budgets,
    budgetRatio = null,
    spentToday = spentToday,
)

/** Base of the complications that show the figures of the stored snapshot. */
abstract class SnapshotComplicationService : SuspendingComplicationDataSourceService() {

    abstract fun data(context: Context, type: ComplicationType, view: WatchView, choice: String?): ComplicationData

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        WatchLanguage.init(this)
        val store = WatchStore.get(this)
        val view = watchView(store.snapshot(), System.currentTimeMillis())
        return data(this, request.complicationType, view, store.complicationChoice(request.complicationInstanceId))
    }

    override fun onComplicationDeactivated(complicationInstanceId: Int) {
        val store = WatchStore.get(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            store.setComplicationChoice(complicationInstanceId, null)
        }
    }
}

/** One budget: SHORT_TEXT with the share spent, RANGED_VALUE as a gauge of it. */
class BudgetComplicationService : SnapshotComplicationService() {

    override fun data(context: Context, type: ComplicationType, view: WatchView, choice: String?): ComplicationData {
        val ready = view as? WatchView.Ready ?: return NoDataComplicationData()
        val budget = chosenByName(ready.budgets, choice) { it.name } ?: return NoDataComplicationData()
        val percent = if (ready.hidden) MASKED else formatPercent(budget.ratio * 100)
        val description = if (ready.hidden) {
            context.getString(R.string.wear_complication_hidden)
        } else {
            "${budget.name} $percent"
        }
        val tap = openAppIntent(context)
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(percent), plain(description))
                .setTitle(plain(budget.name))
                .setTapAction(tap)
                .build()
            ComplicationType.RANGED_VALUE -> {
                if (ready.hidden) return NoDataComplicationData()
                RangedValueComplicationData.Builder(
                    budget.ratio.coerceIn(0.0, 1.0).toFloat(),
                    0f,
                    1f,
                    plain(description),
                )
                    .setText(plain(percent))
                    .setTitle(plain(budget.name))
                    .setTapAction(tap)
                    .build()
            }
            else -> NoDataComplicationData()
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData {
        WatchLanguage.init(this)
        val name = getString(R.string.wear_preview_budget)
        return data(this, type, previewView(budgets = listOf(BudgetRow(name, 0.62, null, null, null))), choice = null)
    }
}

/** One account's balance: SHORT_TEXT compact, LONG_TEXT in full, with the account's name as the title. */
class AccountBalanceComplicationService : SnapshotComplicationService() {

    override fun data(context: Context, type: ComplicationType, view: WatchView, choice: String?): ComplicationData {
        val ready = view as? WatchView.Ready ?: return NoDataComplicationData()
        val account = chosenByName(ready.accounts, choice) { it.name } ?: return NoDataComplicationData()
        val balance = account.balance
        val description = if (ready.hidden || balance == null) {
            context.getString(R.string.wear_complication_hidden)
        } else {
            "${account.name} ${formatMoney(balance)}"
        }
        val tap = openAppIntent(context)
        return when (type) {
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(plain(complicationText(balance, ready.hidden)), plain(description))
                    .setTitle(plain(account.name))
                    .setTapAction(tap)
                    .build()
            ComplicationType.LONG_TEXT -> {
                val text = if (ready.hidden || balance == null) MASKED else formatMoney(balance)
                LongTextComplicationData.Builder(plain(text), plain(description))
                    .setTitle(plain(account.name))
                    .setTapAction(tap)
                    .build()
            }
            else -> NoDataComplicationData()
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData {
        WatchLanguage.init(this)
        val name = getString(R.string.wear_preview_account)
        return data(
            this,
            type,
            previewView(accounts = listOf(AccountRow(name, Money(BigDecimal("24310.55"), previewCurrency())))),
            choice = null,
        )
    }
}

/** Spent today (SHORT_TEXT, compact). */
class SpentTodayComplicationService : SnapshotComplicationService() {

    override fun data(context: Context, type: ComplicationType, view: WatchView, choice: String?): ComplicationData {
        val ready = view as? WatchView.Ready ?: return NoDataComplicationData()
        if (type != ComplicationType.SHORT_TEXT) return NoDataComplicationData()
        val title = context.getString(R.string.wear_complication_title_today)
        val spent = ready.spentToday
        val value = complicationText(spent, ready.hidden)
        val description = if (ready.hidden) {
            context.getString(R.string.wear_complication_hidden)
        } else {
            context.getString(R.string.wear_complication_today_label) + " " + (spent?.let(::formatMoney) ?: value)
        }
        return ShortTextComplicationData.Builder(plain(value), plain(description))
            .setTitle(plain(title))
            .setTapAction(openAppIntent(context))
            .build()
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData {
        WatchLanguage.init(this)
        return data(this, type, previewView(spentToday = Money(BigDecimal("842.50"), previewCurrency())), choice = null)
    }
}

private const val MASKED = "•••"
