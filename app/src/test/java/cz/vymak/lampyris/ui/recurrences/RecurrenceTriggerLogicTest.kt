package cz.vymak.lampyris.ui.recurrences

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** The date chooser of "Vytvořit teď" (docs/PHASE4_NOTES.md D.5) and its warnings. */
class RecurrenceTriggerLogicTest {

    private val today = LocalDate.of(2026, 12, 10)
    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")

    private fun d(text: String): LocalDate = LocalDate.parse(text)

    /** Monthly on [moment] since 1 Oct 2026; [occurrences] are the server's future dates. */
    private fun recurrence(
        moment: String = "5",
        type: RepetitionType = RepetitionType.MONTHLY,
        latest: LocalDate? = d("2026-11-05"),
        occurrences: List<LocalDate> = listOf(d("2027-01-05"), d("2027-02-05")),
        weekend: WeekendHandling = WeekendHandling.KEEP,
        skip: Int = 0,
        active: Boolean = true,
        firstDate: LocalDate = d("2026-10-01"),
        repeatUntil: LocalDate? = null,
    ) = Recurrence(
        id = "12",
        type = TransactionType.WITHDRAWAL,
        title = "Časopis",
        description = null,
        firstDate = firstDate,
        latestDate = latest,
        repeatUntil = repeatUntil,
        nrOfRepetitions = null,
        applyRules = true,
        active = active,
        notes = null,
        repetitions = listOf(
            RecurrenceRepetition(
                id = "1",
                type = type,
                moment = moment,
                skip = skip,
                weekend = weekend,
                description = null,
                occurrences = occurrences,
            ),
        ),
        transactions = listOf(
            RecurrenceTransaction(
                id = "18", amount = BigDecimal("750"), currency = czk, foreignAmount = null, foreignCurrencyCode = null,
                description = "Předplatné", sourceId = "1", sourceName = "Běžný účet", destinationId = "2",
                destinationName = "Vydavatel", categoryId = null, categoryName = null, budgetId = null, budgetName = null,
                subscriptionId = null, subscriptionName = null, piggyBankId = null, tags = emptyList(),
            ),
        ),
    )

    @Test
    fun theConfirmationSaysWhetherTheRulesWillRun() {
        val on = recurrence()
        val off = on.copy(applyRules = false)
        assertEquals(R.string.recur_trigger_confirm_text, on.triggerConfirmText(offline = true))
        assertEquals(R.string.local_recur_trigger_no_rules, off.triggerConfirmText(offline = true))
        // A server ignores the switch.
        assertEquals(R.string.recur_trigger_confirm_text, off.triggerConfirmText(offline = false))
    }

    private fun group(id: String, date: OffsetDateTime) = TransactionGroup(
        id = id,
        title = null,
        splits = listOf(
            TransactionSplit(
                journalId = "j$id", type = TransactionType.WITHDRAWAL, date = date, amount = BigDecimal("750"),
                currency = czk, foreignAmount = null, foreignCurrency = null, description = "Předplatné", sourceId = "1",
                sourceName = "Běžný účet", sourceType = "Asset account", destinationId = "2", destinationName = "Vydavatel",
                destinationType = "Expense account", categoryId = null, categoryName = null, budgetId = null,
                budgetName = null, subscriptionId = null, subscriptionName = null, tags = emptyList(), notes = null,
                reconciled = false, hasAttachments = false, order = 0,
            ),
        ),
    )

    @Test
    fun defaultIsTheMostRecentMissedOccurrence() {
        // latest_date 5 Nov: the cron missed 5 Dec.
        assertEquals(d("2026-12-05"), recurrence().defaultTriggerDate(today, emptySet(), emptySet()))
        // Never created at all: still the most recent one, not the oldest.
        assertEquals(d("2026-12-05"), recurrence(latest = null).defaultTriggerDate(today, emptySet(), emptySet()))
        // Today's occurrence (the cron did not run yet) counts too.
        assertEquals(today, recurrence(moment = "10").defaultTriggerDate(today, emptySet(), emptySet()))
    }

    @Test
    fun defaultSkipsOccurrencesWithAKnownTransaction() {
        val missed = recurrence(latest = d("2026-10-05"))
        // A cron-made transaction is dated on its occurrence (midnight): 5 Dec has one, 5 Nov is still missing.
        val created = createdTransactionDates(listOf(group("1", OffsetDateTime.of(2026, 12, 5, 0, 0, 0, 0, ZoneOffset.ofHours(1)))))
        assertEquals(setOf(d("2026-12-05")), created)
        assertEquals(d("2026-11-05"), missed.defaultTriggerDate(today, created, emptySet()))
        // Triggered in this session: skipped as well; with nothing missed the next upcoming occurrence is offered.
        assertEquals(d("2027-01-05"), missed.defaultTriggerDate(today, created, setOf(d("2026-11-05"))))
    }

    @Test
    fun defaultFallsBackToTheNextOccurrenceThenToToday() {
        val upToDate = recurrence(latest = d("2026-12-05"))
        assertEquals(d("2027-01-05"), upToDate.defaultTriggerDate(today, emptySet(), emptySet()))
        assertEquals(today, upToDate.copy(repetitions = upToDate.repetitions.map { it.copy(occurrences = emptyList()) })
            .defaultTriggerDate(today, emptySet(), emptySet()))
        // A moment the app cannot read: unsure, so today.
        assertEquals(today, recurrence(moment = "x").defaultTriggerDate(today, emptySet(), emptySet()))
    }

    @Test
    fun defaultHonoursWeekendHandlingSkipAndTheEndDate() {
        // 6 Dec 2026 is a Sunday: moved to Friday 4 Dec.
        assertEquals(
            d("2026-12-04"),
            recurrence(moment = "6", weekend = WeekendHandling.PREVIOUS_FRIDAY).defaultTriggerDate(today, emptySet(), emptySet()),
        )
        // Skipped weekend occurrence: the 6 Nov one (Friday) is the most recent.
        assertEquals(
            d("2026-11-06"),
            recurrence(moment = "6", weekend = WeekendHandling.SKIP, latest = null).defaultTriggerDate(today, emptySet(), emptySet()),
        )
        // Every second month from October: 5 Oct, 5 Dec.
        assertEquals(d("2026-12-05"), recurrence(skip = 1, latest = null).defaultTriggerDate(today, emptySet(), emptySet()))
        assertEquals(
            d("2026-11-05"),
            recurrence(latest = null, repeatUntil = d("2026-11-30")).defaultTriggerDate(today, emptySet(), emptySet()),
        )
    }

    @Test
    fun warningsExplainWhyTheServerWouldCreateNothing() {
        val r = recurrence()
        val none = emptySet<LocalDate>()
        assertNull(r.triggerDateIssue(d("2026-12-05"), none, none))
        assertNull(r.triggerDateIssue(d("2027-01-05"), none, none), "creating an upcoming one early is allowed")
        assertEquals(TriggerDateIssue.NOT_SCHEDULED, r.triggerDateIssue(d("2026-12-04"), none, none))
        assertEquals(TriggerDateIssue.ALREADY_PROCESSED, r.triggerDateIssue(d("2026-11-05"), none, none))
        assertEquals(TriggerDateIssue.BEFORE_FIRST_DATE, r.triggerDateIssue(d("2026-09-05"), none, none))
        assertEquals(TriggerDateIssue.AFTER_END, r.copy(repeatUntil = d("2026-12-31")).triggerDateIssue(d("2027-01-05"), none, none))
        assertEquals(TriggerDateIssue.ALREADY_CREATED, r.triggerDateIssue(d("2026-12-05"), none, setOf(d("2026-12-05"))))
        assertEquals(TriggerDateIssue.INACTIVE, recurrence(active = false).triggerDateIssue(d("2026-12-05"), none, none))
        // Unknown schedule: no claim about the date.
        assertNull(recurrence(moment = "x").triggerDateIssue(d("2026-12-04"), none, none))
    }

    @Test
    fun scheduledDatesFollowTheServerCalendar() {
        val weekly = recurrence(type = RepetitionType.WEEKLY, moment = "1", skip = 1, latest = null, firstDate = d("2026-11-30"))
        assertEquals(true, weekly.isScheduledOn(d("2026-11-30")))
        assertEquals(false, weekly.isScheduledOn(d("2026-12-07")), "every second week")
        assertEquals(true, weekly.isScheduledOn(d("2026-12-14")))
        assertEquals(listOf(d("2026-11-30")), weekly.triggerablePastOccurrences(today))
        assertNull(recurrence(moment = "x").isScheduledOn(d("2026-12-05")))
    }

    @Test
    fun aPaymentMadeEarlyIsNotOfferedAgain() {
        // Only the app's own ledger tells for which date a transaction of today was made.
        val early = recurrence(latest = d("2026-12-05")).copy(createdOccurrences = mapOf(d("2027-01-05") to today))
        assertEquals(d("2027-02-05"), early.defaultTriggerDate(today, setOf(today), emptySet()))
        assertEquals(TriggerDateIssue.ALREADY_CREATED, early.triggerDateIssue(d("2027-01-05"), setOf(today), emptySet()))
        assertNull(early.triggerDateIssue(d("2027-02-05"), setOf(today), emptySet()))
    }

    @Test
    fun theOwnLedgerHasTheMonthAServerLeavesOut() {
        val server = recurrence(latest = null, firstDate = d("2026-10-31"))
        val ledger = server.copy(byCalendar = true)
        assertEquals(listOf(false, true), listOf(server, ledger).map { it.isScheduledOn(d("2026-11-05")) })
        assertEquals(listOf(d("2026-12-05")), server.triggerablePastOccurrences(today))
        assertEquals(listOf(d("2026-11-05"), d("2026-12-05")), ledger.triggerablePastOccurrences(today))
    }
}
