package cz.vymak.lampyris.ui.statements

import cz.vymak.lampyris.data.imap.AckResult
import cz.vymak.lampyris.data.imap.ImapAccount
import cz.vymak.lampyris.data.imap.ImapError
import cz.vymak.lampyris.data.imap.ImapException
import cz.vymak.lampyris.data.imap.MailImportSetup
import cz.vymak.lampyris.data.imap.MailImportStore
import cz.vymak.lampyris.data.imap.MailProvider
import cz.vymak.lampyris.data.imap.MailSecrets
import cz.vymak.lampyris.data.imap.MailboxClient
import cz.vymak.lampyris.data.imap.MailboxInfo
import cz.vymak.lampyris.data.imap.MailboxSettings
import cz.vymak.lampyris.data.imap.ScanResult
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.CategorySuggestion
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.statements.DuplicateReason
import cz.vymak.lampyris.statements.ImportData
import cz.vymak.lampyris.statements.StatementFixtures
import cz.vymak.lampyris.statements.SuggestedBy
import cz.vymak.lampyris.statements.assetAccount
import cz.vymak.lampyris.statements.liability
import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailAttachment
import cz.vymak.lampyris.statements.mail.MailBody
import cz.vymak.lampyris.statements.mail.MailMessage
import cz.vymak.lampyris.statements.mail.MailRule
import cz.vymak.lampyris.statements.stored
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.charset.Charset
import java.time.LocalDate

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private val OWN = assetAccount("1", "ČSOB osobní", number = "283746519/0300")
private val OTHER = assetAccount("2", "KB+", number = "123456789/0100")

private class FakeFirefly : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 64)

    /** Called after each part of the app has heard of a change. */
    var onHeard: () -> Unit = {}
    val groups = mutableListOf<TransactionGroup>()

    /** Reads of an account's transactions; [onRead] may throw or wait. */
    var reads = 0
    var onRead: suspend () -> Unit = {}
    val drafts = mutableListOf<TransactionDraft>()

    /** Called before a write is stored; may throw. [storedAnyway] keeps it as a server whose answer got lost would. */
    var onWrite: (TransactionDraft) -> Unit = {}
    var storedAnyway = false

    /** Whether a write is announced; one a slow server finishes on its own is not. */
    var announces = true

    var assets = listOf(OWN, OTHER)
    var liabilities = emptyList<Account>()

    override suspend fun accounts(type: AccountListType): List<Account> =
        if (type == AccountListType.LIABILITIES) liabilities else assets
    override suspend fun account(id: String): Account = OWN
    override suspend fun accountTransactions(
        accountId: String,
        page: Int,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> {
        reads++
        val answer = groups.filter { it.date.toLocalDate() in (start ?: LocalDate.MIN)..(end ?: LocalDate.MAX) }
        onRead()
        return Page(answer, 1, 1, answer.size)
    }

    /** Another write of the app. */
    fun writeByHand(date: String, amount: String, party: String) {
        groups += stored("hand${groups.size}", TransactionType.WITHDRAWAL, date, amount, party = party, description = party)
        changes.tryEmit(Unit)
    }

    override suspend fun transactions(
        page: Int,
        type: TransactionListType,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> = Page(emptyList(), 1, 1, 0)

    override suspend fun autocompleteBudgets(query: String) = listOf(Suggestion("7", "Domácnost"))
    override suspend fun autocompleteCategories(query: String) = listOf(Suggestion("3", "Zdraví"))

    override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup {
        drafts += draft
        val split = draft.splits.single()
        val type = if (draft.type == TransactionType.TRANSFER) TransactionType.DEPOSIT else draft.type
        val group = stored(
            id = "new${drafts.size}", type = type, date = split.date.toLocalDate().toString(),
            amount = split.amount.toPlainString(), description = split.description, externalId = split.externalId,
        )
        try {
            onWrite(draft)
        } catch (e: FireflyException) {
            if (storedAnyway) groups += group
            if (e.writeOutcomeUnknown) changes.tryEmit(Unit)
            throw e
        }
        groups += group
        if (announces) changes.tryEmit(Unit)
        return group
    }
}

private object NoRules : ManagementRepository by unsupported<ManagementRepository>() {
    override suspend fun rules(): List<Rule> = emptyList()
    override suspend fun ruleGroups(): List<RuleGroup> = emptyList()
}

private class FakeAi : AiRepository by unsupported<AiRepository>() {
    override val settings = MutableStateFlow(AiSettings(hasKey = true, modelId = "m", unlocked = true))
    val asked = mutableListOf<RuleCandidate>()

    override suspend fun setImportConsent(given: Boolean) = settings.update { it.copy(importConsentGiven = given) }

    override suspend fun suggestCategories(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<CategorySuggestion> {
        asked += transactions
        return transactions.map { CategorySuggestion(it.id, "Zdraví", "Domácnost") }
    }
}

private class FakeStore : MailImportStore by unsupported<MailImportStore>() {
    override val setup = MutableStateFlow(
        MailImportSetup(
            mailbox = MailboxSettings(MailProvider.CUSTOM, host = "mail.test", user = "jan", markSeen = true),
            rules = listOf(MailRule("r", from = "csob.cz")),
        ),
    )
    val processed = mutableSetOf<String>()
    override suspend fun secrets() = MailSecrets("heslo", emptyMap())
    override suspend fun setServerInfo(keywords: Boolean, folders: List<String>?) = Unit
    override suspend fun processedIds(): Set<String> = processed
    override suspend fun rememberProcessed(ids: Collection<String>) {
        processed += ids
    }
}

private class FakeMailbox(private val messages: List<MailMessage>) : MailboxClient {
    val acknowledged = mutableListOf<String>()
    var keywords = true
    var error: ImapError? = null

    override suspend fun test(account: ImapAccount) = MailboxInfo(emptyList(), true)

    override suspend fun scan(account: ImapAccount, rules: List<MailRule>, processed: Set<String>, sinceDays: Int): ScanResult {
        assertEquals("heslo", account.password)
        error?.let { throw ImapException(it) }
        return ScanResult(messages, keywords = keywords)
    }

    override suspend fun acknowledge(
        account: ImapAccount,
        messages: List<MailMessage>,
        markSeen: Boolean,
        moveTo: String?,
    ): AckResult {
        assertTrue(markSeen)
        val ids = messages.map { it.trackingId }
        acknowledged += ids
        return AckResult(ids.toSet(), keywords)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StatementImportViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private var firefly = FakeFirefly()
    private val ai = FakeAi()
    private val store = FakeStore()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(mailbox: MailboxClient = FakeMailbox(emptyList()), repository: FireflyRepository = firefly) = StatementImportViewModel(
        repository = repository,
        data = ImportData(repository, NoRules, ai),
        ai = ai,
        mailStore = store,
        mailbox = mailbox,
        aiErrorText = { "AI: $it" },
        worker = dispatcher,
    )

    private fun picked(name: String) = PickedFile(name, StatementFixtures.bytes(name))

    private fun message(id: String, vararg files: String) = MailMessage(
        folder = "INBOX", uid = 1, uidValidity = "1", trackingId = id, from = "v@csob.cz", subject = "Výpis", date = null,
        ruleId = "r", attachments = files.map { MailAttachment(it, StatementFixtures.bytes(it)) },
    )

    private val StatementImportViewModel.file get() = state.value.files.single()

    @Test
    fun `a file is matched to its account, planned and written only on demand`() = runTest {
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals("1" to true, vm.file.accountId to vm.file.matched)
        assertEquals(3, vm.state.value.selected().size)
        assertEquals(0, firefly.drafts.size)

        vm.toggle("file", "0", false)
        vm.import(null)
        assertEquals(listOf("CSOB-9002", "CSOB-9003"), firefly.drafts.map { it.splits.single().externalId })
        assertEquals(TransactionType.TRANSFER, firefly.drafts.first().type)
        assertEquals(ImportSummary(null, ok = 2, failed = 0), vm.state.value.summary)
        assertEquals(listOf(null, DuplicateReason.IMPORTED, DuplicateReason.IMPORTED), vm.file.rows?.map { it.duplicate?.reason })

        // The same file again finds them by the bank's id.
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals(listOf(null, DuplicateReason.EXTERNAL_ID, DuplicateReason.EXTERNAL_ID), vm.file.rows?.map { it.duplicate?.reason })
    }

    @Test
    fun `a statement of a user without an account gets the one created for it`() = runTest {
        firefly.assets = emptyList()
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals(emptyList<Account>(), vm.state.value.accounts)
        assertNull(vm.file.accountId)
        assertFalse(vm.file.isPlanned)

        // Closing the account editor without saving changes nothing; the created account is found by its number.
        firefly.assets = listOf(OTHER, OWN)
        vm.onAccountCreated("file", "2")
        assertEquals("1" to true, vm.file.accountId to vm.file.matched)
        assertTrue(vm.file.isPlanned)
        assertEquals(3, vm.state.value.selected().size)
        assertEquals(0, firefly.drafts.size)
    }

    @Test
    fun `an account created without its number is chosen for its statement only`() = runTest {
        firefly.assets = emptyList()
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        firefly.assets = listOf(assetAccount("9", "Bez čísla"))
        // The process died meanwhile or the file is gone: nothing is guessed.
        vm.onAccountCreated(null, "9")
        assertNull(vm.file.accountId)
        vm.onAccountCreated("file", "9")
        assertEquals("9" to false, vm.file.accountId to vm.file.matched)
        assertTrue(vm.file.isPlanned)
    }

    @Test
    fun `a transfer to a closed account and an instalment of a loan are known, only an open account can be chosen`() = runTest {
        firefly.assets = listOf(OWN, OTHER.copy(active = false))
        firefly.liabilities = listOf(liability("9", "Elektrárna na splátky", number = "2001234567/2010"))
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals(listOf("1"), vm.state.value.accounts?.map { it.id })
        assertEquals("2", vm.file.shown[1].transferAccount?.id)
        assertEquals("9", vm.file.shown[2].liability?.id)
        vm.import(null)
        assertEquals(
            listOf(TransactionType.WITHDRAWAL to null, TransactionType.TRANSFER to "1", TransactionType.WITHDRAWAL to "9"),
            firefly.drafts.map { it.type to it.splits.single().destinationId },
        )
    }

    @Test
    fun `an unreadable file says why`() = runTest {
        val vm = viewModel()
        vm.openFile { PickedFile("x.txt", "nic".toByteArray()) }
        assertNotNull(vm.state.value.readError)
        vm.openFile { throw IOException() }
        assertNotNull(vm.state.value.readError)
        assertTrue(vm.state.value.files.isEmpty())
    }

    @Test
    fun `a refused row stays chosen with its error`() = runTest {
        firefly.onWrite = { if (it.splits.single().externalId == "CSOB-9001") throw FireflyException.Validation("ne", emptyMap()) }
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        vm.import(null)
        assertEquals(ImportSummary(null, ok = 2, failed = 1), vm.state.value.summary)
        assertEquals(listOf("0"), vm.state.value.selected().map { it.second.key })
        assertEquals(setOf("0"), vm.file.rowErrors.keys)
    }

    @Test
    fun `a backup being restored refuses the other rows without trying them`() = runTest {
        firefly.onWrite = { throw FireflyException.LocalData(FireflyException.LocalData.Reason.RESTORING) }
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        vm.import(null)
        assertEquals(1, firefly.drafts.size)
        assertEquals(ImportSummary(null, ok = 0, failed = 3), vm.state.value.summary)
        assertEquals(setOf("0", "1", "2"), vm.file.rowErrors.keys)
        assertEquals(3, vm.state.value.selected().size)
    }

    @Test
    fun `a write whose answer got lost is found instead of being written twice`() = runTest {
        firefly.onWrite = { if (it.splits.single().externalId == "CSOB-9001") throw FireflyException.Network(IOException("timeout")) }
        firefly.storedAnyway = true
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        vm.import(null)
        assertEquals(ImportSummary(null, ok = 3, failed = 0), vm.state.value.summary)
        assertEquals(0, vm.state.value.selected().size)
        assertTrue(vm.file.rowErrors.isEmpty())
    }

    @Test
    fun `a lost write that was not stored can be tried again`() = runTest {
        firefly.onWrite = { throw FireflyException.Network(IOException("timeout")) }
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        vm.import(null)
        // Unticked: trying again is the user's choice.
        assertEquals(0, vm.state.value.selected().size)
        assertEquals(setOf("0", "1", "2"), vm.file.uncertain)
        firefly.onWrite = {}
        vm.toggleAll("file", true)
        vm.import(null)
        assertEquals(3, firefly.groups.size)
    }

    @Test
    fun `a write stored long after its answer was given up is not repeated`() = runTest {
        val late = mutableListOf<TransactionDraft>()
        firefly.onWrite = {
            late += it
            throw FireflyException.Network(IOException("timeout"))
        }
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        vm.toggle("file", "1", false)
        vm.toggle("file", "2", false)
        vm.import(null)
        assertEquals(1, late.size)
        // The slow server stores it now.
        firefly.onWrite = {}
        firefly.announces = false
        firefly.createTransaction(late.single())
        firefly.announces = true
        val before = firefly.groups.size
        vm.toggle("file", "0", true)
        vm.import(null)
        assertEquals(before, firefly.groups.size)
        assertEquals(DuplicateReason.IMPORTED, vm.file.rows?.first()?.duplicate?.reason)
    }

    @Test
    fun `select all leaves what the plan wants the user to decide`() = runTest {
        // The same transfer imported before from the other account's statement, under that bank's id.
        firefly.groups += stored("t", TransactionType.DEPOSIT, "2026-12-05", "5000", externalId = "KB-0003")
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals("t", vm.file.shown[1].nearMatch?.id)
        vm.toggleAll("file", true)
        assertEquals(listOf("0", "2"), vm.state.value.selected().map { it.second.key })
    }

    @Test
    fun `the AI fills the empty fields after the consent`() = runTest {
        val vm = viewModel()
        vm.openFile { picked("csob_cp1250.csv") }
        assertEquals(2, vm.state.value.rowsForAi) // not the transfer
        vm.agreeAndFillWithAi()
        assertTrue(vm.state.value.aiConsent)
        assertEquals(2, ai.asked.size)
        assertEquals(AiFillResult.Done(categories = 2, budgets = 2), vm.state.value.aiResult)
        val row = vm.file.shown.first()
        assertEquals(listOf("Zdraví", "Domácnost", SuggestedBy.AI), listOf(row.categoryName, row.budget?.name, row.suggestedBy))
    }

    @Test
    fun `an e-mail is marked once all its rows are in Firefly III`() = runTest {
        val mailbox = FakeMailbox(listOf(message("a", "csob_cp1250.csv"), message("b", "kb.csv")))
        val vm = viewModel(mailbox)
        vm.syncMail()
        val (csob, kb) = vm.state.value.files
        assertEquals("1" to "2", csob.accountId to kb.accountId)
        // The transfer between the two accounts is in both statements: imported once.
        val transfer = kb.shown.single { it.batchDuplicate }
        assertEquals(TransactionType.TRANSFER, transfer.type)

        vm.import(csob.key)
        assertEquals(listOf("a"), mailbox.acknowledged)
        assertEquals(1, vm.state.value.mail?.outcome?.kept)
        assertNull(vm.state.value.mail?.open?.firstOrNull { it.trackingId == "a" })

        vm.toggle(kb.key, "0", false)
        vm.import(null)
        assertEquals(listOf("a"), mailbox.acknowledged) // one row was left out
        vm.skip("b")
        assertEquals(listOf("a", "b"), mailbox.acknowledged)
    }

    @Test
    fun `a server without keywords makes the phone remember the e-mail`() = runTest {
        val mailbox = FakeMailbox(listOf(message("a", "csob_cp1250.csv"))).apply { keywords = false }
        val vm = viewModel(mailbox)
        vm.syncMail()
        vm.import(null)
        assertEquals(setOf("a"), store.processed)
        assertEquals(true, vm.state.value.mail?.outcome?.local)
    }

    @Test
    fun `a failed sync can be repeated and closed`() = runTest {
        val mailbox = FakeMailbox(emptyList()).apply { error = ImapError.AUTH_FAILED }
        val vm = viewModel(mailbox)
        vm.syncMail()
        assertEquals(MailPhase.Failed(ImapError.AUTH_FAILED), vm.state.value.mail?.phase)
        mailbox.error = null
        vm.syncMail()
        assertTrue(vm.state.value.mail?.phase is MailPhase.Ready)
        vm.close()
        assertNull(vm.state.value.mail)
        assertFalse(vm.state.value.isBusy)
    }

    // ---- A payment written by hand over the review ----

    private val header = StatementFixtures.text("csob_cp1250.csv").lines().first()

    /** A ČSOB statement of [OWN]: the day, the amount, the bank's id and the shop of each payment. */
    private fun statementOf(vararg payments: List<String>) = payments.joinToString("\n", prefix = "$header\n") { (day, amount, id, shop) ->
        "283746519/0300;$day.12.2026;$amount;CZK;;;;;Platba kartou;;;Místo: $shop, Částka: ${amount.removePrefix("-")} CZK $day.12.2026;;;;;$id;"
    }.toByteArray(Charset.forName("windows-1250"))

    private val bakery = listOf("09", "-127,30", "T-1", "Pekárna")
    private val cafe = listOf("10", "-89,00", "T-2", "Kavárna")
    private val florist = listOf("10", "-127,30", "T-3", "Květinářství")

    private fun mailOf(vararg statements: ByteArray) = FakeMailbox(
        statements.mapIndexed { i, content ->
            MailMessage(
                folder = "INBOX", uid = i + 1L, uidValidity = "1", trackingId = "m$i", from = "v@csob.cz", subject = "Výpis",
                date = null, ruleId = "r", attachments = listOf(MailAttachment("vypis.csv", content)),
            )
        },
    )

    private fun reviewOfFile() = viewModel().apply { openFile { PickedFile("vypis.csv", statementOf(bakery, cafe)) } }

    /** Runs [test] with the review of the same two payments from a file and from the mailbox. */
    private suspend fun inBothReviews(test: suspend (StatementImportViewModel) -> Unit) {
        val fromMail = { viewModel(mailOf(statementOf(bakery, cafe))).apply { syncMail() } }
        for (open in listOf(::reviewOfFile, fromMail)) {
            firefly = FakeFirefly()
            test(open())
        }
    }

    private fun StatementImportViewModel.ticks() = state.value.files.flatMap { f -> f.shown.map { it.willImport } }

    @Test
    fun `a payment written by hand over the review is not imported again`() = runTest {
        inBothReviews { vm ->
            assertEquals(listOf(true, true), vm.ticks())
            firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
            assertEquals(listOf(false, true), vm.ticks())
            val reads = firefly.reads
            vm.import(null)
            assertEquals(listOf("T-2"), firefly.drafts.map { it.splits.single().externalId })
            // The own writes of the import do not start another look.
            assertEquals(reads, firefly.reads)
            assertFalse(vm.state.value.hasWork)
        }
    }

    @Test
    fun `another payment leaves the rows with the changes of the user alone`() = runTest {
        inBothReviews { vm ->
            val file = vm.file.key
            vm.edit(file, "0") { it.copy(categoryName = "Jídlo") }
            vm.toggle(file, "1", false)
            val reads = firefly.reads
            firefly.writeByHand("2026-12-10", "1500", "Kino Lucerna")
            assertTrue(firefly.reads > reads)
            assertEquals(listOf(true, false), vm.ticks())
            assertEquals("Jídlo", vm.file.shown.first().categoryName)
            assertTrue(vm.state.value.canImport)
        }
    }

    @Test
    fun `nothing is imported until the rows were compared`() = runTest {
        inBothReviews { vm ->
            firefly.onRead = { throw FireflyException.Network(IOException("offline")) }
            firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
            assertNotNull(vm.state.value.compareError)
            vm.import(null)
            assertEquals(0, firefly.drafts.size)
            firefly.onRead = {}
            vm.compareAgain()
            assertEquals(null to true, vm.state.value.compareError to vm.state.value.canImport)
            assertEquals(listOf(false, true), vm.ticks())
        }
    }

    @Test
    fun `a hidden review is compared once it is shown again`() = runTest {
        val vm = reviewOfFile()
        vm.changeGate.setVisible(false)
        firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
        firefly.writeByHand("2026-12-10", "89", "Kavárna")
        assertEquals(listOf(true, true), vm.ticks())
        vm.changeGate.setVisible(true)
        assertEquals(listOf(false, false), vm.ticks())
    }

    @Test
    fun `a payment written by hand during an import is found after it`() = runTest {
        inBothReviews { vm ->
            vm.toggle(vm.file.key, "1", false)
            firefly.onWrite = {
                firefly.onWrite = {}
                firefly.writeByHand("2026-12-10", "89", "Kavárna")
            }
            vm.import(null)
            assertEquals(listOf(DuplicateReason.IMPORTED, DuplicateReason.AMOUNT_DATE), vm.file.rows?.map { it.duplicate?.reason })
        }
    }

    @Test
    fun `a payment written while the statement is being planned is known`() = runTest {
        val gate = CompletableDeferred<Unit>()
        firefly.onRead = { gate.await() }
        val vm = viewModel()
        vm.openFile { PickedFile("vypis.csv", statementOf(bakery, cafe)) }
        assertFalse(vm.file.isPlanned)
        firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
        gate.complete(Unit)
        assertEquals(listOf(false, true), vm.ticks())
    }

    /** The review hears of the write just when the plan ends: nothing may stay between the two. */
    @Test
    fun `a payment written in the moment the plan is finished is known`() = runTest {
        val source = firefly
        val heard = object : FireflyRepository by source {
            @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
            override val changes = object : SharedFlow<Unit> by source.changes {
                override suspend fun collect(collector: FlowCollector<Unit>): Nothing = source.changes.collect {
                    collector.emit(it)
                    source.onHeard()
                }
            }
        }
        val gate = CompletableDeferred<Unit>()
        source.onRead = { gate.await() }
        val vm = viewModel(repository = heard)
        vm.openFile { PickedFile("vypis.csv", statementOf(bakery, cafe)) }
        source.onHeard = { gate.complete(Unit) }
        source.writeByHand("2026-12-09", "127.30", "Pekárna")
        assertEquals(listOf(false, true), vm.ticks())
    }

    @Test
    fun `a payment ticked although it looks stored and then written by hand is not imported`() = runTest {
        firefly.groups += stored("old", TransactionType.WITHDRAWAL, "2026-12-08", "127.30", party = "Pekárna")
        val vm = reviewOfFile()
        vm.toggle("file", "0", true)
        firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
        assertEquals(listOf(false, true), vm.ticks())
        assertEquals("hand1", vm.file.shown.first().duplicate?.group?.id)
    }

    @Test
    fun `the e-mail of a stored payment is known, also when its statement comes after another equal payment`() = runTest {
        // The payment of the 13th is stored from its statement of the 14th; that of the 14th is new.
        val stored = stored("G", TransactionType.WITHDRAWAL, "2026-12-14", "149", party = "Pekarna", externalId = "T-1")
        store.setup.update { s -> s.copy(rules = s.rules.map { it.copy(cardPayments = CardPayments.CSOB) }) }
        fun card(day: Int) = MailMessage(
            folder = "INBOX", uid = day.toLong(), uidValidity = "1", trackingId = "c$day", from = "v@csob.cz", subject = "Moje info", date = null, ruleId = "r",
            attachments = emptyList(), wantsBody = true,
            body = MailBody(
                html = false,
                text = StatementFixtures.text("card_mail.txt").substringBefore("dne 15.12.2026 17:07:27").replace("15.12.2026 17:02:05", "$day.12.2026 12:00:00")
                    .replace("294,00 CZK", "149,00 CZK").replace("2801234567/2010", "283746519/0300"),
            ),
        )
        val line = "283746519/0300;14.12.2026;-149,00;CZK;;;;;Platba kartou;;;Místo: Pekarna, Částka: 149 CZK 13.12.2026;;;;;T-1;"
        val statement = MailMessage(
            folder = "INBOX", uid = 1, uidValidity = "1", trackingId = "s", from = "v@csob.cz", subject = "Výpis", date = null, ruleId = "r",
            attachments = listOf(MailAttachment("vypis.csv", "$header\n$line".toByteArray(Charset.forName("windows-1250")))),
        )
        for (mails in listOf(listOf(card(13), card(14), statement), listOf(statement, card(13), card(14)))) {
            firefly = FakeFirefly().apply { groups += stored }
            val vm = viewModel(FakeMailbox(mails))
            vm.syncMail()
            assertEquals(listOf("c14"), vm.state.value.selected().map { it.first.messageKey })
        }
    }

    @Test
    fun `equal payments of two bank accounts kept as one account are both imported`() = runTest {
        fun gpc(own: String): ByteArray {
            val number = own.padStart(16, '0')
            val header = "074$number${"".padEnd(20)}30112600000000001000+00000000000000+00000000001000-00000000000000+001311226"
            val item = "075$number${"".padEnd(16, '0')}00000000000010000000010001${"".padEnd(30, '0')}101226${"Kiosek".padEnd(20)}00203101226"
            return "$header\r\n$item\r\n".toByteArray()
        }
        val vm = viewModel(mailOf(gpc("283746519"), gpc("555555555")))
        vm.syncMail()
        for (file in vm.state.value.files) vm.setAccount(file.key, "1")
        assertEquals(listOf(true, true), vm.ticks())
        vm.setAccount(vm.state.value.files.last().key, "2")
        assertEquals(listOf(true, true), vm.ticks())
    }

    @Test
    fun `a comparison that failed does not hold up another file or another sync`() = runTest {
        inBothReviews { vm ->
            firefly.onRead = { throw FireflyException.Network(IOException("offline")) }
            firefly.writeByHand("2026-12-20", "1", "Kiosek")
            assertFalse(vm.state.value.canImport)
            firefly.onRead = {}
            if (vm.state.value.mail == null) vm.openFile { PickedFile("druhy.csv", statementOf(cafe)) } else vm.syncMail()
            assertTrue(vm.state.value.canImport)
        }
    }

    @Test
    fun `of equal payments in two e-mails the closer one is the written one, with the ticks of the user`() = runTest {
        val vm = viewModel(mailOf(statementOf(bakery), statementOf(florist)))
        vm.syncMail()
        firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
        assertEquals(listOf(false, true), vm.ticks())
        // The written one is neither of them: both are imported, the second one later.
        val (first, second) = vm.state.value.files.map { it.key }
        vm.toggle(second, "0", false)
        vm.toggle(first, "0", true)
        vm.import(null)
        assertEquals(listOf("T-1"), firefly.drafts.map { it.splits.single().externalId })
        vm.toggle(second, "0", true)
        for (change in listOf({ firefly.changes.tryEmit(Unit) }, { firefly.writeByHand("2026-12-10", "1500", "Kino Lucerna") })) {
            val reads = firefly.reads
            change()
            assertEquals(reads + 2, firefly.reads)
            assertEquals(listOf(false, true), vm.ticks())
        }
    }

    @Test
    fun `a row the user has unticked stays so when a payment is written for an equal one`() = runTest {
        val vm = viewModel(mailOf(statementOf(bakery), statementOf(florist)))
        vm.syncMail()
        vm.toggle(vm.state.value.files[1].key, "0", false)
        firefly.writeByHand("2026-12-09", "127.30", "Pekárna")
        assertEquals(listOf(false, false), vm.ticks())
    }

    @Test
    fun `a lost write is not found in what another e-mail has just stored`() = runTest {
        firefly.onWrite = { if (it.splits.single().externalId == null) throw FireflyException.Network(IOException("timeout")) }
        // Without an id of the bank only the amount and the day tell them apart.
        val vm = viewModel(mailOf(statementOf(bakery), statementOf(listOf("10", "-127,30", "", "Květinářství"))))
        vm.syncMail()
        vm.import(null)
        assertEquals(ImportSummary(null, ok = 1, failed = 1), vm.state.value.summary)
        assertEquals(setOf("0"), vm.state.value.files[1].uncertain)
    }

    // ---- What leaving the review would lose ----

    @Test
    fun `leaving the review asks only when changes of the user would be lost`() = runTest {
        inBothReviews { vm ->
            fun hasWork() = vm.state.value.hasWork
            assertFalse(hasWork())
            vm.toggle(vm.file.key, "0", false)
            assertTrue(hasWork())
            vm.toggle(vm.file.key, "0", true)
            assertFalse(hasWork())
            vm.edit(vm.file.key, "0") { it }
            assertFalse(hasWork())
            vm.edit(vm.file.key, "0") { it.copy(notes = "moje") }
            assertTrue(hasWork())
            assertTrue(vm.state.value.hasWork(vm.file))
            vm.import(null)
            assertFalse(hasWork())
        }
        firefly = FakeFirefly()
        val byAi = reviewOfFile()
        byAi.agreeAndFillWithAi()
        assertTrue(byAi.state.value.hasWork)
    }

    @Test
    fun `a failed row with changes still counts, one that was left out does not`() = runTest {
        firefly.onWrite = { if (it.splits.single().externalId == "T-1") throw FireflyException.Validation("ne", emptyMap()) }
        val vm = reviewOfFile()
        vm.toggle("file", "1", false)
        vm.edit("file", "0") { it.copy(categoryName = "Jídlo") }
        vm.import(null)
        assertTrue(vm.state.value.hasWork)
        vm.toggle("file", "0", false)
        assertFalse(vm.state.value.hasWork)
    }

    @Test
    fun `a repeat ticked and unticked again is no change`() = runTest {
        // The same statement of the bank in another format has other ids.
        val vm = viewModel(FakeMailbox(listOf(message("a", "csob_cp1250.csv"), message("b", "statement_cp1250.gpc"))))
        vm.syncMail()
        val file = vm.state.value.files.first { f -> f.shown.any { it.maybeRepeat } }
        val row = file.shown.first { it.maybeRepeat }
        assertFalse(vm.state.value.hasWork)
        vm.toggle(file.key, row.key, true)
        assertTrue(vm.state.value.hasWork)
        vm.toggle(file.key, row.key, false)
        assertFalse(vm.state.value.hasWork)
    }

    @Test
    fun `an e-mail that was skipped has nothing to lose`() = runTest {
        val vm = viewModel(mailOf(statementOf(bakery)))
        vm.syncMail()
        vm.toggle(vm.file.key, "0", false)
        assertTrue(vm.state.value.hasWork)
        vm.skip("m0")
        assertFalse(vm.state.value.hasWork)
    }

    @Test
    fun `the mailbox form follows the provider and never shows the password`() {
        val form = MailboxForm().with(MailProvider.CUSTOM)
        assertEquals("" to "993", form.host to form.port)
        assertEquals("143", form.withStartTls(true).port)
        assertEquals("1143", form.copy(port = "1143").withStartTls(true).port)
        assertFalse(MailboxForm().with(MailProvider.OUTLOOK).copy(user = "a", password = "b").isValid)
        assertTrue(MailboxForm(user = "a", password = "b").isValid)
        // The stored password counts only for the server and the user it was saved with.
        val saved = MailboxForm.of(MailboxSettings(MailProvider.GMAIL, host = "imap.gmail.com", user = "a"), hasPassword = true)
        assertTrue(saved.isValid)
        assertFalse(saved.with(MailProvider.SEZNAM).isValid)
        assertFalse(saved.copy(user = "b").isValid)
        assertFalse(form.copy(password = "tajne").toString().contains("tajne"))
    }
}
