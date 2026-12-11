package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Random

/**
 * Realistic Czech sample data: a household with a salary, a mortgage, a car loan, everyday spending and a summer
 * holiday paid in euros. About four months of history (from the first day of the month four months ago up to
 * today), generated deterministically from [SEED] for a given "today". Also object groups ("Domácnost", "Spoření"),
 * two rule groups with seven rules and four recurring transactions linked to the matching sample transactions.
 */
internal object DemoSeed {

    const val SEED = 42L
    const val HISTORY_MONTHS = 4L

    const val CHECKING = "Běžný účet"
    const val SAVINGS = "Spořicí účet"
    const val CASH = "Hotovost"
    const val CREDIT_CARD = "Kreditní karta"
    const val EUR_ACCOUNT = "Eurový účet"
    const val MORTGAGE = "Hypotéka"
    const val CAR_LOAN = "Půjčka na auto"

    /** Balance of each asset and liability account before the first generated transaction. */
    val OPENING_BALANCES: Map<String, BigDecimal> = linkedMapOf(
        CHECKING to BigDecimal("38450.00"),
        SAVINGS to BigDecimal("185000.00"),
        CASH to BigDecimal("2500.00"),
        CREDIT_CARD to BigDecimal("0.00"),
        EUR_ACCOUNT to BigDecimal("120.00"),
        MORTGAGE to BigDecimal("-2350000.00"),
        CAR_LOAN to BigDecimal("-186000.00"),
    )

    const val CAT_GROCERIES = "Potraviny"
    const val CAT_HOUSING = "Bydlení"
    const val CAT_ENERGY = "Energie"
    const val CAT_TRANSPORT = "Doprava"
    const val CAT_RESTAURANTS = "Restaurace a kavárny"
    const val CAT_HEALTH = "Zdraví"
    const val CAT_ENTERTAINMENT = "Zábava"
    const val CAT_SUBSCRIPTIONS = "Předplatné"
    const val CAT_CLOTHES = "Oblečení"
    const val CAT_TOILETRIES = "Drogerie"
    const val CAT_SALARY = "Mzda"
    const val CAT_OTHER = "Ostatní"

    val CATEGORIES: List<String> = listOf(
        CAT_GROCERIES, CAT_HOUSING, CAT_ENERGY, CAT_TRANSPORT, CAT_RESTAURANTS, CAT_HEALTH, CAT_ENTERTAINMENT,
        CAT_SUBSCRIPTIONS, CAT_CLOTHES, CAT_TOILETRIES, CAT_SALARY, CAT_OTHER,
    )

    const val BUDGET_FOOD = "Jídlo"
    const val BUDGET_TRANSPORT = "Doprava"
    const val BUDGET_FUN = "Zábava"
    const val BUDGET_HOME = "Domácnost"

    const val TAG_HOLIDAY = "dovolená"
    const val TAG_WORK = "práce"

    const val GROUP_HOME = "Domácnost"
    const val GROUP_SAVINGS = "Spoření"

    const val RULE_GROUP_DEFAULT = "Výchozí pravidla"
    const val RULE_GROUP_SHOPPING = "Nákupy"

    /** Manual rule that files small uncategorised purchases under "Ostatní" (handy to try test and apply). */
    const val RULE_SMALL_PURCHASES = "Drobné nákupy bez kategorie"

    const val RECURRENCE_MORTGAGE = "Splátka hypotéky"
    const val RECURRENCE_PHONE = "Mobilní tarif"
    const val RECURRENCE_INSURANCE = "Pojištění auta"
    const val RECURRENCE_POCKET_MONEY = "Kapesné"

    fun create(today: LocalDate, zone: ZoneId): DemoLedger = SeedBuilder(today, zone).build()
}

private class PlannedSubscription(
    val subscription: DemoSubscription,
    val merchant: DemoAccount,
    val payFrom: DemoAccount,
    val description: String,
    val category: String,
)

private class SeedBuilder(private val today: LocalDate, private val zone: ZoneId) {

    private val ledger = DemoLedger()
    private val random = Random(DemoSeed.SEED)
    private val start: LocalDate = today.minusMonths(DemoSeed.HISTORY_MONTHS).withDayOfMonth(1)
    private val drafts = ArrayList<TransactionDraft>()

    init {
        // Monthly auto-budget limits (and the opening balance date offered in the account editor) start here.
        ledger.historyStart = start
    }

    // ---- Object groups ----
    private val groupHome = ledger.objectGroupNamed(DemoSeed.GROUP_HOME)
    private val groupSavings = ledger.objectGroupNamed(DemoSeed.GROUP_SAVINGS)

    /** Credit card spending per month, repaid from the checking account on the 22nd of the next month. */
    private val cardSpent = HashMap<YearMonth, BigDecimal>()

    // ---- Asset accounts and liabilities (ids 1-7) ----
    private val checking = asset(DemoSeed.CHECKING, "defaultAsset", 1, groupId = groupHome.id)
    private val savings = asset(DemoSeed.SAVINGS, "savingAsset", 2, groupId = groupSavings.id)
    private val cash = asset(DemoSeed.CASH, "cashWalletAsset", 3, groupId = groupHome.id)
    private val card = asset(DemoSeed.CREDIT_CARD, "ccAsset", 4, groupId = groupHome.id)
    private val eurAccount = asset(DemoSeed.EUR_ACCOUNT, "defaultAsset", 5, DemoCurrencies.EUR)
    private val mortgage = ledger.addAccount(
        name = DemoSeed.MORTGAGE,
        type = AccountType.LIABILITY,
        openingBalance = opening(DemoSeed.MORTGAGE),
        liabilityType = "mortgage",
        liabilityDirection = "debit",
        // The flat itself is not tracked, so (like many Firefly III users) the mortgage is left out of net worth.
        includeInNetWorth = false,
        notes = "Úroková sazba 4,59 % p. a., fixace na 5 let. Nezapočítává se do čistého jmění (byt není evidovaný).",
        order = 1,
    )
    private val carLoan = ledger.addAccount(
        name = DemoSeed.CAR_LOAN,
        type = AccountType.LIABILITY,
        openingBalance = opening(DemoSeed.CAR_LOAN),
        liabilityType = "loan",
        liabilityDirection = "debit",
        notes = "Spotřebitelský úvěr na ojeté auto.",
        order = 2,
    )

    init {
        // Details shown by the account editor: bank details, the card's payment day and the interest of the loans.
        ledger.replaceAccount(checking.id) {
            it.copy(accountNumber = "2801234567/2010", iban = "CZ1120100000002801234567", bic = "FIOBCZPPXXX")
        }
        ledger.replaceAccount(savings.id) {
            it.copy(accountNumber = "2801234575/2010", iban = "CZ8620100000002801234575", bic = "FIOBCZPPXXX")
        }
        ledger.replaceAccount(card.id) { it.copy(monthlyPaymentDate = start.withDayOfMonth(22)) }
        ledger.replaceAccount(mortgage.id) { it.copy(interest = BigDecimal("4.59"), interestPeriod = "yearly") }
        ledger.replaceAccount(carLoan.id) { it.copy(interest = BigDecimal("6.9"), interestPeriod = "yearly") }
    }

    // ---- Revenue accounts ----
    private val employer = ledger.addAccount("Zaměstnavatel s.r.o.", AccountType.REVENUE)
    private val bankInterest = ledger.addAccount("Úroky banky", AccountType.REVENUE)
    private val bazaar = ledger.addAccount("Prodej na bazaru", AccountType.REVENUE)

    // ---- Expense accounts (fictional merchants) ----
    private val supermarket = expense("Supermarket Lípa")
    private val bakery = expense("Pekárna U Mlýna")
    private val fuelStation = expense("Čerpací stanice Sever")
    private val energy = expense("Elektrárna Jih")
    private val cafe = expense("Kavárna Kotva")
    private val pharmacy = expense("Lékárna Na Rohu")
    private val eshop = expense("E-shop Domov")
    private val cinema = expense("Kino Svět")
    private val bistro = expense("Bistro Na Nábřeží")
    private val restaurant = expense("Restaurace Na Kopečku")
    private val parking = expense("Městská parkoviště")
    private val drugstore = expense("Drogerie Květ")
    private val clothes = expense("Módní dům Lada")
    private val kiosk = expense("Trafika U Nádraží")
    private val homeOwners = expense("SVJ Lipová")
    private val concertHall = expense("Koncertní síň Harmonie")
    private val streamingService = expense("Filmotéka Online")
    private val phoneOperator = expense("Mobilní operátor Vlna")
    private val gym = expense("Fitness Hvězda")
    private val insurer = expense("Pojišťovna Jistota")
    private val cloudStorage = expense("Datové úložiště Mrak", DemoCurrencies.EUR)
    private val hotel = expense("Hotel Laguna", DemoCurrencies.EUR)
    private val trattoria = expense("Trattoria Mare", DemoCurrencies.EUR)
    private val seaSupermarket = expense("Supermercato Sole", DemoCurrencies.EUR)
    private val gelateria = expense("Gelateria Onda", DemoCurrencies.EUR)
    private val seaFuelStation = expense("Čerpací stanice Riviera", DemoCurrencies.EUR)

    // ---- Categories, budgets, tags ----
    init {
        val household = setOf(DemoSeed.CAT_GROCERIES, DemoSeed.CAT_HOUSING, DemoSeed.CAT_ENERGY, DemoSeed.CAT_TOILETRIES)
        DemoSeed.CATEGORIES.forEach { name -> ledger.addCategory(name, groupId = if (name in household) groupHome.id else null) }
    }

    private val budgetFood = ledger.addBudget(DemoSeed.BUDGET_FOOD, BigDecimal("9000"), "Nákupy potravin, pečivo a kavárny.")
    private val budgetTransport = ledger.addBudget(DemoSeed.BUDGET_TRANSPORT, BigDecimal("3500"), "Pohonné hmoty a parkování.")
    private val budgetFun = ledger.addBudget(DemoSeed.BUDGET_FUN, BigDecimal("2000"), "Kino, koncerty a večeře venku.")
    private val budgetHome = ledger.addBudget(DemoSeed.BUDGET_HOME, BigDecimal("4000"), "Drogerie a vybavení domácnosti.")

    init {
        ledger.addTag(DemoSeed.TAG_HOLIDAY, "Letní dovolená u moře")
        ledger.addTag(DemoSeed.TAG_WORK, "Pracovní obědy a odměny")
    }

    // ---- Subscriptions ----
    private val plannedSubscriptions = listOf(
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = "Streamovací služba",
                amount = BigDecimal("259"),
                date = start.minusMonths(14).withDayOfMonth(7),
                repeatFrequency = "monthly",
                notes = "Rodinný tarif",
                groupId = groupHome.id,
            ),
            merchant = streamingService,
            payFrom = card,
            description = "Předplatné streamovací služby",
            category = DemoSeed.CAT_SUBSCRIPTIONS,
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = "Mobilní tarif",
                amount = BigDecimal("449"),
                date = start.minusMonths(30).withDayOfMonth(12),
                repeatFrequency = "monthly",
                notes = "Neomezené volání a 20 GB dat",
                groupId = groupHome.id,
            ),
            merchant = phoneOperator,
            payFrom = checking,
            description = "Mobilní tarif",
            category = DemoSeed.CAT_SUBSCRIPTIONS,
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = "Posilovna",
                amount = BigDecimal("890"),
                date = start.minusMonths(5).withDayOfMonth(1),
                repeatFrequency = "monthly",
            ),
            merchant = gym,
            payFrom = checking,
            description = "Členství v posilovně",
            category = DemoSeed.CAT_SUBSCRIPTIONS,
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = "Pojištění auta",
                amount = BigDecimal("8400"),
                date = start.plusDays(52).minusYears(2),
                repeatFrequency = "yearly",
                notes = "Povinné ručení a havarijní pojištění",
            ),
            merchant = insurer,
            payFrom = checking,
            description = "Pojištění auta",
            category = DemoSeed.CAT_TRANSPORT,
        ),
    )

    private val subscriptionDates: List<Pair<PlannedSubscription, Set<LocalDate>>> = plannedSubscriptions.map { planned ->
        planned to planned.subscription.occurrencesUntil(today).filter { !it.isBefore(start) }.toSet()
    }

    // ---- Piggy banks ----
    init {
        ledger.addPiggyBank(
            name = "Dovolená u moře",
            targetAmount = BigDecimal("40000"),
            startDate = start,
            targetDate = today.plusMonths(6),
            savedByAccount = linkedMapOf(savings.id to BigDecimal("18500")),
            notes = "Léto u moře pro celou rodinu.",
            groupId = groupSavings.id,
        )
        ledger.addPiggyBank(
            name = "Nový notebook",
            targetAmount = BigDecimal("30000"),
            startDate = start.plusMonths(1),
            targetDate = today.plusMonths(3),
            savedByAccount = linkedMapOf(checking.id to BigDecimal("4000"), savings.id to BigDecimal("8300")),
            groupId = groupHome.id,
        )
        ledger.addPiggyBank(
            name = "Rezerva",
            targetAmount = null,
            startDate = start,
            targetDate = null,
            savedByAccount = linkedMapOf(savings.id to BigDecimal("25000")),
            notes = "Finanční polštář na nečekané výdaje.",
            groupId = groupSavings.id,
        )
    }

    fun build(): DemoLedger {
        var day = start
        while (!day.isAfter(today)) {
            generateDay(day)
            day = day.plusDays(1)
        }
        ensureEntertainmentOverspent()
        drafts.sortedBy { it.splits.first().date.toInstant() }.forEach { ledger.createTrustedGroup(it) }
        seedRules()
        seedRecurrences()
        return ledger
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rules

    private fun seedRules() {
        val defaults = ruleGroup(DemoSeed.RULE_GROUP_DEFAULT, "Pravidla pro každou novou transakci.")
        val shopping = ruleGroup(DemoSeed.RULE_GROUP_SHOPPING, "Kategorie a rozpočty běžných nákupů.")
        rule(
            defaults, "Výplata mzdy", "Mzda od zaměstnavatele patří do kategorie Mzda.",
            triggers = listOf(trigger("description_contains", "Výplata"), trigger("transaction_type", "deposit")),
            actions = listOf(action("set_category", DemoSeed.CAT_SALARY)),
        )
        rule(
            defaults, "Mobilní tarif", "Spáruje platbu s předplatným Mobilní tarif.",
            triggers = listOf(trigger("destination_account_is", "Mobilní operátor Vlna")),
            actions = listOf(action("set_category", DemoSeed.CAT_SUBSCRIPTIONS), action("link_to_bill", "Mobilní tarif")),
            stopProcessing = true,
        )
        rule(
            defaults, "Posilovna", null,
            triggers = listOf(trigger("destination_account_contains", "Fitness")),
            actions = listOf(action("set_category", DemoSeed.CAT_SUBSCRIPTIONS), action("link_to_bill", "Posilovna")),
        )
        rule(
            defaults, DemoSeed.RULE_SMALL_PURCHASES, "Výdaje do 200 Kč bez kategorie zařadí do kategorie Ostatní.",
            triggers = listOf(
                trigger("has_no_category", "true"),
                trigger("transaction_type", "withdrawal"),
                trigger("amount_less", "200"),
            ),
            actions = listOf(action("set_category", DemoSeed.CAT_OTHER)),
            moment = RuleTriggerMoment.MANUAL,
        )
        rule(
            shopping, "Supermarket", "Nákupy v supermarketu: Potraviny a rozpočet Jídlo.",
            triggers = listOf(
                trigger("description_contains", "Supermarket"),
                trigger("destination_account_contains", "Supermarket"),
            ),
            actions = listOf(action("set_category", DemoSeed.CAT_GROCERIES), action("set_budget", DemoSeed.BUDGET_FOOD)),
            strict = false,
        )
        rule(
            shopping, "Pekárna", null,
            triggers = listOf(trigger("destination_account_starts", "Pekárna")),
            actions = listOf(action("set_category", DemoSeed.CAT_GROCERIES), action("set_budget", DemoSeed.BUDGET_FOOD)),
        )
        rule(
            shopping, "Tankování mimo dovolenou", "Tankování kromě cest na dovolenou jde do rozpočtu Doprava.",
            triggers = listOf(
                trigger("description_contains", "Tankování"),
                trigger("tag_is", DemoSeed.TAG_HOLIDAY, prohibited = true),
            ),
            actions = listOf(action("set_category", DemoSeed.CAT_TRANSPORT), action("set_budget", DemoSeed.BUDGET_TRANSPORT)),
        )
    }

    private fun ruleGroup(title: String, description: String): DemoRuleGroup {
        val group = DemoRuleGroup(
            id = ledger.nextId(DemoLedger.KIND_RULE_GROUP),
            title = title,
            description = description,
            order = ledger.ruleGroups.size + 1,
            active = true,
        )
        ledger.ruleGroups += group
        return group
    }

    private fun rule(
        group: DemoRuleGroup,
        title: String,
        description: String?,
        triggers: List<RuleTrigger>,
        actions: List<RuleAction>,
        strict: Boolean = true,
        stopProcessing: Boolean = false,
        moment: RuleTriggerMoment = RuleTriggerMoment.STORE,
    ) {
        ledger.rules += DemoRule(
            id = ledger.nextId(DemoLedger.KIND_RULE),
            groupId = group.id,
            title = title,
            description = description,
            order = ledger.rules.count { it.groupId == group.id } + 1,
            active = true,
            strict = strict,
            stopProcessing = stopProcessing,
            moment = moment,
            triggers = triggers,
            actions = actions,
        )
    }

    private fun trigger(type: String, value: String, prohibited: Boolean = false) =
        RuleTrigger(type = type, value = value, prohibited = prohibited)

    private fun action(type: String, value: String) = RuleAction(type = type, value = value)

    // ---------------------------------------------------------------------------------------------------------------
    // Recurring transactions

    private fun seedRecurrences() {
        val phone = plannedSubscriptions.single { it.merchant == phoneOperator }.subscription
        val insurance = plannedSubscriptions.single { it.merchant == insurer }.subscription
        val mortgageFirst = start.minusMonths(26).withDayOfMonth(15)
        recurrence(
            title = DemoSeed.RECURRENCE_MORTGAGE,
            description = "Měsíční splátka hypotéky z běžného účtu.",
            firstDate = mortgageFirst,
            repeatUntil = mortgageFirst.plusYears(25),
            repetition = repetition(RepetitionType.MONTHLY, "15", WeekendHandling.KEEP),
            amount = BigDecimal("14850"),
            transactionDescription = "Splátka hypotéky",
            source = checking,
            destination = mortgage,
            category = DemoSeed.CAT_HOUSING,
            notes = "Fixace úrokové sazby na 5 let.",
        ) { group -> group.first.description == "Splátka hypotéky" && group.first.destinationId == mortgage.id }
        recurrence(
            title = DemoSeed.RECURRENCE_PHONE,
            description = "Platba za mobilní tarif; o víkendu se platí už v pátek.",
            firstDate = phone.date,
            repetition = repetition(RepetitionType.MONTHLY, phone.date.dayOfMonth.toString(), WeekendHandling.PREVIOUS_FRIDAY),
            amount = phone.amountMax,
            transactionDescription = "Mobilní tarif",
            source = checking,
            destination = phoneOperator,
            category = DemoSeed.CAT_SUBSCRIPTIONS,
            subscription = phone,
        ) { group -> group.first.subscriptionId == phone.id }
        recurrence(
            title = DemoSeed.RECURRENCE_INSURANCE,
            description = "Roční pojistné za auto; připadne-li na víkend, platí se v pondělí.",
            firstDate = insurance.date,
            repetition = repetition(RepetitionType.YEARLY, insurance.date.toString(), WeekendHandling.NEXT_MONDAY),
            amount = insurance.amountMax,
            transactionDescription = "Pojištění auta",
            source = checking,
            destination = insurer,
            category = DemoSeed.CAT_TRANSPORT,
            subscription = insurance,
        ) { group -> group.first.subscriptionId == insurance.id }
        val pocketMoney = ledger.addAccount("Kapesné", AccountType.EXPENSE)
        recurrence(
            title = DemoSeed.RECURRENCE_POCKET_MONEY,
            description = "Týdenní kapesné pro děti do konce pololetí.",
            firstDate = today.plusDays(1),
            nrOfRepetitions = 26,
            repetition = repetition(RepetitionType.WEEKLY, DayOfWeek.FRIDAY.value.toString(), WeekendHandling.KEEP),
            amount = BigDecimal("200"),
            transactionDescription = "Kapesné",
            source = cash,
            destination = pocketMoney,
            category = DemoSeed.CAT_OTHER,
            tags = listOf("kapesné"),
            applyRules = false,
        ) { false }
    }

    private fun repetition(type: RepetitionType, moment: String, weekend: WeekendHandling) = DemoRepetition(
        id = ledger.nextId(DemoLedger.KIND_REPETITION),
        type = type,
        moment = moment,
        skip = 0,
        weekend = weekend,
    )

    /** Adds a withdrawal recurrence and links the sample transactions matching [createdFrom] to it. */
    private fun recurrence(
        title: String,
        description: String,
        firstDate: LocalDate,
        repetition: DemoRepetition,
        amount: BigDecimal,
        transactionDescription: String,
        source: DemoAccount,
        destination: DemoAccount,
        category: String,
        repeatUntil: LocalDate? = null,
        nrOfRepetitions: Int? = null,
        subscription: DemoSubscription? = null,
        tags: List<String> = emptyList(),
        notes: String? = null,
        applyRules: Boolean = true,
        createdFrom: (TransactionGroup) -> Boolean,
    ) {
        val id = ledger.nextId(DemoLedger.KIND_RECURRENCE)
        val linked = ledger.groups.filter { it.splits.size == 1 && createdFrom(it) }
        linked.forEach { ledger.recurrenceOfGroup[it.id] = id }
        ledger.recurrences += DemoRecurrence(
            id = id,
            type = TransactionType.WITHDRAWAL,
            title = title,
            description = description,
            firstDate = firstDate,
            latestDate = linked.maxOfOrNull { it.date.toLocalDate() },
            repeatUntil = repeatUntil,
            nrOfRepetitions = nrOfRepetitions,
            applyRules = applyRules,
            active = true,
            notes = notes,
            repetitions = listOf(repetition),
            transactions = listOf(
                DemoRecurrenceTransaction(
                    id = ledger.nextId(DemoLedger.KIND_RECURRENCE_TRANSACTION),
                    amount = amount.money(),
                    currency = source.currency,
                    foreignAmount = null,
                    foreignCurrency = null,
                    description = transactionDescription,
                    sourceId = source.id,
                    destinationId = destination.id,
                    categoryId = ledger.categories.first { it.name == category }.id,
                    budgetId = null,
                    subscriptionId = subscription?.id,
                    piggyBankId = null,
                    tags = tags,
                ),
            ),
        )
        ledger.invalidate()
    }

    // ---------------------------------------------------------------------------------------------------------------

    private fun generateDay(day: LocalDate) {
        val dayOfMonth = day.dayOfMonth
        val dayOfWeek = day.dayOfWeek
        val month = YearMonth.from(day)
        val monthIndex = ChronoUnit.MONTHS.between(YearMonth.from(start), month).toInt()

        // Income and fixed payments.
        if (day == salaryDate(month)) {
            deposit(at(day, 7, 30), BigDecimal(51_820 + random.nextInt(821)), "Výplata mzdy", employer, checking, DemoSeed.CAT_SALARY)
        }
        if (monthIndex == 1 && dayOfMonth == 15) {
            deposit(
                at(day, 8, 15), BigDecimal("8500"), "Mimořádná odměna", employer, checking, DemoSeed.CAT_SALARY,
                tags = listOf(DemoSeed.TAG_WORK), notes = "Odměna za dokončený projekt",
            )
        }
        if (dayOfMonth == 3) {
            withdrawal(at(day, 6, 20), BigDecimal("2.99"), "Cloudové úložiště", eurAccount, cloudStorage, DemoSeed.CAT_SUBSCRIPTIONS)
        }
        if (dayOfMonth == 6) transfer(at(day, 9, 0), BigDecimal("5000"), "Pravidelné spoření", checking, savings)
        if (dayOfMonth == 8) transfer(at(day, 17, 40), BigDecimal("1500"), "Výběr z bankomatu", checking, cash)
        if (dayOfMonth == 15) {
            withdrawal(
                at(day, 6, 0), BigDecimal("14850"), "Splátka hypotéky", checking, mortgage, DemoSeed.CAT_HOUSING,
                notes = "Fixace úrokové sazby na 5 let",
            )
        }
        if (dayOfMonth == 18) {
            withdrawal(at(day, 6, 5), BigDecimal("3450"), "Záloha na elektřinu a plyn", checking, energy, DemoSeed.CAT_ENERGY)
        }
        if (dayOfMonth == 20) {
            withdrawal(at(day, 6, 10), BigDecimal("4990"), "Splátka půjčky na auto", checking, carLoan, DemoSeed.CAT_TRANSPORT)
        }
        if (dayOfMonth == 22) {
            val owed = cardSpent[month.minusMonths(1)]
            if (owed != null && owed.signum() > 0) {
                transfer(at(day, 10, 0), owed, "Splátka kreditní karty", checking, card)
            }
        }
        if (dayOfMonth == 25) {
            withdrawal(at(day, 6, 15), BigDecimal("2150"), "Příspěvek do fondu oprav", checking, homeOwners, DemoSeed.CAT_HOUSING)
        }
        if (monthIndex == 2 && dayOfMonth == 26) {
            transfer(at(day, 9, 30), BigDecimal("3000"), "Mimořádné spoření", checking, savings)
        }
        if (dayOfMonth == day.lengthOfMonth()) {
            deposit(at(day, 23, 0), BigDecimal(180 + random.nextInt(141)), "Připsané úroky", bankInterest, savings, DemoSeed.CAT_OTHER)
        }
        if (monthIndex == 0 && dayOfMonth == 17) {
            deposit(at(day, 16, 20), BigDecimal("420"), "Prodej knih", bazaar, cash, DemoSeed.CAT_OTHER)
        }
        if (monthIndex == 2 && dayOfMonth == 9) {
            deposit(
                at(day, 18, 45), BigDecimal("3500"), "Prodej kola", bazaar, checking, DemoSeed.CAT_OTHER,
                notes = "Starší horské kolo",
            )
        }
        for ((planned, dates) in subscriptionDates) {
            if (day in dates) {
                withdrawal(
                    at(day, 6, 30), planned.subscription.amountMax, planned.description, planned.payFrom, planned.merchant,
                    planned.category, subscription = planned.subscription,
                )
            }
        }

        // Summer holiday at the sea in the second month, paid in euros.
        val onHoliday = monthIndex == 1 && dayOfMonth in 10..15
        if (monthIndex == 1) holiday(day)
        if (onHoliday) return

        // Everyday spending.
        when (dayOfWeek) {
            DayOfWeek.SATURDAY -> if (dayOfMonth <= 7) bigShopping(day) else groceries(day, 750, 1350)
            DayOfWeek.MONDAY -> if (chance(0.5)) groceries(day, 150, 520)
            DayOfWeek.WEDNESDAY -> if (chance(0.7)) groceries(day, 150, 520)
            DayOfWeek.FRIDAY -> if (chance(0.4)) groceries(day, 150, 520)
            else -> Unit
        }
        val bakeryDay = dayOfWeek == DayOfWeek.TUESDAY || dayOfWeek == DayOfWeek.THURSDAY || dayOfWeek == DayOfWeek.SATURDAY
        if (bakeryDay && chance(0.5)) {
            withdrawal(time(day, 7, 9), price(39, 165), "Pečivo", cash, bakery, DemoSeed.CAT_GROCERIES, budgetFood)
        }
        val cafeChance = when (dayOfWeek) {
            DayOfWeek.TUESDAY, DayOfWeek.FRIDAY -> 0.4
            DayOfWeek.SUNDAY -> 0.3
            else -> 0.0
        }
        if (chance(cafeChance)) {
            val from = if (chance(0.3)) cash else checking
            withdrawal(time(day, 9, 17), price(65, 210), "Káva a zákusek", from, cafe, DemoSeed.CAT_RESTAURANTS, budgetFood)
        }
        if (dayOfWeek == DayOfWeek.THURSDAY && chance(0.45)) {
            withdrawal(
                time(day, 11, 14), price(189, 340), "Pracovní oběd", checking, bistro, DemoSeed.CAT_RESTAURANTS, budgetFood,
                tags = listOf(DemoSeed.TAG_WORK),
            )
        }
        if (dayOfWeek == DayOfWeek.SATURDAY && chance(0.25)) {
            withdrawal(time(day, 18, 22), price(480, 1150), "Večeře", checking, restaurant, DemoSeed.CAT_RESTAURANTS, budgetFun)
        }
        if (dayOfMonth == 6 || dayOfMonth == 21 || (dayOfMonth == 13 && chance(0.5))) {
            withdrawal(time(day, 7, 20), price(950, 1450), "Tankování", card, fuelStation, DemoSeed.CAT_TRANSPORT, budgetTransport)
        }
        if (dayOfWeek == DayOfWeek.FRIDAY && chance(0.3)) {
            withdrawal(time(day, 8, 19), price(40, 120), "Parkovné", checking, parking, DemoSeed.CAT_TRANSPORT, budgetTransport)
        }
        if ((dayOfWeek == DayOfWeek.FRIDAY || dayOfWeek == DayOfWeek.SATURDAY) && chance(0.2)) {
            withdrawal(time(day, 17, 21), price(338, 458), "Vstupenky do kina", checking, cinema, DemoSeed.CAT_ENTERTAINMENT, budgetFun)
        }
        val isSunday = dayOfWeek == DayOfWeek.SUNDAY
        if (!isSunday && chance(0.08)) {
            withdrawal(time(day, 8, 19), price(89, 540), "Léky a vitamíny", checking, pharmacy, DemoSeed.CAT_HEALTH)
        }
        if (!isSunday && chance(0.06)) {
            withdrawal(time(day, 10, 19), price(149, 520), "Drogerie", checking, drugstore, DemoSeed.CAT_TOILETRIES, budgetHome)
        }
        if (chance(0.04)) {
            withdrawal(time(day, 12, 23), price(390, 2490), "Objednávka z e-shopu", card, eshop, DemoSeed.CAT_OTHER, budgetHome)
        }
        if (!isSunday && chance(0.03)) {
            withdrawal(time(day, 10, 19), price(590, 2490), "Nové oblečení", card, clothes, DemoSeed.CAT_CLOTHES)
        }
        if (chance(0.05)) {
            withdrawal(time(day, 7, 19), price(35, 120), "Noviny a drobnosti", cash, kiosk, category = null)
        }
    }

    private fun holiday(day: LocalDate) {
        val tags = listOf(DemoSeed.TAG_HOLIDAY)
        when (day.dayOfMonth) {
            9 -> transfer(
                at(day, 20, 15), BigDecimal("12175"), "Dobití eurového účtu", checking, eurAccount,
                foreignAmount = BigDecimal("500"), tags = tags,
            )
            10 -> withdrawal(
                at(day, 6, 40), BigDecimal("1690"), "Tankování před cestou", card, fuelStation, DemoSeed.CAT_TRANSPORT,
                budgetTransport, tags = tags,
            )
            11 -> {
                withdrawal(at(day, 15, 0), BigDecimal("286"), "Ubytování", eurAccount, hotel, DemoSeed.CAT_ENTERTAINMENT, tags = tags)
                withdrawal(at(day, 20, 30), BigDecimal("48.50"), "Večeře", eurAccount, trattoria, DemoSeed.CAT_RESTAURANTS, tags = tags)
            }
            12 -> withdrawal(
                at(day, 10, 15), BigDecimal("36.80"), "Nákup potravin", eurAccount, seaSupermarket, DemoSeed.CAT_GROCERIES,
                tags = tags,
            )
            13 -> withdrawal(at(day, 16, 5), BigDecimal("8.40"), "Zmrzlina", eurAccount, gelateria, DemoSeed.CAT_RESTAURANTS, tags = tags)
            14 -> withdrawal(
                at(day, 9, 50), BigDecimal("71.20"), "Tankování", eurAccount, seaFuelStation, DemoSeed.CAT_TRANSPORT,
                tags = tags,
            )
            15 -> withdrawal(
                at(day, 21, 0), BigDecimal("54.90"), "Večeře", eurAccount, trattoria, DemoSeed.CAT_RESTAURANTS,
                tags = tags, notes = "Poslední večer u moře",
            )
            else -> Unit
        }
    }

    private fun groceries(day: LocalDate, min: Int, max: Int) {
        withdrawal(time(day, 8, 20), price(min, max), "Nákup potravin", checking, supermarket, DemoSeed.CAT_GROCERIES, budgetFood)
    }

    /** The big shopping trip on the first Saturday of the month, split into food and household goods. */
    private fun bigShopping(day: LocalDate) {
        val date = time(day, 9, 12)
        add(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                groupTitle = "Velký nákup",
                splits = listOf(
                    SplitDraft(
                        date = date,
                        amount = price(820, 1480),
                        description = "Potraviny na týden",
                        sourceId = checking.id,
                        destinationId = supermarket.id,
                        categoryName = DemoSeed.CAT_GROCERIES,
                        budgetId = budgetFood.id,
                    ),
                    SplitDraft(
                        date = date,
                        amount = price(180, 420),
                        description = "Čisticí prostředky a drogerie",
                        sourceId = checking.id,
                        destinationId = supermarket.id,
                        categoryName = DemoSeed.CAT_TOILETRIES,
                        budgetId = budgetHome.id,
                    ),
                ),
            ),
        )
    }

    /** Makes sure the "Zábava" budget is overspent in the current month (nice for screenshots). */
    private fun ensureEntertainmentOverspent() {
        val monthStart = today.withDayOfMonth(1)
        val spent = drafts.asSequence()
            .flatMap { it.splits.asSequence() }
            .filter { it.budgetId == budgetFun.id }
            .filter { val date = it.date.toLocalDate(); !date.isBefore(monthStart) && !date.isAfter(today) }
            .fold(BigDecimal.ZERO) { sum, split -> sum + split.amount }
        val amount = (budgetFun.autoAmount!! - spent + BigDecimal("640")).max(BigDecimal("1490"))
        val yesterday = today.minusDays(1)
        val day = if (yesterday.isBefore(monthStart)) monthStart else yesterday
        withdrawal(
            at(day, 19, 30), amount, "Vstupenky na koncert", checking, concertHall, DemoSeed.CAT_ENTERTAINMENT, budgetFun,
        )
    }

    // ---------------------------------------------------------------------------------------------------------------

    private fun withdrawal(
        date: OffsetDateTime,
        amount: BigDecimal,
        description: String,
        from: DemoAccount,
        to: DemoAccount,
        category: String?,
        budget: DemoBudget? = null,
        tags: List<String> = emptyList(),
        notes: String? = null,
        subscription: DemoSubscription? = null,
    ) {
        add(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                splits = listOf(
                    SplitDraft(
                        date = date,
                        amount = amount,
                        description = description,
                        sourceId = from.id,
                        destinationId = to.id,
                        categoryName = category,
                        budgetId = budget?.id,
                        tags = tags,
                        notes = notes,
                        subscriptionId = subscription?.id,
                    ),
                ),
            ),
        )
    }

    private fun deposit(
        date: OffsetDateTime,
        amount: BigDecimal,
        description: String,
        from: DemoAccount,
        to: DemoAccount,
        category: String?,
        tags: List<String> = emptyList(),
        notes: String? = null,
    ) {
        add(
            TransactionDraft(
                type = TransactionType.DEPOSIT,
                splits = listOf(
                    SplitDraft(
                        date = date,
                        amount = amount,
                        description = description,
                        sourceId = from.id,
                        destinationId = to.id,
                        categoryName = category,
                        tags = tags,
                        notes = notes,
                    ),
                ),
            ),
        )
    }

    private fun transfer(
        date: OffsetDateTime,
        amount: BigDecimal,
        description: String,
        from: DemoAccount,
        to: DemoAccount,
        foreignAmount: BigDecimal? = null,
        tags: List<String> = emptyList(),
    ) {
        add(
            TransactionDraft(
                type = TransactionType.TRANSFER,
                splits = listOf(
                    SplitDraft(
                        date = date,
                        amount = amount,
                        description = description,
                        sourceId = from.id,
                        destinationId = to.id,
                        tags = tags,
                        foreignAmount = foreignAmount,
                        foreignCurrencyCode = foreignAmount?.let { to.currency.code },
                    ),
                ),
            ),
        )
    }

    private fun add(draft: TransactionDraft) {
        drafts += draft
        if (draft.type != TransactionType.WITHDRAWAL) return
        for (split in draft.splits) {
            if (split.sourceId == card.id) {
                val month = YearMonth.from(split.date.toLocalDate())
                cardSpent[month] = (cardSpent[month] ?: BigDecimal.ZERO) + split.amount.money()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    private fun asset(name: String, role: String, order: Int, currency: Currency = DemoCurrencies.CZK, groupId: String? = null) =
        ledger.addAccount(
            name = name,
            type = AccountType.ASSET,
            currency = currency,
            role = role,
            openingBalance = opening(name),
            order = order,
            groupId = groupId,
        )

    private fun expense(name: String, currency: Currency = DemoCurrencies.CZK) =
        ledger.addAccount(name = name, type = AccountType.EXPENSE, currency = currency)

    private fun opening(name: String): BigDecimal = DemoSeed.OPENING_BALANCES.getValue(name)

    /** Salary day: the 5th, or the Friday before when it falls on a weekend. */
    private fun salaryDate(month: YearMonth): LocalDate {
        val fifth = month.atDay(5)
        return when (fifth.dayOfWeek) {
            DayOfWeek.SATURDAY -> fifth.minusDays(1)
            DayOfWeek.SUNDAY -> fifth.minusDays(2)
            else -> fifth
        }
    }

    private fun chance(probability: Double): Boolean = random.nextDouble() < probability

    /** A price in whole crowns, sometimes ending in ,90. */
    private fun price(min: Int, max: Int): BigDecimal {
        val crowns = min + random.nextInt(max - min + 1)
        return if (random.nextInt(100) < 35) BigDecimal.valueOf(crowns * 100L - 10L, 2) else BigDecimal(crowns)
    }

    private fun at(day: LocalDate, hour: Int, minute: Int): OffsetDateTime =
        day.atTime(hour, minute).atZone(zone).toOffsetDateTime()

    /** A random time between [fromHour] (inclusive) and [toHour] (exclusive). */
    private fun time(day: LocalDate, fromHour: Int, toHour: Int): OffsetDateTime =
        at(day, fromHour + random.nextInt(toHour - fromHour), random.nextInt(60))
}
