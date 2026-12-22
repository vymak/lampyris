package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * What a change of the data means outside the screens. Something the user saved counts as the day's entry (for the daily
 * reminder's "Skip after today's entry"). Any change, also one the offline data made by itself (a recurring transaction,
 * an automatic limit, a restored backup), may push a budget over 80 % or a balance under its limit and makes the widget
 * and the watch out of date.
 */
internal class ChangeFollower(
    private val settings: SettingsRepository,
    private val notifications: NotificationSettingsRepository,
    private val checkSoon: (needsNetwork: Boolean) -> Unit,
    /** Brings the widget and the watch up to date. */
    private val refreshOutside: suspend () -> Unit,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    /** Follows what the user wrote ([entries]) and everything that changed ([changes], including the entries). */
    suspend fun follow(entries: Flow<Unit>, changes: Flow<Unit>) = coroutineScope {
        launch { entries.collect { runCatching { notifications.setLastEntryDate(today()) } } }
        launch {
            changes.collect {
                runCatching {
                    val prefs = notifications.settings.first().prefs
                    val mode = settings.settings.first().connectionMode
                    if (mode.checksInBackground && (prefs.budgets || prefs.lowBalance)) checkSoon(mode.needsNetwork)
                }
                runCatching { refreshOutside() }
            }
        }
    }
}
