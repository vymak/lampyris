package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The demo data in English and Czech: the same numbers, texts in the language they were generated in. */
class DemoLanguageTest {

    private val zone: ZoneId = ZoneId.of("Europe/Prague")
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), zone)
    private val today: LocalDate = LocalDate.of(2026, 12, 10)
    private val historyStart: LocalDate = LocalDate.of(2026, 8, 1)

    private fun repository() = DemoFireflyRepository(clock = clock, latencyMs = 0)

    private val czechLetters = Regex("[áčďéěíňóřšťúůýžÁČĎÉĚÍŇÓŘŠŤÚŮÝŽ]")

    /** The texts and the numbers of everything the demo shows. */
    private class Snapshot(val texts: List<String>, val numbers: List<String>)

    private suspend fun allTransactions(repository: DemoFireflyRepository): List<TransactionGroup> {
        val result = mutableListOf<TransactionGroup>()
        var page = 1
        while (true) {
            val current = repository.transactions(page)
            result += current.items
            if (!current.hasMore) break
            page++
        }
        return result
    }

    private fun BigDecimal?.plain(): String = this?.stripTrailingZeros()?.toPlainString() ?: "-"

    private fun List<Money>.plain(): String = sortedBy { it.currency.code }.joinToString { "${it.amount.plain()} ${it.currency.code}" }

    private suspend fun snapshot(repository: DemoFireflyRepository): Snapshot {
        val management = DemoManagementRepository(repository)
        val texts = mutableListOf<String?>()
        val numbers = mutableListOf<String>()

        for (account in repository.accounts(AccountListType.ALL).sortedBy { it.id.toInt() }) {
            texts += listOf(account.name, account.notes)
            numbers += "account ${account.id} ${account.type} ${account.currency.code} ${account.balance.plain()}"
        }
        for (group in allTransactions(repository).sortedBy { it.id.toInt() }) {
            texts += group.title
            for (split in group.splits) {
                texts += listOf(split.description, split.notes, split.categoryName, split.budgetName, split.subscriptionName)
                texts += split.tags
                numbers += "split ${group.id}/${split.journalId} ${split.type} ${split.date} ${split.amount.plain()} " +
                    "${split.currency.code} ${split.foreignAmount.plain()} ${split.sourceId}>${split.destinationId} " +
                    "c${split.categoryId} b${split.budgetId} s${split.subscriptionId} tags=${split.tags.size}"
            }
        }
        for (category in repository.categories(historyStart, today).sortedBy { it.id.toInt() }) {
            texts += listOf(category.name, category.notes, category.groupTitle)
            numbers += "category ${category.id} spent ${category.spent.plain()} earned ${category.earned.plain()}"
        }
        for (budget in repository.budgets(historyStart, today).sortedBy { it.id.toInt() }) {
            texts += listOf(budget.name, budget.notes)
            numbers += "budget ${budget.id} ${budget.spent.plain()} ${budget.autoBudgetAmount.plain()}"
        }
        for (tag in repository.tags().sortedBy { it.id.toInt() }) {
            texts += listOf(tag.name, tag.description)
            numbers += "tag ${tag.id}"
        }
        for (piggyBank in repository.piggyBanks().sortedBy { it.id.toInt() }) {
            texts += listOf(piggyBank.name, piggyBank.notes)
            numbers += "piggy ${piggyBank.id} ${piggyBank.currentAmount.plain()}"
        }
        for (subscription in repository.subscriptions(historyStart, today).sortedBy { it.id.toInt() }) {
            texts += listOf(subscription.name, subscription.notes)
            numbers += "subscription ${subscription.id} ${subscription.amountMax.plain()} paid ${subscription.paidDates.size}"
        }
        for (group in management.objectGroups().sortedBy { it.id.toInt() }) {
            texts += group.title
            numbers += "object group ${group.id} ${group.order}"
        }
        for (group in management.ruleGroups().sortedBy { it.id.toInt() }) {
            texts += listOf(group.title, group.description)
        }
        for (rule in management.rules().sortedBy { it.id.toInt() }) {
            texts += listOf(rule.title, rule.description)
            texts += rule.triggers.map { it.value } + rule.actions.map { it.value }
            numbers += "rule ${rule.id} ${rule.groupId} ${rule.triggers.map { it.type }} ${rule.actions.map { it.type }}"
            // The rules match the same transactions in both languages.
            numbers += "rule ${rule.id} matches ${management.testRule(rule.id, historyStart, today).map { it.id }}"
        }
        for (recurrence in management.recurrences().sortedBy { it.id.toInt() }) {
            texts += listOf(recurrence.title, recurrence.description, recurrence.notes)
            texts += recurrence.repetitions.map { it.description }
            for (transaction in recurrence.transactions) {
                texts += listOf(transaction.description, transaction.sourceName, transaction.destinationName, transaction.categoryName)
                texts += transaction.tags
                numbers += "recurrence ${recurrence.id} ${transaction.amount.plain()} ${transaction.sourceId}>${transaction.destinationId}"
            }
            numbers += "recurrence ${recurrence.id} ${recurrence.repetitions.map { it.occurrences }}"
        }
        texts += management.currencies().map { it.name }

        val summary = repository.summary(historyStart, today)
        numbers += "summary ${summary.spent.plain()} / ${summary.earned.plain()} / ${summary.netWorth.plain()} / ${summary.leftToSpend.plain()}"
        numbers += repository.expensesByCategory(historyStart, today).map { "by category ${it.id} ${it.amount.plain()}" }.sorted()
        numbers += repository.expensesByBudget(historyStart, today).map { "by budget ${it.id} ${it.amount.plain()}" }.sorted()
        return Snapshot(texts.filterNotNull().filter { it.isNotBlank() }, numbers)
    }

    @Test
    fun `English sample data has English texts and the same numbers as the Czech one`() {
        val czech = runBlocking { snapshot(repository()) }
        val english = XmlTexts.withLanguage(UiLanguage.EN) { runBlocking { snapshot(repository()) } }

        assertTrue(czech.texts.any { czechLetters.containsMatchIn(it) }, "the Czech data is Czech")
        val notEnglish = english.texts.filter { czechLetters.containsMatchIn(it) }.distinct()
        assertTrue(notEnglish.isEmpty(), "Czech texts in the English data: $notEnglish")
        assertEquals(czech.numbers, english.numbers)
        assertNotEquals(czech.texts, english.texts)
    }

    @Test
    fun `names of the seed follow the language`() {
        val english = XmlTexts.withLanguage(UiLanguage.EN) {
            runBlocking {
                val repository = repository()
                val assets = repository.accounts(AccountListType.ASSET).map { it.name }.toSet()
                assertEquals(
                    setOf(DemoSeed.CHECKING, DemoSeed.SAVINGS, DemoSeed.CASH, DemoSeed.CREDIT_CARD, DemoSeed.EUR_ACCOUNT),
                    assets,
                )
                val liabilities = repository.accounts(AccountListType.LIABILITIES).map { it.name }.toSet()
                assertEquals(DemoSeed.OPENING_BALANCES.keys, assets + liabilities)
                assertTrue(repository.budgets(historyStart, today).any { it.name == DemoSeed.BUDGET_FUN })
                assertTrue(repository.expensesByCategory(historyStart, today).any { it.id == null && it.name == DEMO_NO_CATEGORY })
                assertEquals("No category", DEMO_NO_CATEGORY)
                val recurrences = DemoManagementRepository(repository).recurrences()
                fun repetition(title: String) = recurrences.single { it.title == title }.repetitions.single().description
                assertEquals("Every month on day 12", repetition(DemoSeed.RECURRENCE_PHONE))
                assertEquals("Every week on Friday", repetition(DemoSeed.RECURRENCE_POCKET_MONEY))
                assertEquals("Every month on day 15", repetition(DemoSeed.RECURRENCE_MORTGAGE))
                assets
            }
        }
        assertTrue("Checking account" in english)
        assertEquals("Běžný účet", DemoSeed.CHECKING)
    }

    @Test
    fun `messages of the demo follow the language`() {
        val czech = runBlocking { runCatching { repository().transaction("999999") }.exceptionOrNull() }
        val english = XmlTexts.withLanguage(UiLanguage.EN) {
            runBlocking { runCatching { repository().transaction("999999") }.exceptionOrNull() }
        }
        assertTrue(czech is FireflyException.NotFound)
        assertTrue(english is FireflyException.NotFound)
        assertEquals("Transakce 999999 neexistuje.", czech!!.message)
        assertEquals("Transaction 999999 does not exist.", english!!.message)
    }

    private fun purchase(sourceId: String, description: String) = TransactionDraft(
        type = TransactionType.WITHDRAWAL,
        splits = listOf(
            SplitDraft(
                date = today.atTime(12, 0).atZone(zone).toOffsetDateTime(),
                amount = BigDecimal("12.34"),
                description = description,
                sourceId = sourceId,
                destinationName = description,
            ),
        ),
    )

    @Test
    fun `resetDemoData regenerates the data in the current language`() {
        val repository = repository()
        val management = DemoManagementRepository(repository)
        // A change that the reset throws away, made in Czech.
        val (created, countBefore) = runBlocking {
            val checking = repository.accounts(AccountListType.ASSET).single { it.name == "Běžný účet" }
            assertEquals(listOf("Domácnost", "Spoření"), management.objectGroups().map { it.title })
            val countBefore = repository.transactions(1).total
            repository.createTransaction(purchase(checking.id, "Nákup před přepnutím")) to countBefore
        }

        // The app switches to English and resets the demo; the reset reads the language when it runs.
        XmlTexts.withLanguage(UiLanguage.EN) {
            runBlocking { repository.resetDemoData().join() }
        }

        runBlocking {
            val assets = repository.accounts(AccountListType.ASSET)
            val names = assets.map { it.name }
            assertTrue("Checking account" in names, names.toString())
            assertTrue(names.none { czechLetters.containsMatchIn(it) }, names.toString())
            assertEquals(countBefore, repository.transactions(1).total, "the created transaction is gone")
            assertTrue(allTransactions(repository).none { it.id == created.id })
            assertEquals(listOf("Household", "Savings"), management.objectGroups().map { it.title })

            // Ids continue after the ones given out before the reset.
            val checking = assets.single { it.name == "Checking account" }
            val again = repository.createTransaction(purchase(checking.id, "After the switch"))
            assertTrue(again.id.toInt() > created.id.toInt(), "${again.id} after ${created.id}")
            assertTrue(again.first.journalId.toInt() > created.first.journalId.toInt())

            // And back to Czech (the tests run in Czech).
            assertEquals(UiLanguage.CS, AppTexts.language)
            repository.resetDemoData().join()
            assertTrue(repository.accounts(AccountListType.ASSET).any { it.name == "Běžný účet" })
            assertEquals(countBefore, repository.transactions(1).total)
        }
    }
}
