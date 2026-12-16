package cz.vymak.lampyris.ui.export

import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.LinkType
import cz.vymak.lampyris.domain.TransactionLink
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.StringReader
import java.time.LocalDate

private val TODAY: LocalDate = LocalDate.of(2026, 12, 10)

private const val HEADER = "user_id,group_id,journal_id,description,amount,notes"

/** [ExtrasRepository] whose export writes [csv]; [gate] suspends it after a partial write, [error] fails it. */
private class FakeExtras : ExtrasRepository {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()

    var csv: String = "$HEADER\n1,10,11,Rohlik,'-120.00,\n1,12,13,\"Nájem, prosinec\",'-15000.00,\"řádek 1\nřádek 2\"\n"
    var error: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    val calls = mutableListOf<Pair<LocalDate, LocalDate>>()
    var lastTarget: File? = null

    override suspend fun exportTransactionsCsv(start: LocalDate, end: LocalDate, target: File) {
        calls += start to end
        lastTarget = target
        target.writeText("partial")
        gate?.await()
        error?.let { throw it }
        target.writeText(csv)
    }

    override suspend fun linkTypes(): List<LinkType> = throw UnsupportedOperationException()
    override suspend fun linksOfJournal(journalId: String): List<TransactionLink> = throw UnsupportedOperationException()
    override suspend fun groupOfJournal(journalId: String): TransactionGroup = throw UnsupportedOperationException()
    override suspend fun createLink(
        linkTypeId: String,
        inwardJournalId: String,
        outwardJournalId: String,
        notes: String?,
    ): TransactionLink = throw UnsupportedOperationException()

    override suspend fun deleteLink(linkId: String) = throw UnsupportedOperationException()
    override suspend fun expensesByCounterparty(start: LocalDate, end: LocalDate): List<NamedAmount> =
        throw UnsupportedOperationException()

    override suspend fun expensesByTag(start: LocalDate, end: LocalDate): List<NamedAmount> =
        throw UnsupportedOperationException()

    override suspend fun incomeByRevenue(start: LocalDate, end: LocalDate): List<NamedAmount> =
        throw UnsupportedOperationException()
}

/** Collects the copy in memory; [failAfterOpen] makes the write fail. */
private class FakeTarget(private val failAfterOpen: Boolean = false) : ExportSaveTarget {
    val bytes = ByteArrayOutputStream()
    var discarded = false

    override fun openOutput(): OutputStream = if (failAfterOpen) {
        object : OutputStream() {
            override fun write(b: Int) = throw IOException("disk full")
            override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("disk full")
        }
    } else {
        bytes
    }

    override fun discard() {
        discarded = true
    }
}

class ExportFormatTest {

    private fun rows(csv: String) = countCsvDataRows(StringReader(csv))

    @Test
    fun `header only and empty input have no data rows`() {
        assertEquals(0, rows(""))
        assertEquals(0, rows(HEADER))
        assertEquals(0, rows("$HEADER\n"))
        assertEquals(0, rows("$HEADER\n\n\n"))
    }

    @Test
    fun `counts records with or without a final line break`() {
        assertEquals(2, rows("$HEADER\n1,a\n2,b\n"))
        assertEquals(2, rows("$HEADER\n1,a\n2,b"))
        assertEquals(2, rows("$HEADER\r\n1,a\r\n2,b\r\n"))
    }

    @Test
    fun `line breaks and doubled quotes inside quoted fields stay in the record`() {
        assertEquals(1, rows("$HEADER\n1,\"first\nsecond\r\nthird\"\n"))
        assertEquals(2, rows("$HEADER\n1,\"say \"\"hi\"\"\nthere\"\n2,\"a,b\"\n"))
        assertEquals(1, rows("$HEADER\n1,\"\"\n"))
    }

    @Test
    fun `blank lines between records are not counted`() {
        assertEquals(2, rows("$HEADER\n\n1,a\n   \n2,b\n"))
    }

    @Test
    fun `file name uses ISO dates of the period`() {
        val period = Period(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertEquals("lampyris-transakce-2026-01-01-2026-12-31.csv", exportFileName(period))
    }

    @Test
    fun `presets resolve against today`() {
        assertEquals(Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), exportPeriod(ExportPeriodPreset.THIS_MONTH, TODAY, null))
        assertEquals(Period(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), exportPeriod(ExportPeriodPreset.LAST_MONTH, TODAY, null))
        assertEquals(Period(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)), exportPeriod(ExportPeriodPreset.THIS_YEAR, TODAY, null))
        assertNull(exportPeriod(ExportPeriodPreset.CUSTOM, TODAY, null))
        val custom = Period(LocalDate.of(2025, 3, 5), LocalDate.of(2025, 3, 9))
        assertEquals(custom, exportPeriod(ExportPeriodPreset.CUSTOM, TODAY, custom))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionExportViewModelTest {

    @TempDir
    lateinit var dir: File

    private lateinit var dispatcher: TestDispatcher
    private val extras = FakeExtras()

    @BeforeEach
    fun setUp() {
        dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun exportDir() = File(dir, "attachments")

    private val reports = mutableListOf<Pair<Period, Boolean>>()
    private val writeReport: suspend (Period, Boolean, File) -> Unit = { period, withTransactions, target ->
        reports += period to withTransactions
        target.writeText("%PDF")
    }

    private fun viewModel() = TransactionExportViewModel(extras, exportDir(), writeReport, ioDispatcher = dispatcher, clock = { TODAY })

    private fun settle() = dispatcher.scheduler.advanceUntilIdle()

    private fun filesInExportDir(): List<String> = exportDir().list()?.sorted().orEmpty()

    @Test
    fun `export writes the period's file, counts its rows and removes the temporary file`() {
        val vm = viewModel()
        vm.open()
        vm.selectPreset(ExportPeriodPreset.LAST_MONTH)
        vm.export()
        settle()

        assertEquals(listOf(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30)), extras.calls)
        val export = checkNotNull(vm.state.value.export)
        assertEquals("lampyris-transakce-2026-11-01-2026-11-30.csv", export.file.name)
        assertEquals(2, export.rows)
        assertEquals(export.file.length(), export.sizeBytes)
        assertEquals(extras.csv, export.file.readText())
        assertFalse(vm.state.value.exporting)
        assertNull(vm.state.value.notice)
        assertEquals(listOf(export.file.name), filesInExportDir())
        assertTrue(extras.lastTarget!!.name.endsWith(".part"))
    }

    @Test
    fun `the overview goes into a PDF of its own name`() {
        val vm = viewModel()
        vm.open(ExportKind.PDF)
        vm.setWithTransactions(true)
        vm.export()
        settle()

        val export = checkNotNull(vm.state.value.export)
        assertEquals(ExportKind.PDF, export.kind)
        assertEquals("lampyris-prehled-2026-12-01-2026-12-31.pdf", export.file.name)
        assertNull(export.rows)
        assertEquals(listOf(Period.thisMonth(TODAY) to true), reports)
        assertTrue(extras.calls.isEmpty())
        // A finished file is shown as it is, whatever format the dialog was asked for.
        vm.hide()
        vm.open(ExportKind.CSV)
        assertEquals(ExportKind.PDF, vm.state.value.kind)
    }

    @Test
    fun `custom range is exported and an older file of the same period is replaced`() {
        val period = Period(LocalDate.of(2025, 3, 5), LocalDate.of(2025, 3, 9))
        exportDir().mkdirs()
        File(exportDir(), exportFileName(period)).writeText("old")
        val vm = viewModel()
        vm.open()
        vm.selectCustomPeriod(period)
        vm.export()
        settle()

        assertEquals(ExportPeriodPreset.CUSTOM, vm.state.value.preset)
        assertEquals(listOf(period.start to period.end), extras.calls)
        assertEquals(extras.csv, File(exportDir(), exportFileName(period)).readText())
    }

    @Test
    fun `custom preset without a range cannot export`() {
        val vm = viewModel()
        vm.open()
        vm.selectPreset(ExportPeriodPreset.CUSTOM)
        assertFalse(vm.state.value.canExport)
        vm.export()
        settle()
        assertTrue(extras.calls.isEmpty())
    }

    @Test
    fun `a failed export shows the error and leaves no file`() {
        extras.error = FireflyException.Server(504, "Gateway Timeout")
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()

        assertInstanceOf(FireflyException.Server::class.java, vm.state.value.error)
        assertNull(vm.state.value.export)
        assertFalse(vm.state.value.exporting)
        assertNull(vm.state.value.notice)
        assertTrue(filesInExportDir().isEmpty())
    }

    @Test
    fun `cancelling stops the export and deletes the partial file`() {
        extras.gate = CompletableDeferred()
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        assertTrue(vm.state.value.exporting)
        assertTrue(extras.lastTarget!!.isFile)

        vm.cancelExport()
        settle()

        assertFalse(vm.state.value.exporting)
        assertNull(vm.state.value.export)
        assertNull(vm.state.value.error)
        assertTrue(filesInExportDir().isEmpty())
    }

    @Test
    fun `an export finished while the dialog is hidden is announced`() {
        extras.gate = CompletableDeferred()
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        vm.close() // during the export: hides only
        assertFalse(vm.state.value.dialogVisible)
        assertTrue(vm.state.value.exporting)
        assertTrue(vm.state.value.backgroundWork)

        extras.gate!!.complete(Unit)
        settle()

        assertEquals(ExportNotice.Ready, vm.state.value.notice)
        assertNotNull(vm.state.value.export)
        // Opening the dialog (snackbar action or the menu) shows the result and drops the announcement.
        vm.open()
        assertTrue(vm.state.value.dialogVisible)
        assertNotNull(vm.state.value.export)
        assertNull(vm.state.value.notice)
    }

    @Test
    fun `a failure while the dialog is hidden is announced`() {
        extras.gate = CompletableDeferred()
        extras.error = IOException("No space left on device")
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        vm.hide()
        extras.gate!!.complete(Unit)
        settle()

        val notice = assertInstanceOf(ExportNotice.Failed::class.java, vm.state.value.notice)
        assertInstanceOf(IOException::class.java, notice.error)
    }

    @Test
    fun `closing a finished export discards it, hiding keeps it`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        vm.hide()
        vm.open()
        assertNotNull(vm.state.value.export)

        vm.close()
        assertFalse(vm.state.value.dialogVisible)
        vm.open()
        assertNull(vm.state.value.export)
    }

    @Test
    fun `reopening drops a finished export whose file is gone`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        vm.hide()
        vm.state.value.export!!.file.delete()
        vm.open()
        assertNull(vm.state.value.export)
    }

    @Test
    fun `save copies the file into the target`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        val file = vm.state.value.export!!.file
        val target = FakeTarget()

        vm.saveCopy(file, target)
        settle()

        assertArrayEquals(file.readBytes(), target.bytes.toByteArray())
        assertEquals(ExportSaveStatus.Saved, vm.state.value.saveStatus)
        assertFalse(vm.state.value.saving)
        assertFalse(target.discarded)
    }

    @Test
    fun `a failed copy discards the document and reports in the dialog`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        val target = FakeTarget(failAfterOpen = true)

        vm.saveCopy(vm.state.value.export!!.file, target)
        settle()

        assertTrue(target.discarded)
        assertInstanceOf(ExportSaveStatus.Failed::class.java, vm.state.value.saveStatus)
        assertNull(vm.state.value.notice)
    }

    @Test
    fun `a copy without the dialog (after process death) is announced`() {
        exportDir().mkdirs()
        val file = File(exportDir(), "lampyris-transakce-2026-12-01-2026-12-31.csv").apply { writeText(HEADER) }
        val vm = viewModel()
        val target = FakeTarget()

        vm.saveCopy(file, target)
        settle()

        assertEquals(ExportNotice.Saved, vm.state.value.notice)
        assertEquals(HEADER, target.bytes.toString(Charsets.UTF_8))
    }

    @Test
    fun `saving a vanished file returns the dialog to the period choice`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()
        val file = vm.state.value.export!!.file
        file.delete()

        vm.saveCopy(file, FakeTarget())
        settle()

        assertNull(vm.state.value.export)
        assertInstanceOf(ExportFileMissingException::class.java, vm.state.value.error)
    }

    @Test
    fun `a missing share app hides the dialog and keeps the export`() {
        val vm = viewModel()
        vm.open()
        vm.export()
        settle()

        vm.onLaunchFailed(ExportNotice.NoShareApp)

        assertFalse(vm.state.value.dialogVisible)
        assertEquals(ExportNotice.NoShareApp, vm.state.value.notice)
        assertNotNull(vm.state.value.export)
    }
}
