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
        val open = ModifiersBuilders.Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(context.packageName)
                            .setClassName(MainActivity::class.java.name)
                            .build(),
                    )
                    .build(),
            )
            .build()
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
                amount(view.main, view.hidden),
                "${context.getString(R.string.wear_expenses)} ${amount(view.spent, view.hidden)}",
            )
        }
        val layout = primaryLayout(
            titleSlot = { text(title.layoutString) },
            // Under the figure, not labelForBottomSlot: that label is not drawn next to an edge button.
            mainSlot = {
                LayoutElementBuilders.Column.Builder()
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(text(main.layoutString, typography = Typography.DISPLAY_SMALL, color = colorScheme.primary))
                    .addContent(
                        text(secondary.layoutString, typography = Typography.BODY_SMALL, color = colorScheme.onSurfaceVariant),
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

    private fun amount(money: cz.vymak.lampyris.domain.model.Money?, hidden: Boolean): String = when {
        money == null && hidden -> formatMaskedMoney(null)
        money == null -> "–"
        hidden -> formatMaskedMoney(money.currency)
        else -> formatMoney(money)
    }
}

/** Lampyris Dark (as the watch app), not the watch's dynamic colours: Glow Cyan figure, cyan button. */
private val LampyrisTileColors = ColorScheme(
    primary = LayoutColor(0xFF00D4B2.toInt()),
    onPrimary = LayoutColor(0xFF081E26.toInt()),
    primaryContainer = LayoutColor(0xFF00D4B2.toInt()),
    onPrimaryContainer = LayoutColor(0xFF081E26.toInt()),
    onSurfaceVariant = LayoutColor(0xFF9DB4BC.toInt()),
)
