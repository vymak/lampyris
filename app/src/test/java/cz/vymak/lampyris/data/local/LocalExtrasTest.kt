package cz.vymak.lampyris.data.local

import android.content.res.Resources
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoSeed
import cz.vymak.lampyris.data.extras.CsvRecordReader
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.extras.ExportCsv
import cz.vymak.lampyris.data.extras.ExtrasRules
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.export.exportErrorText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** Links between transactions and the CSV export of the offline mode. */
class LocalExtrasTest {

    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val store = MemoryStore()

    @TempDir
    lateinit var directory: File

    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository
    private lateinit var extras: DemoExtrasRepository

    @BeforeEach
    fun restart() {
        repository = LocalFireflyRepository(store, LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
        extras = DemoExtrasRepository(repository)
    }

    private suspend fun account(name: String, currency: String = "CZK", opening: String? = null, day: LocalDate = LocalDate.of(2026, 1, 1)) =
        management.createAccount(
            AccountDraft(
                name = name, type = AccountType.ASSET, role = AccountRole.DEFAULT, currencyCode = currency,
                openingBalance = opening?.let { BigDecimal(it) }, openingBalanceDate = day.takeIf { opening != null },
            ),
        )

    private fun split(amount: String, description: String, day: LocalDate = today) =
        SplitDraft(date = day.atTime(12, 0).atZone(zone).toOffsetDateTime(), amount = BigDecimal(amount), description = description)

    private suspend fun create(type: TransactionType, vararg splits: SplitDraft, title: String? = null): TransactionGroup =
        repository.createTransaction(TransactionDraft(type = type, groupTitle = title, splits = splits.toList(), applyRules = false))

    private suspend fun expense(from: Account, amount: String, description: String = "Nákup"): TransactionGroup =
        create(TransactionType.WITHDRAWAL, split(amount, description).copy(sourceId = from.id, destinationName = "Obchod"))

    // ------------------------------------------------------------------------------------------------- links

    @Test
    fun `a link with a note survives a restart and a backup`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val first = expense(bank, "10")
        val second = expense(bank, "20")
        val link = extras.createLink("3", first.first.journalId, second.first.journalId, "  splátka\n2. část ")
        assertEquals("splátka\n2. část", link.notes)
        restart()
        assertEquals(listOf(link), extras.linksOfJournal(second.first.journalId))

        val out = ByteArrayOutputStream()
        repository.exportBackup(out, "dlouhé heslo")
        val other = LocalFireflyRepository(MemoryStore(), LocalFiles(File(directory, "other")), clock)
        other.restore(out.toByteArray().inputStream(), "dlouhé heslo")
        assertEquals(listOf(link), DemoExtrasRepository(other).linksOfJournal(first.first.journalId))
    }

    @Test
    fun `one link per pair, whatever its direction and type, also after a restart`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val a = expense(bank, "10").first.journalId
        val split = create(
            TransactionType.WITHDRAWAL,
            split("1", "Rohlíky").copy(sourceId = bank.id, destinationName = "Obchod"),
            split("2", "Máslo").copy(sourceId = bank.id, destinationName = "Obchod"),
            title = "Nákup",
        )
        extras.createLink("1", a, split.splits[0].journalId)
        restart()
        for ((type, inward, outward) in listOf(
            Triple("1", a, split.splits[0].journalId),
            Triple("1", split.splits[0].journalId, a),
            Triple("2", a, split.splits[0].journalId),
        )) {
            val error = assertThrows(FireflyException.Validation::class.java) { runBlocking { extras.createLink(type, inward, outward) } }
            assertEquals(ExtrasRules.ALREADY_LINKED, error.message)
        }
        // Splits are linked, not whole transactions: two of one transaction can be, one with itself cannot.
        val inside = extras.createLink("1", split.splits[0].journalId, split.splits[1].journalId)
        assertEquals(listOf(inside), extras.linksOfJournal(split.splits[1].journalId))
        val self = assertThrows(FireflyException.Validation::class.java) { runBlocking { extras.createLink("1", a, a) } }
        assertEquals(ExtrasRules.SAME_JOURNAL, self.message)

        // An id is not given twice, not even after its link is gone.
        extras.deleteLink(inside.id)
        restart()
        val again = extras.createLink("1", split.splits[0].journalId, split.splits[1].journalId)
        assertTrue(again.id.toInt() > inside.id.toInt(), "${again.id} after ${inside.id}")
    }

    @Test
    fun `a link goes with either of its transactions, a split or their account`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val cash = account("Peněženka")
        val kept = expense(bank, "10").first.journalId
        suspend fun links(): List<TransactionLink> {
            restart()
            return extras.linksOfJournal(kept)
        }

        val deleted = expense(bank, "20")
        extras.createLink("1", kept, deleted.first.journalId)
        assertEquals(1, links().size)
        repository.deleteTransaction(deleted.id)
        assertEquals(0, links().size)

        val group = create(
            TransactionType.WITHDRAWAL,
            split("1", "Rohlíky").copy(sourceId = bank.id, destinationName = "Obchod"),
            split("2", "Máslo").copy(sourceId = bank.id, destinationName = "Obchod"),
            title = "Nákup",
        )
        extras.createLink("1", group.splits[1].journalId, kept)
        assertEquals(1, links().size)
        repository.updateTransaction(
            group.id,
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    split("1", "Rohlíky").copy(journalId = group.splits[0].journalId, sourceId = bank.id, destinationName = "Obchod"),
                ),
            ),
        )
        assertEquals(0, links().size)

        extras.createLink("1", expense(cash, "5").first.journalId, kept)
        assertEquals(1, links().size)
        management.deleteAccount(cash.id)
        assertEquals(0, links().size)
        assertTrue(store.rows.keys.none { it.kind == RecordKind.LINK })
    }

    @Test
    fun `a write of a link is announced once, a failed one is reported and not kept`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val a = expense(bank, "10").first.journalId
        val b = expense(bank, "20").first.journalId
        val changes = AtomicInteger()
        // Merged like in AppContainer.
        val job = launch(Dispatchers.Unconfined) { merge(repository.changes, extras.changes).collect { changes.incrementAndGet() } }

        store.failWrites = true
        val error = assertThrows(FireflyException.LocalData::class.java) { runBlocking { extras.createLink("1", a, b) } }
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, error.reason)
        assertTrue(extras.linksOfJournal(a).isEmpty())
        assertEquals(0, changes.get())

        store.failWrites = false
        val link = extras.createLink("1", a, b)
        assertEquals(1, changes.get())
        extras.deleteLink(link.id)
        assertEquals(2, changes.get())
        job.cancel()
    }

    @Test
    fun `the demo's links outlive a change of the language only with their transactions`() = runBlocking<Unit> {
        val demo = DemoFireflyRepository(clock = clock, latencyMs = 0)
        val links = DemoExtrasRepository(demo)
        val seeded = demo.transactions(1).items.take(2).map { it.first.journalId }
        val bank = demo.accounts(AccountListType.ASSET).single { it.name == DemoSeed.CHECKING }
        val own = demo.createTransaction(
            TransactionDraft(TransactionType.WITHDRAWAL, splits = listOf(split("5", "Káva").copy(sourceId = bank.id, destinationName = "Kavárna"))),
        )
        val kept = links.createLink("1", seeded[0], seeded[1])
        links.createLink("1", seeded[0], own.first.journalId)
        demo.resetDemoData().join()
        assertEquals(listOf(kept), links.linksOfJournal(seeded[0]))
        assertEquals(listOf(kept), demo.readLedger { this.links.toList() })
    }

    // ------------------------------------------------------------------------------------------------- export

    private suspend fun export(from: LocalDate, to: LocalDate): List<Map<String, String>> {
        val target = File(directory, "export.csv")
        extras.exportTransactionsCsv(from, to, target)
        val reader = CsvRecordReader(StringReader(target.readText(Charsets.UTF_8)))
        assertEquals(ExportCsv.TRANSACTION_COLUMNS, reader.next()!!.fields)
        return generateSequence { reader.next() }
            .map { ExportCsv.TRANSACTION_COLUMNS.zip(it.fields.map(ExportCsv::unescapeFormula)).toMap() }.toList()
    }

    /** What the rows say happened on the account [name] in [currency], by the direction of their accounts. */
    private fun List<Map<String, String>>.balanceOf(name: String, currency: String): BigDecimal = fold(BigDecimal.ZERO) { sum, row ->
        val column = if (row.getValue("currency_code") == currency) "amount" else "foreign_amount"
        val amount = { BigDecimal(row.getValue(column)).abs() }
        sum + (if (row["destination_name"] == name) amount() else BigDecimal.ZERO) -
            (if (row["source_name"] == name) amount() else BigDecimal.ZERO)
    }

    private fun assertMoney(expected: BigDecimal, actual: BigDecimal, message: String) =
        assertEquals(0, expected.compareTo(actual), "$message: expected $expected, was $actual")

    @Test
    fun `a payment from an account in euros is no income or expense in koruna`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        val euro = account("Euro", opening = "2000", currency = "EUR")
        expense(bank, "1000")
        fun inKoruna(amount: String, koruna: String, description: String) =
            split(amount, description).copy(foreignAmount = BigDecimal(koruna), foreignCurrencyCode = "CZK")
        create(TransactionType.WITHDRAWAL, inKoruna("100", "2500", "Hotel").copy(sourceId = euro.id, destinationName = "Hotel"))
        create(TransactionType.DEPOSIT, inKoruna("1000", "25000", "Faktura").copy(sourceName = "Odběratel", destinationId = euro.id))

        fun List<NamedAmount>.sums() = groupBy { it.currency.code }.mapValues { (_, rows) -> rows.sumOf { it.amount }.toInt() }
        val (start, end) = LocalDate.of(2000, 1, 1) to LocalDate.of(2030, 1, 1)
        assertEquals(mapOf("CZK" to 1000, "EUR" to 100), extras.expensesByCounterparty(start, end).sums())
        assertEquals(mapOf("EUR" to 1000), extras.incomeByRevenue(start, end).sums())
        assertEquals(mapOf("CZK" to 1000, "EUR" to 100), repository.expensesByCategory(start, end).sums())
        val without = repository.withoutCategory(start, end)
        assertEquals(listOf("CZK 1000", "EUR 100") to listOf("EUR 1000"), listOf(without.spent, without.earned).map { list -> list.map { "${it.currency.code} ${it.amount.toInt()}" } }.let { (spent, earned) -> spent to earned })
    }

    @Test
    fun `the exported rows of an account add up to its balance`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka", opening = "50000")
        val card = account("Kreditka", opening = "-1200.50")
        val euro = account("Eura", currency = "EUR", opening = "300")
        account("Prázdný")
        val loan = management.createAccount(
            AccountDraft(
                name = "Hypotéka", type = AccountType.LIABILITY, liabilityType = LiabilityType.MORTGAGE,
                liabilityDirection = LiabilityDirection.DEBIT, interest = BigDecimal("4"),
                interestPeriod = InterestPeriod.MONTHLY,
                openingBalance = BigDecimal("1000000"), openingBalanceDate = LocalDate.of(2026, 2, 1),
            ),
        )
        expense(bank, "250.50")
        expense(card, "99")
        create(TransactionType.DEPOSIT, split("30000", "Výplata").copy(sourceName = "Firma", destinationId = bank.id))
        create(TransactionType.TRANSFER, split("1200.50", "Splátka karty").copy(sourceId = bank.id, destinationId = card.id))
        create(
            TransactionType.TRANSFER,
            split("2500", "Směna").copy(
                sourceId = bank.id, destinationId = euro.id, foreignAmount = BigDecimal("100"), foreignCurrencyCode = "EUR",
            ),
        )
        create(TransactionType.WITHDRAWAL, split("8000", "Splátka hypotéky").copy(sourceId = bank.id, destinationId = loan.id))
        restart()

        val rows = export(LocalDate.of(2000, 1, 1), LocalDate.of(2030, 1, 1))
        for (account in listOf(bank, card, euro, loan)) {
            assertMoney(
                repository.account(account.id).balance,
                rows.balanceOf(account.name, account.currency.code),
                account.name,
            )
        }
        assertEquals(4, rows.count { it["type"] == "Opening balance" }, "none for an account without an opening balance")
    }

    @Test
    fun `an opening balance is signed and dated like on the server`() = runBlocking<Unit> {
        repository.create("CZK")
        account("Banka", opening = "50000", day = LocalDate.of(2026, 1, 1))
        account("Kreditka", opening = "-1200.50", day = LocalDate.of(2026, 3, 5))
        management.createAccount(
            AccountDraft(
                name = "Půjčka", type = AccountType.LIABILITY, liabilityType = LiabilityType.LOAN,
                liabilityDirection = LiabilityDirection.DEBIT, interest = BigDecimal("4"),
                interestPeriod = InterestPeriod.MONTHLY,
                openingBalance = BigDecimal("700"), openingBalanceDate = LocalDate.of(2026, 4, 1),
            ),
        )
        restart()

        val rows = export(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf("Opening balance"), rows.map { it.getValue("type") }.distinct())
        val positive = rows.single { it["destination_name"] == "Banka" }
        assertEquals("50000.00", positive["amount"])
        assertEquals("2026-01-01", positive.getValue("date").take(10))
        assertEquals("Initial balance account", positive["source_type"])
        val negative = rows.single { it["source_name"] == "Kreditka" }
        assertEquals("-1200.50", negative["amount"], "taken from an asset account")
        assertEquals("700.00", rows.single { it["source_name"] == "Půjčka" }["amount"], "a liability stays positive")

        val spring = export(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 31))
        assertEquals(listOf("Kreditka"), spring.map { it["source_name"] }, "only what is dated in the period")
    }

    @Test
    fun `an imported payment is exported with its external id`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        create(
            TransactionType.WITHDRAWAL,
            split("10", "Platba").copy(sourceId = bank.id, destinationName = "Obchod", externalId = "banka-2026-0001"),
        )
        expense(bank, "20")
        restart()
        val rows = export(today, today).associateBy { it.getValue("amount") }
        assertEquals("banka-2026-0001", rows.getValue("-10.00")["external_id"])
        assertEquals("", rows.getValue("-20.00")["external_id"])
    }

    @Test
    fun `the export has the times of entering and of the last change`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = account("Banka")
        val payment = create(
            TransactionType.WITHDRAWAL,
            split("10", "Platba", day = today.minusDays(9)).copy(sourceId = bank.id, destinationName = "Obchod"),
        )
        // The same data two days later.
        repository = LocalFireflyRepository(
            store, LocalFiles(File(directory, "files")), Clock.offset(clock, Duration.ofDays(2)),
        )
        extras = DemoExtrasRepository(repository)
        repository.updateTransaction(
            payment.id,
            TransactionDraft(
                TransactionType.WITHDRAWAL,
                splits = listOf(
                    split("11", "Platba", day = today.minusDays(9))
                        .copy(journalId = payment.first.journalId, sourceId = bank.id, destinationName = "Obchod"),
                ),
            ),
        )
        val row = export(today.minusDays(9), today).single()
        assertEquals("2026-12-11", row.getValue("date").take(10))
        assertEquals("2026-12-20T11:00:00+01:00", row["created_at"])
        assertEquals("2026-12-22T11:00:00+01:00", row["updated_at"])
    }

    @Test
    fun `an export that cannot be written is no network error`() = runBlocking<Unit> {
        repository.create("CZK")
        val file = File(directory, "file").apply { writeText("not a directory") }
        val error = assertThrows(IOException::class.java) {
            runBlocking { extras.exportTransactionsCsv(today, today, File(file, "export.csv")) }
        }
        @Suppress("DEPRECATION")
        val resources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "#$id"
        }
        assertEquals("#${R.string.export_error_file}", exportErrorText(resources, error))
    }
}
