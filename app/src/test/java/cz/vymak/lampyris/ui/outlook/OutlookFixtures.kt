package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.account
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.history

/* Builders for the rules shared with Lampyris web, whose tests have the same data and numbers. */

internal fun outlookSource(
    entries: List<HistoryEntry>,
    accounts: List<Account> = listOf(account("a", "10000")),
    subscriptions: List<Subscription> = emptyList(),
    recurrences: List<Recurrence> = emptyList(),
    from: String = "2025-11-17",
) = OutlookSource(history(entries, from), accounts, subscriptions, recurrences, CZK)

/** The outlook of the everyday accounts. */
internal fun OutlookSource.look(horizon: Int = 30): Outlook = checkNotNull(outlook(this, checkNotNull(outlookScope(accounts, null, CZK)), horizon))

internal fun Outlook.kinds(): List<String> = events.map { it.kind.name }.sorted()

internal fun Outlook.unknownDays(): Int? = events.singleOrNull { it.kind == OutlookEventKind.UNKNOWN_DAYS }?.effect?.toInt()

/** [amount] every [step] days until [until]: in one shop, or once a week in another one every time, so that nothing repeats. */
internal fun spent(until: String, step: Int = 2, count: Int = 61, from: String = "a", amount: (Int) -> Int): List<HistoryEntry> = (0 until count).map { i ->
    val shop = if (step < 7) "Potraviny" else "Obchod ${'a' + i % 26}${if (i > 25) 'x' else 'y'}z"
    entry(day(until).minusDays(step.toLong() * i).toString(), "${amount(i)}", shop, account = from)
}

/** 700 a week, always somewhere else. */
internal fun weeklyShopping(weeks: Int = 14): List<HistoryEntry> = spent(TODAY.toString(), step = 7, count = weeks) { 700 }
