package cz.vymak.lampyris.ui.common

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * True while the app shows the user's own data kept only in this phone
 * ([cz.vymak.lampyris.domain.ConnectionMode.LOCAL]), provided by AppRoot. Every function is there in this mode; only
 * the few places read it where a limit or an advice comes from the server (its API, its web interface). The demo
 * behaves like a server.
 */
val LocalOfflineData = staticCompositionLocalOf { false }

/**
 * True when the app's own ledger makes the recurring transactions, so in the demo as well. Their dates go by the calendar
 * then, see [cz.vymak.lampyris.domain.model.Recurrence.byCalendar].
 */
val LocalOwnLedger = staticCompositionLocalOf { false }
