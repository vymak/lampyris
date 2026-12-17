package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.MailPayment
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.statements.AccountNumbers
import cz.vymak.lampyris.statements.BLANKS
import cz.vymak.lampyris.statements.CardStamp
import cz.vymak.lampyris.statements.ParsedStatement
import cz.vymak.lampyris.statements.StatementException
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.StatementRow
import cz.vymak.lampyris.statements.dateOrNull
import cz.vymak.lampyris.statements.orNullIfBlank
import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Card payments from the text of bank e-mails. These are authorisations: they have no bank id, and the booked amount
 * may differ (foreign currency, tips, deposits). The authorisation time in the notes tells equal payments apart.
 */

/** Stored in the notes and descriptions, the same in every language and in the web app. */
private const val CARD_PAYMENT = "Platba kartou"

/** The visible text of an e-mail on one line. */
internal object MailText {

    /*
     * The HTML is stripped in single passes with indexOf. As regular expressions ("<!--.*?-->", "<[^>]*>") the same
     * steps searched for the end again from every "<" of a text that has none, and a crafted e-mail of 1 MB kept the
     * sync busy for minutes. An opening without its end is left as it is, as before.
     */

    /** Elements whose content is not text of the message. */
    private val HIDDEN_OPEN = Regex("<(style|script|head|title)\\b", RegexOption.IGNORE_CASE)
    private val HIDDEN_CLOSE = listOf("style", "script", "head", "title").associateWith { Regex("</$it\\s*>", RegexOption.IGNORE_CASE) }

    /** Inline tags may sit inside a word or a number; every other tag separates. */
    private val INLINE_START = Regex("</?(?:b|strong|i|em|u|span|font|a)\\b", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")
    private val ACCENTED = Regex("^([a-zA-Z])(acute|caron|uml)$")
    private val INVISIBLE = Regex("[\u200b\u200c\u200d\ufeff\u00ad]")
    private val NAMED = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "ndash" to "–",
        "mdash" to "—", "uring" to "ů", "Uring" to "Ů",
    )
    private val ACCENTS = mapOf("acute" to "\u0301", "caron" to "\u030c", "uml" to "\u0308")

    private fun decode(name: String): String? {
        if (name[0] == '#') {
            val hex = name[1] == 'x' || name[1] == 'X'
            val code = if (hex) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            return code?.takeIf { it > 0 && Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
        }
        (NAMED[name] ?: NAMED[name.lowercase(Locale.ROOT)])?.let { return it }
        return ACCENTED.find(name)?.destructured?.let { (letter, accent) -> letter + ACCENTS[accent] }
    }

    private fun withoutComments(text: String): String {
        val out = StringBuilder(text.length)
        var from = 0
        while (true) {
            val start = text.indexOf("<!--", from)
            val end = if (start < 0) -1 else text.indexOf("-->", start + 4)
            if (end < 0) break
            out.append(text, from, start).append(' ')
            from = end + 3
        }
        return out.append(text, from, text.length).toString()
    }

    private fun withoutHidden(text: String): String {
        val out = StringBuilder(text.length)
        val unclosed = HashSet<String>()
        var from = 0
        var open = HIDDEN_OPEN.find(text)
        while (open != null) {
            val name = open.groupValues[1].lowercase(Locale.ROOT)
            val close = if (name in unclosed) null else HIDDEN_CLOSE.getValue(name).find(text, open.range.last + 1)
            if (close == null) {
                // No end behind this one, so none behind the later ones either: not searched for again.
                unclosed += name
                open = open.next()
                continue
            }
            out.append(text, from, open.range.first).append(' ')
            from = close.range.last + 1
            open = HIDDEN_OPEN.find(text, from)
        }
        return out.append(text, from, text.length).toString()
    }

    /** Every tag, or with [inlineOnly] the inline ones, from "<" to the next ">", replaced by [by]. */
    private fun withoutTags(text: String, inlineOnly: Boolean, by: String): String {
        val out = StringBuilder(text.length)
        var from = 0
        var lt = text.indexOf('<')
        while (lt >= 0) {
            if (inlineOnly && INLINE_START.matchAt(text, lt) == null) {
                lt = text.indexOf('<', lt + 1)
                continue
            }
            val gt = text.indexOf('>', lt + 1)
            if (gt < 0) break
            out.append(text, from, lt).append(by)
            from = gt + 1
            lt = text.indexOf('<', from)
        }
        return out.append(text, from, text.length).toString()
    }

    fun of(body: MailBody): String {
        var text = body.text
        if (body.html) {
            text = withoutTags(withoutTags(withoutHidden(withoutComments(text)), inlineOnly = true, by = ""), inlineOnly = false, by = " ")
            text = ENTITY.replace(text) { decode(it.groupValues[1]) ?: it.value }
        }
        return Normalizer.normalize(text, Normalizer.Form.NFC).replace(INVISIBLE, "").replace(BLANKS, " ").trim()
    }
}

/**
 * ČSOB e-mails "Moje info - Platba kartou" (no AI: they have a fixed form). One e-mail may carry several payments,
 * each as "dne 15.12.2026 17:02:05 byla autorizována transakce platební kartou." followed by labelled values. The
 * labels are looked up in the plain text, so the layout does not matter. Anything unexpected stops the reading.
 */
internal object CsobCardMail {

    private val START =
        Regex("\\bdne (\\d{1,2})\\. ?(\\d{1,2})\\. ?(\\d{4}) (\\d{1,2}):(\\d{2}):(\\d{2}) ", RegexOption.IGNORE_CASE)
    private const val AUTHORISED = "byla autorizována transakce platební kartou"
    private const val AMOUNT = "Částka transakce"
    private const val BLOCKED = "Částka blokace"
    private const val PLACE = "Místo"
    private const val CARD = "Číslo karty"
    private const val ACCOUNT = "Účet ke kartě"
    private val LABELS = listOf(AMOUNT, BLOCKED, PLACE, CARD, ACCOUNT, "Zbývající částka")

    /** Where the last value ends. */
    private val FOOTERS = listOf("V internetovém bankovnictví", "V případě dotazů")
    private val MONEY = Regex("^(\\d{1,3}(?:[ .]\\d{3})+|\\d+)(?:,(\\d{1,2}))? ([A-Z]{3})$")
    private val ACCOUNT_NUMBER = Regex("^[\\d-]+/\\d{4}")
    private val CARD_NUMBER = Regex("^\\*?\\d{4}$")

    /** The values of a payment by label: each runs to the next label. */
    private fun fields(block: String): Map<String, String> {
        val marks = (LABELS + FOOTERS).mapNotNull { label -> block.indexOf(label).takeIf { it >= 0 }?.let { it to label } }
            .sortedBy { it.first }
        return marks.mapIndexed { i, (at, label) ->
            val end = marks.getOrNull(i + 1)?.first ?: block.length
            label to block.substring(minOf(at + label.length, end), end).trim().removePrefix(":").trim()
        }.toMap()
    }

    /** "1 294,00 CZK"; null when it is anything else (a sign included: these are payments). */
    private fun money(raw: String?): Pair<BigDecimal, String>? {
        val (whole, cents, currency) = MONEY.find(raw.orEmpty())?.destructured ?: return null
        val digits = whole.filter { it.isDigit() }
        val amount = BigDecimal(if (cents.isEmpty()) digits else "$digits.$cents")
        return if (amount.signum() > 0) amount to currency else null
    }

    private fun refuse(id: Int, number: Int): Nothing =
        throw StatementException(StatementException.Code.MALFORMED, AppTexts.string(id, number))

    /**
     * The card payments of an e-mail as statements, one per account; empty when the e-mail has none. Throws
     * [StatementException] when it has some but one of them cannot be read.
     */
    fun parse(body: MailBody): List<ParsedStatement> {
        val text = MailText.of(body)
        val starts = START.findAll(text).toList()
        if (starts.isEmpty()) {
            // The labels without the known sentence: the bank changed the e-mail.
            if (AMOUNT in text) refuse(R.string.imap_card_error_kind, 1)
            return emptyList()
        }
        val rows = starts.mapIndexed { i, start ->
            val number = i + 1
            val block = text.substring(start.range.last + 1, starts.getOrNull(i + 1)?.range?.first ?: text.length)
            if (!block.startsWith(AUTHORISED, ignoreCase = true)) refuse(R.string.imap_card_error_kind, number)
            val (day, month, year, hour, minute, second) = start.destructured
            val date = dateOrNull(year, month, day) ?: refuse(R.string.imap_card_error_value, number)
            val fields = fields(block)
            val paid = money(fields[AMOUNT]) ?: refuse(R.string.imap_card_error_value, number)
            val blocked = if (BLOCKED in fields) {
                money(fields[BLOCKED]) ?: refuse(R.string.imap_card_error_value, number)
            } else {
                paid
            }
            val stamp = "${day.padStart(2, '0')}.${month.padStart(2, '0')}.$year ${hour.padStart(2, '0')}:$minute:$second"
            val card = fields[CARD]?.takeIf { CARD_NUMBER.matches(it) }?.let { " $it" }.orEmpty()
            val account = AccountNumbers.normalize(ACCOUNT_NUMBER.find(fields[ACCOUNT].orEmpty())?.value)
            account to cardRow(
                date = date,
                amount = blocked.first,
                currency = blocked.second,
                merchant = fields[PLACE].orNullIfBlank(),
                foreign = paid.takeIf { it.second != blocked.second },
                stamp = stamp,
                card = card,
            )
        }
        return rows.groupBy { (account, row) -> account to row.currency }.map { (key, group) ->
            cardStatement(StatementFormat.CSOB_CARD_MAIL, key.first, group.map { it.second })
        }
    }
}

/** Card payments the AI read from a bank's e-mail as statements for the import review. */
internal object AiCardMail {

    private val ACCOUNT = Regex(
        "(?<![\\d/-])(?:\\d{1,6}-\\d{2,10}|\\d{6,10})/\\d{4}(?![\\d/])|\\bCZ\\d{2}(?: ?\\d{4}){5}\\b",
    )
    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    /** An e-mail comes soon after the payment; a date further away is a misreading. */
    private const val MAX_AGE_DAYS = 31L

    /** The only account named in [text], or null. It is never sent to the AI, so it is looked up here. */
    fun accountIn(text: String): String? =
        ACCOUNT.findAll(text).map { AccountNumbers.normalize(it.value) }.toSet().singleOrNull()

    /** [sent]: when the e-mail was sent (local time), for payments without their own date or time. */
    fun statements(payments: List<MailPayment>, text: String, sent: LocalDateTime): List<ParsedStatement> {
        val mailDate = sent.toLocalDate()
        val plausible = mailDate.minusDays(MAX_AGE_DAYS)..mailDate.plusDays(1)
        val rows = payments.map { payment ->
            val date = payment.date?.takeIf { it in plausible } ?: mailDate
            val inAccount = payment.accountAmount
            cardRow(
                date = date,
                amount = inAccount ?: payment.amount,
                currency = payment.accountCurrency ?: payment.currency,
                merchant = payment.merchant,
                foreign = if (inAccount != null) payment.amount to payment.currency else null,
                stamp = "${DATE.format(date)} ${TIME.format(payment.time ?: sent.toLocalTime())}",
            )
        }
        val account = accountIn(text)
        return rows.groupBy { it.currency }.values.map { cardStatement(StatementFormat.AI_CARD_MAIL, account, it) }
    }
}

private fun cardRow(
    date: LocalDate,
    amount: BigDecimal,
    currency: String,
    merchant: String?,
    foreign: Pair<BigDecimal, String>?,
    stamp: String,
    card: String = "",
) = StatementRow(
    index = 0,
    date = date,
    valueDate = null,
    amount = amount.negate(),
    currency = currency,
    counterpartyName = merchant,
    description = merchant ?: CARD_PAYMENT,
    operation = CARD_PAYMENT,
    foreignAmount = foreign?.first,
    foreignCurrency = foreign?.second,
    notes = "$CARD_PAYMENT$card | ${CardStamp.note(stamp)}",
    cardStamp = stamp,
)

private fun cardStatement(format: StatementFormat, account: String?, rows: List<StatementRow>) = ParsedStatement(
    format = format,
    accountNumber = account,
    iban = null,
    currency = rows.first().currency,
    start = rows.minOf { it.date },
    end = rows.maxOf { it.date },
    closingBalance = null,
    rows = rows.mapIndexed { i, row -> row.copy(index = i) },
)
