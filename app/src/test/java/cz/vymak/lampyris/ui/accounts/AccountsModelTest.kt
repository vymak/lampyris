package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

class AccountsModelTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)

    private fun account(id: String, group: String?) = Account(
        id = id,
        name = "Účet $id",
        type = AccountType.ASSET,
        role = "defaultAsset",
        currency = czk,
        balance = BigDecimal.TEN,
        balanceInPrimary = null,
        active = true,
        includeInNetWorth = true,
        accountNumber = null,
        iban = null,
        liabilityType = null,
        liabilityDirection = null,
        notes = null,
        lastActivity = null,
        order = id.toInt(),
        groupTitle = group,
    )

    @Test
    fun groupsDifferingOnlyInCaseKeepTheirOwnSectionsAndAccounts() {
        val accounts = listOf(account("1", "Auto"), account("2", "auto"), account("3", "Byt"), account("4", null))

        val model = buildAccountsTabModel(AccountListType.ASSET, accounts, query = "", primaryCurrency = czk)

        assertEquals(listOf("Auto", "auto", "Byt", null), model.sections.map { it.title })
        assertEquals(listOf("1", "2", "3", "4"), model.sections.flatMap { section -> section.accounts.map { it.id } })
    }

    /** The same cases as in Lampyris web (src/screens/accounts/accountsModel.test.ts). */
    @Test
    fun theTotalIsWhatIsReallyThereAndSaysThatCreditLimitsAreLeftOut() {
        fun own(id: String, balance: String, virtual: String = "0") =
            account(id, null).copy(balance = BigDecimal(balance), virtualBalance = BigDecimal(virtual))
        fun model(vararg accounts: Account) = buildAccountsTabModel(AccountListType.ASSET, accounts.toList(), query = "", primaryCurrency = czk)
        fun AccountsTabModel.total() = totals.single().amount.toPlainString()

        val checking = own("1", "6200")
        assertEquals("6200" to false, model(checking).let { it.total() to it.totalsWithoutVirtual })
        // 7 000 spent of a card with a limit of 20 000.
        val card = own("2", "13000", virtual = "20000")
        val both = model(checking, card)
        assertEquals("-800" to true, both.total() to both.totalsWithoutVirtual)
        // The row keeps the balance of the server.
        assertEquals("13000", both.sections.single().accounts.last().balance.toPlainString())
        val left = model(checking, card.copy(includeInNetWorth = false))
        assertEquals("6200" to false, left.total() to left.totalsWithoutVirtual)
    }

    @Test
    fun theTotalFallsByTheDebtOfANewCardAsTheNetWorthDoes() = runTest {
        val today = LocalDate.of(2026, 12, 24)
        val zone = ZoneId.of("Europe/Prague")
        val demo = DemoFireflyRepository(clock = Clock.fixed(today.atTime(10, 0).atZone(zone).toInstant(), zone), latencyMs = 0)
        suspend fun figures(): List<BigDecimal> {
            val primary = demo.primaryCurrency()
            val totals = buildAccountsTabModel(AccountListType.ASSET, demo.accounts(AccountListType.ASSET), "", primary).totals
            return listOf(totals, demo.summary(today, today).netWorth).map { list -> list.first { it.currency.code == primary.code }.amount }
        }
        val before = figures()
        DemoManagementRepository(demo).createAccount(
            AccountDraft(
                "Karta", AccountType.ASSET, AccountRole.DEFAULT, currencyCode = "CZK", virtualBalance = BigDecimal(20000),
                openingBalance = BigDecimal(-7000), openingBalanceDate = LocalDate.of(2026, 12, 1),
            ),
        )
        assertEquals(listOf("-7000", "-7000"), figures().zip(before) { now, then -> (now - then).stripTrailingZeros().toPlainString() })
    }
}
