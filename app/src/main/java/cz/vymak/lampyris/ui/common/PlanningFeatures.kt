package cz.vymak.lampyris.ui.common

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * [cz.vymak.lampyris.domain.ConnectionMode.hasPlanning] of the current data source, provided by AppRoot. False in the
 * offline mode: screens then leave out budgets, piggy banks, subscriptions, rules, recurring transactions, attachments
 * and transaction links.
 */
val LocalHasPlanning = staticCompositionLocalOf { true }
