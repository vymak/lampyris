package cz.vymak.lampyris.statements

import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/*
 * A bank statement read from a file or an e-mail: the account it belongs to and its rows, independent of the format.
 * Amounts are signed from the statement account's view (money out negative). The whole package is pure Kotlin apart
 * from the texts (AppTexts); it mirrors src/screens/import of the Lampyris web app, so both find each other's imports.
 */

enum class StatementFormat { KB_CSV, CSOB_CSV, CAMT053, GPC, CSOB_CARD_MAIL, AI_CARD_MAIL }

data class StatementRow(
    /** 0-based position in the file. */
    val index: Int,
    /** Booking date. */
    val date: LocalDate,
    /** Value date (card payments: the day of the purchase); null when the file has none. */
    val valueDate: LocalDate?,
    /** Signed: negative = money left the account. */
    val amount: BigDecimal,
    val currency: String,
    /** Normalised account of the other party (see [AccountNumbers]), e.g. "19-2000145399/0800" or an IBAN. */
    val counterpartyAccount: String? = null,
    val counterpartyName: String? = null,
    /** The best short text for the transaction (merchant, payee, message). */
    val description: String,
    /** The bank's kind of operation ("Platba kartou", "Příchozí úhrada"). */
    val operation: String? = null,
    /** The bank's id of the payment: stored as external_id, so a re-import finds it. */
    val externalId: String? = null,
    /** [externalId] is only a number that starts again in the next statement: the day has to agree as well. */
    val isWeakId: Boolean = false,
    /** Amount in the original currency (positive) when it differs from the account currency. */
    val foreignAmount: BigDecimal? = null,
    val foreignCurrency: String? = null,
    /** Symbols and messages for the notes ("Platba kartou | VS:123 | zpráva"). */
    val notes: String? = null,
    /** A card payment read from an e-mail: when it was authorised ("15.12.2026 17:02:05"); it has no bank id. */
    val cardStamp: String? = null,
)

data class ParsedStatement(
    val format: StatementFormat,
    /** Normalised account number of the statement ("123456789/0100"), when the file has one. */
    val accountNumber: String?,
    val iban: String?,
    val currency: String?,
    val start: LocalDate,
    val end: LocalDate,
    /** Closing booked balance when the file states it. */
    val closingBalance: BigDecimal?,
    /** Never empty. */
    val rows: List<StatementRow>,
    /** Statements of other accounts in the same file that were left out (camt.053 with several accounts). */
    val skippedStatements: Int = 0,
    /** Entries left out because they are not booked yet (camt.053). */
    val skippedPending: Int = 0,
    /**
     * The days the statement is for, when it says so and they may be other than [start] to [end]: rows with only a value
     * date can be dated before them.
     */
    val covers: ClosedRange<LocalDate>? = null,
)

/** Authorisation times in the notes, which tell equal card payments apart. The text is stored, so it never changes. */
internal object CardStamp {
    private val NOTE = Regex("(?:Autorizace|Authorization) (\\d{2}\\.\\d{2}\\.\\d{4} \\d{2}:\\d{2}:\\d{2})")

    fun note(stamp: String): String = "Autorizace $stamp"

    /**
     * The authorisation time in the notes of a transaction imported from a card payment e-mail, or null. The web app
     * writes the note in its own language.
     */
    fun of(notes: String?): String? = NOTE.find(notes.orEmpty())?.groupValues?.get(1)
}

/**
 * Why a file could not be read. [detail] is a text in the UI language that says where and what differs: the import
 * stops instead of guessing.
 */
class StatementException(val code: Code, val detail: String? = null) : Exception(detail ?: code.name) {

    enum class Code { UNKNOWN_FORMAT, NO_ROWS, MALFORMED }

    companion object {
        fun atLine(line: Int, reason: String) =
            StatementException(Code.MALFORMED, AppTexts.string(R.string.import_error_line, line, reason))

        fun atEntry(entry: Int, reason: String) =
            StatementException(Code.MALFORMED, AppTexts.string(R.string.import_error_entry, entry, reason))
    }
}

private val DIACRITICS = Regex("\\p{Mn}+")
private val CZECH_DATE = Regex("^(\\d{1,2})\\.[\\s\u00a0]?(\\d{1,2})\\.[\\s\u00a0]?(\\d{4})")
private val ISO_DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})")

/** White space including the non-breaking ones, which \s leaves out on the JVM. */
internal val BLANKS = Regex("[\\s\u00a0\u202f]+")

/** Lowercase, no diacritics, trimmed: for comparing headers and names. */
internal fun fold(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(DIACRITICS, "").lowercase(Locale.ROOT).trim()

/** "10.12.2026" or "2026-12-10" (or a timestamp starting with it); null otherwise, also for an impossible date. */
internal fun statementDate(raw: String?): LocalDate? {
    val text = raw.orEmpty().trim()
    CZECH_DATE.find(text)?.destructured?.let { (d, m, y) -> return dateOrNull(y, m, d) }
    return ISO_DATE.find(text)?.destructured?.let { (y, m, d) -> dateOrNull(y, m, d) }
}

internal fun dateOrNull(year: String, month: String, day: String): LocalDate? =
    runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()

internal fun String?.orNullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** The non-blank [parts] without repeats, as "a | b"; null when there is none. */
internal fun noteOf(parts: List<String?>): String? =
    parts.mapNotNull { it.orNullIfBlank() }.distinct().takeIf { it.isNotEmpty() }?.joinToString(" | ")

internal fun BigDecimal.sameAs(other: BigDecimal): Boolean = compareTo(other) == 0

internal fun BigDecimal.fixed(): String = setScale(2, RoundingMode.HALF_UP).toPlainString()
