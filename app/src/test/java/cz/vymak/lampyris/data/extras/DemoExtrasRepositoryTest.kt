package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoSeed
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.StringReader
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

class DemoExtrasRepositoryTest {

    @TempDir
    lateinit var dir: File

    private val zone: ZoneId = ZoneId.of("Europe/Prague")
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), zone)
    private val today: LocalDate = LocalDate.of(2026, 12, 10)

    /** A day without any generated sample transaction. */
    private val emptyDay: LocalDate = today.plusYears(2)

    private val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
    private val extras = DemoExtrasRepository(demo)

    private fun at(date: LocalDate, hour: Int): OffsetDateTime = date.atTime(hour, 0).atZone(zone).toOffsetDateTime()

    private suspend fun accountId(name: String): String = demo.accounts(AccountListType.ASSET).single { it.name == name }.id

    private suspend fun create(type: TransactionType, vararg splits: SplitDraft, title: String? = null): TransactionGroup =
        demo.createTransaction(TransactionDraft(type = type, groupTitle = title, splits = splits.toList(), applyRules = false))

    private suspend fun withdrawal(
        date: OffsetDateTime,
        amount: String,
        description: String,
        destination: String,
        tags: List<String> = emptyList(),
        source: String = DemoSeed.CHECKING,
        notes: String? = null,
    ): TransactionGroup = create(
        TransactionType.WITHDRAWAL,
        SplitDraft(
            date = date, amount = BigDecimal(amount), description = description, sourceId = accountId(source),
            destinationName = destination, tags = tags, notes = notes,
        ),
    )

    private suspend fun deposit(date: OffsetDateTime, amount: String, description: String, source: String): TransactionGroup =
        create(
            TransactionType.DEPOSIT,
            SplitDraft(date = date, amount = BigDecimal(amount), description = description, sourceName = source, destinationId = accountId(DemoSeed.CHECKING)),
        )

    private suspend inline fun <reified T : Throwable> expectThrows(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("Expected ${T::class.java.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}, nothing was thrown")
    }

    private fun NamedAmount.short(): String = "${id?.let { "#" } ?: "-"}$name:${amount.toPlainString()} ${currency.code}"

    // ------------------------------------------------------------------------------------------------- links

    @Test
    fun `the seeded link types of Firefly III, sorted by name and not editable`() = runBlocking<Unit> {
        val types = extras.linkTypes()
        assertEquals(listOf("Paid", "Refund", "Reimbursement", "Related"), types.map { it.name })
        assertTrue(types.none { it.editable })
        val refund = types.single { it.name == "Refund" }
        assertEquals("(partially) refunds", refund.outward)
        assertEquals("is (partially) refunded by", refund.inward)
    }

    @Test
    fun `links join journals, one per pair in either direction, and can be deleted`() = runBlocking<Unit> {
        val purchase = withdrawal(at(today, 10), "1299", "Sluchátka", "Elektro shop")
        val refund = deposit(at(today, 12), "1299", "Vratka sluchátek", "Elektro shop vratky")
        val other = withdrawal(at(today, 13), "10", "Jiný nákup", "Elektro shop")
        val w = purchase.first.journalId
        val d = refund.first.journalId
        // Both flows, as the app merges them: a link is announced once.
        val changes = AtomicInteger()
        val job = launch(Dispatchers.Unconfined) { merge(demo.changes, extras.changes).collect { changes.incrementAndGet() } }

        val link = extras.createLink("2", d, w, "  reklamace \n")
        assertEquals(1, changes.get())
        assertEquals("2", link.linkTypeId)
        assertEquals(d, link.inwardJournalId)
        assertEquals(w, link.outwardJournalId)
        assertEquals("reklamace", link.notes)
        assertEquals(listOf(link), extras.linksOfJournal(w))
        assertEquals(listOf(link), extras.linksOfJournal(" $d "))
        assertTrue(extras.linksOfJournal(other.first.journalId).isEmpty())

        val reversed = expectThrows<FireflyException.Validation> { extras.createLink("1", w, d) }
        assertEquals(ExtrasRules.ALREADY_LINKED, reversed.message, "any type, either direction")
        val self = expectThrows<FireflyException.Validation> { extras.createLink("2", w, w) }
        assertEquals(ExtrasRules.SAME_JOURNAL, self.message)
        val missing = expectThrows<FireflyException.Validation> { extras.createLink("2", w, "999999") }
        assertEquals(listOf(ExtrasRules.UNKNOWN_JOURNAL), missing.fieldErrors["outward_id"])
        val type = expectThrows<FireflyException.Validation> { extras.createLink("9", w, other.first.journalId) }
        assertEquals(ExtrasRules.UNKNOWN_LINK_TYPE, type.message)
        assertEquals(1, changes.get(), "failed writes emit nothing")

        assertEquals(purchase, extras.groupOfJournal(w))
        expectThrows<FireflyException.NotFound> { extras.groupOfJournal("999999") }
        expectThrows<FireflyException.NotFound> { extras.linksOfJournal("999999") }

        extras.deleteLink(link.id)
        assertEquals(2, changes.get())
        assertTrue(extras.linksOfJournal(w).isEmpty())
        expectThrows<FireflyException.NotFound> { extras.deleteLink(link.id) }
        val again = extras.createLink("1", w, d)
        assertNotEquals(link.id, again.id)
        job.cancel()
    }

    @Test
    fun `the group of a split's journal is the whole group and links of a deleted transaction disappear`() = runBlocking<Unit> {
        val checking = accountId(DemoSeed.CHECKING)
        val split = create(
            TransactionType.WITHDRAWAL,
            SplitDraft(date = at(today, 9), amount = BigDecimal("100"), description = "Potraviny", sourceId = checking, destinationName = "Market"),
            SplitDraft(date = at(today, 9), amount = BigDecimal("40"), description = "Drogerie", sourceId = checking, destinationName = "Market"),
            title = "Velký nákup",
        )
        val second = split.splits[1].journalId
        assertEquals(split, extras.groupOfJournal(second))

        val refund = deposit(at(today, 15), "40", "Vratka drogerie", "Market vratky")
        extras.createLink("2", refund.first.journalId, second)
        assertEquals(1, extras.linksOfJournal(second).size)

        demo.deleteTransaction(refund.id)
        assertTrue(extras.linksOfJournal(second).isEmpty(), "deleted together with the journal, like on the server")
        expectThrows<FireflyException.NotFound> { extras.linksOfJournal(refund.first.journalId) }
    }

    // ------------------------------------------------------------------------------------------------- insights

    @Test
    fun `insight charts follow the server's rules per currency`() = runBlocking<Unit> {
        withdrawal(at(emptyDay, 10), "100", "Nákup A", "Testovací obchod A", tags = listOf("ext-b", "ext-a", "EXT-A"))
        withdrawal(at(emptyDay, 11), "50", "Nákup B", "Testovací obchod B")
        withdrawal(at(emptyDay, 12), "20", "Nákup v eurech", "Testovací obchod A", source = DemoSeed.EUR_ACCOUNT)
        deposit(at(emptyDay, 8), "1000", "Výplata", "Testovací firma")
        create(
            TransactionType.TRANSFER,
            SplitDraft(
                date = at(emptyDay, 9), amount = BigDecimal("500"), description = "Spoření",
                sourceId = accountId(DemoSeed.CHECKING), destinationId = accountId(DemoSeed.SAVINGS),
            ),
        )

        assertEquals(
            listOf("#Testovací obchod A:100.00 CZK", "#Testovací obchod B:50.00 CZK", "#Testovací obchod A:20.00 EUR"),
            extras.expensesByCounterparty(emptyDay, emptyDay).map { it.short() },
        )
        assertEquals(
            listOf("#ext-a:100.00 CZK", "#ext-b:100.00 CZK", "-Bez štítku:50.00 CZK", "-Bez štítku:20.00 EUR"),
            extras.expensesByTag(emptyDay, emptyDay).map { it.short() },
        )
        assertEquals(listOf("#Testovací firma:1000.00 CZK"), extras.incomeByRevenue(emptyDay, emptyDay).map { it.short() })
        assertTrue(extras.expensesByCounterparty(emptyDay.plusDays(1), emptyDay.plusDays(1)).isEmpty())
        val counterparty = extras.expensesByCounterparty(emptyDay, emptyDay).first()
        assertEquals(demo.accounts(AccountListType.EXPENSE).single { it.name == "Testovací obchod A" }.id, counterparty.id)
    }

    @Test
    fun `insights of the sample data are positive, sorted and add up to the withdrawals`() = runBlocking<Unit> {
        val start = today.withDayOfMonth(1)
        val rows = extras.expensesByCounterparty(start, today)
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.all { it.amount.signum() > 0 })
        val czk = rows.filter { it.currency.code == "CZK" }
        assertEquals(czk.sortedByDescending { it.amount }.map { it.amount }, czk.map { it.amount })
        val withdrawals = buildList {
            var page = 1
            while (true) {
                val current = demo.transactions(page, start = start, end = today)
                addAll(current.items)
                if (!current.hasMore) break
                page++
            }
        }.flatMap { it.splits }.filter { it.type == TransactionType.WITHDRAWAL && it.currency.code == "CZK" }
        assertEquals(
            0,
            withdrawals.fold(BigDecimal.ZERO) { sum, split -> sum + split.amount }.compareTo(czk.fold(BigDecimal.ZERO) { sum, row -> sum + row.amount }),
        )
        assertTrue(extras.expensesByTag(start, today).any { it.id == null && it.name == ExtrasRules.NO_TAG_NAME })
    }

    // ------------------------------------------------------------------------------------------------- export

    @Test
    fun `the CSV export has the server's columns, order, signs and escaping`() = runBlocking<Unit> {
        val purchase = withdrawal(at(emptyDay, 10), "100", "-sleva, akce", "Testovací obchod A", tags = listOf("ext-a", "ext-b"), notes = "dva\nřádky")
        val later = withdrawal(at(emptyDay, 12), "50", "Nákup B", "Testovací obchod B")
        val euro = withdrawal(at(emptyDay, 11), "20", "Nákup v eurech", "Testovací obchod A", source = DemoSeed.EUR_ACCOUNT)
        val salary = deposit(at(emptyDay, 8), "1000", "Výplata", "Testovací firma")
        val target = File(dir, "export.csv")

        extras.exportTransactionsCsv(emptyDay, emptyDay, target)

        val text = target.readText(Charsets.UTF_8)
        assertFalse(text.startsWith("\uFEFF"), "no BOM, like the server")
        val reader = CsvRecordReader(StringReader(text))
        assertEquals(ExportCsv.TRANSACTION_COLUMNS, reader.next()!!.fields)
        val rows = generateSequence { reader.next() }.map { record ->
            assertEquals(ExportCsv.TRANSACTION_COLUMNS.size, record.fields.size)
            ExportCsv.TRANSACTION_COLUMNS.zip(record.fields).toMap()
        }.toList()

        assertEquals(listOf(later, euro, purchase, salary).map { it.id }, rows.map { it.getValue("group_id") }, "newest first")
        assertEquals(listOf(later, euro, purchase, salary).map { it.first.journalId }, rows.map { it.getValue("journal_id") })
        val first = rows[2]
        assertEquals("Withdrawal", first.getValue("type"))
        assertEquals("'-100.00", first.getValue("amount"), "negative and formula-escaped")
        assertEquals("'-sleva, akce", first.getValue("description"))
        assertEquals("ext-a,ext-b", first.getValue("tags"))
        assertEquals("dva\nřádky", first.getValue("notes"))
        assertEquals("CZK", first.getValue("primary_currency_code"))
        assertEquals("${emptyDay}T10:00:00+01:00", first.getValue("date"))
        assertEquals("Testovací obchod A", first.getValue("destination_name"))
        assertEquals("Expense account", first.getValue("destination_type"))
        assertEquals("Asset account", first.getValue("source_type"))
        assertEquals("", first.getValue("recurrence_date"))
        assertEquals("EUR", rows[1].getValue("currency_code"))
        assertEquals("'-20.00", rows[1].getValue("amount"))
        assertEquals("'-487.00", rows[1].getValue("pc_amount"), "at the demo rate")
        assertEquals("Deposit", rows[3].getValue("type"))
        assertEquals("1000.00", rows[3].getValue("amount"), "deposits are positive")

        val empty = File(dir, "empty.csv")
        extras.exportTransactionsCsv(emptyDay.plusDays(2), emptyDay.plusDays(1), empty)
        assertEquals(ExportCsv.headerLine(), empty.readText(), "only the header, like the server")
    }
}
