package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.dto.AccountDetailAttributes
import cz.vymak.lampyris.data.api.dto.BudgetAttributes
import cz.vymak.lampyris.data.api.dto.CurrencyAttributes
import cz.vymak.lampyris.data.api.dto.ObjectGroupAttributes
import cz.vymak.lampyris.data.api.dto.PiggyBankAttributes
import cz.vymak.lampyris.data.api.dto.RecurrenceAttributes
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.api.dto.RuleAttributes
import cz.vymak.lampyris.data.api.dto.RuleGroupAttributes
import cz.vymak.lampyris.data.api.dto.SubscriptionDetailAttributes
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetPeriod
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.RecurrenceRepetition
import cz.vymak.lampyris.domain.model.RecurrenceTransaction
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import java.math.BigDecimal
import java.time.LocalDate

/*
 * Pure mapping of the management DTOs (data/api/dto/ManagementDtos.kt and the shared DTOs) to the domain model,
 * defensive like Mappers.kt: a missing optional value becomes null/empty/default instead of failing the response.
 */

private fun String?.textOrNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** Drops trailing zeros without switching to an exponent ("5.000000" -> 5, "2.50" -> 2.5, "100" -> 100). */
internal fun BigDecimal.withoutTrailingZeros(): BigDecimal {
    val stripped = stripTrailingZeros()
    return if (stripped.scale() < 0) stripped.setScale(0) else stripped
}

// ---------------------------------------------------------------------------------------------------------------
// Accounts
// ---------------------------------------------------------------------------------------------------------------

/** Amount of the stored opening balance, or null without one ("0" and a missing date both mean none). */
internal fun AccountDetailAttributes.openingBalanceAmount(): BigDecimal? =
    openingBalanceDate.textOrNull()?.let { openingBalance.toDecimalOrNull() }?.takeIf { it.signum() != 0 }

/**
 * Prefilled editor input of an existing account. Liability opening balances are POSITIVE (the direction gives the
 * sign, as the API expects on write). [AccountDraft.groupTitle] is the current group title or "" (not grouped).
 * Values the editor cannot represent stay null (e.g. an interest period PUT no longer accepts).
 */
internal fun Resource<AccountDetailAttributes>.toAccountDraft(): AccountDraft {
    val a = attributes
    val type = accountTypeOf(a.type)
    val decimals = (a.currencyDecimalPlaces ?: DEFAULT_DECIMALS).coerceIn(0, MAX_DECIMALS)
    val isAsset = type == AccountType.ASSET
    val isLiability = type == AccountType.LIABILITY
    val opening = a.openingBalanceAmount()?.let { if (isLiability) it.abs() else it }?.scaledTo(decimals)
    val role = if (isAsset) AccountRole.fromApi(a.accountRole) else null
    return AccountDraft(
        name = a.name.orEmpty(),
        type = type,
        role = role,
        currencyCode = if (isAsset || isLiability) a.currencyCode.textOrNull() else null,
        iban = a.iban.textOrNull(),
        bic = a.bic.textOrNull(),
        accountNumber = a.accountNumber.textOrNull(),
        openingBalance = if (isAsset || isLiability) opening else null,
        openingBalanceDate = if ((isAsset || isLiability) && opening != null) parseLocalDate(a.openingBalanceDate) else null,
        virtualBalance = if (isAsset) a.virtualBalance.toDecimalOrNull()?.takeIf { it.signum() != 0 }?.scaledTo(decimals) else null,
        active = a.active ?: true,
        includeInNetWorth = a.includeNetWorth ?: true,
        storedInNetWorth = a.includeNetWorth ?: true,
        notes = a.notes.textOrNull(),
        monthlyPaymentDate = if (role == AccountRole.CREDIT_CARD) parseLocalDate(a.monthlyPaymentDate) else null,
        liabilityType = if (isLiability) LiabilityType.fromApi(a.liabilityType) else null,
        liabilityDirection = if (isLiability) LiabilityDirection.fromApi(a.liabilityDirection) else null,
        interest = if (isLiability) a.interest.toDecimalOrNull()?.withoutTrailingZeros() else null,
        interestPeriod = if (isLiability) InterestPeriod.fromApi(a.interestPeriod) else null,
        groupTitle = a.objectGroupTitle.textOrNull().orEmpty(),
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Currencies
// ---------------------------------------------------------------------------------------------------------------

/** Currencies with a code; enabled ones first, then by code. */
internal fun currenciesOf(resources: List<Resource<CurrencyAttributes>>): List<Currency> = resources
    .mapNotNull { resource -> resource.attributes.toCurrency(resource.id)?.let { it to (resource.attributes.enabled == true) } }
    .distinctBy { it.first.code }
    .sortedWith(compareByDescending<Pair<Currency, Boolean>> { it.second }.thenBy { it.first.code })
    .map { it.first }

// ---------------------------------------------------------------------------------------------------------------
// Object groups
// ---------------------------------------------------------------------------------------------------------------

internal fun Resource<ObjectGroupAttributes>.toObjectGroup(): ObjectGroup =
    ObjectGroup(id = id, title = attributes.title.orEmpty(), order = attributes.order ?: 0)

// ---------------------------------------------------------------------------------------------------------------
// Budgets
// ---------------------------------------------------------------------------------------------------------------

/** A single budget without a period: [Budget.spent] and [Budget.limits] are empty. */
internal fun Resource<BudgetAttributes>.toBudget(): Budget = budgetsOf(listOf(this), emptyList()).single()

/** The server reports "no auto-budget" as null (never "none"). */
internal fun Resource<BudgetAttributes>.toBudgetDraft(): BudgetDraft {
    val a = attributes
    val autoType = AutoBudgetType.fromApi(a.autoBudgetType)
    val decimals = (a.currencyDecimalPlaces ?: a.primaryCurrencyDecimalPlaces ?: DEFAULT_DECIMALS).coerceIn(0, MAX_DECIMALS)
    val hasAuto = autoType != AutoBudgetType.NONE
    return BudgetDraft(
        name = a.name.orEmpty(),
        active = a.active ?: true,
        notes = a.notes.textOrNull(),
        autoBudgetType = autoType,
        autoBudgetAmount = if (hasAuto) a.autoBudgetAmount.toDecimalOrNull()?.scaledTo(decimals) else null,
        autoBudgetPeriod = BudgetPeriod.fromApi(a.autoBudgetPeriod) ?: BudgetPeriod.MONTHLY,
        autoBudgetCurrencyCode = if (hasAuto) a.currencyCode.textOrNull() else null,
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Subscriptions
// ---------------------------------------------------------------------------------------------------------------

/**
 * Placeholder [SubscriptionDraft.repeatFrequency] of a subscription whose stored repeat_freq is not in
 * [RepeatFrequency] (only "daily", which the API cannot write); [SubscriptionDraft.unsupportedFrequency] then holds
 * the stored value and the editor asks for a new frequency.
 */
internal val UNSUPPORTED_FREQUENCY_PLACEHOLDER = RepeatFrequency.WEEKLY

/** [fallbackDate] is used only when the server sends no first date (never observed). */
internal fun Resource<SubscriptionDetailAttributes>.toSubscriptionDraft(fallbackDate: LocalDate): SubscriptionDraft {
    val a = attributes
    val decimals = (a.currencyDecimalPlaces ?: DEFAULT_DECIMALS).coerceIn(0, MAX_DECIMALS)
    val min = (a.amountMin.toDecimalOrNull() ?: BigDecimal.ZERO).scaledTo(decimals)
    return SubscriptionDraft(
        name = a.name.orEmpty(),
        amountMin = min,
        amountMax = a.amountMax.toDecimalOrNull()?.scaledTo(decimals) ?: min,
        date = parseLocalDate(a.date) ?: fallbackDate,
        repeatFrequency = RepeatFrequency.fromApi(a.repeatFreq) ?: UNSUPPORTED_FREQUENCY_PLACEHOLDER,
        skip = a.skip ?: 0,
        endDate = parseLocalDate(a.endDate),
        extensionDate = parseLocalDate(a.extensionDate),
        active = a.active ?: true,
        currencyCode = a.currencyCode.textOrNull(),
        notes = a.notes.textOrNull(),
        groupTitle = a.objectGroupTitle.textOrNull().orEmpty(),
        unsupportedFrequency = a.repeatFreq.textOrNull()?.takeIf { RepeatFrequency.fromApi(it) == null },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Piggy banks
// ---------------------------------------------------------------------------------------------------------------

/** [PiggyBankDraft.targetAmount] is null without a target (the server stores 0 and returns null). */
internal fun Resource<PiggyBankAttributes>.toPiggyBankDraft(): PiggyBankDraft {
    val a = attributes
    val decimals = (a.currencyDecimalPlaces ?: DEFAULT_DECIMALS).coerceIn(0, MAX_DECIMALS)
    return PiggyBankDraft(
        name = a.name.orEmpty(),
        accountIds = a.accounts.mapNotNull { it.accountId.textOrNull() }.distinct(),
        targetAmount = a.targetAmount.toDecimalOrNull()?.takeIf { it.signum() > 0 }?.scaledTo(decimals),
        currencyId = a.currencyId.textOrNull(),
        startDate = parseLocalDate(a.startDate),
        targetDate = parseLocalDate(a.targetDate),
        notes = a.notes.textOrNull(),
        groupTitle = a.objectGroupTitle.textOrNull().orEmpty(),
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Rules
// ---------------------------------------------------------------------------------------------------------------

private val HTML_ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|amp|lt|gt|quot|apos);")

/**
 * Undoes the server's HTML escaping of rule descriptions (Laravel `e()`: `&amp; &lt; &gt; &quot; &#039;`) in ONE
 * pass, so "&amp;lt;" becomes "&lt;" (the text the user typed), never "<".
 */
internal fun htmlUnescape(text: String): String = HTML_ENTITY.replace(text) { match ->
    when (val entity = match.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        else -> {
            val code = if (entity.startsWith("#x") || entity.startsWith("#X")) {
                entity.substring(2).toIntOrNull(16)
            } else {
                entity.substring(1).toIntOrNull()
            }
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
        }
    }
}

internal fun Resource<RuleGroupAttributes>.toRuleGroup(): RuleGroup = RuleGroup(
    id = id,
    title = attributes.title.orEmpty(),
    description = attributes.description.textOrNull(),
    order = attributes.order ?: 0,
    active = attributes.active ?: true,
)

/** Trigger key the server keeps internally for the rule moment; never shown nor sent. */
internal const val USER_ACTION_TRIGGER = "user_action"

/** Triggers and actions in their stored order; the description is HTML-unescaped. */
internal fun Resource<RuleAttributes>.toRule(): Rule {
    val a = attributes
    return Rule(
        id = id,
        groupId = a.ruleGroupId.textOrNull().orEmpty(),
        groupTitle = a.ruleGroupTitle.textOrNull(),
        title = a.title.orEmpty(),
        description = a.description?.let(::htmlUnescape).textOrNull(),
        order = a.order ?: 0,
        active = a.active ?: true,
        strict = a.strict ?: false,
        stopProcessing = a.stopProcessing ?: false,
        moment = RuleTriggerMoment.fromApi(a.trigger),
        triggers = a.triggers
            .withIndex()
            .sortedWith(compareBy({ it.value.order ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
            .filter { !it.type.isNullOrBlank() && it.type != USER_ACTION_TRIGGER }
            .map { trigger ->
                RuleTrigger(
                    type = trigger.type!!.trim(),
                    value = trigger.value.orEmpty(),
                    prohibited = trigger.prohibited ?: false,
                    active = trigger.active ?: true,
                    stopProcessing = trigger.stopProcessing ?: false,
                )
            },
        actions = a.actions
            .withIndex()
            .sortedWith(compareBy({ it.value.order ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
            .filter { !it.type.isNullOrBlank() }
            .map { action ->
                RuleAction(
                    type = action.type!!.trim(),
                    value = action.value.orEmpty(),
                    active = action.active ?: true,
                    stopProcessing = action.stopProcessing ?: false,
                )
            },
    )
}

/**
 * The server's order of the rules of ONE group (RuleGroupRepository::resetRuleOrder: order ASC, title DESC,
 * updated_at DESC). PUT rules/{id} renumbers the group in exactly this order before it moves the rule.
 */
internal val SERVER_RULE_ORDER: Comparator<Resource<RuleAttributes>> =
    compareBy<Resource<RuleAttributes>> { it.attributes.order ?: Int.MAX_VALUE }
        .thenByDescending { it.attributes.title.orEmpty() }
        .thenByDescending { parseOffsetDateTime(it.attributes.updatedAt)?.toInstant() }

/** All rules by group order (groups unknown to [groupOrder] last), then rule order, title (as the server), id. */
internal fun sortRules(rules: List<Rule>, groupOrder: Map<String, Int>): List<Rule> = rules.sortedWith(
    compareBy<Rule>({ groupOrder[it.groupId] ?: Int.MAX_VALUE }, { it.groupId.toLongOrNull() ?: Long.MAX_VALUE }, { it.order })
        .thenByDescending { it.title }
        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
)

// ---------------------------------------------------------------------------------------------------------------
// Recurrences
// ---------------------------------------------------------------------------------------------------------------

/**
 * Null when the first date is unreadable. Occurrences are cleaned as docs/API_MANAGEMENT_NOTES.md §8 asks: none for
 * an INACTIVE recurrence (the cron would not create them), none before the first date or after repeat_until, sorted.
 * An empty or "" foreign amount means none.
 */
internal fun Resource<RecurrenceAttributes>.toRecurrence(): Recurrence? {
    val a = attributes
    val firstDate = parseLocalDate(a.firstDate) ?: return null
    val active = a.active ?: true
    val repeatUntil = parseLocalDate(a.repeatUntil)
    val repetitions = a.repetitions.mapNotNull { repetition ->
        val type = RepetitionType.fromApi(repetition.type?.trim()) ?: return@mapNotNull null
        val occurrences = if (!active) {
            emptyList()
        } else {
            repetition.occurrences.mapNotNull(::parseLocalDate)
                .filter { !it.isBefore(firstDate) && (repeatUntil == null || !it.isAfter(repeatUntil)) }
                .distinct()
                .sorted()
        }
        RecurrenceRepetition(
            id = repetition.id.textOrNull(),
            type = type,
            moment = repetition.moment?.trim().orEmpty(),
            skip = repetition.skip ?: 0,
            weekend = WeekendHandling.fromApi(repetition.weekend),
            description = repetition.description.textOrNull(),
            occurrences = occurrences,
        )
    }
    val transactions = a.transactions.map { t ->
        val currency = currencyOf(t.currencyId, t.currencyCode, t.currencySymbol, t.currencyDecimalPlaces, t.currencyName)
        val decimals = currency?.decimals ?: DEFAULT_DECIMALS
        RecurrenceTransaction(
            id = t.id.textOrNull(),
            amount = (t.amount.toDecimalOrNull()?.abs() ?: BigDecimal.ZERO).scaledTo(decimals),
            currency = currency,
            foreignAmount = t.foreignAmount.toDecimalOrNull()?.abs()?.takeIf { it.signum() != 0 }?.withoutTrailingZeros(),
            foreignCurrencyCode = t.foreignCurrencyCode.textOrNull(),
            description = t.description.orEmpty(),
            sourceId = t.sourceId.textOrNull(),
            sourceName = t.sourceName.textOrNull(),
            destinationId = t.destinationId.textOrNull(),
            destinationName = t.destinationName.textOrNull(),
            categoryId = t.categoryId.textOrNull(),
            categoryName = t.categoryName.textOrNull(),
            budgetId = t.budgetId.textOrNull(),
            budgetName = t.budgetName.textOrNull(),
            subscriptionId = t.subscriptionId.textOrNull(),
            subscriptionName = t.subscriptionName.textOrNull(),
            piggyBankId = t.piggyBankId.textOrNull(),
            tags = t.tags.mapNotNull { it.textOrNull() },
        )
    }
    return Recurrence(
        id = id,
        type = TransactionType.fromApi(a.type),
        title = a.title.orEmpty(),
        description = a.description.textOrNull(),
        firstDate = firstDate,
        latestDate = parseLocalDate(a.latestDate),
        updatedOn = parseLocalDate(a.updatedAt),
        repeatUntil = repeatUntil,
        nrOfRepetitions = a.nrOfRepetitions?.takeIf { it > 0 },
        applyRules = a.applyRules ?: true,
        active = active,
        notes = a.notes.textOrNull(),
        repetitions = repetitions,
        transactions = transactions,
    )
}

/** By next occurrence (recurrences without one last), then title. */
internal fun sortRecurrences(recurrences: List<Recurrence>): List<Recurrence> = recurrences.sortedWith(
    compareBy<Recurrence>({ it.nextOccurrence == null }, { it.nextOccurrence }, { it.title.lowercase() }, { it.id }),
)
