package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.Subscription
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

class NotificationRulesTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val today = LocalDate.of(2026, 12, 11)

    // ---- Subscriptions ----

    /** Monthly on the [day] of the month; [payDates] and [paid] as the mapper keeps them for the check period. */
    private fun monthly(
        day: Int,
        payDates: List<LocalDate> = emptyList(),
        paid: List<LocalDate> = emptyList(),
        active: Boolean = true,
        id: String = "1",
    ) = Subscription(
        id = id,
        name = "Nájem",
        currency = czk,
        amountMin = BigDecimal("1000"),
        amountMax = BigDecimal("1000"),
        date = LocalDate.of(2026, 1, day),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = active,
        payDates = payDates,
        paidDates = paid.map { PaidDate(transactionGroupId = "9", transactionJournalId = "9", date = it) },
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )

    @Test
    fun aPaymentDueWithinTheLeadTimeIsDue() {
        val subscription = monthly(12, payDates = listOf(LocalDate.of(2026, 12, 12)))
        val due = dueSubscriptions(listOf(subscription), today, leadDays = 1)
        assertEquals(listOf(DueSubscription(subscription, LocalDate.of(2026, 12, 12))), due)
        assertEquals("sub:1:2026-12-12", due.single().key)
    }

    @Test
    fun onTheDueDateOnlyTodayCounts() {
        val tomorrow = monthly(12, payDates = listOf(LocalDate.of(2026, 12, 12)))
        assertEquals(emptyList<DueSubscription>(), dueSubscriptions(listOf(tomorrow), today, leadDays = 0))
        val dueToday = monthly(11, payDates = listOf(today))
        assertEquals(listOf(today), dueSubscriptions(listOf(dueToday), today, leadDays = 0).map { it.dueDate })
    }

    @Test
    fun aPaymentMadeAFewDaysEarlySettlesItsDueDate() {
        // Due on the 12th, paid on the 8th: Firefly III still lists the 12th (it is after the last payment).
        val subscription = monthly(
            12,
            payDates = listOf(LocalDate.of(2026, 12, 12)),
            paid = listOf(LocalDate.of(2026, 12, 8)),
        )
        assertEquals(emptyList<DueSubscription>(), dueSubscriptions(listOf(subscription), today, leadDays = 3))
    }

    @Test
    fun overdueAndInactiveSubscriptionsAreNotUpcoming() {
        val overdue = monthly(5, payDates = listOf(LocalDate.of(2026, 12, 5)))
        val inactive = monthly(12, payDates = listOf(LocalDate.of(2026, 12, 12)), active = false, id = "2")
        assertEquals(emptyList<DueSubscription>(), dueSubscriptions(listOf(overdue, inactive), today, leadDays = 3))
    }

    @Test
    fun theCheckPeriodLooksBackForEarlyPayments() {
        val period = subscriptionCheckPeriod(today, leadDays = 3)
        assertEquals(LocalDate.of(2026, 7, 24), period.start, "also far enough to know how long ahead it is usually paid")
        assertEquals(LocalDate.of(2027, 1, 28), period.end)
    }

    // ---- Budgets ----

    private fun budget(
        amount: String,
        spent: String?,
        start: LocalDate = LocalDate.of(2026, 12, 1),
        end: LocalDate = LocalDate.of(2026, 12, 31),
        active: Boolean = true,
    ) = Budget(
        id = "5",
        name = "Jídlo",
        active = active,
        spent = emptyList(),
        limits = listOf(
            BudgetLimit(
                id = "50",
                budgetId = "5",
                start = start,
                end = end,
                amount = BigDecimal(amount),
                currency = czk,
                spent = spent?.let(::BigDecimal),
                period = "monthly",
            ),
        ),
        autoBudgetType = null,
        autoBudgetAmount = null,
        autoBudgetPeriod = null,
        notes = null,
        order = null,
    )

    private fun levels(vararg budgets: Budget) = budgetAlerts(budgets.toList(), today).map { it.level }

    @Test
    fun budgetLevelsFollowTheBars() {
        assertEquals(emptyList<BudgetLevel>(), levels(budget("5000", "3999.99")))
        assertEquals(listOf(BudgetLevel.WARNING), levels(budget("5000", "4000")))
        // Exactly the limit is still the amber bar; only more than the limit is exceeded.
        assertEquals(listOf(BudgetLevel.WARNING), levels(budget("5000", "5000.00")))
        assertEquals(listOf(BudgetLevel.EXCEEDED), levels(budget("5000", "5000.01")))
    }

    @Test
    fun limitsThatCannotBeJudgedAreSkipped() {
        assertEquals(emptyList<BudgetLevel>(), levels(budget("0", "100")))
        assertEquals(emptyList<BudgetLevel>(), levels(budget("5000", null)))
        assertEquals(emptyList<BudgetLevel>(), levels(budget("5000", "6000", active = false)))
        // A limit of another period (the next month) does not count today.
        assertEquals(
            emptyList<BudgetLevel>(),
            levels(budget("5000", "6000", start = LocalDate.of(2027, 1, 1), end = LocalDate.of(2027, 1, 31))),
        )
    }

    @Test
    fun budgetKeysNameTheLimitAndLevel() {
        val alert = budgetAlerts(listOf(budget("5000", "4500")), today).single()
        assertEquals("budget:50:80", alert.key)
        assertEquals(0.9, alert.ratio, 1e-9)
    }

    // ---- Low balance ----

    private fun account(id: String, balance: String, active: Boolean = true) = Account(
        id = id,
        name = "Účet $id",
        type = AccountType.ASSET,
        role = "defaultAsset",
        currency = czk,
        balance = BigDecimal(balance),
        balanceInPrimary = null,
        active = active,
        includeInNetWorth = true,
        accountNumber = null,
        iban = null,
        liabilityType = null,
        liabilityDirection = null,
        notes = null,
        lastActivity = null,
        order = null,
        groupTitle = null,
    )

    @Test
    fun onlyAccountsBelowTheirThreshold() {
        val thresholds = mapOf("1" to BigDecimal("5000"), "2" to BigDecimal("5000"), "4" to BigDecimal("-2000"))
        val low = lowBalances(
            listOf(
                account("1", "4999.99"),
                account("2", "5000.00"),
                account("3", "10"),
                account("4", "-2500"),
                account("5", "1", active = false),
            ),
            thresholds + ("5" to BigDecimal("100")),
        )
        assertEquals(listOf("low:1", "low:4"), low.map { it.key })
    }

    // ---- Shown notifications ----

    @Test
    fun anExceededBudgetAlsoCountsItsWarningAsShown() {
        val fired = updatedFired(emptyMap(), today, listOf("budget:50:100"), stillLow = null)
        assertEquals(mapOf("budget:50:100" to today, "budget:50:80" to today), fired)
    }

    @Test
    fun oldKeysAreForgottenAndLowBalancesRearm() {
        val fired = mapOf(
            "sub:1:2026-08-01" to LocalDate.of(2026, 8, 1),
            "sub:1:2026-12-12" to LocalDate.of(2026, 12, 11),
            "low:1" to LocalDate.of(2026, 1, 1),
            "low:2" to LocalDate.of(2026, 12, 1),
        )
        // Account 1 is still low (kept however old), account 2 went up again (forgotten, so it notifies next time).
        val updated = updatedFired(fired, today, shown = emptyList(), stillLow = setOf("low:1"))
        assertEquals(setOf("sub:1:2026-12-12", "low:1"), updated.keys)
        // Balances not checked this time: keep them.
        assertEquals(setOf("sub:1:2026-12-12", "low:1", "low:2"), updatedFired(fired, today, emptyList(), null).keys)
    }

    @Test
    fun quietHoursFromNineToEight() {
        assertFalse(isQuietHour(LocalTime.of(20, 59)))
        assertTrue(isQuietHour(LocalTime.of(21, 0)))
        assertTrue(isQuietHour(LocalTime.of(3, 0)))
        assertTrue(isQuietHour(LocalTime.of(7, 59)))
        assertFalse(isQuietHour(LocalTime.of(8, 0)))
    }
}
