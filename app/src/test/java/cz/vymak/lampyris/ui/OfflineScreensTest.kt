package cz.vymak.lampyris.ui

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import cz.vymak.lampyris.data.attachments.RoutingAttachmentRepository
import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.local.LocalAttachmentRepository
import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.LocalManagementRepository
import cz.vymak.lampyris.data.local.MemoryStore
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.editor.EditorEvent
import cz.vymak.lampyris.ui.editor.EditorField
import cz.vymak.lampyris.ui.editor.EditorFiles
import cz.vymak.lampyris.ui.editor.EmptyPicker
import cz.vymak.lampyris.ui.editor.TransactionEditorViewModel
import cz.vymak.lampyris.ui.editor.emptyPicker
import cz.vymak.lampyris.ui.editor.newAccountTypes
import cz.vymak.lampyris.ui.editor.PickerTarget as EditorTarget
import cz.vymak.lampyris.ui.history.TransactionHistoryStore
import cz.vymak.lampyris.ui.piggybanks.PiggyBankEditorEvent
import cz.vymak.lampyris.ui.piggybanks.PiggyBankEditorViewModel
import cz.vymak.lampyris.ui.receipts.ReceiptEdit
import cz.vymak.lampyris.ui.receipts.ReceiptFiles
import cz.vymak.lampyris.ui.receipts.ReceiptsViewModel
import cz.vymak.lampyris.ui.receipts.SaveSummary
import cz.vymak.lampyris.ui.recurrences.EmptyAccounts
import cz.vymak.lampyris.ui.recurrences.PickerTarget
import cz.vymak.lampyris.ui.recurrences.RecurrenceEditorEvent
import cz.vymak.lampyris.ui.recurrences.RecurrenceEditorViewModel
import cz.vymak.lampyris.ui.recurrences.emptyAccounts
import cz.vymak.lampyris.ui.recurrences.newAccountTypes
import cz.vymak.lampyris.ui.subscriptions.MatchingRuleTexts
import cz.vymak.lampyris.ui.subscriptions.SubscriptionEditorEvent
import cz.vymak.lampyris.ui.subscriptions.SubscriptionEditorViewModel
import cz.vymak.lampyris.ui.year.YearViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The screens over the real data of the offline mode, from an empty phone on: every function a server has works, what is
 * saved is there after a restart, and a user without an account gets to one without losing what they typed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineScreensTest {

    private val zone = ZoneId.of("Europe/Prague")
    private val clock = Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), zone)
    private val today = LocalDate.of(2026, 12, 20)
    private val store = MemoryStore()

    @TempDir
    lateinit var directory: File

    private lateinit var repository: LocalFireflyRepository
    private lateinit var management: LocalManagementRepository
    private lateinit var stored: LocalAttachmentRepository

    /** As in the app: routed by the connection mode, which is what used to leave the files out. */
    private lateinit var attachments: AttachmentRepository

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        restart()
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun restart() {
        repository = LocalFireflyRepository(store, LocalFiles(File(directory, "files")), clock)
        management = LocalManagementRepository(repository)
        stored = LocalAttachmentRepository(repository, clock)
        attachments = RoutingAttachmentRepository(settings, remote = NoAttachments, demo = NoAttachments, local = stored)
    }

    // ---- Fakes around the data ----

    private object NoAttachments : AttachmentRepository by unsupported<AttachmentRepository>() {
        override val changes: SharedFlow<Unit> = MutableSharedFlow()
    }

    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.LOCAL))
    }

    private val ai = object : AiRepository by unsupported<AiRepository>() {
        override val settings: Flow<AiSettings> = MutableStateFlow(AiSettings())
    }

    private object PlainEditorFiles : EditorFiles {
        override fun uriFor(file: File): Uri = throw UnsupportedOperationException()
        override suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File = throw UnsupportedOperationException()
        override suspend fun copyToCache(uri: Uri): CachedFile = throw UnsupportedOperationException()
        override fun cleanCache(keep: Set<File>) = Unit
        override val attachmentMimeTypes = arrayOf("application/pdf", "image/jpeg")
    }

    private object PlainReceiptFiles : ReceiptFiles {
        override suspend fun displayName(uri: Uri) = "soubor"
        override suspend fun copyToCache(uri: Uri): CachedFile = throw UnsupportedOperationException()
        override suspend fun digest(file: File): String = file.readText()
        override suspend fun readBytes(file: File): ByteArray = file.readBytes()
        override suspend fun downscaledJpeg(file: File) = File(file.parentFile, "small-${file.name}").also { file.copyTo(it) }
    }

    // ---- Helpers ----

    /** The data is read and written on other threads, the screens live on the test's one. */
    private fun TestScope.waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        advanceUntilIdle()
        while (!condition()) {
            check(System.nanoTime() < end) { "still waiting for: $what" }
            Thread.sleep(2)
            advanceUntilIdle()
        }
    }

    /** The screen's events, collected like the screen does (backgroundScope would not be run by advanceUntilIdle). */
    private fun <T> TestScope.collected(events: Flow<T>): Channel<T> {
        val received = Channel<T>(Channel.UNLIMITED)
        CoroutineScope(StandardTestDispatcher(testScheduler)).launch { events.collect { received.send(it) } }
        return received
    }

    private fun <T> TestScope.next(events: Channel<T>): T {
        var event: T? = null
        waitFor("an event") { events.tryReceive().getOrNull()?.also { event = it } != null }
        return event!!
    }

    private fun file(name: String, content: String = name) = File(directory, name).apply { writeText("%PDF$content") }

    private suspend fun account(name: String, type: AccountType = AccountType.ASSET, opening: String? = "1000") = management.createAccount(
        AccountDraft(
            name = name,
            type = type,
            role = AccountRole.DEFAULT.takeIf { type == AccountType.ASSET },
            openingBalance = opening?.let(::BigDecimal),
            openingBalanceDate = opening?.let { LocalDate.of(2026, 1, 1) },
        ),
    )

    private suspend fun expense(from: Account, amount: String, day: LocalDate = today): TransactionGroup = repository.createTransaction(
        TransactionDraft(
            type = TransactionType.WITHDRAWAL,
            splits = listOf(
                SplitDraft(
                    date = day.atTime(12, 0).atZone(zone).toOffsetDateTime(),
                    amount = BigDecimal(amount),
                    description = "Nákup",
                    sourceId = from.id,
                    destinationName = "Obchod",
                ),
            ),
        ),
    )

    private suspend fun withdrawals(): List<TransactionGroup> = repository.transactions(1, TransactionListType.WITHDRAWAL).items

    // ---- Receipts ----

    private fun receipts(files: AttachmentRepository = attachments) = ReceiptsViewModel(
        repository = repository,
        attachments = files,
        ai = ai,
        files = PlainReceiptFiles,
        defaultAccountId = { null },
        now = { LocalDateTime.of(2026, 12, 20, 12, 0) },
    )

    private fun receipt(account: String, merchant: String, amount: String) = ReceiptEdit(
        date = today, amount = amount, foreignAmount = "", merchant = merchant, merchantId = null, description = "",
        accountId = account, category = "", budgetId = null, notes = "",
    )

    /** One more photo in the batch, filled in by hand. */
    private fun TestScope.add(vm: ReceiptsViewModel, photo: String, edit: ReceiptEdit): Long {
        val before = vm.state.value.rows.size
        vm.onPhotoTaken(file(photo))
        waitFor("the photo") { vm.state.value.rows.size == before + 1 && vm.state.value.accountList.isNotEmpty() }
        val key = vm.state.value.rows.last().key
        vm.onEdit(key, edit)
        return key
    }

    private fun TestScope.save(vm: ReceiptsViewModel): SaveSummary {
        waitFor("the comparison") { vm.state.value.canSave }
        vm.save()
        waitFor("the saving") { vm.state.value.summary != null && !vm.state.value.saving }
        return vm.state.value.summary!!
    }

    @Test
    fun `receipts are attached to the stored payment or to a new one`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        val paid = expense(bank, "250.50")
        val vm = receipts()
        add(vm, "a.jpg", receipt(bank.id, "Obchod", "250,50"))
        add(vm, "b.jpg", receipt(bank.id, "Lékárna", "99"))
        waitFor("both rows") { vm.state.value.selectedRows.size == 2 && vm.state.value.canSave }
        assertEquals(SaveSummary(created = 1, attached = 1, failed = 0), save(vm))
        restart()

        val file = stored.transactionAttachments(paid.id).single()
        assertEquals(paid.splits.single().journalId, file.journalId)
        assertTrue(repository.transaction(paid.id).splits.single().hasAttachments)
        val pharmacy = withdrawals().single { it.id != paid.id }
        assertEquals("Lékárna", pharmacy.splits.single().destinationName)
        val copy = File(directory, "copy")
        stored.download(stored.transactionAttachments(pharmacy.id).single().id, copy)
        assertEquals("%PDFb.jpg", copy.readText())
    }

    @Test
    fun `a second receipt of the same payment is not chosen by itself`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        val paid = expense(bank, "250.50")
        val first = receipts()
        add(first, "a.jpg", receipt(bank.id, "Obchod", "250,50"))
        save(first)
        restart()

        val vm = receipts()
        val key = add(vm, "b.jpg", receipt(bank.id, "Obchod", "250,50"))
        waitFor("the match") { vm.state.value.matches[key] != null }
        val state = vm.state.value
        assertEquals(paid.id, state.matches.getValue(key).group.id)
        assertTrue(state.matches.getValue(key).hasAttachments)
        assertTrue(state.isFlagged(state.rows.single()))
        assertTrue(state.selectedRows.isEmpty())
    }

    @Test
    fun `a receipt that was not stored is reported and saving it again adds no second payment`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        var fails = true
        val flaky = object : AttachmentRepository by stored {
            override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
                if (fails) throw FireflyException.LocalData(FireflyException.LocalData.Reason.NOT_SAVED)
                return stored.upload(journalId, file, fileName, title)
            }
        }
        val vm = receipts(flaky)
        val key = add(vm, "a.jpg", receipt(bank.id, "Lékárna", "99"))
        assertEquals(SaveSummary(created = 0, attached = 0, failed = 1), save(vm))
        assertTrue(vm.state.value.rows.single { it.key == key }.saveError != null)

        fails = false
        waitFor("another try") { vm.state.value.canSave }
        vm.save()
        waitFor("the second saving") { vm.state.value.rows.single().saved != null && !vm.state.value.saving }
        restart()
        assertEquals(1, stored.transactionAttachments(withdrawals().single().id).size)
    }

    @Test
    fun `receipts taken before there was an account get the first one`() = runTest {
        repository.create("CZK")
        val vm = receipts()
        waitFor("no account") { vm.state.value.hasNoAccount }
        vm.onPhotoTaken(file("a.jpg"))
        waitFor("the photo") { vm.state.value.rows.isNotEmpty() }
        val key = vm.state.value.rows.single().key
        vm.onEdit(key, receipt("", "Lékárna", "99"))
        assertTrue(vm.state.value.selectedRows.isEmpty())

        val bank = account("Banka")
        vm.onAccountCreated()
        waitFor("the account") { vm.state.value.rows.single().accountId == bank.id }
        assertFalse(vm.state.value.hasNoAccount)
        assertEquals("99", vm.state.value.rows.single().amount)
        assertEquals(1, save(vm).created)
    }

    // ---- The transaction editor ----

    private fun editor(type: TransactionType = TransactionType.WITHDRAWAL) = TransactionEditorViewModel(
        repository = repository,
        settingsRepository = settings,
        ai = ai,
        attachments = attachments,
        files = PlainEditorFiles,
        transactionId = null,
        initialType = type.name,
        initialAccountId = null,
        duplicateOf = null,
    )

    private fun TransactionEditorViewModel.search(scope: TestScope, query: String): EmptyPicker? {
        onAccountPickerQueryChange(query)
        scope.waitFor("the accounts") { state.value.picker?.resultsQuery == query && state.value.picker?.searching == false }
        return state.value.emptyPicker()
    }

    @Test
    fun `without an account the editor leads to a new one and keeps the form`() = runTest {
        repository.create("CZK")
        val vm = editor()
        val events = collected(vm.events)
        val key = vm.state.value.form.splits.single().key
        vm.onAmountChange(key, "249")
        vm.onDescriptionChange(key, "Oběd")
        vm.onCounterpartyChange(key, "Bistro")

        vm.onOpenAccountPicker(EditorTarget.ASSET)
        assertNull(vm.state.value.emptyPicker(), "nothing is claimed before the accounts are read")
        waitFor("the accounts") { vm.state.value.picker?.results is LoadState.Success }
        assertEquals(EmptyPicker.NO_ACCOUNT, vm.state.value.emptyPicker())
        assertEquals(EmptyPicker.NO_MATCH, vm.search(this, "banka"))
        vm.onAccountPickerQueryChange("")
        // The list still answers the deleted text.
        assertEquals(EmptyPicker.NO_MATCH, vm.state.value.emptyPicker())
        assertEquals(EmptyPicker.NO_ACCOUNT, vm.search(this, ""))
        assertEquals(listOf(AccountType.ASSET, AccountType.LIABILITY), vm.state.value.form.newAccountTypes(EditorTarget.ASSET))

        vm.onAccountPickerDismiss()
        val bank = account("Banka")
        vm.onAccountCreated(EditorTarget.ASSET, bank.id)
        waitFor("the account") { !vm.state.value.form.asset.isBlank }
        val form = vm.state.value.form
        assertEquals(bank.id to "Banka", form.asset.id to form.asset.text)
        assertEquals(listOf("249", "Oběd", "Bistro"), form.splits.single().let { listOf(it.amount, it.description, it.counterparty.text) })
        assertNull(vm.state.value.errors.keys.firstOrNull { it.field == EditorField.ASSET })

        vm.onSave()
        assertTrue(next(events) is EditorEvent.Saved)
        restart()
        assertEquals("Oběd", withdrawals().single().splits.single().description)
    }

    @Test
    fun `a transfer with one account asks for another one of its kind`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        val vm = editor(TransactionType.TRANSFER)
        vm.onAccountCreated(EditorTarget.ASSET, bank.id)
        waitFor("the source") { vm.state.value.form.asset.id == bank.id }
        vm.onOpenAccountPicker(EditorTarget.DESTINATION)
        waitFor("the accounts") { vm.state.value.picker?.results is LoadState.Success }
        assertEquals(EmptyPicker.NO_OTHER_ACCOUNT, vm.state.value.emptyPicker())
        assertEquals(listOf(AccountType.ASSET), vm.state.value.form.newAccountTypes(EditorTarget.DESTINATION))
        val savings = account("Spoření")
        vm.onAccountPickerDismiss()
        vm.onAccountCreated(EditorTarget.DESTINATION, savings.id)
        waitFor("the destination") { vm.state.value.form.destination.id == savings.id }
        assertEquals(bank.id, vm.state.value.form.asset.id)

        // Money from a liability can only go to another one: an asset account would not be offered then.
        val loan = vm.state.value.form.copy(asset = vm.state.value.form.asset.copy(type = "Loan"))
        assertEquals(listOf(AccountType.LIABILITY), loan.newAccountTypes(EditorTarget.DESTINATION))
    }

    @Test
    fun `files added in the editor belong to the first split`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        val vm = editor()
        val events = collected(vm.events)
        vm.onAccountCreated(EditorTarget.ASSET, bank.id)
        vm.onSharedFileAttached(file("faktura.pdf"), "faktura.pdf", "application/pdf")
        waitFor("the file") { vm.state.value.pendingAttachments.size == 1 && !vm.state.value.form.asset.isBlank }
        val first = vm.state.value.form.splits.single().key
        vm.onAmountChange(first, "100")
        vm.onDescriptionChange(first, "Papír")
        vm.onSave()
        val saved = next(events) as EditorEvent.Saved
        assertNull(vm.state.value.uploadFailure)
        restart()

        val group = repository.transaction(saved.transactionId)
        val file = stored.transactionAttachments(group.id).single()
        assertEquals("faktura.pdf" to group.splits.first().journalId, file.filename to file.journalId)
        assertTrue(group.splits.first().hasAttachments)
    }

    // ---- Recurring transactions and piggy banks ----

    @Test
    fun `a recurring payment gets its account and its payee without losing the form`() = runTest {
        repository.create("CZK")
        val vm = RecurrenceEditorViewModel(repository, management, recurrenceId = null, today = { today })
        val events = collected(vm.events)
        vm.onTitleChange("Nájem")
        vm.onAmountChange("12000")
        vm.onOpenPicker(PickerTarget.SOURCE)
        assertNull(vm.state.value.emptyAccounts(), "nothing is claimed before the accounts are read")
        waitFor("the accounts") { vm.state.value.picker?.results is LoadState.Success }
        assertEquals(EmptyAccounts.NO_ACCOUNT, vm.state.value.emptyAccounts())
        assertEquals(listOf(AccountType.ASSET, AccountType.LIABILITY), vm.state.value.form.newAccountTypes(PickerTarget.SOURCE))
        vm.onPickerDismiss()
        vm.onAccountCreated(PickerTarget.SOURCE, account("Banka").id)
        waitFor("the source") { vm.state.value.form.source?.name == "Banka" }

        vm.onOpenPicker(PickerTarget.DESTINATION)
        waitFor("the payees") { vm.state.value.picker?.results is LoadState.Success }
        assertEquals(EmptyAccounts.NO_COUNTERPARTY, vm.state.value.emptyAccounts())
        assertEquals(listOf(AccountType.EXPENSE, AccountType.LIABILITY), vm.state.value.form.newAccountTypes(PickerTarget.DESTINATION))
        vm.onPickerDismiss()
        vm.onAccountCreated(PickerTarget.DESTINATION, account("Pronajímatel", AccountType.EXPENSE, opening = null).id)
        waitFor("the payee") { vm.state.value.form.destination?.name == "Pronajímatel" }
        assertTrue(vm.state.value.form.newAccountTypes(PickerTarget.CATEGORY).isEmpty())

        vm.onSave()
        assertTrue(next(events) is RecurrenceEditorEvent.Saved)
        restart()
        val split = management.recurrences().single().transactions.single()
        assertEquals("Banka" to "Pronajímatel", split.sourceName to split.destinationName)
        assertEquals(0, BigDecimal("12000").compareTo(split.amount))
    }

    @Test
    fun `a piggy bank is linked to the account created for it`() = runTest {
        repository.create("CZK")
        val vm = PiggyBankEditorViewModel(management, repository, piggyBankId = null, today = { today })
        val events = collected(vm.events)
        waitFor("the form") { vm.state.value.isLoaded }
        assertTrue(vm.state.value.accounts.isEmpty())
        vm.onNameChange("Dovolená")
        vm.onHasTargetChange(false)
        val bank = account("Banka")
        vm.onAccountCreated(bank.id)
        waitFor("the account") { vm.state.value.accounts.isNotEmpty() }
        assertEquals("Dovolená" to listOf(bank.id), vm.state.value.form.let { it.name to it.accountIds })
        // Handed over twice (a rotation), it stays linked.
        vm.onAccountCreated(bank.id)
        advanceUntilIdle()
        vm.onSave()
        assertTrue(next(events) is PiggyBankEditorEvent.Saved)
        restart()
        assertEquals(bank.id, repository.piggyBanks().single().accounts.single().accountId)
    }

    // ---- Subscriptions ----

    private fun subscriptionEditor(id: String, datesRemovable: Boolean) = SubscriptionEditorViewModel(
        management = management,
        repository = repository,
        subscriptionId = id,
        ruleTexts = MatchingRuleTexts("%1\$s", "", "Pravidla", ""),
        today = { today },
        datesRemovable = datesRemovable,
    )

    @Test
    fun `a saved end or renewal date can be removed again`() = runTest {
        repository.create("CZK")
        val id = management.createSubscription(
            SubscriptionDraft(
                name = "Netflix", amountMin = BigDecimal("259"), amountMax = BigDecimal("259"), date = LocalDate.of(2026, 1, 5),
                repeatFrequency = RepeatFrequency.MONTHLY, endDate = LocalDate.of(2027, 6, 30), extensionDate = LocalDate.of(2027, 1, 31),
            ),
        ).id
        val vm = subscriptionEditor(id, datesRemovable = true)
        val events = collected(vm.events)
        waitFor("the subscription") { vm.state.value.isLoaded }
        assertFalse(vm.state.value.endDateLocked || vm.state.value.extensionDateLocked || vm.state.value.setsPermanentDate)
        vm.onEndDateChange(null)
        vm.onExtensionDateChange(null)
        assertNull(vm.state.value.form.endDate ?: vm.state.value.form.extensionDate)
        vm.onSave()
        assertTrue(next(events) is SubscriptionEditorEvent.Saved)
        restart()
        val draft = management.subscriptionDraft(id)
        assertNull(draft.endDate ?: draft.extensionDate)
    }

    @Test
    fun `against a server a saved date stays, its API cannot remove it`() = runTest {
        repository.create("CZK")
        val end = LocalDate.of(2027, 6, 30)
        val id = management.createSubscription(
            SubscriptionDraft(
                name = "Netflix", amountMin = BigDecimal("259"), amountMax = BigDecimal("259"), date = LocalDate.of(2026, 1, 5),
                repeatFrequency = RepeatFrequency.MONTHLY, endDate = end,
            ),
        ).id
        val vm = subscriptionEditor(id, datesRemovable = false)
        waitFor("the subscription") { vm.state.value.isLoaded }
        assertTrue(vm.state.value.endDateLocked)
        vm.onEndDateChange(null)
        assertEquals(end, vm.state.value.form.endDate)
        vm.onExtensionDateChange(LocalDate.of(2027, 1, 31))
        assertTrue(vm.state.value.setsPermanentDate)
        vm.onExtensionDateChange(null)
        assertNull(vm.state.value.form.extensionDate)
    }

    // ---- The year in figures ----

    @Test
    fun `an empty year sends to another one only when there is something`() = runTest {
        repository.create("CZK")
        val bank = account("Banka")
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        fun year() = YearViewModel(
            repository, DemoExtrasRepository(repository), TransactionHistoryStore(repository, scope, today = { today }), SavedStateHandle(),
            directory, drawPicture = { _, _ -> }, today = { today },
        )
        val vm = year()
        waitFor("the year") { vm.state.value.content is LoadState.Success }
        // The account and its opening balance are no transactions of the user.
        assertEquals(true to true, vm.state.value.content.dataOrNull?.let { it.isEmpty to it.nothingYet })
        vm.move(-1)
        waitFor("the year before") { vm.state.value.content is LoadState.Success }
        assertEquals(true, vm.state.value.content.dataOrNull?.nothingYet)

        expense(bank, "100", LocalDate.of(2024, 5, 5))
        val again = year()
        waitFor("the year") { again.state.value.content is LoadState.Success }
        assertEquals(true to false, again.state.value.content.dataOrNull?.let { it.isEmpty to it.nothingYet })
        scope.cancel()
    }
}

private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T
