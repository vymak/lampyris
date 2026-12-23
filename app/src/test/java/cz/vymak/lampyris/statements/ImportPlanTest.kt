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
): TransactionGroup {
    val out = type != TransactionType.DEPOSIT
    val transfer = type == TransactionType.TRANSFER
    val split = TransactionSplit(
        journalId = "j$id", type = type, date = day(date).atStartOfDay().atOffset(ZoneOffset.ofHours(1)),
        amount = BigDecimal(amount), currency = CZK, foreignAmount = null, foreignCurrency = null, description = description,
        sourceId = if (out) CHECKING.id else "50", sourceName = if (out) CHECKING.name else party, sourceType = null,
        destinationId = if (transfer) SAVINGS.id else if (out) "60" else CHECKING.id,
        destinationName = if (transfer) SAVINGS.name else if (out) party else CHECKING.name, destinationType = null,
        categoryId = null, categoryName = category, budgetId = budgetId, budgetName = null, subscriptionId = null,
        subscriptionName = null, tags = emptyList(), notes = notes, reconciled = false, hasAttachments = false, order = 0,
        externalId = externalId,
    )
    return TransactionGroup(id = id, title = null, splits = listOf(split))
}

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
    ) = ImportPlan.plan(
        rows.toList(),
        ImportContext(CHECKING, listOf(CHECKING, SAVINGS), existing, history, rules, listOf(household, fun_)),
    )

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
        val euro = SAVINGS.copy(currency = Currency(id = "2", code = "EUR", symbol = "€"))
        fun planned(amount: String) = ImportPlan.plan(
            listOf(statementRow(0, "2026-12-05", amount, partyAccount = "283746519/0300")),
            ImportContext(CHECKING, listOf(CHECKING, euro), emptyList(), emptyList(), emptyList(), emptyList()),
        ).single()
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
        // Two candidates without a bank code: the user decides.
        assertNull(AccountNumbers.find("2801234567", accounts))
        assertNull(AccountNumbers.find(null, accounts))
    }
}
