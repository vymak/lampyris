package cz.vymak.lampyris.ui.reconcile

import android.content.Context
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.pdf.PdfAlign
import cz.vymak.lampyris.pdf.PdfCell
import cz.vymak.lampyris.pdf.PdfColors
import cz.vymak.lampyris.pdf.PdfColumn
import cz.vymak.lampyris.pdf.PdfFigure
import cz.vymak.lampyris.pdf.PdfPages
import cz.vymak.lampyris.pdf.PdfWeight
import cz.vymak.lampyris.ui.components.transactionTypeLabelRes
import cz.vymak.lampyris.ui.format.formatDate
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatPeriod
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** `lampyris-odsouhlaseni-2026-12-01-2026-12-31.pdf`, ASCII only. */
internal fun reconcileFileName(report: ReconcileReport): String =
    "lampyris-${AppTexts.pick("odsouhlaseni", "reconciliation")}-${report.period.start}-${report.period.end}.pdf"

/** The protocol of a reconciliation: the balances, the transactions on the statement and what stayed open. */
internal fun writeReconcilePdf(context: Context, report: ReconcileReport, target: File, today: LocalDate = LocalDate.now()) {
    val account = report.account
    val period = report.period
    val sums = report.sums
    fun money(amount: BigDecimal, plus: Boolean = false) = formatMoney(amount, account.currency, plus)

    PdfPages.write(context, target, AppTexts.string(R.string.reconcile_pdf_title), "${account.name} · ${period.label}") {
        titleBand(
            listOfNotNull(
                (account.iban ?: account.accountNumber)?.takeIf { it.isNotBlank() },
                AppTexts.string(R.string.pdf_created, formatDate(today)),
            ),
        )

        val clean = sums.fits && !sums.hasGap
        val verdict = when {
            !sums.fits -> AppTexts.string(R.string.reconcile_pdf_differs, money(sums.difference, plus = true))
            clean -> AppTexts.string(R.string.reconcile_pdf_fits, formatDate(period.end))
            else -> AppTexts.string(R.string.reconcile_pdf_gap, money(sums.gap, plus = true))
        }
        val tone = if (clean) PdfColors.INCOME else PdfColors.EXPENSE
        box(left, y, inner, 30f, fill = if (clean) PdfColors.GOOD else PdfColors.BAD, radius = 8f)
        text(verdict, left + 12, y + 9, size = 10.5f, weight = PdfWeight.BOLD, color = tone, max = inner - 24)
        y += 42

        figures(
            listOf(
                PdfFigure(AppTexts.string(R.string.reconcile_opening), money(report.opening)),
                PdfFigure(
                    label = AppTexts.string(R.string.reconcile_pdf_moves),
                    value = money(sums.ticked, plus = true),
                    sub = AppTexts.string(R.string.reconcile_pdf_count, report.rows.size),
                ),
                PdfFigure(AppTexts.string(R.string.reconcile_closing), money(report.closing)),
                PdfFigure(
                    label = AppTexts.string(R.string.reconcile_difference),
                    value = money(sums.difference, plus = true),
                    color = if (sums.fits) PdfColors.INCOME else PdfColors.EXPENSE,
                ),
            ),
        )

        val columns = listOf(
            PdfColumn(AppTexts.string(R.string.common_date), 13f),
            PdfColumn(AppTexts.string(R.string.common_description), 52f),
            PdfColumn(AppTexts.string(R.string.pdf_col_type), 15f),
            PdfColumn(AppTexts.string(R.string.common_amount), 20f, PdfAlign.RIGHT),
        )
        fun cells(row: ReconcileRow) = listOf(
            PdfCell(formatDate(row.date)),
            PdfCell(row.description, sub = row.party?.takeIf { it != row.description }),
            PdfCell(AppTexts.string(transactionTypeLabelRes(row.type)), color = PdfColors.DIM),
            PdfCell(
                text = money(row.amount, plus = true),
                color = if (row.amount.signum() < 0) PdfColors.EXPENSE else PdfColors.INCOME,
                weight = PdfWeight.MEDIUM,
            ),
        )
        section(AppTexts.string(R.string.reconcile_pdf_reconciled), note = formatPeriod(period.start, period.end))
        val total = listOf(AppTexts.string(R.string.pdf_total), "", "", money(sums.ticked, plus = true))
        table(columns, report.rows.map(::cells), footer = total.map { PdfCell(it) })
        if (report.open.isNotEmpty()) {
            section(AppTexts.string(R.string.reconcile_pdf_open))
            table(columns, report.open.map(::cells))
        }
    }
}
