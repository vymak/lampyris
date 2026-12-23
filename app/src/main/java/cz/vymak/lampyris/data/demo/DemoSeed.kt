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
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Random

/** [cs] or [en] by the UI language ([AppTexts.pick]): every text of the sample data exists in both. */
private fun t(cs: String, en: String): String = AppTexts.pick(cs, en)

/**
 * Realistic sample data: a household with a salary, a mortgage, a car loan, everyday spending and a summer holiday
 * paid in euros. About four months of history (from the first day of the month four months ago up to today),
 * generated deterministically from [SEED] for a given "today". Also object groups ("Domácnost" / "Household",
 * "Spoření" / "Savings"), two rule groups with seven rules and four recurring transactions linked to the matching
 * sample transactions.
 *
 * Texts (names, descriptions, notes) are Czech or English by the UI language ([AppTexts.language]) at the time the
 * data is generated; ids, amounts, dates, currencies and the structure are the same in both languages, so all totals
 * are too. The names below are read in the CURRENT language, so compare them with data generated in the same one.
 */
internal object DemoSeed {

    const val SEED = 42L
    const val HISTORY_MONTHS = 4L

    val CHECKING: String get() = t("Běžný účet", "Checking account")
    val SAVINGS: String get() = t("Spořicí účet", "Savings account")
    val CASH: String get() = t("Hotovost", "Wallet")
    val CREDIT_CARD: String get() = t("Kreditní karta", "Credit card")
    val EUR_ACCOUNT: String get() = t("Eurový účet", "Euro account")
    val MORTGAGE: String get() = t("Hypotéka", "Mortgage")
    val CAR_LOAN: String get() = t("Půjčka na auto", "Car loan")

    /** Balance of each asset and liability account before the first generated transaction. */
    val OPENING_BALANCES: Map<String, BigDecimal> get() = linkedMapOf(
        CHECKING to BigDecimal("38450.00"),
        SAVINGS to BigDecimal("185000.00"),
        CASH to BigDecimal("2500.00"),
        CREDIT_CARD to BigDecimal("0.00"),
        EUR_ACCOUNT to BigDecimal("120.00"),
        MORTGAGE to BigDecimal("-2350000.00"),
        CAR_LOAN to BigDecimal("-186000.00"),
    )

    val CAT_GROCERIES: String get() = t("Potraviny", "Groceries")
    val CAT_HOUSING: String get() = t("Bydlení", "Housing")
    val CAT_ENERGY: String get() = t("Energie", "Utilities")
    val CAT_TRANSPORT: String get() = t("Doprava", "Transportation")
    val CAT_RESTAURANTS: String get() = t("Restaurace a kavárny", "Restaurants and cafes")
    val CAT_HEALTH: String get() = t("Zdraví", "Health")
    val CAT_ENTERTAINMENT: String get() = t("Zábava", "Entertainment")
    val CAT_SUBSCRIPTIONS: String get() = t("Předplatné", "Subscriptions")
    val CAT_CLOTHES: String get() = t("Oblečení", "Clothing")
    val CAT_TOILETRIES: String get() = t("Drogerie", "Toiletries")
    val CAT_SALARY: String get() = t("Mzda", "Salary")
    val CAT_OTHER: String get() = t("Ostatní", "Other")

    val CATEGORIES: List<String>
        get() = listOf(
            CAT_GROCERIES, CAT_HOUSING, CAT_ENERGY, CAT_TRANSPORT, CAT_RESTAURANTS, CAT_HEALTH, CAT_ENTERTAINMENT,
            CAT_SUBSCRIPTIONS, CAT_CLOTHES, CAT_TOILETRIES, CAT_SALARY, CAT_OTHER,
        )

    val BUDGET_FOOD: String get() = t("Jídlo", "Food")
    val BUDGET_TRANSPORT: String get() = t("Doprava", "Transportation")
    val BUDGET_FUN: String get() = t("Zábava", "Entertainment")
    val BUDGET_HOME: String get() = t("Domácnost", "Household")

    val TAG_HOLIDAY: String get() = t("dovolená", "vacation")
    val TAG_WORK: String get() = t("práce", "work")

    val GROUP_HOME: String get() = t("Domácnost", "Household")
    val GROUP_SAVINGS: String get() = t("Spoření", "Savings")

    val RULE_GROUP_DEFAULT: String get() = t("Výchozí pravidla", "Default rules")
    val RULE_GROUP_SHOPPING: String get() = t("Nákupy", "Shopping")

    /** Manual rule that files small uncategorised purchases under [CAT_OTHER] (handy to try test and apply). */
    val RULE_SMALL_PURCHASES: String get() = t("Drobné nákupy bez kategorie", "Small purchases without a category")

    val RECURRENCE_MORTGAGE: String get() = t("Splátka hypotéky", "Mortgage payment")
    val RECURRENCE_PHONE: String get() = t("Mobilní tarif", "Mobile plan")
    val RECURRENCE_INSURANCE: String get() = t("Pojištění auta", "Car insurance")
    val RECURRENCE_POCKET_MONEY: String get() = t("Kapesné", "Allowance")

    /** Subscriptions that rules link payments to (link_to_bill). */
    val SUBSCRIPTION_PHONE: String get() = t("Mobilní tarif", "Mobile plan")
    val SUBSCRIPTION_GYM: String get() = t("Posilovna", "Gym")

    fun create(today: LocalDate, zone: ZoneId, historyMonths: Long = HISTORY_MONTHS): DemoLedger = SeedBuilder(today, zone, historyMonths).build()
}

private class PlannedSubscription(
    val subscription: DemoSubscription,
    val merchant: DemoAccount,
    val payFrom: DemoAccount,
    val description: String,
    val category: String,
    /** Payments before [newPriceFrom] cost this much. */
    val oldPrice: BigDecimal? = null,
    val newPriceFrom: LocalDate? = null,
) {
    fun priceOn(day: LocalDate): BigDecimal =
        oldPrice?.takeIf { newPriceFrom != null && day.isBefore(newPriceFrom) } ?: subscription.amountMax
}

private class SeedBuilder(private val today: LocalDate, private val zone: ZoneId, historyMonths: Long) {

    private val ledger = DemoLedger()
    private val random = Random(DemoSeed.SEED)
    private val start: LocalDate = today.minusMonths(historyMonths).withDayOfMonth(1)
    private val drafts = ArrayList<TransactionDraft>()

    // Descriptions that the seeded rules and recurrences refer to.
    private val salaryDescription = t("Výplata mzdy", "Salary payment")
    private val salaryKeyword = t("Výplata", "Salary")
    private val fuelDescription = t("Tankování", "Fuel")
    private val mortgageDescription = t("Splátka hypotéky", "Mortgage payment")
    private val mortgageNotes = t("Fixace úrokové sazby na 5 let", "Interest rate fixed for 5 years")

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
        notes = t(
            "Úroková sazba 4,59 % p. a., fixace na 5 let. Nezapočítává se do čistého jmění (byt není evidovaný).",
            "Interest rate 4.59% p.a., fixed for 5 years. Not included in net worth (the apartment itself is not tracked).",
        ),
        order = 1,
    )
    private val carLoan = ledger.addAccount(
        name = DemoSeed.CAR_LOAN,
        type = AccountType.LIABILITY,
        openingBalance = opening(DemoSeed.CAR_LOAN),
        liabilityType = "loan",
        liabilityDirection = "debit",
        notes = t("Spotřebitelský úvěr na ojeté auto.", "Consumer loan for a used car."),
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
    private val employer = ledger.addAccount(t("Zaměstnavatel s. r. o.", "Employer Ltd."), AccountType.REVENUE)
    private val bankInterest = ledger.addAccount(t("Úroky banky", "Bank interest"), AccountType.REVENUE)
    private val bazaar = ledger.addAccount(t("Prodej na bazaru", "Second-hand sales"), AccountType.REVENUE)

    // ---- Expense accounts (fictional merchants; rules below match "Supermarket", "Pekárna"/"Bakery", "Fitness") ----
    private val supermarket = expense(t("Supermarket Lípa", "Linden Supermarket"))
    private val bakery = expense(t("Pekárna U Mlýna", "Bakery by the Mill"))
    private val fuelStation = expense(t("Čerpací stanice Sever", "Northgate Fuel Station"))
    private val energy = expense(t("Elektrárna Jih", "Southern Energy"))
    private val cafe = expense(t("Kavárna Kotva", "Anchor Cafe"))
    private val pharmacy = expense(t("Lékárna Na Rohu", "Corner Pharmacy"))
    private val eshop = expense(t("E-shop Domov", "HomeStore Online"))
    private val cinema = expense(t("Kino Svět", "Globe Cinema"))
    private val bistro = expense(t("Bistro Na Nábřeží", "Riverside Bistro"))
    private val restaurant = expense(t("Restaurace Na Kopečku", "Hilltop Restaurant"))
    private val parking = expense(t("Městská parkoviště", "City Parking"))
    private val drugstore = expense(t("Drogerie Květ", "Blossom Drugstore"))
    private val clothes = expense(t("Módní dům Lada", "Maple Fashion House"))
    private val kiosk = expense(t("Trafika U Nádraží", "Station Newsstand"))
    private val homeOwners = expense(t("SVJ Lipová", "Linden Court Owners Association"))
    private val concertHall = expense(t("Koncertní síň Harmonie", "Harmony Concert Hall"))
    private val streamingService = expense(t("Filmotéka Online", "CineStream Online"))
    private val phoneOperator = expense(t("Mobilní operátor Vlna", "Wave Mobile"))
    private val gym = expense(t("Fitness Hvězda", "Star Fitness"))
    private val insurer = expense(t("Pojišťovna Jistota", "Steady Insurance"))
    private val cloudStorage = expense(t("Datové úložiště Mrak", "Nimbus Cloud Storage"), DemoCurrencies.EUR)
    private val hotel = expense("Hotel Laguna", DemoCurrencies.EUR)
    private val trattoria = expense("Trattoria Mare", DemoCurrencies.EUR)
    private val seaSupermarket = expense("Supermercato Sole", DemoCurrencies.EUR)
    private val gelateria = expense("Gelateria Onda", DemoCurrencies.EUR)
    private val seaFuelStation = expense(t("Čerpací stanice Riviera", "Riviera Fuel Station"), DemoCurrencies.EUR)

    // ---- Categories, budgets, tags ----
    init {
        val household = setOf(DemoSeed.CAT_GROCERIES, DemoSeed.CAT_HOUSING, DemoSeed.CAT_ENERGY, DemoSeed.CAT_TOILETRIES)
        DemoSeed.CATEGORIES.forEach { name -> ledger.addCategory(name, groupId = if (name in household) groupHome.id else null) }
    }

    private val budgetFood = ledger.addBudget(
        DemoSeed.BUDGET_FOOD, BigDecimal("9000"), t("Nákupy potravin, pečivo a kavárny.", "Groceries, baked goods and cafes."),
    )
    private val budgetTransport = ledger.addBudget(
        DemoSeed.BUDGET_TRANSPORT, BigDecimal("3500"), t("Pohonné hmoty a parkování.", "Fuel and parking."),
    )
    private val budgetFun = ledger.addBudget(
        DemoSeed.BUDGET_FUN, BigDecimal("2000"), t("Kino, koncerty a večeře venku.", "Cinema, concerts and dinners out."),
    )
    private val budgetHome = ledger.addBudget(
        DemoSeed.BUDGET_HOME, BigDecimal("4000"), t("Drogerie a vybavení domácnosti.", "Toiletries and household goods."),
    )

    init {
        ledger.addTag(DemoSeed.TAG_HOLIDAY, t("Letní dovolená u moře", "Summer vacation by the sea"))
        ledger.addTag(DemoSeed.TAG_WORK, t("Pracovní obědy a odměny", "Business lunches and bonuses"))
    }

    // ---- Subscriptions ----
    private val plannedSubscriptions = listOf(
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = t("Streamovací služba", "Streaming service"),
                amount = BigDecimal("259"),
                date = start.minusMonths(14).withDayOfMonth(7),
                repeatFrequency = "monthly",
                notes = t("Rodinný tarif", "Family plan"),
                groupId = groupHome.id,
            ),
            merchant = streamingService,
            payFrom = card,
            description = t("Předplatné streamovací služby", "Streaming subscription"),
            category = DemoSeed.CAT_SUBSCRIPTIONS,
            // It got dearer last month, for the payment monitor.
            oldPrice = BigDecimal("229"),
            newPriceFrom = today.withDayOfMonth(1).minusMonths(1),
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = DemoSeed.SUBSCRIPTION_PHONE,
                amount = BigDecimal("449"),
                date = start.minusMonths(30).withDayOfMonth(12),
                repeatFrequency = "monthly",
                notes = t("Neomezené volání a 20 GB dat", "Unlimited calls and 20 GB of data"),
                groupId = groupHome.id,
            ),
            merchant = phoneOperator,
            payFrom = checking,
            description = t("Mobilní tarif", "Mobile plan"),
            category = DemoSeed.CAT_SUBSCRIPTIONS,
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = DemoSeed.SUBSCRIPTION_GYM,
                amount = BigDecimal("890"),
                date = start.minusMonths(5).withDayOfMonth(1),
                repeatFrequency = "monthly",
            ),
            merchant = gym,
            payFrom = checking,
            description = t("Členství v posilovně", "Gym membership"),
            category = DemoSeed.CAT_SUBSCRIPTIONS,
        ),
        PlannedSubscription(
            subscription = ledger.addSubscription(
                name = t("Pojištění auta", "Car insurance"),
                amount = BigDecimal("8400"),
                date = start.plusDays(52).minusYears(2),
                repeatFrequency = "yearly",
                notes = t("Povinné ručení a havarijní pojištění", "Liability and collision coverage"),
            ),
            merchant = insurer,
            payFrom = checking,
            description = t("Pojištění auta", "Car insurance"),
            category = DemoSeed.CAT_TRANSPORT,
        ),
    )

    private val subscriptionDates: List<Pair<PlannedSubscription, Set<LocalDate>>> = plannedSubscriptions.map { planned ->
        planned to planned.subscription.occurrencesUntil(today).filter { !it.isBefore(start) }.toSet()
    }

    // ---- Piggy banks ----
    init {
        ledger.addPiggyBank(
            name = t("Dovolená u moře", "Seaside vacation"),
            targetAmount = BigDecimal("40000"),
            startDate = start,
            targetDate = today.plusMonths(6),
            savedByAccount = linkedMapOf(savings.id to BigDecimal("18500")),
            notes = t("Léto u moře pro celou rodinu.", "A summer by the sea for the whole family."),
            groupId = groupSavings.id,
        )
        ledger.addPiggyBank(
            name = t("Nový notebook", "New laptop"),
            targetAmount = BigDecimal("30000"),
            startDate = start.plusMonths(1),
            targetDate = today.plusMonths(3),
            savedByAccount = linkedMapOf(checking.id to BigDecimal("4000"), savings.id to BigDecimal("8300")),
            groupId = groupHome.id,
        )
        ledger.addPiggyBank(
            name = t("Rezerva", "Emergency fund"),
            targetAmount = null,
            startDate = start,
            targetDate = null,
            savedByAccount = linkedMapOf(savings.id to BigDecimal("25000")),
            notes = t("Finanční polštář na nečekané výdaje.", "A cushion for unexpected expenses."),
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
        ledger.createDueLimits(today)
        return ledger
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rules

    // Trigger values match the generated descriptions and merchants in both languages.
    private fun seedRules() {
        val defaults = ruleGroup(
            DemoSeed.RULE_GROUP_DEFAULT,
            t("Pravidla pro každou novou transakci.", "Rules for every new transaction."),
        )
        val shopping = ruleGroup(
            DemoSeed.RULE_GROUP_SHOPPING,
            t("Kategorie a rozpočty běžných nákupů.", "Categories and budgets for everyday shopping."),
        )
        rule(
            defaults, salaryDescription,
            t("Mzda od zaměstnavatele patří do kategorie Mzda.", "Pay from the employer goes to the Salary category."),
            triggers = listOf(trigger("description_contains", salaryKeyword), trigger("transaction_type", "deposit")),
            actions = listOf(action("set_category", DemoSeed.CAT_SALARY)),
        )
        rule(
            defaults, DemoSeed.SUBSCRIPTION_PHONE,
            t("Spáruje platbu s pravidelnou platbou Mobilní tarif.", "Links the payment to the Mobile plan subscription."),
            triggers = listOf(trigger("destination_account_is", phoneOperator.name)),
            actions = listOf(
                action("set_category", DemoSeed.CAT_SUBSCRIPTIONS),
                action("link_to_bill", DemoSeed.SUBSCRIPTION_PHONE),
            ),
            stopProcessing = true,
        )
        rule(
            defaults, DemoSeed.SUBSCRIPTION_GYM, null,
            triggers = listOf(trigger("destination_account_contains", "Fitness")),
            actions = listOf(action("set_category", DemoSeed.CAT_SUBSCRIPTIONS), action("link_to_bill", DemoSeed.SUBSCRIPTION_GYM)),
        )
        rule(
            defaults, DemoSeed.RULE_SMALL_PURCHASES,
            t(
                "Výdaje do 200 Kč bez kategorie zařadí do kategorie Ostatní.",
                "Files uncategorized expenses under CZK 200 in the Other category.",
            ),
            triggers = listOf(
                trigger("has_no_category", "true"),
                trigger("transaction_type", "withdrawal"),
                trigger("amount_less", "200"),
            ),
            actions = listOf(action("set_category", DemoSeed.CAT_OTHER)),
            moment = RuleTriggerMoment.MANUAL,
        )
        rule(
            shopping, "Supermarket",
            t("Nákupy v supermarketu: Potraviny a rozpočet Jídlo.", "Supermarket shopping: Groceries and the Food budget."),
            triggers = listOf(
                trigger("description_contains", "Supermarket"),
                trigger("destination_account_contains", "Supermarket"),
            ),
            actions = listOf(action("set_category", DemoSeed.CAT_GROCERIES), action("set_budget", DemoSeed.BUDGET_FOOD)),
            strict = false,
        )
        val bakeryPrefix = t("Pekárna", "Bakery")
        rule(
            shopping, bakeryPrefix, null,
            triggers = listOf(trigger("destination_account_starts", bakeryPrefix)),
            actions = listOf(action("set_category", DemoSeed.CAT_GROCERIES), action("set_budget", DemoSeed.BUDGET_FOOD)),
        )
        rule(
            shopping, t("Tankování mimo dovolenou", "Everyday fuel"),
            t(
                "Tankování kromě cest na dovolenou jde do rozpočtu Doprava.",
                "Fuel, except on vacation trips, goes to the Transportation budget.",
            ),
            triggers = listOf(
                trigger("description_contains", fuelDescription),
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
            description = t("Měsíční splátka hypotéky z běžného účtu.", "Monthly mortgage payment from the checking account."),
            firstDate = mortgageFirst,
            repeatUntil = mortgageFirst.plusYears(25),
            repetition = repetition(RepetitionType.MONTHLY, "15", WeekendHandling.KEEP),
            amount = BigDecimal("14850"),
            transactionDescription = mortgageDescription,
            source = checking,
            destination = mortgage,
            category = DemoSeed.CAT_HOUSING,
            notes = t("Fixace úrokové sazby na 5 let.", "Interest rate fixed for 5 years."),
        ) { group -> group.first.description == mortgageDescription && group.first.destinationId == mortgage.id }
        recurrence(
            title = DemoSeed.RECURRENCE_PHONE,
            description = t(
                "Platba za mobilní tarif; o víkendu se platí už v pátek.",
                "Mobile plan payment; on a weekend it is paid on the Friday before.",
            ),
            firstDate = phone.date,
            repetition = repetition(RepetitionType.MONTHLY, phone.date.dayOfMonth.toString(), WeekendHandling.PREVIOUS_FRIDAY),
            amount = phone.amountMax,
            transactionDescription = t("Mobilní tarif", "Mobile plan"),
            source = checking,
            destination = phoneOperator,
            category = DemoSeed.CAT_SUBSCRIPTIONS,
            subscription = phone,
        ) { group -> group.first.subscriptionId == phone.id }
        recurrence(
            title = DemoSeed.RECURRENCE_INSURANCE,
            description = t(
                "Roční pojistné za auto; připadne-li na víkend, platí se v pondělí.",
                "Yearly car insurance premium; paid on the Monday after when it falls on a weekend.",
            ),
            firstDate = insurance.date,
            repetition = repetition(RepetitionType.YEARLY, insurance.date.toString(), WeekendHandling.NEXT_MONDAY),
            amount = insurance.amountMax,
            transactionDescription = t("Pojištění auta", "Car insurance"),
            source = checking,
            destination = insurer,
            category = DemoSeed.CAT_TRANSPORT,
            subscription = insurance,
        ) { group -> group.first.subscriptionId == insurance.id }
        val pocketMoney = ledger.addAccount(t("Kapesné", "Allowance"), AccountType.EXPENSE)
        recurrence(
            title = DemoSeed.RECURRENCE_POCKET_MONEY,
            description = t(
                "Týdenní kapesné pro děti do konce pololetí.",
                "Weekly allowance for the children until the end of the school term.",
            ),
            firstDate = today.plusDays(1),
            nrOfRepetitions = 26,
            repetition = repetition(RepetitionType.WEEKLY, DayOfWeek.FRIDAY.value.toString(), WeekendHandling.KEEP),
            amount = BigDecimal("200"),
            transactionDescription = t("Kapesné", "Allowance"),
            source = cash,
            destination = pocketMoney,
            category = DemoSeed.CAT_OTHER,
            tags = listOf(t("kapesné", "allowance")),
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
            val salary = BigDecimal(51_820 + random.nextInt(821))
            deposit(at(day, 7, 30), salary, salaryDescription, employer, checking, DemoSeed.CAT_SALARY)
        }
        if (monthIndex == 1 && dayOfMonth == 15) {
            deposit(
                at(day, 8, 15), BigDecimal("8500"), t("Mimořádná odměna", "Bonus"), employer, checking, DemoSeed.CAT_SALARY,
                tags = listOf(DemoSeed.TAG_WORK), notes = t("Odměna za dokončený projekt", "Bonus for a finished project"),
            )
        }
        if (dayOfMonth == 3) {
            withdrawal(
                at(day, 6, 20), BigDecimal("2.99"), t("Cloudové úložiště", "Cloud storage"), eurAccount, cloudStorage,
                DemoSeed.CAT_SUBSCRIPTIONS,
            )
        }
        if (dayOfMonth == 6) {
            transfer(at(day, 9, 0), BigDecimal("5000"), t("Pravidelné spoření", "Regular savings"), checking, savings)
        }
        if (dayOfMonth == 8) {
            transfer(at(day, 17, 40), BigDecimal("1500"), t("Výběr z bankomatu", "Cash withdrawal"), checking, cash)
        }
        if (dayOfMonth == 15) {
            withdrawal(
                at(day, 6, 0), BigDecimal("14850"), mortgageDescription, checking, mortgage, DemoSeed.CAT_HOUSING,
                notes = mortgageNotes,
            )
        }
        if (dayOfMonth == 18) {
            withdrawal(
                at(day, 6, 5), BigDecimal("3450"), t("Záloha na elektřinu a plyn", "Monthly energy payment"), checking,
                energy, DemoSeed.CAT_ENERGY,
            )
        }
        if (dayOfMonth == 20) {
            withdrawal(
                at(day, 6, 10), BigDecimal("4990"), t("Splátka půjčky na auto", "Car loan payment"), checking, carLoan,
                DemoSeed.CAT_TRANSPORT,
            )
        }
        if (dayOfMonth == 22) {
            val owed = cardSpent[month.minusMonths(1)]
            if (owed != null && owed.signum() > 0) {
                transfer(at(day, 10, 0), owed, t("Splátka kreditní karty", "Credit card repayment"), checking, card)
            }
        }
        if (dayOfMonth == 25) {
            withdrawal(
                at(day, 6, 15), BigDecimal("2150"), t("Příspěvek do fondu oprav", "Building repair fund contribution"),
                checking, homeOwners, DemoSeed.CAT_HOUSING,
            )
        }
        if (monthIndex == 2 && dayOfMonth == 26) {
            transfer(at(day, 9, 30), BigDecimal("3000"), t("Mimořádné spoření", "Extra savings"), checking, savings)
        }
        if (dayOfMonth == day.lengthOfMonth()) {
            val interest = BigDecimal(180 + random.nextInt(141))
            deposit(at(day, 23, 0), interest, t("Připsané úroky", "Interest credited"), bankInterest, savings, DemoSeed.CAT_OTHER)
        }
        if (monthIndex == 0 && dayOfMonth == 17) {
            deposit(at(day, 16, 20), BigDecimal("420"), t("Prodej knih", "Book sale"), bazaar, cash, DemoSeed.CAT_OTHER)
        }
        if (monthIndex == 2 && dayOfMonth == 9) {
            deposit(
                at(day, 18, 45), BigDecimal("3500"), t("Prodej kola", "Bike sale"), bazaar, checking, DemoSeed.CAT_OTHER,
                notes = t("Starší horské kolo", "An older mountain bike"),
            )
        }
        for ((planned, dates) in subscriptionDates) {
            if (day in dates) {
                withdrawal(
                    at(day, 6, 30), planned.priceOn(day), planned.description, planned.payFrom, planned.merchant,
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
        // Keep the order of time() and price() within each call: both draw from the seeded random generator.
        if (bakeryDay && chance(0.5)) {
            withdrawal(
                time(day, 7, 9), price(39, 165), t("Pečivo", "Bread and pastries"), cash, bakery, DemoSeed.CAT_GROCERIES,
                budgetFood,
            )
        }
        val cafeChance = when (dayOfWeek) {
            DayOfWeek.TUESDAY, DayOfWeek.FRIDAY -> 0.4
            DayOfWeek.SUNDAY -> 0.3
            else -> 0.0
        }
        if (chance(cafeChance)) {
            val from = if (chance(0.3)) cash else checking
            withdrawal(
                time(day, 9, 17), price(65, 210), t("Káva a zákusek", "Coffee and cake"), from, cafe, DemoSeed.CAT_RESTAURANTS,
                budgetFood,
            )
        }
        if (dayOfWeek == DayOfWeek.THURSDAY && chance(0.45)) {
            withdrawal(
                time(day, 11, 14), price(189, 340), t("Pracovní oběd", "Business lunch"), checking, bistro,
                DemoSeed.CAT_RESTAURANTS, budgetFood, tags = listOf(DemoSeed.TAG_WORK),
            )
        }
        if (dayOfWeek == DayOfWeek.SATURDAY && chance(0.25)) {
            withdrawal(
                time(day, 18, 22), price(480, 1150), t("Večeře", "Dinner"), checking, restaurant, DemoSeed.CAT_RESTAURANTS,
                budgetFun,
            )
        }
        if (dayOfMonth == 6 || dayOfMonth == 21 || (dayOfMonth == 13 && chance(0.5))) {
            withdrawal(
                time(day, 7, 20), price(950, 1450), fuelDescription, card, fuelStation, DemoSeed.CAT_TRANSPORT, budgetTransport,
            )
        }
        if (dayOfWeek == DayOfWeek.FRIDAY && chance(0.3)) {
            withdrawal(
                time(day, 8, 19), price(40, 120), t("Parkovné", "Parking"), checking, parking, DemoSeed.CAT_TRANSPORT,
                budgetTransport,
            )
        }
        if ((dayOfWeek == DayOfWeek.FRIDAY || dayOfWeek == DayOfWeek.SATURDAY) && chance(0.2)) {
            withdrawal(
                time(day, 17, 21), price(338, 458), t("Vstupenky do kina", "Cinema tickets"), checking, cinema,
                DemoSeed.CAT_ENTERTAINMENT, budgetFun,
            )
        }
        val isSunday = dayOfWeek == DayOfWeek.SUNDAY
        if (!isSunday && chance(0.08)) {
            withdrawal(
                time(day, 8, 19), price(89, 540), t("Léky a vitamíny", "Medicine and vitamins"), checking, pharmacy,
                DemoSeed.CAT_HEALTH,
            )
        }
        if (!isSunday && chance(0.06)) {
            withdrawal(
                time(day, 10, 19), price(149, 520), t("Drogerie", "Toiletries"), checking, drugstore, DemoSeed.CAT_TOILETRIES,
                budgetHome,
            )
        }
        if (chance(0.04)) {
            withdrawal(
                time(day, 12, 23), price(390, 2490), t("Objednávka z e-shopu", "Online order"), card, eshop, DemoSeed.CAT_OTHER,
                budgetHome,
            )
        }
        if (!isSunday && chance(0.03)) {
            withdrawal(
                time(day, 10, 19), price(590, 2490), t("Nové oblečení", "New clothes"), card, clothes, DemoSeed.CAT_CLOTHES,
            )
        }
        if (chance(0.05)) {
            withdrawal(
                time(day, 7, 19), price(35, 120), t("Noviny a drobnosti", "Newspapers and snacks"), cash, kiosk,
                category = null,
            )
        }
    }

    private fun holiday(day: LocalDate) {
        val tags = listOf(DemoSeed.TAG_HOLIDAY)
        when (day.dayOfMonth) {
            9 -> transfer(
                at(day, 20, 15), BigDecimal("12175"), t("Dobití eurového účtu", "Euro account top-up"), checking, eurAccount,
                foreignAmount = BigDecimal("500"), tags = tags,
            )
            10 -> withdrawal(
                at(day, 6, 40), BigDecimal("1690"), t("Tankování před cestou", "Fuel before the trip"), card, fuelStation,
                DemoSeed.CAT_TRANSPORT, budgetTransport, tags = tags,
            )
            11 -> {
                withdrawal(
                    at(day, 15, 0), BigDecimal("286"), t("Ubytování", "Accommodation"), eurAccount, hotel,
                    DemoSeed.CAT_ENTERTAINMENT, tags = tags,
                )
                withdrawal(
                    at(day, 20, 30), BigDecimal("48.50"), t("Večeře", "Dinner"), eurAccount, trattoria, DemoSeed.CAT_RESTAURANTS,
                    tags = tags,
                )
            }
            12 -> withdrawal(
                at(day, 10, 15), BigDecimal("36.80"), t("Nákup potravin", "Grocery shopping"), eurAccount, seaSupermarket,
                DemoSeed.CAT_GROCERIES, tags = tags,
            )
            13 -> withdrawal(
                at(day, 16, 5), BigDecimal("8.40"), t("Zmrzlina", "Ice cream"), eurAccount, gelateria, DemoSeed.CAT_RESTAURANTS,
                tags = tags,
            )
            14 -> withdrawal(
                at(day, 9, 50), BigDecimal("71.20"), fuelDescription, eurAccount, seaFuelStation, DemoSeed.CAT_TRANSPORT,
                tags = tags,
            )
            15 -> withdrawal(
                at(day, 21, 0), BigDecimal("54.90"), t("Večeře", "Dinner"), eurAccount, trattoria, DemoSeed.CAT_RESTAURANTS,
                tags = tags, notes = t("Poslední večer u moře", "Last evening by the sea"),
            )
            else -> Unit
        }
    }

    private fun groceries(day: LocalDate, min: Int, max: Int) {
        withdrawal(
            time(day, 8, 20), price(min, max), t("Nákup potravin", "Grocery shopping"), checking, supermarket,
            DemoSeed.CAT_GROCERIES, budgetFood,
        )
    }

    /** The big shopping trip on the first Saturday of the month, split into food and household goods. */
    private fun bigShopping(day: LocalDate) {
        val date = time(day, 9, 12)
        add(
            TransactionDraft(
                type = TransactionType.WITHDRAWAL,
                groupTitle = t("Velký nákup", "Big grocery run"),
                splits = listOf(
                    SplitDraft(
                        date = date,
                        amount = price(820, 1480),
                        description = t("Potraviny na týden", "Food for the week"),
                        sourceId = checking.id,
                        destinationId = supermarket.id,
                        categoryName = DemoSeed.CAT_GROCERIES,
                        budgetId = budgetFood.id,
                    ),
                    SplitDraft(
                        date = date,
                        amount = price(180, 420),
                        description = t("Čisticí prostředky a drogerie", "Cleaning supplies and toiletries"),
                        sourceId = checking.id,
                        destinationId = supermarket.id,
                        categoryName = DemoSeed.CAT_TOILETRIES,
                        budgetId = budgetHome.id,
                    ),
                ),
            ),
        )
    }

    /** Makes sure the [DemoSeed.BUDGET_FUN] budget is overspent in the current month (nice for screenshots). */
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
            at(day, 19, 30), amount, t("Vstupenky na koncert", "Concert tickets"), checking, concertHall,
            DemoSeed.CAT_ENTERTAINMENT, budgetFun,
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
