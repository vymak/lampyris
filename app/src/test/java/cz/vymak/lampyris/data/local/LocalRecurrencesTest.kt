package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.parseRepetitionRule
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.history.entriesOf
import cz.vymak.lampyris.ui.recurrences.TriggerDateIssue
import cz.vymak.lampyris.ui.recurrences.defaultTriggerDate
import cz.vymak.lampyris.ui.recurrences.isScheduledOn
import cz.vymak.lampyris.ui.recurrences.previewOccurrences
import cz.vymak.lampyris.ui.recurrences.toDraft
import cz.vymak.lampyris.ui.recurrences.triggerDateIssue
import cz.vymak.lampyris.ui.regular.regularPayments
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Recurring transactions of the offline mode: what is due comes by itself with the first read, once, on its day, whatever
 * happens to the phone, its clock and its time zone in between.
 */
class LocalRecurrencesTest {

    @TempDir
    lateinit var directory: File

    /** The phone's clock: it goes on while the app runs, and it can be wrong. */
    private class PhoneClock(var now: Instant, var place: ZoneId) : Clock() {
        override fun getZone(): ZoneId = place
        override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
        override fun instant(): Instant = now
    }

    private class CountingStore(private val store: MemoryStore) : LocalStore by store {
        var loads = 0
        override fun load(): List<StoredRecord> = store.load().also { loads++ }
    }

    private val prague = ZoneId.of("Europe/Prague")
    private val clock = PhoneClock(Instant.parse("2026-12-20T09:00:00Z"), prague)
    private val store = MemoryStore()
    private val counting = CountingStore(store)
    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository
    private lateinit var bank: Account
    private lateinit var landlord: Account

    @BeforeEach
    fun restart() {
        repository = LocalFireflyRepository(counting, LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
    }

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        repository.create("CZK")
        bank = asset("Banka")
        landlord = management.createAccount(AccountDraft(name = "Pronajímatel", type = AccountType.EXPENSE))
        block()
    }

    private suspend fun asset(name: String) = management.createAccount(
        AccountDraft(
            name = name, type = AccountType.ASSET, role = AccountRole.DEFAULT, openingBalance = BigDecimal("100000"),
            openingBalanceDate = LocalDate.of(2026, 1, 1),
        ),
    )

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun days(vararg texts: String) = texts.map(::day)

    /** The clock shows [date] while the app runs. */
    private fun at(date: String, time: String = "10:00") {
        clock.now = day(date).atTime(LocalTime.parse(time)).atZone(clock.zone).toInstant()
    }

    /** The app is closed and opened again on [date], which may also be an earlier day. */
    private fun openOn(date: String) {
        at(date)
        restart()
    }

    private suspend fun recurrence(
        first: String,
        moment: String = day(first).dayOfMonth.toString(),
        type: RepetitionType = RepetitionType.MONTHLY,
        title: String = "Nájem",
        weekend: WeekendHandling = WeekendHandling.KEEP,
        skip: Int = 0,
        change: (RecurrenceDraft) -> RecurrenceDraft = { it },
    ): Recurrence = management.createRecurrence(
        change(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = title, firstDate = day(first), repetitionType = type,
                repetitionMoment = moment, repetitionSkip = skip, weekend = weekend, amount = BigDecimal("900"),
                transactionDescription = title, sourceId = bank.id, destinationId = landlord.id,
            ),
        ),
    )

    private suspend fun daily(first: String, title: String = "Pečivo") = recurrence(first, "", RepetitionType.DAILY, title)

    private suspend fun edit(recurrence: Recurrence, change: (RecurrenceDraft) -> RecurrenceDraft) =
        management.updateRecurrence(recurrence.id, change(checkNotNull(management.recurrence(recurrence.id).toDraft())))

    private suspend fun ofRecurrence(recurrence: Recurrence): List<TransactionGroup> {
        val first = management.recurrenceTransactions(recurrence.id, 1)
        return (1..first.totalPages).flatMap { management.recurrenceTransactions(recurrence.id, it).items }.sortedBy { it.date }
    }

    /** The days the transactions of [recurrence] are dated on, the same in memory and in the store. */
    private suspend fun made(recurrence: Recurrence): List<LocalDate> {
        val shown = ofRecurrence(recurrence)
        val stored = LedgerRecords.ledgerOf(store.load())
        assertEquals(
            shown.map { it.id }.toSet(),
            stored.recurrenceOfGroup.filterValues { it == recurrence.id }.keys.filter { id -> stored.groups.any { it.id == id } }.toSet(),
            "stored as shown",
        )
        return shown.map { it.date.toLocalDate() }
    }

    /** The user answers the question about the date: the one the phone shows is right. */
    private suspend fun rightDate() {
        repository.catchUp()
        repository.confirmToday(checkNotNull(repository.dateDoubt.value))
    }

    private suspend fun balance() = repository.account(bank.id).balance.stripTrailingZeros().toPlainString()

    private suspend fun spend(amount: String = "1", on: OffsetDateTime = OffsetDateTime.now(clock)): TransactionGroup =
        repository.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(SplitDraft(date = on, amount = BigDecimal(amount), description = "Nákup", sourceId = bank.id, destinationName = "Obchod")),
            ),
        )

    // ---- What was missed ----

    @Test
    fun `an app closed for ten weeks makes every payment on its day`() = offline {
        val category = management.createCategory(CategoryDraft(name = "Bydlení"))
        val budget = management.createBudget(BudgetDraft(name = "Domácnost"))
        val rent = recurrence("2026-12-28") { it.copy(categoryId = category.id, budgetId = budget.id, tags = listOf("doma")) }
        openOn("2027-02-28")
        assertEquals(days("2026-12-28", "2027-01-28", "2027-02-28"), made(rent))
        val latest = ofRecurrence(rent).last()
        assertNull(latest.title)
        assertEquals("2027-02-28T00:00+01:00", latest.date.toString())
        assertEquals(listOf("Nájem", "Bydlení", "Domácnost"), latest.first.let { listOf(it.description, it.categoryName, it.budgetName) })
        assertEquals(listOf("doma"), latest.first.tags)
        assertEquals(AppTexts.string(R.string.demo_recurrence_created_notes, "Nájem", rent.id), latest.first.notes)

        assertEquals("97300", balance())
        val history = repository.accountBalanceHistory(day("2026-12-27"), day("2027-02-28"), ChartPeriod.DAY, listOf(bank.id))
            .single().points.associate { it.date to it.value.stripTrailingZeros().toPlainString() }
        assertEquals(
            listOf("100000", "99100", "99100", "98200", "97300"),
            days("2026-12-27", "2026-12-28", "2027-01-27", "2027-01-28", "2027-02-28").map { history[it] },
        )
        restart()
        assertEquals(day("2027-02-28"), management.recurrence(rent.id).latestDate)
        assertEquals("97300", balance())
    }

    @Test
    fun `a day is done once, and midnight in a running app begins the next one`() = offline {
        val bread = daily("2026-12-21")
        openOn("2026-12-22")
        repeat(2) { assertEquals(days("2026-12-21", "2026-12-22"), made(bread)) }
        restart()
        assertEquals(2, made(bread).size)
        at("2026-12-22", "23:59")
        assertEquals(2, made(bread).size)
        val rows = store.rows.toMap()
        at("2026-12-23", "00:01")
        repository.catchUp()
        assertTrue(store.rows != rows, "stored before anybody asks for it")
        assertEquals(days("2026-12-21", "2026-12-22", "2026-12-23"), made(bread))
        assertEquals(day("2026-12-23"), management.recurrence(bread.id).latestDate)
    }

    @Test
    fun `nothing is made up for a pause or for a schedule moved into the past`() = offline {
        val rent = recurrence("2026-12-28")
        val gym = recurrence("2026-12-30", title = "Posilovna")
        management.setRecurrenceActive(rent.id, false)
        openOn("2027-03-10")
        assertTrue(made(rent).isEmpty())
        assertEquals(days("2026-12-30", "2027-01-30", "2027-02-28"), made(gym))
        management.setRecurrenceActive(rent.id, true)
        edit(gym) { it.copy(firstDate = day("2026-01-05"), repetitionMoment = "5") }
        repeat(2) {
            assertTrue(made(rent).isEmpty())
            assertEquals(3, made(gym).size)
            openOn("2027-03-11")
        }
        openOn("2027-04-05")
        assertEquals(days("2027-03-28"), made(rent))
        assertEquals(day("2027-04-05"), made(gym).last())
        assertEquals(4, made(gym).size)
    }

    @Test
    fun `the end by count and by date holds, and a deleted payment does not come back`() = offline {
        val three = recurrence("2026-12-25", title = "Třikrát") { it.copy(nrOfRepetitions = 3) }
        val until = recurrence("2026-12-25", title = "Do ledna") { it.copy(repeatUntil = day("2027-01-25")) }
        openOn("2027-01-30")
        assertEquals(days("2026-12-25", "2027-01-25"), made(three))
        openOn("2027-06-30")
        assertEquals(days("2026-12-25", "2027-01-25", "2027-02-25"), made(three))
        assertEquals(days("2026-12-25", "2027-01-25"), made(until), "the last day counts")

        repository.deleteTransaction(ofRecurrence(three).last().id)
        repeat(2) {
            assertEquals(days("2026-12-25", "2027-01-25"), made(three))
            openOn("2027-07-01")
        }
        assertTrue(management.triggerRecurrence(three.id, day("2027-02-25")).isEmpty())
        openOn("2027-07-26")
        assertEquals(days("2026-12-25", "2027-01-25", "2027-07-25"), made(three), "but its place is free")
    }

    @Test
    fun `a payment made early is not made again on its day`() = offline {
        val rent = recurrence("2026-12-28")
        val early = management.triggerRecurrence(rent.id, day("2026-12-28")).single()
        assertEquals("2026-12-20T10:00+01:00", early.date.toString())
        assertNull(management.recurrence(rent.id).latestDate)
        // Moved to its day by hand, or to any other.
        val split = early.first
        repository.updateTransaction(
            early.id,
            TransactionDraft(
                type = early.type,
                splits = listOf(
                    SplitDraft(
                        journalId = split.journalId, date = OffsetDateTime.parse("2026-11-03T08:00+01:00"), amount = split.amount,
                        description = split.description, sourceId = split.sourceId, destinationId = split.destinationId,
                    ),
                ),
            ),
        )
        openOn("2027-01-28")
        assertEquals(days("2026-11-03", "2027-01-28"), made(rent))
        assertTrue(management.triggerRecurrence(rent.id, day("2026-12-28")).isEmpty())
    }

    @Test
    fun `weekend days move, and the schedule is the one the editor shows`() = offline {
        val saturday = "2027-01-16"
        val friday = recurrence(saturday, title = "Pátek", weekend = WeekendHandling.PREVIOUS_FRIDAY) { it.copy(firstDate = day("2027-01-01")) }
        val monday = recurrence(saturday, title = "Pondělí", weekend = WeekendHandling.NEXT_MONDAY)
        val never = recurrence(saturday, title = "Nikdy", weekend = WeekendHandling.SKIP) { it.copy(repeatUntil = day("2027-01-31")) }
        val workdays = recurrence("2027-01-15", "", RepetitionType.DAILY, "Denně", WeekendHandling.NEXT_MONDAY)
        openOn("2027-01-14")
        assertTrue(made(friday).isEmpty())
        openOn("2027-01-15")
        assertEquals(days("2027-01-15"), made(friday), "on Friday, although the day itself comes tomorrow")
        assertTrue(made(monday).isEmpty())
        for (date in listOf("2027-01-16", "2027-01-17", "2027-01-18", "2027-01-19")) openOn(date).also { made(friday) }
        assertEquals(days("2027-01-15"), made(friday))
        assertEquals(days("2027-01-18"), made(monday))
        assertTrue(made(never).isEmpty())
        assertEquals(days("2027-01-15", "2027-01-18", "2027-01-19"), made(workdays))
    }

    /** Where the ledger once went by a schedule of its own: skipped months, a fifth weekday, 30 and 29 February. */
    @Test
    fun `payments come exactly on the previewed days`() = offline {
        val cases = listOf(
            Triple(RepetitionType.NDOM, "1,1", "2027-01-20"),
            Triple(RepetitionType.NDOM, "5,1", "2027-01-01"),
            Triple(RepetitionType.MONTHLY, "30", "2027-01-31"),
            Triple(RepetitionType.MONTHLY, "29", "2027-01-30"),
            Triple(RepetitionType.YEARLY, "2028-02-29", "2027-01-01"),
            Triple(RepetitionType.WEEKLY, "6", "2027-01-05"),
            Triple(RepetitionType.DAILY, "", "2027-05-01"),
        )
        val made = ArrayList<Pair<Recurrence, List<LocalDate>>>()
        for ((type, moment, first) in cases) for (skip in listOf(0, 1, 2)) for (weekend in WeekendHandling.entries) {
            val recurrence = recurrence(first, moment, type, "$type $moment $skip $weekend", weekend, skip)
            val rule = checkNotNull(parseRepetitionRule(type, moment))
            val preview = previewOccurrences(rule, skip, weekend, day(first), day("2026-12-20"), repeatUntil = day("2027-06-01"), limit = 500, byCalendar = true)
            assertEquals(preview.take(3), recurrence.repetitions.single().occurrences.filter { it <= day("2027-06-01") }.take(3), recurrence.title)
            made += recurrence to preview
        }
        assertEquals(
            days("2027-03-01", "2027-05-03"),
            made.first { it.first.title == "NDOM 1,1 1 KEEP" }.second,
            "every second first Monday from January, although January's was over",
        )
        openOn("2027-06-01")
        for ((recurrence, preview) in made) assertEquals(preview, made(recurrence), recurrence.title)
    }

    @Test
    fun `every date that is offered creates a transaction`() = offline {
        var offered = 0
        for ((type, moment) in listOf(
            RepetitionType.NDOM to "1,1", RepetitionType.NDOM to "5,3", RepetitionType.MONTHLY to "30", RepetitionType.MONTHLY to "29",
            RepetitionType.YEARLY to "2028-02-29", RepetitionType.WEEKLY to "7", RepetitionType.DAILY to "",
        )) for (skip in 0..3) for (weekend in WeekendHandling.entries) for (first in listOf("2026-01-20", "2026-01-31", "2026-12-31")) {
            val recurrence = recurrence(first, moment, type, "$type $moment $skip $weekend $first", weekend, skip)
            val date = recurrence.defaultTriggerDate(day("2026-12-20"), emptySet(), emptySet())
            if (recurrence.isScheduledOn(date) != true) continue // it never comes, the dialog says so
            offered++
            assertEquals(1, management.triggerRecurrence(recurrence.id, date).size, "${recurrence.title}: $date")
        }
        assertTrue(offered > 300, "$offered")
    }

    /** A server begins in October: Carbon adds a month to 31 August with overflow. */
    @Test
    fun `a day earlier in the month than the first date does not lose the next month`() = offline {
        at("2027-08-30")
        val rent = recurrence("2027-08-31", moment = "5")
        assertEquals(day("2027-09-05"), rent.nextOccurrence)
        assertEquals(true, rent.isScheduledOn(day("2027-09-05")))
        openOn("2027-10-06")
        assertEquals(days("2027-09-05", "2027-10-05"), made(rent))
    }

    /** The due dates the balance outlook has for [recurrence] as of [asOf]. */
    private suspend fun outlook(recurrence: Recurrence, asOf: String, until: String): List<LocalDate> =
        regularPayments(entriesOf(repository.transactions(1).items), emptyList(), management.recurrences(), day(asOf), day(until))
            .payments.single { it.id == recurrence.id }.dates.map { it.date }

    @Test
    fun `a payment made early is no longer ahead`() = offline {
        val rent = recurrence("2026-12-28")
        val twice = recurrence("2026-12-29", title = "Dvakrát") { it.copy(nrOfRepetitions = 2) }
        management.triggerRecurrence(rent.id, day("2026-12-28")).single()
        management.triggerRecurrence(twice.id, day("2026-12-29")).single()
        restart()
        val stored = management.recurrence(rent.id)
        assertEquals(day("2027-01-28"), stored.nextOccurrence)
        assertEquals(days("2027-01-29"), management.recurrence(twice.id).repetitions.single().occurrences, "one of the two is left")
        assertEquals(day("2027-01-28"), stored.defaultTriggerDate(day("2026-12-20"), emptySet(), emptySet()))
        assertEquals(TriggerDateIssue.ALREADY_CREATED, stored.triggerDateIssue(day("2026-12-28"), emptySet(), emptySet()))
        assertEquals(days("2027-01-28"), outlook(rent, "2026-12-20", "2027-01-31"))
        // The look back: what was made since then was still ahead on an earlier day.
        openOn("2027-01-28")
        assertEquals(days("2027-01-28"), outlook(rent, "2027-01-10", "2027-01-31"))
    }

    @Test
    fun `the outlook knows all payments that are left after a pause`() = offline {
        val loan = recurrence("2026-12-28") { it.copy(nrOfRepetitions = 6) }
        openOn("2026-12-29")
        management.setRecurrenceActive(loan.id, false)
        openOn("2027-03-01")
        management.setRecurrenceActive(loan.id, true)
        openOn("2027-05-01")
        assertEquals(days("2027-05-28", "2027-06-28", "2027-07-28"), outlook(loan, "2027-05-01", "2027-07-30"))
        assertEquals(days("2026-12-28", "2027-03-28", "2027-04-28"), made(loan))
    }

    @Test
    fun `the outlook has every payment that is left of a weekly and a daily recurrence`() = offline {
        val lunch = recurrence("2026-12-23", "3", RepetitionType.WEEKLY, "Oběd") { it.copy(nrOfRepetitions = 26) }
        val bread = recurrence("2027-02-15", "", RepetitionType.DAILY, "Pečivo") { it.copy(nrOfRepetitions = 30) }
        openOn("2027-02-24")
        assertEquals(listOf(10, 10), listOf(made(lunch).size, made(bread).size))
        listOf(lunch, bread).forEach { management.setRecurrenceActive(it.id, false) }
        openOn("2027-06-16")
        listOf(lunch, bread).forEach { management.setRecurrenceActive(it.id, true) }
        // 90 days have twelve of the sixteen Wednesdays that are left.
        val wednesdays = (0..15L).map { day("2027-06-23").plusWeeks(it) }
        assertEquals(wednesdays.take(12), outlook(lunch, "2027-06-16", "2027-09-14"))
        assertEquals(wednesdays, outlook(lunch, "2027-06-16", "2027-12-31"))
        assertEquals((1..20L).map { day("2027-06-16").plusDays(it) }, outlook(bread, "2027-06-16", "2027-09-14"))
        openOn("2027-12-31")
        assertEquals(wednesdays, made(lunch).drop(10), "and the ledger makes the same")
        assertEquals(day("2027-07-06"), made(bread).last())
    }

    @Test
    fun `a later first date does not add to the payments that are left`() = offline {
        val lunch = recurrence("2026-12-23", "3", RepetitionType.WEEKLY, "Oběd") { it.copy(nrOfRepetitions = 12) }
        openOn("2027-02-24")
        val moved = edit(lunch) { it.copy(firstDate = day("2027-03-31")) }
        assertEquals(10, moved.createdOccurrences.size, "also those from before the first date")
        assertEquals(days("2027-03-31", "2027-04-07"), moved.repetitions.single().occurrences)
        assertEquals(days("2027-03-31", "2027-04-07"), outlook(lunch, "2027-02-24", "2027-05-25"))
        openOn("2027-12-31")
        assertEquals(days("2027-03-31", "2027-04-07"), made(lunch).drop(10))
    }

    @Test
    fun `a payment made early and dated to a later day is ahead once`() = offline {
        val rent = recurrence("2026-12-28")
        val early = management.triggerRecurrence(rent.id, day("2027-01-28")).single()
        val split = early.first
        repository.updateTransaction(
            early.id,
            TransactionDraft(
                type = early.type,
                splits = listOf(
                    SplitDraft(
                        journalId = split.journalId, date = OffsetDateTime.parse("2027-01-15T08:00+01:00"), amount = split.amount,
                        description = split.description, sourceId = split.sourceId, destinationId = split.destinationId,
                    ),
                ),
            ),
        )
        assertEquals(days("2026-12-28", "2027-01-15", "2027-02-28"), outlook(rent, "2026-12-20", "2027-03-01"))
    }

    // ---- Data, backups and failures ----

    @Test
    fun `new data and data that never had a run begin with today`() = offline {
        val rent = recurrence("2026-12-28")
        store.apply(emptyList(), listOf(RecordKey(RecordKind.META, "schedule")))
        openOn("2027-03-05")
        assertTrue(made(rent).isEmpty())
        openOn("2027-03-28")
        assertEquals(days("2027-03-28"), made(rent))
    }

    @Test
    fun `a restored backup makes what has come since then, whenever it is restored`() = offline {
        val rent = recurrence("2026-12-25")
        val bread = recurrence("2026-12-21", "1", RepetitionType.WEEKLY, "Pečivo")
        val early = management.triggerRecurrence(bread.id, day("2027-01-04")).single()
        openOn("2026-12-28")
        assertEquals(days("2026-12-20", "2026-12-21", "2026-12-28"), made(bread))
        val file = ByteArrayOutputStream().also { repository.exportBackup(it, "dlouhé heslo") }.toByteArray()
        openOn("2027-01-18")
        val before = made(bread) to made(rent)
        spend("50")
        repeat(2) {
            repository.restore(file.inputStream(), "dlouhé heslo")
            assertEquals(days("2026-12-20", "2026-12-21", "2026-12-28", "2027-01-11", "2027-01-18"), made(bread))
            assertEquals(before, made(bread) to made(rent))
            assertEquals(early, repository.transaction(early.id))
            restart()
            assertEquals(before, made(bread) to made(rent))
        }
    }

    @Test
    fun `a run that cannot be stored leaves everything readable and comes later, once`() = offline {
        val rent = recurrence("2026-12-28")
        at("2027-02-01")
        store.failWrites = true
        val rows = store.rows.toMap()
        repeat(2) { assertEquals(listOf("Banka"), repository.accounts(AccountListType.ASSET).map { it.name }) }
        assertTrue(ofRecurrence(rent).isEmpty())
        assertEquals("100000", balance())
        assertEquals(rows, store.rows.toMap())
        store.failWrites = false
        at("2027-02-01", "10:09")
        assertTrue(made(rent).isEmpty(), "not at every read")
        at("2027-02-01", "10:10")
        assertEquals(days("2026-12-28", "2027-01-28"), made(rent))
        restart()
        assertEquals(2, made(rent).size)
    }

    /** While the run of today is missing, the days before still go by what the recurrences were. */
    @Test
    fun `a change after a failed run makes nothing up for the pause`() = offline {
        val rent = recurrence("2026-12-28")
        val gym = recurrence("2026-12-29", title = "Posilovna")
        management.setRecurrenceActive(rent.id, false)
        openOn("2027-03-01")
        store.failWrites = true
        assertTrue(ofRecurrence(gym).isEmpty())
        store.failWrites = false
        management.setRecurrenceActive(rent.id, true)
        management.setRecurrenceActive(gym.id, false)
        repeat(2) {
            assertTrue(made(rent).isEmpty())
            assertEquals(days("2026-12-29", "2027-01-29", "2027-02-28"), made(gym))
            openOn("2027-03-02")
        }
    }

    @Test
    fun `one payment that cannot be made stops nothing else`() = offline {
        val broken = recurrence("2026-12-28", title = "Rozbitý účet")
        val impossible = recurrence("2026-12-28", "2026-01-01", RepetitionType.YEARLY, "Rozbité datum")
        val rent = recurrence("2026-12-28")
        val records = store.load()
        fun changed(recurrence: Recurrence, from: String, to: String) =
            records.first { it.kind == RecordKind.RECURRENCE && it.id == recurrence.id }.let { record ->
                assertTrue(from in record.json, record.json)
                record.copy(json = record.json.replace(from, to))
            }
        store.apply(
            listOf(
                changed(broken, "\"destinationId\":\"${landlord.id}\"", "\"destinationId\":\"999\""),
                changed(impossible, "\"firstDate\":\"2026-12-28\"", "\"firstDate\":\"+999999999-12-31\""),
            ),
            emptyList(),
        )
        openOn("2027-01-28")
        assertEquals("98200", balance())
        assertEquals(days("2026-12-28", "2027-01-28"), made(rent))
        assertTrue(made(broken).isEmpty())
        assertTrue(made(impossible).isEmpty())
        assertNull(management.recurrence(broken.id).latestDate)
        assertThrows(FireflyException.Validation::class.java) {
            runBlocking { management.triggerRecurrence(broken.id, day("2027-01-28")) }
        }
        val backup = ByteArrayOutputStream()
        repository.exportBackup(backup, "dlouhé heslo")
        repository.checkBackup(backup.toByteArray().inputStream(), "dlouhé heslo")
    }

    // ---- A wrong clock and other time zones ----

    @Test
    fun `a clock set a year ahead and back leaves no duplicate and nothing silent`() = offline {
        val rent = recurrence("2026-12-28")
        val twice = recurrence("2027-01-10", title = "Dvakrát") { it.copy(nrOfRepetitions = 2) }
        val bread = daily("2026-12-21")
        val early = management.triggerRecurrence(rent.id, day("2027-02-28")).single()
        openOn("2027-12-20")
        assertEquals(365, made(bread).size)
        assertEquals(12, made(rent).size)

        openOn("2026-12-21")
        assertEquals("98200", balance(), "today's bread and the rent paid early are there")
        spend("100")
        assertEquals(365, made(bread).size, "an entry of the user says nothing about the date")
        rightDate()
        // What nobody has touched is gone: on its day it comes again, as the recurrence is then.
        repeat(2) {
            assertEquals(days("2026-12-21"), made(bread))
            assertEquals(listOf(early.id), ofRecurrence(rent).map { it.id })
            assertTrue(made(twice).isEmpty())
            restart()
        }
        edit(rent) { it.copy(amount = BigDecimal("1000")) }
        openOn("2027-03-30")
        assertEquals(days("2026-12-20", "2026-12-28", "2027-01-28", "2027-03-28"), made(rent))
        assertEquals(listOf("900", "1000", "1000", "1000"), ofRecurrence(rent).map { it.first.amount.stripTrailingZeros().toPlainString() })
        assertEquals(days("2027-01-10", "2027-02-10"), made(twice))
        assertEquals(generateSequence(day("2026-12-21")) { it.plusDays(1) }.takeWhile { it <= day("2027-03-30") }.toList(), made(bread))
    }

    @Test
    fun `what the user did with a payment of a clock ahead stays, and does not come twice`() = offline {
        val rent = recurrence("2026-12-28")
        openOn("2027-06-01")
        val february = ofRecurrence(rent).single { it.date.toLocalDate() == day("2027-02-28") }
        at("2027-06-01", "10:05")
        val split = february.first
        repository.updateTransaction(
            february.id,
            TransactionDraft(
                type = february.type,
                splits = listOf(
                    SplitDraft(
                        journalId = split.journalId, date = split.date, amount = BigDecimal("950"), description = split.description,
                        sourceId = split.sourceId, destinationId = split.destinationId,
                    ),
                ),
            ),
        )
        openOn("2026-12-22")
        spend()
        assertEquals(6, made(rent).size)
        rightDate()
        assertEquals(days("2027-02-28"), made(rent))
        openOn("2027-04-01")
        assertEquals(days("2026-12-28", "2027-01-28", "2027-02-28", "2027-03-28"), made(rent))
        assertEquals("950", repository.transaction(february.id).first.amount.stripTrailingZeros().toPlainString())
    }

    @Test
    fun `a recurrence deleted after a clock ahead takes the payments of the future along`() = offline {
        val rent = recurrence("2026-12-28")
        val gym = recurrence("2026-12-28", title = "Posilovna")
        openOn("2027-06-01")
        assertEquals(6, made(rent).size)
        openOn("2026-12-29")
        rightDate()
        management.deleteRecurrence(rent.id)
        repeat(2) {
            assertEquals(days("2026-12-28", "2026-12-28"), repository.transactions(1).items.map { it.date.toLocalDate() })
            assertEquals(day("2026-12-28"), management.recurrence(gym.id).latestDate)
            restart()
        }
        openOn("2027-01-28")
        assertEquals(days("2026-12-28", "2027-01-28"), made(gym))
    }

    @Test
    fun `a recurrence entered after a clock ahead does not wait for that time`() = offline {
        openOn("2027-12-20")
        repository.tags()
        openOn("2026-12-20")
        rightDate()
        val bread = daily("2026-12-25")
        openOn("2027-01-03")
        assertEquals((0L..9L).map { day("2026-12-25").plusDays(it) }, made(bread))
    }

    /** An empty battery: the phone starts in 1970 or on the day it was made. */
    @Test
    fun `a phone that lost its time makes and removes nothing`() = offline {
        val rent = recurrence("2026-12-28")
        openOn("2027-02-28")
        val before = made(rent)
        assertEquals(3, before.size)
        val rows = store.rows.toMap()
        for (wrong in listOf("1970-01-01", "2024-05-05", "2026-12-21")) {
            openOn(wrong)
            assertEquals(3, ofRecurrence(rent).size, wrong)
            assertEquals(rows, store.rows.toMap(), wrong)
        }
        openOn("2027-03-28")
        assertEquals(before + day("2027-03-28"), made(rent))
    }

    @Test
    fun `a journey over midnight makes nothing twice`() = offline {
        val bread = daily("2026-12-21")
        at("2026-12-21", "00:30")
        assertEquals(days("2026-12-21"), made(bread))
        val made = ofRecurrence(bread).single()
        val rows = store.rows.toMap()
        clock.place = ZoneId.of("America/New_York") // the evening of the 20th
        assertEquals(listOf(made), ofRecurrence(bread))
        restart()
        assertEquals(listOf(made), ofRecurrence(bread))
        assertEquals(rows, store.rows.toMap())
        at("2026-12-21", "00:30")
        assertEquals(listOf(made), ofRecurrence(bread))
        assertEquals(day("2026-12-21"), made.date.toLocalDate())
        at("2026-12-22")
        assertEquals("2026-12-22T00:00-05:00", ofRecurrence(bread).last().date.toString())
        clock.place = ZoneId.of("Asia/Tokyo") // already the 23rd
        at("2026-12-23", "00:10")
        assertEquals(days("2026-12-21", "2026-12-22", "2026-12-23"), made(bread))
        clock.place = prague
        assertEquals(3, made(bread).size)
    }

    @Test
    fun `today follows the time zone the phone is in`() = runBlocking<Unit> {
        val home = TimeZone.getDefault()
        try {
            repository = LocalFireflyRepository(store, LocalFiles(File(directory, "files")))
            repository.create("CZK")
            for (zone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Europe/Prague")) { // 25 hours apart
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val before = LocalDate.now(ZoneId.of(zone))
                val today = repository.readLedger { it }
                assertTrue(today == before || today == LocalDate.now(ZoneId.of(zone)), "$today in $zone")
            }
        } finally {
            TimeZone.setDefault(home)
        }
    }

    // ---- Whose entry it is ----

    @Test
    fun `a payment that comes by itself is announced, but is nobody's entry`() = offline {
        daily("2026-12-21")
        openOn("2026-12-21")
        var changes = 0
        var writes = 0
        coroutineScope {
            val jobs = listOf(
                launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { repository.changes.collect { changes++ } },
                launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { repository.userWrites.collect { writes++ } },
            )
            repeat(2) { repository.accounts(AccountListType.ALL) }
            assertEquals(1 to 0, changes to writes)
            spend()
            assertEquals(2 to 1, changes to writes)
            jobs.forEach { it.cancel() }
        }
    }

    @Test
    fun `only days on which something came count for the backup`() = offline {
        recurrence("2027-01-05")
        val before = repository.backupStatus.value!!.changes
        for (date in 21..30) {
            openOn("2026-12-$date")
            repository.tags()
        }
        assertEquals(before, repository.backupStatus.value!!.changes)
        openOn("2027-01-05")
        repository.tags()
        assertEquals(before + 1, repository.backupStatus.value!!.changes)
        restart()
        repository.tags()
        assertEquals(before + 1, repository.backupStatus.value!!.changes)
    }

    @Test
    fun `a rejected write after the run does not read everything again`() = offline {
        daily("2026-12-21")
        openOn("2026-12-22")
        repository.tags()
        val loads = counting.loads
        assertThrows(FireflyException.Validation::class.java) { runBlocking { spend("0") } }
        repository.tags()
        assertEquals(loads, counting.loads)
    }

    // ---- With budgets and subscriptions ----

    @Test
    fun `what is left of a budget knows the payments that came by themselves`() {
        fun run(everyDay: Boolean): List<String> {
            var limits = emptyList<String>()
            store.rows.clear()
            store.key = null
            at("2026-12-20")
            restart()
            offline {
                val home = management.createBudget(
                    BudgetDraft("Domácnost", autoBudgetType = AutoBudgetType.ROLLOVER, autoBudgetAmount = BigDecimal("5000")),
                )
                recurrence("2026-12-31") { it.copy(budgetId = home.id) }
                var date = day("2026-12-20")
                val end = day("2027-02-20")
                while (date < end) {
                    date = if (everyDay) date.plusDays(1) else end
                    openOn("$date")
                    repository.tags()
                }
                limits = LedgerRecords.ledgerOf(store.load()).budgetLimits.map { "${it.start} ${it.amount.stripTrailingZeros().toPlainString()}" }
            }
            return limits
        }
        // 5000 − 900 is left of December, and so on.
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 9100", "2027-02-01 13200"), run(everyDay = true))
        assertEquals(run(everyDay = true), run(everyDay = false))
    }

    @Test
    fun `only what was not paid yet is expected of a subscription`() = offline {
        val lessons = management.createSubscription(
            SubscriptionDraft(
                name = "Angličtina", amountMin = BigDecimal("300"), amountMax = BigDecimal("300"), date = day("2026-12-01"),
                repeatFrequency = RepeatFrequency.WEEKLY,
            ),
        )
        suspend fun december() = repository.subscriptions(day("2026-12-01"), day("2026-12-31")).single()
        assertEquals(days("2026-12-01", "2026-12-08", "2026-12-15", "2026-12-22", "2026-12-29"), december().payDates)
        suspend fun unpaid() = repository.summary(day("2026-12-01"), day("2026-12-31")).billsUnpaid.single().amount.stripTrailingZeros().toPlainString()
        assertEquals("-1500", unpaid())
        repository.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = OffsetDateTime.parse("2026-12-08T18:00+01:00"), amount = BigDecimal("300"), description = "Lekce",
                        sourceId = bank.id, destinationName = "Škola", subscriptionId = lessons.id,
                    ),
                ),
            ),
        )
        restart()
        assertEquals(days("2026-12-15", "2026-12-22", "2026-12-29"), december().payDates)
        assertEquals("-1200", unpaid(), "the sum counts every payment, like the server")
        assertEquals(5, repository.subscriptions(day("2027-01-01"), day("2027-02-04")).single().payDates.size, "none is paid there")
    }

    /** What FireflyRepository.subscriptions promises, as a server says it. */
    @Test
    fun `the next payment of a subscription is the first of the period, else the first from today`() = offline {
        suspend fun create(name: String, date: String, frequency: RepeatFrequency, change: (SubscriptionDraft) -> SubscriptionDraft = { it }) =
            management.createSubscription(
                change(
                    SubscriptionDraft(
                        name = name, amountMin = BigDecimal("300"), amountMax = BigDecimal("300"), date = day(date), repeatFrequency = frequency,
                    ),
                ),
            )
        suspend fun next(name: String, month: String): LocalDate? {
            val start = day("$month-01")
            return repository.subscriptions(start, start.plusMonths(1).minusDays(1)).single { it.name == name }.nextExpectedMatch
        }
        create("Doména", "2025-12-24", RepeatFrequency.YEARLY)
        create("Lekce", "2026-12-01", RepeatFrequency.WEEKLY)
        create("Skončené", "2026-01-10", RepeatFrequency.MONTHLY) { it.copy(endDate = day("2026-12-15")) }
        create("Vypnuté", "2026-12-01", RepeatFrequency.MONTHLY) { it.copy(active = false) }
        val gym = create("Posilovna", "2026-12-20", RepeatFrequency.MONTHLY)
        assertEquals(day("2025-12-24"), next("Doména", "2025-12"))
        for (month in listOf("2026-11", "2026-12", "2027-01")) assertEquals(day("2026-12-24"), next("Doména", month), month)
        assertEquals(day("2026-12-01"), next("Lekce", "2026-12"), "also when it is over")
        assertEquals(day("2026-12-22"), next("Lekce", "2026-11"))
        assertEquals(day("2026-12-10"), next("Skončené", "2026-12"))
        assertNull(next("Skončené", "2027-01"))
        assertNull(next("Vypnuté", "2026-12"))
        assertEquals(day("2026-12-20"), next("Posilovna", "2026-11"))
        repository.createTransaction(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = OffsetDateTime.now(clock), amount = BigDecimal("300"), description = "Permanentka", sourceId = bank.id,
                        destinationName = "Posilovna", subscriptionId = gym.id,
                    ),
                ),
            ),
        )
        for (month in listOf("2026-11", "2026-12")) assertEquals(day("2027-01-20"), next("Posilovna", month), "$month, paid today")
    }

    // ---- Speed ----

    @Test
    fun `a year of daily payments over 15 000 transactions comes within seconds`() = offline {
        val shop = SplitDraft(
            date = OffsetDateTime.now(clock), amount = BigDecimal("10"), description = "Nákup", sourceId = bank.id, destinationName = "Obchod",
        )
        repository.writeLedger { today ->
            repeat(15_000) {
                val split = shop.copy(date = today.minusDays(it / 4L).atTime(12, 0).atZone(prague).toOffsetDateTime())
                createGroup(TransactionDraft(type = TransactionType.WITHDRAWAL, splits = listOf(split)))
            }
        }
        val bread = daily("2026-12-21")
        openOn("2027-12-20")
        val start = System.nanoTime()
        repository.tags()
        val took = (System.nanoTime() - start) / 1_000_000
        println("15 000 transactions and 365 missed days: opened in $took ms")
        assertEquals(365, made(bread).size)
        assertTrue(took < 10_000, "took $took ms")
    }
}
