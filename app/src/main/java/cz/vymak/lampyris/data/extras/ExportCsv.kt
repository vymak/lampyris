package cz.vymak.lampyris.data.extras

import cz.vymak.lampyris.data.repository.parseLocalDate
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.time.LocalDate

/**
 * The transactions CSV of Firefly III v6.7.15 (`ExportDataGenerator::exportTransactions` with league/csv 9.30.1;
 * docs/PHASE4_NOTES.md B.5): UTF-8 without BOM, `,` as delimiter, `"` as enclosure, LF line endings, minimal quoting
 * like PHP `fputcsv` (a field is quoted when it contains `,` `"` `\` a space, a tab, CR or LF; quotes are doubled),
 * and formula escaping since v6.7.0 (a TEXT cell starting with `=` `-` `+` `@` TAB CR or `'` gets a leading `'`, so a
 * withdrawal's amount is `'-1360.00`). Notes may contain line breaks inside a quoted field.
 */
internal object ExportCsv {

    /** The 53 header columns, in order: 28 base columns and the 25 `firefly.journal_meta_fields`. */
    val TRANSACTION_COLUMNS: List<String> = listOf(
        "user_id", "group_id", "journal_id", "created_at", "updated_at", "group_title", "type", "currency_code",
        "amount", "foreign_currency_code", "foreign_amount", "primary_currency_code", "pc_amount", "pc_foreign_amount",
        "description", "date", "source_name", "source_iban", "source_type", "destination_name", "destination_iban",
        "destination_type", "reconciled", "category", "budget", "bill", "tags", "notes",
        // journal_meta_fields
        "sepa_cc", "sepa_ct_op", "sepa_ct_id", "sepa_db", "sepa_country", "sepa_ep", "sepa_ci", "sepa_batch_id",
        "external_url", "interest_date", "book_date", "process_date", "due_date", "payment_date", "invoice_date",
        "recurrence_id", "internal_reference", "bunq_payment_id", "import_hash", "import_hash_v2", "external_id",
        "original_source", "recurrence_total", "recurrence_count", "recurrence_date",
    )

    /** Name of the journal date column (ATOM in the server's zone; its first 10 characters are the day). */
    const val DATE_COLUMN = "date"

    private const val LINE_END = "\n"

    private val FORMULA_STARTS = charArrayOf('=', '-', '+', '@', '\t', '\r', '\'')

    /** Characters that make PHP `fputcsv` enclose a field: delimiter, enclosure, escape, space, tab, CR, LF. */
    private val QUOTE_TRIGGERS = charArrayOf(',', '"', '\\', ' ', '\t', '\r', '\n')

    /** The header line (with its line end). */
    fun headerLine(): String = TRANSACTION_COLUMNS.joinToString(",") { quoted(it) } + LINE_END

    /** One record (with its line end). Text cells are formula-escaped; [Cell.Raw] cells (ids, booleans) are not. */
    fun line(cells: List<Cell>): String = cells.joinToString(",") { cell ->
        when (cell) {
            is Cell.Text -> quoted(escapeFormula(cell.value.orEmpty()))
            is Cell.Raw -> quoted(cell.value)
        }
    } + LINE_END

    /** A cell of [line]. */
    sealed interface Cell {
        /** User or server text: formula-escaped like league/csv EscapeFormula. Null is written as an empty field. */
        data class Text(val value: String?) : Cell

        /** An integer or boolean column written as is (PHP int/bool cells are never escaped). */
        data class Raw(val value: String) : Cell
    }

    /** `'` before a text cell that a spreadsheet would read as a formula (league/csv EscapeFormula). */
    fun escapeFormula(value: String): String =
        if (value.isNotEmpty() && value[0] in FORMULA_STARTS) "'$value" else value

    /** Reverses [escapeFormula]: drops a leading `'` when the next character is one that is escaped. */
    fun unescapeFormula(value: String): String =
        if (value.length >= 2 && value[0] == '\'' && value[1] in FORMULA_STARTS) value.substring(1) else value

    private fun quoted(value: String): String {
        return if (value.any { it in QUOTE_TRIGGERS }) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    /**
     * Copies the header and every record whose [DATE_COLUMN] is on [day] from the export [input] to [output]. Used
     * for a single-day export, which the server only gives as day..day+1 (start must be strictly before end).
     * Records are copied as they came (quoting, escaping and line breaks inside fields kept). Without a date column
     * in the header nothing is filtered. Checks for cancellation between records; [output] is flushed, not closed.
     */
    suspend fun copyRowsOfDay(input: InputStream, output: OutputStream, day: LocalDate) {
        val reader = CsvRecordReader(BufferedReader(InputStreamReader(input, Charsets.UTF_8), BUFFER_SIZE))
        val writer = OutputStreamWriter(output, Charsets.UTF_8).buffered(BUFFER_SIZE)
        val header = reader.next()
        if (header != null) {
            writer.write(header.raw)
            val dateIndex = header.fields.indexOfFirst { it.trim().removePrefix(BOM) == DATE_COLUMN }
            while (true) {
                currentCoroutineContext().ensureActive()
                val record = reader.next() ?: break
                val keep = dateIndex < 0 ||
                    parseLocalDate(record.fields.getOrNull(dateIndex)?.let { unescapeFormula(it.trim()) }) == day
                if (keep) writer.write(record.raw)
            }
        }
        writer.flush()
    }

    private const val BOM = "\uFEFF"
    private const val BUFFER_SIZE = 64 * 1024
}

/** A CSV record: its exact text (with the line end) and its unquoted fields. */
internal class CsvRecord(val raw: String, val fields: List<String>)

/**
 * Reads RFC 4180 records (quoted fields with doubled quotes and line breaks inside, LF or CRLF line ends) one at a
 * time, so a large export never has to fit in memory. A blank line is a record with one empty field. One record may
 * be at most [maxRecordChars] long: a quote that is never closed would otherwise read the rest of the input into
 * memory as a single record.
 */
internal class CsvRecordReader(private val reader: Reader, private val maxRecordChars: Int = MAX_RECORD_CHARS) {

    private var pending = NONE

    private fun read(): Int {
        val next = pending
        if (next != NONE) {
            pending = NONE
            return next
        }
        return reader.read()
    }

    /** The next record, or null at the end of the input. */
    fun next(): CsvRecord? {
        val raw = StringBuilder()
        val fields = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var fieldStarted = false
        while (true) {
            val c = read()
            if (c == NONE) {
                if (raw.isEmpty()) return null
                fields += field.toString()
                return CsvRecord(raw.toString(), fields)
            }
            val ch = c.toChar()
            if (raw.length >= maxRecordChars) {
                throw FireflyException.Server(0, "A CSV record is longer than $maxRecordChars characters")
            }
            raw.append(ch)
            if (inQuotes) {
                if (ch == '"') {
                    val after = read()
                    if (after == '"'.code) {
                        raw.append('"')
                        field.append('"')
                    } else {
                        inQuotes = false
                        pending = after
                    }
                } else {
                    field.append(ch)
                }
                continue
            }
            when (ch) {
                '"' -> if (!fieldStarted) {
                    inQuotes = true
                    fieldStarted = true
                } else {
                    field.append(ch)
                }
                ',' -> {
                    fields += field.toString()
                    field.setLength(0)
                    fieldStarted = false
                }
                '\n' -> {
                    fields += field.toString()
                    return CsvRecord(raw.toString(), fields)
                }
                '\r' -> Unit // part of CRLF (kept in raw); a bare CR is not a line end
                else -> {
                    field.append(ch)
                    fieldStarted = true
                }
            }
        }
    }

    companion object {
        private const val NONE = -1

        /** About 1 M characters: far above any real row (notes included), far below what would exhaust the heap. */
        const val MAX_RECORD_CHARS = 1 shl 20
    }
}
