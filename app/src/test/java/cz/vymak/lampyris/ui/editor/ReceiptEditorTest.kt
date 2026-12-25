package cz.vymak.lampyris.ui.editor

import android.net.Uri
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.TestScreens
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** A receipt the AI reads into the open editor. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReceiptEditorTest {

    @JvmField
    @RegisterExtension
    val screens = TestScreens()

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val settings = object : SettingsRepository by unsupported<SettingsRepository>() {
        override val settings = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.LOCAL))
    }
    private val ai = object : AiRepository by unsupported<AiRepository>() {
        override val settings: Flow<AiSettings> =
            MutableStateFlow(AiSettings(hasKey = true, modelId = "gemini", unlocked = true, consentGiven = true))

        override suspend fun scanReceipt(document: ByteArray, categories: List<String>, preferredCurrency: String?, mimeType: String) =
            ReceiptScan(
                merchant = "Trattoria Mare", date = LocalDate.of(2026, 12, 15), total = BigDecimal("12.4"), currencyCode = "EUR",
                items = emptyList(), description = "Oběd", categoryName = null, notes = null, warnings = emptyList(),
            )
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

    private fun editor(account: String? = null, repository: FireflyRepository = phone.repository) = screens.open(
        TransactionEditorViewModel(
            repository = repository, settingsRepository = settings, ai = ai, attachments = phone.attachments, files = NoFiles,
            transactionId = null, initialType = null, initialAccountId = account, duplicateOf = null, offline = true,
        ),
    )

    /** Reads the receipt of 12,40 €. */
    private fun TestScope.read(vm: TransactionEditorViewModel) {
        waitFor("the AI and the currency") { vm.state.value.ai?.isReady == true && vm.state.value.assetCurrency != null }
        vm.onSharedFileAttached(File(directory, "receipt.pdf").apply { writeText("receipt") }, "receipt.pdf", "application/pdf", extract = true)
        waitFor("the receipt") { vm.state.value.receiptResult != null }
    }

    private fun TransactionEditorViewModel.pick(account: Account) = onAccountPick(
        PickerTarget.ASSET,
        AccountSuggestion(id = account.id, name = account.name, nameWithBalance = null, type = API_TYPE_ASSET, currency = account.currency),
    )

    private val TransactionEditorViewModel.amounts
        get() = state.value.form.splits.single().let { Triple(it.amount, it.foreignAmount, it.foreignCurrencyCode) }

    /** The currencies the card speaks of; null = it says nothing about them. */
    private val TransactionEditorViewModel.card
        get() = requireNotNull(state.value.receiptResult).let { result ->
            result.receiptCurrency?.let { Triple(it, result.accountCurrency, result.foreignFilled) }
        }

    private val abroad = Triple("", "12,40", "EUR")
    private val paid = Triple("12,40", "", "")

    /** 12,40 € was filled in, and saved, as 12,40 Kč. */
    @Test
    fun `a receipt in another currency asks for the amount in the currency of the account`() = runTest {
        phone.repository.create("CZK")
        val vm = editor(account = phone.account("Banka", "10000").id)
        waitFor("the account") { !vm.state.value.form.asset.isBlank }
        read(vm)

        assertEquals(abroad, vm.amounts)
        assertEquals(Triple("EUR", "CZK", true), vm.card)
        assertFalse(vm.state.value.canSave)
        vm.onAmountChange(vm.state.value.form.splits.single().key, "312,15")
        advanceUntilIdle()
        assertTrue(vm.state.value.canSave)
    }

    /** The total had to be typed again. */
    @Test
    fun `an account picked after the receipt was read pays its total in its own currency`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eurový účet", "500", currency = "EUR")
        val vm = editor()
        read(vm)
        assertEquals(abroad, vm.amounts)
        vm.pick(euros)
        assertEquals(paid, vm.amounts)
        assertNull(vm.card)
        // Never 12,40 Kč: with an account in crowns it is the amount abroad again.
        vm.pick(bank)
        assertEquals(abroad, vm.amounts)
        assertEquals(Triple("EUR", "CZK", true), vm.card)
        vm.pick(euros)
        assertEquals(paid, vm.amounts)
    }

    @Test
    fun `the default account that loads after the receipt was read pays its total too`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eurový účet", "500", currency = "EUR")
        settings.settings.value = settings.settings.value.copy(defaultAccountId = euros.id)
        val loaded = CompletableDeferred<Unit>()
        val slow = object : FireflyRepository by phone.repository {
            override suspend fun account(id: String): Account {
                loaded.await()
                return phone.repository.account(id)
            }
        }
        val vm = editor(repository = slow)
        read(vm)
        assertEquals(abroad, vm.amounts)
        loaded.complete(Unit)
        waitFor("the account") { !vm.state.value.form.asset.isBlank }
        assertEquals(paid, vm.amounts)
        assertNull(vm.card)
        vm.pick(bank)
        assertEquals(abroad, vm.amounts)
    }

    /** It still asked for the amount in crowns. */
    @Test
    fun `the card says what is true for the account picked now`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val euros = phone.account("Eurový účet", "500", currency = "EUR")
        val dollars = phone.account("Dolarový účet", "500", currency = "USD")
        val vm = editor(account = bank.id)
        waitFor("the account") { !vm.state.value.form.asset.isBlank }
        read(vm)
        vm.pick(dollars)
        assertEquals(Triple("EUR", "USD", true), vm.card)
        vm.pick(bank)
        vm.pick(euros)
        assertEquals(paid, vm.amounts)
        assertNull(vm.card)
        // The amount of the euro account is now read as dollars: the card says that nobody has converted it.
        vm.pick(dollars)
        assertEquals("12,40", vm.amounts.first)
        assertEquals(Triple("EUR", "USD", false), vm.card)
    }
}
