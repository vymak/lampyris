package cz.vymak.lampyris.ui.editor

import android.net.Uri
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.TestScreens
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** The editor and a server that stores a transaction (or not) without the answer ever coming back. */
@OptIn(ExperimentalCoroutinesApi::class)
class LostAnswerTest {

    @JvmField
    @RegisterExtension
    val screens = TestScreens()

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.SERVER))
    }
    private val ai = object : AiRepository by unsupported<AiRepository>() {
        override val settings: Flow<AiSettings> = MutableStateFlow(AiSettings())
    }

    private object NoFiles : EditorFiles {
        override fun uriFor(file: File): Uri = throw UnsupportedOperationException()
        override suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File = throw UnsupportedOperationException()
        override suspend fun copyToCache(uri: Uri): CachedFile = throw UnsupportedOperationException()
        override fun cleanCache(keep: Set<File>) = Unit
        override val attachmentMimeTypes = arrayOf("application/pdf")
    }

    private class Sent(val draft: TransactionDraft, val earlier: CreateAttempt?)

    /** The phone's ledger as a server: every create goes through [answer]; what was sent is in [sent]. */
    private inner class Server(var answer: suspend (Int) -> Unit) : FireflyRepository by phone.repository {
        val sent = mutableListOf<Sent>()
        var subscriptions: () -> List<Subscription> = { emptyList() }

        override suspend fun createTransaction(
            draft: TransactionDraft,
            earlier: CreateAttempt?,
            onSend: (CreateAttempt) -> Unit,
        ): TransactionGroup {
            sent += Sent(draft, earlier)
            if (earlier == null) onSend(attempt(sent.size))
            answer(sent.size)
            return phone.repository.createTransaction(draft)
        }

        override suspend fun subscriptions(start: LocalDate, end: LocalDate) = subscriptions()
    }

    private fun attempt(number: Int) = CreateAttempt("https://firefly.test", 1_000L + number, "request $number")

    private fun lost(): Nothing = throw FireflyException.Network(IOException("timeout"))

    private fun TestScope.waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        advanceUntilIdle()
        while (!condition()) {
            check(System.nanoTime() < end) { "still waiting for: $what" }
            Thread.sleep(2)
            advanceUntilIdle()
        }
    }

    private fun TestScope.collected(vm: TransactionEditorViewModel): Channel<EditorEvent> {
        val received = Channel<EditorEvent>(Channel.UNLIMITED)
        CoroutineScope(StandardTestDispatcher(testScheduler)).launch { vm.events.collect { received.send(it) } }
        return received
    }

    private fun TestScope.next(events: Channel<EditorEvent>): EditorEvent {
        var event: EditorEvent? = null
        waitFor("an event") { events.tryReceive().getOrNull()?.also { event = it } != null }
        return event!!
    }

    private fun editor(server: FireflyRepository, account: String? = null, duplicateOf: String? = null, restored: String? = null) =
        screens.open(
            TransactionEditorViewModel(
                repository = server, settingsRepository = settings, ai = ai, attachments = phone.attachments, files = NoFiles,
                transactionId = null, initialType = null, initialAccountId = account, duplicateOf = duplicateOf, server = true, restored = restored,
            ),
        )

    private val TransactionEditorViewModel.split get() = state.value.form.splits.single()

    private suspend fun bank(): Account {
        phone.repository.create("CZK")
        return phone.account("Banka", "10000")
    }

    private fun TestScope.filled(vm: TransactionEditorViewModel): Channel<EditorEvent> {
        waitFor("the account") { !vm.state.value.form.asset.isBlank }
        vm.onAmountChange(vm.split.key, "85")
        vm.onDescriptionChange(vm.split.key, "Káva")
        vm.onCounterpartyChange(vm.split.key, "Nová kavárna")
        return collected(vm)
    }

    private val outcomeUnknown = EditorEvent.Message(R.string.editor_save_outcome_unknown, long = true)

    @Test
    fun `saved again without a change it is the same attempt, also when its new payee is known by now`() = runTest {
        val bank = bank()
        val server = Server { if (it < 3) lost() }
        val vm = editor(server, bank.id)
        val events = filled(vm)
        repeat(2) { round ->
            vm.onSave()
            assertEquals(outcomeUnknown, next(events), "round $round")
            // The first attempt has created the payee, and touching the field finds it.
            if (round == 0) phone.management.createAccount(AccountDraft(name = "Nová kavárna", type = AccountType.EXPENSE))
            vm.onFieldFocus(FieldKey(EditorField.COUNTERPARTY, vm.split.key), focused = true)
            waitFor("the suggestions") { vm.state.value.suggestions != null }
            vm.onFieldFocus(FieldKey(EditorField.COUNTERPARTY, vm.split.key), focused = false)
        }
        vm.onSave()
        assertTrue(next(events) is EditorEvent.Saved)
        assertEquals(listOf(null, attempt(1), attempt(1)), server.sent.map { it.earlier })
        assertEquals(1, server.sent.map { it.draft }.distinct().size)
        assertNull(vm.snapshotToSave(), "stored: nothing to restore")
    }

    /** What the user sees has not changed, whatever the form remembers beside it. */
    @Test
    fun `the same values entered again are no change`() = runTest {
        val bank = bank()
        val shop = phone.management.createAccount(AccountDraft(name = "Pekárna", type = AccountType.EXPENSE))
        val server = Server { lost() }
        val vm = editor(server, bank.id)
        val events = filled(vm)
        vm.onCounterpartyPick(vm.split.key, SuggestionItem(shop.id, "Pekárna", API_TYPE_EXPENSE))
        vm.onTagInputChange(vm.split.key, "snídaně, práce")
        val again = listOf<() -> Unit>(
            { },
            // The balance next to the account has moved: the first attempt was stored.
            { vm.onAccountPick(PickerTarget.ASSET, AccountSuggestion(bank.id, "Banka", "Banka (9 915,00 Kč)", API_TYPE_ASSET, bank.currency)) },
            { vm.onTagRemove(vm.split.key, "snídaně"); vm.onTagInputChange(vm.split.key, "snídaně") },
            { vm.onDescriptionChange(vm.split.key, "Káva ") },
            { vm.onAmountChange(vm.split.key, "85,00") },
            { vm.onCounterpartyChange(vm.split.key, "Pek"); vm.onCounterpartyPick(vm.split.key, SuggestionItem(shop.id, "Pekárna", API_TYPE_EXPENSE)) },
        )
        for (enter in again) {
            enter()
            assertEquals(server.sent.isNotEmpty(), decodeEditorSnapshot(vm.snapshotToSave())!!.attempt != null)
            vm.onSave()
            assertEquals(outcomeUnknown, next(events))
        }
        assertEquals(listOf(null) + List(again.size - 1) { attempt(1) }, server.sent.map { it.earlier })
        // Another account is another transaction.
        vm.onAccountPick(PickerTarget.ASSET, AccountSuggestion("999", "Banka", null, API_TYPE_ASSET, bank.currency))
        vm.onSave()
        assertEquals(outcomeUnknown, next(events))
        assertNull(server.sent.last().earlier)
    }

    /** The lost attempt has created the payee, so the list offers it now. */
    @Test
    fun `a payee that was typed and is picked now is the same one`() = runTest {
        val bank = bank()
        val server = Server { lost() }
        val vm = editor(server, bank.id)
        val events = filled(vm)
        vm.onSave()
        assertEquals(outcomeUnknown, next(events))
        vm.onCounterpartyPick(vm.split.key, SuggestionItem("77", "Nová kavárna", API_TYPE_EXPENSE))
        assertNotNull(decodeEditorSnapshot(vm.snapshotToSave())!!.attempt)
        vm.onSave()
        assertEquals(outcomeUnknown, next(events))
        assertEquals(attempt(1), server.sent.last().earlier)
        vm.onCounterpartyPick(vm.split.key, SuggestionItem("78", "Nová kavárna Brno", API_TYPE_EXPENSE))
        vm.onSave()
        assertEquals(outcomeUnknown, next(events))
        assertNull(server.sent.last().earlier)
    }

    @Test
    fun `a changed form is a new transaction, and the first one is recognised when it comes back`() = runTest {
        val bank = bank()
        val server = Server { lost() }
        val vm = editor(server, bank.id)
        val events = filled(vm)
        for (amount in listOf("85", "90", "85", "90")) {
            vm.onAmountChange(vm.split.key, amount)
            vm.onSave()
            assertEquals(outcomeUnknown, next(events))
        }
        assertEquals(listOf(null, null, attempt(1), attempt(2)), server.sent.map { it.earlier })

        // Refused: this one is certainly not stored, but the attempts before it are as open as they were.
        server.answer = { throw FireflyException.Validation("no", mapOf("transactions.0.amount" to listOf("no"))) }
        for (amount in listOf("95", "95", "85", "85")) {
            vm.onAmountChange(vm.split.key, amount)
            vm.onSave()
            assertEquals(EditorEvent.Message(R.string.editor_fix_errors), next(events))
        }
        assertEquals(listOf(null, null, attempt(1), attempt(1)), server.sent.drop(4).map { it.earlier })
    }

    @Test
    fun `the end of the process while saving loses neither the form nor the attempt`() = runTest {
        val bank = bank()
        val server = Server { CompletableDeferred<Unit>().await() }
        val before = editor(server, bank.id)
        filled(before)
        assertNull(decodeEditorSnapshot(before.snapshotToSave())!!.attempt)
        before.onSave()
        waitFor("the request") { server.sent.size == 1 }
        assertTrue(before.state.value.saving)
        val kept = before.snapshotToSave()

        server.answer = {}
        val after = editor(server, bank.id, restored = kept)
        val events = collected(after)
        assertEquals(outcomeUnknown, next(events), "nobody has seen the outcome")
        assertEquals(before.state.value.form, after.state.value.form)
        assertFalse(after.state.value.saving)
        assertNotNull(decodeEditorSnapshot(after.snapshotToSave())!!.attempt, "still open")
        after.onSave()
        assertTrue(next(events) is EditorEvent.Saved)
        assertEquals(attempt(1), server.sent.last().earlier)
        assertEquals(server.sent.first().draft, server.sent.last().draft)
    }

    /** With another date it would be another transaction, stored twice. */
    @Test
    fun `an unanswered transaction keeps its day after midnight`() = runTest {
        val bank = bank()
        val paid = phone.repository.createTransaction(phone.expense(phone.split(bank, "85")))
        val server = Server { lost() }
        val copy = editor(server, duplicateOf = paid.id)
        val events = collected(copy)
        waitFor("the copy") { copy.state.value.isLoaded }
        val day = copy.state.value.form.date
        copy.onSave()
        assertEquals(outcomeUnknown, next(events))
        copy.onShown(day.plusDays(1).atTime(0, 10))
        assertEquals(day, copy.state.value.form.date)
        copy.onSave()
        assertEquals(outcomeUnknown, next(events))
        assertEquals(attempt(1), server.sent.last().earlier)
    }

    @Test
    fun `a form restored on another day says which day it keeps`() = runTest {
        val bank = bank()
        val before = editor(Server { }, bank.id)
        filled(before)
        val yesterday = decodeEditorSnapshot(before.snapshotToSave())!!.let { it.copy(form = it.form.copy(date = "2026-01-31")) }
        val after = editor(Server { }, bank.id, restored = yesterday.encode())
        val message = next(collected(after)) as EditorEvent.Message
        assertEquals(R.string.editor_date_kept, message.res)
        assertEquals(LocalDate.of(2026, 1, 31), after.state.value.form.date)
        val chosen = editor(Server { }, bank.id, restored = yesterday.copy(form = yesterday.form.copy(dateChosen = true)).encode())
        val events = collected(chosen)
        advanceUntilIdle()
        assertNull(events.tryReceive().getOrNull())
    }

    @Test
    fun `a form changed after the lost answer is restored without the attempt`() = runTest {
        val bank = bank()
        val server = Server { lost() }
        val before = editor(server, bank.id)
        val events = filled(before)
        before.onSave()
        assertEquals(outcomeUnknown, next(events))
        assertNotNull(decodeEditorSnapshot(before.snapshotToSave())!!.attempt)
        before.onAmountChange(before.split.key, "90")
        assertNull(decodeEditorSnapshot(before.snapshotToSave())!!.attempt)
    }

    // ---- Subscriptions deleted on the server ----

    @Test
    fun `a copy of a payment leaves out a deleted subscription, and keeps the link when nobody can tell`() = runTest {
        val bank = bank()
        val paid = phone.repository.createTransaction(phone.expense(phone.split(bank, "199")))
        val linked = paid.copy(splits = paid.splits.map { it.copy(subscriptionId = "8", subscriptionName = "Netflix") })
        val server = Server { }
        val withLink = object : FireflyRepository by server {
            override suspend fun transaction(id: String): TransactionGroup = linked
        }
        fun TestScope.copied(): SplitForm {
            val vm = editor(withLink, duplicateOf = paid.id)
            waitFor("the copy") { vm.state.value.isLoaded }
            assertFalse(vm.state.value.dirty)
            return vm.split
        }
        assertEquals(null to null, copied().let { it.subscriptionId to it.subscriptionName })
        server.subscriptions = { throw FireflyException.Server(500, "boom") }
        assertEquals("8" to "Netflix", copied().let { it.subscriptionId to it.subscriptionName })
    }
}
