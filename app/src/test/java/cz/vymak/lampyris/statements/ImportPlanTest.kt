package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

internal val CZK = Currency(id = "1", code = "CZK", symbol = "Kč")

internal fun assetAccount(id: String, name: String, number: String? = null, iban: String? = null) = Account(
    id = id, name = name, type = AccountType.ASSET, role = "defaultAsset", currency = CZK, balance = BigDecimal.ZERO,
    balanceInPrimary = null, active = true, includeInNetWorth = true, accountNumber = number, iban = iban,
    liabilityType = null, liabilityDirection = null, notes = null, lastActivity = null, order = null, groupTitle = null,
)

internal val CHECKING = assetAccount("1", "Běžný účet", number = "123456789/0100")
internal val SAVINGS = assetAccount("2", "Spořicí účet", iban = "CZ9203000000000283746519")

internal val EUR = Currency(id = "2", code = "EUR", symbol = "€")

internal fun liability(id: String, name: String, number: String? = null, iban: String? = null, type: String = "loan") =
    assetAccount(id, name, number, iban).copy(type = AccountType.LIABILITY, role = null, liabilityType = type)

internal fun day(text: String): LocalDate = LocalDate.parse(text)

/** A stored transaction of [CHECKING]. */
internal fun stored(
    id: String,
    type: TransactionType,
    date: String,
    amount: String,
    party: String = "Shop",
    description: String = "x",
    externalId: String? = null,
    notes: String? = null,
    category: String? = null,
    budgetId: String? = null,
    partyId: String? = null,
): TransactionGroup {
    val out = type != TransactionType.DEPOSIT
    val transfer = type == TransactionType.TRANSFER
    val split = TransactionSplit(
        journalId = "j$id", type = type, date = day(date).atStartOfDay().atOffset(ZoneOffset.ofHours(1)),
        amount = BigDecimal(amount), currency = CZK, foreignAmount = null, foreignCurrency = null, description = description,
        sourceId = if (out) CHECKING.id else partyId ?: "50", sourceName = if (out) CHECKING.name else party, sourceType = null,
        destinationId = if (transfer) SAVINGS.id else if (out) partyId ?: "60" else CHECKING.id,
        destinationName = if (transfer) SAVINGS.name else if (out) party else CHECKING.name, destinationType = null,
        categoryId = null, categoryName = category, budgetId = budgetId, budgetName = null, subscriptionId = null,
        subscriptionName = null, tags = emptyList(), notes = notes, reconciled = false, hasAttachments = false, order = 0,
        externalId = externalId,
    )
    return TransactionGroup(id = id, title = null, splits = listOf(split))
}

internal fun TransactionGroup.with(change: (TransactionSplit) -> TransactionSplit) = copy(splits = splits.map(change))

internal fun statementRow(
    index: Int,
    date: String,
    amount: String,
    valueDate: String? = date,
    description: String = "row $index",
    externalId: String? = null,
    party: String? = null,
    partyAccount: String? = null,
    cardTime: String? = null,
    weakId: Boolean = false,
) = StatementRow(
    index = index, date = day(date), valueDate = valueDate?.let(::day), amount = BigDecimal(amount), currency = "CZK",
    counterpartyAccount = partyAccount, counterpartyName = party, description = description, externalId = externalId,
    cardStamp = cardTime?.let { "15.12.2026 $it" }, isWeakId = weakId,
)

class ImportPlanTest {

    private val household = Suggestion("7", "Domácnost")
    private val fun_ = Suggestion("8", "Zábava")

    private fun plan(
        vararg rows: StatementRow,
        existing: List<TransactionGroup> = emptyList(),
        history: List<TransactionGroup> = emptyList(),
        rules: List<Rule> = emptyList(),
        liabilities: List<Account> = emptyList(),
        ownAccounts: List<Account> = listOf(CHECKING, SAVINGS),
    ) = ImportPlan.plan(
        rows.toList(),
        ImportContext(CHECKING, ownAccounts, liabilities, existing, history, rules, listOf(household, fun_)),
    )

    private fun ImportRow.split() = draft(CHECKING).splits.single()

    private val W = TransactionType.WITHDRAWAL

    @Test
    fun `duplicates match by external id first, then by signed amount and the closest date`() {
        val existing = listOf(
            stored("near", W, "2026-12-04", "459.9"),
            stored("byId", W, "2026-11-20", "99", externalId = "B-1"),
            stored("nearer", W, "2026-12-03", "459.9"),
            stored("deposit", TransactionType.DEPOSIT, "2026-12-05", "459.9"),
        )
        val rows = plan(
            statementRow(0, "2026-12-02", "-99", externalId = "B-1"),
            statementRow(1, "2026-12-02", "-459.90"),
            statementRow(2, "2026-12-02", "-459.90"),
            statementRow(3, "2026-12-02", "-459.90"),
            existing = existing,
        )
        assertEquals(listOf("byId", "nearer", "near", null), rows.map { it.duplicate?.group?.id })
        assertEquals(DuplicateReason.EXTERNAL_ID, rows[0].duplicate?.reason)
        assertEquals(listOf(false, false, false, true), rows.map { it.selected })
        // The same payment id cannot be imported again; an equal amount may be another payment.
        assertEquals(listOf(false, true), rows.take(2).map { it.canImport })
    }

    /** Item 1 of every daily statement: the second lunch must not pass for the first one. */
    @Test
    fun `a document number that starts again counts only on the same day`() {
        val lunch = stored("lunch", W, "2026-12-01", "65", externalId = "283746519:1")
        fun on(day: String) = plan(statementRow(0, day, "-65", externalId = "283746519:1", weakId = true), existing = listOf(lunch)).single()
        assertEquals(DuplicateReason.EXTERNAL_ID, on("2026-12-01").duplicate?.reason)
        assertEquals(DuplicateReason.AMOUNT_DATE, on("2026-12-02").duplicate?.reason)
        assertTrue(on("2026-12-02").canImport)
        assertNull(on("2026-12-11").duplicate)
        assertEquals("lunch", on("2026-12-11").nearMatch?.id)
        assertTrue(on("2026-12-11").canImport)
    }

    @Test
    fun `the same bank id with another amount is only flagged`() {
        val row = plan(
            statementRow(0, "2026-12-02", "-45", externalId = "1"),
            existing = listOf(stored("old", W, "2026-12-01", "900", externalId = "1")),
        ).single()
        assertEquals(null to "old", row.duplicate to row.nearMatch?.id)
        assertTrue(row.canImport)
        assertFalse(row.isPlain)
    }

    @Test
    fun `a row in another currency needs the amount in the account's one`() {
        val row = plan(statementRow(0, "2026-12-02", "-10").copy(currency = "EUR")).single()
        assertEquals("CZK", row.missingCurrency)
        assertFalse(row.canImport)
        val split = row.copy(enteredAmount = BigDecimal("247")).draft(CHECKING).splits.single()
        assertEquals(listOf("247", "10", "EUR"), listOf(split.amount.toPlainString(), split.foreignAmount?.toPlainString(), split.foreignCurrencyCode))
    }

    @Test
    fun `a transfer between currencies sends the source amount and the destination's as foreign`() {
        val euro = SAVINGS.copy(currency = EUR)
        fun planned(amount: String) =
            plan(statementRow(0, "2026-12-05", amount, partyAccount = "283746519/0300"), ownAccounts = listOf(CHECKING, euro)).single()
        assertEquals("EUR", planned("-2500").missingCurrency)
        assertFalse(planned("-2500").canImport)
        val out = planned("-2500").copy(enteredAmount = BigDecimal("100")).draft(CHECKING).splits.single()
        assertEquals(listOf("2500", "100", "EUR"), listOf(out.amount.toPlainString(), out.foreignAmount?.toPlainString(), out.foreignCurrencyCode))
        val into = planned("2500").copy(enteredAmount = BigDecimal("100")).draft(CHECKING).splits.single()
        assertEquals(listOf("100", "2500", "CZK"), listOf(into.amount.toPlainString(), into.foreignAmount?.toPlainString(), into.foreignCurrencyCode))
    }

    @Test
    fun `the day of the purchase decides which row a stored payment belongs to`() {
        val typed = stored("typed", W, "2026-12-12", "45")
        val rows = plan(
            statementRow(0, "2026-12-12", "-45", valueDate = "2026-12-10", externalId = "A"),
            statementRow(1, "2026-12-14", "-45", valueDate = "2026-12-12", externalId = "B"),
            existing = listOf(typed),
        )
        assertEquals(listOf(null, "typed"), rows.map { it.duplicate?.group?.id })
    }

    @Test
    fun `another bank id, another amount or a later booking is only flagged`() {
        val otherId = plan(
            statementRow(0, "2026-12-02", "-45", externalId = "310001"),
            existing = listOf(stored("csv", W, "2026-12-02", "45", externalId = "CSOB-9001")),
        ).single()
        assertEquals(null to "csv", otherId.duplicate to otherId.nearMatch?.id)
        assertFalse(otherId.selected)

        val phone = plan(
            statementRow(0, "2026-12-04", "-850", party = "TÁTA - TELEFON"),
            existing = listOf(stored("phone", W, "2026-12-03", "700", party = "Táta - telefon")),
        ).single()
        assertEquals("phone", phone.nearMatch?.id)

        val hosting = listOf(stored("host", W, "2026-12-07", "189.25", party = "Hosting"))
        fun late(date: String, text: String) =
            plan(statementRow(0, date, "-189.25", description = text), existing = hosting).single()
        assertEquals("host", late("2026-12-14", "HOSTING HOSTING.TEST").nearMatch?.id)
        assertNull(late("2026-12-14", "HOSTING HOSTING.TEST").duplicate)
        assertNull(late("2026-12-15", "HOSTING HOSTING.TEST").nearMatch)
        assertNull(late("2026-12-14", "Pekárna").nearMatch)
    }

    @Test
    fun `the same amount abroad booked at another rate is similar, whatever the shop is called`() {
        fun abroad(group: TransactionGroup, amount: String = "10") = group.with { it.copy(foreignAmount = BigDecimal(amount), foreignCurrency = EUR) }
        fun StatementRow.abroad(currency: String = "EUR") = copy(foreignAmount = BigDecimal("10.00"), foreignCurrency = currency)
        val card = stored("card", W, "2026-12-14", "250", party = "AMZN MKTP DE", notes = "Autorizace 14.12.2026 12:00:00")
        fun booked(date: String = "2026-12-16", amount: String = "-252", currency: String = "EUR") =
            statementRow(0, date, amount, description = "Amazon.de", externalId = "B-1").abroad(currency)
        fun near(row: StatementRow, group: TransactionGroup) = plan(row, existing = listOf(group)).single().let { listOf(it.duplicate, it.nearMatch?.id, it.selected) }
        assertEquals(listOf(null, "card", false), near(booked(), abroad(card)))
        // The e-mail after its statement, too.
        val statement = abroad(stored("booked", W, "2026-12-16", "252", party = "Amazon.de", externalId = "B-1"))
        val mail = statementRow(0, "2026-12-14", "-250", valueDate = null, description = "AMZN MKTP DE").abroad().copy(cardStamp = "14.12.2026 12:00:00")
        assertEquals(listOf(null, "booked", false), near(mail, statement))
        // Not another amount or currency, money back, or a payment of another week.
        val new = listOf(null, null, true)
        assertEquals(new, near(booked(), abroad(card, "11")))
        assertEquals(new, near(booked(currency = "USD"), abroad(card)))
        assertEquals(new, near(booked(amount = "252"), abroad(card)))
        assertEquals(new, near(booked("2026-12-18"), abroad(card)))
    }

    @Test
    fun `equal card payments from e-mails stay apart by their authorisation time`() {
        val morning = stored("morning", W, "2026-12-15", "45", notes = "Platba kartou *1234 | Autorizace 15.12.2026 08:00:00")
        val rows = plan(
            statementRow(0, "2026-12-15", "-45", valueDate = null, cardTime = "15:00:00"),
            statementRow(1, "2026-12-15", "-45", valueDate = null, cardTime = "08:00:00"),
            existing = listOf(morning),
        )
        assertEquals(listOf(null, "morning"), rows.map { it.duplicate?.group?.id })
        assertNull(rows[0].nearMatch)
        assertTrue(rows[0].selected)
        // A later statement matches the payment stored from the e-mail.
        val booked = plan(
            statementRow(0, "2026-12-17", "-45", valueDate = "2026-12-15", externalId = "B-9"),
            existing = listOf(morning),
        ).single()
        assertEquals("morning", booked.duplicate?.group?.id)
        val prague = ZoneId.of("Europe/Prague")
        rows[0].draft(CHECKING, prague).splits.single().let {
            assertEquals("2026-12-15T15:00+01:00", it.date.toString())
            assertFalse(it.dateOnly)
        }
        // A statement row has only its booking day, which must not depend on the server's time zone.
        val statement = plan(statementRow(0, "2026-12-17", "-45")).single()
        assertTrue(statement.draft(CHECKING, prague).splits.single().dateOnly)
    }

    @Test
    fun `a card payment is not one booked on an earlier day`() {
        val booked = stored("booked", W, "2026-12-14", "45", externalId = "B-1")
        val card = statementRow(0, "2026-12-15", "-45", valueDate = null, cardTime = "15:00:00")
        assertEquals(null to null, plan(card, existing = listOf(booked)).single().let { it.duplicate to it.nearMatch })
        // Typed by hand it may say any day.
        assertEquals("typed", plan(card, existing = listOf(stored("typed", W, "2026-12-14", "45"))).single().duplicate?.group?.id)
    }

    @Test
    fun `own accounts make transfers in both directions`() {
        val rows = plan(
            statementRow(0, "2026-12-05", "-5000", partyAccount = "283746519/0300"),
            statementRow(1, "2026-12-06", "200", partyAccount = "CZ9203000000000283746519"),
        )
        assertEquals(listOf(TransactionType.TRANSFER, TransactionType.TRANSFER), rows.map { it.type })
        val (out, into) = rows.map { it.draft(CHECKING).splits.single() }
        assertEquals(CHECKING.id to SAVINGS.id, out.sourceId to out.destinationId)
        assertEquals(SAVINGS.id to CHECKING.id, into.sourceId to into.destinationId)
        assertNull(out.categoryName)
        val known = plan(
            statementRow(0, "2026-12-05", "-5000", partyAccount = "283746519/0300"),
            existing = listOf(stored("t", TransactionType.TRANSFER, "2026-12-05", "5000")),
        ).single()
        assertEquals("t", known.duplicate?.group?.id)
    }

    @Test
    fun `a transfer to an account that is closed now stays a transfer`() {
        val row = statementRow(0, "2026-12-05", "-5000", partyAccount = "283746519/0300")
        val closed = SAVINGS.copy(active = false)
        val planned = plan(row, ownAccounts = listOf(CHECKING, closed)).single()
        assertEquals(listOf(TransactionType.TRANSFER, SAVINGS.id), listOf(planned.type, planned.split().destinationId))
        // The account that replaced it goes first, also when neither has the code of the bank.
        for (number in listOf("283746519/0300", "283746519")) {
            val old = assetAccount("4", "Starý", number = number).copy(active = false)
            val new = assetAccount("5", "Nový", number = number)
            assertEquals("5", plan(row, ownAccounts = listOf(CHECKING, old, new)).single().transferAccount?.id)
        }
    }

    // ---- Loans, debts and mortgages ----

    private val loan = liability("9", "Půjčka na auto", number = "1234567890/0800")

    private fun instalment(
        index: Int = 0,
        amount: String = "-4990",
        account: String = "1234567890/0800",
        party: String = "SPLATKA UVERU CS",
        description: String = "SPLATKA UVERU CS",
        externalId: String? = null,
    ) = statementRow(index, "2026-12-05", amount, partyAccount = account, party = party, description = description, externalId = externalId)

    @Test
    fun `a liability is the other side of its instalment and of borrowed money, by number or IBAN`() {
        val friend = liability("8", "Dluh kamaráda", iban = "CZ65 0800 0000 1920 0014 5399", type = "debt")
        val (paid, back) = plan(
            instalment(),
            statementRow(1, "2026-12-06", "500", partyAccount = "19-2000145399/0800", party = "Petr"),
            liabilities = listOf(loan, friend),
        )
        assertEquals(listOf(TransactionType.WITHDRAWAL, "9", "Půjčka na auto"), listOf(paid.type, paid.liability?.id, paid.counterparty))
        assertTrue(paid.selected)
        assertEquals(TransactionType.DEPOSIT to "8", back.type to back.liability?.id)
        val out = paid.copy(categoryName = "Splátky", budget = household).split()
        assertEquals(listOf(CHECKING.id, "9", null), listOf(out.sourceId, out.destinationId, out.destinationName))
        assertEquals("Splátky" to "7", out.categoryName to out.budgetId)
        val into = back.split()
        assertEquals(listOf("8", null, CHECKING.id), listOf(into.sourceId, into.sourceName, into.destinationId))
        // An own asset account with the number stays a transfer.
        val own = plan(instalment(account = "283746519/0300"), liabilities = listOf(loan.copy(accountNumber = "283746519/0300"))).single()
        assertEquals(TransactionType.TRANSFER to null, own.type to own.liability)
    }

    @Test
    fun `two liabilities with one number are not guessed, unless the other one is closed`() {
        val second = liability("10", "Půjčka na kuchyň", number = "1234567890/0800")
        fun planned(vararg liabilities: Account) = plan(instalment(), liabilities = liabilities.toList()).single()
        assertEquals(null to "SPLATKA UVERU CS", planned(loan, second).let { it.liability to it.counterparty })
        assertEquals("10", planned(loan.copy(active = false), second).liability?.id)
        assertEquals("9", planned(loan.copy(active = false)).liability?.id)
    }

    @Test
    fun `liabilities with one number are told apart by the amounts paid before, otherwise the user decides`() {
        val second = liability("10", "Půjčka na kuchyň", number = "1234567890/0800")
        fun paid(id: String, amount: String) = stored(
            "p$id$amount", W, "2026-11-05", amount, party = if (id == "9") loan.name else second.name, partyId = id,
            description = "SPLATKA UVERU CS", category = "Splátky",
        )
        fun planned(vararg history: TransactionGroup) =
            plan(instalment(), instalment(1, "-2500"), liabilities = listOf(loan, second), history = history.toList())
                .map { listOf(it.liability?.id, it.counterparty, it.selected, it.isPlain) }
        val car = listOf("9", "Půjčka na auto", true, true)
        assertEquals(listOf(car, listOf("10", "Půjčka na kuchyň", true, true)), planned(paid("9", "4990"), paid("10", "2500")))
        // Only one was paid so far, both had the amount, or the amounts change: nothing is guessed and nothing is ticked.
        val unknown = listOf(null, "SPLATKA UVERU CS", false, false)
        assertEquals(listOf(car, unknown), planned(paid("9", "4990")))
        assertEquals(listOf(unknown, unknown), planned(paid("9", "4990"), paid("10", "4990")))
        assertEquals(listOf(unknown, unknown), planned(paid("9", "4988"), paid("9", "4989"), paid("10", "2501")))
        val first = plan(instalment(), liabilities = listOf(loan, second), history = listOf(paid("9", "1"))).single()
        assertEquals("Splátky" to true, first.categoryName to first.isUnsureLiability)
    }

    @Test
    fun `a payment to a payee named like a loan stays with the payee, which is sent by its id`() {
        val credit = liability("9", "Home Credit")
        val insurance = listOf(
            stored("i1", W, "2026-11-05", "99", party = "Home Credit"),
            stored("i2", TransactionType.DEPOSIT, "2026-11-06", "20", party = "Home Credit"),
        )
        val paid = statementRow(0, "2026-12-05", "-99", party = "Home Credit")
        val (out, back) = plan(paid, statementRow(1, "2026-12-06", "20", party = "Home Credit"), liabilities = listOf(credit), history = insurance)
        assertEquals(listOf(null, null), listOf(out.liability, back.liability))
        assertEquals(listOf(true, true), listOf(out.selected, back.selected))
        assertEquals(listOf(CHECKING.id, "60", null), out.split().let { listOf(it.sourceId, it.destinationId, it.destinationName) })
        assertEquals(listOf("50", null, CHECKING.id), back.split().let { listOf(it.sourceId, it.sourceName, it.destinationId) })
        // With the instalments of the loan among the earlier payments the amount tells which of the two it is.
        val instalments = listOf("10", "11").map { stored("l$it", W, "2026-$it-15", "4990", party = "Home Credit", partyId = "9") }
        val both = plan(
            paid, statementRow(1, "2026-12-15", "-4990", party = "Home Credit"),
            liabilities = listOf(credit), history = instalments + insurance,
        )
        assertEquals(listOf("60", "9"), both.map { it.split().destinationId })
    }

    @Test
    fun `a new amount is left to the user when a payee has the name of a loan`() {
        val credit = liability("9", "Home Credit")
        fun planned(loan: Account, vararg paid: Pair<String, String>) = plan(
            statementRow(0, "2026-12-05", "-5200", party = "Home Credit"),
            liabilities = listOf(loan),
            history = paid.mapIndexed { i, (id, amount) -> stored("h$i", W, "2026-11-05", amount, party = "Home Credit", partyId = id) },
        ).single().let { listOf(it.split().destinationId, it.selected, it.toDecide) }
        assertEquals(listOf("60", false, true), planned(credit, "60" to "99"))
        assertEquals(listOf("60", false, true), planned(credit, "60" to "99", "60" to "99", "9" to "4990"))
        assertEquals(listOf("9", false, true), planned(credit, "60" to "99", "9" to "4990", "9" to "4990"))
        // Only one of them was ever paid, or the loan is over.
        assertEquals(listOf("9", true, false), planned(credit, "9" to "4990"))
        assertEquals(listOf("60", true, false), planned(credit.copy(active = false), "60" to "99"))
    }

    @Test
    fun `a payment to the mere name of a loan goes to the loan, as on the server`() {
        fun planned(name: String, active: Boolean = true) =
            plan(statementRow(0, "2026-12-05", "-99", party = name), liabilities = listOf(liability("9", "Home Credit").copy(active = active))).single()
        assertEquals("9" to true, planned("Home Credit").let { it.split().destinationId to it.selected })
        // Some databases tell these two apart, and a closed one is hardly paid: the user has a look.
        for (row in listOf(planned("HOME CREDIT"), planned("Home Credit", active = false))) {
            assertEquals(listOf("9", false, true, true), listOf(row.liability?.id, row.selected, row.toDecide, row.canImport))
        }
        assertNull(planned("Home Credit pojištění").liability)
    }

    @Test
    fun `a loan without a number is known from its earlier payments, but not from a payee of the same name`() {
        fun before(partyId: String, description: String = "SPLATKA UVERU CS") =
            stored("b", W, "2026-11-05", "4990", party = "Půjčka na auto", partyId = partyId, description = description, category = "Auto", budgetId = "7")
        fun planned(history: TransactionGroup, liability: Account = loan.copy(accountNumber = null)) =
            plan(instalment(), liabilities = listOf(liability), history = listOf(history)).single()
        assertEquals(listOf("9", "Auto", "7"), planned(before("9")).let { listOf(it.liability?.id, it.categoryName, it.budget?.id) })
        assertEquals(null to "Půjčka na auto", planned(before("60")).let { it.liability to it.counterparty })
        // Entered by hand before: the bank's name is new, the category comes from the loan.
        assertEquals("9" to "Auto", planned(before("9", "Splátka auta"), loan).let { it.liability?.id to it.categoryName })
    }

    @Test
    fun `a mortgage is known by the very same text when the bank names the lender, which earlier payments do not have`() {
        val mortgage = liability("9", "Hypotéka", type = "mortgage")
        fun paid(id: String = "9", party: String = "Hypotéka") =
            stored("m$id", W, "2026-11-05", "4991", party = party, partyId = id, description = "Splátka hypotéky", category = "Bydlení", budgetId = "7")
        val fee = stored("fee", W, "2026-11-30", "50", party = "Komerční banka", partyId = "61", description = "Poplatek", category = "Poplatky")
        fun planned(vararg history: TransactionGroup, liability: Account = mortgage, text: String = "SPLATKA HYPOTEKY") = plan(
            instalment(account = "555/0100", party = "KOMERCNI BANKA", description = text), liabilities = listOf(liability), history = history.toList(),
        ).single().let { listOf(it.liability?.id, it.counterparty, it.categoryName, it.budget?.id, it.selected) }
        val found = listOf("9", "Hypotéka", "Bydlení", "7", true)
        assertEquals(found, planned(paid()))
        // The lender is known as a shop too.
        assertEquals(found, planned(fee, paid()))
        fun assertBank(row: List<Any?>) = assertEquals(listOf(null, "KOMERCNI BANKA"), row.take(2))
        // Somebody else was paid with the text as well, or nobody was named, or it is only a similar one.
        assertBank(planned(paid(), paid("60", "Jana")))
        assertBank(planned(paid(), paid("3", "Cash account")))
        assertBank(planned(paid(), text = "Splátka hypotéky sestře"))
        // It is closed, or it is a debt to a person, or an ordinary payee.
        assertBank(planned(paid(), liability = mortgage.copy(active = false)))
        assertBank(planned(paid(), liability = mortgage.copy(liabilityType = "debt")))
        assertBank(planned(paid("60")))
    }

    @Test
    fun `a payment to another account than that of the loan is no instalment, whatever its text says`() {
        val mortgage = liability("9", "Hypotéka", number = "555/0100", type = "mortgage")
        val paid = stored("p", W, "2026-11-05", "4990", party = "Hypotéka", partyId = "9", description = "Splátka", category = "Bydlení")
        fun planned(party: String?, account: String?, liability: Account = mortgage) = plan(
            statementRow(0, "2026-12-05", "-300", party = party, partyAccount = account, description = "Splátka"), liabilities = listOf(liability), history = listOf(paid),
        ).single().let { listOf(it.liability?.id, it.counterparty, it.categoryName) }
        assertEquals(listOf(null, "Jan Novák", "Bydlení"), planned("Jan Novák", "777/0800"))
        assertEquals(listOf(null, "Splátka", "Bydlení"), planned(null, "777/0800"))
        assertEquals(listOf(null, "Jan Novák", "Bydlení"), planned("Jan Novák", "777/0800", mortgage.copy(accountNumber = null, iban = "CZ65 0800 0000 1920 0014 5399")))
        // The server gives it to the mortgage by the very name, so the user has a look.
        assertEquals("9", planned("Hypotéka", "777/0800").first())
        val named = plan(statementRow(0, "2026-12-05", "-300", party = "Hypotéka", partyAccount = "777/0800"), liabilities = listOf(mortgage)).single()
        assertEquals(listOf("9", true, false), listOf(named.liability?.id, named.isUnsureLiability, named.selected))
        // Without an account in the row, or without a number of the loan, there is only the text.
        assertEquals("9", planned("KOMERCNI BANKA", null).first())
        assertEquals("9", planned("KOMERCNI BANKA", "777/0800", mortgage.copy(accountNumber = null)).first())
    }

    @Test
    fun `a closed liability not known by its number is left to the user`() {
        val closed = liability("9", "Hypotéka", number = "555/0100", type = "mortgage").copy(active = false)
        val paid = stored("p", W, "2026-11-05", "4990", party = "Hypotéka", partyId = "9", description = "Komerční banka")
        fun planned(account: String?) = plan(
            statementRow(0, "2026-12-05", "-49", party = "Komerční banka", partyAccount = account, description = "Poplatek"),
            liabilities = listOf(closed), history = listOf(paid),
        ).single().let { listOf(it.liability?.id, it.isUnsureLiability, it.selected) }
        assertEquals(listOf("9", true, false), planned(null))
        assertEquals(listOf("9", false, true), planned("555/0100"))
    }

    @Test
    fun `a debt known only by the text of a row without a name is left to the user`() {
        val debt = liability("8", "Dluh Petr", type = "debt")
        fun planned(party: String?, description: String, liability: Account = debt) = plan(
            statementRow(0, "2026-12-05", "-300", party = party, description = description), liabilities = listOf(liability),
            history = listOf(stored("p", W, "2026-11-05", "150", party = "Dluh Petr", partyId = "8", description = "Oběd")),
        ).single().let { listOf(it.liability?.id, it.isUnsureLiability, it.selected) }
        assertEquals(listOf("8", true, false), planned(null, "Oběd"))
        assertEquals(listOf("8", false, true), planned("Dluh Petr", "Oběd"))
        // The text of a loan is enough.
        assertEquals(listOf("8", false, true), planned(null, "Oběd", debt.copy(liabilityType = "loan")))
    }

    @Test
    fun `a stored instalment is found again`() {
        fun existing(date: String, amount: String = "4990", id: String = "9", party: String = "Půjčka na auto", externalId: String? = null) =
            stored("s", W, date, amount, party = party, partyId = id, description = "Splátka", externalId = externalId)
        fun planned(group: TransactionGroup, row: StatementRow = instalment()) = plan(row, liabilities = listOf(loan), existing = listOf(group)).single()
        assertEquals("s" to false, planned(existing("2026-12-04")).let { it.duplicate?.group?.id to it.selected })
        assertEquals(DuplicateReason.EXTERNAL_ID, planned(existing("2026-12-05", externalId = "B-1"), instalment(externalId = "B-1")).duplicate?.reason)
        // Entered five days ago or with another amount: the names have nothing in common, the loan has.
        for (group in listOf(existing("2026-11-30"), existing("2026-12-05", amount = "5000"))) {
            assertEquals(listOf(null, "s", false), planned(group).let { listOf(it.duplicate, it.nearMatch?.id, it.selected) })
        }
        // Imported before as an ordinary expense.
        assertEquals("s", planned(existing("2026-12-05", id = "60", party = "SPLATKA UVERU CS")).duplicate?.group?.id)
    }

    private fun ImportRow.amounts() = split().let { listOf(it.amount.toPlainString(), it.foreignAmount?.toPlainString(), it.foreignCurrencyCode) }

    @Test
    fun `an instalment in another currency needs the amount in it, for both directions as the server wants it`() {
        val euro = loan.copy(currency = EUR)
        fun planned(row: StatementRow) = plan(row, liabilities = listOf(euro)).single()
        val out = planned(instalment(amount = "-2500"))
        assertEquals("EUR" to false, out.missingCurrency to out.canImport)
        assertEquals(listOf("2500", "100", "EUR"), out.copy(enteredAmount = BigDecimal("100")).amounts())
        assertEquals(listOf("100", "2500", "CZK"), planned(instalment(amount = "2500")).copy(enteredAmount = BigDecimal("100")).amounts())
        val given = planned(instalment(amount = "-2500").copy(foreignAmount = BigDecimal("100"), foreignCurrency = "EUR"))
        assertEquals(null to listOf("2500", "100", "EUR"), given.missingCurrency to given.amounts())
        // Borrowed money is stored in the currency of the loan and still found.
        val borrowed = stored("b", TransactionType.DEPOSIT, "2026-12-05", "100", partyId = "9", party = loan.name)
            .with { it.copy(currency = EUR, foreignAmount = BigDecimal("2500"), foreignCurrency = CZK) }
        assertEquals("b", plan(instalment(amount = "2500"), liabilities = listOf(euro), existing = listOf(borrowed)).single().duplicate?.group?.id)
    }

    @Test
    fun `the row editor offers the open liabilities`() {
        val closed = liability("10", "Půjčka na kuchyň").copy(active = false)
        assertEquals(listOf("9"), ImportPlan.matchingLiabilities(listOf(loan, closed), " pujcka").map { it.id })
        assertEquals(emptyList<Account>(), ImportPlan.matchingLiabilities(listOf(loan), "hypotéka"))
    }

    @Test
    fun `a payment between three currencies cannot be imported`() {
        val dollars = loan.copy(currency = Currency(id = "3", code = "USD", symbol = "$"))
        for (amount in listOf("-100", "100")) {
            val row = plan(instalment(amount = amount).copy(currency = "EUR"), liabilities = listOf(dollars)).single()
            val entered = row.copy(enteredAmount = BigDecimal("2500"))
            assertEquals(Triple("EUR", "CZK", "USD"), row.threeCurrencies)
            assertEquals(listOf(true, false, false), listOf(entered.canEdit, entered.canImport, entered.willImport))
            assertThrows<IllegalArgumentException> { entered.draft(CHECKING) }
        }
        // Two of them the same: one amount is enough.
        val same = plan(instalment(amount = "-100").copy(currency = "USD"), liabilities = listOf(dollars)).single()
        assertEquals(listOf("2500", "100", "USD"), same.copy(enteredAmount = BigDecimal("2500")).amounts())
    }

    @Test
    fun `the missing amount has the decimals of the account it is on`() {
        val bitcoin = Currency(id = "9", code = "BTC", symbol = "₿", decimals = 8)
        val wallet = CHECKING.copy(currency = bitcoin)
        val paid = ImportPlan.plan(
            listOf(statementRow(0, "2026-12-02", "-10").copy(currency = "EUR")),
            ImportContext(wallet, listOf(wallet), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
        ).single()
        assertEquals(bitcoin, paid.missingCurrencyOf(wallet))
        val moved = plan(
            statementRow(0, "2026-12-05", "-2500", partyAccount = "283746519/0300"),
            ownAccounts = listOf(CHECKING, SAVINGS.copy(currency = bitcoin)),
        ).single()
        assertEquals(bitcoin, moved.missingCurrencyOf(CHECKING))
        val expense = moved.copy(type = W, transferAccount = null)
        assertNull(expense.missingCurrencyOf(CHECKING))
        assertEquals(bitcoin, expense.copy(liability = loan.copy(currency = bitcoin)).missingCurrencyOf(CHECKING))
    }

    // ---- Suggestions ----

    @Test
    fun `earlier transactions suggest the category, the budget and the account name`() {
        val history = listOf(
            stored("a", W, "2026-10-01", "400", party = "Rohlik.cz", category = "Potraviny", budgetId = "7"),
            stored("b", W, "2026-10-08", "500", party = "Rohlik.cz", category = "Potraviny", budgetId = "7"),
            stored("c", W, "2026-10-15", "300", party = "Rohlik.cz", category = "Drogerie"),
            stored("d", TransactionType.DEPOSIT, "2026-10-15", "45000", party = "ACME Servis s.r.o.", category = "Mzda"),
        )
        val (shop, salary, unknown) = plan(
            statementRow(0, "2026-12-02", "-459.9", description = "ROHLIK.CZ"),
            statementRow(1, "2026-12-03", "45210", party = "ACME SERVIS S.R.O."),
            statementRow(2, "2026-12-03", "-10", description = "Unknown"),
            history = history,
        )
        assertEquals(listOf("Potraviny", "7", "Rohlik.cz"), listOf(shop.categoryName, shop.budget?.id, shop.counterparty))
        assertEquals(SuggestedBy.HISTORY, shop.suggestedBy)
        assertEquals(listOf("Mzda", null, "ACME Servis s.r.o."), listOf(salary.categoryName, salary.budget, salary.counterparty))
        assertEquals("" to null, unknown.categoryName to unknown.suggestedBy)
    }

    @Test
    fun `the payee the bank names stays when only the text of an earlier payment is the same`() {
        val history = listOf(
            stored("a", W, "2026-11-05", "320", party = "Petr Dlouhý", description = "Oběd", category = "Restaurace", budgetId = "8"),
            stored("b", TransactionType.DEPOSIT, "2026-11-06", "200", party = "Petr Dlouhý", description = "Pizza"),
            stored("c", W, "2026-11-07", "200", party = "Petr Dlouhý", description = "Pizza"),
        )
        val rows = plan(
            statementRow(0, "2026-12-02", "-350", party = "Jana Nováková", description = "Oběd"),
            statementRow(1, "2026-12-03", "-700", party = "Eva Malá", description = "záloha oběd firma"),
            statementRow(2, "2026-12-04", "350", party = "Jana Nováková", description = "pizza"),
            // The word is in the name of the shop.
            statementRow(3, "2026-12-05", "-240", party = "PIZZA COLOSSEUM", description = "PIZZA COLOSSEUM"),
            // Only without a name from the bank the text has to do.
            statementRow(4, "2026-12-06", "-150", description = "Oběd"),
            statementRow(5, "2026-12-07", "-150", party = "DLOUHÝ PETR", description = "oběd"),
            history = history,
        )
        assertEquals(
            listOf("Jana Nováková", "Eva Malá", "Jana Nováková", "PIZZA COLOSSEUM", "Petr Dlouhý", "DLOUHÝ PETR"),
            rows.map { it.counterparty },
        )
        // The category and the budget are as good as any.
        val lunch = listOf("Restaurace", "8", SuggestedBy.HISTORY)
        assertEquals(listOf(lunch, lunch), rows.take(2).map { listOf(it.categoryName, it.budget?.id, it.suggestedBy) })
    }

    @Test
    fun `an account keeps the name the user has given it when the bank calls it otherwise`() {
        val rows = plan(
            statementRow(0, "2026-12-02", "-350", party = "Nováková Jana", description = "na nákup"),
            statementRow(1, "2026-12-03", "-700", party = "Malý Karel"),
            history = listOf(
                stored("a", W, "2026-11-05", "320", party = "Máma", description = "NOVÁKOVÁ JANA"),
                stored("b", W, "2026-11-06", "500", party = "Děda", description = "Malý Karel – dárek"),
            ),
        )
        assertEquals(listOf("Máma", "Děda"), rows.map { it.counterparty })
        // The shop is only a word of what the user has written about a payment to somebody else.
        val shared = stored("s", W, "2026-11-05", "120", party = "Petr Dlouhý", description = "Netflix podíl", category = "Zábava")
        val shop = plan(statementRow(0, "2026-12-02", "-239", party = "NETFLIX"), history = listOf(shared)).single()
        assertEquals("NETFLIX" to "Zábava", shop.counterparty to shop.categoryName)
    }

    @Test
    fun `payments saved without a payee do not turn a shop into the cash account`() {
        val history = listOf("Cash account", "(cash)", "(hotovost)").mapIndexed { i, cash ->
            stored("c$i", W, "2026-10-0${i + 1}", "300", party = cash, description = "Lidl", category = "Potraviny", budgetId = "7")
        } + stored("d", TransactionType.DEPOSIT, "2026-10-05", "500", party = "(hotovost)", description = "Bazar", category = "Prodej")
        val rows = plan(
            statementRow(0, "2026-12-02", "-459.9", description = "Platba kartou", party = "LIDL PRAHA 4"),
            statementRow(1, "2026-12-02", "500", description = "Bazar na Letné"),
            statementRow(2, "2026-12-02", "-100", description = "Hotovost"),
            history = history,
        )
        assertEquals(listOf("LIDL PRAHA 4", "Bazar na Letné", "Hotovost"), rows.map { it.counterparty })
        // Their category and budget are as good as any.
        assertEquals(listOf("Potraviny" to "7", "Prodej" to null, "" to null), rows.map { it.categoryName to it.budget?.id })
        // One payment with a real payee says more than all of them.
        val named = plan(
            statementRow(0, "2026-12-02", "-459.9", party = "LIDL PRAHA 4"),
            history = history + stored("n", W, "2026-10-09", "300", party = "Lidl"),
        ).single()
        assertEquals("Lidl", named.counterparty)
    }

    @Test
    fun `a withdrawal from a cash machine stays on the cash account it was booked to before`() {
        val history = listOf(stored("c", W, "2026-11-05", "2000", party = "Cash account", description = "Výběr z bankomatu"))
        val (same, shop) = plan(
            statementRow(0, "2026-12-05", "-3000", description = "Výběr z bankomatu"),
            statementRow(1, "2026-12-06", "-3000", description = "Výběr z bankomatu", party = "Euronet"),
            history = history,
        )
        assertEquals("Cash account" to "Euronet", same.counterparty to shop.counterparty)
    }

    @Test
    fun `rules the server runs on store come first, those that cannot be evaluated are skipped`() {
        fun rule(moment: RuleTriggerMoment, triggers: List<RuleTrigger>, vararg actions: RuleAction) = Rule(
            id = "r", groupId = "1", groupTitle = null, title = "r", description = null, order = 0, active = true,
            strict = true, stopProcessing = false, moment = moment, triggers = triggers, actions = actions.toList(),
        )
        val shop = RuleTrigger("description_contains", "ROHLIK")
        val wrong = RuleAction("set_category", "Wrong")
        val rules = listOf(
            rule(RuleTriggerMoment.STORE, listOf(RuleTrigger("notes_contains", "x"), shop), wrong),
            rule(RuleTriggerMoment.MANUAL, listOf(shop), wrong),
            rule(RuleTriggerMoment.STORE, listOf(shop.copy(prohibited = true)), wrong),
            rule(
                RuleTriggerMoment.STORE,
                listOf(RuleTrigger("user_action", ""), shop, RuleTrigger("amount_more", "100")),
                RuleAction("set_category", "Nákup online"),
                RuleAction("set_budget", "domácnost"),
            ),
        )
        val (big, small) = plan(
            statementRow(0, "2026-12-02", "-459.9", description = "ROHLIK.CZ PRAHA"),
            statementRow(1, "2026-12-02", "-50", description = "rohlik.cz"),
            rules = rules,
        )
        assertEquals(listOf("Nákup online", household, SuggestedBy.RULE), listOf(big.categoryName, big.budget, big.suggestedBy))
        assertEquals("", small.categoryName)
    }

    @Test
    fun `the suggestion is what the rules leave on the stored transaction`() {
        fun rule(group: String, trigger: RuleTrigger, vararg actions: RuleAction, stop: Boolean = false) = Rule(
            id = "r", groupId = group, groupTitle = null, title = "r", description = null, order = 0, active = true,
            strict = true, stopProcessing = stop, moment = RuleTriggerMoment.STORE, triggers = listOf(trigger), actions = actions.toList(),
        )
        fun suggested(vararg rules: Rule) =
            plan(statementRow(0, "2026-12-02", "-500", description = "Albert"), rules = rules.toList()).single()
                .let { it.categoryName to it.budget?.name }
        val shop = RuleTrigger("description_contains", "albert")
        val food = arrayOf(RuleAction("set_category", "Jídlo"), RuleAction("set_budget", "domácnost"))
        // The limit itself counts, and the later rule wins.
        val large = rule("1", RuleTrigger("amount_more", "500"), RuleAction("set_category", "Velké"))
        assertEquals("Velké" to "Domácnost", suggested(rule("1", shop, *food), large))
        assertEquals("Velké" to null, suggested(rule("1", RuleTrigger("amount_less", "500.00"), RuleAction("set_category", "Velké"))))
        // A rule that stops ends its own group only.
        assertEquals("Jídlo" to "Domácnost", suggested(rule("1", shop, *food, stop = true), large))
        assertEquals("Velké" to "Domácnost", suggested(rule("1", shop, *food, stop = true), large.copy(groupId = "2")))
        // Actions that do nothing leave the earlier values.
        val nothing = rule("1", shop, RuleAction("set_category", " "), RuleAction("set_budget", "Neznámý"))
        assertEquals("Jídlo" to "Domácnost", suggested(rule("1", shop, *food), nothing))
        assertEquals("" to null, suggested(rule("1", shop, *food), rule("1", shop, RuleAction("clear_category", ""), RuleAction("clear_budget", ""))))
    }

    // ---- Another look at what is stored ----

    private val reviewed = arrayOf(
        statementRow(0, "2026-12-05", "-65"), statementRow(1, "2026-12-05", "-65"), statementRow(2, "2026-12-08", "-320", party = "Albert"),
    )

    private fun again(rows: List<ImportRow>, vararg stored: TransactionGroup, known: Set<String> = emptySet()) =
        ImportPlan.withStored(rows, CHECKING.id, stored.toList(), known)

    @Test
    fun `each transaction written meanwhile marks one row and the changes of the others stay`() {
        val (first, second, third) = plan(*reviewed)
        val rows = again(
            listOf(first, second.copy(categoryName = "Knihy"), third.copy(selected = false, notes = "my own")),
            stored("written", W, "2026-12-05", "65"),
        )
        assertEquals(listOf("written" to false, null to true, null to false), rows.map { it.duplicate?.group?.id to it.selected })
        assertEquals("Knihy" to "my own", rows[1].categoryName to rows[2].notes)
    }

    @Test
    fun `a transaction written meanwhile that only looks similar is left to the user`() {
        val rows = again(plan(*reviewed), stored("written", W, "2026-12-08", "300", party = "Albert"))
        assertEquals(listOf(null to true, null to true, "written" to false), rows.map { it.nearMatch?.id to it.selected })
    }

    @Test
    fun `a transaction another row has from another file of the sync is offered to the row it fits`() {
        val written = stored("written", W, "2026-12-05", "65")
        val (first, second, third) = plan(*reviewed)
        val taken = first.copy(duplicate = Duplicate(written, DuplicateReason.AMOUNT_DATE), selected = false)
        val rows = again(listOf(taken, second, third), written)
        assertEquals(listOf(emptyList(), listOf("written" to 0.0), emptyList()), rows.map { row -> row.candidates.map { it.group.id to it.distance } })
    }

    @Test
    fun `a row ticked although it looks stored is the payment written by hand after that`() {
        val old = stored("old", W, "2026-12-04", "320")
        val (first, _, third) = plan(*reviewed, existing = listOf(old))
        val row = third.copy(duplicate = Duplicate(old, DuplicateReason.AMOUNT_DATE))
        val written = stored("written", W, "2026-12-08", "320")
        fun again(selected: Boolean) = again(listOf(first, row.copy(selected = selected)), old, written, known = setOf("old")).last()
        assertEquals("written" to false, again(selected = true).let { it.duplicate?.group?.id to it.selected })
        assertEquals("old" to false, again(selected = false).let { it.duplicate?.group?.id to it.selected })
        // The refused one is no candidate any more, or the e-mail sync would give it back.
        val candidates = again(listOf(row.copy(selected = true, candidates = listOf(Candidate(old, 0.0)))), old, written, known = setOf("old")).single().candidates
        assertEquals(listOf("written"), candidates.map { it.group.id })
        // Another payment changes nothing.
        val other = listOf(row.copy(selected = true))
        assertSame(other, again(other, stored("other", W, "2026-12-08", "321", party = "Albert")))
    }

    @Test
    fun `completing a row asks for its import, unless it is stored by then`() {
        val row = plan(statementRow(0, "2026-12-02", "-10").copy(currency = "EUR")).single().copy(selected = false)
        val amount = BigDecimal("247")
        assertTrue(row.completed(amount).willImport)
        val group = stored("s", W, "2026-12-02", "247")
        assertFalse(row.copy(duplicate = Duplicate(group, DuplicateReason.AMOUNT_DATE)).completed(amount).selected)
        // A changed amount decides nothing about a row the user has unticked.
        assertFalse(row.copy(enteredAmount = amount).completed(BigDecimal("248")).selected)
    }

    @Test
    fun `another look asks about a transaction only once and never takes the imported ones`() {
        val imported = stored("imported", W, "2026-12-05", "65")
        val (first, second, third) = plan(*reviewed)
        val rows = listOf(first.copy(duplicate = Duplicate(imported, DuplicateReason.IMPORTED), selected = false), second, third)
        assertSame(rows, again(rows, stored("known", W, "2026-12-05", "65"), imported, known = setOf("known")))
    }

    @Test
    fun `the review knows what of it would be lost`() {
        val offered = plan(statementRow(0, "2026-12-08", "-99")).single()
        val group = stored("n", W, "2026-12-08", "99")
        assertFalse(offered.hasWork(imported = false))
        assertTrue(offered.copy(selected = false).hasWork(imported = false))
        assertTrue(offered.copy(isEdited = true).hasWork(imported = false))
        assertTrue(offered.copy(suggestedBy = SuggestedBy.AI).hasWork(imported = false))
        // One to decide about waits unticked.
        assertFalse(offered.copy(nearMatch = group, selected = false).hasWork(imported = false))
        assertTrue(offered.copy(nearMatch = group).hasWork(imported = false))
        // A row that is stored needs nothing more, a failed one does.
        assertFalse(offered.copy(isEdited = true, selected = false, duplicate = Duplicate(group, DuplicateReason.IMPORTED)).hasWork(imported = true))
        assertFalse(offered.copy(isEdited = true, selected = false).hasWork(imported = true))
        assertFalse(offered.copy(selected = false).hasWork(imported = true))
        assertTrue(offered.copy(isEdited = true).hasWork(imported = true))
    }

    @Test
    fun `the AI fills only empty fields of chosen rows`() {
        val row = plan(statementRow(0, "2026-12-02", "-50")).single()
        val filled = row.withAiChoice("Restaurace", household)
        assertEquals(listOf("Restaurace", household, SuggestedBy.AI), listOf(filled.categoryName, filled.budget, filled.suggestedBy))
        assertEquals("Knihy", row.copy(categoryName = "Knihy").withAiChoice("Restaurace", household).categoryName)
        val complete = row.copy(categoryName = "Knihy", budget = fun_)
        assertSame(complete, complete.withAiChoice("Restaurace", household))
        assertFalse(row.copy(selected = false).needsCategory)
        assertFalse(row.copy(batchDuplicate = true).needsCategory)
        val income = plan(statementRow(0, "2026-12-02", "50")).single().withAiChoice("Mzda", household)
        assertEquals("Mzda" to null, income.categoryName to income.budget)
    }

    @Test
    fun `a draft carries the external id, the notes and the foreign amount`() {
        val source = statementRow(0, "2026-12-08", "-312.15", externalId = "KB-4", party = "Bookshop")
            .copy(notes = "Platba kartou", foreignAmount = BigDecimal("12.5"), foreignCurrency = "EUR")
        val split = plan(source).single().copy(categoryName = "Knihy", budget = household).draft(CHECKING).splits.single()
        assertEquals(CHECKING.id to "Bookshop", split.sourceId to split.destinationName)
        assertNull(split.destinationId)
        assertEquals(listOf("Knihy", "7", "Platba kartou", "KB-4"), listOf(split.categoryName, split.budgetId, split.notes, split.externalId))
        assertEquals("312.15" to "EUR", split.amount.toPlainString() to split.foreignCurrencyCode)
        val deposit = plan(statementRow(1, "2026-12-03", "1000", party = "Payer")).single().draft(CHECKING).splits.single()
        assertEquals("Payer" to CHECKING.id, deposit.sourceName to deposit.destinationId)
    }

    @Test
    fun `account numbers and IBANs have one form`() {
        assertEquals("19-2000145399/0800", AccountNumbers.normalize(" 000019-2000145399 / 0800 "))
        assertEquals("123456789/0100", AccountNumbers.normalize("123456789", "100"))
        assertEquals("19-2000145399/0800", AccountNumbers.normalize("CZ65 0800 0000 1920 0014 5399"))
        assertEquals("DE89370400440532013000", AccountNumbers.normalize("DE89 3704 0044 0532 0130 00"))
        assertNull(AccountNumbers.normalize("  "))
        val accounts = listOf(
            assetAccount("1", "a", number = "123456789"),
            assetAccount("2", "b", iban = "CZ92 0300 0000 0002 8374 6519"),
            assetAccount("3", "c", number = "2801234567/2010"),
            assetAccount("4", "d", number = "2801234567/0800"),
        )
        assertEquals("1", AccountNumbers.find("123456789/0100", accounts)?.id)
        assertEquals("2", AccountNumbers.find("283746519/0300", accounts)?.id)
        assertEquals("3", AccountNumbers.find("2801234567/2010", accounts)?.id)
        assertTrue(AccountNumbers.differ("283746519", "555555555/0300"))
        assertTrue(AccountNumbers.differ("283746519/0300", "283746519/0100"))
        // One without its bank may be the other, and those of two kinds cannot be compared.
        assertFalse(AccountNumbers.differ("283746519", "283746519/0300"))
        assertFalse(AccountNumbers.differ(null, "283746519") || AccountNumbers.differ("SK3112000000198742637541", "283746519"))
        // Two candidates without a bank code: the user decides.
        assertNull(AccountNumbers.find("2801234567", accounts))
        assertNull(AccountNumbers.find(null, accounts))
    }
}
