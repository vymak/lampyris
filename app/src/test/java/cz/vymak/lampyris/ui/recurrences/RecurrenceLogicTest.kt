package cz.vymak.lampyris.ui.recurrences

import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.recurrence.RepetitionRule
import cz.vymak.lampyris.domain.recurrence.parseRepetitionRule
import cz.vymak.lampyris.ui.common.LoadState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

class RecurrenceLogicTest {

    private val today = LocalDate.of(2026, 12, 10)
    private val keep = WeekendHandling.KEEP
    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "2", code = "EUR", symbol = "€")

    private fun d(text: String): LocalDate = LocalDate.parse(text)

    private fun dates(vararg text: String): List<LocalDate> = text.map(::d)

    // ---- Schedule preview (mirrors Firefly III v6.7.15) ----

    @Test
    fun monthlyUsesTheDayAndTheLastDayOfShorterMonths() {
        assertEquals(
            dates("2027-01-15", "2027-02-15", "2027-03-15"),
            previewOccurrences(RepetitionRule.Monthly(15), 0, keep, d("2027-01-15"), today),
        )
        assertEquals(
            dates("2027-01-31", "2027-02-28", "2027-03-31"),
            previewOccurrences(RepetitionRule.Monthly(31), 0, keep, d("2027-01-10"), today),
        )
    }

    @Test
    fun monthlyAfterThePassedDayUsesCarbonMonthOverflow() {
        // Carbon addMonth(): 31 January + 1 month = 3 March, so February is skipped (server behaviour).
        assertEquals(
            dates("2027-03-30", "2027-04-30", "2027-05-30"),
            previewOccurrences(RepetitionRule.Monthly(30), 0, keep, d("2027-01-31"), today),
        )
    }

    @Test
    fun theOwnLedgerGoesByTheCalendar() {
        val fifth = RepetitionRule.Monthly(5)
        assertEquals(d("2027-10-05"), previewOccurrences(fifth, 0, keep, d("2027-08-31"), today).first(), "a server")
        assertEquals(
            dates("2027-09-05", "2027-10-05", "2027-11-05"),
            previewOccurrences(fifth, 0, keep, d("2027-08-31"), today, byCalendar = true),
        )
        assertEquals(
            dates("2027-09-05", "2027-11-05", "2028-01-05"),
            previewOccurrences(fifth, 1, keep, d("2027-08-31"), today, byCalendar = true),
        )
        assertEquals(d("2027-10-05"), lastOccurrence(fifth, 0, keep, d("2027-08-31"), 2, byCalendar = true))
        // 29 February comes back in every leap year.
        val leapDay = RepetitionRule.Yearly(MonthDay.of(2, 29))
        val firstYears = dates("2028-02-29", "2029-03-01", "2030-03-01", "2031-03-01")
        assertEquals(
            firstYears + d("2032-03-01"),
            previewOccurrences(leapDay, 0, keep, d("2028-01-01"), today, limit = 5),
            "a server",
        )
        assertEquals(
            firstYears + d("2032-02-29"),
            previewOccurrences(leapDay, 0, keep, d("2028-01-01"), today, limit = 5, byCalendar = true),
        )
    }

    @Test
    fun skipCountsPeriodsFromTheFirstDate() {
        assertEquals(
            dates("2027-01-15", "2027-03-15", "2027-05-15"),
            previewOccurrences(RepetitionRule.Monthly(15), 1, keep, d("2027-01-15"), today),
        )
        assertEquals(
            dates("2027-01-18", "2027-02-01", "2027-02-15"),
            previewOccurrences(RepetitionRule.Weekly(DayOfWeek.MONDAY), 1, keep, d("2027-01-13"), today),
        )
    }

    @Test
    fun weeklyStartsOnTheNextMatchingDay() {
        assertEquals(
            dates("2027-01-18", "2027-01-25", "2027-02-01"),
            previewOccurrences(RepetitionRule.Weekly(DayOfWeek.MONDAY), 0, keep, d("2027-01-13"), today),
        )
        assertEquals(
            dates("2027-01-08", "2027-01-15", "2027-01-22"),
            previewOccurrences(RepetitionRule.Weekly(DayOfWeek.FRIDAY), 0, keep, d("2027-01-08"), today),
        )
    }

    @Test
    fun nthWeekdayDropsTheFirstMonthOccurrenceBeforeTheFirstDate() {
        assertEquals(
            dates("2027-01-14", "2027-02-11", "2027-03-11"),
            previewOccurrences(RepetitionRule.NthWeekday(2, DayOfWeek.THURSDAY), 0, keep, d("2027-01-01"), today),
        )
        assertEquals(
            dates("2027-02-01", "2027-03-01", "2027-04-05"),
            previewOccurrences(RepetitionRule.NthWeekday(1, DayOfWeek.MONDAY), 0, keep, d("2027-01-20"), today),
        )
    }

    @Test
    fun yearlyMovesToNextYearWhenTheDateHasPassed() {
        assertEquals(
            dates("2027-05-03", "2028-05-03", "2029-05-03"),
            previewOccurrences(RepetitionRule.Yearly(MonthDay.of(5, 3)), 0, keep, d("2027-01-01"), today),
        )
        assertEquals(
            dates("2028-01-03", "2029-01-03", "2030-01-03"),
            previewOccurrences(RepetitionRule.Yearly(MonthDay.of(1, 3)), 0, keep, d("2027-01-10"), today),
        )
    }

    @Test
    fun weekendHandlingMovesSkipsAndDeduplicates() {
        assertEquals(
            dates("2027-01-08", "2027-01-11", "2027-01-12"),
            previewOccurrences(RepetitionRule.Daily, 0, WeekendHandling.NEXT_MONDAY, d("2027-01-08"), today),
        )
        assertEquals(
            dates("2027-01-07", "2027-01-08", "2027-01-11"),
            previewOccurrences(RepetitionRule.Daily, 0, WeekendHandling.PREVIOUS_FRIDAY, d("2027-01-07"), today),
        )
        assertEquals(
            dates("2027-01-18", "2027-02-16", "2027-03-16"),
            previewOccurrences(RepetitionRule.Monthly(16), 0, WeekendHandling.NEXT_MONDAY, d("2027-01-01"), today),
        )
        assertTrue(
            previewOccurrences(RepetitionRule.Weekly(DayOfWeek.SATURDAY), 0, WeekendHandling.SKIP, d("2027-01-01"), today)
                .isEmpty(),
        )
    }

    @Test
    fun endConditionsLimitThePreview() {
        assertEquals(
            dates("2027-01-15", "2027-02-15"),
            previewOccurrences(RepetitionRule.Monthly(15), 0, keep, d("2027-01-15"), today, maxRepetitions = 2),
        )
        assertEquals(
            dates("2027-01-15", "2027-02-15"),
            previewOccurrences(RepetitionRule.Monthly(15), 0, keep, d("2027-01-15"), today, repeatUntil = d("2027-02-20")),
        )
        assertEquals(d("2027-03-15"), lastOccurrence(RepetitionRule.Monthly(15), 0, keep, d("2027-01-15"), 3))
    }

    @Test
    fun previewOfAnOldScheduleStartsAfterToday() {
        assertEquals(d("2026-12-11"), previewOccurrences(RepetitionRule.Daily, 0, keep, d("1975-01-01"), today).first())
    }

    // ---- Moments ----

    @Test
    fun parsesServerMoments() {
        assertEquals(RepetitionRule.NthWeekday(2, DayOfWeek.WEDNESDAY), parseRepetitionRule(RepetitionType.NDOM, "2,3"))
        assertEquals(RepetitionRule.Yearly(MonthDay.of(10, 1)), parseRepetitionRule(RepetitionType.YEARLY, "2026-10-01"))
        assertEquals(RepetitionRule.Monthly(24), parseRepetitionRule(RepetitionType.MONTHLY, "24"))
        assertEquals(RepetitionRule.Daily, parseRepetitionRule(RepetitionType.DAILY, ""))
        assertNull(parseRepetitionRule(RepetitionType.WEEKLY, "8"))
        assertNull(parseRepetitionRule(RepetitionType.NDOM, "6,1"))
        assertNull(parseRepetitionRule(RepetitionType.YEARLY, "2027-02-30"))
    }

    @Test
    fun buildsApiMoments() {
        assertEquals("", RepetitionRule.Daily.apiMoment(2027))
        assertEquals("1", RepetitionRule.Weekly(DayOfWeek.MONDAY).apiMoment(2027))
        assertEquals("31", RepetitionRule.Monthly(31).apiMoment(2027))
        assertEquals("2,4", RepetitionRule.NthWeekday(2, DayOfWeek.THURSDAY).apiMoment(2027))
        assertEquals("2027-05-03", RepetitionRule.Yearly(MonthDay.of(5, 3)).apiMoment(2027))
        // 29 February needs a leap year to be a valid date for the server.
        assertEquals("2028-02-29", RepetitionRule.Yearly(MonthDay.of(2, 29)).apiMoment(2027))
    }

    @Test
    fun derivesMomentsFromADate() {
        assertEquals(RepetitionRule.NthWeekday(2, DayOfWeek.THURSDAY), ruleFromDate(RepetitionType.NDOM, d("2027-01-14")))
        assertEquals(RepetitionRule.Monthly(14), ruleFromDate(RepetitionType.MONTHLY, d("2027-01-14")))
        assertEquals(5, weekOfMonth(d("2027-01-29")))
    }

    @Test
    fun normalisesOccurrencesPerMonth() {
        fun per(rule: RepetitionRule, skip: Int, weekend: WeekendHandling = keep) =
            rule.occurrencesPerMonth(skip, weekend).setScale(4, RoundingMode.HALF_UP).toPlainString()
        assertEquals("4.3333", per(RepetitionRule.Weekly(DayOfWeek.MONDAY), 0))
        assertEquals("0.5000", per(RepetitionRule.Monthly(1), 1))
        assertEquals("0.0833", per(RepetitionRule.Yearly(MonthDay.of(1, 1)), 0))
        assertEquals("30.4167", per(RepetitionRule.Daily, 0))
        assertEquals("21.7262", per(RepetitionRule.Daily, 0, WeekendHandling.SKIP))
        assertEquals("0.0000", per(RepetitionRule.Weekly(DayOfWeek.SUNDAY), 0, WeekendHandling.SKIP))
    }

    // ---- List model ----

    private fun recurrence(
        id: String,
        title: String,
        type: TransactionType,
        amount: String,
        occurrences: List<LocalDate>,
        active: Boolean = true,
        moment: String = "15",
        firstDate: LocalDate = d("2025-01-01"),
        repeatUntil: LocalDate? = null,
        nrOfRepetitions: Int? = null,
        currency: Currency = czk,
    ) = Recurrence(
        id = id,
        type = type,
        title = title,
        description = "",
        firstDate = firstDate,
        latestDate = null,
        repeatUntil = repeatUntil,
        nrOfRepetitions = nrOfRepetitions,
        applyRules = true,
        active = active,
        notes = null,
        repetitions = listOf(
            RecurrenceRepetition("r$id", RepetitionType.MONTHLY, moment, 0, keep, null, occurrences),
        ),
        transactions = listOf(
            RecurrenceTransaction(
                id = "t$id", amount = BigDecimal(amount), currency = currency, foreignAmount = null,
                foreignCurrencyCode = null, description = title, sourceId = "1", sourceName = "Běžný účet",
                destinationId = "2", destinationName = "Pronajímatel", categoryId = null, categoryName = null,
                budgetId = null, budgetName = null, subscriptionId = null, subscriptionName = null, piggyBankId = null,
                tags = emptyList(),
            ),
        ),
    )

    @Test
    fun upcomingOccurrencesHideInactiveAndDatesBeforeTheFirstDate() {
        val moved = recurrence(
            "1", "Nájem", TransactionType.WITHDRAWAL, "100",
            occurrences = dates("2026-12-15", "2027-01-15", "2027-02-15"),
            firstDate = d("2027-01-01"),
        )
        assertEquals(dates("2027-01-15", "2027-02-15"), moved.upcomingOccurrences(today))
        assertTrue(moved.copy(active = false).upcomingOccurrences(today).isEmpty())
    }

    @Test
    fun detectsFinishedRecurrences() {
        assertTrue(recurrence("1", "A", TransactionType.WITHDRAWAL, "1", emptyList(), repeatUntil = d("2026-12-01")).isFinished(today))
        assertTrue(recurrence("2", "B", TransactionType.WITHDRAWAL, "1", emptyList(), nrOfRepetitions = 3).isFinished(today))
        assertFalse(recurrence("3", "C", TransactionType.WITHDRAWAL, "1", emptyList()).isFinished(today))
        assertFalse(recurrence("4", "D", TransactionType.WITHDRAWAL, "1", dates("2027-01-15"), nrOfRepetitions = 3).isFinished(today))
    }

    @Test
    fun buildsSortedListAndMonthlyTotals() {
        val data = buildRecurrencesData(
            listOf(
                recurrence("1", "Nájem", TransactionType.WITHDRAWAL, "14500", dates("2026-12-15")),
                recurrence("2", "Výplata", TransactionType.DEPOSIT, "42000", dates("2026-12-11")),
                recurrence("3", "Spoření", TransactionType.TRANSFER, "5000", dates("2027-01-07")),
                recurrence("4", "Archiv", TransactionType.WITHDRAWAL, "999", dates("2026-12-12"), active = false),
                recurrence("5", "Předplatné", TransactionType.WITHDRAWAL, "10", dates("2026-12-20"), currency = eur),
            ),
            today,
            czk,
        )
        assertEquals(listOf("2", "1", "5", "3"), data.active.map { it.id })
        assertEquals(listOf("4"), data.inactive.map { it.id })
        assertNull(data.inactive.single().nextDate)
        val main = data.totals.first()
        assertEquals("CZK", main.currency.code)
        assertEquals(0, BigDecimal("14500").compareTo(main.expenses))
        assertEquals(0, BigDecimal("42000").compareTo(main.income))
        assertEquals("EUR", data.totals[1].currency.code)
        assertEquals(0, BigDecimal("10").compareTo(data.totals[1].expenses))
    }

    @Test
    fun onlySimpleRecurrencesAreEditable() {
        val simple = recurrence("1", "Nájem", TransactionType.WITHDRAWAL, "100", dates("2027-01-15"))
        assertTrue(simple.isEditableInApp)
        val draft = simple.toDraft(active = false)
        assertNotNull(draft)
        assertFalse(draft!!.active)
        assertEquals("t1", draft.transactionId)
        assertNull(draft.description)
        assertEquals("15", draft.repetitionMoment)
        val split = simple.copy(transactions = simple.transactions + simple.transactions)
        assertFalse(split.isEditableInApp)
        assertNull(split.toDraft())
    }

    // ---- Server field errors ----

    @Test
    fun mapsServerFieldKeys() {
        assertEquals(RecurrenceField.SOURCE, recurrenceFieldFor("transactions.0.source_id"))
        assertEquals(RecurrenceField.DESTINATION, recurrenceFieldFor("transactions.0.destination_id"))
        assertEquals(RecurrenceField.MOMENT, recurrenceFieldFor("repetitions.0.moment"))
        assertEquals(RecurrenceField.TAGS, recurrenceFieldFor("transactions.0.tags.1"))
        assertEquals(RecurrenceField.AMOUNT, recurrenceFieldFor("transactions.0.foreign_amount"))
        assertEquals(RecurrenceField.END_COUNT, recurrenceFieldFor("nr_of_repetitions"))
        assertEquals(RecurrenceField.END_DATE, recurrenceFieldFor("repeat_until"))
        assertNull(recurrenceFieldFor("transactions"))
        assertNull(recurrenceFieldFor("description"))
    }

    // ---- Editor form ----

    private val checking = AccountChoice("1", "Běžný účet", AccountKind.ASSET, czk)
    private val landlord = AccountChoice("7", "Pronajímatel", AccountKind.EXPENSE, null)

    private fun validForm() = RecurrenceForm(
        title = " Nájem ",
        amount = "14 500,50",
        transactionDescription = "Nájem",
        source = checking,
        destination = landlord,
        firstDate = d("2027-01-15"),
        budget = NamedChoice("4", "Domácnost"),
        endMode = RecurrenceEndMode.COUNT,
        repetitionCount = "12",
    )

    @Test
    fun buildsTheDraftOfANewRecurrence() {
        val form = validForm()
        assertTrue(form.validate(isNew = true, today = today, amountDecimals = 2, accountsChanged = true).isEmpty())
        val draft = form.toDraft(original = null, amountDecimals = 2)!!
        assertEquals("14500.50", draft.amount.toPlainString())
        assertEquals("Nájem", draft.title)
        assertEquals(RepetitionType.MONTHLY, draft.repetitionType)
        assertEquals("15", draft.repetitionMoment)
        assertEquals(12, draft.nrOfRepetitions)
        assertNull(draft.repeatUntil)
        assertEquals("CZK", draft.currencyCode)
        assertEquals("4", draft.budgetId)
        assertNull(draft.notes)
        assertNull(draft.transactionId)
    }

    @Test
    fun updateDraftKeepsStoredValuesAndClearsNotes() {
        val original = RecurrenceOriginal(
            transactionId = "18", description = "", subscriptionId = "5", currencyCode = "CZK",
            sourceId = "1", destinationId = "7",
        )
        val draft = validForm().copy(notes = "", endMode = RecurrenceEndMode.FOREVER).toDraft(original, 2)!!
        assertEquals("18", draft.transactionId)
        assertEquals("5", draft.subscriptionId)
        assertNull(draft.description)
        assertEquals("", draft.notes)
        assertNull(draft.repeatUntil)
        assertNull(draft.nrOfRepetitions)
    }

    @Test
    fun validatesTheForm() {
        val bad = validForm().copy(
            firstDate = today,
            amount = "0",
            endMode = RecurrenceEndMode.UNTIL_DATE,
            repeatUntil = d("2026-01-01"),
        )
        assertEquals(
            setOf(RecurrenceField.AMOUNT, RecurrenceField.FIRST_DATE, RecurrenceField.END_DATE),
            bad.validate(isNew = true, today = today, amountDecimals = 2, accountsChanged = true).keys,
        )
        // An edited recurrence may keep a first date in the past.
        assertFalse(
            validForm().copy(firstDate = d("2020-01-01"))
                .validate(isNew = false, today = today, amountDecimals = 2, accountsChanged = false)
                .containsKey(RecurrenceField.FIRST_DATE),
        )
    }

    @Test
    fun rejectsTransfersBetweenIncompatibleAccounts() {
        val transfer = validForm().copy(
            type = TransactionType.TRANSFER,
            budget = null,
            destination = AccountChoice("9", "Eurový účet", AccountKind.ASSET, eur),
        )
        assertTrue(transfer.validate(true, today, 2, accountsChanged = true).containsKey(RecurrenceField.DESTINATION))
        assertTrue(transfer.validate(false, today, 2, accountsChanged = false).isEmpty())
        val toLiability = transfer.copy(destination = AccountChoice("10", "Hypotéka", AccountKind.LIABILITY, czk, "mortgage"))
        assertTrue(toLiability.validate(true, today, 2, accountsChanged = true).containsKey(RecurrenceField.DESTINATION))
    }

    @Test
    fun typeChangeMovesTheOwnAccount() {
        val deposit = validForm().withType(TransactionType.DEPOSIT)
        assertEquals("1", deposit.destination?.id)
        assertNull(deposit.source)
        assertNull(deposit.budget)
        val transfer = deposit.withType(TransactionType.TRANSFER)
        assertEquals("1", transfer.source?.id)
        assertNull(transfer.destination)
    }

    @Test
    fun offersAccountTypesByDirection() {
        val liabilities = listOf("Loan", "Debt", "Mortgage")
        assertEquals(
            listOf("Expense account", "Cash account") + liabilities,
            accountTypesFor(TransactionType.WITHDRAWAL, PickerTarget.DESTINATION, checking),
        )
        assertEquals(
            listOf("Revenue account", "Cash account") + liabilities,
            accountTypesFor(TransactionType.DEPOSIT, PickerTarget.SOURCE, null),
        )
        assertEquals(listOf("Asset account"), accountTypesFor(TransactionType.TRANSFER, PickerTarget.DESTINATION, checking))
        assertEquals(
            listOf("Loan", "Debt", "Mortgage"),
            accountTypesFor(
                TransactionType.TRANSFER,
                PickerTarget.DESTINATION,
                AccountChoice("3", "Půjčka", AccountKind.LIABILITY, czk, "loan"),
            ),
        )
    }

    private val loan = AccountChoice("3", "Půjčka", AccountKind.LIABILITY, czk, "loan")

    @Test
    fun betweenTwoLiabilitiesThereAreOnlyTransfers() {
        assertEquals(listOf("Expense account", "Cash account"), accountTypesFor(TransactionType.WITHDRAWAL, PickerTarget.DESTINATION, loan))
        assertEquals(listOf("Revenue account", "Cash account"), accountTypesFor(TransactionType.DEPOSIT, PickerTarget.SOURCE, loan))
        val instalment = validForm().copy(destination = loan)
        val other = AccountChoice("4", "Hypotéka", AccountKind.LIABILITY, czk, "mortgage")
        assertTrue(instalment.isPossiblePair(checking, loan))
        assertFalse(instalment.isPossiblePair(other, loan))
        assertTrue(instalment.copy(type = TransactionType.TRANSFER).isPossiblePair(other, loan))
        // The payee stays the first one: it is preselected in the editor of a new account.
        assertEquals(listOf(AccountType.EXPENSE, AccountType.LIABILITY), instalment.newAccountTypes(PickerTarget.DESTINATION))
    }

    @Test
    fun anInstalmentNeedsOneCurrency() {
        val instalment = validForm().copy(destination = loan)
        assertTrue(instalment.validate(true, today, 2, accountsChanged = true).isEmpty())
        val euros = instalment.copy(destination = loan.copy(currency = eur))
        assertTrue(euros.validate(true, today, 2, accountsChanged = true).containsKey(RecurrenceField.DESTINATION))
        assertTrue(euros.validate(false, today, 2, accountsChanged = false).isEmpty(), "a stored one stays")
        // A payee is in no currency of its own.
        assertTrue(validForm().copy(destination = landlord.copy(currency = eur)).validate(true, today, 2, accountsChanged = true).isEmpty())
    }

    @Test
    fun aLoanAloneIsNoPayee() {
        fun picker(vararg found: AccountChoice) = RecurrenceEditorUiState(
            isNew = true, load = LoadState.Success(Unit), form = validForm().copy(destination = null),
            picker = PickerState(PickerTarget.DESTINATION, results = LoadState.Success(found.map { PickerOption(it.id, it.name, it) })),
        ).emptyAccounts()
        assertEquals(EmptyAccounts.NO_COUNTERPARTY, picker())
        assertEquals(EmptyAccounts.NO_COUNTERPARTY, picker(loan))
        assertNull(picker(landlord, loan))
    }

    @Test
    fun theFormSurvivesAProcessDeath() {
        val form = validForm().copy(
            type = TransactionType.DEPOSIT, source = loan, destination = checking, category = NamedChoice("2", "Půjčky"), budget = null,
            tags = listOf("dluh"), tagInput = "ban", repetitionType = RepetitionType.NDOM, weekday = DayOfWeek.SUNDAY, dayOfMonth = 31,
            nthWeek = 5, nthWeekday = DayOfWeek.FRIDAY, yearlyDate = MonthDay.of(2, 29), momentFollowsFirstDate = false,
            descriptionFollowsTitle = false, skip = 2, weekend = WeekendHandling.NEXT_MONDAY, endMode = RecurrenceEndMode.UNTIL_DATE,
            repeatUntil = d("2028-01-15"), repetitionCount = "7", applyRules = false, active = false, notes = "první\ndruhý",
        )
        assertEquals(form, decodeRecurrenceForm(form.encode()))
        assertEquals(validForm(), decodeRecurrenceForm(validForm().encode()))
        assertNull(decodeRecurrenceForm(null))
        assertNull(decodeRecurrenceForm("{not json"))
        assertNull(decodeRecurrenceForm(form.encode().replace("DEPOSIT", "UNKNOWN")))
        assertNull(decodeRecurrenceForm(form.encode().replace("2028-01-15", "15.1.2028")))
    }
}
