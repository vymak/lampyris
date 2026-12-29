package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.FlexibleListSerializer
import cz.vymak.lampyris.data.api.dto.AccountAttributes
import cz.vymak.lampyris.data.api.dto.AutocompleteAccountDto
import cz.vymak.lampyris.data.api.dto.AutocompleteItemDto
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.BudgetLimitAttributes
import cz.vymak.lampyris.data.api.dto.CategoryAttributes
import cz.vymak.lampyris.data.api.dto.ChartDataSetDto
import cz.vymak.lampyris.data.api.dto.CurrencyAttributes
import cz.vymak.lampyris.data.api.dto.InsightEntryDto
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.PaidDateDto
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.api.dto.SubscriptionAttributes
import cz.vymak.lampyris.data.api.dto.SumEntryDto
import cz.vymak.lampyris.data.api.dto.SummaryEntryDto
import cz.vymak.lampyris.data.api.dto.TagAttributes
import cz.vymak.lampyris.data.api.dto.TransactionGroupAttributes
import cz.vymak.lampyris.data.api.dto.TransactionSplitDto
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.ChartPoint
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.ConvertedPoints
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PaidDate
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankAccount
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.Summary
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.mergePage
import cz.vymak.lampyris.domain.model.spentIn
import cz.vymak.lampyris.domain.model.spentInPrimary
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * Pure mapping from API DTOs (data/api/dto) to the domain model. Nothing here does I/O. Every mapper is defensive:
 * a missing or malformed optional value becomes null/empty/zero instead of failing the whole response.
 */

internal const val DEFAULT_DECIMALS = 2
internal const val MAX_DECIMALS = 12

/** Used only when the API sends no currency code at all (never observed). */
internal val UNKNOWN_CURRENCY = Currency(id = "", code = "", symbol = "", decimals = DEFAULT_DECIMALS, name = "")

// ---------------------------------------------------------------------------------------------------------------
// Primitive parsing and formatting
// ---------------------------------------------------------------------------------------------------------------

private val API_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX", Locale.ROOT)

/** Query parameter format of dates: yyyy-MM-dd. */
internal fun LocalDate.toApi(): String = format(DateTimeFormatter.ISO_LOCAL_DATE)

/** Request body format of transaction dates: ISO-8601 with offset and seconds, e.g. 2026-12-10T14:35:00+01:00. */
internal fun OffsetDateTime.toApiDateTime(): String = truncatedTo(ChronoUnit.SECONDS).format(API_DATE_TIME)

/** Decimal string (or number rendered as string) to BigDecimal; null for null, blank or malformed input. */
internal fun String?.toDecimalOrNull(): BigDecimal? {
    val text = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        BigDecimal(text)
    } catch (e: NumberFormatException) {
        null
    }
}

/** Rounds a raw API amount (often 12 decimals) to the currency's decimals, HALF_UP. */
internal fun BigDecimal.scaledTo(decimals: Int): BigDecimal =
    setScale(decimals.coerceIn(0, MAX_DECIMALS), RoundingMode.HALF_UP)

private inline fun <T> parseOrNull(block: () -> T): T? = try {
    block()
} catch (e: DateTimeException) {
    null
}

/**
 * Parses API datetimes: ATOM strings with offset ("2026-12-10T00:00:00+01:00"), Carbon JSON in UTC with
 * microseconds ("2026-12-10T09:30:00.000000Z", category last_activity), plain local datetimes and plain dates
 * (both interpreted in the device zone). Null when nothing matches.
 */
internal fun parseOffsetDateTime(value: String?): OffsetDateTime? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return parseOrNull { OffsetDateTime.parse(text) }
        ?: parseOrNull { Instant.parse(text).atOffset(ZoneOffset.UTC) }
        ?: parseOrNull { LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toOffsetDateTime() }
        ?: parseOrNull { LocalDate.parse(text).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime() }
}

/**
 * The calendar date of an API date or datetime: the first 10 characters ("2026-12-10T00:00:00+01:00" ->
 * 2026-12-10). The server sends datetimes in its own zone, so the date part is the server-side day.
 */
internal fun parseLocalDate(value: String?): LocalDate? {
    val text = value?.trim() ?: return null
    if (text.length < 10) return null
    return parseOrNull { LocalDate.parse(text.substring(0, 10)) }
}

private fun String?.blankToNull(): String? = this?.takeIf { it.isNotBlank() }

// ---------------------------------------------------------------------------------------------------------------
// Currencies
// ---------------------------------------------------------------------------------------------------------------

/** Builds a currency from the usual `currency_*` fields; null when there is no code. */
internal fun currencyOf(id: String?, code: String?, symbol: String?, decimals: Int?, name: String?): Currency? {
    val currencyCode = code?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return Currency(
        id = id?.trim().orEmpty(),
        code = currencyCode,
        symbol = symbol.blankToNull() ?: currencyCode,
        decimals = (decimals ?: DEFAULT_DECIMALS).coerceIn(0, MAX_DECIMALS),
        name = name.blankToNull() ?: currencyCode,
    )
}

internal fun CurrencyAttributes.toCurrency(id: String): Currency? = currencyOf(id, code, symbol, decimalPlaces, name)

/**
 * Resolves currencies of rows that carry only an id/code (insight, summary): the primary currency is returned as
 * the same object the app uses elsewhere; other currencies are built from whatever fields the row has.
 */
internal class CurrencyResolver(private val primary: Currency?) {
    fun resolve(
        id: String?,
        code: String?,
        symbol: String? = null,
        decimals: Int? = null,
        name: String? = null,
    ): Currency {
        val p = primary
        if (p != null) {
            val sameCode = !code.isNullOrBlank() && code.trim().equals(p.code, ignoreCase = true)
            val sameId = code.isNullOrBlank() && !id.isNullOrBlank() && id.trim() == p.id
            if (sameCode || sameId) return p
        }
        return currencyOf(id, code, symbol, decimals, name)
            ?: p?.takeIf { id.isNullOrBlank() }
            ?: UNKNOWN_CURRENCY
    }

    /** True when the row (by code, or by id without a code) is in the primary currency. */
    fun isPrimary(id: String?, code: String?): Boolean = primary != null && resolve(id, code) === primary
}

// ---------------------------------------------------------------------------------------------------------------
// Tolerant decoding of bare arrays
// ---------------------------------------------------------------------------------------------------------------

/**
 * Decodes a bare JSON array (or an index-keyed object, or anything else as empty) into a list. Elements that cannot
 * be decoded are skipped, so one malformed row never fails the whole response.
 */
internal fun <T> decodeElements(element: JsonElement, serializer: KSerializer<T>): List<T> =
    FireflyJson.decodeFromJsonElement(FlexibleListSerializer(serializer), element)

// ---------------------------------------------------------------------------------------------------------------
// Accounts
// ---------------------------------------------------------------------------------------------------------------

/** Maps the short account type of /accounts (and, defensively, the full names of splits) to [AccountType]. */
internal fun accountTypeOf(raw: String?): AccountType = when (raw?.trim()?.lowercase(Locale.ROOT)) {
    "asset", "asset account", "default", "default account" -> AccountType.ASSET
    "expense", "expense account", "beneficiary account" -> AccountType.EXPENSE
    "revenue", "revenue account" -> AccountType.REVENUE
    "liabilities", "liability", "loan", "debt", "mortgage", "credit card", "creditcard" -> AccountType.LIABILITY
    "cash", "cash account" -> AccountType.CASH
    "initial-balance", "initial balance", "initial balance account" -> AccountType.INITIAL_BALANCE
    "reconciliation", "reconciliation account" -> AccountType.RECONCILIATION
    else -> AccountType.OTHER // import, liability credit (""), unknown
}

/** System accounts hidden from the "all accounts" list: initial balance, reconciliation and import accounts. */
internal fun isSystemAccountType(raw: String?): Boolean {
    val type = raw?.trim()?.lowercase(Locale.ROOT)
    return type == "import" || type == "import account" ||
        accountTypeOf(raw) == AccountType.INITIAL_BALANCE || accountTypeOf(raw) == AccountType.RECONCILIATION
}

internal fun Resource<AccountAttributes>.toAccount(now: OffsetDateTime = OffsetDateTime.now()): Account {
    val a = attributes
    val currency = currencyOf(a.currencyId, a.currencyCode, a.currencySymbol, a.currencyDecimalPlaces, a.currencyName)
        ?: currencyOf(
            a.primaryCurrencyId,
            a.primaryCurrencyCode,
            a.primaryCurrencySymbol,
            a.primaryCurrencyDecimalPlaces,
            a.primaryCurrencyName,
        )
        ?: UNKNOWN_CURRENCY
    val balanceInPrimary = a.pcCurrentBalance.toDecimalOrNull()?.scaledTo(a.primaryCurrencyDecimalPlaces ?: currency.decimals)
    val virtualBalance = (a.virtualBalance.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(currency.decimals)
    val balance = (a.currentBalance.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(currency.decimals)
    val lastActivity = parseOffsetDateTime(a.lastActivity)
    // The virtual balance is not in current_balance (v6.7.23, Steam::accountsBalancesOptimized) of an account without any
    // transaction until now, where it is plain 0, and with conversion on of an account in another currency. last_activity is
    // also of payments entered ahead: with 0 and such a date the account is far more likely a new one than one drawn to the
    // last cent.
    val isUnused = balance.signum() == 0 && (lastActivity == null || lastActivity.isAfter(now))
    val isForeign = a.primaryCurrencyCode?.equals(currency.code, ignoreCase = true) == false
    val isWithoutVirtual = isUnused || (balanceInPrimary != null && isForeign)
    return Account(
        id = id,
        name = a.name.orEmpty(),
        type = accountTypeOf(a.type),
        role = a.accountRole.blankToNull(),
        currency = currency,
        balance = balance,
        balanceInPrimary = balanceInPrimary,
        active = a.active ?: true,
        includeInNetWorth = a.includeNetWorth ?: true,
        accountNumber = a.accountNumber.blankToNull(),
        iban = a.iban.blankToNull(),
        liabilityType = a.liabilityType.blankToNull(),
        liabilityDirection = a.liabilityDirection.blankToNull(),
        notes = a.notes.blankToNull(),
        lastActivity = lastActivity,
        virtualBalance = virtualBalance,
        ownBalance = balance.takeIf { isWithoutVirtual },
        ownBalanceInPrimary = if (isWithoutVirtual) balanceInPrimary else balanceInPrimary?.minus(virtualBalance),
        order = a.order,
        groupTitle = a.objectGroupTitle.blankToNull(),
        groupId = a.objectGroupId.blankToNull(),
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Transactions
// ---------------------------------------------------------------------------------------------------------------

/**
 * What [split] adds to the sums of a server that converts (TransactionSummarizer): its foreign amount when that is in the
 * primary currency, else `pc_amount`; null when there is none.
 */
private fun TransactionSplitDto.amountInPrimary(split: TransactionSplit): Money? {
    val primary = currencyOf(
        primaryCurrencyId, primaryCurrencyCode, primaryCurrencySymbol, primaryCurrencyDecimalPlaces, primaryCurrencyName,
    ) ?: return null
    val foreign = split.foreignAmount
    return when {
        split.currency.code == primary.code -> Money(split.amount, split.currency)
        foreign != null && split.foreignCurrency?.code == primary.code -> Money(foreign, primary)
        else -> pcAmount.toDecimalOrNull()?.let { Money(it.abs().scaledTo(primary.decimals), primary) }
    }
}

/**
 * A split without a readable date is dropped (the domain needs one); a missing amount becomes zero. [converted]: the server
 * converts to the primary currency ([PrimaryConversion]).
 */
internal fun TransactionSplitDto.toSplit(converted: Boolean = false): TransactionSplit? {
    val splitDate = parseOffsetDateTime(date) ?: return null
    val currency = currencyOf(currencyId, currencyCode, currencySymbol, currencyDecimalPlaces, currencyName)
        ?: UNKNOWN_CURRENCY
    val foreignCurrency = currencyOf(
        foreignCurrencyId,
        foreignCurrencyCode,
        foreignCurrencySymbol,
        foreignCurrencyDecimalPlaces,
        foreignCurrencyName,
    )
    val foreign = foreignAmount.toDecimalOrNull()?.abs()?.let { value ->
        if (foreignCurrency != null) value.scaledTo(foreignCurrency.decimals) else value.stripTrailingZeros()
    }
    return TransactionSplit(
        journalId = transactionJournalId.orEmpty(),
        type = TransactionType.fromApi(type),
        date = splitDate,
        amount = (amount.toDecimalOrNull()?.abs() ?: BigDecimal.ZERO).scaledTo(currency.decimals),
        currency = currency,
        foreignAmount = foreign,
        foreignCurrency = foreignCurrency,
        description = description.orEmpty(),
        sourceId = sourceId.blankToNull(),
        sourceName = sourceName,
        sourceType = sourceType,
        destinationId = destinationId.blankToNull(),
        destinationName = destinationName,
        destinationType = destinationType,
        categoryId = categoryId.blankToNull(),
        categoryName = categoryName.blankToNull(),
        budgetId = budgetId.blankToNull(),
        budgetName = budgetName.blankToNull(),
        subscriptionId = (subscriptionId ?: billId).blankToNull(),
        subscriptionName = (subscriptionName ?: billName).blankToNull(),
        tags = tags.filter { it.isNotBlank() },
        notes = notes.blankToNull(),
        reconciled = reconciled ?: false,
        hasAttachments = hasAttachments ?: false,
        order = order ?: 0,
        externalId = externalId.blankToNull(),
    ).let { if (converted) it.copy(inPrimary = amountInPrimary(it)) else it }
}

/** Null when the group has no readable split. */
internal fun Resource<TransactionGroupAttributes>.toTransactionGroup(converted: Boolean = false): TransactionGroup? {
    val splits = attributes.transactions.mapNotNull { it.toSplit(converted) }
    if (splits.isEmpty()) return null
    return TransactionGroup(id = id, title = attributes.groupTitle.blankToNull(), splits = splits)
}

/**
 * Merges groups that occur more than once in one page (split by journal id, see [mergePage]). Firefly III pages by
 * SPLIT rows, so one split group can also show up on other pages with other subsets of its splits: callers that
 * append pages must merge them the same way with [mergePage] and load the full group with GET transactions/{id}.
 */
internal fun mergeGroups(groups: List<TransactionGroup>): List<TransactionGroup> = emptyList<TransactionGroup>().mergePage(groups)

/**
 * Keeps only the splits dated (server-side calendar day) inside [from]..[to] and drops groups left without a split.
 * Used where the API needs a wider range than the caller asked for (start strictly before end).
 */
internal fun Page<TransactionGroup>.splitsBetween(from: LocalDate, to: LocalDate): Page<TransactionGroup> = copy(
    items = items.mapNotNull { group ->
        val kept = group.splits.filter { split ->
            val day = split.date.toLocalDate()
            !day.isBefore(from) && !day.isAfter(to)
        }
        when {
            kept.isEmpty() -> null
            kept.size == group.splits.size -> group
            else -> group.copy(splits = kept)
        }
    },
)

/**
 * [day] of a page (newest first) that was requested with the day before it, because the API wants start strictly before
 * end. The first split of the day before ends the list: no later page has anything of [day].
 */
internal fun Page<TransactionGroup>.onlyDay(day: LocalDate, pageSize: Int): Page<TransactionGroup> {
    val wanted = splitsBetween(day, day)
    val ended = items.any { group -> group.splits.any { it.date.toLocalDate().isBefore(day) } }
    if (!ended) return wanted
    return wanted.copy(totalPages = currentPage, total = (currentPage - 1) * pageSize + wanted.items.sumOf { it.splits.size })
}

internal fun ListResponse<TransactionGroupAttributes>.toTransactionPage(converted: Boolean = false): Page<TransactionGroup> {
    val pagination = meta.pagination
    return Page(
        items = mergeGroups(data.mapNotNull { it.toTransactionGroup(converted) }),
        currentPage = pagination.currentPage.coerceAtLeast(1),
        totalPages = pagination.totalPages.coerceAtLeast(0),
        total = pagination.total.coerceAtLeast(0),
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Summary
// ---------------------------------------------------------------------------------------------------------------

/**
 * GET summary/basic: an object keyed by "<kind>-in-<CODE>" (or `[]`). Signs are kept as the server sends them
 * (spent and bills-unpaid negative, earned and bills-paid positive). Unknown keys are ignored. A "left-to-spend"
 * entry flagged `no_available_budgets: true` is the server's fallback when there are no budget limits: its value is
 * the plain (negative) spent amount, not budgeted minus spent, so it is dropped and [Summary.leftToSpend] stays empty.
 */
internal fun summaryOf(element: JsonElement, resolver: CurrencyResolver): Summary {
    val balance = mutableListOf<Money>()
    val spent = mutableListOf<Money>()
    val earned = mutableListOf<Money>()
    val billsPaid = mutableListOf<Money>()
    val billsUnpaid = mutableListOf<Money>()
    val leftToSpend = mutableListOf<Money>()
    val netWorth = mutableListOf<Money>()
    val entries = (element as? JsonObject).orEmpty()
    for ((key, value) in entries) {
        val entry = try {
            FireflyJson.decodeFromJsonElement(SummaryEntryDto.serializer(), value)
        } catch (e: IllegalArgumentException) {
            continue // SerializationException is an IllegalArgumentException
        }
        val amount = entry.monetaryValue.toDecimalOrNull() ?: continue
        val code = entry.currencyCode.blankToNull() ?: key.substringAfter("-in-", "").blankToNull()
        val currency = resolver.resolve(entry.currencyId, code, entry.currencySymbol, entry.currencyDecimalPlaces)
        val money = Money(amount.scaledTo(currency.decimals), currency)
        when {
            key.startsWith("balance-in-") -> balance += money
            key.startsWith("spent-in-") -> spent += money
            key.startsWith("earned-in-") -> earned += money
            key.startsWith("bills-paid-in-") -> billsPaid += money
            key.startsWith("bills-unpaid-in-") -> billsUnpaid += money
            key.startsWith("left-to-spend-in-") -> if (entry.noAvailableBudgets != true) leftToSpend += money
            key.startsWith("net-worth-in-") -> netWorth += money
        }
    }
    return Summary(balance, spent, earned, billsPaid, billsUnpaid, leftToSpend, netWorth)
}

// ---------------------------------------------------------------------------------------------------------------
// Charts and insights
// ---------------------------------------------------------------------------------------------------------------

/** Entries of a line chart ({ATOM datetime: value}) as points sorted by date; the date is the key's first 10 chars. */
internal fun chartPoints(entries: Map<String, String>, decimals: Int): List<ChartPoint> = entries
    .mapNotNull { (key, value) ->
        val date = parseLocalDate(key) ?: return@mapNotNull null
        val amount = value.toDecimalOrNull() ?: return@mapNotNull null
        ChartPoint(date, amount.scaledTo(decimals))
    }
    .sortedBy { it.date.toEpochDay() }
    .distinctBy { it.date }

/**
 * Maps chart/account/overview datasets to series with the account id. Datasets carry only the account name, so:
 * one requested id -> that id; otherwise a unique known name (from [namesById]) -> its id; otherwise, when the
 * server returned one dataset per requested id, the request order (the server keeps it); else null.
 */
internal fun balanceSeries(
    datasets: List<ChartDataSetDto>,
    requestedIds: List<String>,
    namesById: Map<String, String>,
): List<ChartSeries> {
    val idByUniqueName = namesById.entries
        .groupBy({ it.value }, { it.key })
        .filterValues { it.size == 1 }
        .mapValues { it.value.first() }
    return datasets.mapIndexed { index, dataset ->
        val label = dataset.label.orEmpty()
        val id = when {
            requestedIds.size == 1 -> requestedIds.first()
            idByUniqueName[label] != null -> idByUniqueName[label]
            datasets.size == requestedIds.size -> requestedIds[index]
            else -> null
        }
        val currency = currencyOf(
            dataset.currencyId,
            dataset.currencyCode,
            dataset.currencySymbol,
            dataset.currencyDecimalPlaces,
            dataset.currencyName,
        ) ?: UNKNOWN_CURRENCY
        val primary = currencyOf(
            dataset.primaryCurrencyId,
            dataset.primaryCurrencyCode,
            dataset.primaryCurrencySymbol,
            dataset.primaryCurrencyDecimalPlaces,
            dataset.primaryCurrencyName,
        )
        ChartSeries(
            label = label,
            currency = currency,
            points = chartPoints(dataset.entries, currency.decimals),
            id = id,
            inPrimary = primary?.let { ConvertedPoints(it, chartPoints(dataset.pcEntries, it.decimals)) }?.takeIf { it.points.isNotEmpty() },
        )
    }
}

/**
 * chart/account/overview samples at start + n * period and includes [end] only when a step lands on it. This appends
 * the balance at [end] (from a one-day request, [endSeries]) to every series whose last point lies before [end].
 * Series are matched by account id, else by a unique label; a series without a match is left unchanged.
 */
internal fun withEndPoints(series: List<ChartSeries>, endSeries: List<ChartSeries>, end: LocalDate): List<ChartSeries> =
    series.map { line ->
        val last = line.points.lastOrNull() ?: return@map line
        if (!last.date.isBefore(end)) return@map line
        val match = endSeries.firstOrNull { line.id != null && it.id == line.id }
            ?: endSeries.singleOrNull { it.label == line.label }?.takeIf { it.id == null || line.id == null }
        val point = match?.points?.lastOrNull { it.date == end } ?: return@map line
        val converted = match.inPrimary?.points?.lastOrNull { it.date == end }
        line.copy(
            points = line.points + point,
            inPrimary = line.inPrimary?.let { if (converted == null) it else it.copy(points = it.points + converted) },
        )
    }

/**
 * Income vs expense per bucket from insight/income/total and insight/expense/total. [totals] has one
 * (income rows, expense rows) pair per bucket. The first "earned"/"spent" pair is in the main currency: the primary
 * currency when any row is in it, otherwise the currency with the largest absolute totals. Rows in other currencies
 * are not dropped: each further currency gets its own pair after the main one, ordered by code. Values are
 * positive; missing rows count as zero.
 */
internal fun incomeExpenseSeries(
    buckets: List<DateBucket>,
    totals: List<Pair<List<InsightEntryDto>, List<InsightEntryDto>>>,
    resolver: CurrencyResolver,
    primary: Currency?,
): List<ChartSeries> {
    val allRows = totals.flatMap { it.first + it.second }
    val main: Currency = when {
        allRows.any { resolver.isPrimary(it.currencyId, it.currencyCode) } -> primary ?: UNKNOWN_CURRENCY
        allRows.isNotEmpty() -> {
            val largest = allRows
                .groupBy { it.currencyCode.blankToNull() ?: it.currencyId.orEmpty() }
                .maxByOrNull { (_, rows) -> rows.sumOf { it.difference.toDecimalOrNull()?.abs() ?: BigDecimal.ZERO } }
                ?.value?.first()
            resolver.resolve(largest?.currencyId, largest?.currencyCode)
        }
        else -> primary ?: UNKNOWN_CURRENCY
    }

    fun InsightEntryDto.isIn(currency: Currency): Boolean {
        val code = currencyCode.blankToNull()
        return if (code != null && currency.code.isNotEmpty()) {
            code.equals(currency.code, ignoreCase = true)
        } else {
            currencyId.orEmpty() == currency.id
        }
    }

    fun total(rows: List<InsightEntryDto>, currency: Currency): BigDecimal = rows
        .filter { it.isIn(currency) }
        .fold(BigDecimal.ZERO) { acc, row -> acc + (row.difference.toDecimalOrNull() ?: BigDecimal.ZERO) }
        .abs()
        .scaledTo(currency.decimals)

    fun pair(currency: Currency): List<ChartSeries> {
        val earned = buckets.mapIndexed { i, bucket ->
            ChartPoint(bucket.start, total(totals.getOrNull(i)?.first.orEmpty(), currency))
        }
        val spent = buckets.mapIndexed { i, bucket ->
            ChartPoint(bucket.start, total(totals.getOrNull(i)?.second.orEmpty(), currency))
        }
        return listOf(
            ChartSeries(label = SERIES_EARNED, currency = currency, points = earned),
            ChartSeries(label = SERIES_SPENT, currency = currency, points = spent),
        )
    }

    val others = allRows
        .filterNot { it.isIn(main) }
        .groupBy { it.currencyCode.blankToNull()?.trim()?.uppercase(Locale.ROOT) ?: "#" + it.currencyId.orEmpty() }
        .values
        .map { rows -> resolver.resolve(rows.first().currencyId, rows.first().currencyCode) }
        .distinct()
        .filter { it != main }
        .sortedBy { it.code }
    return pair(main) + others.flatMap { pair(it) }
}

internal const val SERIES_EARNED = "earned"
internal const val SERIES_SPENT = "spent"

/**
 * Expense rows (insight/expense/category or /budget, negative) plus the "without category/budget" totals
 * (named [noneName], id null) as positive amounts, zero rows dropped, largest first. Rows of different currencies
 * stay separate.
 */
internal fun namedAmounts(
    rows: List<InsightEntryDto>,
    noneRows: List<InsightEntryDto>,
    noneName: String,
    resolver: CurrencyResolver,
): List<NamedAmount> {
    val named = rows.mapNotNull { row ->
        val currency = resolver.resolve(row.currencyId, row.currencyCode)
        val amount = row.difference.toDecimalOrNull()?.abs()?.scaledTo(currency.decimals) ?: return@mapNotNull null
        NamedAmount(id = row.id.blankToNull(), name = row.name.orEmpty(), amount = amount, currency = currency)
    }
    val none = noneRows
        .groupBy { resolver.resolve(it.currencyId, it.currencyCode) }
        .map { (currency, list) ->
            val sum = list.fold(BigDecimal.ZERO) { acc, row -> acc + (row.difference.toDecimalOrNull() ?: BigDecimal.ZERO) }
            NamedAmount(id = null, name = noneName, amount = sum.abs().scaledTo(currency.decimals), currency = currency)
        }
    return (named + none)
        .filter { it.amount.signum() != 0 }
        .sortedByDescending { it.amount }
}

// ---------------------------------------------------------------------------------------------------------------
// Budgets and categories
// ---------------------------------------------------------------------------------------------------------------

/**
 * The budget with the converted spending (`pc_spent`, negative) of its [attributes], for a server that converts to the
 * primary currency; [from]..[to] is the period it was asked for.
 */
internal fun Budget.withPrimarySpent(attributes: BudgetAttributes, from: LocalDate, to: LocalDate): Budget {
    val a = attributes
    val currency = currencyOf(
        a.primaryCurrencyId, a.primaryCurrencyCode, a.primaryCurrencySymbol, a.primaryCurrencyDecimalPlaces, a.primaryCurrencyName,
    )
    val converted = a.pcSpent
    if (currency == null || converted == null) return this
    val spent = sumEntriesToMoney(converted).fold(BigDecimal.ZERO) { sum, money -> sum + money.amount }
    return spentInPrimary(Money(spent.scaledTo(currency.decimals), currency), from, to)
}

/** `pc_spent` of the budgets (loaded with dates) as rows of insight/expense/budget, for a server that converts. */
internal fun budgetSpentRows(budgets: List<Resource<BudgetAttributes>>): List<InsightEntryDto> = budgets.flatMap { budget ->
    budget.attributes.pcSpent.orEmpty().map { InsightEntryDto(budget.id, budget.attributes.name, it.sum, it.currencyId, it.currencyCode) }
}

/**
 * The summary of a server that converts to the primary currency with the [income] and [expenses] of its insight totals. In
 * the summary it converts the sum of a currency at the rate of the first day; everywhere else, so also in the charts and
 * lists beside it, each payment at the rate of its own day or by its foreign amount.
 */
internal fun Summary.withInsightTotals(income: List<InsightEntryDto>, expenses: List<InsightEntryDto>): Summary {
    fun List<Money>.totals(rows: List<InsightEntryDto>) = map { money ->
        val sum = rows.filter { it.currencyCode == money.currency.code }.fold(BigDecimal.ZERO) { sum, row -> sum + (row.difference.toDecimalOrNull() ?: BigDecimal.ZERO) }
        Money(sum.scaledTo(money.currency.decimals), money.currency)
    }
    return copy(earned = earned.totals(income), spent = spent.totals(expenses), balance = balance.totals(income + expenses))
}

/** Sum entries (spent negative, earned positive) as positive money per currency. */
internal fun sumEntriesToMoney(entries: List<SumEntryDto>): List<Money> = entries
    .mapNotNull { entry ->
        val currency = currencyOf(
            entry.currencyId,
            entry.currencyCode,
            entry.currencySymbol,
            entry.currencyDecimalPlaces,
            entry.currencyName,
        ) ?: return@mapNotNull null
        val amount = entry.sum.toDecimalOrNull() ?: return@mapNotNull null
        currency to amount
    }
    .groupBy({ it.first.code }, { it })
    .map { (_, pairs) ->
        val currency = pairs.first().first
        val total = pairs.fold(BigDecimal.ZERO) { acc, pair -> acc + pair.second }
        Money(total.abs().scaledTo(currency.decimals), currency)
    }

internal fun Resource<BudgetLimitAttributes>.toBudgetLimit(): BudgetLimit? {
    val a = attributes
    val budgetId = a.budgetId.blankToNull() ?: return null
    val start = parseLocalDate(a.start) ?: return null
    val end = parseLocalDate(a.end) ?: return null
    val currency = currencyOf(a.currencyId, a.currencyCode, a.currencySymbol, a.currencyDecimalPlaces, a.currencyName)
        ?: UNKNOWN_CURRENCY
    // spent covers the limit's own period and currency. v6.7.15 always computes it: [] = nothing spent (zero);
    // only a missing field means "not reported" (null).
    val spent = a.spent?.let { rows ->
        rows.filter { it.currencyCode.isNullOrBlank() || it.currencyCode.equals(currency.code, true) }
            .fold(BigDecimal.ZERO) { acc, row -> acc + (row.sum.toDecimalOrNull() ?: BigDecimal.ZERO) }
            .abs()
            .scaledTo(currency.decimals)
    }
    return BudgetLimit(
        id = id,
        budgetId = budgetId,
        start = start,
        end = end,
        amount = (a.amount.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(currency.decimals),
        currency = currency,
        spent = spent,
        period = a.period.blankToNull(),
    )
}

/**
 * Budgets with their spent amounts, merged with the limits (by budget id, sorted by start). When [from] and [to] are
 * given, only limits overlapping [from]..[to] are kept (the limit request may have used a wider range), and a limit for
 * exactly these days has what the budget spent in them: the server leaves the last day of a limit out of the limit's own.
 */
internal fun budgetsOf(
    budgets: List<Resource<BudgetAttributes>>,
    limits: List<Resource<BudgetLimitAttributes>>,
    from: LocalDate? = null,
    to: LocalDate? = null,
): List<Budget> {
    val limitsByBudget = limits.mapNotNull { it.toBudgetLimit() }
        .filter { limit -> (to == null || !limit.start.isAfter(to)) && (from == null || !limit.end.isBefore(from)) }
        .groupBy { it.budgetId }
    return budgets.map { resource ->
        val a = resource.attributes
        val autoDecimals = a.currencyDecimalPlaces ?: a.primaryCurrencyDecimalPlaces ?: DEFAULT_DECIMALS
        val budget = Budget(
            id = resource.id,
            name = a.name.orEmpty(),
            active = a.active ?: true,
            spent = sumEntriesToMoney(a.spent),
            limits = limitsByBudget[resource.id].orEmpty().sortedBy { it.start.toEpochDay() },
            autoBudgetType = a.autoBudgetType.blankToNull(),
            autoBudgetAmount = a.autoBudgetAmount.toDecimalOrNull()?.scaledTo(autoDecimals),
            autoBudgetPeriod = a.autoBudgetPeriod.blankToNull(),
            notes = a.notes.blankToNull(),
            order = a.order,
            // The server fills a budget's currency from its auto-budget only.
            autoBudgetCurrencyCode = a.currencyCode.blankToNull().takeIf { a.autoBudgetAmount.toDecimalOrNull() != null },
        )
        budget.copy(
            limits = budget.limits.map { if (it.start == from && it.end == to) it.copy(spent = budget.spentIn(it.currency)) else it },
        )
    }
}

internal fun Resource<CategoryAttributes>.toCategory(converted: Boolean = false): Category = Category(
    id = id,
    name = attributes.name.orEmpty(),
    // Where the server converts, the sums as its own totals count them.
    spent = sumEntriesToMoney(attributes.pcSpent?.takeIf { converted } ?: attributes.spent),
    earned = sumEntriesToMoney(attributes.pcEarned?.takeIf { converted } ?: attributes.earned),
    notes = attributes.notes.blankToNull(),
    groupId = attributes.objectGroupId.blankToNull(),
    groupTitle = attributes.objectGroupTitle.blankToNull(),
)

/**
 * Replaces spent and earned of [categories] with the sums of insight/expense/category ([expenseRows], negative) and
 * insight/income/category ([incomeRows], positive) rows of the same category id, as positive money per currency.
 * Used for a single day, which the category list cannot be asked for (it needs start strictly before end).
 * Currencies come from the categories' own entries when known (full symbol and decimals), else from [resolver].
 */
internal fun withInsightSums(
    categories: List<Category>,
    expenseRows: List<InsightEntryDto>,
    incomeRows: List<InsightEntryDto>,
    resolver: CurrencyResolver,
): List<Category> {
    val known = categories.asSequence()
        .flatMap { it.spent + it.earned }
        .map { it.currency }
        .filter { it.code.isNotEmpty() }
        .associateBy { it.code.uppercase(Locale.ROOT) }

    fun currencyOf(row: InsightEntryDto): Currency =
        row.currencyCode?.trim()?.uppercase(Locale.ROOT)?.let { known[it] } ?: resolver.resolve(row.currencyId, row.currencyCode)

    fun sums(rows: List<InsightEntryDto>): Map<String, List<Money>> = rows
        .filter { !it.id.isNullOrBlank() }
        .groupBy { it.id!!.trim() }
        .mapValues { (_, categoryRows) ->
            categoryRows.groupBy(::currencyOf).map { (currency, list) ->
                val sum = list.fold(BigDecimal.ZERO) { acc, row -> acc + (row.difference.toDecimalOrNull() ?: BigDecimal.ZERO) }
                Money(sum.abs().scaledTo(currency.decimals), currency)
            }.filter { it.amount.signum() != 0 }
        }

    val spent = sums(expenseRows)
    val earned = sums(incomeRows)
    return categories.map { it.copy(spent = spent[it.id].orEmpty(), earned = earned[it.id].orEmpty()) }
}

// ---------------------------------------------------------------------------------------------------------------
// Piggy banks, subscriptions, tags
// ---------------------------------------------------------------------------------------------------------------

internal fun Resource<PiggyBankAttributes>.toPiggyBank(): PiggyBank {
    val a = attributes
    val currency = currencyOf(a.currencyId, a.currencyCode, a.currencySymbol, a.currencyDecimalPlaces, a.currencyName)
        ?: UNKNOWN_CURRENCY
    val decimals = currency.decimals
    val accounts = a.accounts.mapNotNull { account ->
        val accountId = account.accountId.blankToNull() ?: return@mapNotNull null
        PiggyBankAccount(
            accountId = accountId,
            accountName = account.name.orEmpty(),
            currentAmount = (account.currentAmount.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(decimals),
        )
    }
    // The server stores "no target" as 0 and returns null; treat both as no target.
    val target = a.targetAmount.toDecimalOrNull()?.takeIf { it.signum() > 0 }?.scaledTo(decimals)
    val current = a.currentAmount.toDecimalOrNull()?.scaledTo(decimals)
        ?: accounts.fold(BigDecimal.ZERO.scaledTo(decimals)) { acc, account -> acc + account.currentAmount }
    val leftToSave = if (target == null) {
        null
    } else {
        a.leftToSave.toDecimalOrNull()?.scaledTo(decimals) ?: (target - current).max(BigDecimal.ZERO)
    }
    val percentage = if (target == null) {
        null
    } else {
        (a.percentage?.trim()?.toDoubleOrNull() ?: current.multiply(BigDecimal(100)).divide(target, 4, RoundingMode.HALF_UP).toDouble())
            .coerceIn(0.0, 100.0)
    }
    return PiggyBank(
        id = id,
        name = a.name.orEmpty(),
        currency = currency,
        targetAmount = target,
        currentAmount = current,
        leftToSave = leftToSave,
        percentage = percentage,
        startDate = parseLocalDate(a.startDate),
        targetDate = parseLocalDate(a.targetDate),
        accounts = accounts,
        groupTitle = a.objectGroupTitle.blankToNull(),
        notes = a.notes.blankToNull(),
        active = a.active ?: true,
        order = a.order,
        groupId = a.objectGroupId.blankToNull(),
    )
}

/**
 * [start]..[end] is the period the user asked for (the request may have used a wider range): pay dates and paid
 * dates outside it are dropped from [Subscription.payDates] and [Subscription.paidDates] (the server adds the next
 * expected date after the period). [Subscription.nextExpectedMatch] is the server's value when it lies inside the
 * period (the server itself only reports one inside the requested range), or else the first pay date on or after
 * [today] (which may lie after the period). The server goes on listing dates after the end date; nothing is paid then.
 */
internal fun Resource<SubscriptionAttributes>.toSubscription(
    start: LocalDate,
    end: LocalDate,
    today: LocalDate,
): Subscription {
    val a = attributes
    val currency = currencyOf(a.currencyId, a.currencyCode, a.currencySymbol, a.currencyDecimalPlaces, a.currencyName)
        ?: UNKNOWN_CURRENCY
    val endDate = parseLocalDate(a.endDate)
    fun beforeEnd(date: LocalDate): Boolean = endDate == null || !date.isAfter(endDate)
    val payDates = a.payDates.mapNotNull { parseLocalDate(it)?.takeIf(::beforeEnd) }.distinct().sortedBy { it.toEpochDay() }
    val amountMin = (a.amountMin.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(currency.decimals)
    fun inPeriod(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)
    return Subscription(
        id = id,
        name = a.name.orEmpty(),
        currency = currency,
        amountMin = amountMin,
        amountMax = a.amountMax.toDecimalOrNull()?.scaledTo(currency.decimals) ?: amountMin,
        date = parseLocalDate(a.date),
        endDate = endDate,
        repeatFrequency = a.repeatFreq.orEmpty(),
        skip = a.skip ?: 0,
        active = a.active ?: true,
        payDates = payDates.filter(::inPeriod),
        paidDates = a.paidDates.mapNotNull { paid ->
            val date = parseLocalDate(paid.date)?.takeIf(::inPeriod) ?: return@mapNotNull null
            PaidDate(
                transactionGroupId = paid.transactionGroupId.blankToNull(),
                transactionJournalId = paid.transactionJournalId.blankToNull(),
                date = date,
                amount = paid.amountIn(currency),
            )
        }.sortedBy { it.date.toEpochDay() },
        nextExpectedMatch = parseLocalDate(a.nextExpectedMatch)?.takeIf { inPeriod(it) && beforeEnd(it) }
            ?: payDates.firstOrNull { !it.isBefore(today) },
        notes = a.notes.blankToNull(),
        groupTitle = a.objectGroupTitle.blankToNull(),
        groupId = a.objectGroupId.blankToNull(),
        updatedOn = parseLocalDate(a.updatedAt),
    )
}

/** What was paid: the booked amount, or the foreign one when only that is in the [wanted] currency. */
private fun PaidDateDto.amountIn(wanted: Currency): Money? {
    fun money(amount: String?, currency: Currency?): Money? {
        val value = amount.toDecimalOrNull()?.abs()
        return if (value == null || currency == null) null else Money(value.scaledTo(currency.decimals), currency)
    }
    val booked = money(amount, currencyOf(currencyId, currencyCode, currencySymbol, currencyDecimalPlaces, null))
    val foreign = money(
        foreignAmount,
        currencyOf(foreignCurrencyId, foreignCurrencyCode, foreignCurrencySymbol, foreignCurrencyDecimalPlaces, null),
    )
    return if (booked?.currency?.code != wanted.code && foreign?.currency?.code == wanted.code) foreign else booked
}

internal fun Resource<TagAttributes>.toTag(): Tag = Tag(
    id = id,
    name = attributes.tag.orEmpty(),
    description = attributes.description.blankToNull(),
    date = parseLocalDate(attributes.date),
)

// ---------------------------------------------------------------------------------------------------------------
// Autocomplete
// ---------------------------------------------------------------------------------------------------------------

internal fun AutocompleteAccountDto.toAccountSuggestion(): AccountSuggestion? {
    val accountId = id.blankToNull() ?: return null
    val currency = currencyOf(
        accountCurrencyId,
        accountCurrencyCode,
        accountCurrencySymbol,
        accountCurrencyDecimalPlaces,
        accountCurrencyName,
    ) ?: currencyOf(currencyId, currencyCode, currencySymbol, currencyDecimalPlaces, currencyName)
    return AccountSuggestion(
        id = accountId,
        name = name.orEmpty(),
        nameWithBalance = nameWithBalance.blankToNull(),
        type = type.orEmpty(),
        currency = currency,
    )
}

/** Categories, budgets and tags: `{id, name}` (tags also carry `tag`). */
internal fun AutocompleteItemDto.toSuggestion(): Suggestion? {
    val text = (name.blankToNull() ?: tag.blankToNull()) ?: return null
    return Suggestion(id = id.blankToNull(), name = text)
}

/** Earlier transaction descriptions; the id is the transaction GROUP id (falls back to the journal id). */
internal fun AutocompleteItemDto.toDescriptionSuggestion(): Suggestion? {
    val text = (description.blankToNull() ?: name.blankToNull()) ?: return null
    return Suggestion(id = (transactionGroupId ?: id).blankToNull(), name = text)
}
