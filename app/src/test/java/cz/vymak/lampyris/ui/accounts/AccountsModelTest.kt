package cz.vymak.lampyris.ui.accounts

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal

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
}
