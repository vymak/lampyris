package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * What the conditions of the rules find, by hand over stored transactions and while one is being saved: both ways must
 * agree. The conditions that the search tests too are in [LocalSearchTest].
 */
class LocalRuleConditionsTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private lateinit var bank: Account
    private lateinit var savings: Account
    private lateinit var group: String

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        phone.repository.create("CZK")
        bank = phone.account("Banka", opening = "1000")
        savings = phone.management.createAccount(
            AccountDraft(name = "Karta", type = AccountType.ASSET, role = AccountRole.DEFAULT, virtualBalance = BigDecimal("500")),
        )
        group = phone.management.createRuleGroup(RuleGroupDraft(title = "Pravidla")).id
        block()
    }

    private suspend fun rule(trigger: RuleTrigger, moment: RuleTriggerMoment = RuleTriggerMoment.MANUAL) = phone.management.createRule(
        RuleDraft(
            groupId = group, title = "Pravidlo ${phone.management.rules().size + 1}", moment = moment, triggers = listOf(trigger),
            actions = listOf(RuleAction("add_tag", "x")),
        ),
    )

    private suspend fun test(trigger: RuleTrigger): List<TransactionGroup> {
        val rule = rule(trigger)
        return phone.management.testRule(rule.id, day("2020-01-01"), day("2030-12-31")).also { phone.management.deleteRule(rule.id) }
    }

    /** Descriptions of the matching splits. */
    private suspend fun found(type: String, value: String = "true", not: Boolean = false): Set<String> =
        test(RuleTrigger(type, value, prohibited = not)).filter { it.type != TransactionType.OPENING_BALANCE }
            .flatMap { it.splits }.map { it.description }.toSet()

    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun split(description: String, amount: String = "100", at: String = "2026-12-10T12:00") = phone.split(bank, amount, description)
        .copy(date = LocalDateTime.parse(at).atZone(phone.zone).toOffsetDateTime())

    private suspend fun pay(description: String, amount: String = "100", at: String = "2026-12-10T12:00", change: (SplitDraft) -> SplitDraft = { it }) =
        phone.repository.createTransaction(phone.expense(change(split(description, amount, at))))

    // ---- Balances ----

    @Test
    fun `a balance is the one right before the transaction`() = offline {
        // 1 000 of the opening balance.
        pay("první", "100", "2026-12-09T10:00") // before: 1 000
        pay("ráno", "200", "2026-12-10T08:00") // 900
        pay("spolu A", "300", "2026-12-10T12:00") // 700
        pay("spolu B", "50", "2026-12-10T12:00") // 700 too, the same moment
        pay("večer", "10", "2026-12-10T20:00") // 350
        phone.restart()
        assertEquals(setOf("první"), found("source_balance_is", "1000"))
        assertEquals(setOf("ráno"), found("source_balance_is", "900"))
        assertEquals(setOf("spolu A", "spolu B"), found("source_balance_is", "700,00"))
        assertEquals(setOf("první", "ráno"), found("source_balance_gt", "700"))
        assertEquals(setOf("první", "ráno", "spolu A", "spolu B"), found("source_balance_gte", "700"))
        assertEquals(setOf("večer"), found("source_balance_lt", "700"))
        assertEquals(setOf("večer", "spolu A", "spolu B"), found("source_balance_lte", "700"))
        // Negated: the opposite comparison.
        assertEquals(found("source_balance_lte", "700"), found("source_balance_gt", "700", not = true))
        assertEquals(found("source_balance_lt", "700"), found("source_balance_gte", "700", not = true))
        assertEquals(setOf("první", "ráno", "večer"), found("source_balance_is", "700", not = true))
        for (not in listOf(false, true)) assertTrue(found("source_balance_gt", "moc", not).isEmpty())
        // The payee's account counts too, in the main currency.
        assertEquals(setOf("večer"), found("destination_balance_gt", "600"))
    }

    @Test
    fun `the virtual balance and debts count`() = offline {
        phone.repository.createTransaction(
            TransactionDraft(
                TransactionType.TRANSFER,
                splits = listOf(split("splátka karty").copy(destinationId = savings.id, destinationName = null)),
            ),
        )
        assertEquals(setOf("splátka karty"), found("destination_balance_is", "500"))
        pay("z karty", "700", "2026-12-11T12:00") { it.copy(sourceId = savings.id) }
        pay("do mínusu", "1", "2026-12-12T12:00") { it.copy(sourceId = savings.id) }
        assertEquals(setOf("z karty"), found("source_balance_is", "600"))
        assertEquals(setOf("do mínusu"), found("source_balance_lt", "0"))
        assertEquals(setOf("do mínusu"), found("source_balance_is", "-100"))
    }

    @Test
    fun `a rule for new transactions sees the same balance`() = offline {
        rule(RuleTrigger("source_balance_lte", "850"), RuleTriggerMoment.STORE)
        assertEquals(emptyList<String>(), pay("první", "100", "2026-12-09T10:00").first.tags)
        assertEquals(emptyList<String>(), pay("druhá", "50", "2026-12-10T12:00").first.tags, "900 before it")
        assertEquals(listOf("x"), pay("třetí", "50", "2026-12-10T12:01").first.tags, "850")
        assertEquals(emptyList<String>(), pay("stejný čas", "50", "2026-12-10T12:00").first.tags)
        assertEquals(emptyList<String>(), pay("do minulosti", "50", "2026-12-08T12:00").first.tags)
        assertEquals(setOf("třetí"), found("tag_is", "x"))
        // By hand the later ones count, as they have come meanwhile.
        assertEquals(setOf("druhá", "třetí", "stejný čas"), found("source_balance_lte", "850"))
    }

    // ---- Limits, currencies ----

    @Test
    fun `a negated limit includes the limit itself`() = offline {
        pay("málo", "99.99", "2026-12-09T12:00")
        pay("právě", "100", "2026-12-10T12:00")
        pay("moc", "100.01", "2026-12-11T12:00")
        assertEquals(setOf("málo", "právě"), found("amount_more", "100", not = true))
        assertEquals(setOf("právě", "moc"), found("amount_less", "100", not = true))
        assertEquals(setOf("málo", "moc"), found("amount_is", "100", not = true))
        assertEquals(setOf("právě", "moc"), found("date_before", "2026-12-10", not = true))
        assertEquals(setOf("málo", "právě"), found("date_after", "2026-12-10", not = true))
        assertEquals(setOf("málo", "moc"), found("date_on", "2026-12-10", not = true))
    }

    @Test
    fun `a limit of the foreign amount asks only transactions that have one`() = offline {
        pay("doma")
        pay("levně") { it.copy(foreignAmount = BigDecimal("4"), foreignCurrencyCode = "EUR") }
        pay("draze") { it.copy(foreignAmount = BigDecimal("40"), foreignCurrencyCode = "EUR") }
        assertEquals(setOf("draze"), found("foreign_amount_more", "10"))
        assertEquals(setOf("levně"), found("foreign_amount_more", "10", not = true))
        assertEquals(setOf("draze"), found("foreign_amount_less", "10", not = true))
        assertEquals(setOf("levně", "draze"), found("foreign_amount_more", "40", not = true), "at the limit")
        assertEquals(setOf("doma", "levně"), found("foreign_amount_is", "40", not = true), "none is a different one")
    }

    @Test
    fun `a payment abroad is in both its currencies`() = offline {
        pay("doma")
        pay("cizina") { it.copy(foreignAmount = BigDecimal("4"), foreignCurrencyCode = "EUR") }
        assertEquals(setOf("cizina"), found("currency_is", "eur"))
        assertEquals(setOf("cizina"), found("currency_is", "Euro (EUR)"))
        assertEquals(setOf("doma"), found("currency_is", "EUR", not = true))
        assertEquals(setOf("doma", "cizina"), found("currency_is", "CZK"))
        assertEquals(emptySet<String>(), found("currency_is", "CZK", not = true))
        assertEquals(setOf("doma"), found("foreign_currency_is", "EUR", not = true))
        for (not in listOf(false, true)) assertEquals(emptySet<String>(), found("currency_is", "Zlaťák", not), "nobody knows this one")
    }

    // ---- Dates ----

    @Test
    fun `relative and partial dates can be saved and match`() = offline {
        pay("loni", at = "2025-11-15T12:00")
        pay("v listopadu", at = "2026-11-19T12:00")
        pay("před měsícem", at = "2026-11-20T12:00")
        pay("patnáctého", at = "2026-12-15T12:00")
        assertEquals(setOf("před měsícem", "patnáctého"), found("date_after", "-1m"))
        assertEquals(setOf("loni", "v listopadu", "před měsícem"), found("date_before", "-1m"))
        assertEquals(setOf("loni", "patnáctého"), found("date_on", "xxxx-xx-15"))
        assertEquals(setOf("v listopadu", "před měsícem"), found("date_on", "2026-11-xx"))
        assertEquals(setOf("patnáctého"), found("date_after", "start of this month"))
        assertEquals(setOf("loni"), found("date_before", "2025-xx-xx"))
        assertEquals(setOf("patnáctého"), found("created_at_on", "today").intersect(setOf("patnáctého")))
        for (type in listOf("date_before", "date_after")) for (value in listOf("xxxx-xx-xx", "příští týden", "2026-02-30")) {
            val error = assertThrows(FireflyException.Validation::class.java) { runBlocking { rule(RuleTrigger(type, value)) } }
            assertEquals(setOf("triggers.0.value"), error.fieldErrors.keys)
        }
        for (not in listOf(false, true)) assertEquals(emptySet<String>(), found("date_on", "xxxx-xx-xx", not), "saved like on the server, but finds nothing")
    }

    // ---- What is not there ----

    @Test
    fun `a negated recurrence asks only what a recurrence made`() = offline {
        pay("ručně")
        assertEquals(emptySet<String>(), found("recurrence_id", "1", not = true))
    }

    @Test
    fun `attachments are asked by name, title and notes, right after they come and go`() = offline {
        val receipt = pay("s přílohami")
        pay("bez přílohy")
        val journal = receipt.first.journalId
        val pdf = phone.attachments.upload(journal, phone.picked("%PDF-1.4 a".toByteArray()), "uctenka.pdf", "Kávovar")
        assertEquals(setOf("s přílohami"), found("has_attachments"))
        assertEquals(setOf("bez přílohy"), found("has_no_attachments"))
        phone.attachments.upload(journal, phone.picked("%PDF-1.4 b".toByteArray()), "zaruka.pdf", null)
        phone.repository.writeLedger {
            attachments.replaceAll { if (it.attachment.id == pdf.id) it.copy(attachment = it.attachment.copy(notes = "Záruka 2 roky")) else it }
        }
        suspend fun check() {
            assertEquals(setOf("s přílohami"), found("attachment_name_is", "uctenka.pdf"))
            assertEquals(setOf("s přílohami"), found("attachment_name_is", "Kávovar"))
            assertEquals(setOf("s přílohami"), found("attachment_name_starts", "ZARUKA"))
            assertEquals(emptySet<String>(), found("attachment_name_ends", ".png"))
            // Negated: some attachment that does not fit.
            assertEquals(setOf("s přílohami"), found("attachment_name_is", "uctenka.pdf", not = true))
            assertEquals(emptySet<String>(), found("attachment_name_ends", ".pdf", not = true))
            assertEquals(setOf("s přílohami"), found("attachment_name_ends", ".png", not = true))
            assertEquals(setOf("s přílohami"), found("attachment_notes_are", "Záruka 2 roky"))
            assertEquals(emptySet<String>(), found("attachment_notes_are", "záruka 2 roky"), "compared exactly")
            assertEquals(setOf("s přílohami"), found("attachment_notes_contains", "záruka"))
            assertEquals(emptySet<String>(), found("attachment_notes_contains", "záruka", not = true), "the other has no notes")
            assertEquals(setOf("s přílohami"), found("attachment_notes_ends", "3 roky", not = true))
        }
        check()
        phone.restart()
        check()
        for (attachment in phone.attachments.transactionAttachments(receipt.id)) phone.attachments.delete(attachment.id)
        assertEquals(emptySet<String>(), found("has_attachments"))
        assertEquals(emptySet<String>(), found("attachment_name_ends", ".png", not = true))
    }

    // ---- Test ----

    @Test
    fun `a test shows only the splits the rule would touch`() = offline {
        val shopping = phone.repository.createTransaction(
            phone.expense(split("Rohlíky", "20"), split("Sekačka", "2000"), split("Hadice", "300")),
        )
        val rolls = rule(RuleTrigger("description_is", "Rohlíky"))
        val one = phone.management.testRule(rolls.id, phone.today.minusDays(30), phone.today).single()
        assertEquals(shopping.copy(splits = shopping.splits.take(1)), one)
        rule(RuleTrigger("amount_is", "300"))
        rule(RuleTrigger("description_contains", "Rohl"))
        val both = phone.management.testRuleGroup(group, phone.today.minusDays(30), phone.today).single()
        assertEquals(listOf("Rohlíky", "Hadice"), both.splits.map { it.description })
        assertEquals(shopping, phone.repository.transaction(shopping.id), "nothing is written back")
        assertEquals(3, found("description_contains", "nákup").size, "the title finds every split")
        assertEquals(emptySet<String>(), found("description_contains", "nákup", not = true))
    }

    // ---- Account numbers ----

    @Test
    fun `rules follow a changed account number and IBAN`() = offline {
        val shop = phone.management.createAccount(
            AccountDraft(name = "Obchod", type = AccountType.EXPENSE, iban = "CZ6508000000192000145399", accountNumber = "123456789/0100"),
        )
        val byIban = rule(RuleTrigger("destination_account_nr_is", "CZ6508000000192000145399")).id
        val byNumber = rule(RuleTrigger("account_nr_contains", "123456789/0100")).id
        val part = rule(RuleTrigger("account_nr_starts", "123456789")).id
        pay("platba")
        suspend fun edit(change: (AccountDraft) -> AccountDraft) = phone.management.updateAccount(shop.id, change(phone.management.accountDraft(shop.id)))
        suspend fun values() = listOf(byIban, byNumber, part).map { phone.management.rule(it).triggers.single().value }

        edit { it.copy(iban = "CZ1120100000002801234567", accountNumber = "987654321/0800") }
        phone.restart()
        assertEquals(listOf("CZ1120100000002801234567", "987654321/0800", "123456789"), values())
        for (id in listOf(byIban, byNumber)) assertEquals(1, phone.management.testRule(id, day("2026-01-01"), phone.today).size)
        // Written into the other field, where the conditions look as well.
        edit { it.copy(iban = null, accountNumber = "CZ1120100000002801234567") }
        assertEquals(listOf("CZ1120100000002801234567", "CZ1120100000002801234567", "123456789"), values())
        assertEquals(1, phone.management.testRule(byIban, day("2026-01-01"), phone.today).size)
        edit { it.copy(accountNumber = null) }
        assertEquals(listOf("CZ1120100000002801234567", "CZ1120100000002801234567", "123456789"), values(), "a removed number leaves the rule as it is")
        assertTrue(phone.repository.accounts(AccountListType.EXPENSE).single().accountNumber == null)
    }
}
