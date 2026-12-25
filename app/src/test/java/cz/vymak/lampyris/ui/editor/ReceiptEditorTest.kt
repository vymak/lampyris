package cz.vymak.lampyris.ui.editor

import android.net.Uri
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.files.CachedFile
import cz.vymak.lampyris.ui.TestScreens
import cz.vymak.lampyris.ui.history.unsupported
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.LOCAL))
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

    /** 12,40 € was filled in, and saved, as 12,40 Kč. */
    @Test
    fun `a receipt in another currency asks for the amount in the currency of the account`() = runTest {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", "10000")
        val vm = screens.open(
            TransactionEditorViewModel(
                repository = phone.repository, settingsRepository = settings, ai = ai, attachments = phone.attachments, files = NoFiles,
                transactionId = null, initialType = null, initialAccountId = bank.id, duplicateOf = null, offline = true,
            ),
        )
        waitFor("the account and the AI") { !vm.state.value.form.asset.isBlank && vm.state.value.ai?.isReady == true }
        vm.onSharedFileAttached(File(directory, "receipt.pdf").apply { writeText("receipt") }, "receipt.pdf", "application/pdf", extract = true)
        waitFor("the receipt") { vm.state.value.receiptResult != null }

        val split = vm.state.value.form.splits.single()
        assertEquals(Triple("", "12,40", "EUR"), Triple(split.amount, split.foreignAmount, split.foreignCurrencyCode))
        val result = requireNotNull(vm.state.value.receiptResult)
        assertEquals(Triple("EUR", "CZK", true), Triple(result.receiptCurrency, result.accountCurrency, result.foreignFilled))
        assertFalse(vm.state.value.canSave)
        vm.onAmountChange(split.key, "312,15")
        advanceUntilIdle()
        assertTrue(vm.state.value.canSave)
    }
}
