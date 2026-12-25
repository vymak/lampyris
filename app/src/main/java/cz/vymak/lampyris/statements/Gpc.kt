package cz.vymak.lampyris.statements

import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.LocalDate

/**
 * GPC statements (the Czech ABO fixed-width format; ČSOB internet banking offers it as "GPC"). Lines of 128 characters
 * (shorter ones are padded: some exports trim trailing spaces). Positions are 1-based:
 *
 * - 074 header: 4-19 own account (prefix 6 + number 10 digits, no bank code), 20-39 name, 40-45 day of the old balance
 *   (DDMMYY), 46-59 old balance in hundredths + 60 sign, 61-74 new balance + 75 sign, 76-89 debit turnover + 90 sign,
 *   91-104 credit turnover + 105 sign, 106-108 statement number, 109-114 statement date.
 * - 075 item: 4-19 own account, 20-35 counter-account, 36-48 document number, 49-60 amount, 61 accounting code (1
 *   debit, 2 credit, 4 reversal of a debit, 5 reversal of a credit), 62-71 variable symbol, 72-81 "00" + bank code +
 *   constant symbol, 82-91 specific symbol, 92-97 value date, 98-117 counterparty name (ČSOB puts the cut payment type
 *   there when it has no name), 119-122 currency (ISO numeric), 123-128 booking date.
 * - 076 (extended ABO): 4-29 the bank's transaction id, 30-35 date, 36-70 short operation text, 71-105 payment type.
 * - 078 / 079: messages of the preceding item (4-38 and 39-73).
 *
 * Nothing is guessed: an unknown record, a malformed amount or date, an unknown code, an item of another account, or
 * items that do not add up to the header stop the import with the line and the reason.
 */
internal object Gpc {

    const val LINE_LENGTH = 128
    private val LINE_BREAK = Regex("\\r?\\n")
    private val HEADER = Regex("^074\\d{16}")

    /** ISO 4217 numeric codes of the currencies a Czech account is likely to have. */
    private val CURRENCIES = mapOf(
        "203" to "CZK", "978" to "EUR", "840" to "USD", "826" to "GBP", "985" to "PLN", "348" to "HUF", "756" to "CHF",
        "946" to "RON", "975" to "BGN", "752" to "SEK", "578" to "NOK", "208" to "DKK", "124" to "CAD", "036" to "AUD",
        "392" to "JPY",
    )

    private class Header(
        val line: Int,
        val account: String,
        /** The day of [oldBalance]: the statement goes on from the next one. Null when the bank leaves it out. */
        val oldDate: LocalDate?,
        val oldBalance: BigDecimal,
        val newBalance: BigDecimal,
        val debitTurnover: BigDecimal,
        val creditTurnover: BigDecimal,
        val number: String,
        val date: LocalDate,
    ) {
        val items = mutableListOf<Item>()
    }

    private class Item(
        val date: LocalDate,
        /** Whether [date] is the booking date of the bank, not the value date in its place. */
        val isBooked: Boolean,
        val valueDate: LocalDate?,
        val amount: BigDecimal,
        val currency: String,
        val counterpartyAccount: String?,
        val name: String?,
        val document: String,
        val reversal: Boolean,
        val symbols: List<String>,
    ) {
        var bankId: String? = null
        var operationShort: String? = null
        var paymentType: String? = null
        val messages = mutableListOf<String>()
    }

    /** Whether [text] looks like a GPC file (the first record is a 074 header). */
    fun matches(text: String): Boolean =
        text.lineSequence().firstOrNull { it.isNotBlank() }?.let { HEADER.containsMatchIn(it) } == true

    /** One line by its 1-based positions; every reader fails with the line, the field's name and its value. */
    private class Fields(private val text: String, val line: Int) {

        fun at(from: Int, to: Int = from): String = text.substring(from - 1, to)

        fun fail(field: String, value: String): Nothing =
            throw StatementException.atLine(line, AppTexts.string(R.string.import_gpc_field, field, value.trim()))

        fun digits(from: Int, to: Int, field: String): String {
            val value = at(from, to)
            return if (isDigits(value)) value else fail(field, value)
        }

        /** Hundredths. */
        fun amount(from: Int, to: Int, field: String): BigDecimal = BigDecimal(digits(from, to, field)).movePointLeft(2)

        /** The sign follows the amount; turnovers in ČSOB files carry "0" for a positive one. */
        fun signed(from: Int, to: Int, field: String): BigDecimal {
            val amount = amount(from, to, field)
            return when (val sign = at(to + 1)) {
                "-" -> amount.negate()
                "+", "0" -> amount
                else -> fail(field, sign)
            }
        }

        /** DDMMYY; a blank or zero date is null. */
        fun dateOrNull(from: Int, to: Int, field: String): LocalDate? {
            val value = at(from, to)
            return if (value.isBlank() || isZeros(value)) null else date(from, to, field)
        }

        fun date(from: Int, to: Int, field: String): LocalDate {
            val value = at(from, to)
            if (!isDigits(value)) fail(field, value)
            val year = value.substring(4).toInt().let { if (it < 70) 2000 + it else 1900 + it }
            return dateOrNull(year.toString(), value.substring(2, 4), value.substring(0, 2)) ?: fail(field, value)
        }

        /** The same, null also for what is no date: for a field nothing else depends on. */
        fun dateIfAny(from: Int, to: Int): LocalDate? = try {
            dateOrNull(from, to, "")
        } catch (_: StatementException) {
            null
        }

        fun text(from: Int, to: Int): String? = at(from, to).orNullIfBlank()
    }

    private fun isDigits(text: String) = text.all { it in '0'..'9' }

    private fun isZeros(text: String) = text.all { it == '0' }

    /** "prefix(6)+number(10)" in the canonical form; null for all zeros. */
    private fun accountOf(sixteen: String, bank: String? = null): String? {
        if (isZeros(sixteen)) return null
        val code = bank?.takeUnless(::isZeros)?.let { "/$it" }.orEmpty()
        return AccountNumbers.normalize("${sixteen.take(6)}-${sixteen.drop(6)}$code")
    }

    private fun symbol(prefix: String, digits: String): String? =
        digits.trimStart('0').takeIf { it.isNotEmpty() }?.let { "$prefix:$it" }

    fun parse(text: String): ParsedStatement {
        val headers = readRecords(text)
        val first = headers.firstOrNull() ?: throw StatementException(StatementException.Code.UNKNOWN_FORMAT)
        headers.firstOrNull { it.account != first.account }?.let {
            throw StatementException.atLine(
                it.line,
                AppTexts.string(R.string.import_gpc_account, it.account, first.account),
            )
        }
        headers.forEach(::checkSums)

        val accountKey = accountOf(first.account) ?: first.account
        val seen = HashMap<String, Int>()
        val rows = headers.flatMap { it.items }.mapIndexed { index, item ->
            // The document number is unique within the file only as "number#2" when it repeats.
            val base = item.bankId ?: item.document.takeIf { it.isNotEmpty() }?.let { "$accountKey:$it" }
            val externalId = base?.let {
                val count = (seen[it] ?: 0) + 1
                seen[it] = count
                if (count == 1) it else "$it#$count"
            }
            rowOf(item, index, externalId).copy(isWeakId = item.bankId == null)
        }
        if (rows.isEmpty()) throw StatementException(StatementException.Code.NO_ROWS)
        val last = headers.sortedBy { it.date }.last()
        return ParsedStatement(
            format = StatementFormat.GPC,
            accountNumber = accountOf(first.account),
            iban = null,
            currency = rows.first().currency,
            start = rows.minOf { it.date },
            end = maxOf(rows.maxOf { it.date }, last.date),
            closingBalance = last.newBalance,
            rows = rows,
            covers = coveredDays(headers),
        )
    }

    /**
     * The days a statement is for: from the day after its old balance (or from the first booking, for a bank that puts the
     * first day there) to its own date. Without a day of the old balance the bookings tell it, unless one of them has only a
     * value date.
     */
    private fun coveredDays(headers: List<Header>): ClosedRange<LocalDate>? {
        val days = headers.flatMap { header ->
            val opened = header.oldDate?.takeIf { it < header.date }?.plusDays(1)
            if (opened == null && header.items.any { !it.isBooked }) return null
            listOf(opened ?: header.date, header.date) + header.items.filter { it.isBooked }.map { it.date }
        }
        return days.min()..days.max()
    }

    private fun readRecords(text: String): List<Header> {
        val headers = mutableListOf<Header>()
        var lastItem: Item? = null
        text.split(LINE_BREAK).forEachIndexed { i, raw ->
            val line = i + 1
            val trimmed = raw.trimEnd { it.isWhitespace() || it == '\u001a' }
            if (trimmed.isEmpty()) return@forEachIndexed
            if (trimmed.length > LINE_LENGTH) {
                throw StatementException.atLine(
                    line,
                    AppTexts.string(R.string.import_gpc_length, trimmed.length, LINE_LENGTH),
                )
            }
            val f = Fields(trimmed.padEnd(LINE_LENGTH), line)
            when (val type = f.at(1, 3)) {
                "074" -> {
                    headers += readHeader(f)
                    lastItem = null
                }
                "075" -> {
                    val header = headers.lastOrNull()
                        ?: throw StatementException.atLine(line, AppTexts.string(R.string.import_gpc_no_header))
                    lastItem = readItem(f, header).also { header.items += it }
                }
                "076", "078", "079" -> {
                    val item = lastItem
                        ?: throw StatementException.atLine(line, AppTexts.string(R.string.import_gpc_orphan))
                    if (type == "076") {
                        item.bankId = f.text(4, 29)?.takeUnless(::isZeros)
                        f.dateOrNull(30, 35, AppTexts.string(R.string.import_gpc_f_date))
                        item.operationShort = f.text(36, 70)
                        item.paymentType = f.text(71, 105)
                    } else {
                        item.messages += listOfNotNull(f.text(4, 38), f.text(39, 73))
                    }
                }
                else -> throw StatementException.atLine(line, AppTexts.string(R.string.import_gpc_record, type))
            }
        }
        return headers
    }

    private fun readHeader(f: Fields) = Header(
        line = f.line,
        account = f.digits(4, 19, AppTexts.string(R.string.import_gpc_f_account)),
        oldDate = f.dateIfAny(40, 45),
        oldBalance = f.signed(46, 59, AppTexts.string(R.string.import_gpc_f_old_balance)),
        newBalance = f.signed(61, 74, AppTexts.string(R.string.import_gpc_f_new_balance)),
        debitTurnover = f.signed(76, 89, AppTexts.string(R.string.import_gpc_f_turnover)).abs(),
        creditTurnover = f.signed(91, 104, AppTexts.string(R.string.import_gpc_f_turnover)).abs(),
        number = f.at(106, 108).trim().trimStart('0').ifEmpty { "?" },
        date = f.date(109, 114, AppTexts.string(R.string.import_gpc_f_statement_date)),
    )

    private fun readItem(f: Fields, header: Header): Item {
        val own = f.digits(4, 19, AppTexts.string(R.string.import_gpc_f_account))
        if (own != header.account) {
            throw StatementException.atLine(f.line, AppTexts.string(R.string.import_gpc_account, own, header.account))
        }
        val counter = f.digits(20, 35, AppTexts.string(R.string.import_gpc_f_counter_account))
        val document = f.digits(36, 48, AppTexts.string(R.string.import_gpc_f_document)).trimStart('0')
        val amount = f.amount(49, 60, AppTexts.string(R.string.import_gpc_f_amount))
        val code = f.at(61)
        if (code !in listOf("1", "2", "4", "5")) {
            throw StatementException.atLine(f.line, AppTexts.string(R.string.import_gpc_code, code.trim()))
        }
        val variable = f.digits(62, 71, "VS")
        val constant = f.digits(72, 81, "KS")
        val specific = f.digits(82, 91, "SS")
        val valueDate = f.dateOrNull(92, 97, AppTexts.string(R.string.import_gpc_f_value_date))
        val bookingDate = f.dateOrNull(123, 128, AppTexts.string(R.string.import_gpc_f_booking_date))
        val currencyCode = f.at(119, 122).trim()
        val currency = if (currencyCode.isEmpty()) "CZK" else CURRENCIES[currencyCode.padStart(4, '0').drop(1)]
        // 1 debit (out), 2 credit (in), 4 reversal of a debit (money back), 5 reversal of a credit (money out again).
        val out = code == "1" || code == "5"
        return Item(
            date = bookingDate ?: valueDate ?: header.date,
            isBooked = bookingDate != null,
            valueDate = valueDate,
            amount = if (out) amount.negate() else amount,
            currency = currency ?: f.fail(AppTexts.string(R.string.import_gpc_f_currency), currencyCode),
            counterpartyAccount = accountOf(counter, constant.substring(2, 6)),
            name = f.text(98, 117),
            document = document,
            reversal = code == "4" || code == "5",
            symbols = listOfNotNull(
                symbol("VS", variable),
                symbol("KS", constant.substring(6)),
                symbol("SS", specific),
            ),
        )
    }

    /** Old balance + items = new balance (catches a misread sign or column); without reversals the turnovers too. */
    private fun checkSums(header: Header) {
        val sum = header.items.sumOf { it.amount }
        if (!(header.oldBalance + sum).sameAs(header.newBalance)) {
            throw StatementException.atLine(
                header.line,
                AppTexts.string(
                    R.string.import_gpc_balance,
                    header.number,
                    header.oldBalance.fixed(),
                    sum.fixed(),
                    header.newBalance.fixed(),
                ),
            )
        }
        // How banks count reversals in the turnovers is not known.
        if (header.items.any { it.reversal }) return
        val debits = header.items.filter { it.amount.signum() < 0 }.sumOf { it.amount.abs() }
        val credits = header.items.filter { it.amount.signum() > 0 }.sumOf { it.amount }
        if (!debits.sameAs(header.debitTurnover) || !credits.sameAs(header.creditTurnover)) {
            throw StatementException.atLine(
                header.line,
                AppTexts.string(
                    R.string.import_gpc_turnover,
                    header.number,
                    debits.fixed(),
                    header.debitTurnover.fixed(),
                    credits.fixed(),
                    header.creditTurnover.fixed(),
                ),
            )
        }
    }

    private fun firstWord(text: String) = fold(text).split(BLANKS).first()

    private fun rowOf(item: Item, index: Int, externalId: String?): StatementRow {
        val type = item.paymentType
        // ČSOB fills the name with the cut payment type when it has no counterparty.
        val name = item.name?.takeUnless { type != null && fold(type).startsWith(fold(it)) }
        val message = item.messages.takeIf { it.isNotEmpty() }?.joinToString(" ")
        val reversal = if (item.reversal) AppTexts.string(R.string.import_gpc_reversal) else null
        val operation = type ?: item.operationShort ?: reversal
        val card = CsobCardMessage.payment(message, item.currency)
        val description = card?.merchant ?: name ?: message ?: operation ?: item.name
            ?: CsvStatements.defaultDescription()
        // "ODCHOZÍ IP" next to "Odchozí úhrada okamžitá" says nothing new.
        val short = item.operationShort?.takeIf { type == null || firstWord(it) != firstWord(type) }
        return StatementRow(
            index = index,
            date = item.date,
            valueDate = card?.valueDate ?: item.valueDate ?: item.date,
            amount = item.amount,
            currency = item.currency,
            counterpartyAccount = item.counterpartyAccount,
            counterpartyName = name,
            description = description,
            operation = operation,
            externalId = externalId,
            foreignAmount = card?.foreignAmount,
            foreignCurrency = card?.foreignCurrency,
            notes = noteOf(listOf(reversal, type, short) + item.symbols + message.takeIf { it != description }),
        )
    }
}
