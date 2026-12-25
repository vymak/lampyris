package cz.vymak.lampyris.domain.model

import java.math.BigDecimal
import java.time.LocalDate

/*
 * Models for creating and editing Firefly III objects (phase 2: management). See docs/API_MANAGEMENT_NOTES.md for
 * the server rules behind each field. "Draft" classes are user input; the server decides the final state.
 */

// ---------------------------------------------------------------------------------------------- Accounts

/** Asset account roles (account_role). */
enum class AccountRole(val apiValue: String) {
    DEFAULT("defaultAsset"), SHARED("sharedAsset"), SAVING("savingAsset"), CREDIT_CARD("ccAsset"), CASH_WALLET("cashWalletAsset");

    companion object {
        fun fromApi(value: String?): AccountRole? = entries.firstOrNull { it.apiValue == value }
    }
}

enum class LiabilityType(val apiValue: String) {
    LOAN("loan"), DEBT("debt"), MORTGAGE("mortgage");

    companion object {
        fun fromApi(value: String?): LiabilityType? = entries.firstOrNull { it.apiValue.equals(value, ignoreCase = true) }
    }
}

/** credit = somebody owes me; debit = I owe somebody. */
enum class LiabilityDirection(val apiValue: String) {
    CREDIT("credit"), DEBIT("debit");

    companion object {
        fun fromApi(value: String?): LiabilityDirection? = entries.firstOrNull { it.apiValue.equals(value, ignoreCase = true) }
    }
}

/** Interest period of a liability. Only these three are accepted by PUT in v6.7.15. */
enum class InterestPeriod(val apiValue: String) {
    DAILY("daily"), MONTHLY("monthly"), YEARLY("yearly");

    companion object {
        fun fromApi(value: String?): InterestPeriod? = entries.firstOrNull { it.apiValue == value }
    }
}

/**
 * Create/edit input for an account. [type] must be ASSET, EXPENSE, REVENUE or LIABILITY; it is only used when
 * creating (the server never changes an account's family). Fields that do not apply to the type are ignored.
 */
data class AccountDraft(
    val name: String,
    val type: AccountType,
    /** Required for ASSET. */
    val role: AccountRole? = null,
    /** ASSET and LIABILITY only; null = primary currency (create) or unchanged (update). */
    val currencyCode: String? = null,
    val iban: String? = null,
    val bic: String? = null,
    val accountNumber: String? = null,
    /** ASSET and LIABILITY. For liabilities a POSITIVE amount; [liabilityDirection] gives the sign. Null = none. */
    val openingBalance: BigDecimal? = null,
    val openingBalanceDate: LocalDate? = null,
    /** ASSET only, must be > 0; null = none. */
    val virtualBalance: BigDecimal? = null,
    val active: Boolean = true,
    /** On an update what [active] was when the account was read (null = not known); only a change is sent. */
    val storedActive: Boolean? = null,
    val includeInNetWorth: Boolean = true,
    /** On an update what [includeInNetWorth] was when the account was read (null = not known); only a change is sent. */
    val storedInNetWorth: Boolean? = null,
    val notes: String? = null,
    /** ASSET with role CREDIT_CARD: the day the card is paid. */
    val monthlyPaymentDate: LocalDate? = null,
    /** Required for LIABILITY. */
    val liabilityType: LiabilityType? = null,
    /** Required for LIABILITY. */
    val liabilityDirection: LiabilityDirection? = null,
    /** LIABILITY: percent 0..100. */
    val interest: BigDecimal? = null,
    val interestPeriod: InterestPeriod? = null,
    /** Object group by title; "" = remove from group; null = unchanged. Unknown title creates a new group. */
    val groupTitle: String? = null,
)

// ---------------------------------------------------------------------------------------------- Classification

data class CategoryDraft(
    val name: String,
    val notes: String? = null,
    /** "" = remove from group; null = unchanged. */
    val groupTitle: String? = null,
)

data class TagDraft(
    val name: String,
    val description: String? = null,
    val date: LocalDate? = null,
)

/** Object group ("Skupina"): groups accounts, categories, piggy banks and subscriptions. No direct create. */
data class ObjectGroup(
    val id: String,
    val title: String,
    val order: Int,
)

/** Members of an object group, for its detail screen and for detaching them before delete. */
data class ObjectGroupMembers(
    val accounts: List<Account>,
    val categories: List<Category>,
    val piggyBanks: List<PiggyBank>,
    val subscriptions: List<Subscription>,
) {
    val isEmpty: Boolean get() = accounts.isEmpty() && categories.isEmpty() && piggyBanks.isEmpty() && subscriptions.isEmpty()
}

// ---------------------------------------------------------------------------------------------- Budgets

enum class AutoBudgetType(val apiValue: String) {
    NONE("none"), RESET("reset"), ROLLOVER("rollover"), ADJUSTED("adjusted");

    companion object {
        fun fromApi(value: String?): AutoBudgetType = entries.firstOrNull { it.apiValue == value } ?: NONE
    }
}

/** Auto-budget periods (note: half_year with underscore for budgets). */
enum class BudgetPeriod(val apiValue: String) {
    DAILY("daily"), WEEKLY("weekly"), MONTHLY("monthly"), QUARTERLY("quarterly"), HALF_YEAR("half_year"), YEARLY("yearly");

    companion object {
        fun fromApi(value: String?): BudgetPeriod? =
            entries.firstOrNull { it.apiValue == value || (it == HALF_YEAR && value == "half-year") }
    }
}

data class BudgetDraft(
    val name: String,
    val active: Boolean = true,
    val notes: String? = null,
    val autoBudgetType: AutoBudgetType = AutoBudgetType.NONE,
    /** Required (> 0) unless [autoBudgetType] is NONE. */
    val autoBudgetAmount: BigDecimal? = null,
    val autoBudgetPeriod: BudgetPeriod = BudgetPeriod.MONTHLY,
    val autoBudgetCurrencyCode: String? = null,
)

// ---------------------------------------------------------------------------------------------- Subscriptions

/** Subscription repeat frequency (note: half-year with a hyphen for subscriptions; "daily" is not accepted). */
enum class RepeatFrequency(val apiValue: String) {
    WEEKLY("weekly"), MONTHLY("monthly"), QUARTERLY("quarterly"), HALF_YEAR("half-year"), YEARLY("yearly");

    companion object {
        fun fromApi(value: String?): RepeatFrequency? = entries.firstOrNull { it.apiValue == value }
    }
}

data class SubscriptionDraft(
    val name: String,
    val amountMin: BigDecimal,
    val amountMax: BigDecimal,
    /** First expected payment date. */
    val date: LocalDate,
    val repeatFrequency: RepeatFrequency,
    /** 0 = every period, 1 = every other period, ... */
    val skip: Int = 0,
    val endDate: LocalDate? = null,
    val extensionDate: LocalDate? = null,
    val active: Boolean = true,
    val currencyCode: String? = null,
    val notes: String? = null,
    /** "" = remove from group; null = unchanged. */
    val groupTitle: String? = null,
    /**
     * Read only (ignored on write): the stored repeat_freq when the API cannot accept it back (e.g. "daily"); then
     * [repeatFrequency] is only a placeholder and the editor makes the user choose a frequency.
     */
    val unsupportedFrequency: String? = null,
)

// ---------------------------------------------------------------------------------------------- Piggy banks

data class PiggyBankDraft(
    val name: String,
    /** Linked asset accounts (at least one, all in the same currency). */
    val accountIds: List<String>,
    /** Null or zero = no target. */
    val targetAmount: BigDecimal?,
    val currencyId: String? = null,
    val startDate: LocalDate? = null,
    val targetDate: LocalDate? = null,
    val notes: String? = null,
    /** "" = remove from group; null = unchanged. */
    val groupTitle: String? = null,
    /**
     * Update only: the user confirmed that saving takes money out of the piggy bank (what is saved on accounts missing
     * from [accountIds], and what exceeds [targetAmount]). False = such an update is refused.
     */
    val moneyRemovalConfirmed: Boolean = false,
)

// ---------------------------------------------------------------------------------------------- Rules

data class RuleGroup(
    val id: String,
    val title: String,
    val description: String?,
    val order: Int,
    val active: Boolean,
)

data class RuleGroupDraft(
    val title: String,
    val description: String? = null,
    val active: Boolean = true,
)

/** When a rule runs automatically. */
enum class RuleTriggerMoment(val apiValue: String) {
    STORE("store-journal"), UPDATE("update-journal"), MANUAL("manual-activation");

    companion object {
        fun fromApi(value: String?): RuleTriggerMoment = entries.firstOrNull { it.apiValue == value } ?: STORE
    }
}

/**
 * One condition of a rule. [type] is a canonical Firefly III trigger key (e.g. "description_contains"); [value]
 * is "true" for triggers without a value. [prohibited] negates it.
 */
data class RuleTrigger(
    val type: String,
    val value: String,
    val prohibited: Boolean = false,
    val active: Boolean = true,
    val stopProcessing: Boolean = false,
)

/** One action of a rule. [type] is a Firefly III action key (e.g. "set_category"); [value] is "" when unused. */
data class RuleAction(
    val type: String,
    val value: String,
    val active: Boolean = true,
    val stopProcessing: Boolean = false,
)

data class Rule(
    val id: String,
    val groupId: String,
    val groupTitle: String?,
    val title: String,
    val description: String?,
    val order: Int,
    val active: Boolean,
    /** true = all triggers must match; false = any trigger. */
    val strict: Boolean,
    val stopProcessing: Boolean,
    val moment: RuleTriggerMoment,
    val triggers: List<RuleTrigger>,
    val actions: List<RuleAction>,
)

data class RuleDraft(
    val groupId: String,
    val title: String,
    val description: String? = null,
    val active: Boolean = true,
    val strict: Boolean = true,
    val stopProcessing: Boolean = false,
    val moment: RuleTriggerMoment = RuleTriggerMoment.STORE,
    /** At least one active trigger. */
    val triggers: List<RuleTrigger>,
    /** At least one active action. */
    val actions: List<RuleAction>,
)

// ---------------------------------------------------------------------------------------------- Recurrences

enum class RepetitionType(val apiValue: String) {
    DAILY("daily"),
    /** moment = ISO day of week 1 (Monday) .. 7 (Sunday). */
    WEEKLY("weekly"),
    /** n-th day of month: moment = "week,day", e.g. "2,3" = second Wednesday. */
    NDOM("ndom"),
    /** moment = day of month 1..31. */
    MONTHLY("monthly"),
    /** moment = date "YYYY-MM-DD" (month and day are used). */
    YEARLY("yearly");

    companion object {
        fun fromApi(value: String?): RepetitionType? = entries.firstOrNull { it.apiValue == value }
    }
}

/** What happens when an occurrence falls on a weekend. */
enum class WeekendHandling(val apiValue: Int) {
    /** Create on the weekend day. */
    KEEP(1),
    /** Skip the occurrence. */
    SKIP(2),
    /** Move to the previous Friday. */
    PREVIOUS_FRIDAY(3),
    /** Move to the next Monday. */
    NEXT_MONDAY(4);

    companion object {
        fun fromApi(value: Int?): WeekendHandling = entries.firstOrNull { it.apiValue == value } ?: KEEP
    }
}

data class RecurrenceRepetition(
    val id: String?,
    val type: RepetitionType,
    val moment: String,
    val skip: Int,
    val weekend: WeekendHandling,
    /** Server's human description (localized), display only. */
    val description: String?,
    /** Next occurrences (max ~5) computed by the server. */
    val occurrences: List<LocalDate>,
)

data class RecurrenceTransaction(
    val id: String?,
    val amount: BigDecimal,
    val currency: Currency?,
    val foreignAmount: BigDecimal?,
    val foreignCurrencyCode: String?,
    val description: String,
    val sourceId: String?,
    val sourceName: String?,
    val destinationId: String?,
    val destinationName: String?,
    val categoryId: String?,
    val categoryName: String?,
    val budgetId: String?,
    val budgetName: String?,
    val subscriptionId: String?,
    val subscriptionName: String?,
    val piggyBankId: String?,
    val tags: List<String>,
)

data class Recurrence(
    val id: String,
    val type: TransactionType,
    val title: String,
    val description: String?,
    val firstDate: LocalDate,
    val latestDate: LocalDate?,
    val repeatUntil: LocalDate?,
    val nrOfRepetitions: Int?,
    val applyRules: Boolean,
    val active: Boolean,
    val notes: String?,
    val repetitions: List<RecurrenceRepetition>,
    val transactions: List<RecurrenceTransaction>,
    /**
     * The app's own ledger (offline mode and demo) makes its transactions, by the calendar. A server leaves out the first
     * month after some first dates, and whatever the app computes for it must do the same (see scheduleDates).
     */
    val byCalendar: Boolean = false,
    /**
     * All occurrences that have their transaction, with the day it is dated on: one made early is paid although its date is
     * still ahead. Their number counts towards [nrOfRepetitions]. Only the app's own ledger knows them, the API has nothing
     * like it.
     */
    val createdOccurrences: Map<LocalDate, LocalDate> = emptyMap(),
    /** The day it was last changed, when it is known; a server also counts the day it made a transaction. */
    val updatedOn: LocalDate? = null,
) {
    /** Next future occurrence over all repetitions, or null. */
    val nextOccurrence: LocalDate? get() = repetitions.flatMap { it.occurrences }.minOrNull()
}

/**
 * Create/edit input. The app edits recurrences with exactly ONE repetition and ONE transaction (the common case);
 * recurrences with more are shown read-only. Ids are required for accounts/category/budget (names are ignored by
 * the server).
 */
data class RecurrenceDraft(
    val type: TransactionType,
    val title: String,
    val description: String? = null,
    val firstDate: LocalDate,
    /** End condition: set at most one of [repeatUntil] / [nrOfRepetitions]; both null = forever. */
    val repeatUntil: LocalDate? = null,
    val nrOfRepetitions: Int? = null,
    val applyRules: Boolean = true,
    val active: Boolean = true,
    val notes: String? = null,
    val repetitionType: RepetitionType,
    val repetitionMoment: String,
    val repetitionSkip: Int = 0,
    val weekend: WeekendHandling = WeekendHandling.KEEP,
    /** Id of the existing recurrence transaction when editing. */
    val transactionId: String? = null,
    val amount: BigDecimal,
    val currencyCode: String? = null,
    val transactionDescription: String,
    val sourceId: String,
    val destinationId: String,
    val categoryId: String? = null,
    val budgetId: String? = null,
    val subscriptionId: String? = null,
    val tags: List<String> = emptyList(),
)
