package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class AccountEditorLogicTest {

    private val today = LocalDate.of(2026, 12, 10)

    private fun asset(vararg changes: (AccountForm) -> AccountForm): AccountForm =
        changes.fold(newAccountForm(AccountType.ASSET, today).copy(name = "Běžný účet")) { form, change -> change(form) }

    private fun assertAmount(expected: String, actual: BigDecimal?) {
        assertTrue(actual != null && BigDecimal(expected).compareTo(actual) == 0, "expected $expected but was $actual")
    }

    private fun liability(): AccountForm =
        newAccountForm(AccountType.LIABILITY, today).copy(name = "Hypotéka", openingBalance = "2 500 000")

    // ---- Types ----

    @Test
    fun parseAccountTypeAcceptsRouteNames() {
        assertEquals(AccountType.ASSET, parseAccountType(null))
        assertEquals(AccountType.ASSET, parseAccountType("nonsense"))
        assertEquals(AccountType.EXPENSE, parseAccountType("expense"))
        assertEquals(AccountType.REVENUE, parseAccountType("REVENUE"))
        assertEquals(AccountType.LIABILITY, parseAccountType("LIABILITY"))
        assertEquals(AccountType.LIABILITY, parseAccountType("LIABILITIES"))
    }

    @Test
    fun newAccountTypeForEveryTab() {
        assertEquals("ASSET", newAccountTypeFor(AccountListType.ASSET).name)
        assertEquals("EXPENSE", newAccountTypeFor(AccountListType.EXPENSE).name)
        assertEquals("REVENUE", newAccountTypeFor(AccountListType.REVENUE).name)
        assertEquals("LIABILITY", newAccountTypeFor(AccountListType.LIABILITIES).name)
    }

    // ---- IBAN / BIC ----

    @Test
    fun ibanChecksum() {
        assertTrue(isValidIban("CZ6508000000192000145399"))
        assertTrue(isValidIban("GB82WEST12345698765432"))
        assertTrue(isValidIban("DE89370400440532013000"))
        assertTrue(isValidIban(normalizeIban("cz65 0800 0000 1920 0014 5399")))
        assertFalse(isValidIban("CZ6508000000192000145398"), "wrong check digit")
        assertFalse(isValidIban("CZ65"), "too short")
        assertFalse(isValidIban("6508000000192000145399CZ"), "no country")
    }

    @Test
    fun bicShape() {
        assertTrue(isValidBic("GIBACZPX"))
        assertTrue(isValidBic("KOMBCZPPXXX"))
        assertFalse(isValidBic("GIBACZ"))
        assertFalse(isValidBic("GIBACZPXX"))
    }

    // ---- Validation ----

    @Test
    fun emptyNameIsRequiredButNotEager() {
        val errors = asset({ it.copy(name = "  ") }).validate(2)
        assertEquals(AccountLocalError(R.string.accounts_error_name_required, eager = false), errors[AccountFormField.NAME])
    }

    @Test
    fun validNewAssetHasNoErrors() {
        val form = asset({ it.copy(openingBalance = "-1 250,50", virtualBalance = "5000", iban = "CZ65 0800 0000 1920 0014 5399", bic = "gibaczpx") })
        assertTrue(form.validate(2).isEmpty())
    }

    @Test
    fun aStoredNegativeVirtualBalanceIsShownAndKept() {
        val stored = AccountDraft(name = "Karta", type = AccountType.ASSET, role = AccountRole.DEFAULT, virtualBalance = BigDecimal("-5000.00"))
        val form = stored.toForm(today)
        assertEquals("-5000", form.virtualBalance.filterNot { it.isWhitespace() }.replace('\u2212', '-').substringBefore(','))
        assertTrue(form.copy(name = "Karta 2").validate(2).isEmpty())
        assertAmount("-5000", form.copy(name = "Karta 2").toDraft(stored, 2).virtualBalance)

        // Another negative amount is refused, a positive one or none replaces it.
        val other = form.copy(virtualBalance = "-4000")
        assertEquals(R.string.accounts_error_virtual_positive, other.validate(2)[AccountFormField.VIRTUAL_BALANCE]?.res)
        assertNull(other.toDraft(stored, 2).virtualBalance)
        assertAmount("4000", form.copy(virtualBalance = "4000").toDraft(stored, 2).virtualBalance)
        assertNull(form.copy(virtualBalance = "").toDraft(stored, 2).virtualBalance)
    }

    @Test
    fun virtualBalanceMustBePositive() {
        val zero = asset({ it.copy(virtualBalance = "0") }).validate(2)[AccountFormField.VIRTUAL_BALANCE]
        assertEquals(AccountLocalError(R.string.accounts_error_virtual_positive, eager = true), zero)
        val negative = asset({ it.copy(virtualBalance = "-5") }).validate(2)[AccountFormField.VIRTUAL_BALANCE]
        assertEquals(R.string.accounts_error_virtual_positive, negative?.res)
        val malformed = asset({ it.copy(virtualBalance = "12abc") }).validate(2)[AccountFormField.VIRTUAL_BALANCE]
        assertEquals(R.string.accounts_error_amount_invalid, malformed?.res)
    }

    @Test
    fun liabilityAmountMustNotBeNegativeAndInterestInRange() {
        val form = liability().copy(openingBalance = "-100", interest = "150")
        val errors = form.validate(2)
        assertEquals(R.string.accounts_error_amount_positive, errors[AccountFormField.OPENING_BALANCE]?.res)
        assertEquals(R.string.accounts_error_interest_range, errors[AccountFormField.INTEREST]?.res)
        assertTrue(liability().copy(interest = "4,125").validate(2).isEmpty())
    }

    @Test
    fun liabilityNeedsTypeAndDirection() {
        val errors = liability().copy(liabilityType = null, liabilityDirection = null).validate(2)
        assertEquals(R.string.accounts_error_liability_type_required, errors[AccountFormField.LIABILITY_TYPE]?.res)
        assertEquals(R.string.accounts_error_direction_required, errors[AccountFormField.LIABILITY_DIRECTION]?.res)
    }

    @Test
    fun hiddenFieldsAreNotValidated() {
        // A liability never shows the virtual balance; an expense account no opening balance.
        assertTrue(liability().copy(virtualBalance = "abc").validate(2).isEmpty())
        val expense = newAccountForm(AccountType.EXPENSE, today).copy(name = "Albert", openingBalance = "xyz")
        assertTrue(expense.validate(2).isEmpty())
    }

    @Test
    fun ibanCharactersAreEagerChecksumIsNot() {
        val chars = asset({ it.copy(iban = "CŽ65 0800") }).validate(2)[AccountFormField.IBAN]
        assertEquals(AccountLocalError(R.string.accounts_error_iban_chars, eager = true), chars)
        val checksum = asset({ it.copy(iban = "CZ65 0800 0000 1920 0014 5398") }).validate(2)[AccountFormField.IBAN]
        assertEquals(AccountLocalError(R.string.accounts_error_iban_invalid, eager = false), checksum)
    }

    @Test
    fun creditCardNeedsPaymentDate() {
        val form = asset({ it.copy(role = AccountRole.CREDIT_CARD, monthlyPaymentDate = null) })
        assertEquals(R.string.accounts_error_payment_date_required, form.validate(2)[AccountFormField.MONTHLY_PAYMENT_DATE]?.res)
    }

    @Test
    fun visibleErrorsRespectTouchedAndServer() {
        val form = asset({ it.copy(name = "", virtualBalance = "0") })
        val local = form.validate(2)
        val untouched = visibleAccountErrors(form, local, emptySet(), emptyMap())
        assertNull(untouched[AccountFormField.NAME])
        assertTrue(untouched[AccountFormField.VIRTUAL_BALANCE] is AccountFieldError.Local)
        val touched = visibleAccountErrors(form, local, setOf(AccountFormField.NAME), mapOf(AccountFormField.IBAN to "Duplicitní IBAN"))
        assertTrue(touched[AccountFormField.NAME] is AccountFieldError.Local)
        assertEquals(AccountFieldError.Server("Duplicitní IBAN"), touched[AccountFormField.IBAN])
    }

    // ---- Draft ----

    @Test
    fun newAssetDraft() {
        val form = asset({
            it.copy(
                name = "  Běžný účet ",
                role = AccountRole.SAVING,
                openingBalance = "-1 250,5",
                openingBalanceDate = LocalDate.of(2026, 1, 1),
                iban = "cz65 0800 0000 1920 0014 5399",
                bic = " gibaczpx ",
                notes = "  ",
                groupTitle = " ",
                interest = "5",
            )
        })
        val draft = form.toDraft(original = null, fractionDigits = 2)
        assertEquals("Běžný účet", draft.name)
        assertEquals(AccountType.ASSET, draft.type)
        assertEquals(AccountRole.SAVING, draft.role)
        assertNull(draft.currencyCode)
        assertAmount("-1250.5", draft.openingBalance)
        assertEquals(LocalDate.of(2026, 1, 1), draft.openingBalanceDate)
        assertNull(draft.virtualBalance)
        assertEquals("CZ6508000000192000145399", draft.iban)
        assertEquals("GIBACZPX", draft.bic)
        assertNull(draft.notes)
        assertNull(draft.groupTitle)
        assertNull(draft.monthlyPaymentDate)
        assertNull(draft.liabilityType)
        assertNull(draft.interest, "interest only for liabilities")
    }

    @Test
    fun zeroOpeningBalanceMeansNone() {
        val draft = asset({ it.copy(openingBalance = "0") }).toDraft(null, 2)
        assertNull(draft.openingBalance)
        assertNull(draft.openingBalanceDate)
    }

    @Test
    fun liabilityDraftIsPositiveWithDefaultInterest() {
        val draft = liability().copy(liabilityType = LiabilityType.MORTGAGE, virtualBalance = "100", role = AccountRole.CREDIT_CARD)
            .toDraft(null, 2)
        assertAmount("2500000", draft.openingBalance)
        assertEquals(LiabilityType.MORTGAGE, draft.liabilityType)
        assertEquals(LiabilityDirection.DEBIT, draft.liabilityDirection)
        assertAmount("0", draft.interest)
        assertEquals(InterestPeriod.MONTHLY, draft.interestPeriod)
        assertNull(draft.role)
        assertNull(draft.virtualBalance)
        assertNull(draft.monthlyPaymentDate)
    }

    @Test
    fun expenseDraftDropsAssetFields() {
        val form = newAccountForm(AccountType.EXPENSE, today).copy(
            name = "Albert",
            openingBalance = "100",
            virtualBalance = "100",
            currencyCode = "EUR",
            accountNumber = " 123/0800 ",
        )
        val draft = form.toDraft(null, 2)
        assertNull(draft.openingBalance)
        assertNull(draft.virtualBalance)
        assertNull(draft.currencyCode)
        assertNull(draft.role)
        assertEquals("123/0800", draft.accountNumber)
    }

    @Test
    fun editSendsOnlyChangedCurrencyAndGroup() {
        val original = AccountDraft(
            name = "Běžný účet",
            type = AccountType.ASSET,
            role = AccountRole.DEFAULT,
            currencyCode = "CZK",
            openingBalance = BigDecimal("1000"),
            openingBalanceDate = LocalDate.of(2025, 1, 1),
            groupTitle = "Banka",
        )
        val form = original.toForm(today)
        val unchanged = form.toDraft(original, 2)
        assertNull(unchanged.currencyCode)
        assertNull(unchanged.groupTitle)
        assertAmount("1000", unchanged.openingBalance)

        val changed = form.copy(currencyCode = "EUR", groupTitle = "").toDraft(original, 2)
        assertEquals("EUR", changed.currencyCode)
        assertEquals("", changed.groupTitle, "an emptied group removes the account from it")

        val renamedGroup = form.copy(groupTitle = " Spoření ").toDraft(original, 2)
        assertEquals("Spoření", renamedGroup.groupTitle)
    }

    @Test
    fun formFromDraft() {
        val draft = AccountDraft(
            name = "Půjčka",
            type = AccountType.LIABILITY,
            currencyCode = "CZK",
            iban = "CZ6508000000192000145399",
            openingBalance = BigDecimal("-15000.00"),
            openingBalanceDate = LocalDate.of(2024, 3, 1),
            virtualBalance = BigDecimal.ZERO,
            liabilityType = LiabilityType.LOAN,
            liabilityDirection = LiabilityDirection.DEBIT,
            interest = BigDecimal("4.50"),
            interestPeriod = null,
        )
        val form = draft.toForm(today)
        assertEquals("15000", form.openingBalance)
        assertEquals(LocalDate.of(2024, 3, 1), form.openingBalanceDate)
        assertEquals("", form.virtualBalance)
        assertEquals("CZ65 0800 0000 1920 0014 5399", form.iban)
        assertEquals("4,5", form.interest)
        assertNull(form.interestPeriod, "an unsupported stored period stays unselected")
        assertEquals("", form.groupTitle)
        assertEquals(today, draft.copy(openingBalanceDate = null).toForm(today).openingBalanceDate)
    }

    @Test
    fun amountTexts() {
        assertEquals("450", amountText(BigDecimal("450.00")))
        assertEquals("1250,50", amountText(BigDecimal("1250.5")))
        assertEquals("-12,34", amountText(BigDecimal("-12.34")))
        assertEquals("0,12345678", amountText(BigDecimal("0.12345678")))
        assertEquals("4,5", percentText(BigDecimal("4.50")))
        assertEquals("10", percentText(BigDecimal("10.000")))
    }

    // ---- Dirty ----

    @Test
    fun typeAloneDoesNotMakeANewAccountDirty() {
        val baseline = newAccountForm(AccountType.ASSET, today)
        assertFalse(baseline.copy(type = AccountType.LIABILITY).differsFrom(baseline, AccountEditorMode.NEW))
        assertTrue(baseline.copy(name = "X").differsFrom(baseline, AccountEditorMode.NEW))
        assertTrue(baseline.copy(active = false).differsFrom(baseline, AccountEditorMode.EDIT))
    }

    // ---- Server errors ----

    @Test
    fun serverErrorsMapToVisibleFields() {
        val form = newAccountForm(AccountType.EXPENSE, today).copy(name = "Albert")
        val mapped = mapAccountServerErrors(
            mapOf(
                "name" to listOf("Tento název už existuje."),
                "iban" to listOf("", "Neplatný IBAN."),
                "virtual_balance" to listOf("Musí být kladné."),
                "type" to listOf("Neplatný typ."),
                "notes" to emptyList(),
            ),
            form,
        )
        assertEquals("Tento název už existuje.", mapped.fields[AccountFormField.NAME])
        assertEquals("Neplatný IBAN.", mapped.fields[AccountFormField.IBAN])
        assertTrue("virtual_balance" in mapped.unmapped, "hidden field stays visible as a message")
        assertTrue("type" in mapped.unmapped)
        assertFalse("notes" in mapped.unmapped)
        assertNull(mapped.fields[AccountFormField.NOTES])
    }

    @Test
    fun currencyKeysShareOneField() {
        val mapped = mapAccountServerErrors(
            mapOf("currency_id" to listOf("A"), "currency_code" to listOf("B")),
            asset(),
        )
        assertEquals("A", mapped.fields[AccountFormField.CURRENCY])
        assertTrue(mapped.unmapped.isEmpty())
    }
}
