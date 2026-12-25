package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.data.demo.DemoSearch
import cz.vymak.lampyris.data.repository.ChartBuckets
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.MAX_LIMIT_PERIODS
import cz.vymak.lampyris.domain.ai.ChatTool
import cz.vymak.lampyris.domain.ai.ChatToolbox
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.leftToSpend
import cz.vymak.lampyris.ui.budgets.loadLeftSpending
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.subscriptions.nextOpenDate
import cz.vymak.lampyris.ui.subscriptions.openDates
import cz.vymak.lampyris.ui.subscriptions.paymentsAround
import cz.vymak.lampyris.ui.subscriptions.settlingRange
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * The chat's READ-ONLY tools over [repository] (server, offline data or demo, whatever the app uses). No tool writes.
 *
 * Data minimisation: results carry names, dates, amounts, currencies, types, categories, budgets and tags; never ids,
 * account numbers, IBANs or notes. Banks write account numbers into descriptions and into the names of the
 * counterparties they create, so every description and account name goes through [PrivacyMask.maskAccounts] ([safe]);
 * other numbers (variable symbols, order numbers) stay, the user may ask about them. Lists are capped ([MAX_LIST]);
 * transaction lists are pages of the repository.
 *
 * @param localSearch true in the demo and in the offline mode, whose search is the app's own. It would look for plain
 *   words in the notes too, so the query is narrowed to what a server does ([DemoSearch.inDescriptions]).
 */
class FireflyChatTools(
    private val repository: FireflyRepository,
    private val localSearch: Boolean = false,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ChatToolbox {

    override val tools: List<ChatTool> = buildList {
        add(
            ChatTool(
                name = LIST_ACCOUNTS,
                description = "Lists the user's accounts of one type with their CURRENT balance (today). asset = own " +
                    "bank accounts, cash, savings; liabilities = loans, debts, mortgages (balance usually negative); " +
                    "expense = shops and payees (balance = all-time total paid to them); revenue = payers such as the " +
                    "employer (all-time total received). Expense and revenue lists are capped to the largest ones.",
                parameters = objectSchema(required = listOf("type")) {
                    putJsonObject("type") {
                        put("type", "string")
                        enumOf("asset", "liabilities", "expense", "revenue")
                    }
                },
            ),
        )
        add(
            ChatTool(
                name = GET_SUMMARY,
                description = "Totals for a period: earned (income, positive), spent (expenses, negative), balance " +
                    "(earned + spent), subscriptions paid and still unpaid, left to spend from budgets (left_to_spend, " +
                    "only when the period is one whole calendar month), and the net worth at the end of the period. " +
                    "One entry per currency.",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = EXPENSES_BY_CATEGORY,
                description = "Expenses per category in a period, positive amounts, largest first (includes " +
                    "expenses without a category).",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = EXPENSES_BY_BUDGET,
                description = "Expenses per budget in a period, positive amounts, largest first (includes expenses " +
                    "without a budget).",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = INCOME_EXPENSE_HISTORY,
                description = "Income (earned) and expenses (spent) per day, week, month, quarter or year in a " +
                    "period, for trends and comparisons. Transfers are not counted. At most ${ChartBuckets.MAX_BUCKETS} " +
                    "steps in one call: split a longer period.",
                parameters = periodSchema(required = listOf("start", "end", "step")) {
                    putJsonObject("step") {
                        put("type", "string")
                        enumOf("day", "week", "month", "quarter", "year")
                    }
                },
            ),
        )
        add(
            ChatTool(
                name = LIST_BUDGETS,
                description = "Budgets with the amount spent in a period and their limits (budgeted amounts) " +
                    "overlapping it.",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = LIST_CATEGORIES,
                description = "Categories with the amounts spent and earned in a period.",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = LIST_TRANSACTIONS,
                description = "Transactions in a period, newest first, one page at a time (has_more tells whether " +
                    "there is another page). Amounts are positive; type gives the direction.",
                parameters = periodSchema(required = listOf("start", "end")) {
                    putJsonObject("type") {
                        put("type", "string")
                        enumOf("all", "withdrawal", "deposit", "transfer")
                        put("description", "Default all.")
                    }
                    pageProperty()
                },
            ),
        )
        add(
            ChatTool(
                name = SEARCH_TRANSACTIONS,
                description = (
                    if (localSearch) {
                        "Searches transactions, newest first, one page at a time. "
                    } else {
                        "Searches transactions with the Firefly III search syntax, newest first, one page at a time. "
                    }
                    ) + searchSyntax(),
                parameters = objectSchema(required = listOf("query")) {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "The search query, e.g. type:withdrawal description_contains:albert date_after:2026-01-01")
                    }
                    pageProperty()
                },
            ),
        )
        add(
            ChatTool(
                name = LIST_SUBSCRIPTIONS,
                description = "Subscriptions (expected recurring payments such as rent, phone, streaming) with their " +
                    "amount range, frequency, the pay dates of a period nobody has paid yet (expected_in_period), the paid " +
                    "dates inside it, payments made shortly before or after it for its pay dates " +
                    "(paid_outside_for_period), and the next expected date.",
                parameters = periodSchema(),
            ),
        )
        add(
            ChatTool(
                name = LIST_PIGGY_BANKS,
                description = "Piggy banks (savings goals) with the target amount, the amount saved so far, what is " +
                    "left to save and the target date.",
                parameters = objectSchema(),
            ),
        )
        add(
            ChatTool(
                name = LIST_TAGS,
                description = "Names of all tags (use them with tag_is: in the search).",
                parameters = objectSchema(),
            ),
        )
    }

    override suspend fun call(name: String, args: JsonObject): JsonObject = try {
        when (name) {
            LIST_ACCOUNTS -> listAccounts(args)
            GET_SUMMARY -> withPeriod(args) { start, end -> summary(start, end) }
            EXPENSES_BY_CATEGORY -> withPeriod(args) { start, end ->
                namedAmounts(repository.expensesByCategory(start, end))
            }
            EXPENSES_BY_BUDGET -> withPeriod(args) { start, end -> namedAmounts(repository.expensesByBudget(start, end)) }
            INCOME_EXPENSE_HISTORY -> withPeriod(args) { start, end -> history(start, end, args.string("step")) }
            LIST_BUDGETS -> withPeriod(args) { start, end -> budgets(start, end) }
            LIST_CATEGORIES -> withPeriod(args) { start, end -> categories(start, end) }
            LIST_TRANSACTIONS -> withPeriod(args) { start, end -> listTransactions(start, end, args) }
            SEARCH_TRANSACTIONS -> searchTransactions(args)
            LIST_SUBSCRIPTIONS -> withPeriod(args) { start, end -> subscriptions(start, end) }
            LIST_PIGGY_BANKS -> piggyBanks()
            LIST_TAGS -> tags()
            else -> error("Unknown tool $name.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ToolArgumentException) {
        error(e.message.orEmpty())
    } catch (e: FireflyException) {
        error(failureText(e))
    } catch (e: Exception) {
        error("Reading the data failed.")
    }

    /**
     * A fixed text per failure: exception messages are never passed on, because they can carry the server's address
     * (network errors name the host and port) or texts from the server.
     */
    private fun failureText(e: FireflyException): String = when (e) {
        is FireflyException.Network -> "The Firefly III server could not be reached (network error). Try again later."
        is FireflyException.Unauthorized -> "The Firefly III server refused the app's access token."
        is FireflyException.Forbidden -> "The Firefly III server does not allow this request."
        is FireflyException.NotFound -> "The requested data was not found."
        is FireflyException.Validation -> "The request was rejected; for a search, the query could not be parsed."
        is FireflyException.Server -> "The Firefly III server answered with an error (HTTP ${e.code})."
        is FireflyException.NotFireflyApi -> "The server did not answer as the Firefly III API (HTTP ${e.code})."
        is FireflyException.NotConfigured -> "The app is not connected to a Firefly III server."
        is FireflyException.LocalData -> "The data stored in the phone could not be read."
    }

    // ---- Tools ----

    private suspend fun listAccounts(args: JsonObject): JsonObject {
        val type = when (args.string("type")) {
            "asset" -> AccountListType.ASSET
            "liabilities", "liability" -> AccountListType.LIABILITIES
            "expense" -> AccountListType.EXPENSE
            "revenue" -> AccountListType.REVENUE
            else -> throw ToolArgumentException("type must be one of asset, liabilities, expense, revenue.")
        }
        val all = repository.accounts(type)
        val counterparties = type == AccountListType.EXPENSE || type == AccountListType.REVENUE
        val shown = if (counterparties) {
            all.sortedByDescending { it.balance.abs() }.take(MAX_LIST)
        } else {
            all.sortedWith(compareBy<Account> { !it.active }.thenBy { it.order ?: Int.MAX_VALUE }.thenBy { it.name })
        }
        return buildJsonObject {
            put("total_count", all.size)
            putJsonArray("accounts") {
                shown.forEach { account ->
                    addJsonObject {
                        put("name", safe(account.name))
                        account.role?.takeIf { it.isNotBlank() }?.let { put("role", it) }
                        account.liabilityType?.takeIf { it.isNotBlank() }?.let { put("liability_type", it) }
                        put("balance", account.balance.plain())
                        put("currency", account.currency.code)
                        put("active", account.active)
                        if (!counterparties) put("include_in_net_worth", account.includeInNetWorth)
                        account.lastActivity?.let { put("last_activity", it.toLocalDate().toString()) }
                    }
                }
            }
        }
    }

    private suspend fun summary(start: LocalDate, end: LocalDate): JsonObject {
        val month = Period(start, end).takeIf { it.isWholeMonth }
        val summary = repository.summary(start, end)
        // Of a year it would add up what months long over have left.
        val left = month?.let { leftToSpend(it) }
        return buildJsonObject {
            putMoney("earned", summary.earned)
            putMoney("spent", summary.spent)
            putMoney("balance", summary.balance)
            putMoney("subscriptions_paid", summary.billsPaid)
            putMoney("subscriptions_unpaid", summary.billsUnpaid)
            if (left != null) putMoney("left_to_spend", left)
            putMoney("net_worth", summary.netWorth)
        }
    }

    private suspend fun leftToSpend(month: Period): List<Money> {
        val today = today()
        val budgets = repository.budgets(month.start, month.end)
        return leftToSpend(budgets, month, AsOf(today, loadLeftSpending(repository, budgets, month, today)))
    }

    private suspend fun history(start: LocalDate, end: LocalDate, step: String?): JsonObject {
        val period = when (step) {
            "day" -> ChartPeriod.DAY
            "week" -> ChartPeriod.WEEK
            null, "month" -> ChartPeriod.MONTH
            "quarter" -> ChartPeriod.QUARTER
            "year" -> ChartPeriod.YEAR
            else -> throw ToolArgumentException("step must be one of day, week, month, quarter, year.")
        }
        // The repository would answer with coarser steps, and weekly sums would pass for days.
        val max = ChartBuckets.MAX_BUCKETS
        if (ChartBuckets.buckets(start, end, period, limit = max + 1).size > max) {
            throw ToolArgumentException(
                "More than $max steps of one ${step ?: "month"}: use a longer step, or several calls with a part of the " +
                    "period each.",
            )
        }
        val series = repository.incomeExpenseHistory(start, end, period)
        return buildJsonObject {
            putJsonArray("series") {
                series.forEach { line ->
                    addJsonObject {
                        put("label", line.label)
                        put("currency", line.currency.code)
                        putJsonArray("points") {
                            line.points.forEach { point ->
                                addJsonObject {
                                    put("from", point.date.toString())
                                    put("amount", point.value.plain())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun budgets(start: LocalDate, end: LocalDate): JsonObject {
        val budgets = repository.budgets(start, end, limitSpendingFrom = start)
        return buildJsonObject {
            put("total_count", budgets.size)
            if (budgets.any { budget -> budget.limits.any { it.spent == null } }) {
                put(
                    "limits_without_spent",
                    "More than $MAX_LIMIT_PERIODS different limit periods: ask for a shorter period to get what was spent " +
                        "against each limit.",
                )
            }
            putJsonArray("budgets") {
                budgets.take(MAX_LIST).forEach { budget ->
                    addJsonObject {
                        put("name", budget.name)
                        put("active", budget.active)
                        moneyArray("spent", budget.spent)
                        putJsonArray("limits") {
                            budget.limits.forEach { limit ->
                                addJsonObject {
                                    put("start", limit.start.toString())
                                    put("end", limit.end.toString())
                                    put("amount", limit.amount.plain())
                                    put("currency", limit.currency.code)
                                    limit.spent?.let { put("spent", it.plain()) }
                                }
                            }
                        }
                        budget.autoBudgetType?.takeIf { it.isNotBlank() }?.let { put("auto_budget", it) }
                    }
                }
            }
        }
    }

    private suspend fun categories(start: LocalDate, end: LocalDate): JsonObject {
        val categories = repository.categories(start, end)
        return buildJsonObject {
            put("total_count", categories.size)
            putJsonArray("categories") {
                categories.take(MAX_LIST).forEach { category ->
                    addJsonObject {
                        put("name", category.name)
                        moneyArray("spent", category.spent)
                        moneyArray("earned", category.earned)
                    }
                }
            }
        }
    }

    private suspend fun listTransactions(start: LocalDate, end: LocalDate, args: JsonObject): JsonObject {
        val type = when (args.string("type")) {
            null, "all" -> TransactionListType.ALL
            "withdrawal" -> TransactionListType.WITHDRAWAL
            "deposit" -> TransactionListType.DEPOSIT
            "transfer" -> TransactionListType.TRANSFER
            else -> throw ToolArgumentException("type must be one of all, withdrawal, deposit, transfer.")
        }
        return transactionPage(repository.transactions(args.page(), type, start, end))
    }

    private suspend fun searchTransactions(args: JsonObject): JsonObject {
        val query = args.string("query")?.trim().orEmpty()
        if (query.isEmpty()) throw ToolArgumentException("query must not be empty.")
        if (query.length > MAX_QUERY_LENGTH) throw ToolArgumentException("query is longer than $MAX_QUERY_LENGTH characters.")
        // Only the documented operators: others (notes_contains:, account_nr_is:, external_id: ...) would let the model
        // probe the notes and account numbers that the results leave out.
        val refused = OPERATOR.findAll(query).map { it.groupValues[1].lowercase() }.filter { it !in SEARCH_OPERATORS }
            .distinct().toList()
        if (refused.isNotEmpty()) {
            throw ToolArgumentException(
                "Operator not allowed: ${refused.joinToString()}. Allowed: ${SEARCH_OPERATORS.sorted().joinToString()}.",
            )
        }
        val sent = if (localSearch) DemoSearch.inDescriptions(query) else query
        return transactionPage(repository.searchTransactions(sent, args.page()))
    }

    private suspend fun subscriptions(start: LocalDate, end: LocalDate): JsonObject {
        // The same answer as the subscriptions screen gives: the rent for the 1st sent on the 30th is paid.
        val asked = Period(start, end)
        val now = today()
        val range = settlingRange(asked, now)
        val subscriptions = repository.subscriptions(range.start, range.end)
        return buildJsonObject {
            put("total_count", subscriptions.size)
            putJsonArray("subscriptions") {
                subscriptions.take(MAX_LIST).forEach { sub ->
                    addJsonObject {
                        put("name", sub.name)
                        put("amount_min", sub.amountMin.plain())
                        put("amount_max", sub.amountMax.plain())
                        put("currency", sub.currency.code)
                        put("repeat_frequency", sub.repeatFrequency)
                        if (sub.skip > 0) put("skip", sub.skip)
                        put("active", sub.active)
                        sub.endDate?.let { put("end_date", it.toString()) }
                        putJsonArray("expected_in_period") { sub.openDates(asked).forEach { add(it.toString()) } }
                        putJsonArray("paid_in_period") { sub.paidDates.filter { it.date in asked }.forEach { add(it.date.toString()) } }
                        sub.paymentsAround(asked).takeIf { it.isNotEmpty() }?.let { around ->
                            putJsonArray("paid_outside_for_period") { around.forEach { add(it.date.toString()) } }
                        }
                        sub.nextOpenDate(now)?.let { put("next_expected", it.toString()) }
                    }
                }
            }
        }
    }

    private suspend fun piggyBanks(): JsonObject {
        val piggyBanks = repository.piggyBanks()
        return buildJsonObject {
            put("total_count", piggyBanks.size)
            putJsonArray("piggy_banks") {
                piggyBanks.take(MAX_LIST).forEach { piggy ->
                    addJsonObject {
                        put("name", piggy.name)
                        put("currency", piggy.currency.code)
                        piggy.targetAmount?.let { put("target", it.plain()) }
                        put("saved", piggy.currentAmount.plain())
                        piggy.leftToSave?.let { put("left_to_save", it.plain()) }
                        piggy.targetDate?.let { put("target_date", it.toString()) }
                        put("active", piggy.active)
                        putJsonArray("accounts") { piggy.accounts.forEach { add(safe(it.accountName)) } }
                    }
                }
            }
        }
    }

    private suspend fun tags(): JsonObject {
        val tags = repository.tags()
        return buildJsonObject {
            put("total_count", tags.size)
            putJsonArray("tags") { tags.take(MAX_TAGS).forEach { add(it.name) } }
        }
    }

    // ---- Results ----

    private fun transactionPage(page: Page<TransactionGroup>): JsonObject = buildJsonObject {
        put("page", page.currentPage)
        put("total_pages", page.totalPages)
        put("has_more", page.hasMore)
        putJsonArray("transactions") {
            page.items.forEach { group ->
                group.splits.forEach { split ->
                    addJsonObject {
                        put("date", split.date.toLocalDate().toString())
                        put("type", split.type.apiValue.ifEmpty { "other" })
                        put("description", safe(split.description))
                        if (group.isSplit) group.title?.takeIf { it.isNotBlank() }?.let { put("split_of", safe(it)) }
                        put("amount", split.amount.plain())
                        put("currency", split.currency.code)
                        val foreignAmount = split.foreignAmount
                        val foreignCurrency = split.foreignCurrency
                        if (foreignAmount != null && foreignCurrency != null) {
                            put("foreign_amount", foreignAmount.plain())
                            put("foreign_currency", foreignCurrency.code)
                        }
                        split.sourceName?.let { put("from", safe(it)) }
                        split.destinationName?.let { put("to", safe(it)) }
                        split.categoryName?.let { put("category", it) }
                        split.budgetName?.let { put("budget", it) }
                        if (split.tags.isNotEmpty()) putJsonArray("tags") { split.tags.forEach { add(it) } }
                    }
                }
            }
        }
    }

    /** A description or an account name as it may leave the device: without IBANs and account numbers. */
    private fun safe(text: String): String = PrivacyMask.maskAccounts(text)

    /** The largest [MAX_LIST] of [items]; the rest is told as its number and sums, so that totals can still be right. */
    private fun namedAmounts(items: List<NamedAmount>): JsonObject = buildJsonObject {
        put("total_count", items.size)
        val rest = items.drop(MAX_LIST).groupBy { it.currency.code }.map { (_, same) ->
            Money(same.fold(BigDecimal.ZERO) { sum, item -> sum + item.amount }, same.first().currency)
        }
        if (rest.isNotEmpty()) moneyArray("sum_of_items_not_listed", rest)
        putJsonArray("items") {
            items.take(MAX_LIST).forEach { item ->
                addJsonObject {
                    put("name", item.name)
                    put("amount", item.amount.plain())
                    put("currency", item.currency.code)
                }
            }
        }
    }

    private fun JsonObjectBuilder.putMoney(key: String, values: List<Money>) = moneyArray(key, values)

    private fun JsonObjectBuilder.moneyArray(key: String, values: List<Money>) {
        putJsonArray(key) { values.forEach { addMoney(it) } }
    }

    private fun JsonArrayBuilder.addMoney(money: Money) {
        addJsonObject {
            put("amount", money.amount.plain())
            put("currency", money.currency.code)
        }
    }

    private fun error(message: String): JsonObject = buildJsonObject { put("error", message) }

    // ---- Arguments ----

    private class ToolArgumentException(message: String) : Exception(message)

    private suspend fun withPeriod(args: JsonObject, block: suspend (LocalDate, LocalDate) -> JsonObject): JsonObject {
        val start = args.date("start")
        val end = args.date("end")
        if (end.isBefore(start)) throw ToolArgumentException("end is before start.")
        if (start.plusYears(MAX_YEARS).isBefore(end)) throw ToolArgumentException("The period is longer than $MAX_YEARS years.")
        return block(start, end)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()

    private fun JsonObject.date(key: String): LocalDate {
        val value = string(key) ?: throw ToolArgumentException("$key is missing (YYYY-MM-DD).")
        return try {
            LocalDate.parse(value.take(10))
        } catch (e: DateTimeParseException) {
            throw ToolArgumentException("$key is not a date YYYY-MM-DD: $value")
        }
    }

    private fun JsonObject.page(): Int {
        val primitive = this["page"] as? JsonPrimitive ?: return 1
        val page = primitive.intOrNull ?: primitive.contentOrNull?.toDoubleOrNull()?.toInt()
            ?: throw ToolArgumentException("page must be a number.")
        if (page !in 1..MAX_PAGE) throw ToolArgumentException("page must be between 1 and $MAX_PAGE.")
        return page
    }

    private fun BigDecimal.plain(): String = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()

    private fun searchSyntax(): String {
        return "Plain words search the description; use \"quoted phrases\" for spaces. All terms must match " +
            "(AND, there is no OR). Operators: type:withdrawal|deposit|transfer, amount_more:100, amount_less:100, " +
            "amount_is:100, category_is:\"Name\", category_contains:text, budget_is:\"Name\", tag_is:\"Name\", " +
            "description_contains:text, date_after:YYYY-MM-DD, date_before:YYYY-MM-DD, date_on:YYYY-MM-DD (dates " +
            "inclusive). Also: source_account_is:\"Name\", destination_account_is:\"Name\", account_contains:text, " +
            "has_no_category:true, has_no_budget:true, has_any_tag:true, currency_is:EUR; a leading - negates " +
            "a term (-category_is:Rent)."
    }

    companion object {
        const val LIST_ACCOUNTS = "list_accounts"
        const val GET_SUMMARY = "get_summary"
        const val EXPENSES_BY_CATEGORY = "get_expenses_by_category"
        const val EXPENSES_BY_BUDGET = "get_expenses_by_budget"
        const val INCOME_EXPENSE_HISTORY = "get_income_expense_history"
        const val LIST_BUDGETS = "list_budgets"
        const val LIST_CATEGORIES = "list_categories"
        const val LIST_TRANSACTIONS = "list_transactions"
        const val SEARCH_TRANSACTIONS = "search_transactions"
        const val LIST_SUBSCRIPTIONS = "list_subscriptions"
        const val LIST_PIGGY_BANKS = "list_piggy_banks"
        const val LIST_TAGS = "list_tags"

        private const val MAX_LIST = 100
        private const val MAX_TAGS = 300
        private const val MAX_PAGE = 100
        private const val MAX_QUERY_LENGTH = 500
        private const val MAX_YEARS = 20L

        /**
         * A word followed by ':' anywhere a Firefly III operator could start (the server matches operator names
         * case-insensitively, at the start of a term, after "-" or "("). Broader than the server on purpose: a quoted
         * phrase with a colon is refused too, which only costs the model one more try.
         */
        private val OPERATOR = Regex("(?<![A-Za-z0-9_])([A-Za-z_][A-Za-z0-9_]*):")

        /**
         * The operators [searchSyntax] describes (`type` is the server's alias of `transaction_type`): names only, never
         * numbers or notes. The search of the offline mode must know all of them.
         */
        internal val SEARCH_OPERATORS = setOf(
            "type", "transaction_type", "amount_more", "amount_less", "amount_is", "category_is", "category_contains",
            "budget_is", "tag_is", "description_contains", "date_after", "date_before", "date_on",
            "source_account_is", "destination_account_is", "account_contains", "has_no_category", "has_no_budget",
            "has_any_tag", "currency_is",
        )

        private fun objectSchema(
            required: List<String> = emptyList(),
            properties: JsonObjectBuilder.() -> Unit = {},
        ): JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties", properties)
            if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
        }

        private fun periodSchema(
            required: List<String> = listOf("start", "end"),
            more: JsonObjectBuilder.() -> Unit = {},
        ): JsonObject = objectSchema(required) {
            putJsonObject("start") {
                put("type", "string")
                put("description", "First day of the period, YYYY-MM-DD.")
            }
            putJsonObject("end") {
                put("type", "string")
                put("description", "Last day of the period (inclusive), YYYY-MM-DD.")
            }
            more()
        }

        private fun JsonObjectBuilder.pageProperty() {
            putJsonObject("page") {
                put("type", "integer")
                put("description", "Page number, starting at 1 (default 1).")
            }
        }

        private fun JsonObjectBuilder.enumOf(vararg values: String) {
            putJsonArray("enum") { values.forEach { add(it) } }
        }
    }
}
