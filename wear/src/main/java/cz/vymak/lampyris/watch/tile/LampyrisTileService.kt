package cz.vymak.lampyris.watch.tile

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.types.LayoutColor
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.format.formatMaskedMoney
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.watch.MainActivity
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.watch.STALE_MILLIS
import cz.vymak.lampyris.watch.WatchView
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.watchView

/**
 * The tile: "Zbývá utratit" (or "Utraceno tento měsíc"), this month's spending and income, and "Otevřít". It reads the
 * stored snapshot only (no request to the phone in a tile request); a new snapshot asks for a redraw
 * (WatchSurfaces), and the tile asks again at least every hour.
 */
class LampyrisTileService : Material3TileService(allowDynamicTheme = false, defaultColorScheme = LampyrisTileColors) {

    override suspend fun MaterialScope.tileResponse(requestParams: RequestBuilders.TileRequest): TileBuilders.Tile {
        val context = this@LampyrisTileService
        WatchLanguage.init(context)
        val view = watchView(WatchStore.get(context).snapshot(), System.currentTimeMillis())
        val open = openActivity(context.packageName, MainActivity::class.java.name)
        val (title, main, secondary) = when (view) {
            WatchView.Waiting -> Triple(
                context.getString(R.string.wear_app_name),
                "–",
                context.getString(R.string.wear_waiting_title),
            )
            WatchView.NotConnected -> Triple(
                context.getString(R.string.wear_app_name),
                "–",
                context.getString(R.string.wear_not_connected_title),
            )
            is WatchView.Ready -> Triple(
                context.getString(
                    if (view.headline == WatchView.Headline.LEFT_TO_SPEND) R.string.wear_left_to_spend else R.string.wear_spent_this_month,
                ),
                tileAmount(view.main, view.hidden),
                "${context.getString(R.string.wear_expenses)} ${tileAmount(view.spent, view.hidden)}",
            )
        }
        val layout = primaryLayout(
            titleSlot = { text(title.layoutString) },
            // Under the figure, not labelForBottomSlot: that label is not drawn next to an edge button.
            mainSlot = {
                LayoutElementBuilders.Column.Builder()
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(
                        // Neither size follows the font setting (as in the library); the smaller one is for long amounts.
                        text(
                            main.layoutString,
                            typography = if (fitsTile(main, deviceConfiguration.screenWidthDp)) {
                                Typography.DISPLAY_SMALL
                            } else {
                                Typography.TITLE_LARGE
                            },
                            color = colorScheme.primary,
                            scalable = false,
                        ),
                    )
                    .addContent(
                        // With a larger font the amount goes under its label.
                        text(
                            secondary.layoutString,
                            typography = Typography.BODY_SMALL,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        ),
                    )
                    .build()
            },
            bottomSlot = {
                textEdgeButton(onClick = open, labelContent = { text(context.getString(R.string.wear_tile_open).layoutString) })
            },
        )
        return TileBuilders.Tile.Builder()
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
            .setFreshnessIntervalMillis(STALE_MILLIS)
            .build()
    }

}

/** [amount] in DISPLAY_SMALL (24 dp, a digit takes 0.56 of it) fits one line in the middle of a tile [widthDp] wide. */
fun fitsTile(amount: String, widthDp: Int): Boolean = amount.length * 24 * 0.56f <= widthDp * 0.9f

/** An amount on a tile, or "•••" while the phone hides amounts. */
internal fun tileAmount(money: Money?, hidden: Boolean): String = when {
    money == null && hidden -> formatMaskedMoney(null)
    money == null -> "–"
    hidden -> formatMaskedMoney(money.currency)
    else -> formatMoney(money)
}

/** Tapping opens [className] of [packageName]; [route] (MainActivity.EXTRA_ROUTE) opens one of its screens. */
internal fun openActivity(packageName: String, className: String, route: String? = null): ModifiersBuilders.Clickable {
    val activity = ActionBuilders.AndroidActivity.Builder()
        .setPackageName(packageName)
        .setClassName(className)
    if (route != null) {
        activity.addKeyToExtraMapping(
            MainActivity.EXTRA_ROUTE,
            ActionBuilders.AndroidStringExtra.Builder().setValue(route).build(),
        )
    }
    return ModifiersBuilders.Clickable.Builder()
        .setId("open")
        .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity.build()).build())
        .build()
}

/** Lampyris Dark (as the watch app), not the watch's dynamic colours: Glow Cyan figure, cyan button. */
internal val LampyrisTileColors = ColorScheme(
    primary = LayoutColor(0xFF00D4B2.toInt()),
    onPrimary = LayoutColor(0xFF081E26.toInt()),
    primaryContainer = LayoutColor(0xFF00D4B2.toInt()),
    onPrimaryContainer = LayoutColor(0xFF081E26.toInt()),
    onSurfaceVariant = LayoutColor(0xFF9DB4BC.toInt()),
)
