package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.ai.FireflyChatTools
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.reconcile.balanceAt
import cz.vymak.lampyris.ui.reconcile.listedRange
import cz.vymak.lampyris.ui.reconcile.reconcileRows
import cz.vymak.lampyris.ui.reconcile.reconcileSums
import cz.vymak.lampyris.ui.transactions.buildSearchQuery
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * What lists, the search, the rules and the AI chat take from a split transaction (only the splits that fit), from opening
 * balances and corrections, and from notes. Like the collectors of Firefly III v6.7.15.
 */
class LocalMatchingTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val always = LocalDate.of(2000, 1, 1)

    private suspend fun rule(trigger: RuleTrigger, vararg actions: RuleAction, moment: RuleTriggerMoment = RuleTriggerMoment.MANUAL): Rule {
        val group = phone.management.ruleGroups().firstOrNull()?.id ?: phone.management.createRuleGroup(RuleGroupDraft("Pravidla")).id
        return phone.management.createRule(
            RuleDraft(groupId = group, title = "R${phone.management.rules().size}", moment = moment, triggers = listOf(trigger), actions = actions.toList()),
        )
    }

    /** GroupCollector::exists leaves out opening balances, reconciliations and liability credits. */
    @Test
    fun `any transaction is no opening balance`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "1000")
        val rule = rule(RuleTrigger("exists", "true"), RuleAction("delete_transaction", ""))
        assertEquals(emptyList<String>(), phone.management.testRule(rule.id, always, phone.today).map { it.type.name })
        phone.management.applyRule(rule.id, always, phone.today)
        assertEquals(0, BigDecimal("1000").compareTo(phone.repository.account(bank.id).balance), "the opening balance is gone")
    }

    /** GroupCollector::withoutCategory leaves out opening balances (issue 10507). */
    @Test
    fun `no category does not find an opening balance`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.account("Banka", opening = "1000")
        assertEquals(emptyList<String>(), phone.repository.searchTransactions("has_no_category:true", 1).items.map { it.first.description })
    }

    /** OperatorQuerySearch::searchAccount looks only among own accounts, payees and payers, never the hidden accounts. */
    @Test
    fun `from an account does not find what came to it from its hidden account`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.account("Spoření", opening = "1000")
        assertEquals(emptyList<String>(), phone.repository.searchTransactions("from:Spoření", 1).items.map { it.first.sourceName })
        assertEquals(1, phone.repository.accounts(AccountListType.ASSET).size)
    }

    /** The collector returns only the journals that match, not the whole group. */
    @Test
    fun `a search gives only the splits that fit`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        phone.repository.createTransaction(
            phone.expense(
                phone.split(bank, "800", "Jídlo").copy(categoryName = "Potraviny"),
                phone.split(bank, "200", "Prášek").copy(categoryName = "Drogerie"),
            ),
        )
        val found = phone.repository.searchTransactions("category_is:Potraviny", 1).items.flatMap { it.splits }
        assertEquals(listOf("Jídlo"), found.map { it.description })
        assertEquals(0, BigDecimal(800).compareTo(found.sumOf { it.amount }))
    }

    /** "No category 800" of the monthly comparison opens this search (MonthlyNavigation.kt); the list must add up to the same. */
    @Test
    fun `the list behind the amount without a category adds up to it`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        phone.repository.createTransaction(
            phone.expense(phone.split(bank, "800", "Neznámé"), phone.split(bank, "200", "Prášek").copy(categoryName = "Drogerie")),
        )
        val month = Period.thisMonth(phone.today)
        val shown = phone.repository.expensesByCategory(month.start, month.end).single { it.id == null }.amount
        val query = buildSearchQuery("has_no_category:true", TransactionListType.WITHDRAWAL, month)
        val listed = phone.repository.searchTransactions(query, 1).items.sumOf { it.totalAmount }
        assertEquals(shown.toPlainString(), listed.toPlainString())
    }

    /** The AI adds up what the tool gives it. */
    @Test
    fun `the chat gets only the splits that fit`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        phone.repository.createTransaction(
            phone.expense(
                phone.split(bank, "800", "Jídlo").copy(categoryName = "Potraviny"),
                phone.split(bank, "200", "Prášek").copy(categoryName = "Drogerie"),
            ),
        )
        val answer = FireflyChatTools(phone.repository, localSearch = true)
            .call(FireflyChatTools.SEARCH_TRANSACTIONS, buildJsonObject { put("query", "category_is:Potraviny") })
        assertEquals(1, answer.getValue("transactions").jsonArray.size, answer.toString())
    }

    /** A correction that puts money INTO the savings is nothing that came from them. */
    @Test
    fun `a rule on an account does not take its corrections for payments`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val savings = phone.account("Spoření", opening = "1000")
        val hidden = phone.repository.reconciliationAccountId(savings)
        phone.repository.createTransaction(
            TransactionDraft(
                TransactionType.RECONCILIATION,
                splits = listOf(phone.split(savings, "50", "Oprava").copy(sourceId = hidden, destinationId = savings.id, destinationName = null)),
                applyRules = false,
            ),
        )
        val rule = rule(RuleTrigger("source_account_contains", "Spoření"), RuleAction("add_tag", "výběr ze spoření"))
        assertEquals(emptyList<String>(), phone.management.testRule(rule.id, always, phone.today).map { it.first.sourceName })
    }

    /** SetDescription::actOnArray always returns true, so an action with stop_processing ends the rule also the second time. */
    @Test
    fun `an action that stops the others does so on every run`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        val stored = phone.repository.createTransaction(phone.expense(phone.split(bank, "100", "ALBERT 123")))
        val rule = rule(
            RuleTrigger("transaction_type", "withdrawal"),
            RuleAction("set_description", "Albert", stopProcessing = true), RuleAction("set_category", "Ostatní"),
        )
        repeat(2) { phone.management.applyRule(rule.id, always, phone.today) }
        assertEquals(null, phone.repository.transaction(stored.id).first.categoryName)
        assertEquals(TransactionType.WITHDRAWAL, stored.type)
    }

    /** Only the damage, without looking at the preview first. */
    @Test
    fun `deleting any transaction leaves the opening balance`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "1000")
        phone.repository.createTransaction(phone.expense(phone.split(bank, "100")))
        val rule = rule(RuleTrigger("exists", "true"), RuleAction("delete_transaction", ""))
        phone.management.applyRule(rule.id, always, phone.today)
        assertEquals("1000", phone.repository.account(bank.id).balance.stripTrailingZeros().toPlainString())
    }

    @Test
    fun `the opening balance does not go into the piggy bank`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "1000")
        val piggy = phone.management.createPiggyBank(PiggyBankDraft(name = "Kolo", targetAmount = BigDecimal("5000"), accountIds = listOf(bank.id)))
        val rule = rule(RuleTrigger("exists", "true"), RuleAction("update_piggy", "Kolo"))
        phone.management.applyRule(rule.id, always, phone.today)
        val saved = phone.repository.piggyBanks().single { it.id == piggy.id }.currentAmount
        assertEquals(0, saved.signum(), "saved $saved")
    }

    @Test
    fun `no category gives the opening balance none, also written the other way round`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.account("Banka", opening = "1000")
        val rule = rule(RuleTrigger("has_any_category", "true", prohibited = true), RuleAction("set_category", "Ostatní"))
        phone.management.applyRule(rule.id, always, phone.today)
        assertEquals(listOf<String?>(null), phone.repository.readLedger { groups.map { it.first.categoryName } })
    }

    /** excludeSourceAccounts leaves the hidden side in: a negated condition must go on matching. */
    @Test
    fun `not from an account finds what came to it from its hidden account`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        phone.account("Spoření", opening = "1000")
        assertEquals(1, phone.repository.searchTransactions("-from:Spoření", 1).items.size)
    }

    /** CategoryController's list has only the splits of the category too. */
    @Test
    fun `the list of a category has only its splits`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        phone.repository.createTransaction(
            phone.expense(
                phone.split(bank, "800", "Jídlo").copy(categoryName = "Potraviny"),
                phone.split(bank, "200", "Prášek").copy(categoryName = "Drogerie"),
            ),
        )
        val month = Period.thisMonth(phone.today)
        val category = phone.repository.categories(month.start, month.end).single { it.name == "Potraviny" }
        val listed = phone.repository.categoryTransactions(category.id, 1, month.start, month.end).items.sumOf { it.totalAmount }
        assertEquals("800", listed.stripTrailingZeros().toPlainString())
    }

    @Test
    fun `the model cannot find out what is in the notes`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        phone.repository.createTransaction(
            phone.expense(phone.split(bank, "900", "Platba 4711").copy(notes = "Psychoterapie, protiúčet 123456789/0800")),
        )
        val tools = FireflyChatTools(phone.repository, localSearch = true)
        val refused = tools.call("search_transactions", buildJsonObject { put("query", "notes_contains:psychoterapie") })
        assertTrue("error" in refused, "$refused") // the operator is refused on purpose
        for (word in listOf("psychoterapie", "123456789")) {
            val found = tools.call("search_transactions", buildJsonObject { put("query", word) })
            assertEquals(0, found["transactions"]?.jsonArray?.size, "'$word' is only in the notes: $found")
        }
    }

    /** A rule may move one split to another day; it is listed where it counts, and the month still adds up. */
    @Test
    fun `a split moved to another month is listed there alone`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        val stored = phone.repository.createTransaction(phone.expense(phone.split(bank, "700", "pojistka"), phone.split(bank, "300", "poplatek")))
        val rule = rule(RuleTrigger("description_is", "pojistka"), RuleAction("set_transaction_date", "2026-11-15"))
        phone.management.applyRule(rule.id, always, phone.today)
        suspend fun listed(month: String): List<String> {
            val start = LocalDate.parse("$month-01")
            val end = start.plusMonths(1).minusDays(1)
            val all = phone.repository.transactions(1, start = start, end = end).items
            val ofAccount = phone.repository.accountTransactions(bank.id, 1, start, end).items
            assertEquals(all, ofAccount)
            assertEquals(phone.repository.summary(start, end).spent.sumOf { it.amount }.abs().toPlainString(), all.sumOf { it.totalAmount }.toPlainString())
            return all.flatMap { it.splits }.map { it.description }
        }
        assertEquals(listOf("pojistka"), listed("2026-11"))
        assertEquals(listOf("poplatek"), listed("2026-12"))
        assertEquals(2, phone.repository.transaction(stored.id).splits.size, "the detail and the editor have it whole")

        val account = phone.repository.account(bank.id)
        val period = Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
        val range = listedRange(period)
        val rows = reconcileRows(phone.repository.accountTransactions(bank.id, 1, range.start, range.end).items, account, period)
        val before = phone.repository.balanceAt(bank.id, period.start.minusDays(1))!!
        val sums = reconcileSums(rows, emptyMap(), before, phone.repository.balanceAt(bank.id, period.end)!!, before)
        assertEquals(0, sums.difference.signum(), "the ledger against itself")
    }

    /** Found parts of transactions keep the order of the list by their own day. */
    @Test
    fun `parts of transactions are sorted by their own day`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        phone.repository.createTransaction(phone.expense(phone.split(bank, "1", "a"), phone.split(bank, "2", "najdi starší")))
        phone.repository.createTransaction(phone.expense(phone.split(bank, "3", "najdi novější")))
        val rule = rule(RuleTrigger("description_is", "najdi starší"), RuleAction("set_transaction_date", "2026-12-24"))
        phone.management.applyRule(rule.id, always, phone.today)
        assertEquals(listOf("najdi starší", "najdi novější"), phone.repository.searchTransactions("najdi", 1).items.map { it.first.description })
    }
}
