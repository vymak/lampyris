package cz.vymak.lampyris.integration

import cz.vymak.lampyris.data.extras.DemoExtrasRepository
import cz.vymak.lampyris.data.extras.RemoteExtrasRepository
import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.LocalManagementRepository
import cz.vymak.lampyris.data.local.MemoryStore
import cz.vymak.lampyris.data.repository.RemoteFireflyRepository
import cz.vymak.lampyris.data.repository.RemoteManagementRepository
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.ExtrasRepository
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.ChartPeriod
import cz.vymak.lampyris.domain.model.ChartSeries
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.NamedAmount
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.model.mergePage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * The offline mode must do what a server does: the same steps run against the TEST user of a real Firefly III server and
 * against an empty offline ledger, and everything the screens read is compared afterwards. Guarded like
 * [LiveServerWriteTest]. The test user must have nothing but accounts of its own; everything new is deleted at the end.
 * Run it with the time zone of the server.
 *
 * Left out on purpose, because there the offline mode does not copy the server (seen on v6.7.23):
 * - a foreign amount counts twice in the server's figures by category and budget, once in each currency;
 * - pay dates after the end of a subscription, and the name of a deleted subscription, which stays on its payments;
 * - deleting an account leaves the other splits of its transactions on the server, in balances but in no list;
 * - the server's preview of a recurrence with skipped periods is not what its cron job makes; the ledger follows the job;
 * - automatic budgets for half a year begin today on the server and with the half-year in the ledger;
 * - rules: names in another case make a new category on the server, a converted transaction keeps a budget it cannot have,
 *   and an account in another currency takes the same number;
 * - search: amounts of transfers between currencies, relative dates with a minus sign, and colons in a value.
 *
 * Run: FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerParityTest*'
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class LiveServerParityTest {

    /** One of the two implementations; [ids] are its ids of the objects both sides have. */
    private class Side(val label: String, val repo: FireflyRepository, val mgmt: ManagementRepository, val extras: ExtrasRepository) {
        val ids = HashMap<String, String>()
        operator fun get(key: String): String = ids[key] ?: error("$label has no $key")
    }

    private lateinit var server: Side
    private lateinit var local: Side
    private val sides get() = listOf(server, local)
    private val zone: ZoneId = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now()
    private val month: LocalDate = today.withDayOfMonth(1)
    private lateinit var directory: File
    private val differences = LinkedHashSet<String>()
    private var baseline: Baseline? = null

    private class Baseline(val accounts: Set<String>, val names: Set<String>)

    @BeforeAll
    fun setUp() = runBlocking<Unit> {
        val credentials = LiveServer.testCredentials()
        val settings = LiveServer.FixedSettings(credentials)
        server = Side(
            "server",
            RemoteFireflyRepository(settings, enableHttpLogging = false),
            RemoteManagementRepository(settings, enableHttpLogging = false),
            RemoteExtrasRepository(settings, enableHttpLogging = false),
        )
        // Everything the test user has besides accounts is deleted at the end, so there must be nothing.
        check(
            all { server.repo.transactions(it) }.isEmpty() && server.repo.budgets(month, today).isEmpty() &&
                server.repo.categories(month, today).isEmpty() && server.repo.tags().isEmpty() && server.repo.piggyBanks().isEmpty() &&
                server.repo.subscriptions(month, today).isEmpty() && server.mgmt.ruleGroups().isEmpty() &&
                server.mgmt.recurrences().isEmpty() && server.mgmt.objectGroups().isEmpty(),
        ) { "The test user has data of its own besides accounts, the comparison would delete it." }
        directory = File.createTempFile("lampyris-parity", "").apply { delete(); mkdirs() }
        val repository = LocalFireflyRepository(MemoryStore(), LocalFiles(File(directory, "files")))
        repository.create("CZK")
        local = Side("local", repository, LocalManagementRepository(repository), DemoExtrasRepository(repository))

        // What the test user has already, the offline ledger gets too.
        val present = server.repo.accounts(AccountListType.ALL)
        baseline = Baseline(present.mapTo(HashSet()) { it.id }, present.mapTo(HashSet()) { it.name })
        for (account in present.filter { it.type == AccountType.ASSET }) {
            // A server says "false" for an account it has no answer for, but counts it.
            local.mgmt.createAccount(server.mgmt.accountDraft(account.id).copy(includeInNetWorth = true))
        }
        fill()
    }

    @AfterAll
    fun tearDown() = runBlocking<Unit> {
        val kept = baseline ?: return@runBlocking
        suspend fun quietly(what: String, action: suspend () -> Unit) = try {
            action()
        } catch (_: FireflyException.NotFound) {
        } catch (e: Exception) {
            println("Cleanup of $what failed: ${e.javaClass.simpleName}: ${e.message}")
        }
        val wide = LocalDate.of(1900, 1, 1) to LocalDate.of(2100, 12, 31)
        server.mgmt.recurrences().forEach { quietly("recurrence") { server.mgmt.deleteRecurrence(it.id) } }
        server.mgmt.ruleGroups().forEach { quietly("rule group") { server.mgmt.deleteRuleGroup(it.id) } }
        server.repo.piggyBanks().forEach { quietly("piggy bank") { server.mgmt.deletePiggyBank(it.id) } }
        server.repo.subscriptions(month, today).forEach { quietly("subscription") { server.mgmt.deleteSubscription(it.id) } }
        all { server.repo.transactions(it, start = wide.first, end = wide.second) }
            .forEach { quietly("transaction") { server.repo.deleteTransaction(it.id) } }
        server.repo.budgets(month, today).forEach { quietly("budget") { server.mgmt.deleteBudget(it.id) } }
        server.repo.categories(month, today).forEach { quietly("category") { server.mgmt.deleteCategory(it.id) } }
        server.repo.tags().forEach { quietly("tag") { server.mgmt.deleteTag(it.id) } }
        server.mgmt.objectGroups().forEach { quietly("object group") { server.mgmt.deleteObjectGroup(it.id) } }
        server.repo.accounts(AccountListType.ALL)
            .filter { it.id !in kept.accounts && it.type in OWN_TYPES }
            .forEach { quietly("account ${it.name}") { server.mgmt.deleteAccount(it.id) } }
        directory.deleteRecursively()
    }

    // --------------------------------------------------------------------------------------------- comparing

    /** Does [action] on both sides; its result, or the kind of its failure, must be the same. */
    private suspend fun both(what: String, action: suspend Side.() -> Any?) {
        val results = sides.map { side ->
            try {
                when (val value = side.action()) {
                    is List<*> -> value.map { it.toString() }
                    Unit -> listOf("done")
                    else -> listOf(value.toString())
                }
            } catch (e: FireflyException.Validation) {
                // The server names both fields of an account, and a piggy bank's amount by another name.
                val fields = e.fieldErrors.keys.map { it.substringAfterLast('.').removePrefix("current_").replace("_name", "_id") }
                listOf("REFUSED ${fields.toSortedSet()}")
            } catch (e: FireflyException.LocalData) {
                listOf("FAILED ${e.reason}")
            } catch (e: FireflyException) {
                listOf("FAILED ${e.javaClass.simpleName}")
            }
        }
        compare(what, results[0].map { it.common() }.sortedIfTitles(), results[1].map { it.common() }.sortedIfTitles())
    }

    /** Names the server gives in English and the app in the user's language. */
    private fun String.common(): String = replace("(hotovost)", "Cash account")
        .replace(Regex("Initial balance (?:account of|for) \"?([^\"|(]+?)\"?(?= \\(|\\||$)"), "Opening $1")
        .replace("Počáteční zůstatek účtu ", "Opening ")
        .replace(Regex("(?:Created from recurring transaction|Vytvořeno z opakované transakce) [\"„](.*?)[\"“] \\(#\\d+\\)"), "Made by $1")

    private fun List<String>.sortedIfTitles() = if (none { '|' in it || '=' in it }) sorted() else this

    private fun compare(what: String, expected: List<String>, actual: List<String>) {
        if (expected == actual) return
        val missing = expected.toMutableList().also { rest -> actual.forEach { rest.remove(it) } }
        val extra = actual.toMutableList().also { rest -> expected.forEach { rest.remove(it) } }
        differences += if (missing.isEmpty() && extra.isEmpty()) {
            "[$what] order\n    server: ${expected.take(12)}\n    local:  ${actual.take(12)}"
        } else {
            "[$what]" + missing.take(12).joinToString("") { "\n    server: $it" } + extra.take(12).joinToString("") { "\n    local:  $it" }
        }
    }

    private fun report() {
        val found = differences.toList()
        differences.clear()
        val text = found.joinToString("\n")
        println("${found.size} differences\n$text")
        assertTrue(found.isEmpty(), "${found.size} differences between the server and the offline mode:\n$text")
    }

    /** The next date of a subscription counts only inside the period: beyond it the server looks from its end, the ledger from today. */
    private fun LocalDate?.within(start: LocalDate, end: LocalDate, active: Boolean = true): LocalDate? =
        takeIf { active && it != null && !it.isBefore(start) && !it.isAfter(end) }

    private fun BigDecimal?.text(): String = this?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: "-"
    private fun List<Money>.text(): String =
        filter { it.amount.signum() != 0 }.map { "${it.amount.text()} ${it.currency.code}" }.sorted().toString()
    private fun NamedAmount.text() = "$name ${amount.text()} ${currency.code}"
    private fun ChartSeries.text() = "$label ${currency.code} " + points.joinToString { "${it.date}=${it.value.text()}" }
    private fun ChartSeries.isZero() = points.all { it.value.signum() == 0 }

    private fun TransactionGroup.lines(): List<String> = splits.sortedBy { it.description }.map { s ->
        listOf(
            title.takeIf { isSplit }, s.description, s.type,
            s.date.atZoneSameInstant(zone).toLocalDateTime().let {
                // The time is that of the request.
                if (s.type == TransactionType.OPENING_BALANCE || s.tags == listOf("opak")) it.toLocalDate() else it
            },
            s.amount.text(), s.currency.code,
            s.foreignAmount.text(), s.foreignCurrency?.code, "${s.sourceName} (${s.sourceType})", "${s.destinationName} (${s.destinationType})",
            s.categoryName, s.budgetName, s.subscriptionName, s.tags.sorted(), s.notes, s.reconciled, s.externalId, s.hasAttachments,
        ).joinToString("|")
    }

    private suspend fun all(load: suspend (page: Int) -> Page<TransactionGroup>): List<TransactionGroup> {
        var items = emptyList<TransactionGroup>()
        var page = 1
        while (true) {
            val next = load(page)
            items = items.mergePage(next.items)
            if (!next.hasMore) return items
            page++
        }
    }

    private suspend fun lines(load: suspend (page: Int) -> Page<TransactionGroup>): List<String> = all(load).flatMap { it.lines() }

    private suspend fun titles(load: suspend (page: Int) -> Page<TransactionGroup>): List<String> =
        all(load).flatMap { group -> group.splits.map { it.description } }.sorted()

    /** Everything the screens read, compared for several periods. */
    private suspend fun compareEverything(step: String) {
        val periods = listOf(
            "this month" to (month to month.plusMonths(1).minusDays(1)),
            "last month" to (month.minusMonths(1) to month.minusDays(1)),
            "year" to (today.withDayOfYear(1) to today.withDayOfYear(1).plusYears(1).minusDays(1)),
            "odd" to (today.minusDays(47) to today.minusDays(9)),
        )
        for (type in listOf(AccountListType.ASSET, AccountListType.EXPENSE, AccountListType.REVENUE, AccountListType.LIABILITIES)) {
            both("$step: accounts $type") {
                repo.accounts(type).map { a ->
                    listOf(
                        a.name, a.type, a.role, a.currency.code, a.balance.text(), a.active,
                        a.includeInNetWorth || a.type != AccountType.ASSET || a.name in checkNotNull(baseline).names, a.virtualBalance.text(),
                        a.liabilityType, a.liabilityDirection, a.groupTitle, a.iban, a.accountNumber, a.notes,
                    ).joinToString("|")
                }.sorted()
            }
        }
        both("$step: all transactions") { lines { repo.transactions(it) } }
        for (type in listOf(TransactionListType.WITHDRAWAL, TransactionListType.DEPOSIT, TransactionListType.TRANSFER)) {
            both("$step: $type") { titles { repo.transactions(it, type) } }
        }
        for ((name, period) in periods) {
            val (start, end) = period
            both("$step: summary, $name") {
                val s = repo.summary(start, end)
                listOf(
                    "spent ${s.spent.text()}", "earned ${s.earned.text()}", "balance ${s.balance.text()}", "paid ${s.billsPaid.text()}",
                    "unpaid ${s.billsUnpaid.text()}", "left ${s.leftToSpend.text()}", "net ${s.netWorth.text()}",
                )
            }
            both("$step: list, $name") { titles { repo.transactions(it, start = start, end = end) } }
            both("$step: by category, $name") { repo.expensesByCategory(start, end).map { it.text() }.sorted() }
            both("$step: without a category, $name") { repo.withoutCategory(start, end).let { "spent ${it.spent.text()} earned ${it.earned.text()}" }.let(::listOf) }
            both("$step: by budget, $name") { repo.expensesByBudget(start, end).map { it.text() }.sorted() }
            both("$step: by counterparty, $name") { extras.expensesByCounterparty(start, end).map { it.text() }.sorted() }
            both("$step: by tag, $name") { extras.expensesByTag(start, end).map { it.text() }.sorted() }
            both("$step: income, $name") { extras.incomeByRevenue(start, end).map { it.text() }.sorted() }
            both("$step: budgets, $name") {
                // As the app asks where it shows what was spent against limits: what a server holds lacks their last day.
                repo.budgets(start, end, limitSpendingFrom = start).map { b ->
                    "${b.name}|${b.active}|${b.spent.text()}|${b.autoBudgetType}|${b.autoBudgetAmount.text()}|${b.autoBudgetPeriod}|${b.notes}|" +
                        b.limits.sortedBy { it.start }.map { "${it.start}..${it.end} ${it.amount.text()} ${it.currency.code} spent ${it.spent.text()}" }
                }
            }
            both("$step: categories, $name") {
                repo.categories(start, end).map { "${it.name}|${it.spent.text()}|${it.earned.text()}|${it.notes}|${it.groupTitle}" }.sorted()
            }
            both("$step: subscriptions, $name") {
                repo.subscriptions(start, end).map { s ->
                    "${s.name}|${s.amountMin.text()}-${s.amountMax.text()} ${s.currency.code}|${s.date}|${s.endDate}|${s.repeatFrequency}|${s.skip}|" +
                        "${s.active}|pay ${s.payDates}|paid ${s.paidDates.map { it.date }.sorted()}|next ${s.nextExpectedMatch.within(start, end, s.active)}|${s.groupTitle}"
                }.sorted()
            }
        }
        for ((name, start, period) in listOf(
            Triple("month by days", month, ChartPeriod.DAY),
            Triple("quarter by weeks", today.minusDays(90), ChartPeriod.WEEK),
            Triple("year by months", today.minusDays(380), ChartPeriod.MONTH),
        )) {
            both("$step: balances, $name") { repo.accountBalanceHistory(start, today, period).map { it.text() }.sorted() }
            both("$step: income and expenses, $name") {
                repo.incomeExpenseHistory(start, today, period).filterNot { it.isZero() }.map { it.text() }.sorted()
            }
        }
        for (key in listOf("checking", "euro", "card", "loan", "owed", "shop").filter { it in server.ids && it in local.ids }) {
            both("$step: transactions of $key") { lines { repo.accountTransactions(get(key), it) } }
            both("$step: balance history of $key") {
                repo.accountBalanceHistory(today.minusDays(60), today, ChartPeriod.WEEK, listOf(get(key))).map { it.text() }
            }
        }
        both("$step: piggy banks") {
            repo.piggyBanks().map { p ->
                "${p.name}|${p.currency.code}|${p.targetAmount.text()}|${p.currentAmount.text()}|${p.leftToSave.text()}|${p.percentage?.toInt()}|" +
                    "${p.startDate}|${p.targetDate}|${p.accounts.map { "${it.accountName} ${it.currentAmount.text()}" }.sorted()}|${p.groupTitle}|${p.notes}"
            }.sorted()
        }
        both("$step: tags") { repo.tags().map { "${it.name}|${it.description}|${it.date}" }.sorted() }
        both("$step: groups") { mgmt.objectGroups().map { "${it.title}" }.sorted() }
    }

    // --------------------------------------------------------------------------------------------- the same data

    private fun at(daysAgo: Long, hour: Int = 5, minute: Int = 0) =
        today.minusDays(daysAgo).atTime(LocalTime.of(hour, minute)).atZone(zone).toOffsetDateTime()

    private suspend fun account(key: String, draft: AccountDraft) =
        both("create account ${draft.name}") { ids[key] = mgmt.createAccount(draft).id }

    private suspend fun transaction(key: String, draft: Side.() -> TransactionDraft) =
        both("create $key") { repo.createTransaction(draft()).also { ids[key] = it.id }.lines() }

    private fun Side.one(
        type: TransactionType,
        text: String,
        amount: String,
        daysAgo: Long,
        from: String? = null,
        to: String? = null,
        fromName: String? = null,
        toName: String? = null,
        rules: Boolean = false,
        change: SplitDraft.() -> SplitDraft = { this },
    ) = TransactionDraft(type = type, splits = listOf(split(text, amount, daysAgo, from, to, fromName, toName).change()), applyRules = rules)

    private fun Side.split(
        text: String, amount: String, daysAgo: Long, from: String? = null, to: String? = null, fromName: String? = null, toName: String? = null,
    ) = SplitDraft(
        date = at(daysAgo), amount = BigDecimal(amount), description = text, sourceId = from?.let { get(it) }, sourceName = fromName,
        destinationId = to?.let { get(it) }, destinationName = toName,
    )

    private suspend fun fill() {
        val opened = today.minusDays(400)
        fun asset(name: String, opening: String?, role: AccountRole = AccountRole.DEFAULT, currency: String = "CZK") = AccountDraft(
            name = name, type = AccountType.ASSET, role = role, currencyCode = currency,
            openingBalance = opening?.let(::BigDecimal), openingBalanceDate = opening?.let { opened },
        )
        account("checking", asset("Běžný účet", "10000").copy(iban = "CZ6508000000192000145399", accountNumber = "19-2000145399/0800", notes = "hlavní"))
        account("savings", asset("Spořicí účet", "50000", AccountRole.SAVING).copy(groupTitle = "Rezerva"))
        account("euro", asset("Eurový účet", "500", currency = "EUR"))
        account(
            "card",
            asset("Kreditní karta", "-3000", AccountRole.CREDIT_CARD).copy(virtualBalance = BigDecimal("20000"), monthlyPaymentDate = today.minusDays(400)),
        )
        account("wallet", asset("Peněženka", null, AccountRole.CASH_WALLET))
        account("hidden", asset("Mimo jmění", "777").copy(includeInNetWorth = false))
        account("late", asset("Pozdní", "1234.56").copy(openingBalanceDate = today.minusDays(5)))
        account("old", asset("Starý účet", "42"))
        fun liability(name: String, type: LiabilityType, direction: LiabilityDirection, opening: String) = AccountDraft(
            name = name, type = AccountType.LIABILITY, currencyCode = "CZK", liabilityType = type, liabilityDirection = direction,
            openingBalance = BigDecimal(opening), openingBalanceDate = opened, interest = BigDecimal("4.5"), interestPeriod = InterestPeriod.YEARLY,
        )
        account("loan", liability("Půjčka na auto", LiabilityType.LOAN, LiabilityDirection.DEBIT, "100000"))
        account("owed", liability("Dluží mi Petr", LiabilityType.DEBT, LiabilityDirection.CREDIT, "8000"))
        account("mortgage", liability("Hypotéka", LiabilityType.MORTGAGE, LiabilityDirection.DEBIT, "2500000"))
        account("shop", AccountDraft(name = "Obchod U Lípy", type = AccountType.EXPENSE, iban = "DE89370400440532013000", notes = "potraviny"))
        account("employer", AccountDraft(name = "Zaměstnavatel", type = AccountType.REVENUE))

        both("budgets") {
            ids["food"] = mgmt.createBudget(BudgetDraft("Jídlo", notes = "pozn")).id
            ids["fun"] = mgmt.createBudget(BudgetDraft("Zábava")).id
            ids["unused"] = mgmt.createBudget(BudgetDraft("Nevyužitý", active = false)).id
            mgmt.setBudgetLimit(get("food"), month, month.plusMonths(1).minusDays(1), BigDecimal("5000"))
            mgmt.setBudgetLimit(get("food"), month.minusMonths(1), month.minusDays(1), BigDecimal("4000"))
            mgmt.setBudgetLimit(get("fun"), month, month.plusMonths(1).minusDays(1), BigDecimal("50"), "EUR")
            Unit
        }
        both("categories") {
            ids["groceries"] = mgmt.createCategory(CategoryDraft("Potraviny", notes = "jen jídlo", groupTitle = "Domácnost")).id
            ids["transport"] = mgmt.createCategory(CategoryDraft("Doprava")).id
        }
        both("tag") { ids["trip"] = mgmt.createTag(TagDraft("dovolená", "léto", today.minusDays(100))).id }
        both("subscriptions") {
            fun draft(name: String, amount: String, daysAgo: Long, frequency: RepeatFrequency, skip: Int = 0) =
                SubscriptionDraft(name, BigDecimal(amount), BigDecimal(amount).add(BigDecimal.TEN), today.minusDays(daysAgo), frequency, skip)
            ids["netflix"] = mgmt.createSubscription(draft("Netflix", "239", 300, RepeatFrequency.MONTHLY)).id
            ids["insurance"] = mgmt.createSubscription(draft("Pojištění", "3600", 200, RepeatFrequency.HALF_YEAR).copy(groupTitle = "Domácnost")).id
            ids["weekly"] = mgmt.createSubscription(draft("Týdenní", "50", 31, RepeatFrequency.WEEKLY, 1)).id
            ids["ended"] = mgmt.createSubscription(draft("Skončené", "99", 250, RepeatFrequency.MONTHLY).copy(active = false)).id
        }

        val w = TransactionType.WITHDRAWAL
        val d = TransactionType.DEPOSIT
        val t = TransactionType.TRANSFER
        transaction("t1") { one(w, "Nákup rohlíky", "123.45", 0, "checking", toName = "Obchod U Lípy") { copy(categoryName = "Potraviny", budgetId = get("food"), tags = listOf("jídlo", "dovolená"), notes = "Poznámka k nákupu") } }
        transaction("t2") { one(w, "Netflix", "239", 3, "checking", toName = "Netflix.com") { copy(subscriptionId = get("netflix"), budgetId = get("fun"), categoryName = "Předplatné") } }
        transaction("t3") { one(w, "Netflix", "245", 34, "card", toName = "Netflix.com") { copy(subscriptionId = get("netflix"), categoryName = "Předplatné") } }
        transaction("t4") { one(w, "Bankomat", "2000", 8, "checking", to = "shop") { copy(destinationId = null) } }
        transaction("t5") { one(t, "Výběr do peněženky", "1500", 9, "checking", "wallet") }
        transaction("t6") { one(d, "Výplata", "45000", 12, fromName = "Zaměstnavatel", to = "checking") { copy(categoryName = "Příjem", externalId = "VS-2026/12") } }
        transaction("t7") { one(d, "Výplata", "44000", 42, from = "employer", to = "checking") { copy(categoryName = "Příjem") } }
        transaction("t8") { one(t, "Na spoření", "5000", 11, "checking", "savings") { copy(categoryName = "Spoření") } }
        transaction("t9") { one(t, "Směna eur", "2500", 15, "checking", "euro") { copy(foreignAmount = BigDecimal("100"), foreignCurrencyCode = "EUR") } }
        transaction("t10") { one(t, "Zpět na koruny", "50", 14, "euro", "checking") { copy(foreignAmount = BigDecimal("1200"), foreignCurrencyCode = "CZK") } }
        transaction("t11") { one(w, "Hotel", "80.5", 20, "euro", toName = "Hotel Wien") { copy(categoryName = "Cestování", tags = listOf("dovolená"), budgetId = get("fun")) } }
        transaction("t12") { one(w, "Oběd v zahraničí", "310", 380, "card", toName = "Gasthaus") { copy(foreignAmount = BigDecimal("12.40"), foreignCurrencyCode = "EUR", categoryName = "Cestování", budgetId = get("food")) } }
        transaction("t13") { one(w, "Splátka auta", "3000", 6, "checking", "loan") { copy(categoryName = "Splátky") } }
        transaction("t14") { one(w, "Splátka hypotéky", "12000", 36, "checking", "mortgage") }
        transaction("t15") { one(d, "Další půjčka", "7000", 25, "loan", "checking") }
        transaction("t16") { one(d, "Petr vrátil", "1000", 18, "owed", "checking") }
        transaction("t17") { one(w, "Půjčil jsem Petrovi", "500", 28, "checking", "owed") }
        transaction("t18") {
            TransactionDraft(
                type = w, groupTitle = "Velký nákup", applyRules = false,
                splits = listOf(
                    split("Jídlo z nákupu", "800", 5, "checking", toName = "Obchod U Lípy").copy(categoryName = "Potraviny", budgetId = get("food")),
                    split("Drogerie", "240.90", 5, "checking", toName = "Obchod U Lípy").copy(categoryName = "Drogerie", tags = listOf("domácnost")),
                    split("Hračka", "199", 5, "checking", toName = "Obchod U Lípy").copy(notes = "dárek"),
                ),
            )
        }
        transaction("t19") {
            TransactionDraft(
                type = d, groupTitle = "Příjmy", applyRules = false,
                splits = listOf(split("Úroky", "12.34", 2, to = "savings", fromName = "Banka"), split("Bonus", "300", 2, to = "savings", fromName = "Zaměstnavatel")),
            )
        }
        transaction("t20") { one(w, "Minulý rok", "999.99", 370, "checking", toName = "Starý obchod") { copy(categoryName = "Potraviny") } }
        transaction("t21") { one(w, "Budoucí platba", "111", -4, "checking", toName = "Obchod U Lípy") { copy(categoryName = "Potraviny", budgetId = get("food")) } }
        transaction("t22") { one(w, "Z hotovosti", "60", 1, "wallet") { copy(reconciled = true) } }
        transaction("t23") { one(w, "Mimo jmění platba", "77", 7, "hidden", toName = "Obchod U Lípy") }
        transaction("t24") { one(w, "Ze starého účtu", "2", 60, "old", toName = "Obchod U Lípy") }
        transaction("t25") { one(w, "Splátka karty", "3000", 4, "checking", "card") { this }.copy(type = t) }
        transaction("t26") { one(w, "100% \"sleva\" a+b (test) - Brno 12:30", "10", 10, "checking", toName = "D&D, s.r.o.") { copy(tags = listOf("a b", "č-ř")) } }
        transaction("t27") { one(d, "Vratka", "50", 13, fromName = "Obchod U Lípy", to = "checking") { copy(categoryName = "Potraviny") } }

        both("piggy banks") {
            ids["holiday"] = mgmt.createPiggyBank(
                PiggyBankDraft("Na dovolenou", listOf(get("savings")), BigDecimal("20000"), startDate = today.minusDays(50), targetDate = today.plusDays(200), groupTitle = "Rezerva", notes = "moře"),
            ).id
            ids["open"] = mgmt.createPiggyBank(PiggyBankDraft("Bez cíle", listOf(get("savings"), get("checking")), null)).id
            repo.changePiggyBankAmount(get("holiday"), get("savings"), BigDecimal("1500"))
            repo.changePiggyBankAmount(get("open"), get("checking"), BigDecimal("250.50"))
            repo.changePiggyBankAmount(get("holiday"), get("savings"), BigDecimal("-500"))
            Unit
        }
        both("close account") { mgmt.updateAccount(get("old"), mgmt.accountDraft(get("old")).copy(active = false)) ; Unit }
    }

    // --------------------------------------------------------------------------------------------- tests

    @Test
    @Order(1)
    fun `all figures are the same`() = runBlocking<Unit> {
        compareEverything("start")
        both("autocomplete") {
            listOf(
                repo.autocompleteCategories("").map { it.name }.sorted().toString(),
                repo.autocompleteCategories("dop").map { it.name }.toString(),
                repo.autocompleteBudgets("").map { it.name }.sorted().toString(),
                repo.autocompleteTags("dov").map { it.name }.toString(),
                repo.autocompleteDescriptions("Netf").map { it.name }.toString(),
                repo.autocompleteAccounts("ob", listOf("Expense account")).map { it.name }.sorted().toString(),
                repo.autocompleteAccounts("úč", listOf("Asset account")).map { it.name }.sorted().toString(),
                repo.autocompleteAccounts("", listOf("Loan", "Debt", "Mortgage")).map { it.name }.sorted().toString(),
            )
        }
        report()
    }

    @Test
    @Order(2)
    fun `the search finds the same`() = runBlocking<Unit> {
        val day = today.minusDays(9).toString()
        val queries: List<Side.() -> String> = buildList {
            fun add(vararg fixed: String) = fixed.forEach { q -> add { q } }
            add("description_contains:nákup", "description_is:Netflix", "description:Netflix", "description_starts:Net", "description_ends:lix", "-description_contains:Netflix")
            add("description_is:netflix", "description_contains:\"velký nákup\"", "description_is:\"Velký nákup\"", "notes_contains:dárek", "notes:nákupu", "notes_is:dárek", "-notes_contains:dárek")
            add("has_any_notes:true", "any_notes:true", "no_notes:true", "any_notes:false", "category_is:Potraviny", "category:potrav", "category_contains:POTRAV", "-category_is:Potraviny", "category_starts:Pře", "category_ends:né")
            add("has_no_category:true", "has_any_category:true", "has_no_category:false", "budget_is:Jídlo", "budget:jíd", "-budget_is:Jídlo", "has_no_budget:true", "has_any_budget:true")
            add("bill_is:Netflix", "bill_contains:net", "subscription:Net", "has_no_bill:true", "has_any_bill:true", "-bill_is:Netflix")
            add("tag_is:dovolená", "tag:dovolená", "-tag_is:dovolená", "tag_is_not:dovolená", "tag_contains:dov", "tag_starts:dov", "tag_ends:ená", "has_no_tag:true", "has_any_tag:true", "tag_is:\"a b\"", "tag_is:neexistuje")
            add("amount_is:239", "amount:239", "amount_more:1000", "amount_less:100", "-amount_more:1000", "-amount_less:100", "amount_more:239", "amount_less:239", "amount_is:123.45", "amount_more:12.34 amount_less:60")
            add("foreign_amount_is:100", "foreign_amount_more:50", "foreign_amount_less:50", "has_foreign_amount:true", "foreign_currency_is:EUR", "currency_is:EUR", "currency_is:CZK", "-currency_is:EUR")
            add("type:withdrawal", "transaction_type:deposit", "type:transfer", "-type:withdrawal", "type:\"opening balance\"", "type:reconciliation")
            add("date_on:$day", "date_before:$day", "date_after:$day", "date:$day", "on:$day", "before:$day", "after:$day", "-date_on:$day", "-date_before:$day", "-date_after:$day")
            add("date_on:${month.toString().substring(0, 7)}-xx", "date_on:${today.year}-xx-xx", "date_on:xxxx-xx-01", "date_after:today", "date_on:yesterday", "date_before:${today.year}-xx-xx")
            add("source_account_is:\"Běžný účet\"", "source_account_contains:běžný", "source:euro", "from:karta", "-source_account_is:\"Běžný účet\"", "source_account_starts:Kred", "source_account_ends:účet")
            add("destination_account_is:\"Obchod U Lípy\"", "destination_account_contains:lípy", "to:hotel", "destination:spoř", "-destination_account_contains:obchod", "destination_account_starts:Net", "destination_account_ends:com")
            add("account_is:\"Spořicí účet\"", "account_contains:účet", "account_starts:Sta", "account_ends:Petr", "-account_contains:účet")
            add("source_account_nr_is:CZ6508000000192000145399", "account_nr_contains:2000145399", "source_account_nr_starts:19-2", "destination_account_nr_is:DE89370400440532013000", "account_nr_ends:0800", "destination_account_nr_contains:3704")
            add("source_is_cash:true", "destination_is_cash:true", "account_is_cash:true", "-destination_is_cash:true", "reconciled:true", "-reconciled:true", "reconciled:false")
            add("external_id_is:VS-2026/12", "external_id_contains:2026", "any_external_id:true", "-external_id_contains:2026", "any_external_url:true", "no_external_url:true", "external_url_contains:http")
            add("has_attachments:true", "has_no_attachments:true", "attachment_name_contains:pdf", "internal_reference_is:abc", "created_at_on:$today", "created_at_after:$day", "updated_at_before:$day", "due_date_on:$day")
            add("source_balance_gt:0", "destination_balance_gte:50000", "destination_balance_lt:1000", "source_balance_gte:100")
            add("category_is:Potraviny amount_more:100", "type:withdrawal -category_is:Potraviny date_after:$day", "type:withdrawal has_no_category:true has_no_budget:true", "exists:true", "-exists:true")
            add("category_is:\"Potraviny\" tag_is:jídlo", "tag_is:jídlo tag_is:dovolená", "description_contains:sleva", "description_contains:\"a+b\"", "description_contains:100%")
            add("Netflix", "nákup rohlíky", "\"nákup rohlíky\"", "rohlíky nákup", "-Netflix type:withdrawal", "Velký", "Vratka amount_is:50")
            add { "account_id:${get("checking")}" }
            add { "source_account_id:${get("euro")}" }
            add { "destination_account_id:${get("loan")}" }
            add { "-account_id:${get("checking")}" }
            add { "id:${get("t1")}" }
            add { "id:${get("t1")},${get("t2")}" }
        }
        val names = Side("names", server.repo, server.mgmt, server.extras).apply { server.ids.keys.forEach { ids[it] = "<$it>" } }
        for (query in queries) {
            // See the class comment, and the opening balance of the test user's own account is as old as that account.
            val skipped = if ("amount" in names.query()) setOf("Směna eur", "Zpět na koruny") else emptySet()
            both("search ${names.query()}") {
                titles { repo.searchTransactions(query(), it) }.filter { it !in skipped && !it.contains("Test account") }
            }
        }
        report()
    }

    @Test
    @Order(3)
    fun `rules do the same`() = runBlocking<Unit> {
        both("rule group") { ids["rules"] = mgmt.createRuleGroup(RuleGroupDraft("Pokusy")).id }
        val w = TransactionType.WITHDRAWAL
        val d = TransactionType.DEPOSIT
        val t = TransactionType.TRANSFER
        fun Side.source(kind: TransactionType, text: String, budget: Boolean): TransactionDraft = when (kind) {
            w -> one(w, text, "100", 3, "checking", toName = "Obchod U Lípy")
            d -> one(d, text, "100", 3, fromName = "Zaměstnavatel", to = "checking")
            else -> one(t, text, "100", 3, "checking", "savings")
        }.let { it.copy(splits = listOf(it.splits[0].copy(categoryName = "Doprava", tags = listOf("jedna", "dva"), notes = "původní", budgetId = if (budget && kind == w) get("food") else null))) }

        val actions = listOf(
            "set_category" to "Nová z pravidla", "clear_category" to "", "set_budget" to "Zábava", 
            "set_budget" to "Není", "clear_budget" to "", "add_tag" to "třetí", "add_tag" to "jedna", "remove_tag" to "dva", "remove_tag" to "nic", "remove_all_tags" to "",
            "set_description" to "Nový popis", "set_source_account" to "Spořicí účet", "set_source_account" to "Kreditní karta", "set_source_account" to "Neexistuje",
            "set_destination_account" to "Jiný obchod", "set_destination_account" to "Kreditní karta", "set_destination_account" to "Běžný účet",
            "set_notes" to "nová", "clear_notes" to "", "link_to_bill" to "Netflix", "link_to_bill" to "Není",
            "convert_withdrawal" to "Kam", "convert_deposit" to "Odkud", "convert_transfer" to "Spořicí účet", "convert_transfer" to "Není", "convert_transfer" to "Kreditní karta",
            "switch_accounts" to "", "update_piggy" to "Na dovolenou", "delete_transaction" to "", "set_source_to_cash" to "", "set_destination_to_cash" to "",
            "set_amount" to "55.5", "set_amount" to "-7", "set_transaction_date" to today.minusDays(20).toString(),
        )
        for (kind in listOf(w, d, t)) for ((action, value) in actions) {
            val text = "$kind $action $value".trim()
            both("rule on $text") {
                val group = repo.createTransaction(source(kind, text, budget = !action.startsWith("convert_")))
                val rule = mgmt.createRule(
                    RuleDraft(get("rules"), "Pravidlo $text", triggers = listOf(RuleTrigger("description_is", text)), actions = listOf(RuleAction(action, value))),
                )
                val found = mgmt.testRule(rule.id, today.minusDays(30), today).map { it.first.description }
                mgmt.applyRule(rule.id, today.minusDays(30), today)
                mgmt.deleteRule(rule.id)
                val after = try {
                    repo.transaction(group.id).also { repo.deleteTransaction(it.id) }.lines()
                } catch (_: FireflyException.NotFound) {
                    listOf("deleted")
                }
                listOf("found $found") + after
            }
        }
        both("piggy banks after rules") { repo.piggyBanks().map { "${it.name} ${it.currentAmount.text()}" }.sorted() }

        // By themselves: on saving, on editing, in order, with stops.
        both("own rules") {
            suspend fun rule(title: String, moment: RuleTriggerMoment, trigger: RuleTrigger, vararg actions: RuleAction, stop: Boolean = false, strict: Boolean = true) =
                mgmt.createRule(RuleDraft(get("rules"), title, moment = moment, strict = strict, stopProcessing = stop, triggers = listOf(trigger), actions = actions.toList()))
            rule("A", RuleTriggerMoment.STORE, RuleTrigger("description_contains", "auto"), RuleAction("set_category", "Auto"), RuleAction("add_tag", "řidič"))
            rule("B", RuleTriggerMoment.STORE, RuleTrigger("category_is", "Auto"), RuleAction("set_budget", "Zábava"))
            rule("C", RuleTriggerMoment.STORE, RuleTrigger("description_contains", "stop"), RuleAction("add_tag", "před"), stop = true)
            rule("D", RuleTriggerMoment.STORE, RuleTrigger("description_contains", "stop"), RuleAction("add_tag", "po"))
            rule("E", RuleTriggerMoment.UPDATE, RuleTrigger("description_contains", "upraveno"), RuleAction("set_notes", "změněno"))
            rule("F", RuleTriggerMoment.STORE, RuleTrigger("amount_more", "5000"), RuleAction("add_tag", "velké", stopProcessing = true), RuleAction("add_tag", "nikdy"))
            Unit
        }
        for (text in listOf("auto benzín", "zastop auto", "nic", "upraveno hned")) {
            both("saved with rules: $text") { repo.createTransaction(one(w, text, "10", 1, "checking", toName = "Pumpa", rules = true)).also { ids[text] = it.id }.let { repo.transaction(it.id).lines() } }
        }
        both("large with rules") { repo.createTransaction(one(w, "velká", "6000", 1, "checking", toName = "Pumpa", rules = true)).let { repo.transaction(it.id).lines() } }
        both("edited with rules") {
            val group = repo.transaction(get("nic"))
            repo.updateTransaction(group.id, one(w, "upraveno auto", "11", 1, "checking", toName = "Pumpa", rules = true) { copy(journalId = group.first.journalId) })
            repo.transaction(group.id).lines()
        }
        both("rule group test") { mgmt.testRuleGroup(get("rules"), today.minusDays(30), today).map { it.displayTitle }.sorted() }
        both("delete rules") { mgmt.deleteRuleGroup(get("rules")) }
        compareEverything("after rules")
        report()
    }

    @Test
    @Order(4)
    fun `recurring transactions have the same dates`() = runBlocking<Unit> {
        fun Side.draft(type: RepetitionType, moment: String, first: LocalDate, skip: Int = 0, weekend: WeekendHandling = WeekendHandling.KEEP) = RecurrenceDraft(
            type = TransactionType.WITHDRAWAL, title = "Opakování", firstDate = first, repetitionType = type, repetitionMoment = moment,
            repetitionSkip = skip, weekend = weekend, amount = BigDecimal("10"), transactionDescription = "Opakovaně",
            sourceId = get("checking"), destinationId = get("shop"), categoryId = get("groceries"), budgetId = get("food"), tags = listOf("opak"),
        )
        val soon = today.plusDays(1)
        val nextYear = today.year + 1
        val cases = buildList<Pair<String, Side.() -> RecurrenceDraft>> {
            for (first in listOf(LocalDate.of(nextYear, 3, 2), LocalDate.of(nextYear, 5, 10), LocalDate.of(nextYear, 12, 24))) {
                add("daily $first" to { draft(RepetitionType.DAILY, "", first) })
                for (day in listOf(1, 5, 7)) add("weekly $day $first" to { draft(RepetitionType.WEEKLY, "$day", first) })
                for (day in listOf(1, 15, 29, 31)) add("monthly $day $first" to { draft(RepetitionType.MONTHLY, "$day", first) })
                for (moment in listOf("1,1", "2,3", "4,5")) add("nth $moment $first" to { draft(RepetitionType.NDOM, moment, first) })
                add("yearly $first" to { draft(RepetitionType.YEARLY, first.plusDays(3).toString(), first) })
            }
            for (weekend in WeekendHandling.entries) add("weekend $weekend" to { draft(RepetitionType.DAILY, "", soon, 0, weekend) })
            for (weekend in WeekendHandling.entries) add("saturdays $weekend" to { draft(RepetitionType.WEEKLY, "6", soon, 0, weekend) })
            add("until" to { draft(RepetitionType.WEEKLY, "3", soon).copy(repeatUntil = today.plusDays(20)) })
            add("three times" to { draft(RepetitionType.WEEKLY, "3", soon).copy(nrOfRepetitions = 3) })
        }
        for ((name, draft) in cases) {
            both("recurrence $name") {
                val created = mgmt.createRecurrence(draft())
                val read = mgmt.recurrence(created.id)
                mgmt.deleteRecurrence(created.id)
                // How many dates are listed differs.
                "${read.firstDate}|${read.repeatUntil}|${read.nrOfRepetitions}|" + read.repetitions.map { it.occurrences.take(3) }
            }
        }
        both("create now") {
            val recurrence = mgmt.createRecurrence(draft(RepetitionType.DAILY, "", soon))
            val made = mgmt.triggerRecurrence(recurrence.id, soon).flatMap { it.lines() }
            val again = mgmt.triggerRecurrence(recurrence.id, soon).flatMap { it.lines() }
            val listed = lines { mgmt.recurrenceTransactions(recurrence.id, it) }
            mgmt.deleteRecurrence(recurrence.id)
            made + "again $again" + listed
        }
        report()
    }

    @Test
    @Order(5)
    fun `edits and deletions leave the same`() = runBlocking<Unit> {
        val w = TransactionType.WITHDRAWAL
        val d = TransactionType.DEPOSIT
        val t = TransactionType.TRANSFER
        suspend fun edit(key: String, what: String, draft: Side.(TransactionGroup) -> TransactionDraft) = both("edit $key: $what") {
            val group = repo.transaction(get(key))
            repo.updateTransaction(group.id, draft(group).copy(applyRules = false))
            repo.transaction(group.id).lines()
        }
        edit("t1", "amount, account and day") { g -> one(w, "Nákup rohlíky", "150", 2, "card", toName = "Nový obchod") { copy(journalId = g.first.journalId, categoryName = "Potraviny", budgetId = get("food"), tags = listOf("jídlo")) } }
        edit("t2", "no category, budget, tags and notes") { g -> one(w, "Netflix", "239", 3, "checking", toName = "Netflix.com") { copy(journalId = g.first.journalId, categoryName = "", budgetId = "", tags = emptyList(), notes = "") } }
        edit("t6", "to a withdrawal") { g -> one(w, "Výplata", "45000", 12, "checking", toName = "Zaměstnavatel") { copy(journalId = g.first.journalId) } }
        edit("t6", "and back") { g -> one(d, "Výplata", "45000", 12, fromName = "Zaměstnavatel", to = "checking") { copy(journalId = g.first.journalId) } }
        edit("t8", "to a withdrawal") { g -> one(w, "Na spoření", "5000", 11, "checking", toName = "Fond") { copy(journalId = g.first.journalId) } }
        edit("t9", "other foreign amount") { g -> one(t, "Směna eur", "2600", 15, "checking", "euro") { copy(journalId = g.first.journalId, foreignAmount = BigDecimal("104"), foreignCurrencyCode = "EUR") } }
        edit("t18", "without one split") { g ->
            TransactionDraft(w, "Velký nákup", g.splits.sortedBy { it.description }.drop(1).map { s ->
                split(s.description, "300", 5, "checking", toName = s.destinationName).copy(journalId = s.journalId, categoryName = s.categoryName, tags = s.tags)
            })
        }
        edit("t18", "with a new split") { g ->
            TransactionDraft(w, "Velký nákup", g.splits.sortedBy { it.description }.map { s ->
                split(s.description, "300", 5, "checking", toName = s.destinationName).copy(journalId = s.journalId, categoryName = s.categoryName, tags = s.tags)
            } + split("Přidáno", "1", 5, "checking", toName = "Obchod U Lípy"))
        }
        for ((what, bad) in listOf<Pair<String, Side.() -> TransactionDraft>>(
            "zero" to { one(w, "Nula", "0", 0, "checking", toName = "X") },
            "same account" to { one(t, "Tentýž", "5", 0, "checking", "checking") },
            "no description" to { one(w, "", "5", 0, "checking", toName = "X") },
            "deposit without a target" to { one(d, "Nikam", "5", 0, fromName = "X") },
            "transfer to a shop" to { one(t, "Do obchodu", "5", 0, "checking", "shop") },
            "unknown source" to { one(w, "Neznámý", "5", 0, toName = "X") { copy(sourceId = "999999") } },
            "many decimals" to { one(w, "Desetinná", "1.239", 0, "checking", toName = "X") },
            "huge" to { one(w, "Obrovská", "999999999", 0, "checking", toName = "X") },
            "long ago" to { one(w, "Dávno", "5", 20000, "checking", toName = "X") },
            "long text" to { one(w, "x".repeat(1000), "5", 0, "checking", toName = "X") },
            "too long text" to { one(w, "x".repeat(1100), "5", 0, "checking", toName = "X") },
        )) both("save $what") { repo.createTransaction(bad()).let { created -> created.lines().also { repo.deleteTransaction(created.id) } } }

        both("bulk") {
            val listed = listOf("t11", "t12", "t17", "t18", "t7").map { get(it) }
            listOf(
                repo.updateTransactions(listed, BulkChange.SetCategory("Hromadně")).items.map { it.status },
                repo.updateTransactions(listed, BulkChange.SetBudget(get("fun"))).items.map { it.status },
                repo.updateTransactions(listed, BulkChange.AddTags(listOf("hromada", "dovolená"))).items.map { it.status },
                repo.updateTransactions(listed.take(2), BulkChange.RemoveTags(listOf("Dovolená"))).items.map { it.status },
                repo.updateTransactions(listed.take(1), BulkChange.SetCategory(null)).items.map { it.status },
                repo.updateTransactions(
                    listOf(get("t18")), BulkChange.SetReconciled(repo.transaction(get("t18")).splits.filter { it.description == "Hračka" }.mapTo(HashSet()) { it.journalId }, true),
                ).items.map { it.status },
                repo.updateTransactions(
                    listOf(get("t18")), BulkChange.SetCategory("Jen jedna", repo.transaction(get("t18")).splits.filter { it.description == "Hračka" }.mapTo(HashSet()) { it.journalId }),
                ).items.map { it.status },
            )
        }
        compareEverything("after edits")

        both("rename") {
            mgmt.updateAccount(get("shop"), mgmt.accountDraft(get("shop")).copy(name = "Obchod pod Lípou"))
            mgmt.updateCategory(get("groceries"), CategoryDraft("Jídlo doma"))
            mgmt.updateBudget(get("food"), mgmt.budgetDraft(get("food")).copy(name = "Strava"))
            mgmt.updateTag(get("trip"), TagDraft("výlet"))
            mgmt.updateSubscription(get("netflix"), mgmt.subscriptionDraft(get("netflix")).copy(name = "Netflix HD", amountMax = BigDecimal("300")))
            Unit
        }
        for ((what, action) in listOf<Pair<String, suspend Side.() -> Unit>>(
            "category" to { mgmt.createCategory(CategoryDraft("Doprava")) },
            "budget" to { mgmt.createBudget(BudgetDraft("Zábava")) },
            "asset account" to { mgmt.createAccount(AccountDraft("Spořicí účet", AccountType.ASSET, AccountRole.DEFAULT)) },
            "expense account" to { mgmt.createAccount(AccountDraft("Hotel Wien", AccountType.EXPENSE)) },
            "tag" to { mgmt.createTag(TagDraft("výlet")) },
            "subscription" to { mgmt.createSubscription(SubscriptionDraft("Netflix HD", BigDecimal.ONE, BigDecimal.TEN, today, RepeatFrequency.MONTHLY)) },
            "piggy bank" to { mgmt.createPiggyBank(PiggyBankDraft("Bez cíle", listOf(get("savings")), null)) },
        )) both("a second $what of the same name") { action() }
        both("piggy bank limits") { repo.changePiggyBankAmount(get("holiday"), get("savings"), BigDecimal("-99999")) ; Unit }
        both("piggy bank above the target") { repo.changePiggyBankAmount(get("holiday"), get("savings"), BigDecimal("30000")) ; Unit }
        both("opening balance changed") {
            mgmt.updateAccount(get("savings"), mgmt.accountDraft(get("savings")).copy(openingBalance = BigDecimal("40000"), openingBalanceDate = today.minusDays(100)))
            mgmt.updateAccount(get("late"), mgmt.accountDraft(get("late")).copy(openingBalance = null, openingBalanceDate = null))
            mgmt.updateAccount(get("wallet"), mgmt.accountDraft(get("wallet")).copy(openingBalance = BigDecimal("300"), openingBalanceDate = today.minusDays(30)))
            mgmt.updateAccount(get("loan"), mgmt.accountDraft(get("loan")).copy(openingBalance = BigDecimal("90000")))
            Unit
        }
        compareEverything("after renames")

        both("deletions") {
            mgmt.deleteCategory(get("groceries"))
            mgmt.deleteBudget(get("fun"))
            mgmt.deleteTag(get("trip"))
            mgmt.deleteSubscription(get("insurance"))
            repo.deleteTransaction(get("t5"))
            mgmt.deletePiggyBank(get("open"))
            mgmt.deleteAccount(get("euro"))
            mgmt.deleteAccount(get("shop"))
            ids.remove("euro")
            ids.remove("shop")
            Unit
        }
        compareEverything("after deletions")
        report()
    }

    @Test
    @Order(6)
    fun `automatic budgets, custom limits and more of the management`() = runBlocking<Unit> {
        val end = month.plusMonths(1).minusDays(1)
        suspend fun Side.limits(id: String) = repo.budgets(month.minusMonths(2), end).filter { it.id == id }.flatMap { b ->
            b.limits.sortedBy { it.start }.map { "${it.start}..${it.end} ${it.amount.text()} ${it.currency.code}" } + "${b.autoBudgetType} ${b.autoBudgetAmount.text()} ${b.autoBudgetPeriod}"
        }
        for (type in listOf(AutoBudgetType.RESET, AutoBudgetType.ROLLOVER, AutoBudgetType.ADJUSTED)) for (period in BudgetPeriod.entries - BudgetPeriod.HALF_YEAR) {
            both("automatic $type $period") {
                val budget = mgmt.createBudget(BudgetDraft("Auto $type $period", autoBudgetType = type, autoBudgetAmount = BigDecimal("1000"), autoBudgetPeriod = period, autoBudgetCurrencyCode = "CZK"))
                limits(budget.id).also { mgmt.deleteBudget(budget.id) }
            }
        }
        both("overlapping limits") {
            val budget = mgmt.createBudget(BudgetDraft("Překryv"))
            mgmt.setBudgetLimit(budget.id, month, end, BigDecimal("100"))
            mgmt.setBudgetLimit(budget.id, month.plusDays(3), month.plusDays(9), BigDecimal("30"))
            mgmt.setBudgetLimit(budget.id, month.minusDays(3), month.plusDays(2), BigDecimal("20"))
            val before = limits(budget.id)
            mgmt.setBudgetLimit(budget.id, month, end, BigDecimal.ZERO)
            (before + "then" + limits(budget.id)).also { mgmt.deleteBudget(budget.id) }
        }
        for (frequency in RepeatFrequency.entries) for (skip in 0..1) for (daysAgo in listOf(-20L, 0L, 45L, 190L)) {
            both("subscription $frequency $skip $daysAgo") {
                val s = mgmt.createSubscription(SubscriptionDraft("Zkouška", BigDecimal("10"), BigDecimal("20"), today.minusDays(daysAgo), frequency, skip))
                val seen = listOf(month to end, month.plusMonths(1) to month.plusMonths(2).minusDays(1), today.withDayOfYear(1) to today.withDayOfYear(1).plusYears(1).minusDays(1)).map { (from, to) ->
                    repo.subscriptions(from, to).first { it.id == s.id }.let { "$from pay ${it.payDates} next ${it.nextExpectedMatch.within(from, to)}" }
                }
                mgmt.deleteSubscription(s.id)
                seen
            }
        }
        both("links") {
            val a = repo.transaction(get("t13")).first.journalId
            val b = repo.transaction(get("t15")).first.journalId
            val type = extras.linkTypes().first { it.name == "Refund" }
            val link = extras.createLink(type.id, a, b, "poznámka")
            val listed = extras.linksOfJournal(b).map { "${it.inwardJournalId == a}|${it.outwardJournalId == b}|${it.notes}" }
            val twice = try { extras.createLink(type.id, a, b); "again" } catch (_: FireflyException.Validation) { "refused" }
            extras.deleteLink(link.id)
            listOf(extras.linkTypes().map { it.name }.toString(), twice, extras.linksOfJournal(a).size.toString()) + listed
        }
        report()
    }

    @Test
    @Order(7)
    fun `random work ends in the same figures`() = runBlocking<Unit> {
        val seed = System.getenv("FIREFLY_PARITY_SEED")?.toLongOrNull() ?: 20261223L
        val random = Random(seed)
        val own = listOf("checking", "savings", "card", "wallet", "hidden", "late")
        val debts = listOf("loan", "owed", "mortgage")
        val keys = ArrayList<String>()
        fun amount() = BigDecimal(random.nextInt(1, 900000)).movePointLeft(2).toPlainString()
        fun draft(): Side.() -> TransactionDraft {
            val count = if (random.nextInt(4) == 0) random.nextInt(2, 5) else 1
            val kind = random.nextInt(5)
            val from = own.random(random)
            val to = (own - from).random(random)
            val debt = debts.random(random)
            val day = random.nextLong(-10, 120)
            val shop = "Obchod ${random.nextInt(6)}"
            val pieces = List(count) { n -> Triple(amount(), "Náhodná ${keys.size}-$n", random.nextInt(4)) }
            return {
                val type = when (kind) { 0, 3 -> TransactionType.WITHDRAWAL; 1, 4 -> TransactionType.DEPOSIT; else -> TransactionType.TRANSFER }
                TransactionDraft(
                    type = type, groupTitle = if (count > 1) "Skupina $day" else null, applyRules = false,
                    splits = pieces.map { (sum, text, extra) ->
                        when (kind) {
                            0 -> split(text, sum, day, from, toName = shop)
                            1 -> split(text, sum, day, to = to, fromName = shop)
                            2 -> split(text, sum, day, from, to)
                            3 -> split(text, sum, day, from, debt)
                            else -> split(text, sum, day, debt, to)
                        }.copy(
                            categoryName = listOf(null, "Kat A", "Kat B", "Doprava")[extra],
                            budgetId = if (type == TransactionType.WITHDRAWAL && extra != 1) get("food") else null,
                            tags = if (extra == 2) listOf("náhoda") else emptyList(),
                        )
                    },
                )
            }
        }
        repeat(60) {
            when {
                keys.size < 8 || random.nextInt(3) > 0 -> "n${keys.size}".let { key -> keys += key; transaction(key, draft()) }
                random.nextInt(3) == 0 -> keys.random(random).let { key -> both("random delete $key") { repo.deleteTransaction(get(key)) } }
                else -> keys.random(random).let { key ->
                    val new = draft()
                    both("random edit $key") {
                        val stored = repo.transaction(get(key))
                        repo.updateTransaction(stored.id, new().let { n -> n.copy(splits = n.splits.mapIndexed { i, s -> s.copy(journalId = stored.splits.sortedBy { it.description }.getOrNull(i)?.journalId) }) })
                        repo.transaction(stored.id).lines()
                    }
                }
            }
        }
        compareEverything("random $seed")
        report()
    }

    private companion object {
        val OWN_TYPES = setOf(AccountType.ASSET, AccountType.EXPENSE, AccountType.REVENUE, AccountType.LIABILITY, AccountType.CASH)
    }
}
