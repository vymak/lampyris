package cz.vymak.lampyris.ui.history

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.InsightChoices
import cz.vymak.lampyris.domain.InsightPreferences
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.jupiter.api.Assertions.assertEquals
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

internal val CZK = Currency("1", "CZK", "Kč")
internal val EUR = Currency("2", "EUR", "€")
internal val TODAY: LocalDate = LocalDate.of(2026, 12, 22)

internal fun day(text: String): LocalDate = LocalDate.parse(text)
internal fun big(text: String) = BigDecimal(text)

private var lastId = 0

/** A payment from (or to) the checking account "a". */
internal fun entry(
    date: String,
    amount: String,
    party: String = "Netflix",
    type: TransactionType = TransactionType.WITHDRAWAL,
    subscriptionId: String? = null,
    currency: Currency = CZK,
    account: String = "a",
    description: String = party,
    groupId: String? = null,
): HistoryEntry {
    val id = (++lastId).toString()
    val income = type == TransactionType.DEPOSIT
    return HistoryEntry(
        date = day(date),
        type = type,
        amount = big(amount),
        currency = currency,
        description = description,
        journalId = id,
        groupId = groupId ?: "g$id",
        sourceId = if (income) "p:$party" else account,
        sourceName = if (income) party else account,
        destinationId = if (income) account else "p:$party",
        destinationName = if (income) account else party,
        subscriptionId = subscriptionId,
    )
}

/** Between two own accounts. */
internal fun transfer(date: String, amount: String, from: String, to: String): HistoryEntry =
    entry(date, amount, type = TransactionType.TRANSFER).copy(sourceId = from, sourceName = from, destinationId = to, destinationName = to)

/** Withdrawals of [amounts] on the same [day] of consecutive months from [first] ("2026-08"). */
internal fun monthly(first: String, day: Int, vararg amounts: String, party: String = "Netflix", subscriptionId: String? = null) =
    amounts.mapIndexed { i, amount ->
        entry(LocalDate.parse("$first-01").plusMonths(i.toLong()).withDayOfMonth(day).toString(), amount, party, subscriptionId = subscriptionId)
    }

internal fun List<HistoryEntry>.sorted(): List<HistoryEntry> = sortedBy { it.date }

internal fun history(entries: List<HistoryEntry>, from: String = "2025-11-17", today: LocalDate = TODAY) =
    TransactionHistory(day(from), today.plusDays(90), today, entries.sorted())

internal fun HistoryEntry.toGroup() = TransactionGroup(
    groupId,
    null,
    listOf(
        TransactionSplit(
            journalId, type, date.atTime(LocalTime.NOON).atOffset(ZoneOffset.UTC), amount, currency, foreignAmount, foreignCurrency, description,
            sourceId, sourceName, null, destinationId, destinationName, null, categoryId, categoryName, null, null, subscriptionId, null,
            emptyList(), null, reconciled = false, hasAttachments = false, order = 0,
        ),
    ),
)

internal fun subscription(
    id: String,
    name: String,
    date: String,
    min: String = "199",
    max: String = min,
    frequency: String = "monthly",
    active: Boolean = true,
    endDate: String? = null,
) = Subscription(
    id, name, CZK, big(min), big(max), day(date), endDate?.let(::day), frequency, 0, active, emptyList(), emptyList(), null, null, null,
)

internal fun recurrence(
    id: String,
    title: String,
    amount: String,
    dayOfMonth: Int,
    party: String = title,
    type: TransactionType = TransactionType.WITHDRAWAL,
    firstDate: String = "2025-01-01",
    active: Boolean = true,
    subscriptionId: String? = null,
    repetitions: Int? = null,
    moment: String = dayOfMonth.toString(),
    occurrences: List<LocalDate> = emptyList(),
): Recurrence {
    val income = type == TransactionType.DEPOSIT
    return Recurrence(
        id = id, type = type, title = title, description = null, firstDate = day(firstDate), latestDate = null, repeatUntil = null,
        nrOfRepetitions = repetitions, applyRules = true, active = active, notes = null,
        repetitions = listOf(RecurrenceRepetition("1", RepetitionType.MONTHLY, moment, 0, WeekendHandling.KEEP, null, occurrences)),
        transactions = listOf(
            RecurrenceTransaction(
                "1", big(amount), CZK, null, null, title,
                if (income) "p:$party" else "a", if (income) party else "a", if (income) "a" else "p:$party", if (income) "a" else party,
                null, null, null, null, subscriptionId, null, null, emptyList(),
            ),
        ),
    )
}

internal fun account(
    id: String,
    balance: String,
    role: String? = "defaultAsset",
    currency: Currency = CZK,
    active: Boolean = true,
    inNetWorth: Boolean = true,
    virtual: String = "0",
) = Account(
    id, "Account $id", AccountType.ASSET, role, currency, big(balance), null, active, inNetWorth, null, null, null, null, null, null, null, null,
    virtualBalance = big(virtual),
)

internal fun assertAmount(expected: String, actual: BigDecimal?) =
    assertEquals(0, big(expected).compareTo(actual ?: big("-987654321")), "expected $expected but was $actual")

/** Whatever a test does not define fails like an error of the server. */
internal inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw FireflyException.Server(500, method.name)
    } as T

internal class FakeInsightPreferences(start: InsightChoices = InsightChoices()) : InsightPreferences {
    override val choices = MutableStateFlow(start)
    override suspend fun update(transform: (InsightChoices) -> InsightChoices) = choices.update(transform)
    override suspend fun removeSource(sourceKey: String) = choices.update { InsightChoices() }
}
