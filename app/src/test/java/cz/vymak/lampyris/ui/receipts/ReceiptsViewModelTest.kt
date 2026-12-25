package cz.vymak.lampyris.ui.receipts

import android.net.Uri
import cz.vymak.lampyris.data.api.FireflyApi
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.SingleResponse
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.data.repository.RemoteFireflyRepository
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.BulkResult
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.shell.SharedInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import retrofit2.HttpException
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class FakeServer : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    val groups = mutableListOf<TransactionGroup>()
    val created = mutableListOf<TransactionDraft>()
    val updated = mutableListOf<Pair<String, BulkChange>>()
    var listError: Exception? = null

    /** Thrown by the next creation; [storeBeforeError] = the server stored it all the same (a lost answer). */
    var createError: Exception? = null
    var storeBeforeError = false

    /** The next creations end without an answer: true = the server stored it all the same. */
    val unanswered = ArrayDeque<Boolean>()

    /** The stored transactions are answered only after it. */
    var listGate: CompletableDeferred<Unit>? = null
    private var nextId = 1000

    override suspend fun accounts(type: AccountListType): List<Account> = listOf(testAccount("1"))
    override suspend fun autocompleteBudgets(query: String) = listOf(Suggestion("7", "Jídlo"))
    override suspend fun autocompleteCategories(query: String) = listOf(Suggestion("1", "Potraviny"))
    override suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion> =
        listOf(expense("20", "Albert"), expense("21", "Albert Hypermarket"))

    override suspend fun transactions(page: Int, type: TransactionListType, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
        listGate?.await()
        listError?.let { throw it }
        val found = groups.filter { it.date.toLocalDate() in start!!..end!! }
        return Page(listOfNotNull(found.getOrNull(page - 1)), currentPage = page, totalPages = found.size, total = found.size)
    }

    override suspend fun transaction(id: String): TransactionGroup = groups.first { it.id == id }

    override suspend fun createTransaction(draft: TransactionDraft): TransactionGroup {
        created += draft
        val split = draft.splits.single()
        val lost = unanswered.removeFirstOrNull()
        val error = createError ?: FireflyException.Network(IOException()).takeIf { lost != null }
        createError = null
        if (error != null && !storeBeforeError && lost != true) throw error
        val group = store(split.destinationName, split.amount.toPlainString(), split.date.toLocalDate().toString())
        if (error != null) throw error
        return group
    }

    /** Also a transaction written elsewhere: nothing in the app tells about it. */
    fun store(merchant: String?, amount: String, date: String = "2026-12-10"): TransactionGroup {
        val id = (nextId++).toString()
        return testGroup(id, testSplit("j$id", amount, date, merchant)).also { groups += it }
    }

    override suspend fun updateTransactions(ids: List<String>, change: BulkChange, options: BulkOptions): BulkResult {
        updated += ids.map { it to change }
        return BulkResult(ids.map { BulkItemResult(it, BulkStatus.DONE) })
    }
}

/**
 * The transactions of a server that knows duplicates: a creation that asks for it is refused when an equal one is stored.
 * [unanswered]: the next creations end without an answer, true = stored all the same.
 */
private class DuplicateAwareApi : FireflyApi by unsupported<FireflyApi>() {
    val stored = linkedMapOf<String, TransactionWriteRequest>()
    val unanswered = ArrayDeque<Boolean>()

    private fun data(id: String): String {
        val split = stored.getValue(id).transactions.single()
        return """{"type":"transactions","id":"$id","attributes":{"created_at":"${OffsetDateTime.now()}","transactions":[{
            "transaction_journal_id":"j$id","type":"withdrawal","date":"2026-12-10T00:00:00+01:00","amount":"${split.amount}",
            "description":"${split.description}","currency_code":"CZK","currency_symbol":"Kč","currency_decimal_places":2,
            "source_id":"${split.sourceId}","source_name":"Účet 1","source_type":"Asset account","destination_id":"50",
            "destination_name":"${split.destinationName}","destination_type":"Expense account"}]}}"""
    }

    override suspend fun createTransaction(body: TransactionWriteRequest): SingleResponse<TransactionGroupAttributes> {
        val lost = unanswered.removeFirstOrNull()
        if (lost == false) throw IOException("not sent")
        val twin = stored.entries.firstOrNull { it.value.transactions == body.transactions }?.key
        if (body.errorIfDuplicateHash == true && twin != null) {
            val error = """{"message":"Duplicate of transaction #$twin.","errors":{}}"""
            throw HttpException(Response.error<Any>(422, error.toResponseBody("application/json".toMediaType())))
        }
        val id = (1000 + stored.size).toString()
        stored[id] = body
        if (lost == true) throw IOException("no answer")
        return transaction(id)
    }

    override suspend fun transaction(id: String): SingleResponse<TransactionGroupAttributes> =
        FireflyJson.decodeFromString("""{"data":${data(id)}}""")

    override suspend fun transactions(page: Int, limit: Int, start: String?, end: String?, type: String?): ListResponse<TransactionGroupAttributes> =
        FireflyJson.decodeFromString("""{"data":[${stored.keys.joinToString(",", transform = ::data)}]}""")
}

/** The app's own repository of a server over [api]; only what the receipts ask besides the transactions is made up. */
private fun remote(api: FireflyApi): FireflyRepository {
    val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override suspend fun credentials() = Credentials("https://firefly.test", "token")
    }
    val repository = RemoteFireflyRepository(settings, apiFactory = { api }, ioDispatcher = Dispatchers.Main)
    return object : FireflyRepository by repository {
        override suspend fun accounts(type: AccountListType) = listOf(testAccount("1"))
        override suspend fun autocompleteBudgets(query: String) = emptyList<Suggestion>()
        override suspend fun autocompleteAccounts(query: String, types: List<String>) = emptyList<AccountSuggestion>()
    }
}

private class FakeAttachments : AttachmentRepository by unsupported<AttachmentRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    val uploads = mutableListOf<Pair<String, String>>()
    var error: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
        gate?.await()
        error?.let { throw it }
        check(file.isFile)
        uploads += journalId to fileName
        return Attachment("1", fileName, null, null, 1, journalId, null, null)
    }
}

private class FakeAi(ready: Boolean, consent: Boolean = true, autoExtract: Boolean = true) : AiRepository by unsupported<AiRepository>() {
    val state = MutableStateFlow(
        AiSettings(hasKey = ready, modelId = "gemini", unlocked = ready, consentGiven = consent, autoExtractShared = autoExtract),
    )
    override val settings = state
    var running = 0
    var mostAtOnce = 0
    val scanned = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    var error: Exception? = null

    override suspend fun setConsent(given: Boolean) = state.update { it.copy(consentGiven = given) }

    override suspend fun scanReceipt(document: ByteArray, categories: List<String>, preferredCurrency: String?, mimeType: String): ReceiptScan {
        running++
        mostAtOnce = maxOf(mostAtOnce, running)
        try {
            gate?.await()
            error?.let { throw it }
            scanned += String(document)
            return testScan()
        } finally {
            running--
        }
    }
}

private class FakeFiles : ReceiptFiles {
    override suspend fun displayName(uri: Uri): String = "soubor"
    override suspend fun copyToCache(uri: Uri): CachedFile = throw IOException()
    override suspend fun digest(file: File): String = file.readText()
    override suspend fun readBytes(file: File): ByteArray = file.readBytes()
    override suspend fun downscaledJpeg(file: File): File {
        if (file.readText().startsWith("broken")) throw IOException("decode")
        return File(file.parentFile, "small-${file.name}").also { file.copyTo(it) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptsViewModelTest {

    @TempDir
    lateinit var dir: File

    private val server = FakeServer()
    private val attachments = FakeAttachments()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(ai: FakeAi = FakeAi(ready = false), repository: FireflyRepository = server) = ReceiptsViewModel(
        repository = repository,
        attachments = attachments,
        ai = ai,
        files = FakeFiles(),
        defaultAccountId = { null },
        now = { LocalDateTime.of(2026, 12, 10, 12, 0) },
    )

    private fun file(name: String, content: String = name) = File(dir, name).apply { writeText(content) }

    private fun shared(vararg names: String, mime: String = "image/jpeg") =
        SharedReceipts(names.map { SharedInput(file = file(it).path, name = it, mime = mime) })

    private fun ReceiptsViewModel.row(key: Long = 1) = state.value.rows.first { it.key == key }

    private fun edit(merchant: String = "Albert", amount: String = "294", category: String = "", budgetId: String? = null) = ReceiptEdit(
        date = LocalDate.of(2026, 12, 10), amount = amount, foreignAmount = "", merchant = merchant, merchantId = null, description = "",
        accountId = "1", category = category, budgetId = budgetId, notes = "",
    )

    /** One photo filled in by hand, compared with the stored transactions. */
    private fun TestScope.filled(edit: ReceiptEdit = edit()): ReceiptsViewModel {
        val vm = viewModel()
        vm.onPhotoTaken(file("a.jpg"))
        vm.onEdit(1, edit)
        advanceUntilIdle()
        return vm
    }

    // ---- Adding and reading ----

    @Test
    fun `the AI reads two receipts at a time and fills them in`() = runTest {
        val ai = FakeAi(ready = true).apply { gate = CompletableDeferred() }
        val vm = viewModel(ai)
        vm.onShared(shared("a.jpg", "b.jpg", "c.jpg"))
        advanceUntilIdle()

        assertEquals(listOf(ScanState.READING, ScanState.READING, ScanState.QUEUED), vm.state.value.rows.map { it.scan })
        ai.gate?.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, ai.mostAtOnce)
        assertEquals(setOf("a.jpg", "b.jpg", "c.jpg"), ai.scanned.toSet())
        assertEquals(3, ai.scanned.size)
        val row = vm.row()
        assertEquals("1275,50", row.amount)
        assertEquals("20", row.merchantId)
        assertEquals("1", row.accountId)
        // The photo is replaced by its small copy.
        assertFalse(File(dir, "a.jpg").exists())
        assertTrue(row.file.isFile)
    }

    @Test
    fun `nothing is read before the consent, which is asked once for all`() = runTest {
        val ai = FakeAi(ready = true, consent = false)
        val vm = viewModel(ai)
        vm.onShared(shared("a.jpg", "b.jpg"))
        assertEquals(listOf(1L, 2L), vm.state.value.consentFor)
        assertTrue(ai.scanned.isEmpty())

        vm.onConsentDismissed()
        assertTrue(ai.scanned.isEmpty())
        vm.onReadAll()
        vm.onConsentAgreed()
        assertEquals(2, ai.scanned.size)
        assertTrue(ai.state.value.consentGiven)
    }

    /** The consent dialog comes after the last file is copied: the user may be editing the first one by then. */
    @Test
    fun `what the user typed wins over the AI that started meanwhile`() = runTest {
        val ai = FakeAi(ready = true).apply { gate = CompletableDeferred() }
        val vm = viewModel(ai)
        vm.onShared(shared("a.jpg", "b.jpg", "c.jpg"))
        advanceUntilIdle()
        val (reading, _, queued) = vm.state.value.rows
        listOf(reading, queued).forEach { row ->
            vm.onEdit(row.key, ReceiptEdit(row.date, "99", "", null, "Kiosek", null, "Noviny", "1", "", null, ""))
        }
        ai.gate?.complete(Unit)
        advanceUntilIdle()
        val rows = vm.state.value.rows
        assertEquals(listOf("99", "1275,50", "99"), rows.map { it.amount })
        assertEquals(listOf(ScanState.IDLE, ScanState.DONE, ScanState.IDLE), rows.map { it.scan })
        assertFalse("c.jpg" in ai.scanned)
    }

    @Test
    fun `shared receipts go to the AI only when the user left that on`() = runTest {
        val ai = FakeAi(ready = true, autoExtract = false)
        val vm = viewModel(ai)
        vm.onShared(shared("a.jpg", "b.jpg"))
        assertTrue(ai.scanned.isEmpty())
        assertEquals(2, vm.state.value.readableRows.size)
        // The user's own photo is read at once.
        vm.onPhotoTaken(file("c.jpg"))
        assertEquals(listOf("c.jpg"), ai.scanned)
    }

    @Test
    fun `without the AI the rows are filled in by hand`() = runTest {
        val ai = FakeAi(ready = false)
        val vm = viewModel(ai)
        vm.onPhotoTaken(file("a.jpg"))
        vm.onReadAll()
        assertNull(vm.state.value.consentFor)
        assertEquals(ScanState.IDLE, vm.row().scan)
        assertTrue(ai.scanned.isEmpty())
    }

    @Test
    fun `a failed reading can be repeated, and a removed row stops being read`() = runTest {
        val ai = FakeAi(ready = true).apply { error = IOException() }
        val vm = viewModel(ai)
        vm.onPhotoTaken(file("a.jpg"))
        assertEquals(ScanState.ERROR, vm.row().scan)
        assertNotNull(vm.row().scanError)
        ai.error = null
        vm.onRead(1)
        assertEquals(ScanState.DONE, vm.row().scan)

        ai.gate = CompletableDeferred()
        vm.onPhotoTaken(file("b.jpg"))
        assertEquals(1, ai.running)
        val kept = vm.row(2).file
        vm.removeRow(2)
        assertEquals(0, ai.running)
        assertFalse(kept.exists())
    }

    @Test
    fun `files that cannot be taken are refused and deleted`() = runTest {
        val vm = viewModel()
        vm.onShared(
            SharedReceipts(
                listOf(
                    SharedInput(file = file("a.jpg", "same").path, name = "a.jpg", mime = "image/jpeg"),
                    SharedInput(file = file("b.jpg", "same").path, name = "b.jpg", mime = "image/jpeg"),
                    SharedInput(file = file("c.txt").path, name = "c.txt", mime = "text/plain"),
                    SharedInput(file = file("d.heic", "broken 1").path, name = "d.heic", mime = "image/heic"),
                    SharedInput(file = File(dir, "gone.jpg").path, name = "gone.jpg", mime = "image/jpeg"),
                    // Not decodable here, but the server takes a PNG as it is.
                    SharedInput(file = file("e.png", "broken 2").path, name = "e.png", mime = "image/png"),
                ),
            ),
        )
        assertEquals(listOf("a.jpg", "e.png"), vm.state.value.rows.map { it.name })
        assertEquals(setOf("small-a.jpg", "e.png"), dir.list()?.toSet())
        assertEquals(0, vm.state.value.adding)
    }

    // ---- Saving ----

    @Test
    fun `a new transaction is created with its receipt`() = runTest {
        val vm = filled(edit(merchant = "albert", category = "potraviny", budgetId = "7"))
        assertTrue(vm.state.value.canSave)
        vm.save()
        advanceUntilIdle()

        val split = server.created.single().splits.single()
        // Names that differ only in case are the existing ones.
        assertEquals("20", split.destinationId)
        assertEquals("Potraviny", split.categoryName)
        assertEquals(listOf("j1000" to "uctenka-20261210.jpg"), attachments.uploads)
        assertEquals(SavedReceipt("1000", attached = false), vm.row().saved)
        assertEquals(SaveSummary(created = 1, attached = 0, failed = 0), vm.state.value.summary)
        assertTrue(vm.state.value.selectedRows.isEmpty())
        assertFalse(vm.state.value.saving)
    }

    @Test
    fun `a stored payment gets the receipt and only its empty fields`() = runTest {
        server.groups += testGroup("5", testSplit("j5", "294", "2026-12-11", "ALBERT PRAHA", categoryName = "Jídlo", tags = listOf("x"), notes = "n"))
        val vm = filled(edit(category = "Potraviny", budgetId = "7"))
        vm.save()
        advanceUntilIdle()

        assertTrue(server.created.isEmpty())
        assertEquals("j5", attachments.uploads.single().first)
        // Only the empty budget is sent; the stored category stays.
        assertEquals(listOf<Pair<String, BulkChange>>("5" to BulkChange.SetBudget("7")), server.updated)
        assertEquals(SavedReceipt("5", attached = true), vm.row().saved)
        assertEquals(SaveSummary(created = 0, attached = 1, failed = 0), vm.state.value.summary)
    }

    @Test
    fun `a payment found on a later page is not created again`() = runTest {
        server.groups += testGroup("4", testSplit("j4", "10", "2026-12-11", "Jiný"))
        server.groups += testGroup("5", testSplit("j5", "294", "2026-12-11", "Albert"))
        val vm = filled()
        assertEquals("5", vm.state.value.attachTo(vm.row())?.group?.id)
    }

    @Test
    fun `after a failed attachment only the file is sent again`() = runTest {
        val vm = filled()
        attachments.error = FireflyException.Network(IOException())
        vm.save()
        advanceUntilIdle()

        assertEquals(1, server.created.size)
        assertEquals(CreatedTransaction("1000", "j1000"), vm.row().created)
        assertInstanceOf(SaveError.Failure::class.java, vm.row().saveError)
        assertEquals(SaveSummary(created = 0, attached = 0, failed = 1), vm.state.value.summary)
        assertEquals(1, vm.state.value.selectedRows.size)

        attachments.error = null
        vm.save()
        advanceUntilIdle()
        assertEquals(1, server.created.size)
        assertEquals(listOf("j1000"), attachments.uploads.map { it.first })
        assertEquals(SavedReceipt("1000", attached = false), vm.row().saved)
    }

    @Test
    fun `a creation whose answer was lost is not repeated`() = runTest {
        val vm = filled()
        server.createError = FireflyException.Network(IOException())
        server.storeBeforeError = true
        vm.save()
        advanceUntilIdle()
        assertEquals(SaveError.OutcomeUnknown, vm.row().saveError)

        // The comparison finds it.
        assertEquals("1000", vm.state.value.matches[1]?.group?.id)
        vm.save()
        advanceUntilIdle()
        assertEquals(1, server.created.size)
        assertEquals(SavedReceipt("1000", attached = true), vm.row().saved)
        assertEquals("j1000", attachments.uploads.single().first)
    }

    @Test
    fun `a stored payment the user refused is not taken for the lost creation`() = runTest {
        val vm = filled()
        server.unanswered += true
        vm.save()
        advanceUntilIdle()
        vm.setAsNew(1, true)
        assertEquals("1000", vm.row().refusedGroup)
        vm.save()
        advanceUntilIdle()
        assertEquals(2, server.created.size)
        assertEquals(SavedReceipt("1001", attached = false), vm.row().saved)
    }

    /** Receipts of 40 Kč for [merchants], compared with the stored transactions. */
    private fun TestScope.tickets(vararg merchants: String, repository: FireflyRepository = server): ReceiptsViewModel {
        val vm = viewModel(repository = repository)
        vm.onShared(shared(*merchants.mapIndexed { i, merchant -> "$merchant $i.jpg" }.toTypedArray()))
        merchants.forEachIndexed { i, merchant -> vm.onEdit(i + 1L, edit(merchant = merchant, amount = "40")) }
        merchants.indices.forEach { vm.setSelected(it + 1L, true) }
        advanceUntilIdle()
        return vm
    }

    private fun merchantOf(row: ReceiptRow) = server.groups.first { it.id == row.saved?.groupId }.first.destinationName

    /** The ticket went to the coffee and its own expense was missing. */
    @Test
    fun `a receipt does not take the transaction of another one for its own lost one`() = runTest {
        val vm = tickets("Dopravní podnik", "Kavárna Slavia")
        server.unanswered += listOf(false, true)
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.rows.all { it.saved == null && it.attempt != null })
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf("Dopravní podnik", "Kavárna Slavia"), vm.state.value.rows.map(::merchantOf))
        assertEquals(2, server.groups.size)
    }

    /** The blurred photo took the transaction of the second one, which was then stored again. */
    @Test
    fun `a receipt that was left out takes no lost creation of another one`() = runTest {
        val vm = tickets("Dopravní podnik", "Dopravní podnik", "Kavárna Slavia")
        vm.setSelected(1, false)
        server.unanswered += listOf(true, false)
        vm.save()
        advanceUntilIdle()
        assertEquals("1000", vm.state.value.attachTo(vm.row(1))?.group?.id)
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf(null, "1000", "1001"), vm.state.value.rows.map { it.saved?.groupId })
        assertEquals(2, server.groups.size)
    }

    /** Both files ended at the first ticket and the second one was never stored. */
    @Test
    fun `two equal receipts without an answer end in two transactions`() = runTest {
        val api = DuplicateAwareApi()
        val vm = tickets("Dopravní podnik", "Dopravní podnik", repository = remote(api))
        api.unanswered += listOf(true, false)
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.rows.all { it.saveError == SaveError.OutcomeUnknown })
        assertEquals(setOf("1000"), api.stored.keys)
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf("1000", "1001"), vm.state.value.rows.map { it.saved?.groupId })
        assertEquals(setOf("1000", "1001"), api.stored.keys)
        assertEquals(listOf("j1000", "j1001"), attachments.uploads.map { it.first })
    }

    @Test
    fun `the server's duplicate is not taken either when the user has refused it`() = runTest {
        val api = DuplicateAwareApi()
        val vm = tickets("Dopravní podnik", repository = remote(api))
        api.unanswered += true
        vm.save()
        advanceUntilIdle()
        vm.setAsNew(1, true)
        vm.save()
        advanceUntilIdle()
        assertEquals("1001", vm.row().saved?.groupId)
        assertEquals(setOf("1000", "1001"), api.stored.keys)
    }

    @Test
    fun `a payment to somebody else stored meanwhile is asked about, and the receipt created when it is not it`() = runTest {
        val vm = tickets("Dopravní podnik")
        server.unanswered += false
        vm.save()
        advanceUntilIdle()
        // Written on another phone after the last comparison.
        server.store("Kavárna Slavia", "40")
        vm.save()
        advanceUntilIdle()
        assertEquals(SaveError.PossibleCopy, vm.row().saveError)
        assertTrue(attachments.uploads.isEmpty())
        assertEquals("Kavárna Slavia", vm.state.value.attachTo(vm.row())?.split?.destinationName)
        assertTrue(vm.state.value.selectedRows.isEmpty())
        vm.setAsNew(1, true)
        vm.save()
        advanceUntilIdle()
        assertEquals("Dopravní podnik", merchantOf(vm.row()))
    }

    @Test
    fun `a lost creation stored late is found also after its repetition was refused`() = runTest {
        val vm = tickets("Lékárna U Lva")
        server.unanswered += false
        vm.save()
        advanceUntilIdle()
        server.createError = FireflyException.Validation("ne", emptyMap())
        vm.save()
        advanceUntilIdle()
        assertInstanceOf(SaveError.Failure::class.java, vm.row().saveError)
        assertNotNull(vm.row().attempt)
        server.store("Lékárna U Lva", "40")
        vm.save()
        advanceUntilIdle()
        assertEquals(SavedReceipt("1000", attached = false), vm.row().saved)
        assertEquals(1, server.groups.size)
    }

    @Test
    fun `a date changed and changed back while its days were loading does not stop the saving`() = runTest {
        val vm = filled()
        server.listGate = CompletableDeferred()
        vm.onEdit(1, edit().copy(date = LocalDate.of(2026, 11, 1)))
        advanceTimeBy(1_000)
        assertEquals(StoredCheck.Loading, vm.state.value.check)
        vm.onEdit(1, edit())
        assertEquals(StoredCheck.Ready, vm.state.value.check)
        server.listGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(StoredCheck.Ready, vm.state.value.check)
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun `select all leaves a doubtful reading to the user`() = runTest {
        val vm = viewModel(FakeAi(ready = true))
        vm.onShared(shared("a.jpg"))
        advanceUntilIdle()
        assertTrue(vm.row().needsCheck)
        vm.setAllSelected(true)
        assertTrue(vm.state.value.selectedRows.isEmpty())
        vm.setSelected(1, true)
        assertEquals(1, vm.state.value.selectedRows.size)
    }

    @Test
    fun `an unanswered receipt is not read again before it is looked up`() = runTest {
        val vm = viewModel(FakeAi(ready = true, consent = false))
        vm.onPhotoTaken(file("a.jpg"))
        vm.onConsentDismissed()
        vm.onEdit(1, edit())
        advanceUntilIdle()
        assertEquals(1, vm.state.value.readableRows.size)
        server.unanswered += false
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.readableRows.isEmpty())
    }

    @Test
    fun `a lost creation that was not stored is sent again`() = runTest {
        val vm = filled()
        server.createError = FireflyException.Network(IOException())
        vm.save()
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()
        assertEquals(2, server.created.size)
        assertEquals(1, server.groups.size)
        assertNotNull(vm.row().saved)
    }

    @Test
    fun `an unanswered creation cannot be edited before it is looked up`() = runTest {
        val vm = filled()
        server.createError = FireflyException.Network(IOException())
        vm.save()
        advanceUntilIdle()
        val amount = vm.row().amount
        vm.onEdit(1, edit(amount = "999"))
        assertEquals(amount, vm.row().amount)
    }

    @Test
    fun `select all skips a possible second copy`() = runTest {
        val vm = viewModel()
        vm.onShared(shared("a.jpg", "b.jpg"))
        vm.onEdit(1, edit())
        vm.onEdit(2, edit())
        advanceUntilIdle()
        vm.setAllSelected(true)
        assertEquals(listOf(1L), vm.state.value.selectedRows.map { it.key })
        vm.setSelected(2, true)
        assertEquals(2, vm.state.value.selectedRows.size)
    }

    @Test
    fun `read all leaves receipts filled in by hand alone`() = runTest {
        val vm = viewModel(FakeAi(ready = true, consent = false))
        vm.onShared(shared("a.jpg", "b.jpg"))
        vm.onConsentDismissed()
        vm.onEdit(1, edit(merchant = "Rucne"))
        vm.onReadAll()
        vm.onConsentAgreed()
        advanceUntilIdle()
        assertEquals(listOf("Rucne", "Albert"), vm.state.value.rows.map { it.merchant })
    }

    @Test
    fun `a refused row stays selected and the others are saved`() = runTest {
        val vm = viewModel()
        vm.onShared(shared("a.jpg", "b.jpg"))
        vm.onEdit(1, edit(merchant = "Prvni"))
        vm.onEdit(2, edit(merchant = "Druhy", amount = "50"))
        advanceUntilIdle()
        server.createError = FireflyException.Validation("ne", emptyMap())
        vm.save()
        advanceUntilIdle()

        assertNull(vm.row(1).saved)
        assertNull(vm.row(1).attempt)
        assertNotNull(vm.row(2).saved)
        assertEquals(listOf(1L), vm.state.value.selectedRows.map { it.key })
        assertEquals(SaveSummary(created = 1, attached = 0, failed = 1), vm.state.value.summary)
    }

    @Test
    fun `a backup being restored ends the saving, and the rest stays selected`() = runTest {
        val vm = viewModel()
        vm.onShared(shared("a.jpg", "b.jpg"))
        vm.onEdit(1, edit(merchant = "Prvni"))
        vm.onEdit(2, edit(merchant = "Druhy", amount = "50"))
        advanceUntilIdle()
        server.createError = FireflyException.LocalData(FireflyException.LocalData.Reason.RESTORING)
        vm.save()
        advanceUntilIdle()

        assertEquals(1, server.created.size, "the second one was not even tried")
        assertEquals(listOf(1L, 2L), vm.state.value.selectedRows.map { it.key })
        assertEquals(SaveSummary(created = 0, attached = 0, failed = 1), vm.state.value.summary)
    }

    @Test
    fun `saving waits for the stored transactions, also after a failed load`() = runTest {
        server.listError = FireflyException.Network(IOException())
        val vm = filled()
        assertInstanceOf(StoredCheck.Failed::class.java, vm.state.value.check)
        vm.save()
        advanceUntilIdle()
        assertTrue(server.created.isEmpty())

        server.listError = null
        vm.onRetryCheck()
        assertEquals(StoredCheck.Loading, vm.state.value.check)
        advanceUntilIdle()
        assertEquals(StoredCheck.Ready, vm.state.value.check)
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun `stopping finishes the row that is being saved`() = runTest {
        val vm = viewModel()
        vm.onShared(shared("a.jpg", "b.jpg"))
        vm.onEdit(1, edit(merchant = "Prvni"))
        vm.onEdit(2, edit(merchant = "Druhy", amount = "50"))
        advanceUntilIdle()
        attachments.gate = CompletableDeferred()
        vm.save()
        assertEquals(1L, vm.state.value.savingKey)
        // Nothing can be changed or removed meanwhile.
        vm.removeRow(2)
        vm.setSelected(2, false)
        assertEquals(2, vm.state.value.rows.size)
        vm.onStopSaving()
        attachments.gate?.complete(Unit)
        advanceUntilIdle()

        assertNotNull(vm.row(1).saved)
        assertNull(vm.row(2).saved)
        assertEquals(listOf(2L), vm.state.value.selectedRows.map { it.key })
        assertEquals(1, server.created.size)
    }

    @Test
    fun `a receipt whose file is gone creates nothing`() = runTest {
        val vm = filled()
        vm.row().file.delete()
        vm.save()
        advanceUntilIdle()
        assertEquals(SaveError.FileMissing, vm.row().saveError)
        assertTrue(server.created.isEmpty())
    }
}
