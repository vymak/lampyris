package cz.vymak.lampyris.ui.regular

import cz.vymak.lampyris.domain.DayFindings
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.ui.history.HistoryEntry
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

/*
 * The one card of the Overview that says something was found: a regular payment got dearer or did not come, or it is the
 * time of the year in review. Pure; the design is in docs/PLUS_NOTES.md, section 3.
 */

/** The review is offered from this day of December to the end of January. */
private const val REVIEW_FROM_DECEMBER = 20

/** A year with fewer months with transactions is not worth a review. */
private const val REVIEW_MIN_MONTHS = 3

/** The year to look back at on [today]; null outside the turn of the year. */
internal fun reviewYear(today: LocalDate): Int? = when {
    today.month == Month.DECEMBER && today.dayOfMonth >= REVIEW_FROM_DECEMBER -> today.year
    today.month == Month.JANUARY -> today.year - 1
    else -> null
}

internal fun dayFindings(data: MonitorData, entries: List<HistoryEntry>, today: LocalDate): DayFindings = DayFindings(
    day = today,
    dearer = data.changes.filter { it.change.difference.signum() > 0 }.map { "dearer:${it.key}:${it.change.since}" }.toSet(),
    missing = data.missing.map { "missing:${it.key}:${it.expected}" }.toSet(),
    reviewYear = reviewYear(today)?.takeIf { year ->
        entries.filter { it.date.year == year && !it.date.isAfter(today) }.distinctBy { YearMonth.from(it.date) }.size >= REVIEW_MIN_MONTHS
    },
)

/** What the card is about; [keys] are what closing it forgets. */
sealed interface Finding {
    val keys: Set<String>

    data class Dearer(override val keys: Set<String>) : Finding

    data class Missing(override val keys: Set<String>) : Finding

    data class Review(val year: Int) : Finding {
        override val keys: Set<String> get() = setOf("review:$year")
    }
}

/** The most important finding of [today]'s check the user has not closed yet. An older check says nothing any more. */
internal fun InsightChoices.finding(today: LocalDate): Finding? {
    val found = findings?.takeIf { it.day == today } ?: return null
    val dearer = found.dearer - closedFindings
    val missing = found.missing - closedFindings
    return when {
        dearer.isNotEmpty() -> Finding.Dearer(dearer)
        missing.isNotEmpty() -> Finding.Missing(missing)
        else -> found.reviewYear?.let(Finding::Review)?.takeIf { it.keys.none(closedFindings::contains) }
    }
}

/** How many payments of [today]'s check are worth a look in the payment monitor; 0 also before the check. */
internal fun InsightChoices.paymentFindings(today: LocalDate): Int =
    findings?.takeIf { it.day == today }?.let { it.dearer.size + it.missing.size } ?: 0
