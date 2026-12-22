package cz.vymak.lampyris.statements

import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/**
 * ISO 20022 camt.053 (BankToCustomerStatement) XML, e.g. the "SEPA XML" statements of ČSOB internet banking. Every
 * booked Ntry gives a row; a batch entry gives one row per TxDtls. Several Stmt elements of the same account are
 * merged, statements of other accounts are left out (and counted). Versions 001.02 to .13 differ only in where the
 * party name and the status sit; both places are read.
 *
 * Nothing is guessed: an entry without a readable amount, sign or date, a batch that does not add up, or entries that
 * do not lead from the opening to the closing balance stop the import with the entry number and the reason.
 */
internal object Camt053 {

    private val NAMESPACE = Regex("urn:iso:std:iso:20022:tech:xsd:camt\\.053\\.")
    private val ROOT = Regex("<(\\w+:)?BkToCstmrStmt[\\s>]")
    private val AMOUNT = Regex("^-?\\d+(\\.\\d+)?$")
    private val BANK_CODE = Regex("^\\d{4}$")

    fun matches(text: String): Boolean = NAMESPACE.containsMatchIn(text) || ROOT.containsMatchIn(text)

    private class Amount(val value: BigDecimal, val currency: String?)

    private class Balance(val amount: BigDecimal, val date: LocalDate?)

    private class StatementAccount(val key: String?, val iban: String?, val currency: String?) {
        val identity: String? get() = key ?: iban
    }

    /** Null for blank and "NOTPROVIDED". */
    private fun String?.provided(): String? =
        orNullIfBlank()?.takeUnless { it.equals("NOTPROVIDED", ignoreCase = true) }

    private fun amountOf(element: XmlElement?): Amount? {
        val raw = element?.text?.trim()?.takeIf { AMOUNT.matches(it) } ?: return null
        return Amount(BigDecimal(raw), element.attributes["Ccy"]?.uppercase(Locale.ROOT))
    }

    private fun dateOf(element: XmlElement?): LocalDate? =
        statementDate(element?.textAt("Dt") ?: element?.textAt("DtTm"))

    /** IBAN or other id of an account, normalised; a domestic number without a bank code gets [bankCode]. */
    private fun accountOf(account: XmlElement?, bankCode: String?): String? =
        account?.textAt("Id/IBAN")?.let { AccountNumbers.normalize(it) }
            ?: account?.textAt("Id/Othr/Id")?.let { AccountNumbers.normalize(it, bankCode) }

    private fun partyName(party: XmlElement?): String? = (party?.textAt("Nm") ?: party?.textAt("Pty/Nm")).provided()

    /** Czech bank code of an agent. */
    private fun bankCode(agent: XmlElement?): String? =
        listOf("FinInstnId/ClrSysMmbId/MmbId", "FinInstnId/Othr/Id")
            .firstNotNullOfOrNull { path -> agent?.textAt(path)?.takeIf { BANK_CODE.matches(it) } }

    /** Null when the file has no status (older versions: always booked). */
    private fun statusOf(entry: XmlElement): String? {
        val status = entry.child("Sts") ?: return null
        return (status.textAt("Cd") ?: status.textAt("Prtry") ?: status.text.orNullIfBlank())?.uppercase(Locale.ROOT)
    }

    private fun statementAccount(statement: XmlElement): StatementAccount {
        val account = statement.child("Acct")
        return StatementAccount(
            key = accountOf(account, bankCode(account?.child("Svcr"))),
            iban = account?.textAt("Id/IBAN").provided()?.replace(BLANKS, "")?.uppercase(Locale.ROOT),
            currency = account?.textAt("Ccy").provided()?.uppercase(Locale.ROOT),
        )
    }

    /** The booked balance of one of [codes], signed by its CdtDbtInd. */
    private fun balanceOf(statement: XmlElement, vararg codes: String): Balance? =
        statement.childrenNamed("Bal").filter { it.textAt("Tp/CdOrPrtry/Cd") in codes }.firstNotNullOfOrNull { bal ->
            amountOf(bal.child("Amt"))?.let {
                val amount = if (bal.textAt("CdtDbtInd") == "DBIT") it.value.negate() else it.value
                Balance(amount, dateOf(bal.child("Dt")))
            }
        }

    private fun badField(entry: Int, name: String, value: String?) =
        StatementException.atEntry(entry, AppTexts.string(R.string.import_camt_field, name, value.orEmpty()))

    fun parse(text: String): ParsedStatement {
        val root = try {
            Xml.parse(text)
        } catch (e: XmlException) {
            throw StatementException(StatementException.Code.MALFORMED, e.message)
        }
        val body = if (root.name == "BkToCstmrStmt") root else root.child("BkToCstmrStmt")
        val statements = body?.childrenNamed("Stmt").orEmpty()
        if (statements.isEmpty()) throw StatementException(StatementException.Code.UNKNOWN_FORMAT)

        val account = statementAccount(statements.first())
        val rows = mutableListOf<StatementRow>()
        var skippedStatements = 0
        var skippedPending = 0
        var entryNumber = 0
        var closing: Balance? = null
        val starts = mutableListOf<LocalDate>()
        val ends = mutableListOf<LocalDate>()
        for (statement in statements) {
            if (statementAccount(statement).identity != account.identity) {
                skippedStatements++
                continue
            }
            statementDate(statement.textAt("FrToDt/FrDtTm"))?.let(starts::add)
            statementDate(statement.textAt("FrToDt/ToDtTm"))?.let(ends::add)
            val balance = balanceOf(statement, "CLBD")
            if (balance != null && (balance.date ?: LocalDate.MIN) >= (closing?.date ?: LocalDate.MIN)) closing = balance
            val opening = balanceOf(statement, "OPBD", "PRCD")
            var booked = BigDecimal.ZERO
            for (entry in statement.childrenNamed("Ntry")) {
                entryNumber++
                if ((statusOf(entry) ?: "BOOK") != "BOOK") {
                    skippedPending++
                    continue
                }
                val added = rowsOf(entry, account.currency, rows.size, entryNumber)
                booked += added.sumOf { it.amount }
                rows += added
            }
            if (opening != null && balance != null && !(opening.amount + booked).sameAs(balance.amount)) {
                throw StatementException.atEntry(
                    entryNumber,
                    AppTexts.string(
                        R.string.import_camt_balance,
                        opening.amount.fixed(),
                        booked.fixed(),
                        balance.amount.fixed(),
                    ),
                )
            }
        }
        if (rows.isEmpty()) throw StatementException(StatementException.Code.NO_ROWS)
        return ParsedStatement(
            format = StatementFormat.CAMT053,
            accountNumber = account.key,
            iban = account.iban,
            currency = account.currency ?: rows.first().currency,
            start = starts.minOrNull() ?: rows.minOf { it.date },
            end = ends.maxOrNull() ?: rows.maxOf { it.date },
            closingBalance = closing?.amount,
            rows = rows,
            skippedStatements = skippedStatements,
            skippedPending = skippedPending,
        )
    }

    private fun rowsOf(entry: XmlElement, accountCurrency: String?, firstIndex: Int, number: Int): List<StatementRow> {
        val total = amountOf(entry.child("Amt")) ?: throw badField(number, "Amt", entry.textAt("Amt"))
        val valueDate = dateOf(entry.child("ValDt"))
        val bookingDate = dateOf(entry.child("BookgDt")) ?: valueDate ?: throw badField(number, "BookgDt", null)
        val indicator = entry.textAt("CdtDbtInd")
        if (indicator != "DBIT" && indicator != "CRDT") throw badField(number, "CdtDbtInd", indicator)
        val entryDebit = indicator == "DBIT"
        val servicerRef = entry.textAt("AcctSvcrRef").provided()
        val entryRef = servicerRef ?: entry.textAt("NtryRef").provided()
        val entryInfo = entry.textAt("AddtlNtryInf").provided()
        val operation = entryInfo ?: entry.textAt("BkTxCd/Prtry/Cd").provided()
        val details = entry.childrenNamed("NtryDtls").flatMap { it.childrenNamed("TxDtls") }
        val batch = details.size > 1

        val rows = details.ifEmpty { listOf(null) }.mapIndexed { i, tx ->
            // A batch splits the entry amount; each part carries its own.
            val own = if (batch) amountOf(tx?.child("Amt")) ?: amountOf(tx?.at("AmtDtls/TxAmt/Amt")) else null
            if (batch && own == null) {
                throw StatementException.atEntry(number, AppTexts.string(R.string.import_camt_batch_amount, i + 1))
            }
            val value = own ?: total
            val debit = tx?.child("CdtDbtInd")?.let { it.text.trim() == "DBIT" } ?: entryDebit
            val currency = value.currency ?: accountCurrency ?: "CZK"
            val parties = tx?.child("RltdPties")
            // The counterparty is the creditor of money going out and the debtor of money coming in.
            val side = if (debit) "Cdtr" else "Dbtr"
            val name = partyName(parties?.child(side)) ?: partyName(parties?.child("Ultmt$side"))
            val message = tx?.child("RmtInf")?.childrenNamed("Ustrd")?.mapNotNull { it.text.orNullIfBlank() }
                ?.takeIf { it.isNotEmpty() }?.joinToString(" ")
            val additional = tx?.textAt("AddtlTxInf").provided()
            val refs = tx?.child("Refs")
            val endToEnd = refs?.textAt("EndToEndId").provided()
            val bankRef = refs?.textAt("AcctSvcrRef").provided() ?: refs?.textAt("TxId").provided()
            val txRef = bankRef ?: endToEnd
            val externalId = if (batch) txRef ?: entryRef?.let { "$it-${i + 1}" } else entryRef ?: txRef
            // The bank's own reference is unique; the entry's number in the statement and the payer's reference are not.
            val unique = if (batch) bankRef ?: servicerRef.takeIf { endToEnd == null } else servicerRef ?: bankRef.takeIf { entryRef == null }
            // ČSOB writes the place and the day of a card payment only into a text.
            val card = CsobCardMessage.payment(message, currency) ?: CsobCardMessage.payment(additional, currency)
            val instructed = amountOf(tx?.at("AmtDtls/InstdAmt/Amt"))
                ?.takeIf { it.currency != null && it.currency != currency }
            val description = card?.merchant ?: name ?: message ?: additional ?: entryInfo
                ?: CsvStatements.defaultDescription()
            StatementRow(
                index = firstIndex + i,
                date = bookingDate,
                valueDate = card?.valueDate ?: valueDate ?: bookingDate,
                amount = signed(value.value, debit),
                currency = currency,
                counterpartyAccount = accountOf(parties?.child("${side}Acct"), bankCode(tx?.at("RltdAgts/${side}Agt"))),
                counterpartyName = name,
                description = description,
                operation = operation,
                externalId = externalId,
                isWeakId = externalId != null && unique == null,
                foreignAmount = if (instructed != null) instructed.value.abs() else card?.foreignAmount,
                foreignCurrency = if (instructed != null) instructed.currency else card?.foreignCurrency,
                notes = noteOf(
                    listOf(
                        operation,
                        tx?.textAt("RmtInf/Strd/CdtrRefInf/Ref").provided(),
                        message.takeIf { it != description },
                        additional.takeIf { it != description },
                        endToEnd?.takeIf { it != externalId }?.let { "E2E:$it" },
                    ),
                ),
            )
        }
        if (batch) {
            val expected = signed(total.value, entryDebit)
            val sum = rows.sumOf { it.amount }
            if (!sum.sameAs(expected)) {
                throw StatementException.atEntry(
                    number,
                    AppTexts.string(R.string.import_camt_batch_total, sum.fixed(), expected.fixed()),
                )
            }
        }
        return rows
    }

    private fun signed(amount: BigDecimal, debit: Boolean) = amount.abs().let { if (debit) it.negate() else it }
}
