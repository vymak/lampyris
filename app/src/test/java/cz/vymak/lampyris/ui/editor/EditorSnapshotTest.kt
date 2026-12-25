package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.domain.model.CreateAttempt
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** The editor's input survives a process death as JSON (form and pending files). */
class EditorSnapshotTest {

    private val czk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Czech koruna")
    private val eur = Currency(id = "1", code = "EUR", symbol = "€", decimals = 2, name = "Euro")

    private fun form() = EditorForm(
        type = TransactionType.WITHDRAWAL,
        groupTitle = "Velký nákup",
        asset = AccountField(text = "Běžný účet", id = "1", type = API_TYPE_ASSET, currency = czk, balance = BigDecimal("1234.50")),
        date = LocalDate.of(2026, 12, 10),
        time = LocalTime.of(14, 35),
        dateChosen = true,
        splits = listOf(
            SplitForm(
                key = 3, journalId = "70", amount = "1 250,00", description = "Potraviny",
                counterparty = AccountField(text = "Albert", id = "10", type = API_TYPE_EXPENSE, balanceLabel = "0 Kč"),
                category = "Potraviny", budgetId = "2", budgetName = "Domácnost", tags = listOf("nákup"), tagInput = "víken",
                notes = "Řádek 1\nŘádek 2", foreignAmount = "50", foreignCurrencyCode = "EUR", knownForeignCurrency = eur,
                subscriptionId = "8", subscriptionName = "Netflix",
            ),
            SplitForm(key = 5, amount = "80", templateAmount = "80", description = "Drogerie"),
            SplitForm(
                key = 6, amount = "4", description = "Káva",
                replaced = ReplacedAmount(
                    filled = "4", currencyCode = "CZK", amount = "100", templateAmount = "100", foreignAmount = "4", foreignCurrencyCode = "EUR",
                    knownForeignCurrency = eur,
                ),
            ),
            SplitForm(
                key = 7, amount = "12,40", description = "Oběd",
                replaced = ReplacedAmount(
                    filled = "12,40", currencyCode = null, amount = "", templateAmount = null, foreignAmount = "12,40",
                    foreignCurrencyCode = "EUR", knownForeignCurrency = null,
                ),
            ),
        ),
    )

    @Test
    fun `the form and the pending files survive a round trip`(@TempDir dir: File) {
        val pdf = File(dir, "faktura.pdf").apply { writeText("pdf") }
        val receipt = File(dir, "uctenka.jpg").apply { writeText("jpg") }
        val gone = File(dir, "smazano.jpg")
        val pending = listOf(
            PendingAttachment(id = 1, file = pdf, name = "faktura.pdf", mime = "application/pdf", size = 3),
            PendingAttachment(id = 2, file = gone, name = "foto.jpg", mime = "image/jpeg", size = 9),
            PendingAttachment(id = 3, file = receipt, name = "uctenka-20261210.jpg", mime = "image/jpeg", size = 3, isReceipt = true),
        )

        val text = editorSnapshotOf(form(), pending, attachReceipt = false).encode()
        val restored = decodeEditorSnapshot(text)!!

        assertEquals(form(), restored.form.toForm())
        assertEquals(false, restored.attachReceipt)
        // A cache file that no longer exists is dropped; the others are numbered anew.
        val files = restored.existingAttachments(firstId = 10)
        assertEquals(listOf(10L, 11L), files.map { it.id })
        assertEquals(listOf(pdf, receipt), files.map { it.file })
        assertEquals(listOf("faktura.pdf", "uctenka-20261210.jpg"), files.map { it.name })
        assertEquals(listOf(false, true), files.map { it.isReceipt })
        assertEquals("application/pdf", files.first().mime)
    }

    @Test
    fun `a date kept by an older version stays, one nobody has chosen is still known as such`() {
        val untouched = form().copy(dateChosen = false)
        val text = editorSnapshotOf(untouched, emptyList(), attachReceipt = true).encode()
        assertEquals(untouched, decodeEditorSnapshot(text)!!.form.toForm())
        val older = text.replace(""""dateChosen":false,""", "")
        assertTrue(older != text)
        assertTrue(decodeEditorSnapshot(older)!!.form.toForm()!!.dateChosen)
    }

    @Test
    fun `a form without time and with a blank account restores as such`() {
        val form = form().copy(time = null, asset = AccountField(), destination = AccountField(text = "Spoření"))
        assertEquals(form, decodeEditorSnapshot(editorSnapshotOf(form, emptyList(), attachReceipt = true).encode())!!.form.toForm())
    }

    @Test
    fun `a changed type alone is kept, an untouched or a saved form is not`() {
        val baseline = form()
        val state = EditorUiState(mode = EditorMode.NEW, load = LoadState.Success(Unit), form = baseline)
        assertNull(state.inputToKeep(baseline))
        val transfer = baseline.copy(type = TransactionType.TRANSFER)
        val changed = state.copy(form = transfer)
        assertEquals(transfer, changed.inputToKeep(baseline)?.form?.toForm())
        assertNull(changed.copy(saving = true).inputToKeep(baseline))
        assertNull(changed.inputToKeep(baseline)?.attempt)
        val file = PendingAttachment(id = 1, file = File("faktura.pdf"), name = "faktura.pdf", mime = "application/pdf", size = 3)
        assertEquals(1, state.copy(pendingAttachments = listOf(file)).inputToKeep(baseline)?.attachments?.size)
    }

    @Test
    fun `a form that was sent and not answered is kept with its attempt, also while it is being saved`() {
        val baseline = form()
        val attempt = CreateAttempt("https://firefly.test", 1_766_000_000_123, """{"transactions":[{"amount":"85"}]}""", others = setOf("410"))
        // An untouched copy of a transaction can be sent as well.
        for (form in listOf(baseline, baseline.copy(groupTitle = "Jiný"))) for (saving in listOf(true, false)) {
            val state = EditorUiState(mode = EditorMode.DUPLICATE, load = LoadState.Success(Unit), form = form, saving = saving)
            val restored = decodeEditorSnapshot(state.inputToKeep(baseline, attempt)!!.encode())!!
            assertEquals(form, restored.form.toForm())
            assertEquals(attempt, restored.attempt?.toAttempt())
        }
    }

    @Test
    fun `nothing or something unreadable restores nothing`() {
        assertNull(decodeEditorSnapshot(null))
        assertNull(decodeEditorSnapshot(""))
        assertNull(decodeEditorSnapshot("{not json"))
        assertNull(decodeEditorSnapshot("""{"form":{"type":"UNKNOWN","date":"2026-12-10","splits":[{"key":1}]}}"""))
        assertNull(decodeEditorSnapshot("""{"form":{"type":"WITHDRAWAL","date":"10.12.2026","splits":[{"key":1}]}}"""))
        assertNull(decodeEditorSnapshot("""{"form":{"type":"WITHDRAWAL","date":"2026-12-10","splits":[]}}"""))
    }
}
