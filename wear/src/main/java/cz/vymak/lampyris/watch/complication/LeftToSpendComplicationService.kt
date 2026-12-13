package cz.vymak.lampyris.watch.complication

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.watch.MainActivity
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.watch.WatchView
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.watchView
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * Complication "Zbývá utratit" for watch faces: SHORT_TEXT with the compact amount, RANGED_VALUE with how much of the
 * budget limits is spent. A watch face shows it to anyone who looks, so with hidden amounts it shows "•••". Updates
 * are pushed when a new snapshot arrives (UPDATE_PERIOD_SECONDS 0 in the manifest).
 */
class LeftToSpendComplicationService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        WatchLanguage.init(this)
        val view = watchView(WatchStore.get(this).snapshot(), System.currentTimeMillis())
        return complicationData(this, request.complicationType, view)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        val czk = Currency(id = "", code = "CZK", symbol = "Kč", decimals = 2)
        val preview = WatchView.Ready(
            headline = WatchView.Headline.LEFT_TO_SPEND,
            main = Money(BigDecimal("8343.60"), czk),
            spent = null,
            earned = null,
            hidden = false,
            demo = false,
            stale = false,
            updatedAt = LocalDateTime.now(),
            transactions = emptyList(),
            accounts = emptyList(),
            budgets = emptyList(),
            budgetRatio = 0.62,
        )
        return complicationData(this, type, preview)
    }
}

private fun complicationData(context: Context, type: ComplicationType, view: WatchView): ComplicationData {
    val ready = view as? WatchView.Ready ?: return NoDataComplicationData()
    val main = ready.main
    val value = complicationText(main, ready.hidden)
    val title = context.getString(
        if (ready.headline == WatchView.Headline.LEFT_TO_SPEND) R.string.wear_complication_title else R.string.wear_complication_title_spent,
    )
    val description = if (ready.hidden) {
        context.getString(R.string.wear_complication_hidden)
    } else {
        "$title $value"
    }
    val tap = openAppIntent(context)
    return when (type) {
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(value), plain(description))
            .setTitle(plain(title))
            .setTapAction(tap)
            .build()
        ComplicationType.RANGED_VALUE -> {
            // A watch face shows the gauge to anyone: with hidden amounts not even the share of the budgets.
            val ratio = ready.budgetRatio?.takeUnless { ready.hidden } ?: return NoDataComplicationData()
            RangedValueComplicationData.Builder(ratio.coerceIn(0.0, 1.0).toFloat(), 0f, 1f, plain(description))
                .setText(plain(value))
                .setTitle(plain(title))
                .setTapAction(tap)
                .build()
        }
        else -> NoDataComplicationData()
    }
}

/** Compact, without the symbol ("8,3 tis.", "8.3k"; a short text fits about 7 characters), "•••" while hidden. */
internal fun complicationText(money: Money?, hidden: Boolean): String = when {
    hidden -> "•••"
    money == null -> "–"
    else -> cz.vymak.lampyris.ui.format.formatMoneyCompact(money.amount)
}

internal fun plain(text: String) = PlainComplicationText.Builder(text).build()

/** Tapping a complication opens the app. */
internal fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java),
    PendingIntent.FLAG_IMMUTABLE,
)
