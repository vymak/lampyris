package cz.vymak.lampyris.ui.export

import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.Period
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.Reader
import java.time.LocalDate

// Pure helpers of the export (no Android imports; unit-tested in TransactionExportTest).

/** MIME type of the exported file for sharing and for the "save to device" document picker. */
const val CSV_MIME_TYPE: String = "text/csv"
const val PDF_MIME_TYPE: String = "application/pdf"

/** What the export makes: the server's CSV of the transactions, or the financial overview drawn on the phone. */
enum class ExportKind(val mimeType: String) { CSV(CSV_MIME_TYPE), PDF(PDF_MIME_TYPE) }

/** Period choices of the export dialog. */
enum class ExportPeriodPreset { THIS_MONTH, LAST_MONTH, THIS_YEAR, CUSTOM }

/** The inclusive period of [preset] on [today]; [custom] for [ExportPeriodPreset.CUSTOM] (null while none is picked). */
fun exportPeriod(preset: ExportPeriodPreset, today: LocalDate, custom: Period?): Period? = when (preset) {
    ExportPeriodPreset.THIS_MONTH -> Period.thisMonth(today)
    ExportPeriodPreset.LAST_MONTH -> Period.lastMonth(today)
    ExportPeriodPreset.THIS_YEAR -> Period.thisYear(today)
    ExportPeriodPreset.CUSTOM -> custom
}

/**
 * Our own name of the exported file (the server's Content-Disposition name is a timestamp):
 * `lampyris-transakce-2026-12-01-2026-12-31.csv` / `lampyris-transactions-2026-12-01-2026-12-31.csv`. ASCII only, so
 * every app and file system accepts it.
 */
fun exportFileName(period: Period, kind: ExportKind = ExportKind.CSV): String = when (kind) {
    ExportKind.CSV -> "lampyris-${AppTexts.pick("transakce", "transactions")}-${period.start}-${period.end}.csv"
    ExportKind.PDF -> "lampyris-${AppTexts.pick("prehled", "overview")}-${period.start}-${period.end}.pdf"
}

/** [reason]: why the finished file could not be copied into the document the user picked. */
class ExportSaveException(val reason: Throwable) : IOException(reason)

/**
 * Copies [source] into [target], the document the user created in the system picker. A failed copy removes the
 * half-written document. Returns the failure, or null.
 */
internal suspend fun copyExport(source: File, target: ExportSaveTarget, ioDispatcher: CoroutineDispatcher): Throwable? = try {
    withContext(ioDispatcher) {
        if (!source.isFile) throw ExportFileMissingException()
        try {
            source.inputStream().use { input -> target.openOutput().use { output -> input.copyTo(output, COPY_BUFFER_SIZE) } }
        } catch (e: Exception) {
            target.discard()
            throw e
        }
    }
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e
}

private const val COPY_BUFFER_SIZE = 64 * 1024

/** The exported file is gone (the cache was cleaned or the system freed storage): export again. */
class ExportFileMissingException : IOException("The exported file no longer exists")

/**
 * Number of data records (without the header line) in a CSV read from [reader]. Line breaks inside quoted fields
 * (Firefly III keeps the newlines of notes) do not end a record, `""` inside a quoted field is an escaped quote, CRLF
 * and LF both end a record and blank lines are not counted. Firefly III writes one record per split (journal), so a
 * split transaction counts once per part. Does not close [reader].
 */
fun countCsvDataRows(reader: Reader): Int {
    var records = 0
    var inQuotes = false
    var recordHasContent = false
    val buffer = CharArray(BUFFER_CHARS)
    while (true) {
        val read = reader.read(buffer)
        if (read < 0) break
        for (index in 0 until read) {
            when (val char = buffer[index]) {
                '"' -> {
                    // A doubled quote toggles twice, so it never leaves the field.
                    inQuotes = !inQuotes
                    recordHasContent = true
                }
                '\n' -> if (inQuotes) {
                    recordHasContent = true
                } else {
                    if (recordHasContent) records++
                    recordHasContent = false
                }
                '\r' -> if (inQuotes) recordHasContent = true
                else -> if (!char.isWhitespace() || inQuotes) recordHasContent = true
            }
        }
    }
    if (recordHasContent) records++
    return (records - 1).coerceAtLeast(0)
}

/** [countCsvDataRows] of a UTF-8 file. Blocking IO; throws IOException when the file cannot be read. */
fun countCsvDataRows(file: File): Int = file.bufferedReader(Charsets.UTF_8).use { countCsvDataRows(it) }

private const val BUFFER_CHARS = 16 * 1024
