package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.ai.FireflyChatTools
import cz.vymak.lampyris.data.demo.DemoRuleCatalog
import cz.vymak.lampyris.data.demo.DemoSearch
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The search of the offline mode: the operators of Firefly III, the same ones as the conditions of the rules, over data
 * read from the store.
 */
class LocalSearchTest {

    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val store = MemoryStore()

    @TempDir
    lateinit var directory: File

    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository
    private lateinit var attachments: LocalAttachmentRepository

    private lateinit var bank: Account
    private lateinit var euro: Account
    private lateinit var savings: Account

    /** 1 000 Kč rent in the category Bydlení, budget Domácnost, subscription Nájem. */
    private lateinit var rent: TransactionGroup

    /** Imported: 499.50 Kč, external id "banka-1", tag "jídlo", notes "večeře". */
    private lateinit var dinner: TransactionGroup

    /** 10 € for 250 Kč, no category, with an attachment. */
    private lateinit var trip: TransactionGroup

    /** "Velký nákup": 100 Kč Jídlo and 2 000 Kč Zahrada. */
    private lateinit var shopping: TransactionGroup
    private lateinit var salary: TransactionGroup
    private lateinit var transfer: TransactionGroup

    private fun open() {
        repository = LocalFireflyRepository(store, LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
        attachments = LocalAttachmentRepository(repository, clock)
    }

    private suspend fun account(name: String, currency: String = "CZK", number: String? = null) = management.createAccount(
        AccountDraft(
            name = name,
            type = AccountType.ASSET,
            role = AccountRole.DEFAULT,
            currencyCode = currency,
            accountNumber = number,
        ),
    )

    private suspend fun create(type: TransactionType, vararg splits: SplitDraft, title: String? = null) =
        repository.createTransaction(TransactionDraft(type = type, groupTitle = title, splits = splits.toList(), applyRules = false))

    private fun split(day: String, amount: String, description: String) =
        SplitDraft(date = LocalDate.parse(day).atTime(12, 0).atZone(zone).toOffsetDateTime(), amount = BigDecimal(amount), description = description)

    @BeforeEach
    fun seed() = runBlocking<Unit> {
        open()
        repository.create("CZK")
        bank = account("Banka", number = "123456789/0800")
        euro = account("Cestovní účet", currency = "EUR")
        savings = account("Spořicí účet")
        val budget = management.createBudget(BudgetDraft(name = "Domácnost"))
        val subscription = management.createSubscription(
            SubscriptionDraft(
                name = "Nájem", amountMin = BigDecimal("1000"), amountMax = BigDecimal("1000"),
                date = LocalDate.of(2026, 1, 5), repeatFrequency = RepeatFrequency.MONTHLY,
            ),
        )
        rent = create(
            TransactionType.WITHDRAWAL,
            split("2026-12-05", "1000", "Nájem 12:30").copy(
                sourceId = bank.id, destinationName = "Domov s.r.o.", categoryName = "Bydlení",
                budgetId = budget.id, subscriptionId = subscription.id,
            ),
        )
        dinner = create(
            TransactionType.WITHDRAWAL,
            split("2026-12-10", "499.50", "Kód:123 Restaurace").copy(
                sourceId = bank.id, destinationName = "U Lípy", categoryName = "Jídlo", tags = listOf("jídlo", "venku"),
                notes = "večeře", externalId = "banka-1", reconciled = true,
            ),
        )
        trip = create(
            TransactionType.WITHDRAWAL,
            split("2026-12-11", "250", "Lanovka").copy(
                sourceId = bank.id, destinationName = "Bergbahn", foreignAmount = BigDecimal("10"), foreignCurrencyCode = "EUR",
            ),
        )
        shopping = create(
            TransactionType.WITHDRAWAL,
            split("2026-12-12", "100", "Rohlíky").copy(sourceId = bank.id, destinationName = "Market", categoryName = "Jídlo"),
            split("2026-12-12", "2000", "Sekačka").copy(sourceId = bank.id, destinationName = "Market", categoryName = "Zahrada"),
            title = "Velký nákup",
        )
        salary = create(
            TransactionType.DEPOSIT,
            split("2026-12-01", "30000", "Výplata").copy(sourceName = "Firma", destinationId = bank.id),
        )
        transfer = create(
            TransactionType.TRANSFER,
            split("2026-12-02", "5000", "Spoření - prosinec").copy(sourceId = bank.id, destinationId = savings.id),
        )
        create(
            TransactionType.WITHDRAWAL,
            split("2026-11-30", "20", "Oběd v cizině").copy(sourceId = euro.id, destinationName = "Trattoria", categoryName = "Jídlo"),
        )
        val receipt = File(directory, "receipt.pdf").apply { writeBytes("%PDF-1.4 content".toByteArray()) }
        attachments.upload(trip.first.journalId, receipt, "jizdenka.pdf", "Účtenka")
        open() // everything below reads what was stored
    }

    private suspend fun allPages(load: suspend (Int) -> Page<TransactionGroup>): List<TransactionGroup> {
        val first = load(1)
        return first.items + (2..first.totalPages).flatMap { load(it).items }
    }

    private suspend fun search(query: String): Set<String> =
        allPages { repository.searchTransactions(query, it) }.map { it.id }.toSet()

    private suspend fun allIds(): Set<String> = allPages { repository.transactions(it) }.map { it.id }.toSet()

    private fun ids(vararg groups: TransactionGroup) = groups.map { it.id }.toSet()

    @Test
    fun `amounts include the limit and take a comma, a point and spaces`() = runBlocking<Unit> {
        assertTrue(rent.id in search("amount_more:1000"))
        assertTrue(rent.id in search("amount_less:1000"))
        assertEquals(ids(dinner), search("amount_is:499,50"))
        assertEquals(ids(dinner), search("amount:499.5"))
        assertEquals(ids(rent, shopping, salary, transfer), search("amount_more:\"1 000,00\""))
        assertEquals(search("amount_more:499.50"), search("more:499,50"))
        assertEquals(emptySet<String>(), search("amount_more:abc"), "a value that cannot be read finds nothing")
        assertEquals(emptySet<String>(), search("-amount_more:abc"))
    }

    @Test
    fun `a dash negates an operator, a word and a phrase`() = runBlocking<Unit> {
        val all = allIds()
        val notRent = search("-category_is:Bydlení")
        assertEquals(all - rent.id, notRent, "also what has no category")
        assertEquals(all - rent.id, search("-domov"))
        assertEquals(all - shopping.id, search("-\"velký nákup\""))
        assertEquals(ids(trip, shopping), search("type:withdrawal -bydlení -\"u lípy\" date_after:2026-12-01"))
        assertEquals(search("has_any_category:true"), search("has_no_category:false"), "false is the opposite")
        assertEquals(search("has_no_category:true"), search("-has_no_category:false"))
        // A dash between words is text, not a negation of the next one.
        assertEquals(ids(transfer), search("spoření - prosinec"))
    }

    @Test
    fun `every operator offered to the AI is an operator here`() = runBlocking<Unit> {
        for (name in FireflyChatTools.SEARCH_OPERATORS) {
            assertTrue(name in DemoSearch.OPERATORS, name)
            val term = DemoSearch.parse("$name:1").single()
            assertTrue(term is DemoSearch.Term.Condition, name)
        }
        assertEquals(ids(rent, dinner, trip, shopping), search("source_account_is:Banka type:withdrawal"))
        assertEquals(ids(transfer), search("destination_account_is:\"Spořicí účet\""))
        assertEquals(1, search("account_contains:cestovní").size)
        assertEquals(ids(dinner), search("has_any_tag:true"))
        assertTrue(euro.id.isNotEmpty() && search("currency_is:EUR").isNotEmpty())
        assertFalse(rent.id in search("currency_is:EUR"))
        assertEquals(ids(trip, shopping), search("type:withdrawal has_no_budget:true has_any_tag:false date_after:2026-12-01"))
        assertEquals(ids(transfer), search("transaction_type:transfer"))
    }

    /** From config/search.php of Firefly III v6.7.15, the canonical key first. */
    private val serverAliases = """
        transaction_type: type
        tag_is: tag
        description_is: description
        notes_is: notes_are
        notes_contains: notes_contain notes
        notes_ends: notes_end
        notes_starts: notes_start
        source_account_is: from_account_is
        source_account_contains: source from from_account_contains
        source_account_ends: from_account_ends
        source_account_starts: from_account_starts
        source_account_nr_is: from_account_nr_is
        source_account_nr_contains: from_account_nr_contains
        source_account_nr_ends: from_account_nr_ends
        source_account_nr_starts: from_account_nr_starts
        destination_account_is: to_account_is
        destination_account_contains: destination to to_account_contains
        destination_account_ends: to_account_ends
        destination_account_starts: to_account_starts
        destination_account_nr_is: to_account_nr_is
        destination_account_nr_contains: to_account_nr_contains
        destination_account_nr_ends: to_account_nr_ends
        destination_account_nr_starts: to_account_nr_starts
        category_contains: category
        budget_contains: budget
        bill_contains: bill subscription_contains subscription
        bill_is: subscription_is
        bill_ends: subscription_ends
        bill_starts: subscription_starts
        external_id_contains: external_id
        internal_reference_contains: internal_reference
        external_url_contains: external_url
        has_any_bill: has_any_subscription
        any_notes: has_any_notes has_notes
        any_external_url: has_any_external_url
        has_no_bill: has_no_subscription
        date_on: date date_is on
        date_before: before
        date_after: after
        interest_date_on: interest_date interest_date_is
        book_date_on: book_date book_date_is
        process_date_on: process_date process_date_is
        due_date_on: due_date due_date_is
        payment_date_on: payment_date payment_date_is
        invoice_date_on: invoice_date invoice_date_is
        created_at_on: created_at created_at_is created_on_on created_on
        updated_at_on: updated_at updated_at_is updated_on_on updated_on
        created_at_before: created_on_before
        created_at_after: created_on_after
        updated_at_before: updated_on_before
        updated_at_after: updated_on_after
        amount_is: amount amount_exactly
        amount_less: amount_max less
        amount_more: amount_min more
        foreign_amount_is: foreign_amount
        foreign_amount_less: foreign_amount_max
        foreign_amount_more: foreign_amount_min
        attachment_name_is: attachment attachment_is attachment_name
        attachment_notes_are: attachment_notes
        attachment_notes_contains: attachment_notes_contain
        attachment_notes_starts: attachment_notes_start
        attachment_notes_ends: attachment_notes_end
        any_external_id: has_any_external_id
    """.trimIndent().lines().flatMap { line ->
        val (key, aliases) = line.split(": ")
        aliases.split(' ').map { it to key }
    }.toMap()

    @Test
    fun `the operators are those of the server with its aliases`() {
        val canonical = DemoRuleCatalog.noValueTriggers + DemoRuleCatalog.valueTriggers
        assertEquals(144, canonical.size)
        assertEquals(90, serverAliases.size)
        val own = mapOf("date_from" to "date_after", "date_to" to "date_before")
        assertEquals((canonical.associateWith { it } + serverAliases + own).toSortedMap(), DemoSearch.OPERATORS.toSortedMap())
    }

    @Test
    fun `aliases work in any case and with a space after the colon`() = runBlocking<Unit> {
        assertEquals(search("category_contains:jíd"), search("Category: jíd"))
        assertEquals(ids(dinner, shopping), search("category:jídlo -from:cestovní"))
        assertEquals(ids(rent), search("subscription_is:Nájem"))
        assertEquals(ids(rent), search("budget: \"Domácnost\""))
        assertEquals(ids(dinner), search("ON:2026-12-10"))
        assertEquals(ids(trip, shopping), search("after:2026-12-11 before:2026-12-12"))
        assertEquals(ids(trip, shopping), search("date_from:2026-12-11 date_to:2026-12-12"))
        assertEquals(ids(dinner), search("has_notes:true"))
    }

    private fun samples(type: String): List<String> = when {
        type in DemoRuleCatalog.noValueTriggers -> listOf("true")
        type == "transaction_type" -> listOf("withdrawal", "deposit", "transfer", "opening balance")
        type.endsWith("currency_is") -> listOf("CZK", "EUR")
        type == "id" || type.endsWith("account_id") || type == "journal_id" || type == "recurrence_id" -> listOf("1", "2", "3")
        "amount" in type && !type.startsWith("has") || "_balance_" in type -> listOf("10", "499.50", "1000")
        type.endsWith("_on") || type.endsWith("_before") || type.endsWith("_after") -> listOf("2026-12-10", "2026-12-20")
        else -> listOf(
            "Banka", "Spořicí účet", "Domov s.r.o.", "a", "Jídlo", "Domácnost", "Nájem", "banka-1", "venku", "večeře",
            "Velký nákup", "Lanovka", "jizdenka.pdf", "123456789/0800",
        )
    }

    @Test
    fun `a search and a rule with the same condition find the same transactions`() = runBlocking<Unit> {
        val group = management.createRuleGroup(RuleGroupDraft(title = "Test"))
        val from = LocalDate.of(2020, 1, 1)
        val to = LocalDate.of(2030, 1, 1)
        val silent = sortedSetOf<String>()
        for (type in DemoRuleCatalog.noValueTriggers + DemoRuleCatalog.valueTriggers) {
            var found = false
            for (value in samples(type)) for (negated in listOf(false, true)) {
                val rule = management.createRule(
                    RuleDraft(
                        groupId = group.id, title = "$type $value", moment = RuleTriggerMoment.MANUAL,
                        triggers = listOf(RuleTrigger(type, value, prohibited = negated)),
                        actions = listOf(RuleAction("add_tag", "x")),
                    ),
                )
                val query = "${if (negated) "-" else ""}$type:\"$value\""
                val expected = management.testRule(rule.id, from, to).map { it.id }.toSet()
                assertEquals(expected, search(query), query)
                if (!negated && expected.isNotEmpty()) found = true
                management.deleteRule(rule.id)
            }
            if (!found) silent += type
        }
        // What the app never writes, or this data does not have. Everything else must have found something above.
        val without = listOf(
            "sepa_ct_is", "recurrence_id", "any_external_url", "source_is_cash", "destination_is_cash", "account_is_cash",
        )
        val withoutPrefix = listOf(
            "internal_reference_", "external_url_", "interest_date_", "book_date_", "process_date_", "due_date_",
            "payment_date_", "invoice_date_", "created_at_", "updated_at_", "attachment_notes_", "destination_account_nr_",
            "source_balance_", "destination_balance_",
        )
        assertEquals(emptyList<String>(), silent.filter { key -> key !in without && withoutPrefix.none { key.startsWith(it) } })
    }

    @Test
    fun `terms that fit two different splits do not find their transaction`() = runBlocking<Unit> {
        assertEquals(ids(shopping), search("category_is:Zahrada amount_is:2000"))
        assertEquals(emptySet<String>(), search("category_is:Zahrada amount_is:100"))
        assertEquals(emptySet<String>(), search("rohlíky sekačka"))
        assertEquals(ids(shopping), search("\"velký nákup\" sekačka"), "the title belongs to every split")
    }

    @Test
    fun `the external id and the attachments can be searched`() = runBlocking<Unit> {
        assertEquals(ids(dinner), search("external_id_is:banka-1"))
        assertEquals(ids(dinner), search("any_external_id:true"))
        assertFalse(dinner.id in search("no_external_id:true"))
        assertEquals(ids(trip), search("attachment_name_contains:jizdenka"))
        assertEquals(ids(trip), search("has_attachments:true"))
    }

    @Test
    fun `conditions on the external id tell imported payments from those entered by hand`() = runBlocking<Unit> {
        val other = create(
            TransactionType.WITHDRAWAL,
            split("2026-12-13", "7", "Druhá banka").copy(sourceId = bank.id, destinationName = "Kiosek", externalId = "Jinde-9"),
        )
        open()
        val all = allIds()
        val imported = ids(dinner, other)
        assertEquals(imported, search("any_external_id:true"))
        assertEquals(all - imported, search("-any_external_id:true"))
        assertEquals(all - imported, search("no_external_id:true"))
        assertEquals(imported, search("-no_external_id:true"))
        assertEquals(ids(dinner), search("external_id_starts:BANKA"))
        assertEquals(ids(other), search("-external_id_starts:banka"), "only what has another id")
        assertEquals(ids(dinner), search("external_id_is:banka-1"))
        assertEquals(emptySet<String>(), search("external_id_is:Banka-1"), "compared exactly")
        assertEquals(emptySet<String>(), search("-internal_reference_contains:x"), "nothing here has a reference")
        assertEquals(emptySet<String>(), search("-external_url_contains:x"))

        // The rule of the gap: it must not touch the imported ones.
        val group = management.createRuleGroup(RuleGroupDraft(title = "Test"))
        val rule = management.createRule(
            RuleDraft(
                groupId = group.id, title = "Ručně", moment = RuleTriggerMoment.MANUAL,
                triggers = listOf(RuleTrigger("no_external_id", "true"), RuleTrigger("transaction_type", "withdrawal")),
                actions = listOf(RuleAction("add_tag", "ručně")),
            ),
        )
        management.applyRule(rule.id, LocalDate.of(2026, 12, 1), today)
        open()
        assertEquals(ids(rent, trip, shopping), search("tag_is:ručně"))
    }

    @Test
    fun `a description condition also sees the title of the whole transaction`() = runBlocking<Unit> {
        assertEquals(ids(shopping), search("description_contains:\"velký nákup\""))
        assertEquals(ids(shopping), search("description_starts:velk"))
        assertEquals(ids(shopping), search("description_is:\"Velký nákup\""))
        assertEquals(emptySet<String>(), search("description_is:\"velký nákup\""), "compared exactly")
        assertEquals(allIds() - shopping.id, search("-description_contains:\"velký nákup\""))
        assertEquals(ids(shopping), search("description_is:Rohlíky"))
        // The splits have the other description each, so the transaction is still found by the one that does not fit.
        assertTrue(shopping.id in search("-description_is:Rohlíky"))
    }

    @Test
    fun `a condition on the name of an attachment needs one, also when it is negated`() = runBlocking<Unit> {
        assertEquals(ids(trip), search("attachment_name_is:jizdenka.pdf"))
        assertEquals(ids(trip), search("attachment:Účtenka"), "by its title")
        assertEquals(emptySet<String>(), search("attachment_name_ends:.png"))
        assertEquals(ids(trip), search("-attachment_name_ends:.png"))
        assertEquals(emptySet<String>(), search("-attachment_name_ends:.pdf"))
        attachments.delete(attachments.transactionAttachments(trip.id).single().id)
        open()
        assertEquals(emptySet<String>(), search("-attachment_name_ends:.png"))
        assertEquals(emptySet<String>(), search("has_attachments:true"))
    }

    @Test
    fun `text with a colon that is no operator is text`() = runBlocking<Unit> {
        assertEquals(ids(rent), search("12:30"))
        assertEquals(ids(dinner), search("kód:123"))
        assertEquals(ids(dinner), search("Kód:\"123 rest\""))
        assertEquals(emptySet<String>(), search("\"category_is:Jídlo\""), "a quoted operator is a phrase")
        assertEquals(emptySet<String>(), search("category_is:"), "nothing after the colon yet")
        assertEquals(allIds(), search("-kód:999"))
        for (blank in listOf("", "   ", "\"\"", "\"")) {
            val page = repository.searchTransactions(blank, 1)
            assertEquals(0 to 0, page.total to page.items.size, "'$blank'")
        }
    }

    @Test
    fun `what the AI chat refuses cannot be spelled as an operator`() {
        // The chat finds operators as letters right before a colon; anything else must not be one here either.
        for (query in listOf("notes\"\":pin", "\"notes\":pin", "\"notes:pin\"", "notes :pin")) {
            assertTrue(DemoSearch.parse(query).none { it is DemoSearch.Term.Condition }, query)
        }
        for (query in listOf("notes:pin", "--notes:pin", "NOTES: pin")) {
            assertTrue(DemoSearch.parse(query).single() is DemoSearch.Term.Condition, query)
        }
    }

    @Test
    fun `stays quick with 15 000 transactions`() = runBlocking<Unit> {
        repository.writeLedger { _ ->
            repeat(15_000) { i ->
                createGroup(
                    TransactionDraft(
                        type = TransactionType.WITHDRAWAL,
                        splits = listOf(
                            split("2026-12-20", "${i % 900 + 1}", "Nákup $i").copy(
                                date = today.minusDays(i / 4L).atTime(12, 0).atZone(zone).toOffsetDateTime(),
                                sourceId = bank.id, destinationName = "Obchod ${i % 500}", categoryName = "K${i % 30}",
                            ),
                        ),
                    ),
                )
            }
        }
        repository.searchTransactions("x", 1) // the derived data
        for (query in listOf("nákup obchod -k7", "category_is:K3 amount_more:100 date_after:2025-01-01 obchod", "-account_nr_is:1")) {
            val start = System.nanoTime()
            repository.searchTransactions(query, 1)
            val millis = (System.nanoTime() - start) / 1_000_000
            println("search among 15 000 transactions: $query $millis ms")
            assertTrue(millis < 2_000, "$query took $millis ms")
        }
    }
}
