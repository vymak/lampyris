package cz.vymak.lampyris.watch.tile

import androidx.wear.protolayout.LayoutElementBuilders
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
import androidx.wear.protolayout.TimelineBuilders
import cz.vymak.lampyris.watch.AccountRow
import cz.vymak.lampyris.watch.MainActivity
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.watch.STALE_MILLIS
import cz.vymak.lampyris.watch.WatchView
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.watchView

/** Accounts on the tile: as many as fit the round screen with a name line and a balance line each. */
const val TILE_ACCOUNTS: Int = 3

/** The accounts the tile shows: the first [TILE_ACCOUNTS] in the phone app's order. */
fun tileAccounts(view: WatchView.Ready): List<AccountRow> = view.accounts.take(TILE_ACCOUNTS)

/**
 * The tile "Lampyris: účty": the balances of the first accounts (••• while hidden, coral when negative) and "Otevřít",
 * which opens the watch app's account list. Like [LampyrisTileService] it reads only the stored snapshot.
 */
class AccountsTileService : Material3TileService(allowDynamicTheme = false, defaultColorScheme = LampyrisTileColors) {

    override suspend fun MaterialScope.tileResponse(requestParams: RequestBuilders.TileRequest): TileBuilders.Tile {
        val context = this@AccountsTileService
        WatchLanguage.init(context)
        val view = watchView(WatchStore.get(context).snapshot(), System.currentTimeMillis())
        val content = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        val dim = colorScheme.onSurfaceVariant
        when {
            view == WatchView.Waiting ->
                content.addContent(text(context.getString(R.string.wear_waiting_title).layoutString, color = dim))
            view == WatchView.NotConnected ->
                content.addContent(text(context.getString(R.string.wear_not_connected_title).layoutString, color = dim))
            view is WatchView.Ready && view.accounts.isEmpty() ->
                content.addContent(text(context.getString(R.string.wear_no_accounts).layoutString, color = dim))
            view is WatchView.Ready -> for (account in tileAccounts(view)) {
                val balance = account.balance
                val negative = !view.hidden && balance != null && balance.amount.signum() < 0
                content.addContent(text(account.name.layoutString, typography = Typography.LABEL_SMALL, color = dim))
                content.addContent(
                    text(
                        tileAmount(balance, view.hidden).layoutString,
                        typography = Typography.TITLE_SMALL,
                        color = if (negative) ExpenseCoral else colorScheme.primary,
                    ),
                )
            }
        }
        val open = openActivity(context.packageName, MainActivity::class.java.name, MainActivity.ROUTE_ACCOUNTS)
        val layout = primaryLayout(
            titleSlot = { text(context.getString(R.string.wear_accounts).layoutString) },
            mainSlot = { content.build() },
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

/** Expense Coral, for a negative balance. */
private val ExpenseCoral = LayoutColor(0xFFFF5A5F.toInt())
