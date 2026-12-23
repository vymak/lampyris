package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.recurrences.toDraft
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/**
 * A phone whose date is wrong for a while, behind (a drained battery) or ahead (set by hand). Nothing that came by itself
 * may go without the user's word ([LocalFireflyRepository.confirmToday]), whatever the user writes meanwhile.
 */
class LocalWrongClockTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory, now = "2026-01-02T10:00:00Z") }
    private lateinit var bank: Account
    private lateinit var landlord: Account

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        phone.repository.create("CZK")
        bank = phone.account("Banka", opening = "100000")
        landlord = phone.management.createAccount(AccountDraft(name = "Pronajímatel", type = AccountType.EXPENSE))
        block()
    }

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private suspend fun openOn(date: String) {
        phone.restart(ChronoUnit.DAYS.between(phone.today, day(date)))
        phone.repository.catchUp()
    }

    private suspend fun monthly(title: String, first: String, amount: String): Recurrence = phone.management.createRecurrence(
        RecurrenceDraft(
            type = TransactionType.WITHDRAWAL, title = title, firstDate = day(first), repetitionType = RepetitionType.MONTHLY,
            repetitionMoment = day(first).dayOfMonth.toString(), amount = BigDecimal(amount), transactionDescription = title,
            sourceId = bank.id, destinationId = landlord.id,
        ),
    )

    private suspend fun edit(recurrence: Recurrence, change: (RecurrenceDraft) -> RecurrenceDraft) =
        phone.management.updateRecurrence(recurrence.id, change(checkNotNull(phone.management.recurrence(recurrence.id).toDraft())))

    private suspend fun payments(title: String): List<String> = phone.repository.readLedger {
        groups.filter { it.first.description == title }.sortedBy { it.date }
            .map { "${it.date.toLocalDate()} ${it.first.amount.stripTrailingZeros().toPlainString()}" }
    }

    private suspend fun limits(budget: Budget): List<String> = phone.repository.readLedger {
        budgetLimits.filter { it.budgetId == budget.id }.sortedBy { it.start }
            .map { "${it.start} ${it.amount.stripTrailingZeros().toPlainString()}" }
    }

    /** The user saves an expense and the screens read the data again, as after every save. */
    private suspend fun spend() {
        phone.repository.createTransaction(phone.expense(phone.split(bank, "1", "Rohlík")))
        phone.repository.catchUp()
    }

    @Test
    fun `payments of the past keep the amounts they had`() = offline {
        val rent = monthly("Nájem", "2026-01-15", "900")
        openOn("2026-07-01")
        edit(rent) { it.copy(amount = BigDecimal("1200")) }
        openOn("2026-12-20")
        val before = payments("Nájem")
        openOn("2020-01-01") // no network after an empty battery
        spend()
        openOn("2026-12-20")
        assertEquals(before, payments("Nájem"))
    }

    @Test
    fun `payments of a recurrence that is paused now do not disappear`() = offline {
        val gym = monthly("Posilovna", "2026-01-15", "500")
        openOn("2026-07-01")
        phone.management.setRecurrenceActive(gym.id, false)
        openOn("2026-12-20")
        val before = payments("Posilovna")
        assertEquals(6, before.size)
        openOn("2020-01-01")
        spend()
        openOn("2026-12-20")
        assertEquals(before, payments("Posilovna"))
    }

    @Test
    fun `a week back is enough, and a payment the user deleted comes back`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2026-12-16")
        val last = phone.repository.readLedger { groups.single { it.date.toLocalDate() == day("2026-12-15") }.id }
        phone.repository.deleteTransaction(last)
        val before = payments("Nájem")
        assertEquals(11, before.size)
        openOn("2026-12-20")
        assertEquals(before, payments("Nájem"))
        openOn("2026-12-12") // the user has set the date back by hand for a while
        spend()
        openOn("2026-12-20")
        assertEquals(before, payments("Nájem"))
    }

    @Test
    fun `limits of past months keep their amounts, and none come for years before the budget`() = offline {
        fun draft(amount: String) = BudgetDraft(
            name = "Jídlo", active = true, autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal(amount),
            autoBudgetPeriod = BudgetPeriod.MONTHLY, autoBudgetCurrencyCode = null,
        )
        val food = phone.management.createBudget(draft("5000"))
        openOn("2026-09-10")
        phone.management.updateBudget(food.id, phone.management.budgetDraft(food.id).copy(autoBudgetAmount = BigDecimal("7000")))
        openOn("2026-12-20")
        val before = limits(food)
        openOn("2020-01-01")
        spend()
        openOn("2026-12-20")
        val after = limits(food)
        assertEquals(before, after.takeLast(before.size), "the amounts of 2026")
        assertEquals(before.size, after.size, "no limits of 2020 to 2025")
    }

    @Test
    fun `limits stay when their budget is off by now or the user has removed one`() = offline {
        fun draft(name: String) = BudgetDraft(name = name, autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("5000"))
        val off = phone.management.createBudget(draft("Kurzy"))
        val food = phone.management.createBudget(draft("Jídlo"))
        openOn("2026-06-02")
        phone.management.updateBudget(off.id, phone.management.budgetDraft(off.id).copy(active = false))
        phone.management.setBudgetLimit(food.id, day("2026-06-01"), day("2026-06-30"), null, null)
        val before = limits(off) to limits(food)
        assertEquals(6 to 5, before.first.size to before.second.size)
        openOn("2026-05-26")
        spend()
        openOn("2026-06-03")
        assertEquals(before, limits(off) to limits(food))
    }

    /** The user sees payments of the future, deletes their recurrence, and only then corrects the date. */
    @Test
    fun `a recurrence deleted while the clock is ahead leaves no payments of the future`() = offline {
        val rent = monthly("Nájem", "2026-01-15", "900")
        openOn("2027-01-02") // a wrong year
        phone.management.deleteRecurrence(rent.id)
        openOn("2026-01-20")
        spend()
        assertEquals(12, payments("Nájem").size)
        phone.rightDate()
        assertEquals(listOf("2026-01-15 900"), payments("Nájem"))
        openOn("2026-03-20")
        assertEquals(listOf("2026-01-15 900"), payments("Nájem"))
    }

    @Test
    fun `payments of a pause are not made up after a write on a wrong date`() = offline {
        val gym = monthly("Posilovna", "2026-01-15", "500")
        openOn("2026-03-01")
        phone.management.setRecurrenceActive(gym.id, false)
        openOn("2026-08-01")
        phone.management.setRecurrenceActive(gym.id, true)
        openOn("2026-12-20")
        val before = payments("Posilovna")
        openOn("2026-02-20")
        spend()
        openOn("2026-12-20")
        assertEquals(before, payments("Posilovna"))
    }

    // ---- The question about the date ----

    @Test
    fun `the date is in doubt while it is earlier than the data, and only then`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2026-12-20")
        assertNull(phone.repository.dateDoubt.value)
        openOn("2026-12-18") // a journey
        assertNull(phone.repository.dateDoubt.value)
        openOn("2026-12-17")
        assertEquals(LocalDateDoubt(day("2026-12-17"), day("2026-12-20")), phone.repository.dateDoubt.value)
        spend()
        assertEquals(LocalDateDoubt(day("2026-12-17"), day("2026-12-20")), phone.repository.dateDoubt.value)
        openOn("2026-12-20")
        assertNull(phone.repository.dateDoubt.value, "it ends on its own")
    }

    @Test
    fun `the question ends with the data it was about`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        val early = phone.backup()
        openOn("2026-12-20")
        val late = phone.backup()
        openOn("2026-06-01")
        assertNotNull(phone.repository.dateDoubt.value)
        phone.repository.restore(early.inputStream(), TestPhone.PASSWORD)
        assertNull(phone.repository.dateDoubt.value)
        phone.repository.restore(late.inputStream(), TestPhone.PASSWORD)
        assertEquals(LocalDateDoubt(day("2026-06-01"), day("2026-12-20")), phone.repository.dateDoubt.value)
        phone.repository.deleteAll()
        assertNull(phone.repository.dateDoubt.value)
    }

    @Test
    fun `an answer about another day changes nothing`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2026-12-20")
        val before = payments("Nájem")
        openOn("2026-02-01")
        val doubt = checkNotNull(phone.repository.dateDoubt.value)
        openOn("2026-12-20") // the network has corrected the time while the question was open
        phone.repository.confirmToday(doubt)
        assertEquals(before, payments("Nájem"))
        openOn("2026-03-01") // and here the phone has another wrong day by now
        phone.repository.confirmToday(doubt)
        assertEquals(before, payments("Nájem"))
    }

    @Test
    fun `a confirmed date is stored once and is no entry of the user`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2026-12-20")
        openOn("2026-02-01")
        val doubt = checkNotNull(phone.repository.dateDoubt.value)
        val entries = ArrayList<Unit>()
        coroutineScope {
            val listening = launch(Dispatchers.Unconfined) { phone.repository.userWrites.collect { entries += it } }
            repeat(2) { phone.repository.confirmToday(doubt) }
            listening.cancel()
        }
        assertTrue(entries.isEmpty())
        assertNull(phone.repository.dateDoubt.value)
        assertEquals(listOf("2026-01-15 900"), payments("Nájem"))
        phone.restart()
        assertEquals(listOf("2026-01-15 900"), payments("Nájem"))
        openOn("2026-03-20")
        assertEquals(listOf("2026-01-15 900", "2026-02-15 900", "2026-03-15 900"), payments("Nájem"))
    }

    @Test
    fun `an answer that cannot be stored leaves everything as it was`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2026-12-20")
        val before = payments("Nájem")
        openOn("2026-02-01")
        val doubt = checkNotNull(phone.repository.dateDoubt.value)
        phone.store.failWrites = true
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { phone.repository.confirmToday(doubt) } }
        phone.store.failWrites = false
        assertEquals(before, payments("Nájem"))
        assertEquals(doubt, phone.repository.dateDoubt.value)
        phone.repository.confirmToday(doubt)
        assertEquals(listOf("2026-01-15 900"), payments("Nájem"))
    }

    /**
     * The clock jumps back and forth at random, the user writes on every day and never says that a wrong day is right.
     * In the end there is exactly what a phone with a right clock has.
     */
    @Test
    fun `a clock that jumps leaves the same payments and limits as a right one`() = offline {
        val random = Random(20261223)
        val rent = monthly("Nájem", "2026-01-15", "900")
        val food = phone.management.createBudget(
            BudgetDraft(
                name = "Jídlo", active = true, autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("5000"),
                autoBudgetPeriod = BudgetPeriod.MONTHLY,
            ),
        )
        var expected = 0
        var date = day("2026-01-02")
        repeat(40) { step ->
            date = date.plusDays(random.nextLong(1, 15))
            openOn(date.toString())
            if (random.nextInt(3) == 0) {
                repeat(random.nextInt(1, 3)) {
                    openOn(date.minusDays(random.nextLong(1, 900)).toString())
                    spend()
                }
                openOn(date.toString())
            }
            if (step == 20) edit(rent) { it.copy(amount = BigDecimal("1200")) }.also { expected = payments("Nájem").size }
        }
        val last = generateSequence(day("2026-01-15")) { it.plusMonths(1) }.takeWhile { it <= date }.toList()
        assertEquals(
            last.mapIndexed { index, on -> "$on ${if (index < expected) 900 else 1200}" },
            payments("Nájem"),
        )
        val months = generateSequence(day("2026-01-01")) { it.plusMonths(1) }.takeWhile { it <= date }.toList()
        assertEquals(months.map { "$it 5000" }, limits(food))
    }

    // ---- What cannot be changed before the date is settled ----

    /** Since when would it count? What was made for the days in between would not fit any more. */
    @Test
    fun `recurrences and automatic budgets wait until the date is settled, everything else does not`() = offline {
        val rent = monthly("Nájem", "2026-01-15", "900")
        val auto = BudgetDraft(name = "Jídlo", autoBudgetType = AutoBudgetType.ROLLOVER, autoBudgetAmount = BigDecimal("5000"))
        val food = phone.management.createBudget(auto)
        val plain = phone.management.createBudget(BudgetDraft(name = "Dárky"))
        openOn("2026-12-20")
        openOn("2026-06-01")
        val before = phone.store.load().toSet()
        suspend fun refused(change: suspend () -> Unit) {
            val failure = runCatching { change() }.exceptionOrNull() as? FireflyException.LocalData
            assertEquals(FireflyException.LocalData.Reason.DATE_IN_DOUBT, failure?.reason)
        }
        val draft = phone.management.budgetDraft(food.id)
        refused { monthly("Posilovna", "2026-06-15", "500") }
        refused { edit(rent) { it.copy(amount = BigDecimal("1")) } }
        refused { phone.management.setRecurrenceActive(rent.id, false) }
        refused { phone.management.deleteRecurrence(rent.id) }
        refused { phone.management.createBudget(auto.copy(name = "Kurzy")) }
        refused { phone.management.updateBudget(food.id, draft.copy(autoBudgetAmount = BigDecimal("1"))) }
        refused { phone.management.updateBudget(food.id, draft.copy(active = false)) }
        refused { phone.management.updateBudget(plain.id, phone.management.budgetDraft(plain.id).copy(autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("1"))) }
        assertEquals(before, phone.store.load().toSet())

        spend()
        phone.management.updateBudget(food.id, draft.copy(name = "Potraviny", notes = "x"))
        phone.management.updateBudget(plain.id, phone.management.budgetDraft(plain.id).copy(active = false))
        phone.management.createBudget(BudgetDraft(name = "Auto"))
        phone.management.setBudgetLimit(plain.id, day("2026-06-01"), day("2026-06-30"), BigDecimal("1"), null)

        phone.rightDate()
        phone.management.deleteRecurrence(rent.id)
        phone.management.updateBudget(food.id, phone.management.budgetDraft(food.id).copy(autoBudgetAmount = BigDecimal("1")))
    }

    /** "Later" is an answer too: what was made for the days until the user confirms the date stays right. */
    @Test
    fun `a question put off for weeks loses no payment`() = offline {
        monthly("Nájem", "2026-01-15", "900")
        openOn("2027-06-01")
        openOn("2026-06-01")
        spend()
        openOn("2026-08-10")
        spend()
        phone.rightDate()
        val due = (1..8).map { "2026-%02d-15 900".format(it) }
        assertEquals(due.take(7), payments("Nájem"))
        openOn("2026-08-20")
        assertEquals(due, payments("Nájem"))
    }

    @Test
    fun `a budget entered while the clock was ahead has a limit for the present month at once`() = offline {
        openOn("2027-06-10") // a wrong year
        val food = phone.management.createBudget(
            BudgetDraft(name = "Jídlo", autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("5000")),
        )
        phone.management.setBudgetLimit(food.id, day("2027-01-01"), day("2027-01-31"), BigDecimal("7"), null)
        openOn("2026-01-10")
        phone.rightDate()
        assertEquals(listOf("2026-01-01 5000", "2027-01-01 7"), limits(food))
        openOn("2027-02-01")
        assertEquals(listOf("2027-01-01 7", "2027-02-01 5000"), limits(food).takeLast(2))
    }

    /** Within the two days of a journey nobody is asked, but the runs are a day further on already. */
    @Test
    fun `a recurrence entered or resumed on a day that came twice has its first payment`() = offline {
        val gym = monthly("Posilovna", "2026-01-11", "500")
        phone.management.setRecurrenceActive(gym.id, false)
        openOn("2026-01-11")
        openOn("2026-01-10")
        assertNull(phone.repository.dateDoubt.value)
        val rent = monthly("Nájem", "2026-01-11", "900") // the editor offers tomorrow
        assertEquals(day("2026-01-11"), rent.latestDate)
        phone.management.setRecurrenceActive(gym.id, true)
        repeat(2) {
            assertEquals(listOf("2026-01-11 900"), payments("Nájem"))
            assertEquals(listOf("2026-01-11 500"), payments("Posilovna"))
            openOn("2026-01-12")
        }
        openOn("2026-02-11")
        assertEquals(listOf("2026-01-11 900", "2026-02-11 900"), payments("Nájem"))
    }

    /** Chile, Egypt or Lebanon change to summer time at midnight: that day begins at one o'clock. */
    @Test
    fun `a payment of a day without midnight is taken back like the others`() = runBlocking<Unit> {
        val santiago = ZoneId.of("America/Santiago")
        fun at(date: String) = Clock.fixed(day(date).atTime(12, 0).atZone(santiago).toInstant(), santiago)
        fun open(date: String) = LocalFireflyRepository(phone.store, phone.files, at(date))
        var repository = open("2026-08-01")
        repository.create("CZK")
        val management = LocalManagementRepository(repository)
        val source = management.createAccount(AccountDraft(name = "Banka", type = AccountType.ASSET, role = AccountRole.DEFAULT))
        val payee = management.createAccount(AccountDraft(name = "Pronajímatel", type = AccountType.EXPENSE))
        management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "Nájem", firstDate = day("2026-08-06"), repetitionType = RepetitionType.MONTHLY,
                repetitionMoment = "6", amount = BigDecimal("900"), transactionDescription = "Nájem", sourceId = source.id, destinationId = payee.id,
            ),
        )
        open("2027-08-01").catchUp()
        repository = open("2026-08-10")
        repository.catchUp()
        repository.confirmToday(checkNotNull(repository.dateDoubt.value))
        assertEquals(listOf("2026-08-06"), repository.readLedger { groups.map { "${it.date.toLocalDate()}" } })
    }
}
