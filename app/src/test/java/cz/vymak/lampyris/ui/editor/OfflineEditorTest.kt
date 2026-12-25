package cz.vymak.lampyris.ui.editor

import android.net.Uri
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.TemplateRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.StoredCurrencies
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.TestScreens
import cz.vymak.lampyris.ui.format.formatDate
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * What the transaction editor has to do by itself when there is no web interface beside it: pay off a loan and link a
 * payment to its subscription.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineEditorTest {

    @JvmField
    @RegisterExtension
    val screens = TestScreens()

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val appSettings = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.LOCAL))
    private val templateList = MutableStateFlow<List<TransactionTemplate>>(emptyList())

    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings: Flow<AppSettings> = appSettings
    }
    private val ai = object : AiRepository by unsupported<AiRepository>() {
        override val settings: Flow<AiSettings> = MutableStateFlow(AiSettings())
    }
    private val templates = object : TemplateRepository by unsupported<TemplateRepository>() {
        override val templates: Flow<List<TransactionTemplate>> = templateList
    }

    private object NoFiles : EditorFiles {
        override fun uriFor(file: File): Uri = throw UnsupportedOperationException()
        override suspend fun downscaledJpeg(source: Uri, maxEdge: Int): File = throw UnsupportedOperationException()
        override suspend fun copyToCache(uri: Uri): CachedFile = throw UnsupportedOperationException()
        override fun cleanCache(keep: Set<File>) = Unit
        override val attachmentMimeTypes = arrayOf("application/pdf")
    }

    /** The data is read and written on other threads, the editor lives on the test's one. */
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

    private fun editor(
        id: String? = null,
        type: TransactionType? = null,
        account: String? = null,
        duplicateOf: String? = null,
        offline: Boolean = true,
        server: FireflyRepository? = null,
    ) = screens.open(TransactionEditorViewModel(
        repository = server ?: phone.repository, settingsRepository = settings, ai = ai, attachments = phone.attachments, files = NoFiles,
        transactionId = id, initialType = type?.name, initialAccountId = account, duplicateOf = duplicateOf, templates = templates,
        offline = offline && server == null, server = server != null,
    ))

    /**
     * Searches accounts like a server: sorted by type in the order they are asked for, cut after [limit]. It refuses to
     * search accounts of the type [broken].
     */
    private fun server(limit: Int = 20, broken: String? = null) = object : FireflyRepository by phone.repository {
        override suspend fun autocompleteAccounts(query: String, types: List<String>): List<AccountSuggestion> {
            if (types.any { it == broken }) throw FireflyException.Server(500, "broken")
            return types.flatMap { phone.repository.autocompleteAccounts(query, listOf(it)) }.take(limit)
        }
    }

    /** What the field of the payee or payer offers for [text]. */
    private fun TestScope.offered(vm: TransactionEditorViewModel, text: String): List<String?> {
        vm.onFieldFocus(FieldKey(EditorField.COUNTERPARTY, vm.split.key), focused = false)
        vm.onCounterpartyChange(vm.split.key, text)
        waitFor("the suggestions") { vm.state.value.suggestions != null }
        return vm.state.value.suggestions!!.items.map { it.id }
    }

    private fun suggestion(account: Account, type: String) = AccountSuggestion(account.id, account.name, null, type, account.currency)

    private val TransactionEditorViewModel.form get() = state.value.form
    private val TransactionEditorViewModel.split get() = form.splits.single()

    /** Fills in what is still missing and saves on the phone's day; gives the stored transaction after a restart. */
    private fun TestScope.saved(vm: TransactionEditorViewModel, amount: String, description: String): String {
        val events = collected(vm)
        vm.onDateChange(phone.today)
        vm.onAmountChange(vm.split.key, amount)
        vm.onDescriptionChange(vm.split.key, description)
        vm.onSave()
        val event = next(events)
        assertTrue(event is EditorEvent.Saved, "$event ${vm.state.value.errors}")
        phone.restart()
        return (event as EditorEvent.Saved).transactionId
    }

    private suspend fun liability(
        name: String,
        type: LiabilityType = LiabilityType.MORTGAGE,
        direction: LiabilityDirection = LiabilityDirection.DEBIT,
        currency: String? = null,
    ): Account = phone.management.createAccount(
        AccountDraft(
            name = name, type = AccountType.LIABILITY, liabilityType = type, liabilityDirection = direction, currencyCode = currency,
            openingBalance = BigDecimal("100000"), openingBalanceDate = LocalDate.of(2026, 1, 1),
        ),
    )

    private suspend fun payee(name: String): Account = phone.management.createAccount(AccountDraft(name = name, type = AccountType.EXPENSE))

    // ---- Loans, debts and mortgages ----

    @Test
    fun `an instalment is offered its loan and pays it off`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "50000")
        val mortgage = liability("Hypotéka")
        payee("Hypotéka")
        val owed = phone.repository.account(mortgage.id).balance

        val vm = editor()
        vm.onAccountCreated(PickerTarget.ASSET, bank.id)
        waitFor("the own account") { vm.form.asset.id == bank.id }
        vm.onCounterpartyChange(vm.split.key, "Hyp")
        waitFor("the suggestions") { vm.state.value.suggestionsFor(SuggestionKind.COUNTERPARTY, vm.split.key).isNotEmpty() }
        val offered = vm.state.value.suggestionsFor(SuggestionKind.COUNTERPARTY, vm.split.key)
        assertEquals(listOf(API_TYPE_EXPENSE, "Mortgage"), offered.map { it.accountType })
        vm.onCounterpartyPick(vm.split.key, offered.last())
        val id = saved(vm, "1000", "Splátka")

        assertEquals(mortgage.id, phone.repository.transaction(id).first.destinationId)
        assertEquals(0, BigDecimal("1000").compareTo(phone.repository.account(mortgage.id).balance - owed))

        // Editing and copying it stay with the loan.
        val edit = editor(id = id)
        waitFor("the stored instalment") { edit.state.value.isLoaded }
        assertEquals(mortgage.id to "Mortgage", edit.split.counterparty.let { it.id to it.type })
        assertEquals(id, saved(edit, "1200", "Splátka 12"))
        val copy = editor(duplicateOf = id)
        waitFor("the copy") { copy.state.value.isLoaded }
        val copyId = saved(copy, "1200", "Splátka 1")
        for (stored in listOf(id, copyId)) assertEquals(mortgage.id, phone.repository.transaction(stored).first.destinationId)
        assertEquals(0, BigDecimal("2400").compareTo(phone.repository.account(mortgage.id).balance - owed))

        // A template made from it, too.
        val instalment: TransactionGroup = phone.repository.transaction(id)
        templateList.value = listOf(TransactionTemplate.of(instalment, "Splátka", "t")!!)
        val filled = editor()
        waitFor("the templates") { filled.state.value.templates.isNotEmpty() }
        filled.onTemplatePick("t")
        waitFor("the filled form") { filled.form.asset.id == bank.id && !filled.state.value.applyingTemplate }
        assertEquals(mortgage.id, filled.split.counterparty.id)
    }

    @Test
    fun `a template wins over an earlier payment that is still being looked up`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val earlier = phone.repository.createTransaction(
            phone.expense(phone.split(bank, "55", "Káva").copy(destinationName = "Kavárna", categoryName = "Kavárny")),
        )
        val meal = phone.repository.createTransaction(
            phone.expense(phone.split(bank, "145", "Oběd").copy(destinationName = "Menza", categoryName = "Jídlo")),
        )
        templateList.value = listOf(TransactionTemplate.of(meal, "Oběd", "t")!!)
        for (isEarlierFirst in listOf(true, false)) {
            val payment = CompletableDeferred<Unit>()
            val lookup = CompletableDeferred<Unit>()
            val asked = mutableListOf<String>()
            val server = object : FireflyRepository by phone.repository {
                override suspend fun transaction(id: String): TransactionGroup {
                    payment.await()
                    return phone.repository.transaction(id).also { asked += id }
                }
                override suspend fun autocompleteCategories(query: String): List<Suggestion> {
                    if (query == "Jídlo") lookup.await()
                    return phone.repository.autocompleteCategories(query)
                }
            }
            val vm = editor(account = bank.id, server = server)
            waitFor("the templates") { vm.state.value.templates.isNotEmpty() && !vm.form.asset.isBlank }
            vm.onDescriptionPick(vm.split.key, SuggestionItem(earlier.id, "Káva"))
            vm.onTemplatePick("t")
            if (isEarlierFirst) {
                payment.complete(Unit)
                waitFor("the earlier payment") { vm.split.counterparty.text == "Kavárna" }
            }
            lookup.complete(Unit)
            waitFor("the template") { !vm.state.value.applyingTemplate }
            payment.complete(Unit)
            waitFor("the answer") { asked == listOf(earlier.id) }
            assertEquals(listOf("Oběd", "Menza", "Jídlo", "145"), vm.split.let { listOf(it.description, it.counterparty.text, it.category, it.amount) })
        }
    }

    @Test
    fun `an editor left open until the next day moves on to it, or says which day it keeps`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val vm = editor(account = bank.id)
        waitFor("the account") { !vm.form.asset.isBlank }
        val events = collected(vm)
        vm.onShown(today.atTime(23, 59, 30))
        assertEquals(today, vm.form.date)
        vm.onShown(tomorrow.atTime(9, 15, 40))
        assertEquals(tomorrow.atTime(9, 15), vm.form.date.atTime(vm.form.time))
        assertEquals(tomorrow, vm.state.value.today)
        assertFalse(vm.state.value.dirty)
        advanceUntilIdle()
        assertNull(events.tryReceive().getOrNull())
        // A coffee entered before midnight was paid that day.
        vm.onAmountChange(vm.split.key, "129")
        vm.onShown(tomorrow.plusDays(1).atTime(0, 10))
        assertEquals(tomorrow, vm.form.date)
        assertEquals(tomorrow.plusDays(1), vm.state.value.today)
        val kept = next(events) as EditorEvent.Message
        assertEquals(R.string.editor_date_kept to listOf<Any>(formatDate(tomorrow)), kept.res to kept.args)
        // A chosen day says nothing.
        vm.onDateChange(today)
        vm.onShown(tomorrow.plusDays(2).atTime(8, 0))
        advanceUntilIdle()
        assertEquals(today, vm.form.date)
        assertNull(events.tryReceive().getOrNull())

        // A copy moves on as well, a stored transaction never does.
        val paid = phone.repository.createTransaction(phone.expense(phone.split(bank, "55", "Káva")))
        val copy = editor(duplicateOf = paid.id)
        waitFor("the copy") { copy.state.value.isLoaded }
        copy.onShown(tomorrow.atTime(9, 15))
        assertEquals(tomorrow to false, copy.form.date to copy.state.value.dirty)
        val edit = editor(id = paid.id)
        waitFor("the payment") { edit.state.value.isLoaded }
        edit.onShown(tomorrow.atTime(9, 15))
        assertEquals(paid.date.toLocalDate() to false, edit.form.date to edit.state.value.dirty)
        edit.onDateChange(paid.date.toLocalDate())
        assertFalse(edit.state.value.dirty, "the same day picked again")
    }

    @Test
    fun `the typed name of a loan is still offered`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val mortgage = liability("Hypotéka")
        val vm = editor(account = bank.id)
        waitFor("the own account") { vm.form.asset.id == bank.id }
        vm.onCounterpartyChange(vm.split.key, "Hypotéka")
        waitFor("the suggestion") { vm.state.value.suggestions != null }
        val only = vm.state.value.suggestionsFor(SuggestionKind.COUNTERPARTY, vm.split.key).single()
        assertEquals(mortgage.id, only.id)
        // Once picked there is nothing more to choose.
        vm.onCounterpartyPick(vm.split.key, only)
        vm.onFieldFocus(FieldKey(EditorField.COUNTERPARTY, vm.split.key), focused = true)
        waitFor("the answer") { vm.state.value.suggestions != null }
        assertTrue(vm.state.value.suggestions!!.items.isEmpty())
    }

    @Test
    fun `an own account changed to a loan does not pay another one`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val mortgage = liability("Hypotéka")
        val loan = liability("Půjčka", LiabilityType.LOAN)
        val vm = editor()
        waitFor("the start") { vm.state.value.primaryCurrency != null }
        vm.onAmountChange(vm.split.key, "1000")
        vm.onDescriptionChange(vm.split.key, "Splátka")
        vm.onCounterpartyPick(vm.split.key, SuggestionItem(mortgage.id, mortgage.name, "Mortgage", mortgage.currency))
        vm.onAccountPick(PickerTarget.ASSET, suggestion(loan, "Loan"))
        assertEquals(loan.id to mortgage.id, vm.form.asset.id to vm.split.counterparty.id, "the mortgage is not dropped silently")
        assertEquals(
            FieldError.Local(R.string.editor_error_liability_pair),
            vm.state.value.error(EditorField.COUNTERPARTY, vm.split.key),
        )
        assertFalse(vm.state.value.canSave)
        vm.onAccountPick(PickerTarget.ASSET, suggestion(bank, API_TYPE_ASSET))
        assertTrue(vm.state.value.canSave)
        vm.onAccountPick(PickerTarget.ASSET, suggestion(loan, "Loan"))
        vm.onCounterpartyChange(vm.split.key, "")
        waitFor("the answer") { vm.state.value.suggestions != null }
        assertTrue(vm.state.value.suggestions!!.items.isEmpty())
    }

    @Test
    fun `money from a loan in another currency is offered offline but not with a server`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val euros = phone.account("Eura", currency = "EUR")
        val loan = liability("Půjčka", LiabilityType.LOAN)
        val euroLoan = liability("Půjčka v eurech", LiabilityType.LOAN, currency = "EUR")
        fun offeredTo(type: TransactionType, server: FireflyRepository?): Set<String?> {
            val vm = editor(type = type, account = bank.id, server = server)
            waitFor("the own account") { vm.form.asset.id == bank.id }
            return offered(vm, "Půjč").toSet()
        }
        assertEquals(setOf<String?>(loan.id, euroLoan.id), offeredTo(TransactionType.DEPOSIT, server = null))
        assertEquals(setOf<String?>(loan.id), offeredTo(TransactionType.DEPOSIT, server()))
        assertEquals(setOf<String?>(loan.id, euroLoan.id), offeredTo(TransactionType.WITHDRAWAL, server()))

        // Picked next to an account in its currency, which is then changed.
        val vm = editor(type = TransactionType.DEPOSIT, account = euros.id, server = server())
        waitFor("the own account") { vm.form.asset.id == euros.id }
        vm.onCounterpartyPick(vm.split.key, SuggestionItem(euroLoan.id, euroLoan.name, "Loan", euroLoan.currency))
        assertNull(vm.state.value.error(EditorField.COUNTERPARTY, vm.split.key))
        vm.onAccountPick(PickerTarget.ASSET, suggestion(bank, API_TYPE_ASSET))
        assertEquals(euroLoan.id, vm.split.counterparty.id)
        assertEquals(
            FieldError.Local(R.string.editor_error_liability_currency),
            vm.state.value.error(EditorField.COUNTERPARTY, vm.split.key),
        )
    }

    @Test
    fun `the amount asked for by a loan in another currency does not stay behind`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val euros = phone.account("Eura", currency = "EUR")
        val euroLoan = liability("Půjčka", LiabilityType.LOAN, currency = "EUR")
        fun TransactionEditorViewModel.payLoan() {
            onCounterpartyPick(split.key, SuggestionItem(euroLoan.id, euroLoan.name, "Loan", euroLoan.currency))
            onForeignAmountChange(split.key, "40")
        }
        val vm = editor(account = bank.id)
        waitFor("the own account") { vm.form.asset.id == bank.id }
        vm.onAmountChange(vm.split.key, "1000")
        vm.onDescriptionChange(vm.split.key, "Splátka")
        vm.payLoan()
        assertTrue(vm.state.value.canSave)
        vm.onAccountPick(PickerTarget.ASSET, suggestion(euros, API_TYPE_ASSET))
        assertEquals("" to true, vm.split.foreignAmount to vm.state.value.canSave)

        vm.onAccountPick(PickerTarget.ASSET, suggestion(bank, API_TYPE_ASSET))
        vm.payLoan()
        vm.onCounterpartyPick(vm.split.key, SuggestionItem("99", "Obchod", API_TYPE_EXPENSE))
        assertEquals("" to true, vm.split.foreignAmount to vm.state.value.canSave)
        vm.payLoan()
        vm.onCounterpartyChange(vm.split.key, "Kavárna")
        assertEquals("" to true, vm.split.foreignAmount to vm.state.value.canSave)
    }

    @Test
    fun `many payees of a server do not hide the loans`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val payees = (1..4).map { payee("Obchod $it").id }
        val mortgage = liability("Hypotéka")
        fun offeredBy(server: FireflyRepository): List<String?> {
            val vm = editor(account = bank.id, server = server)
            waitFor("the own account") { vm.form.asset.id == bank.id }
            return offered(vm, "")
        }
        assertEquals(payees.take(3) + mortgage.id, offeredBy(server(limit = 3)))
        // One request that fails does not hide what the other one has found.
        assertEquals(listOf<String?>(mortgage.id), offeredBy(server(broken = API_TYPE_EXPENSE)))
        assertEquals(payees, offeredBy(server(broken = "Loan")))
    }

    @Test
    fun `a new transaction from the detail of a debt I owe is an instalment`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val mortgage = liability("Hypotéka")
        val lent = liability("Půjčka Petrovi", LiabilityType.DEBT, LiabilityDirection.CREDIT)
        val withoutDefault = editor(account = mortgage.id)
        waitFor("the debt") { !withoutDefault.split.counterparty.isBlank }
        assertTrue(withoutDefault.form.asset.isBlank, "the debt pays nothing")

        appSettings.value = appSettings.value.copy(defaultAccountId = bank.id)
        val vm = editor(account = mortgage.id)
        waitFor("the debt") { !vm.split.counterparty.isBlank }
        assertEquals(TransactionType.WITHDRAWAL, vm.form.type)
        assertEquals(bank.id to mortgage.id, vm.form.asset.id to vm.split.counterparty.id)
        assertFalse(vm.state.value.dirty)

        // What somebody owes me, and a type that was asked for, stay as they were.
        val other = editor(account = lent.id)
        waitFor("the loan I gave") { !other.form.asset.isBlank }
        assertEquals(lent.id, other.form.asset.id)
        val deposit = editor(type = TransactionType.DEPOSIT, account = mortgage.id)
        waitFor("the own account") { !deposit.form.asset.isBlank }
        assertEquals(mortgage.id, deposit.form.asset.id)
    }

    @Test
    fun `an account that does not fit the field is not dropped silently`() = runTest {
        phone.repository.create("CZK")
        val vm = editor()
        val events = collected(vm)
        vm.onAccountCreated(PickerTarget.ASSET, payee("Restaurace").id)
        assertEquals(R.string.editor_new_account_not_fitting, (next(events) as EditorEvent.Message).res)
        assertTrue(vm.form.asset.isBlank)
        // The destination of a transfer that has become an expense meanwhile: this form does not show it.
        vm.onAccountCreated(PickerTarget.DESTINATION, phone.account("Spoření").id)
        assertEquals(R.string.editor_new_account_not_fitting, (next(events) as EditorEvent.Message).res)
        assertTrue(vm.form.destination.isBlank)
    }

    // ---- Subscriptions ----

    private suspend fun subscription(name: String, active: Boolean = true): Subscription = phone.management.createSubscription(
        SubscriptionDraft(
            name = name, amountMin = BigDecimal("199"), amountMax = BigDecimal("199"), date = LocalDate.of(2026, 12, 5),
            repeatFrequency = RepeatFrequency.MONTHLY, active = active,
        ),
    )

    private suspend fun paidInDecember(id: String): List<String?> =
        phone.repository.subscriptions(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).single { it.id == id }
            .paidDates.map { it.transactionGroupId }

    @Test
    fun `a payment is linked to its subscription by hand`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val netflix = subscription("Netflix")
        subscription("Zrušené", active = false)

        val vm = editor(account = bank.id)
        waitFor("the subscriptions") { vm.state.value.subscriptions.isNotEmpty() && !vm.form.asset.isBlank }
        assertTrue(vm.state.value.linksSubscriptions)
        assertEquals(listOf(Suggestion(netflix.id, "Netflix")), vm.state.value.subscriptions)
        vm.onSubscriptionChange(vm.split.key, vm.state.value.subscriptions.single())
        val id = saved(vm, "239", "Netflix prosinec")
        assertEquals(listOf<String?>(id), paidInDecember(netflix.id))

        // Taken off again, and put on a stored payment.
        val off = editor(id = id)
        waitFor("the payment") { off.state.value.isLoaded }
        assertEquals("Netflix", off.split.subscriptionName)
        off.onSubscriptionChange(off.split.key, null)
        saved(off, "239", "Netflix prosinec")
        assertTrue(paidInDecember(netflix.id).isEmpty())
        val on = editor(id = id)
        waitFor("the payment") { on.state.value.isLoaded }
        on.onSubscriptionChange(on.split.key, Suggestion(netflix.id, "Netflix"))
        saved(on, "239", "Netflix prosinec")
        assertEquals(listOf<String?>(id), paidInDecember(netflix.id))
    }

    @Test
    fun `with a server and in the demo no subscriptions are offered`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        subscription("Netflix")
        val vm = editor(account = bank.id, offline = false)
        waitFor("the account") { !vm.form.asset.isBlank }
        repeat(50) {
            advanceUntilIdle()
            Thread.sleep(2)
        }
        assertFalse(vm.state.value.linksSubscriptions)
        assertTrue(vm.state.value.subscriptions.isEmpty())
        assertNull(vm.split.subscriptionId)
    }

    @Test
    fun `a stored payment moved to an account in another currency tells the server both`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eura", "1000", currency = "EUR")
        val paid = phone.split(bank, "625").copy(foreignAmount = BigDecimal("25"), foreignCurrencyCode = "EUR")
        val id = phone.repository.createTransaction(phone.expense(paid)).id
        var sent: TransactionDraft? = null
        val server = object : FireflyRepository by phone.repository {
            override suspend fun updateTransaction(id: String, draft: TransactionDraft): TransactionGroup {
                sent = draft
                return phone.repository.updateTransaction(id, draft)
            }
        }
        val vm = editor(id = id, server = server)
        waitFor("the payment") { vm.state.value.isLoaded }
        vm.onAccountPick(PickerTarget.ASSET, suggestion(euros, API_TYPE_ASSET))
        // What was paid abroad is what the new account pays.
        assertEquals("25" to "", vm.split.let { it.amount to it.foreignAmount })
        vm.onSave()
        waitFor("the draft") { sent != null }
        val split = sent!!.splits.single()
        assertEquals(euros.id, split.sourceId)
        assertEquals(0, BigDecimal("25").compareTo(split.amount))
        assertEquals("EUR", split.currencyCode)
        assertEquals(StoredCurrencies("CZK", "EUR"), split.movedFrom)
        // The app's own ledger has always taken the currency of the account.
        val moved = phone.repository.transaction(id).first
        assertEquals("EUR" to null, moved.currency.code to moved.foreignAmount)
        assertEquals(0, BigDecimal("25").compareTo(moved.amount))
    }

    @Test
    fun `an account picked by mistake costs no amount, what was typed or sent since then stays`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eura", "1000", currency = "EUR")
        val paid = phone.split(bank, "100").copy(foreignAmount = BigDecimal("4"), foreignCurrencyCode = "EUR")
        val id = phone.repository.createTransaction(phone.expense(paid)).id
        suspend fun opened(): TransactionEditorViewModel {
            val vm = editor(id = id)
            waitFor("the payment") { vm.state.value.isLoaded }
            return vm
        }
        fun TransactionEditorViewModel.pick(account: Account) = onAccountPick(PickerTarget.ASSET, suggestion(account, API_TYPE_ASSET))
        fun TransactionEditorViewModel.amounts() = split.let { it.amount to it.foreignAmount }

        val typed = opened()
        typed.pick(euros)
        assertEquals("4" to "", typed.amounts())
        // The very same number typed again is what the user wants.
        typed.onAmountChange(typed.split.key, "")
        typed.onAmountChange(typed.split.key, "4")
        typed.pick(bank)
        assertEquals("4" to "", typed.amounts())

        val failed = opened()
        failed.pick(euros)
        phone.management.deleteAccount(euros.id)
        val events = collected(failed)
        failed.onSave()
        next(events)
        assertFalse(failed.state.value.saving)
        failed.pick(bank)
        assertEquals("4" to "", failed.amounts(), "sent like that")

        val vm = opened()
        vm.pick(euros)
        vm.pick(bank)
        assertEquals("100" to "4", vm.amounts())
        assertEquals(id, vm.apply { onNotesChange(split.key, "x") }.let { saved(it, "100", "Nákup") })
        val stored = phone.repository.transaction(id).first
        assertEquals(listOf("CZK", "EUR"), listOf(stored.currency.code, stored.foreignCurrency?.code))
        assertEquals(0, BigDecimal("4").compareTo(stored.foreignAmount))
    }

    /** The app's own ledger keeps an amount on both sides, so an instalment can move where a server could not follow. */
    @Test
    fun `an instalment moves to an account in another currency with the amount the loan gets`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eura", "1000", currency = "EUR")
        val mortgage = liability("Hypotéka")
        val owed = phone.repository.account(mortgage.id).balance
        val id = phone.repository.createTransaction(phone.expense(phone.split(bank, "100").copy(destinationId = mortgage.id, destinationName = null))).id
        val vm = editor(id = id)
        waitFor("the instalment") { vm.state.value.isLoaded }
        vm.onAccountPick(PickerTarget.ASSET, suggestion(euros, API_TYPE_ASSET))
        vm.onForeignAmountChange(vm.split.key, "100")
        vm.onForeignCurrencyChange(vm.split.key, "CZK")
        assertEquals(id, saved(vm, "4", "Splátka"))
        assertEquals(0, BigDecimal("996").compareTo(phone.repository.account(euros.id).balance))
        assertEquals(0, BigDecimal("100").compareTo(phone.repository.account(mortgage.id).balance - owed))
    }
}
