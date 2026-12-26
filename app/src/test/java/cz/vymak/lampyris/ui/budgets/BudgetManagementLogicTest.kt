package cz.vymak.lampyris.ui.budgets

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetManagementLogicTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    private val eur = Currency(id = "2", code = "EUR", symbol = "€")
    private val start = LocalDate.of(2026, 12, 1)
    private val end = LocalDate.of(2026, 12, 31)

    private fun limit(id: String, from: LocalDate, to: LocalDate, amount: String, currency: Currency = czk, spent: String? = null) =
        BudgetLimit(
            id = id,
            budgetId = "b",
            start = from,
            end = to,
            amount = BigDecimal(amount),
            currency = currency,
            spent = spent?.let { BigDecimal(it) },
            period = null,
        )

    private fun budget(limits: List<BudgetLimit>, spent: List<Money> = emptyList(), auto: String? = null) = Budget(
        id = "b",
        name = "Potraviny",
        active = true,
        spent = spent,
        limits = limits,
        autoBudgetType = auto,
        autoBudgetAmount = auto?.let { BigDecimal("9000") },
        autoBudgetPeriod = auto?.let { "monthly" },
        notes = null,
        order = null,
    )

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0, "expected $expected, was $actual")
    }

    // --- limit sheet ---

    @Test
    fun limitInfoFindsTheExactLimitAndWarnsAboutOverlappingOnes() {
        val week = limit("w", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7), "1000")
        val month = limit("m", start, end, "9000", spent = "-5230.50")
        val euro = limit("e", start, end, "100", currency = eur)
        val info = budgetLimitInfo(budget(listOf(week, euro, month), auto = "rollover"), start, end, czk)
        assertEquals("m", info.exact?.id, "the primary currency's exact limit wins")
        assertEquals(listOf("w"), info.others.map { it.id }, "other dates in the same currency add up")
        assertEquals("CZK", info.currency?.code)
        assertAmount("5230.50", info.spent)
        assertTrue(info.hasAutoBudget)
        assertTrue(info.autoCarriesOver)
        assertEquals(BudgetPeriod.MONTHLY, info.autoPeriod)
    }

    @Test
    fun theAmountInTheLimitSheetFollowsTheCurrencyUntilTheUserActs() {
        val both = budget(listOf(limit("e", start, end, "200", currency = eur), limit("m", start, end, "5000")))
        fun sheet(primary: Currency?, entry: LimitEntry) = limitSheetContent(both, start, end, primary, entry).let {
            Triple(it.info.exact?.id, it.info.currency?.code, it.text.filterNot(Char::isWhitespace).substringBefore(','))
        }
        // The primary currency is loaded after the sheet opened: the untouched amount changes with the limit.
        val untouched = LimitEntry()
        assertEquals(Triple("e", "EUR", "200"), sheet(null, untouched))
        assertEquals(Triple("m", "CZK", "5000"), sheet(czk, untouched))

        // What the user typed (or a limit they are removing) stays, and so does its currency.
        val typed = untouched.touched(eur, "250")
        assertEquals(Triple("e", "EUR", "250"), sheet(czk, typed))
        assertEquals(LimitEntry("300", "EUR"), typed.touched(czk, "300"))
        assertEquals(Triple("e", "EUR", "200"), sheet(czk, untouched.touched(eur)))
        assertEquals(Triple("m", "CZK", ""), sheet(czk, untouched.touched(czk, "")))

        // Typed before any currency was known: the primary currency.
        val blank = limitSheetContent(budget(emptyList()), start, end, czk, untouched.touched(null, "100"))
        assertEquals("CZK", blank.info.currency?.code)
        assertEquals("100", blank.text)
    }

    @Test
    fun limitInfoWithoutLimitsUsesPrimaryCurrencyAndBudgetSpending() {
        val info = budgetLimitInfo(budget(emptyList(), spent = listOf(Money(BigDecimal("-120"), eur), Money(BigDecimal("300"), czk))), start, end, czk)
        assertNull(info.exact)
        assertTrue(info.others.isEmpty())
        assertEquals("CZK", info.currency?.code)
        assertAmount("300", info.spent)
        assertFalse(info.hasAutoBudget)

        val unknownPrimary = budgetLimitInfo(budget(emptyList(), spent = listOf(Money(BigDecimal("120"), eur))), start, end, null)
        assertEquals("EUR", unknownPrimary.currency?.code)
    }

    @Test
    fun anOpenSheetSurvivesTheEndOfTheProcess() {
        val request = LimitRequest("b", Period(start, end), Period.year(2026))
        val saved = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(request) }.toByteArray()
        assertEquals(request, ObjectInputStream(ByteArrayInputStream(saved)).readObject())
    }

    @Test
    fun theSheetForAYearNamesTheLimitsInside() {
        val year = Period.year(2026)
        val yearly = limit("y", year.start, year.end, "12000", spent = "9500")
        val march = limit("m", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), "1000")
        val info = budgetLimitInfo(budget(listOf(yearly, march)), year.start, year.end, czk)
        assertEquals("y" to listOf("m"), info.exact?.id to info.others.map { it.id })
        assertAmount("9500", info.spent)
        assertEquals(Period.year(2025), previousPeriod(year.start, year.end))
    }

    private fun travel(limits: List<BudgetLimit> = emptyList(), code: String? = "EUR") =
        budget(limits, auto = "reset").copy(autoBudgetAmount = BigDecimal("100"), autoBudgetCurrencyCode = code)

    @Test
    fun limitInfoKeepsTheCurrencyOfTheAutomaticAmount() {
        fun codes(budget: Budget, vararg known: Currency) =
            budgetLimitInfo(budget, start, end, czk, autoBudgetCurrency(budget, known.toList())).let { it.currency?.code to it.autoCurrency?.code }
        // No limit yet: a new one is in euros, although the user's main currency is the koruna.
        assertEquals("EUR" to "EUR", codes(travel(), czk, eur))
        // A stored limit in korunas stays one, only the automatic amount is in euros.
        assertEquals("CZK" to "EUR", codes(travel(listOf(limit("m", start, end, "120"))), czk, eur))
        // Its symbol is not known (yet): the code stands for it.
        assertEquals("EUR", autoBudgetCurrency(travel(), listOf(czk))?.symbol)
        assertEquals("€", autoBudgetCurrency(travel(), listOf(czk, eur))?.symbol)
        // The source does not say, or there is no automatic amount.
        assertEquals("CZK" to "CZK", codes(travel(code = null), czk, eur))
        assertEquals("CZK" to "CZK", codes(travel().copy(autoBudgetType = null), czk, eur))
    }

    @Test
    fun theLimitSheetKeepsTheCurrencyItWasTypedIn() {
        fun sheet(budget: Budget, entry: LimitEntry, currencies: List<Currency> = listOf(czk, eur)) =
            limitSheetContent(budget, start, end, czk, entry, currencies).let {
                listOf(it.info.exact?.id, it.info.currency?.code, it.info.autoCurrency?.code, it.text)
            }
        val untouched = LimitEntry()
        // Typed while the currencies were being loaded: still in the euros of the automatic amount.
        val shown = limitSheetContent(travel(), start, end, czk, untouched).info.currency
        assertEquals("EUR", shown?.code)
        assertEquals(listOf(null, "EUR", "EUR", "120"), sheet(travel(), untouched.touched(shown, "120")))

        // The limit is gone meanwhile: neither in the euros of the automatic amount, nor in those of another limit.
        val typed = untouched.touched(czk, "6000")
        assertEquals(listOf("m", "CZK", "EUR", "6000"), sheet(travel(listOf(limit("m", start, end, "5000"))), typed))
        assertEquals(listOf(null, "CZK", "EUR", "6000"), sheet(travel(), typed))
        assertEquals(listOf(null, "CZK", "EUR", "6000"), sheet(travel(listOf(limit("e", start, end, "200", currency = eur))), typed))
    }

    @Test
    fun theLimitSheetLoadsAllCurrenciesOnlyForAnAutomaticAmountInAnUnknownOne() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            var asked = 0
            val repository = object : FireflyRepository by unsupported<FireflyRepository>() {
                override suspend fun primaryCurrency() = czk
            }
            val management = object : ManagementRepository by unsupported<ManagementRepository>() {
                override suspend fun currencies() = listOf(czk, eur).also { asked++ }
            }
            fun load(budget: Budget) = BudgetLimitViewModel(repository, management, budget, start, end).state.value
            for (known in listOf(budget(emptyList()), travel(code = "CZK"), travel(listOf(limit("e", start, end, "200", currency = eur))))) {
                assertEquals(true to emptyList<Currency>(), load(known).let { it.currenciesLoaded to it.currencies })
            }
            assertEquals(0, asked)
            assertEquals(true to listOf(czk, eur), load(travel()).let { it.currenciesLoaded to it.currencies })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun limitInfoIgnoresLimitsOutsideThePeriod() {
        val november = limit("n", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "500")
        val info = budgetLimitInfo(budget(listOf(november)), start, end, czk)
        assertNull(info.exact)
        assertTrue(info.others.isEmpty())
    }

    @Test
    fun amountInputIsChecked() {
        assertEquals(AmountInput.Blank, parseAmountInput("  ", 2))
        assertEquals(AmountInput.Invalid, parseAmountInput("12,3,4", 2))
        assertEquals(AmountInput.Zero, parseAmountInput("0,00", 2))
        assertEquals(AmountInput.TooLarge, parseAmountInput("99999999999", 2))
        assertEquals(AmountInput.TooManyDecimals(0), parseAmountInput("12,5", 0))
        val valid = parseAmountInput("9 000,50", 2)
        assertTrue(valid is AmountInput.Valid)
        assertAmount("9000.50", (valid as AmountInput.Valid).amount)
        assertAmount("12", (parseAmountInput("12", 0) as AmountInput.Valid).amount)
    }

    @Test
    fun previousPeriodKeepsTheShape() {
        assertEquals(Period(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), previousPeriod(start, end))
        assertEquals(
            Period(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 30)),
            previousPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7)),
        )
        assertNull(previousPeriod(end, start))
    }

    // --- editor ---

    @Test
    fun editorValidatesNameAndAutoBudgetAmount() {
        val empty = BudgetForm()
        assertTrue(validateBudgetForm(empty, 2, attempted = false).isEmpty(), "missing values wait for a save attempt")
        assertEquals(setOf(BudgetField.NAME), validateBudgetForm(empty, 2, attempted = true).keys)
        assertEquals(setOf(BudgetField.NAME), validateBudgetForm(BudgetForm(name = "x".repeat(101)), 2, attempted = false).keys)

        val auto = BudgetForm(name = "Potraviny", autoType = AutoBudgetType.RESET)
        assertEquals(setOf(BudgetField.AUTO_AMOUNT), validateBudgetForm(auto, 2, attempted = true).keys)
        assertEquals(setOf(BudgetField.AUTO_AMOUNT), validateBudgetForm(auto.copy(autoAmount = "0"), 2, attempted = false).keys)
        assertTrue(validateBudgetForm(auto.copy(autoAmount = "9000"), 2, attempted = true).isEmpty())
        assertTrue(validateBudgetForm(auto.copy(autoType = AutoBudgetType.NONE), 2, attempted = true).isEmpty())
    }

    @Test
    fun draftSendsNotesOnOneLineAndClearsThemOnlyWhenTheyExisted() {
        val form = BudgetForm(name = " Potraviny ", notes = "Jídlo\n a drogerie ", autoType = AutoBudgetType.ROLLOVER, autoAmount = "9 000", autoCurrencyCode = "EUR")
        val draft = form.toDraft(isNew = true, original = BudgetForm(), decimals = 2)
        assertEquals("Potraviny", draft.name)
        assertEquals("Jídlo a drogerie", draft.notes)
        assertEquals(AutoBudgetType.ROLLOVER, draft.autoBudgetType)
        assertAmount("9000", draft.autoBudgetAmount)
        assertEquals("EUR", draft.autoBudgetCurrencyCode)

        assertNull(BudgetForm(name = "A").toDraft(isNew = true, original = BudgetForm(), decimals = 2).notes, "create: no empty note")
        assertEquals("", BudgetForm(name = "A").toDraft(isNew = false, original = BudgetForm(notes = "old"), decimals = 2).notes)
        assertNull(BudgetForm(name = "A").toDraft(isNew = false, original = BudgetForm(), decimals = 2).notes)

        val none = form.copy(autoType = AutoBudgetType.NONE).toDraft(isNew = false, original = form, decimals = 2)
        assertNull(none.autoBudgetAmount)
        assertNull(none.autoBudgetCurrencyCode)
    }

    @Test
    fun draftRoundTripsThroughTheForm() {
        val draft = BudgetDraft(
            name = "Dovolená",
            active = false,
            notes = "Léto",
            autoBudgetType = AutoBudgetType.ADJUSTED,
            autoBudgetAmount = BigDecimal("1500.50"),
            autoBudgetPeriod = BudgetPeriod.HALF_YEAR,
            autoBudgetCurrencyCode = "CZK",
        )
        val form = draft.toForm(decimals = 2)
        assertEquals("1500,50", form.autoAmount)
        assertEquals(draft, form.toDraft(isNew = false, original = form, decimals = 2))
    }

    @Test
    fun serverErrorsMapToFields() {
        val (mapped, unmapped) = mapBudgetServerErrors(
            mapOf(
                "name" to listOf("This name is already in use."),
                "auto_budget_amount" to listOf("The amount is required."),
                "auto_budget_currency_code" to listOf("Invalid currency."),
                "something" to listOf("?"),
            ),
        )
        assertEquals("This name is already in use.", mapped[BudgetField.NAME])
        assertEquals("The amount is required.", mapped[BudgetField.AUTO_AMOUNT])
        assertEquals("Invalid currency.", mapped[BudgetField.AUTO_CURRENCY])
        assertEquals(setOf("something"), unmapped.keys)
    }

    @Test
    fun editorHintsDescribeTheAutoBudgetChange() {
        val none = BudgetForm(name = "A")
        val reset = none.copy(autoType = AutoBudgetType.RESET, autoAmount = "100")
        fun state(isNew: Boolean, original: BudgetForm, form: BudgetForm) =
            BudgetEditorUiState(isNew = isNew, form = form, original = original)
        assertEquals(AutoBudgetHint.NEW, state(true, none, reset).autoHint)
        assertNull(state(true, none, none).autoHint)
        assertEquals(AutoBudgetHint.ENABLE, state(false, none, reset).autoHint)
        assertEquals(AutoBudgetHint.DISABLE, state(false, reset, none).autoHint)
        assertEquals(AutoBudgetHint.CHANGE, state(false, reset, reset.copy(autoAmount = "200")).autoHint)
        assertNull(state(false, reset, reset.copy(autoAmount = "100,00")).autoHint, "the same amount typed differently")
        assertNull(state(false, reset, reset.copy(name = "B")).autoHint)
    }
}
