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

/** Accounts on the tile at most, on a large screen with the default font size. */
const val TILE_ACCOUNTS: Int = 3

/**
 * How many accounts fit the tile between its title and its button on a screen [heightDp] high with the user's
 * [fontScale]: fewer on a small screen or with a larger font than [TILE_ACCOUNTS]. One more would run under the button.
 */
fun tileAccountCount(heightDp: Int, fontScale: Float): Int {
    val room = heightDp - TILE_FRAME_DP - LINE_DP * fontScale
    return (room / (2 * LINE_DP * fontScale)).toInt().coerceIn(1, TILE_ACCOUNTS)
}

/** ProtoLayout's `primaryLayout` without its title: the app icon and margins (37 dp) and the edge button (53 dp). */
private const val TILE_FRAME_DP = 90f

/** Line height of the title, of an account's name (LABEL_SMALL) and of its balance (TITLE_SMALL). */
private const val LINE_DP = 16f

/** The accounts the tile shows: the first [count] in the phone app's order. */
fun tileAccounts(view: WatchView.Ready, count: Int): List<AccountRow> = view.accounts.take(count)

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
        val device = deviceConfiguration
        fun message(id: Int) = text(context.getString(id).layoutString, color = dim, maxLines = 3)
        when {
            view == WatchView.Waiting ->
                content.addContent(message(R.string.wear_waiting_title))
            view == WatchView.NotConnected ->
                content.addContent(message(R.string.wear_not_connected_title))
            view is WatchView.Ready && view.accounts.isEmpty() ->
                content.addContent(message(R.string.wear_no_accounts))
            view is WatchView.Ready -> for (account in tileAccounts(view, tileAccountCount(device.screenHeightDp, device.fontScale))) {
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
