package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One phone with the offline mode: its store and files outlive a [restart] of the app. */
internal class TestPhone(private val directory: File, now: String = "2026-12-20T10:00:00Z") {
    val zone: ZoneId = ZoneId.of("Europe/Prague")
    var clock: Clock = Clock.fixed(Instant.parse(now), zone)
        private set
    val today: LocalDate get() = LocalDate.now(clock)
    val store = MemoryStore()
    val filesDirectory = File(directory, "files")
    lateinit var files: LocalFiles
    lateinit var repository: LocalFireflyRepository
    lateinit var management: LocalManagementRepository
    lateinit var attachments: LocalAttachmentRepository
    lateinit var extras: DemoExtrasRepository

    init {
        restart()
    }

    /** The app is started again, [daysLater] days later. */
    fun restart(daysLater: Long = 0) {
        clock = Clock.offset(clock, java.time.Duration.ofDays(daysLater))
        files = LocalFiles(filesDirectory)
        repository = LocalFireflyRepository(store, files, clock)
        management = LocalManagementRepository(repository)
        attachments = LocalAttachmentRepository(repository, clock)
        extras = DemoExtrasRepository(repository)
    }

    /** The user answers the question about the date: the one the phone shows is right. */
    suspend fun rightDate() {
        repository.catchUp()
        repository.confirmToday(checkNotNull(repository.dateDoubt.value))
    }

    /** Names of the stored attachment files, also of unfinished ones. */
    fun storedFiles(): List<String> = filesDirectory.list().orEmpty().sorted()

    /** A file outside the app's data, e.g. a picked one. */
    fun picked(content: ByteArray, name: String = "uctenka.pdf"): File =
        File(directory, "picked").apply { mkdirs() }.resolve(name).apply { writeBytes(content) }

    suspend fun account(name: String, opening: String = "1000", currency: String? = null): Account = management.createAccount(
        AccountDraft(
            name = name,
            type = AccountType.ASSET,
            role = AccountRole.DEFAULT,
            currencyCode = currency,
            openingBalance = BigDecimal(opening),
            openingBalanceDate = LocalDate.of(2026, 1, 1),
        ),
    )

    fun split(from: Account, amount: String, description: String = "Nákup", journalId: String? = null) = SplitDraft(
        journalId = journalId,
        date = today.atTime(9, 0).atZone(zone).toOffsetDateTime(),
        amount = BigDecimal(amount),
        description = description,
        sourceId = from.id,
        destinationName = "Obchod",
    )

    fun expense(vararg splits: SplitDraft) = TransactionDraft(
        type = TransactionType.WITHDRAWAL,
        groupTitle = if (splits.size > 1) "Velký nákup" else null,
        splits = splits.toList(),
    )

    suspend fun backup(password: String = PASSWORD, app: Map<String, String> = emptyMap()): ByteArray {
        val out = ByteArrayOutputStream()
        repository.exportBackup(out, password, app)
        return out.toByteArray()
    }

    companion object {
        const val PASSWORD = "dlouhé heslo"
    }
}
