package cz.vymak.lampyris.ui.reconcile

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/*
 * Reconciliation of an account with a bank statement: the same sum as Firefly III's own page
 * (Json/ReconcileController): opening balance + ticked transactions = closing balance. Amounts are signed from the
 * account's view, in its currency. Ported from Lampyris web (screens/reconcile/reconcileLogic.ts).
 *
 * A tick says "this is on the statement" and nothing else, also for a transaction that is reconciled already: its mark
 * may come from the statement before, or from the other account of a transfer. Only ticked ones without the mark are
 * written. The list reaches a few days over the period, because a payment can be booked later than it was made; those
 * are never ticked on their own.
 */

/** Days before and after the period whose transactions are offered too. */
internal const val DAYS_BEFORE = 7L
internal const val DAYS_AFTER = 3L

enum class StatementPlace { BEFORE, IN, AFTER }

data class ReconcileRow(
    val groupId: String,
    val journalId: String,
    val date: LocalDate,
    val type: TransactionType,
    val description: String,
    /** The other account. */
    val party: String?,
    /** Signed, in the account's currency. */
    val amount: BigDecimal,
    val reconciled: Boolean,
    val place: StatementPlace,
)

internal fun listedRange(period: Period): Period =
    Period(period.start.minusDays(DAYS_BEFORE), period.end.plusDays(DAYS_AFTER))

/** The splits of [groups] on [account], newest first. */
internal fun reconcileRows(groups: List<TransactionGroup>, account: Account, period: Period): List<ReconcileRow> =
    groups.flatMap { group ->
        group.splits.mapNotNull { split ->
            val incoming = split.destinationId == account.id
            if (!incoming && split.sourceId != account.id) return@mapNotNull null
            val code = account.currency.code
            val foreign = split.foreignAmount
            val amount =
                if (split.currency.code != code && foreign != null && split.foreignCurrency?.code == code) foreign else split.amount
            val date = split.date.toLocalDate()
            ReconcileRow(
                groupId = group.id,
                journalId = split.journalId,
                date = date,
                type = split.type,
                description = split.description,
                party = if (incoming) split.sourceName else split.destinationName,
                amount = if (incoming) amount.abs() else amount.abs().negate(),
                reconciled = split.reconciled,
                place = when {
                    date < period.start -> StatementPlace.BEFORE
                    date > period.end -> StatementPlace.AFTER
                    else -> StatementPlace.IN
                },
            )
        }
    }.sortedByDescending { it.date }

/** What the user said per journal id; nothing said = every row of the period is on the statement. */
internal typealias Ticks = Map<String, Boolean>

internal fun ReconcileRow.isTicked(ticks: Ticks): Boolean = ticks[journalId] ?: (place == StatementPlace.IN)

data class ReconcileSums(
    val ticked: BigDecimal,
    /** Opening balance + [ticked]. */
    val computed: BigDecimal,
    /** What the statement has on top of [computed]; 0 = it fits. */
    val difference: BigDecimal,
    /**
     * What Firefly III's balance before the period has on top of the statement's opening balance, as far as the ticks
     * do not explain it. Not 0 = the account stays wrong by it whatever is ticked: the cause is older than this
     * statement.
     */
    val gap: BigDecimal,
) {
    val fits: Boolean get() = difference.signum() == 0
    val hasGap: Boolean get() = gap.signum() != 0
}

private fun List<ReconcileRow>.total(): BigDecimal = fold(BigDecimal.ZERO) { sum, row -> sum + row.amount }

internal fun tickedTotal(rows: List<ReconcileRow>, ticks: Ticks): BigDecimal = rows.filter { it.isTicked(ticks) }.total()

/** [storedBefore]: Firefly III's balance at the end of the day before the period. */
internal fun reconcileSums(
    rows: List<ReconcileRow>,
    ticks: Ticks,
    opening: BigDecimal,
    closing: BigDecimal,
    storedBefore: BigDecimal,
): ReconcileSums {
    val ticked = tickedTotal(rows, ticks)
    val computed = opening + ticked
    // Made before the period and booked in it: in Firefly III's balance, not in the statement's.
    val late = rows.filter { it.place == StatementPlace.BEFORE && it.isTicked(ticks) }.total()
    // Dated in the period but on the statement before: the other way round. So is the account's own opening balance: a
    // statement never lists it, its opening balance starts with it.
    val early = rows.filter {
        it.place == StatementPlace.IN && (it.reconciled || it.type == TransactionType.OPENING_BALANCE) && !it.isTicked(ticks)
    }.total()
    return ReconcileSums(ticked, computed, closing - computed, storedBefore - opening - late + early)
}

/**
 * Rows whose tick alone explains the difference: ticked ones to leave out, or others to add. One from before the
 * period only when Firefly III's balance then differs from the opening one by it; otherwise it is in the opening
 * balance already and ticking it would only hide the real cause.
 */
internal fun explainingRows(rows: List<ReconcileRow>, ticks: Ticks, sums: ReconcileSums): List<ReconcileRow> {
    if (sums.fits) return emptyList()
    return rows.filter { row ->
        val ticked = row.isTicked(ticks)
        val effect = if (ticked) row.amount.negate() else row.amount
        effect.compareTo(sums.difference) == 0 &&
            (row.place != StatementPlace.BEFORE || ticked || sums.gap.compareTo(row.amount) == 0)
    }
}

/** Ticked and not marked in Firefly III yet. */
internal fun unmarkedRows(rows: List<ReconcileRow>, ticks: Ticks): List<ReconcileRow> =
    rows.filter { !it.reconciled && it.isTicked(ticks) }

/**
 * The correction that books the difference, dated on the statement's last day and reconciled. With
 * [reconciliationAccountId] it is Firefly III's own reconciliation (no income or expense); without it only an ordinary
 * withdrawal or deposit with [party] can be created through the API. [offset]: the server's, so that its midnight is
 * still that day there.
 */
internal fun correctionDraft(
    account: Account,
    difference: BigDecimal,
    end: LocalDate,
    description: String,
    reconciliationAccountId: String?,
    party: String,
    offset: ZoneOffset,
): TransactionDraft {
    val up = difference.signum() > 0
    val partyName = party.takeIf { reconciliationAccountId == null }
    return TransactionDraft(
        type = when {
            reconciliationAccountId != null -> TransactionType.RECONCILIATION
            up -> TransactionType.DEPOSIT
            else -> TransactionType.WITHDRAWAL
        },
        applyRules = false,
        splits = listOf(
            SplitDraft(
                date = end.atStartOfDay().atOffset(offset),
                amount = difference.abs(),
                description = description,
                reconciled = true,
                sourceId = if (up) reconciliationAccountId else account.id,
                sourceName = if (up) partyName else null,
                destinationId = if (up) account.id else reconciliationAccountId,
                destinationName = if (up) null else partyName,
            ),
        ),
    )
}

/** Firefly III's balance of the account at the end of [date] (with its virtual balance), or null when it gives none. */
internal suspend fun FireflyRepository.balanceAt(accountId: String, date: LocalDate): BigDecimal? {
    val series = accountBalanceHistory(date, date, ChartPeriod.DAY, listOf(accountId))
    return (series.firstOrNull { it.id == accountId } ?: series.firstOrNull())?.points?.lastOrNull()?.value
}

/** The server's offset on [date], as its closest transaction has it; without any, the phone's. */
internal fun serverOffset(groups: List<TransactionGroup>, date: LocalDate): ZoneOffset =
    groups.flatMap { it.splits }.minByOrNull { abs(ChronoUnit.DAYS.between(it.date.toLocalDate(), date)) }?.date?.offset
        ?: date.atStartOfDay(ZoneId.systemDefault()).offset

/** What the protocol (PDF) of a finished reconciliation says. */
data class ReconcileReport(
    val account: Account,
    val period: Period,
    val opening: BigDecimal,
    val closing: BigDecimal,
    /** Everything on the statement, the correction included; oldest first. */
    val rows: List<ReconcileRow>,
    /** Rows of the period that are not on it. */
    val open: List<ReconcileRow>,
    val sums: ReconcileSums,
)

internal fun reconcileReport(
    account: Account,
    period: Period,
    opening: BigDecimal,
    closing: BigDecimal,
    rows: List<ReconcileRow>,
    ticks: Ticks,
    sums: ReconcileSums,
): ReconcileReport {
    val oldestFirst = rows.asReversed()
    return ReconcileReport(
        account = account,
        period = period,
        opening = opening,
        closing = closing,
        rows = oldestFirst.filter { it.isTicked(ticks) },
        open = oldestFirst.filter { it.place == StatementPlace.IN && !it.isTicked(ticks) },
        sums = sums,
    )
}
