package cz.vymak.lampyris.statements

import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/** A CSV record with the (1-based) line it starts on; [isOpen]: the file ends inside its quoted field. */
internal class CsvLine(val line: Int, val cells: List<String>, val isOpen: Boolean = false)

/**
 * CSV exports of Czech banks:
 * - KB+ (Komerční banka): "key;value" lines with the account, then the header "Datum zauctovani;Datum provedeni;…";
 * - ČSOB: the header "číslo účtu;datum zaúčtování;částka;…", the own account in every row.
 *
 * Headers are compared without case and diacritics. A data row whose date or amount cannot be read stops the import
 * with its line number: a file that differs from the expected layout is never imported in part.
 */
internal object CsvStatements {

    private val KB_HEADER = listOf("datum zauctovani", "datum provedeni")
    private val CSOB_HEADER = listOf("cislo uctu", "datum zauctovani", "castka")
    private val AMOUNT = Regex("^-?\\d+(\\.\\d+)?$")
    private val CARD = Regex("kartou", RegexOption.IGNORE_CASE)
    private val FOREIGN = Regex("^(-?[\\d\\s\u00a0.,]+)[\\s\u00a0]+([A-Za-z]{3})$")

    /**
     * Splits CSV text into records; "" escapes a quote, quoted fields may span lines; blank records are dropped. Only a
     * quote at the start of a field opens a quoted one: in `monitor 24" LG` it is a part of the text.
     */
    fun lines(text: String, separator: Char = ';'): List<CsvLine> {
        val rows = mutableListOf<CsvLine>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var line = 1
        var start = 1

        fun endField() {
            row += field.toString().trim()
            field.setLength(0)
        }

        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                    field.append('"')
                    i++
                }
                quoted && c == '"' -> quoted = false
                quoted -> {
                    if (c == '\n') line++
                    field.append(c)
                }
                c == '"' && field.isBlank() -> {
                    field.setLength(0)
                    quoted = true
                }
                c == separator -> endField()
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    endField()
                    rows += CsvLine(start, row)
                    row = mutableListOf()
                    line++
                    start = line
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            endField()
            rows += CsvLine(start, row, isOpen = quoted)
        }
        return rows.filter { record -> record.cells.any { it.isNotEmpty() } }
    }

    /** A signed amount "-1 234,50" / "1234.5" / "+12"; null when malformed. */
    fun amount(raw: String?): BigDecimal? {
        val text = raw.orEmpty().replace(BLANKS, "").removePrefix("+").replaceFirst(',', '.')
        return if (AMOUNT.matches(text)) text.toBigDecimalOrNull() else null
    }

    /** Which bank's CSV [rows] are, or null. */
    fun detect(rows: List<CsvLine>): StatementFormat? = when {
        rows.any { it.startsWith(KB_HEADER) } -> StatementFormat.KB_CSV
        rows.any { it.startsWith(CSOB_HEADER) } -> StatementFormat.CSOB_CSV
        else -> null
    }

    private fun CsvLine.startsWith(header: List<String>) =
        header.withIndex().all { (i, name) -> fold(cells.getOrElse(i) { "" }) == name }

    /** The values of a data row by the folded header names. */
    private class Record(private val header: CsvLine, private val index: Map<String, Int>, val row: CsvLine) {
        operator fun get(name: String): String = index[name]?.let { row.cells.getOrNull(it) }.orEmpty().trim()

        fun text(name: String): String? = this[name].orNullIfBlank()

        fun date(name: String): LocalDate = statementDate(this[name]) ?: fail(name)

        fun amount(name: String): BigDecimal = CsvStatements.amount(this[name]) ?: fail(name)

        private fun fail(name: String): Nothing {
            val original = header.cells.firstOrNull { fold(it) == name } ?: name
            throw StatementException.atLine(row.line, AppTexts.string(R.string.import_csv_field, original, this[name]))
        }
    }

    /** The data rows below the header that starts with [names]; every one of [required] must be in it. */
    private fun records(rows: List<CsvLine>, names: List<String>, required: List<String>): List<Record> {
        val at = rows.indexOfFirst { it.startsWith(names) }
        if (at < 0) throw StatementException(StatementException.Code.UNKNOWN_FORMAT)
        val header = rows[at]
        val index = header.cells.withIndex().associate { (i, cell) -> fold(cell) to i }
        // The quoted field has swallowed every payment behind it.
        rows.lastOrNull()?.takeIf { it.isOpen }?.let {
            throw StatementException.atLine(it.line, AppTexts.string(R.string.import_csv_quote))
        }
        required.firstOrNull { it !in index }?.let {
            throw StatementException.atLine(header.line, AppTexts.string(R.string.import_csv_column, it))
        }
        return rows.drop(at + 1).map { Record(header, index, it) }
    }

    private fun prefixed(prefix: String, value: String) = value.takeIf { it.isNotEmpty() }?.let { "$prefix:$it" }

    fun parseKb(rows: List<CsvLine>): ParsedStatement {
        val records = records(rows, KB_HEADER, listOf("datum zauctovani", "castka"))
        val meta = rows.takeWhile { !it.startsWith(KB_HEADER) }
            .filter { it.cells.size > 1 && it.cells[0].isNotEmpty() }
            .associate { fold(it.cells[0]) to it.cells[1].trim() }
        val accountCurrency =
            (meta["mena"].orNullIfBlank() ?: meta["mena uctu / hlavni mena uctu"].orNullIfBlank() ?: "CZK")
                .uppercase(Locale.ROOT)
        val out = records.mapIndexed { i, record ->
            val date = record.date("datum zauctovani")
            val amount = record.amount("castka")
            val currency = (record.text("mena") ?: accountCurrency).uppercase(Locale.ROOT)
            val name = record.text("nazev protiuctu")
            val operation = record.text("typ transakce")
            val message = record.text("zprava pro prijemce")
            val description = record.text("popis pro me") ?: message ?: name ?: operation ?: defaultDescription()
            val originalCurrency = record["originalni mena"].uppercase(Locale.ROOT)
            val foreign = amount(record["originalni castka"])
                ?.takeIf { originalCurrency.isNotEmpty() && originalCurrency != currency }
            StatementRow(
                index = i,
                date = date,
                valueDate = statementDate(record["datum provedeni"]) ?: date,
                amount = amount,
                currency = currency,
                counterpartyAccount = AccountNumbers.normalize(record["protistrana"]),
                counterpartyName = name,
                description = description,
                operation = operation,
                externalId = record.text("identifikace transakce"),
                foreignAmount = foreign?.abs(),
                foreignCurrency = originalCurrency.takeIf { foreign != null },
                notes = noteOf(
                    listOf(
                        operation,
                        prefixed("VS", record["vs"]),
                        prefixed("KS", record["ks"]),
                        prefixed("SS", record["ss"]),
                        message.takeIf { it != description },
                    ),
                ),
            )
        }
        if (out.isEmpty()) throw StatementException(StatementException.Code.NO_ROWS)
        return ParsedStatement(
            format = StatementFormat.KB_CSV,
            // A KB+ export writes the number without the bank code.
            accountNumber = AccountNumbers.normalize(meta["cislo uctu"], "0100"),
            iban = meta["iban"].orNullIfBlank()?.replace(BLANKS, "")?.uppercase(Locale.ROOT),
            currency = accountCurrency,
            start = statementDate(meta["vypis od"]) ?: out.minOf { it.date },
            end = statementDate(meta["vypis do"]) ?: out.maxOf { it.date },
            closingBalance = null,
            rows = out,
        )
    }

    fun parseCsob(rows: List<CsvLine>): ParsedStatement {
        val out = mutableListOf<StatementRow>()
        var account: String? = null
        var mainCurrency = "CZK"
        for (record in records(rows, CSOB_HEADER, CSOB_HEADER)) {
            val own = AccountNumbers.normalize(record["cislo uctu"])
            // One file, one account: a row of another account means the file is not what it seems.
            if (account != null && own != null && own != account) {
                throw StatementException.atLine(
                    record.row.line,
                    AppTexts.string(R.string.import_csv_other_account, own, account),
                )
            }
            account = account ?: own
            val date = record.date("datum zauctovani")
            val amount = record.amount("castka")
            val currency = (record.text("mena") ?: mainCurrency).uppercase(Locale.ROOT)
            mainCurrency = currency
            val name = record.text("jmeno protistrany")
            val operation = record.text("oznaceni operace")
            val ownNote = record.text("vlastni poznamka")
            val message = record.text("zprava")
            val card = CsobCardMessage.details(message.takeIf { CARD.containsMatchIn(operation.orEmpty()) })
            val description = card.merchant
                ?: record.text("nazev trvaleho prikazu")
                ?: (if (name != null && ownNote != null) "$name – $ownNote" else null)
                ?: name ?: ownNote ?: message ?: operation ?: defaultDescription()
            val foreign = foreign(record["puvodni transakce"], currency)
            out += StatementRow(
                index = out.size,
                date = date,
                valueDate = card.valueDate ?: date,
                amount = amount,
                currency = currency,
                counterpartyAccount = AccountNumbers.normalize(record["cislo protiuctu"], record["kod banky protiuctu"]),
                counterpartyName = name,
                description = description,
                operation = operation,
                externalId = record.text("id transakce"),
                foreignAmount = foreign?.first,
                foreignCurrency = foreign?.second,
                notes = noteOf(
                    listOf(
                        operation,
                        prefixed("VS", record["variabilni symbol"]),
                        prefixed("KS", record["konstantni symbol"]),
                        prefixed("SS", record["specificky symbol"]),
                        message.takeIf { it != description },
                    ),
                ),
            )
        }
        if (out.isEmpty()) throw StatementException(StatementException.Code.NO_ROWS)
        return ParsedStatement(
            format = StatementFormat.CSOB_CSV,
            accountNumber = account,
            iban = null,
            currency = mainCurrency,
            start = out.minOf { it.date },
            end = out.maxOf { it.date },
            closingBalance = null,
            rows = out,
        )
    }

    /** "12,50 EUR" (ČSOB "původní transakce") when the currency differs from [currency]. */
    private fun foreign(raw: String, currency: String): Pair<BigDecimal, String>? {
        val (amount, code) = FOREIGN.find(raw.trim())?.destructured ?: return null
        val foreignCode = code.uppercase(Locale.ROOT)
        if (foreignCode == currency) return null
        return amount(amount)?.let { it.abs() to foreignCode }
    }

    fun defaultDescription(): String = AppTexts.string(R.string.import_default_description)
}

/**
 * A ČSOB card payment from its message: "Místo: Rohlik.cz, Částka: 459,90 CZK 08.12.2026" in the CSV, "Misto:
 * CLOUDFLARE CLOUDFLARE.CO Castka: 8.2 USD 10.12.2026" in GPC and XML. GPC cuts the message into pieces of 35
 * characters, so a space may stand inside the currency or the date.
 */
internal object CsobCardMessage {

    class Details(val valueDate: LocalDate?, val merchant: String?, val amount: BigDecimal?, val currency: String?)

    class Payment(
        val valueDate: LocalDate,
        val merchant: String,
        val foreignAmount: BigDecimal?,
        val foreignCurrency: String?,
    )

    private val PAID = Regex(
        "[ČčCc][aáAÁ]stka:\\s*([\\d.,\\s\u00a0]+?)\\s*([A-Z]\\s?[A-Z]\\s?[A-Z])\\s*" +
            "((?:\\d\\s?){1,2}\\.\\s?(?:\\d\\s?){1,2}\\.\\s?(?:\\d\\s?){3}\\d)",
        RegexOption.IGNORE_CASE,
    )
    private val PLACE = Regex(
        "M[iíIÍ]sto:\\s*([^,;\\n]+?)\\s*(?:[,;\\n]|[ČčCc][aáAÁ]stka:|$)",
        RegexOption.IGNORE_CASE,
    )

    fun details(message: String?): Details {
        val paid = PAID.find(message.orEmpty())?.groupValues
        return Details(
            valueDate = paid?.let { statementDate(it[3].replace(BLANKS, "")) },
            merchant = PLACE.find(message.orEmpty())?.groupValues?.get(1).orNullIfBlank(),
            amount = paid?.let { CsvStatements.amount(it[1]) },
            currency = paid?.get(2)?.replace(BLANKS, "")?.uppercase(Locale.ROOT),
        )
    }

    /** The payment when [message] is a whole card payment text (place and day), otherwise null: for GPC and XML. */
    fun payment(message: String?, currency: String): Payment? {
        val details = details(message)
        val foreign = details.amount != null && details.currency != null &&
            details.currency != currency.uppercase(Locale.ROOT)
        return Payment(
            valueDate = details.valueDate ?: return null,
            merchant = details.merchant ?: return null,
            foreignAmount = details.amount?.abs()?.takeIf { foreign },
            foreignCurrency = details.currency?.takeIf { foreign },
        )
    }
}
