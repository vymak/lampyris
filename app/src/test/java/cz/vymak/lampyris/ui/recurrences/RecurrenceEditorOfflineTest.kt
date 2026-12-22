package cz.vymak.lampyris.ui.recurrences

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.LocalManagementRepository
import cz.vymak.lampyris.data.local.MemoryStore
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the editor of recurring transactions says about the server's limits, and that the offline data has none of them. */
class RecurrenceEditorOfflineTest {

    @TempDir
    lateinit var directory: File

    private val today = LocalDate.of(2026, 12, 20)

    private fun state(offline: Boolean, isNew: Boolean = false, notes: String) = RecurrenceEditorUiState(
        isNew = isNew,
        load = LoadState.Success(Unit),
        form = RecurrenceForm(firstDate = today, notes = notes),
        originalNotes = "stored\nnotes",
        offline = offline,
    )

    @Test
    fun `the hint about joined lines of the notes is absent offline`() {
        assertTrue(state(offline = false, notes = "two\nlines").notesLoseLineBreaks)
        assertFalse(state(offline = true, notes = "two\nlines").notesLoseLineBreaks)
        // With a server as before: not for unchanged notes, one line or a new recurring transaction.
        assertFalse(state(offline = false, notes = "stored\nnotes ").notesLoseLineBreaks)
        assertFalse(state(offline = false, notes = "one line").notesLoseLineBreaks)
        assertFalse(state(offline = false, isNew = true, notes = "two\nlines").notesLoseLineBreaks)
    }

    private fun draft(from: Account, to: Account, notes: String? = null) = RecurrenceDraft(
        type = TransactionType.TRANSFER,
        title = "Spoření",
        firstDate = today.plusDays(1),
        repetitionType = RepetitionType.MONTHLY,
        repetitionMoment = "21",
        amount = BigDecimal("500"),
        transactionDescription = "Spoření",
        sourceId = from.id,
        destinationId = to.id,
        notes = notes,
    )

    @Test
    fun `the offline data keeps the lines and refuses two currencies with the words of the editor`() = runBlocking {
        val store = MemoryStore()
        fun open() = LocalFireflyRepository(
            store,
            LocalFiles(File(directory, "files")),
            Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneId.of("Europe/Prague")),
        )
        val repository = open()
        repository.create("CZK")
        val management = LocalManagementRepository(repository)
        suspend fun account(name: String, currency: String) = management.createAccount(
            AccountDraft(name = name, type = AccountType.ASSET, role = AccountRole.DEFAULT, currencyCode = currency),
        )
        val bank = account("Banka", "CZK")
        val savings = account("Spoření", "CZK")
        val euros = account("Eura", "EUR")
        val id = management.createRecurrence(draft(bank, savings, notes = "první\nřádek")).id
        management.updateRecurrence(id, draft(bank, savings, notes = "první\ndruhý"))
        assertEquals("první\ndruhý", LocalManagementRepository(open()).recurrence(id).notes)

        val refused = assertThrows<FireflyException.Validation> { runBlocking { management.createRecurrence(draft(bank, euros)) } }
        val form = RecurrenceForm(
            type = TransactionType.TRANSFER,
            source = AccountChoice(bank.id, bank.name, AccountKind.ASSET, bank.currency),
            destination = AccountChoice(euros.id, euros.name, AccountKind.ASSET, euros.currency),
            firstDate = today.plusDays(1),
        )
        fun shown(offline: Boolean) =
            form.validate(isNew = true, today = today, amountDecimals = 2, accountsChanged = true, offline = offline)[RecurrenceField.DESTINATION]
        assertEquals(LocalError(R.string.demo_recurrence_transfer_currencies, eager = true), shown(offline = true))
        assertEquals(LocalError(R.string.recur_error_currency_mismatch, eager = true), shown(offline = false))
        val text = AppTexts.string(R.string.demo_recurrence_transfer_currencies)
        assertTrue(refused.fieldErrors.values.any { text in it }, refused.fieldErrors.toString())
        assertEquals(1, LocalManagementRepository(open()).recurrences().size)
    }
}
