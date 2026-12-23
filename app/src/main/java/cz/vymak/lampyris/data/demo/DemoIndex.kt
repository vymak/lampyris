package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** One split with its group and its day (epoch day in the transaction's own offset, like `date.toLocalDate()`). */
internal class DemoSplitRef(val group: TransactionGroup, val split: TransactionSplit, val day: Long) {
    /** Sort keys, computed once (the comparators run many times). */
    internal val second: Long = split.date.toEpochSecond()
    internal val groupNumber: Long = group.id.toLongOrNull() ?: 0L
}

/** A group with its precomputed list order keys. */
private class GroupKey(val group: TransactionGroup) {
    val second: Long = group.date.toEpochSecond()
    val nano: Int = group.date.nano
    val number: Long = group.id.toLongOrNull() ?: 0L
}

/** [groups] in the order of every transaction list, like [DemoIndex.newestFirst]. */
internal fun sortedNewestFirst(groups: List<TransactionGroup>): List<TransactionGroup> =
    groups.map(::GroupKey).sortedWith(NEWEST_FIRST_KEYS).map { it.group }

private val NEWEST_FIRST_KEYS = Comparator<GroupKey> { a, b ->
    when {
        a.second != b.second -> b.second.compareTo(a.second)
        a.nano != b.nano -> b.nano.compareTo(a.nano)
        else -> b.number.compareTo(a.number)
    }
}

/**
 * Running totals of dated amounts: the sum of everything up to a day, or between two days, in O(log n).
 */
internal class DemoPrefixSums private constructor(private val days: LongArray, private val sums: Array<BigDecimal>) {

    /** Sum of all amounts dated on or before [day] (an epoch day). */
    fun upTo(day: Long): BigDecimal {
        val count = upperBound(days, day)
        return if (count == 0) BigDecimal.ZERO else sums[count - 1]
    }

    /** Sum of all amounts dated in [startDay]..[endDay] (inclusive epoch days). */
    fun between(startDay: Long, endDay: Long): BigDecimal =
        if (endDay < startDay) BigDecimal.ZERO else upTo(endDay) - upTo(startDay - 1)

    /** Collects amounts in ascending day order (the order of [DemoIndex.splits]). */
    class Builder {
        private val days = ArrayList<Long>()
        private val sums = ArrayList<BigDecimal>()

        fun add(day: Long, amount: BigDecimal) {
            check(days.isEmpty() || days.last() <= day) { "amounts must be added in day order" }
            days += day
            sums += if (sums.isEmpty()) amount else sums.last() + amount
        }

        fun build(): DemoPrefixSums = DemoPrefixSums(days.toLongArray(), sums.toTypedArray())
    }
}

/** Number of elements of the sorted [values] that are <= [key]. */
internal fun upperBound(values: LongArray, key: Long): Int {
    var low = 0
    var high = values.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (values[mid] <= key) low = mid + 1 else high = mid
    }
    return low
}

/** Number of elements of the sorted [values] that are < [key]. */
internal fun lowerBound(values: LongArray, key: Long): Int {
    var low = 0
    var high = values.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (values[mid] < key) low = mid + 1 else high = mid
    }
    return low
}

/**
 * Derived data of a [DemoLedger], computed once and reused by every read until the next write (the ledger drops it
 * with [DemoLedger.invalidate]). Building it is O(n log n) in the number of splits; afterwards balances at any day,
 * budget spending in any range and the splits of a date range cost O(log n).
 */
internal class DemoIndex(ledger: DemoLedger) {

    /** All groups, newest first (date, then id), the order of every transaction list. */
    val newestFirst: List<TransactionGroup>

    val groupById: Map<String, TransactionGroup>

    /** All splits by ascending day (then time, then group id). */
    val splits: List<DemoSplitRef>

    private val splitDays: LongArray

    /** Balance changes per account id in the account's own currency. */
    private val accountDeltas: Map<String, DemoPrefixSums>

    /** Newest transaction date per account id. */
    val lastActivity: Map<String, OffsetDateTime>

    /** Groups touching each account id, newest first. */
    val groupsByAccount: Map<String, List<TransactionGroup>>

    /** Withdrawals per budget id and currency code. */
    private val budgetSpent: Map<String, Map<String, DemoPrefixSums>>

    /** Splits linked to each subscription id, oldest first. */
    val subscriptionMatches: Map<String, List<DemoSplitRef>>

    init {
        val groups = ledger.groups
        val keys = ArrayList<GroupKey>(groups.size)
        for (group in groups) keys += GroupKey(group)
        keys.sortWith(NEWEST_FIRST_KEYS)
        newestFirst = keys.map { it.group }
        groupById = HashMap<String, TransactionGroup>(groups.size * 2).apply { for (group in groups) put(group.id, group) }

        val refs = ArrayList<DemoSplitRef>(groups.size * 2)
        for (group in groups) {
            for (split in group.splits) refs += DemoSplitRef(group, split, split.date.toLocalDate().toEpochDay())
        }
        refs.sortWith(OLDEST_FIRST_SPLITS)
        splits = refs
        splitDays = LongArray(refs.size) { refs[it].day }

        val accountsById = ledger.accounts.associateBy { it.id }
        val deltaBuilders = HashMap<String, DemoPrefixSums.Builder>()
        val activity = HashMap<String, OffsetDateTime>()
        val budgetBuilders = HashMap<String, HashMap<String, DemoPrefixSums.Builder>>()
        val matches = HashMap<String, ArrayList<DemoSplitRef>>()
        for (ref in refs) {
            val split = ref.split
            val source = split.sourceId?.let { accountsById[it] }
            val destination = split.destinationId?.let { accountsById[it] }
            if (source != null) {
                deltaBuilders.getOrPut(source.id) { DemoPrefixSums.Builder() }
                    .add(ref.day, ledger.amountIn(split, source.currency).negate())
                touch(activity, source.id, split.date)
            }
            if (destination != null) {
                deltaBuilders.getOrPut(destination.id) { DemoPrefixSums.Builder() }
                    .add(ref.day, ledger.amountIn(split, destination.currency))
                touch(activity, destination.id, split.date)
            }
            val budgetId = split.budgetId
            if (budgetId != null && split.type == TransactionType.WITHDRAWAL) {
                budgetBuilders.getOrPut(budgetId) { HashMap() }
                    .getOrPut(split.currency.code) { DemoPrefixSums.Builder() }
                    .add(ref.day, split.amount)
            }
            val subscriptionId = split.subscriptionId
            if (subscriptionId != null) matches.getOrPut(subscriptionId) { ArrayList() } += ref
        }
        accountDeltas = deltaBuilders.mapValues { it.value.build() }
        lastActivity = activity
        budgetSpent = budgetBuilders.mapValues { (_, byCurrency) -> byCurrency.mapValues { it.value.build() } }
        subscriptionMatches = matches

        val byAccount = HashMap<String, ArrayList<TransactionGroup>>()
        for (group in newestFirst) {
            val touched = HashSet<String>()
            for (split in group.splits) {
                split.sourceId?.let { touched += it }
                split.destinationId?.let { touched += it }
            }
            for (accountId in touched) byAccount.getOrPut(accountId) { ArrayList() } += group
        }
        groupsByAccount = byAccount
    }

    private val memo = HashMap<Any, Any?>()

    /**
     * Result of [compute] for [key], computed once per index (i.e. until the next write). Only for immutable results
     * that depend on nothing but the ledger state and the key.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> memo(key: Any, compute: () -> T): T {
        if (memo.containsKey(key)) return memo[key] as T
        val value = compute()
        memo[key] = value
        return value
    }

    /** Splits dated in [start]..[end] (inclusive, open-ended when null), by ascending day. */
    fun splitsIn(start: LocalDate?, end: LocalDate?): List<DemoSplitRef> {
        val from = if (start == null) 0 else lowerBound(splitDays, start.toEpochDay())
        val to = if (end == null) splits.size else upperBound(splitDays, end.toEpochDay())
        return if (from >= to) emptyList() else splits.subList(from, to)
    }

    /** Sum of the balance changes of [accountId] up to the end of [date] (null = all), without the opening balance. */
    fun accountChangeUpTo(accountId: String, date: LocalDate?): BigDecimal {
        val sums = accountDeltas[accountId] ?: return BigDecimal.ZERO
        return sums.upTo(date?.toEpochDay() ?: Long.MAX_VALUE)
    }

    /** Withdrawals of [budgetId] in [currency] dated in [start]..[end], positive. */
    fun budgetSpent(budgetId: String, currency: Currency, start: LocalDate, end: LocalDate): BigDecimal =
        budgetSpent[budgetId]?.get(currency.code)?.between(start.toEpochDay(), end.toEpochDay()) ?: BigDecimal.ZERO

    /** Withdrawals of [budgetId] in [start]..[end] per currency, positive, only non-zero entries. */
    fun budgetSpentByCurrency(budgetId: String, start: LocalDate, end: LocalDate): Map<String, BigDecimal> {
        val byCurrency = budgetSpent[budgetId] ?: return emptyMap()
        val result = LinkedHashMap<String, BigDecimal>()
        for ((code, sums) in byCurrency) {
            val amount = sums.between(start.toEpochDay(), end.toEpochDay())
            if (amount.signum() != 0) result[code] = amount
        }
        return result
    }

    private fun touch(activity: MutableMap<String, OffsetDateTime>, accountId: String, date: OffsetDateTime) {
        val current = activity[accountId]
        if (current == null || date.isAfter(current)) activity[accountId] = date
    }

    companion object {
        /** Newest first by date, then by descending numeric id (same as the server's list order). */
        /** Ascending day, then time, then group id. */
        val OLDEST_FIRST_SPLITS = Comparator<DemoSplitRef> { a, b ->
            when {
                a.day != b.day -> a.day.compareTo(b.day)
                a.second != b.second -> a.second.compareTo(b.second)
                else -> a.groupNumber.compareTo(b.groupNumber)
            }
        }
    }
}
