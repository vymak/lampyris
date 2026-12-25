package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.notifications.BudgetLevel
import cz.vymak.lampyris.notifications.budgetAlerts
import cz.vymak.lampyris.ui.budgets.proratedLimit
import cz.vymak.lampyris.ui.cashflow.CashFlowSources
import cz.vymak.lampyris.ui.cashflow.StreamKind
import cz.vymak.lampyris.ui.cashflow.buildCashFlowRiver
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.plan.PlanCell
import cz.vymak.lampyris.ui.plan.loadPlan
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Budgets of the offline mode: limits that come by themselves, what is left to spend, and what is spent without a budget. */
class LocalBudgetsTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private lateinit var bank: Account

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        phone.repository.create("CZK")
        bank = phone.account("Banka", opening = "1000000")
        block()
    }

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun monthOf(text: String) = Period.month(YearMonth.parse(text))

    private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

    private fun texts(money: List<Money>) = money.map { "${it.amount.plain()} ${it.currency.code}" }

    /** The app is closed and opened again on [date], which may also be an earlier day. */
    private fun openOn(date: String) = phone.restart(ChronoUnit.DAYS.between(phone.today, day(date)))

    private suspend fun budget(
        type: AutoBudgetType = AutoBudgetType.ROLLOVER,
        amount: String = "5000",
        period: BudgetPeriod = BudgetPeriod.MONTHLY,
        active: Boolean = true,
        currency: String? = null,
        name: String = "Jídlo",
    ): Budget = phone.management.createBudget(
        BudgetDraft(
            name = name,
            active = active,
            autoBudgetType = type,
            autoBudgetAmount = BigDecimal(amount),
            autoBudgetPeriod = period,
            autoBudgetCurrencyCode = currency,
        ),
    )

    private suspend fun plainBudget(name: String = "Jídlo") = phone.management.createBudget(BudgetDraft(name = name))

    private suspend fun edit(budget: Budget, change: (BudgetDraft) -> BudgetDraft) =
        phone.management.updateBudget(budget.id, change(phone.management.budgetDraft(budget.id)))

    private suspend fun setLimit(budget: Budget, start: String, end: String, amount: String?, currency: String? = "CZK") =
        phone.management.setBudgetLimit(budget.id, day(start), day(end), amount?.let(::BigDecimal), currency)

    private suspend fun spend(budget: Budget?, amount: String, on: String = phone.today.toString(), from: Account = bank): TransactionGroup {
        val split = phone.split(from, amount)
            .copy(date = day(on).atTime(12, 0).atZone(phone.zone).toOffsetDateTime(), budgetId = budget?.id)
        return phone.repository.createTransaction(phone.expense(split))
    }

    /** Every limit of [budget] as it is stored: "2026-12-01 5000" ("..end" when it is no month, the currency when foreign). */
    private suspend fun limits(budget: Budget): List<String> {
        phone.repository.budgets(phone.today, phone.today) // makes what is due
        val stored = LedgerRecords.ledgerOf(phone.store.load())
        val shown = phone.repository.readLedger { budgetLimits.toList() }
        assertEquals(stored.budgetLimits.toSet(), shown.toSet(), "stored as shown")
        return shown.filter { it.budgetId == budget.id }.sortedBy { it.start }.map {
            val month = it.start.dayOfMonth == 1 && it.end == it.start.plusMonths(1).minusDays(1)
            val dates = if (month) "${it.start}" else "${it.start}..${it.end}"
            "$dates ${it.amount.plain()}" + if (it.currency.code == "CZK") "" else " ${it.currency.code}"
        }
    }

    private suspend fun shownLimits(budget: Budget, month: Period) =
        phone.repository.budgets(month.start, month.end).single { it.id == budget.id }.limits

    // ---- Limits that come by themselves ----

    @Test
    fun `a new automatic budget has its limit at once and none for other months`() = offline {
        val food = budget()
        assertEquals("5000", food.limits.single().amount.plain())
        val sleeping = budget(active = false, name = "Dovolená")
        val weekly = budget(period = BudgetPeriod.WEEKLY, name = "Kapesné")
        phone.restart()
        assertEquals(listOf("2026-12-01 5000"), limits(food))
        assertEquals(listOf("2026-12-01 5000"), limits(sleeping), "also an inactive one gets the first limit")
        assertEquals(listOf("2026-12-14..2026-12-20 5000"), limits(weekly))
        for (month in listOf("2026-11", "2027-01")) assertTrue(shownLimits(food, monthOf(month)).isEmpty(), month)
    }

    @Test
    fun `the plan of the coming months knows what comes by itself`() = offline {
        for (type in listOf(AutoBudgetType.RESET, AutoBudgetType.ROLLOVER, AutoBudgetType.ADJUSTED)) budget(type, name = type.name)
        val plan = loadPlan(phone.repository, phone.today, ownLedger = true)
        assertEquals(3, plan.rows.size)
        for (row in plan.rows) {
            val current = row.cells.getValue(plan.months.first().start) as PlanCell.Limit
            assertEquals("5000", current.amount?.plain(), row.name)
            for (month in plan.months.drop(1)) {
                val cell = row.cells.getValue(month.start) as PlanCell.Limit
                assertEquals(null to "5000", cell.amount to cell.auto?.plain(), "${row.name} ${month.start}")
            }
        }
    }

    @Test
    fun `what the plan promises of a quarter, a half-year and a year comes`() = offline {
        val january = monthOf("2027-01")
        val budgets = listOf(BudgetPeriod.QUARTERLY, BudgetPeriod.HALF_YEAR, BudgetPeriod.YEARLY).map { budget(period = it, name = it.name) }
        val rows = loadPlan(phone.repository, phone.today, ownLedger = true).rows.associateBy { it.id }
        val promised = budgets.map { rows.getValue(it.id).cells.getValue(january.start) as PlanCell.Covered }
        assertTrue(promised.all { it.auto })
        // Without the limit of the running period there is nothing to roll over.
        for (budget in budgets) budget.limits.single().let { setLimit(budget, it.start.toString(), it.end.toString(), null) }
        openOn("2027-01-31")
        assertEquals(promised.map { it.amount.plain() }, budgets.map { proratedLimit(shownLimits(it, january).single(), january).plain() })
    }

    @Test
    fun `rollover adds what was left, but takes nothing off`() = offline {
        val saved = budget(name = "Zbylo")
        val overspent = budget(name = "Přečerpáno")
        spend(saved, "3000")
        spend(overspent, "6000")
        openOn("2027-01-01")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 7000"), limits(saved))
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 5000"), limits(overspent))
    }

    @Test
    fun `adjusted takes off what was overspent`() = offline {
        val expected = mapOf("6000" to "4000", "4000" to "6000", "10000" to "0", "10000.01" to "1", "90000" to "1")
        val budgets = expected.keys.associateWith { budget(AutoBudgetType.ADJUSTED, name = "Za $it").also { b -> spend(b, it) } }
        openOn("2027-01-04")
        for ((spent, amount) in expected) assertEquals("2027-01-01 $amount", limits(budgets.getValue(spent)).last(), "spent $spent")
    }

    @Test
    fun `a changed amount applies from the next month and keeps the leftover`() = offline {
        val food = budget()
        spend(food, "3000")
        edit(food) { it.copy(autoBudgetAmount = BigDecimal("8000")) }
        assertEquals(listOf("2026-12-01 5000"), limits(food))
        openOn("2027-01-01")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 10000"), limits(food))
    }

    @Test
    fun `an automatic budget switched on later starts next month, with what the user's own limit left`() = offline {
        val food = plainBudget()
        setLimit(food, "2026-12-01", "2026-12-31", "4000")
        spend(food, "1500")
        edit(food) { it.copy(autoBudgetType = AutoBudgetType.ROLLOVER, autoBudgetAmount = BigDecimal("5000")) }
        val empty = plainBudget("Zábava")
        edit(empty) { it.copy(autoBudgetType = AutoBudgetType.ROLLOVER, autoBudgetAmount = BigDecimal("900")) }
        assertEquals(listOf("2026-12-01 4000"), limits(food))
        assertTrue(limits(empty).isEmpty())
        openOn("2027-01-02")
        assertEquals("2027-01-01 7500", limits(food).last())
        assertEquals(listOf("2027-01-01 900"), limits(empty))
        // Switched off again: what is there stays, nothing more comes.
        edit(food) { it.copy(autoBudgetType = AutoBudgetType.NONE, autoBudgetAmount = null) }
        openOn("2027-03-01")
        assertEquals(listOf("2026-12-01 4000", "2027-01-01 7500"), limits(food))
    }

    @Test
    fun `a payment entered later changes no limit that exists`() = offline {
        openOn("2026-11-10")
        phone.rightDate()
        val food = budget()
        openOn("2026-12-05")
        assertEquals("2026-12-01 10000", limits(food).last())
        spend(food, "3000", on = "2026-11-20")
        setLimit(food, "2026-11-01", "2026-11-30", "9000")
        phone.restart()
        assertEquals(listOf("2026-11-01 9000", "2026-12-01 10000"), limits(food))
        openOn("2027-01-01")
        assertEquals("2027-01-01 15000", limits(food).last())
    }

    @Test
    fun `a limit planned and removed again leaves the month to the automatic budget`() = offline {
        val food = budget(AutoBudgetType.RESET)
        setLimit(food, "2027-02-01", "2027-02-28", "100")
        setLimit(food, "2027-03-01", "2027-03-31", "200")
        assertEquals(null, setLimit(food, "2027-03-01", "2027-03-31", null))
        openOn("2027-03-01")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 5000", "2027-02-01 100", "2027-03-01 5000"), limits(food))
    }

    @Test
    fun `a removed limit of the present month does not come back`() = offline {
        val food = budget()
        setLimit(food, "2026-12-01", "2026-12-31", null)
        openOn("2026-12-20")
        assertTrue(limits(food).isEmpty())
        openOn("2026-12-31")
        assertTrue(limits(food).isEmpty())
        openOn("2027-01-01")
        assertEquals(listOf("2027-01-01 5000"), limits(food), "nothing is left of a month without a limit")
        setLimit(food, "2027-01-01", "2027-01-31", null)
        openOn("2027-01-02")
        assertTrue(limits(food).isEmpty())
    }

    @Test
    fun `an app closed for three months catches up month by month`() = offline {
        val food = budget()
        val sleeping = budget(name = "Dovolená")
        edit(sleeping) { it.copy(active = false) }
        spend(food, "1000")
        openOn("2027-03-20")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 9000", "2027-02-01 14000", "2027-03-01 19000"), limits(food))
        assertEquals(listOf("2026-12-01 5000"), limits(sleeping))
        // Nothing is made up for the time it was switched off, and the present month is not new.
        edit(sleeping) { it.copy(active = true) }
        openOn("2027-04-01")
        assertEquals(listOf("2026-12-01 5000", "2027-04-01 5000"), limits(sleeping))
        assertEquals("2027-04-01 24000", limits(food).last())
    }

    @Test
    fun `the same limits come whether the app is opened every day or once`() {
        fun run(name: String, days: List<String>): List<String> {
            var result = emptyList<String>()
            val phone = TestPhone(File(directory, name).apply { mkdirs() })
            runBlocking {
                phone.repository.create("CZK")
                val bank = phone.account("Banka", opening = "100000")
                val budget = phone.management.createBudget(
                    BudgetDraft("Jídlo", autoBudgetType = AutoBudgetType.ADJUSTED, autoBudgetAmount = BigDecimal("5000")),
                )
                for (on in listOf("2026-12-20", "2027-01-15", "2027-02-10")) {
                    val split = phone.split(bank, "5700").copy(date = day(on).atTime(9, 0).atZone(phone.zone).toOffsetDateTime(), budgetId = budget.id)
                    phone.repository.createTransaction(phone.expense(split))
                }
                for (on in days) {
                    phone.restart(ChronoUnit.DAYS.between(phone.today, day(on)))
                    phone.repository.budgets(phone.today, phone.today)
                }
                result = phone.repository.readLedger { budgetLimits.map { "${it.start} ${it.amount}" } }
            }
            return result
        }
        val everyDay = run("daily", generateSequence(day("2026-12-21")) { it.plusDays(1) }.takeWhile { it <= day("2027-03-05") }.map { "$it" }.toList())
        assertEquals(listOf("2026-12-01 5000.00", "2027-01-01 4300.00", "2027-02-01 3600.00", "2027-03-01 2900.00"), everyDay)
        assertEquals(everyDay, run("once", listOf("2027-03-05")))
    }

    @Test
    fun `an own limit in another currency stops the automatic one and is not carried over`() = offline {
        val food = budget()
        setLimit(food, "2027-01-01", "2027-01-31", "100", "EUR")
        openOn("2027-02-01")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 100 EUR", "2027-02-01 5000"), limits(food))
    }

    /** The editor shows the main currency then, and a draft without a code means it. */
    @Test
    fun `an automatic budget switched off and on again is in the main currency`() = offline {
        val trips = budget(AutoBudgetType.RESET, "200", currency = "EUR")
        edit(trips) { it.copy(autoBudgetType = AutoBudgetType.NONE, autoBudgetAmount = null, autoBudgetCurrencyCode = null) }
        assertEquals("CZK", setLimit(trips, "2027-06-01", "2027-06-30", "1", currency = null)?.currency?.code)
        edit(trips) { it.copy(autoBudgetType = AutoBudgetType.RESET, autoBudgetAmount = BigDecimal("5000"), autoBudgetCurrencyCode = null) }
        openOn("2027-01-01")
        assertEquals(listOf("2026-12-01 200 EUR", "2027-01-01 5000", "2027-06-01 1"), limits(trips))
    }

    @Test
    fun `every kind of period begins on its first day`() = offline {
        val expected = mapOf(
            BudgetPeriod.DAILY to listOf("2026-12-20..2026-12-20", "2026-12-21..2026-12-21"),
            BudgetPeriod.WEEKLY to listOf("2026-12-14..2026-12-20", "2026-12-21..2026-12-27"),
            BudgetPeriod.QUARTERLY to listOf("2026-10-01..2026-12-31"),
            BudgetPeriod.HALF_YEAR to listOf("2026-07-01..2026-12-31"),
            BudgetPeriod.YEARLY to listOf("2026-01-01..2026-12-31"),
        )
        val budgets = expected.keys.associateWith { budget(AutoBudgetType.RESET, "100", it, name = it.name) }
        openOn("2026-12-21")
        for ((period, dates) in expected) assertEquals(dates.map { "$it 100" }, limits(budgets.getValue(period)), period.name)
        openOn("2027-01-01")
        assertEquals("2027-01-01..2027-03-31 100", limits(budgets.getValue(BudgetPeriod.QUARTERLY)).last())
        assertEquals("2027-01-01..2027-06-30 100", limits(budgets.getValue(BudgetPeriod.HALF_YEAR)).last())
        assertEquals("2027-01-01..2027-12-31 100", limits(budgets.getValue(BudgetPeriod.YEARLY)).last())
        assertEquals("2026-12-28..2027-01-03 100", limits(budgets.getValue(BudgetPeriod.WEEKLY)).last())
        // A changed period starts with its own next one.
        edit(budgets.getValue(BudgetPeriod.YEARLY)) { it.copy(autoBudgetPeriod = BudgetPeriod.MONTHLY) }
        openOn("2029-12-31")
        assertEquals(1 + 1 + 35, limits(budgets.getValue(BudgetPeriod.YEARLY)).size)
        assertEquals(1108, limits(budgets.getValue(BudgetPeriod.DAILY)).size)
    }

    @Test
    fun `a budget alert is shown once although the budget changes`() = offline {
        val food = budget(AutoBudgetType.RESET, "1000")
        spend(food, "900")
        suspend fun keys() = budgetAlerts(phone.repository.budgets(phone.today, phone.today), phone.today)
            .also { alerts -> assertEquals(listOf(BudgetLevel.WARNING), alerts.map { it.level }) }.map { it.key }
        val before = keys()
        edit(food) { it.copy(autoBudgetAmount = BigDecimal("7000")) }
        phone.restart()
        assertEquals(before, keys())
    }

    @Test
    fun `limits that come by themselves are announced, but are nobody's entry`() = offline {
        budget()
        openOn("2027-01-01")
        var changes = 0
        var writes = 0
        runBlocking {
            val jobs = listOf(
                launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { phone.repository.changes.collect { changes++ } },
                launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { phone.repository.userWrites.collect { writes++ } },
            )
            repeat(2) { phone.repository.budgets(phone.today, phone.today) }
            jobs.forEach { it.cancel() }
        }
        assertEquals(1 to 0, changes to writes)
    }

    @Test
    fun `a limit that cannot be stored comes later and never twice`() = offline {
        val food = budget()
        openOn("2027-01-01")
        phone.store.failWrites = true
        assertTrue(shownLimits(food, monthOf("2027-01")).isEmpty())
        assertEquals(1, shownLimits(food, monthOf("2026-12")).size)
        // The run of today is still missing when the budget changes: January has begun with the old settings.
        phone.store.failWrites = false
        edit(food) { it.copy(autoBudgetAmount = BigDecimal("100")) }
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 10000"), limits(food))
        openOn("2027-02-01")
        assertEquals("2027-02-01 10100", limits(food).last())
    }

    // ---- A phone with a wrong clock ----

    @Test
    fun `a clock that was two years ahead leaves nothing behind`() = offline {
        val food = budget()
        setLimit(food, "2027-05-01", "2027-05-31", "77")
        openOn("2028-12-20")
        assertEquals(25, limits(food).size)
        spend(null, "1") // also something entered on that day
        val late = budget(name = "Založený později")
        openOn("2026-12-20")
        phone.rightDate()
        spend(food, "3000")
        openOn("2026-12-21")
        assertEquals(listOf("2026-12-01 5000", "2027-05-01 77"), limits(food))
        openOn("2027-01-01")
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 7000", "2027-05-01 77"), limits(food))
        assertEquals(listOf("2026-12-01 5000", "2027-01-01 10000"), limits(late), "like one entered on the right day")
        openOn("2027-06-01")
        assertEquals(listOf("2027-04-01 22000", "2027-05-01 77", "2027-06-01 5077"), limits(food).takeLast(3))
    }

    @Test
    fun `a phone that lost its time changes nothing`() = offline {
        val food = budget()
        openOn("2027-02-03")
        setLimit(food, "2027-01-01", "2027-01-31", null)
        val before = limits(food)
        val rows = phone.store.rows.toMap()
        openOn("1970-01-01")
        assertEquals(before, limits(food))
        assertEquals(rows, phone.store.rows.toMap())
        openOn("2027-02-04")
        assertEquals(before, limits(food))
        openOn("2027-03-01")
        assertEquals(before + "2027-03-01 20000", limits(food))
    }

    @Test
    fun `a journey to the west takes no limit back`() = offline {
        val food = budget()
        val daily = budget(AutoBudgetType.RESET, "100", BudgetPeriod.DAILY, name = "Kapesné")
        openOn("2027-01-01")
        val before = limits(food) to limits(daily)
        openOn("2026-12-31")
        assertEquals(before, limits(food) to limits(daily))
        openOn("2027-01-01")
        assertEquals(before, limits(food) to limits(daily))
    }

    // ---- Data of versions that did not store the limits ----

    @Test
    fun `a limit removed in an older version stays removed`() = offline {
        val food = budget(AutoBudgetType.RESET)
        val fun_ = budget(AutoBudgetType.ROLLOVER, "900", name = "Zábava")
        openOn("2027-01-10")
        // Written before the limits were stored: only where they start and which of them were removed.
        val limit = phone.store.load().filter { it.kind == RecordKind.BUDGET_LIMIT }.map { RecordKey(it.kind, it.id) }
        val old = phone.store.load().filter { it.kind == RecordKind.BUDGET }
            .map { it.copy(json = it.json.replace(Regex("\"autoFrom\":\"[0-9-]+\""), "\"autoFrom\":\"2026-11-01\"")) }
        val removed = StoredRecord(
            RecordKind.META, "suppressed_limits",
            """["${food.id}|2027-01-01|2027-01-31","${food.id}|2027-03-01|2027-03-31","${fun_.id}|2026-11-01|2026-11-30"]""",
        )
        phone.store.apply(old + removed, limit)
        phone.restart()
        assertEquals(listOf("2026-11-01 5000", "2026-12-01 5000"), limits(food))
        assertEquals(listOf("2026-12-01 900", "2027-01-01 1800"), limits(fun_))
        assertTrue(phone.store.rows.keys.none { it.id == "suppressed_limits" })
        openOn("2027-03-01")
        assertEquals(listOf("2027-02-01 5000", "2027-03-01 5000"), limits(food).takeLast(2))
    }

    // ---- Left to spend ----

    private suspend fun left(start: String = "2026-12-01", end: String = "2026-12-31") =
        texts(phone.repository.summary(day(start), day(end)).leftToSpend)

    @Test
    fun `a yearly limit has the spending of the whole year against it`() = offline {
        val holiday = plainBudget("Dovolená")
        assertTrue(left().isEmpty(), "budgets without any limit")
        setLimit(holiday, "2026-01-01", "2026-12-31", "12000")
        for (month in 1..11) spend(holiday, "1000", on = "2026-%02d-15".format(month))
        assertEquals(listOf("1000 CZK"), left())
        spend(holiday, "300")
        spend(null, "50")
        spend(plainBudget("Bez limitu"), "800")
        phone.restart()
        assertEquals(listOf("700 CZK"), left())
        assertEquals(left(), left("2026-12-20", "2026-12-20"), "of a day like of its month")
        assertTrue(left("2027-01-01", "2027-01-31").isEmpty())
    }

    @Test
    fun `every currency is left on its own and inactive budgets do not count`() = offline {
        val euros = phone.account("Eura", currency = "EUR")
        val trip = plainBudget("Cesta")
        setLimit(trip, "2026-12-01", "2026-12-31", "200", "EUR")
        spend(trip, "50", from = euros)
        spend(trip, "999")
        assertEquals(listOf("150 EUR"), left(), "crowns have no limit")
        val food = budget(AutoBudgetType.RESET)
        spend(food, "1200")
        assertEquals(listOf("3800 CZK", "150 EUR"), left())
        edit(food) { it.copy(active = false) }
        phone.restart()
        assertEquals(listOf("150 EUR"), left())
        edit(trip) { it.copy(active = false) }
        assertTrue(left().isEmpty())
    }

    // ---- Spending by budget ----

    private fun named(rows: List<NamedAmount>) = rows.map { "${it.id} ${it.name} ${it.amount.plain()} ${it.currency.code}" }

    @Test
    fun `spending without a budget is a row of its own`() = offline {
        val none = AppTexts.string(R.string.data_no_budget)
        val euros = phone.account("Eura", currency = "EUR")
        val food = plainBudget()
        val old = plainBudget("Staré")
        spend(food, "100")
        spend(old, "40")
        spend(null, "300")
        spend(null, "7")
        spend(null, "20", from = euros)
        edit(old) { it.copy(active = false) }
        phone.restart()
        val december = monthOf("2026-12")
        val rows = phone.repository.expensesByBudget(december.start, december.end)
        assertEquals(
            listOf("null $none 307 CZK", "${food.id} Jídlo 100 CZK", "${old.id} Staré 40 CZK", "null $none 20 EUR"),
            named(rows),
        )
        val spent = phone.repository.summary(december.start, december.end).spent.single { it.currency.code == "CZK" }.amount
        assertEquals(spent.abs().plain(), rows.filter { it.currency.code == "CZK" }.map { it.amount }.reduce(BigDecimal::add).plain())

        val river = buildCashFlowRiver(
            CashFlowSources(
                period = december,
                primary = phone.repository.primaryCurrency(),
                history = phone.repository.incomeExpenseHistory(december.start, december.end, ChartPeriod.YEAR),
                incomeBySource = phone.extras.incomeByRevenue(december.start, december.end),
                expensesByBudget = rows,
                expensesByCategory = phone.repository.expensesByCategory(december.start, december.end),
                budgets = phone.repository.budgets(december.start, december.end),
                subscriptions = null,
            ),
            phone.today,
        )
        assertEquals(listOf("307"), river.byBudget!!.filter { it.kind == StreamKind.UNBUDGETED }.map { it.amount.plain() })
    }

    // ---- Inactive budgets ----

    @Test
    fun `an inactive budget is not offered, but its transactions keep it`() = offline {
        val food = plainBudget()
        val old = plainBudget("Staré jídlo")
        val saved = spend(old, "40")
        edit(old) { it.copy(active = false) }
        phone.restart()
        assertEquals(listOf(food.id), phone.repository.autocompleteBudgets("").map { it.id })
        assertEquals(listOf(food.id), phone.repository.autocompleteBudgets("jídlo").map { it.id })
        val split = phone.split(bank, "55", journalId = saved.first.journalId).copy(budgetId = old.id)
        phone.repository.updateTransaction(saved.id, phone.expense(split))
        phone.repository.updateTransactions(listOf(saved.id), BulkChange.SetCategory("Potraviny"))
        phone.restart()
        assertEquals("55 Staré jídlo", phone.repository.transaction(saved.id).first.run { "${amount.plain()} $budgetName" })
        assertEquals(TransactionType.WITHDRAWAL, phone.repository.transaction(saved.id).type)
    }

    @Test
    fun `an inactive budget hides its limits and has them back when it is active again`() = offline {
        val food = budget(AutoBudgetType.RESET)
        spend(food, "1200")
        val before = shownLimits(food, monthOf("2026-12"))
        assertEquals("5000 1200", before.single().run { "${amount.plain()} ${spent?.plain()}" })
        val hidden = edit(food) { it.copy(active = false) }
        assertTrue(hidden.limits.isEmpty())
        phone.restart()
        assertTrue(phone.management.budget(food.id).limits.isEmpty())
        val inactive = phone.repository.budgets(day("2026-12-01"), day("2026-12-31")).single()
        assertFalse(inactive.active)
        assertTrue(inactive.limits.isEmpty())
        assertEquals(listOf("1200 CZK"), texts(inactive.spent))
        edit(food) { it.copy(active = true) }
        assertEquals(before, shownLimits(food, monthOf("2026-12")))
    }

    // ---- Piggy banks ----

    @Test
    fun `a lower target takes the money from the first account on`() = offline {
        val second = phone.account("Spoření")
        val third = phone.account("Hotovost")
        val ids = listOf(bank.id, second.id, third.id)
        val piggy = phone.management.createPiggyBank(PiggyBankDraft("Kolo", accountIds = ids, targetAmount = BigDecimal("2000")))
        for ((id, amount) in ids.zip(listOf("600", "400", "100"))) phone.repository.changePiggyBankAmount(piggy.id, id, BigDecimal(amount), null)
        suspend fun lower(target: String): List<String> {
            val draft = phone.management.piggyBankDraft(piggy.id).copy(targetAmount = BigDecimal(target))
            assertThrows(FireflyException.Validation::class.java) { runBlocking { phone.management.updatePiggyBank(piggy.id, draft) } }
            phone.management.updatePiggyBank(piggy.id, draft.copy(moneyRemovalConfirmed = true))
            phone.restart()
            return phone.repository.piggyBanks().single().accounts.map { it.currentAmount.plain() }
        }
        assertEquals(listOf("300", "400", "100"), lower("800"))
        assertEquals(listOf("0", "150", "100"), lower("250"))
    }
}
