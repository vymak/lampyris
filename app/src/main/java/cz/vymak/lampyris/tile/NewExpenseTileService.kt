package cz.vymak.lampyris.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppLanguage
import cz.vymak.lampyris.ui.shell.AppShortcuts
import cz.vymak.lampyris.ui.shell.LaunchRequest

/**
 * Quick Settings tile "Nový výdaj": opens a new expense, like the launcher shortcut (the same intent, so the shell
 * waits for the connection and the app lock as for a shortcut). On the lock screen the device is unlocked first.
 */
class NewExpenseTileService : TileService() {

    /** The chosen UI language on Android 8–12 (13+ applies it to services itself). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        // The manifest label is resolved in the system language; the tile follows the app's.
        tile.label = getString(R.string.shell_shortcut_expense)
        tile.contentDescription = getString(R.string.shell_shortcut_expense_long)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = getString(R.string.app_name)
        // An action, not a switch: never shown as "on".
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::openNewExpense) else openNewExpense()
    }

    // The Intent overload runs only below API 34, where the PendingIntent one does not exist.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openNewExpense() {
        val intent = AppShortcuts.intentFor(this, LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }
}
