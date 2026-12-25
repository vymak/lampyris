package cz.vymak.lampyris.ui.year

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.CZK
import cz.vymak.lampyris.ui.history.EUR
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.assertAmount
import cz.vymak.lampyris.ui.history.big
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.history
import cz.vymak.lampyris.ui.months.Change
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class YearLogicTest {

    private fun months(label: String, vararg values: Pair<String, String>) =
        ChartSeries(label, CZK, values.map { (month, value) -> ChartPoint(YearMonth.parse(month).atDay(1), big(value)) })

    private val range = yearRange(2026, TODAY)

    private fun source(
        entries: List<HistoryEntry> = emptyList(),
        historyBefore: List<ChartSeries> = emptyList(),
        categoriesBefore: List<NamedAmount> = emptyList(),
        from: String = "2025-11-17",
    ) = YearSource(
        range = range,
        primary = CZK,
        history = listOf(
            months("earned", "2026-08" to "50000", "2026-09" to "50000", "2026-10" to "50000", "2026-11" to "50000", "2026-12" to "50000"),
            months("spent", "2026-08" to "40000", "2026-09" to "30000", "2026-10" to "45000", "2026-11" to "35000", "2026-12" to "10000"),
        ),
        historyBefore = historyBefore,
        categories = listOf(
            NamedAmount(null, "No category", big("70000"), CZK), NamedAmount("1", "Groceries", big("40000"), CZK),
            NamedAmount("2", "Housing", big("30000"), CZK), NamedAmount("3", "Trips", big("300"), EUR),
        ),
        categoriesBefore = categoriesBefore,
        merchants = emptyList(),
        netWorthStart = listOf(Money(big("100000"), CZK)),
        netWorthEnd = listOf(Money(big("190000"), CZK)),
        transactions = history(entries, from),
    )

    @Test
    fun `the year that opens and its range`() {
        assertEquals(2026, firstYear(TODAY))
        assertEquals(2026, firstYear(day("2027-02-28")))
        assertEquals(2027, firstYear(day("2027-03-01")))
        assertEquals(Period(day("2026-01-01"), TODAY), range)
        assertEquals(Period.year(2025), yearRange(2025, TODAY))
        assertEquals(day("2027-02-28"), yearRange(2028, day("2028-02-29")).yearEarlier().end)
    }

    @Test
    fun `totals, months and the savings rate`() {
        val review = yearReview(source())
        assertAmount("250000", review.income)
        assertAmount("160000", review.expenses)
        assertEquals(0.36, checkNotNull(review.savingsRate), 1e-9)
        assertEquals(12, review.months.size)
        assertEquals(YearMonth.of(2026, 10), review.dearestMonth?.month)
        // December is not over yet.
        assertEquals(YearMonth.of(2026, 9), review.cheapestMonth?.month)
        assertNull(review.incomeChange)
        assertNull(review.more)
        assertEquals(listOf("EUR"), review.otherCurrencies)
        assertAmount("190000", review.netWorthEnd)
    }

    @Test
    fun `the comparison with the year before`() {
        val before = listOf(months("earned", "2025-01" to "200000"), months("spent", "2025-01" to "200000"))
        val review = yearReview(
            source(
                historyBefore = before,
                categoriesBefore = listOf(
                    NamedAmount("1", "Groceries", big("25000"), CZK), NamedAmount("4", "Car", big("90000"), CZK), NamedAmount(null, "No category", big("1"), CZK),
                ),
            ),
        )
        assertEquals(Change.By(0.25), review.incomeChange)
        assertEquals(Change.By(-0.2), review.expensesChange)
        assertEquals("Housing", review.more?.name)
        assertEquals("Car", review.less?.name)
        assertAmount("-90000", review.less?.difference)
    }

    /** From month [from] on 40 000 in and 30 000 out every month. */
    private fun steady(year: Int, from: Int) = listOf("earned" to "40000", "spent" to "30000").map { (label, value) ->
        months(label, *(from..12).map { "$year-%02d".format(it) to value }.toTypedArray())
    }

    @Test
    fun `only the months since the user started are compared`() {
        val grown = source(
            historyBefore = steady(2025, from = 11),
            categoriesBefore = listOf(NamedAmount("1", "Groceries", big("16000"), CZK)),
        ).copy(history = steady(2026, from = 1), categories = listOf(NamedAmount("1", "Groceries", big("96000"), CZK)))
        val review = yearReview(grown)
        assertEquals(listOf(Change.By(0.0), Change.By(0.0)), listOf(review.incomeChange, review.expensesChange))
        assertEquals(YearMonth.of(2026, 11), review.comparedFrom)
        assertEquals(YearMonth.of(2026, 11) to YearMonth.of(2026, 12), review.free().comparedMonths)
        assertNull(review.more)
        // The whole year is still shown.
        assertAmount("480000", review.income)
        assertAmount("360000", review.expenses)

        val whole = yearReview(grown.copy(historyBefore = steady(2025, from = 1)))
        assertEquals(Change.By(0.0), whole.incomeChange)
        assertNull(whole.comparedFrom)
        assertEquals("Groceries", whole.more?.name)
    }

    @Test
    fun `the month the user started in the middle of is not compared`() = runTest {
        val asked = mutableListOf<String>()
        /** 1 000 a day from [started] on. */
        suspend fun review(started: String): YearReview {
            val days = generateSequence(day(started)) { it.plusDays(1) }.takeWhile { !it.isAfter(day("2026-12-31")) }.toList()
            fun history(year: Int) = listOf(
                ChartSeries("spent", CZK, (1..12).map { month -> ChartPoint(YearMonth.of(year, month).atDay(1), big("${1000 * days.count { it.year == year && it.monthValue == month }}")) }),
            )
            val repository = object : FireflyRepository by DemoFireflyRepository(latencyMs = 0) {
                override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
                    asked += "$start $end"
                    return Page(emptyList(), currentPage = 1, totalPages = 1, total = days.count { it in start!!..end!! })
                }
            }
            asked.clear()
            val whole = source().copy(range = Period.year(2026), history = history(2026), historyBefore = history(2025))
            return yearReview(whole.copy(partialBefore = partialMonth(repository, whole.range.yearEarlier(), whole.historyBefore, whole.currency)))
        }
        // From 25 December: nothing is left to compare with.
        assertEquals(listOf(null, null), review("2025-12-25").let { listOf(it.expensesChange, it.comparedFrom) })
        assertEquals(listOf("2025-12-01 2025-12-07"), asked)
        // From 20 November: December is.
        assertEquals(listOf(Change.By(0.0), YearMonth.of(2026, 12)), review("2025-11-20").let { listOf(it.expensesChange, it.comparedFrom) })
        // A first month with payments from its first days counts as a whole one.
        assertEquals(YearMonth.of(2026, 11), review("2025-11-03").comparedFrom)
        // January says nothing about when the user started, so nothing is asked.
        assertEquals(listOf(Change.By(0.0), null), review("2024-05-05").let { listOf(it.expensesChange, it.comparedFrom) })
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `the year is in the currency of the money when nothing is in the primary one`() {
        val zeros = listOf(ChartSeries("spent", EUR, listOf(ChartPoint(day("2026-12-01"), big("0")))))
        val koruna = source(listOf(entry("2026-12-13", "12000", "Albert")), listOf(months("spent", "2025-01" to "1", "2025-12" to "9999"))).copy(
            primary = EUR,
            history = listOf(months("earned", "2026-12" to "40000"), months("spent", "2026-12" to "12000")) + zeros,
            categories = listOf(NamedAmount("1", "Groceries", big("12000"), CZK)),
            netWorthStart = listOf(Money(big("5"), EUR), Money(big("100"), CZK)),
        )
        val review = yearReview(koruna)
        assertEquals(CZK, review.currency)
        assertFalse(review.isEmpty)
        assertAmount("40000", review.income)
        assertAmount("28000", review.saved)
        assertEquals(Change.By(0.2), review.expensesChange)
        assertEquals(listOf("Groceries"), review.categories.map { it.name })
        assertAmount("12000", review.moments?.largest?.amount)
        assertAmount("100", review.netWorthStart)
        assertEquals(emptyList<String>(), review.otherCurrencies)
        // Anything in the primary one keeps the year in it, and the note says that something is missing, be it only income.
        val euros = ChartSeries("spent", EUR, listOf(ChartPoint(day("2026-11-01"), big("5"))))
        val euro = yearReview(koruna.copy(history = koruna.history + euros, categories = emptyList()))
        assertEquals(EUR, euro.currency)
        assertAmount("5", euro.expenses)
        assertEquals(listOf("CZK"), euro.otherCurrencies)
    }

    @Test
    fun `the moments of the year`() {
        val entries = listOf(
            entry("2026-08-03", "100", "Bakery"), entry("2026-08-04", "90", "Bakery"), entry("2026-08-10", "80", "Bakery"),
            // One purchase of two splits, on a Monday like most.
            entry("2026-08-17", "900", "Shop", groupId = "big"), entry("2026-08-17", "600", "Shop", groupId = "big"),
            entry("2026-08-17", "50", "Bus"), entry("2026-08-20", "1400", "Dentist", subscriptionId = "s"),
            entry("2026-08-18", "50000", "Employer", TransactionType.DEPOSIT),
            entry("2025-12-30", "99999", "Before"), entry("2026-12-28", "77777", "Ahead"), entry("2026-08-19", "9000", "Abroad", currency = EUR),
        ).sortedBy { it.date }
        val moments = checkNotNull(yearMoments(entries, Period(day("2026-01-01"), day("2026-08-31")), CZK, big("2900")))
        assertEquals(8, moments.transactions)
        assertAmount("1500", moments.largest?.amount)
        assertEquals("Shop", moments.largest?.title)
        assertEquals(DearestDay(day("2026-08-17"), big("1550")), moments.dearestDay)
        assertEquals(Favourite("Bakery", 3), moments.favourite)
        assertEquals(DayOfWeek.MONDAY, moments.busiestWeekday)
        // Since the 3rd: 29 days, 6 of them with a payment; the longest run is from the 21st on.
        assertEquals(23, moments.freeDays)
        assertEquals(11, moments.longestFreeRun)
        assertAmount("100", moments.perDay)
        assertAmount("1400", moments.subscriptions)
        assertNull(yearMoments(entries, Period.year(2024), CZK, big("0")))
    }

    @Test
    fun `an incomplete history leaves the moments out`() {
        val entries = listOf(entry("2026-08-03", "100"))
        assertEquals(1, yearReview(source(entries)).moments?.transactions)
        val cut = yearReview(source(entries, from = "2026-03-01"))
        assertNull(cut.moments)
        assertFalse(cut.complete)
    }

    @Test
    fun `the picture has a category but no amount`() {
        val card = yearCard(yearReview(source(listOf(entry("2026-08-03", "100")))))
        assertEquals("Groceries", card.topCategory)
        assertEquals(25.0, checkNotNull(card.topCategoryPercent), 1e-9)
        assertEquals(36.0, checkNotNull(card.savedPercent), 1e-9)
        assertEquals(DayOfWeek.MONDAY, card.busiestWeekday)
        assertNull(yearCard(yearReview(source()).copy(savingsRate = -0.1)).savedPercent)
    }

    @Test
    fun `without Plus there is the summary and what the picture shows, and only true promises`() {
        val before = listOf(months("earned", "2025-01" to "200000"), months("spent", "2025-01" to "200000"))
        val entries = listOf(entry("2026-08-03", "1234", "Dentist"), entry("2026-08-04", "90", "Bakery"))
        val review = yearReview(source(entries, before, listOf(NamedAmount("4", "Vehicle", big("90000"), CZK))))
        val free = review.free()
        assertAmount("250000", free.income)
        assertAmount("90000", free.saved)
        assertEquals("Groceries", free.card.topCategory)
        assertEquals(listOf(true, true, true), listOf(free.canCompare, free.hasMoments, free.hasNetWorth))
        for (locked in listOf("Housing", "Vehicle", "Dentist", "Bakery", "1234", "190000", "45000", "40000")) assertFalse(locked in free.toString(), "$locked in $free")

        val cut = yearReview(source(entries, from = "2026-03-01")).free()
        assertEquals(listOf(false, false), listOf(cut.canCompare, cut.hasMoments))
    }
}
