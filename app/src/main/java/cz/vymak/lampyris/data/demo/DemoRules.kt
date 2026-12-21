package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/*
 * Rules and rule groups of the demo: CRUD with the server's validation, and a small rule engine for "test" (which
 * transactions would change) and "apply" (change them). See docs/API_MANAGEMENT_NOTES.md, section Rules.
 */

/** Trigger and action keys accepted by Firefly III v6.7.15 (canonical keys only). */
internal object DemoRuleCatalog {

    /** Triggers without a value (the value is always "true"). */
    val noValueTriggers: Set<String> = setOf(
        "reconciled", "has_attachments", "has_no_attachments", "has_any_category", "has_no_category",
        "has_any_budget", "has_no_budget", "has_any_bill", "has_no_bill", "has_any_tag", "has_no_tag",
        "any_notes", "no_notes", "any_external_url", "no_external_url", "any_external_id", "no_external_id",
        "source_is_cash", "destination_is_cash", "account_is_cash", "has_foreign_amount", "exists",
    )

    /** Text trigger families, each with the suffixes _is, _contains, _starts, _ends. */
    private val textFamilies = listOf(
        "description", "notes", "source_account", "destination_account", "account", "source_account_nr",
        "destination_account_nr", "account_nr", "category", "budget", "bill", "tag", "external_id",
        "internal_reference", "external_url", "attachment_name",
    )

    val textSuffixes = listOf("_is", "_contains", "_starts", "_ends")

    /** Triggers that need a value (122 keys). */
    val valueTriggers: Set<String> = buildSet {
        for (family in textFamilies) for (suffix in textSuffixes) add(family + suffix)
        addAll(listOf("attachment_notes_are", "attachment_notes_contains", "attachment_notes_starts", "attachment_notes_ends"))
        addAll(listOf("tag_is_not", "account_id", "source_account_id", "destination_account_id", "id", "journal_id", "recurrence_id"))
        addAll(listOf("transaction_type", "currency_is", "foreign_currency_is", "sepa_ct_is"))
        val datePrefixes = listOf(
            "date", "interest_date", "book_date", "process_date", "due_date", "payment_date", "invoice_date", "created_at", "updated_at",
        )
        for (prefix in datePrefixes) for (suffix in listOf("_on", "_before", "_after")) add(prefix + suffix)
        addAll(listOf("amount_is", "amount_less", "amount_more", "foreign_amount_is", "foreign_amount_less", "foreign_amount_more"))
        for (prefix in listOf("source_balance", "destination_balance")) {
            for (suffix in listOf("_gte", "_gt", "_lte", "_lt", "_is")) add(prefix + suffix)
        }
    }

    /** The 23 action keys. */
    val actions: Set<String> = setOf(
        "set_category", "clear_category", "set_budget", "clear_budget", "add_tag", "remove_tag", "remove_all_tags",
        "set_description", "set_source_account", "set_destination_account", "set_notes", "clear_notes", "link_to_bill",
        "convert_withdrawal", "convert_deposit", "convert_transfer", "switch_accounts", "update_piggy",
        "delete_transaction", "set_source_to_cash", "set_destination_to_cash", "set_amount", "set_transaction_date",
    )

    /** Actions whose value is required. */
    val valueActions: Set<String> = setOf(
        "set_category", "set_budget", "add_tag", "remove_tag", "set_description", "set_source_account",
        "set_destination_account", "set_notes", "link_to_bill", "convert_transfer",
    )

    /** Actions without a value (stored as ""). */
    val noValueActions: Set<String> = setOf(
        "clear_category", "clear_budget", "remove_all_tags", "clear_notes", "switch_accounts", "delete_transaction",
        "set_source_to_cash", "set_destination_to_cash",
    )

    val transactionTypes: Set<String> =
        setOf("withdrawal", "deposit", "transfer", "opening balance", "reconciliation", "liability credit")
}

private val MSG_INVALID_TRIGGER_VALUE: String get() = AppTexts.string(R.string.demo_rule_trigger_value_invalid)

private fun parseAmount(value: String): BigDecimal? =
    value.trim().replace(',', '.').toBigDecimalOrNull()?.abs()

/** YYYY-MM-DD or the keywords today, yesterday, tomorrow. */
private fun parseRuleDate(value: String, today: LocalDate): LocalDate? = when (value.trim().lowercase()) {
    "today" -> today
    "yesterday" -> today.minusDays(1)
    "tomorrow" -> today.plusDays(1)
    else -> runCatching { LocalDate.parse(value.trim()) }.getOrNull()
}

// =================================================================================================================
// Rule groups

internal fun DemoLedger.requireRuleGroup(id: String): DemoRuleGroup =
    ruleGroups.firstOrNull { it.id == id } ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_rule_group_not_found, id))

internal fun DemoRuleGroup.toDomain() = RuleGroup(id = id, title = title, description = description, order = order, active = active)

internal fun DemoLedger.ruleGroupList(): List<RuleGroup> = ruleGroups.sortedBy { it.order }.map { it.toDomain() }

private fun DemoLedger.checkRuleGroup(draft: RuleGroupDraft, existingId: String?): Pair<String, String?> {
    val errors = DemoLedger.Errors()
    val title = draft.title.replace(Regex("[\\r\\n\\t]"), " ").trim()
    if (title.isEmpty()) {
        errors.add("title", AppTexts.string(R.string.demo_group_title_missing))
    } else if (title.length > 100) {
        errors.add("title", AppTexts.string(R.string.demo_name_too_long, 100))
    } else if (ruleGroups.any { it.id != existingId && it.title.equals(title, ignoreCase = true) }) {
        errors.add("title", MSG_NAME_TAKEN)
    }
    val description = draft.description.clean()
    if (description != null && description.length > 32768) errors.add("description", AppTexts.string(R.string.demo_description_too_long, 32768))
    errors.throwIfAny()
    return title to description
}

internal fun DemoLedger.createRuleGroup(draft: RuleGroupDraft): RuleGroup {
    val (title, description) = checkRuleGroup(draft, existingId = null)
    val group = DemoRuleGroup(
        id = nextId(DemoLedger.KIND_RULE_GROUP),
        title = title,
        description = description,
        order = (ruleGroups.maxOfOrNull { it.order } ?: 0) + 1,
        active = draft.active,
    )
    ruleGroups += group
    invalidate()
    return group.toDomain()
}

internal fun DemoLedger.updateRuleGroup(id: String, draft: RuleGroupDraft): RuleGroup {
    val existing = requireRuleGroup(id)
    val (title, description) = checkRuleGroup(draft, existingId = id)
    val updated = existing.copy(title = title, description = description, active = draft.active)
    ruleGroups[ruleGroups.indexOfFirst { it.id == id }] = updated
    invalidate()
    return updated.toDomain()
}

/** Deletes the group with all its rules; the other groups are renumbered 1..n. */
internal fun DemoLedger.deleteRuleGroup(id: String) {
    requireRuleGroup(id)
    rules.removeAll { it.groupId == id }
    ruleGroups.removeAll { it.id == id }
    val renumbered = ruleGroups.sortedBy { it.order }.mapIndexed { i, group -> group.copy(order = i + 1) }
    ruleGroups.clear()
    ruleGroups += renumbered
    invalidate()
}

// =================================================================================================================
// Rules

internal fun DemoLedger.requireRule(id: String): DemoRule =
    rules.firstOrNull { it.id == id } ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_rule_not_found, id))

internal fun DemoLedger.toDomain(rule: DemoRule): Rule = Rule(
    id = rule.id,
    groupId = rule.groupId,
    groupTitle = ruleGroups.firstOrNull { it.id == rule.groupId }?.title,
    title = rule.title,
    description = rule.description,
    order = rule.order,
    active = rule.active,
    strict = rule.strict,
    stopProcessing = rule.stopProcessing,
    moment = rule.moment,
    triggers = rule.triggers,
    actions = rule.actions,
)

/** Sorted by group order, then rule order. */
internal fun DemoLedger.ruleList(): List<Rule> {
    val groupOrder = ruleGroups.associate { it.id to it.order }
    return rules.sortedWith(
        compareBy<DemoRule> { groupOrder[it.groupId] ?: Int.MAX_VALUE }
            .thenBy { it.order }
            .thenBy { it.id.toLongOrNull() ?: 0L },
    ).map { toDomain(it) }
}

/** Validates like POST/PUT /api/v1/rules and returns the normalised triggers and actions. */
private fun DemoLedger.checkRule(draft: RuleDraft, existingId: String?, today: LocalDate): Pair<List<RuleTrigger>, List<RuleAction>> {
    val errors = DemoLedger.Errors()
    val title = draft.title.trim()
    when {
        title.isEmpty() -> errors.add("title", AppTexts.string(R.string.demo_rule_title_missing))
        title.length > 100 -> errors.add("title", AppTexts.string(R.string.demo_name_too_long, 100))
        rules.any { it.id != existingId && it.title.equals(title, ignoreCase = true) } ->
            errors.add("title", AppTexts.string(R.string.demo_rule_title_taken))
    }
    if (ruleGroups.none { it.id == draft.groupId }) errors.add("rule_group_id", AppTexts.string(R.string.demo_rule_group_unknown))
    val description = draft.description.clean()
    if (description != null && description.length > 32768) errors.add("description", AppTexts.string(R.string.demo_description_too_long, 32768))

    if (draft.triggers.isEmpty()) {
        errors.add("title", AppTexts.string(R.string.demo_rule_no_triggers))
    } else if (draft.triggers.none { it.active }) {
        errors.add("triggers.0.active", AppTexts.string(R.string.demo_rule_no_active_trigger))
    }
    if (draft.actions.isEmpty()) {
        errors.add("title", AppTexts.string(R.string.demo_rule_no_actions))
    } else if (draft.actions.none { it.active }) {
        errors.add("actions.0.active", AppTexts.string(R.string.demo_rule_no_active_action))
    }

    val triggers = draft.triggers.mapIndexed { i, trigger ->
        val type = trigger.type.trim().lowercase()
        val value = trigger.value.trim()
        when {
            type.startsWith("-") || type == "user_action" ||
                (type !in DemoRuleCatalog.valueTriggers && type !in DemoRuleCatalog.noValueTriggers) ->
                errors.add("triggers.$i.type", AppTexts.string(R.string.demo_rule_trigger_unknown))
            type in DemoRuleCatalog.noValueTriggers ->
                // The server requires exactly "true" (has_foreign_amount is not checked).
                if (value != "true" && type != "has_foreign_amount") errors.add("triggers.$i.value", MSG_INVALID_TRIGGER_VALUE)
            value.isEmpty() -> errors.add("triggers.$i.value", AppTexts.string(R.string.demo_rule_trigger_value_missing))
            value.length > 255 -> errors.add("triggers.$i.value", AppTexts.string(R.string.demo_rule_value_too_long))
            !isValidTriggerValue(type, value, today) -> errors.add("triggers.$i.value", MSG_INVALID_TRIGGER_VALUE)
        }
        trigger.copy(type = type, value = if (type in DemoRuleCatalog.noValueTriggers) "true" else value)
    }
    val actions = draft.actions.mapIndexed { i, action ->
        val type = action.type.trim().lowercase()
        val value = action.value.trim()
        when {
            type !in DemoRuleCatalog.actions -> errors.add("actions.$i.type", AppTexts.string(R.string.demo_rule_action_unknown))
            type in DemoRuleCatalog.valueActions && value.isEmpty() -> errors.add("actions.$i.value", AppTexts.string(R.string.demo_rule_action_value_missing))
            value.length > 255 -> errors.add("actions.$i.value", AppTexts.string(R.string.demo_rule_value_too_long))
            else -> actionValueError(type, value)?.let { errors.add("actions.$i.value", it) }
        }
        action.copy(type = type, value = if (type in DemoRuleCatalog.noValueActions) "" else value)
    }
    errors.throwIfAny()
    return triggers to actions
}

private fun isValidTriggerValue(type: String, value: String, today: LocalDate): Boolean = when (type) {
    "amount_less", "amount_more" -> value.toBigDecimalOrNull() != null
    "transaction_type" -> value.lowercase() in DemoRuleCatalog.transactionTypes
    "source_account_id", "destination_account_id" -> (value.toLongOrNull() ?: 0L) > 0L
    "date_before", "date_after" -> parseRuleDate(value, today) != null
    else -> true
}

/** The server checks that the named budget, subscription, account or piggy bank exists. */
private fun DemoLedger.actionValueError(type: String, value: String): String? = when (type) {
    "set_budget" -> if (budgets.none { it.name.equals(value, ignoreCase = true) }) {
        AppTexts.string(R.string.demo_rule_budget_not_found, value)
    } else {
        null
    }
    "link_to_bill" -> if (subscriptions.none { it.name.equals(value, ignoreCase = true) }) {
        AppTexts.string(R.string.demo_rule_subscription_not_found, value)
    } else {
        null
    }
    "convert_transfer" -> if (accounts.none {
            (it.type == AccountType.ASSET || it.type == AccountType.LIABILITY) && it.name.equals(value, ignoreCase = true)
        }
    ) {
        AppTexts.string(R.string.demo_account_name_not_found, value)
    } else {
        null
    }
    "update_piggy" -> if (piggyBanks.none { it.name.equals(value, ignoreCase = true) }) {
        AppTexts.string(R.string.demo_rule_piggy_bank_not_found, value)
    } else {
        null
    }
    else -> null
}

internal fun DemoLedger.createRule(draft: RuleDraft, today: LocalDate): Rule {
    val (triggers, actions) = checkRule(draft, existingId = null, today)
    val rule = DemoRule(
        id = nextId(DemoLedger.KIND_RULE),
        groupId = draft.groupId,
        title = draft.title.trim(),
        description = draft.description.clean(),
        order = (rules.filter { it.groupId == draft.groupId }.maxOfOrNull { it.order } ?: 0) + 1,
        active = draft.active,
        strict = draft.strict,
        stopProcessing = draft.stopProcessing,
        moment = draft.moment,
        triggers = triggers,
        actions = actions,
    )
    rules += rule
    invalidate()
    return toDomain(rule)
}

/** Replaces all fields, triggers and actions; moving to another group puts the rule at its end. */
internal fun DemoLedger.updateRule(id: String, draft: RuleDraft, today: LocalDate): Rule {
    val existing = requireRule(id)
    val (triggers, actions) = checkRule(draft, existingId = id, today)
    val moved = draft.groupId != existing.groupId
    val updated = existing.copy(
        groupId = draft.groupId,
        title = draft.title.trim(),
        description = draft.description.clean(),
        order = if (moved) (rules.filter { it.groupId == draft.groupId }.maxOfOrNull { it.order } ?: 0) + 1 else existing.order,
        active = draft.active,
        strict = draft.strict,
        stopProcessing = draft.stopProcessing,
        moment = draft.moment,
        triggers = triggers,
        actions = actions,
    )
    rules[rules.indexOfFirst { it.id == id }] = updated
    if (moved) renumberRules(existing.groupId)
    invalidate()
    return toDomain(updated)
}

internal fun DemoLedger.setRuleActive(id: String, active: Boolean): Rule {
    val updated = requireRule(id).copy(active = active)
    rules[rules.indexOfFirst { it.id == id }] = updated
    invalidate()
    return toDomain(updated)
}

internal fun DemoLedger.deleteRule(id: String) {
    val rule = requireRule(id)
    rules.removeAll { it.id == id }
    renumberRules(rule.groupId)
    invalidate()
}

/** Moves the rule [delta] positions inside its group (clamped at both ends). */
internal fun DemoLedger.moveRule(id: String, delta: Int) {
    val rule = requireRule(id)
    val siblings = rules.filter { it.groupId == rule.groupId }
        .sortedWith(compareBy<DemoRule> { it.order }.thenBy { it.id.toLongOrNull() ?: 0L })
        .toMutableList()
    val from = siblings.indexOfFirst { it.id == id }
    val to = (from + delta).coerceIn(0, siblings.lastIndex)
    siblings.add(to, siblings.removeAt(from))
    siblings.forEachIndexed { i, sibling -> rules[rules.indexOfFirst { it.id == sibling.id }] = sibling.copy(order = i + 1) }
    invalidate()
}

private fun DemoLedger.renumberRules(groupId: String) {
    rules.filter { it.groupId == groupId }
        .sortedWith(compareBy<DemoRule> { it.order }.thenBy { it.id.toLongOrNull() ?: 0L })
        .forEachIndexed { i, sibling -> rules[rules.indexOfFirst { it.id == sibling.id }] = sibling.copy(order = i + 1) }
}

// =================================================================================================================
// Test and apply

/**
 * The splits in [start]..[end] the rule matches: with [DemoRule.strict] all active triggers must match the same split,
 * otherwise any of them (a trigger with stop_processing ends the search once it found something). Active flags of the
 * rule and its group are not checked, like the server's test endpoint.
 */
internal fun DemoLedger.matchingSplits(rule: DemoRule, start: LocalDate, end: LocalDate, today: LocalDate): List<DemoSplitRef> {
    val candidates = index.splitsIn(start, end)
    val triggers = rule.triggers.filter { it.active }
    if (rule.strict) return candidates.filter { ref -> triggers.all { evaluate(it, ref, today) } }
    val found = LinkedHashSet<DemoSplitRef>()
    for (trigger in triggers) {
        val matches = candidates.filter { evaluate(trigger, it, today) }
        found += matches
        if (trigger.stopProcessing && matches.isNotEmpty()) break
    }
    return candidates.filter { it in found }
}

/** Groups containing [splits], newest first. */
private fun DemoLedger.groupsOf(splits: Collection<DemoSplitRef>): List<TransactionGroup> {
    val ids = splits.mapTo(HashSet()) { it.group.id }
    return index.newestFirst.filter { it.id in ids }
}

internal fun DemoLedger.testRule(id: String, start: LocalDate, end: LocalDate, today: LocalDate): List<TransactionGroup> =
    groupsOf(matchingSplits(requireRule(id), start, end, today))

/** Union of the matches of the group's active rules (empty when it has none). */
internal fun DemoLedger.testRuleGroup(id: String, start: LocalDate, end: LocalDate, today: LocalDate): List<TransactionGroup> {
    requireRuleGroup(id)
    val found = LinkedHashSet<DemoSplitRef>()
    for (rule in activeRulesOf(id)) found += matchingSplits(rule, start, end, today)
    return groupsOf(found)
}

private fun DemoLedger.activeRulesOf(groupId: String): List<DemoRule> =
    rules.filter { it.groupId == groupId && it.active }
        .sortedWith(compareBy<DemoRule> { it.order }.thenBy { it.id.toLongOrNull() ?: 0L })

/** Runs the rule's active actions on its matches. An inactive rule does nothing (like the server). */
internal fun DemoLedger.applyRule(id: String, start: LocalDate, end: LocalDate, today: LocalDate) {
    val rule = requireRule(id)
    if (!rule.active) return
    applyActions(rule, matchingSplits(rule, start, end, today), today)
}

/** Runs the group's active rules one after another (stop_processing is ignored, as by the server's trigger). */
internal fun DemoLedger.applyRuleGroup(id: String, start: LocalDate, end: LocalDate, today: LocalDate) {
    requireRuleGroup(id)
    for (rule in activeRulesOf(id)) applyActions(rule, matchingSplits(rule, start, end, today), today)
}

// ---- Triggers

private fun evaluateText(operator: String, actual: String?, value: String): Boolean {
    if (actual == null) return false
    return when (operator) {
        "_is" -> actual.equals(value, ignoreCase = true)
        "_contains" -> actual.contains(value, ignoreCase = true)
        "_starts" -> actual.startsWith(value, ignoreCase = true)
        "_ends" -> actual.endsWith(value, ignoreCase = true)
        else -> false
    }
}

/** Whether [trigger] matches the split, honouring "prohibited". Unsupported triggers never match. */
internal fun DemoLedger.evaluate(trigger: RuleTrigger, ref: DemoSplitRef, today: LocalDate): Boolean {
    val result = triggerMatches(trigger.type, trigger.value, ref, today) ?: return false
    return if (trigger.prohibited) !result else result
}

/** Null for triggers the demo does not support (or does not have data for). */
private fun DemoLedger.triggerMatches(type: String, value: String, ref: DemoSplitRef, today: LocalDate): Boolean? {
    val split = ref.split
    val group = ref.group
    when (type) {
        "exists" -> return true
        "has_no_category" -> return split.categoryId == null
        "has_any_category" -> return split.categoryId != null
        "has_no_budget" -> return split.budgetId == null
        "has_any_budget" -> return split.budgetId != null
        "has_no_bill" -> return split.subscriptionId == null
        "has_any_bill" -> return split.subscriptionId != null
        "has_no_tag" -> return split.tags.isEmpty()
        "has_any_tag" -> return split.tags.isNotEmpty()
        "any_notes" -> return !split.notes.isNullOrBlank()
        "no_notes" -> return split.notes.isNullOrBlank()
        "reconciled" -> return split.reconciled
        "has_attachments" -> return split.hasAttachments
        "has_no_attachments" -> return !split.hasAttachments
        "source_is_cash" -> return split.sourceType == CASH_TYPE
        "destination_is_cash" -> return split.destinationType == CASH_TYPE
        "account_is_cash" -> return split.sourceType == CASH_TYPE || split.destinationType == CASH_TYPE
        "has_foreign_amount" -> return split.foreignAmount?.signum()?.let { it != 0 } ?: false
        "any_external_url", "any_external_id" -> return false
        "no_external_url", "no_external_id" -> return true
        "tag_is_not" -> return split.tags.none { it.equals(value, ignoreCase = true) }
        "transaction_type" -> return split.type.apiValue.equals(value.trim(), ignoreCase = true)
        "currency_is" -> return currencyMatches(split.currency, value)
        "foreign_currency_is" -> return split.foreignCurrency?.let { currencyMatches(it, value) } ?: false
        "amount_is" -> return parseAmount(value)?.let { split.amount.compareTo(it) == 0 }
        "amount_less" -> return parseAmount(value)?.let { split.amount <= it }
        "amount_more" -> return parseAmount(value)?.let { split.amount >= it }
        "foreign_amount_is" -> return parseAmount(value)?.let { limit -> split.foreignAmount?.let { it.compareTo(limit) == 0 } ?: false }
        "foreign_amount_less" -> return parseAmount(value)?.let { limit -> split.foreignAmount?.let { it <= limit } ?: false }
        "foreign_amount_more" -> return parseAmount(value)?.let { limit -> split.foreignAmount?.let { it >= limit } ?: false }
        "date_on" -> return parseRuleDate(value, today)?.let { split.date.toLocalDate() == it }
        "date_before" -> return parseRuleDate(value, today)?.let { !split.date.toLocalDate().isAfter(it) }
        "date_after" -> return parseRuleDate(value, today)?.let { !split.date.toLocalDate().isBefore(it) }
        "account_id" -> return idList(value).let { split.sourceId in it || split.destinationId in it }
        "source_account_id" -> return split.sourceId == value.trim()
        "destination_account_id" -> return split.destinationId == value.trim()
        "id" -> return group.id in idList(value)
        "journal_id" -> return split.journalId in idList(value)
        "recurrence_id" -> return recurrenceOfGroup[group.id] == value.trim()
    }
    val suffix = DemoRuleCatalog.textSuffixes.firstOrNull { type.endsWith(it) } ?: return null
    return when (type.removeSuffix(suffix)) {
        "description" -> evaluateText(suffix, split.description, value)
        "notes" -> evaluateText(suffix, split.notes, value)
        "source_account" -> evaluateText(suffix, split.sourceName, value)
        "destination_account" -> evaluateText(suffix, split.destinationName, value)
        "account" -> evaluateText(suffix, split.sourceName, value) || evaluateText(suffix, split.destinationName, value)
        "source_account_nr" -> accountNumberMatches(split.sourceId, suffix, value)
        "destination_account_nr" -> accountNumberMatches(split.destinationId, suffix, value)
        "account_nr" -> accountNumberMatches(split.sourceId, suffix, value) || accountNumberMatches(split.destinationId, suffix, value)
        "category" -> evaluateText(suffix, split.categoryName, value)
        "budget" -> evaluateText(suffix, split.budgetName, value)
        "bill" -> evaluateText(suffix, split.subscriptionName, value)
        "tag" -> split.tags.any { evaluateText(suffix, it, value) }
        // External ids, references, URLs and attachments are not part of the demo data.
        "external_id", "internal_reference", "external_url", "attachment_name" -> false
        else -> null
    }
}

private const val CASH_TYPE = "Cash account"

private fun idList(value: String): Set<String> = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

private fun currencyMatches(currency: cz.vymak.lampyris.domain.model.Currency, value: String): Boolean {
    val clean = value.trim()
    return currency.code.equals(clean, ignoreCase = true) || currency.name.equals(clean, ignoreCase = true) ||
        "${currency.name} (${currency.code})".equals(clean, ignoreCase = true)
}

private fun DemoLedger.accountNumberMatches(accountId: String?, suffix: String, value: String): Boolean {
    val account = accountId?.let { findAccount(it) } ?: return false
    return evaluateText(suffix, account.accountNumber, value) || evaluateText(suffix, account.iban, value)
}

// ---- Actions

private sealed interface ActionResult {
    data object Unchanged : ActionResult
    data class Changed(val split: TransactionSplit) : ActionResult
    data object Deleted : ActionResult
}

/** Applies the active actions of [rule] to each matched split, group by group. */
private fun DemoLedger.applyActions(rule: DemoRule, matches: List<DemoSplitRef>, today: LocalDate) {
    val actions = rule.actions.filter { it.active }
    val journalsByGroup = LinkedHashMap<String, LinkedHashSet<String>>()
    for (ref in matches) journalsByGroup.getOrPut(ref.group.id) { LinkedHashSet() } += ref.split.journalId
    for ((groupId, journalIds) in journalsByGroup) {
        val group = groups.firstOrNull { it.id == groupId } ?: continue
        val isSplitGroup = group.splits.size > 1
        val splits = group.splits.toMutableList()
        for (journalId in journalIds) {
            val position = splits.indexOfFirst { it.journalId == journalId }
            if (position < 0) continue
            var split: TransactionSplit? = splits[position]
            for (action in actions) {
                val current = split ?: break
                when (val result = applyAction(action, current, isSplitGroup, today)) {
                    ActionResult.Unchanged -> Unit
                    ActionResult.Deleted -> split = null
                    is ActionResult.Changed -> {
                        split = result.split
                        if (action.stopProcessing) break
                    }
                }
            }
            val updated = split
            if (updated == null) splits.removeAt(position) else splits[position] = updated
        }
        replaceGroup(group.copy(splits = splits.mapIndexed { i, split -> if (split.order == i) split else split.copy(order = i) }))
    }
}

private fun changedIf(original: TransactionSplit, updated: TransactionSplit): ActionResult =
    if (updated == original) ActionResult.Unchanged else ActionResult.Changed(updated)

private fun DemoLedger.applyAction(action: RuleAction, split: TransactionSplit, isSplitGroup: Boolean, today: LocalDate): ActionResult {
    val value = action.value.trim()
    return when (action.type) {
        "set_category" -> if (value.isEmpty()) {
            ActionResult.Unchanged
        } else {
            val category = categoryNamed(value)
            changedIf(split, split.copy(categoryId = category.id, categoryName = category.name))
        }
        "clear_category" -> changedIf(split, split.copy(categoryId = null, categoryName = null))
        "set_budget" -> {
            val budget = budgets.firstOrNull { it.name.equals(value, ignoreCase = true) }
            if (budget == null || split.type != TransactionType.WITHDRAWAL) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(budgetId = budget.id, budgetName = budget.name))
            }
        }
        "clear_budget" -> changedIf(split, split.copy(budgetId = null, budgetName = null))
        "add_tag" -> if (value.isEmpty() || split.tags.any { it.equals(value, ignoreCase = true) }) {
            ActionResult.Unchanged
        } else {
            ActionResult.Changed(split.copy(tags = split.tags + tagNamed(value).name))
        }
        "remove_tag" -> changedIf(split, split.copy(tags = split.tags.filterNot { it.equals(value, ignoreCase = true) }))
        "remove_all_tags" -> changedIf(split, split.copy(tags = emptyList()))
        "set_description" -> if (value.isEmpty()) ActionResult.Unchanged else changedIf(split, split.copy(description = value))
        // Not in the v6.7.15 catalogue (validation refuses them); kept for completeness.
        "append_description" -> changedIf(split, split.copy(description = split.description + value))
        "prepend_description" -> changedIf(split, split.copy(description = value + split.description))
        "set_notes" -> changedIf(split, split.copy(notes = value.ifEmpty { null }))
        "clear_notes" -> changedIf(split, split.copy(notes = null))
        "link_to_bill" -> {
            val subscription = subscriptions.firstOrNull { it.name.equals(value, ignoreCase = true) }
            if (subscription == null || split.type != TransactionType.WITHDRAWAL) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(subscriptionId = subscription.id, subscriptionName = subscription.name))
            }
        }
        "set_destination_account" -> setDestination(split, value)
        "set_source_account" -> setSource(split, value)
        "set_source_to_cash" -> if (split.type == TransactionType.DEPOSIT) {
            val cash = accountNamed(DEMO_CASH_ACCOUNT_NAME, AccountType.CASH)
            changedIf(split, split.copy(sourceId = cash.id, sourceName = cash.name, sourceType = cash.displayType()))
        } else {
            ActionResult.Unchanged
        }
        "set_destination_to_cash" -> if (split.type == TransactionType.WITHDRAWAL) {
            val cash = accountNamed(DEMO_CASH_ACCOUNT_NAME, AccountType.CASH)
            changedIf(split, split.copy(destinationId = cash.id, destinationName = cash.name, destinationType = cash.displayType()))
        } else {
            ActionResult.Unchanged
        }
        "switch_accounts" -> if (split.type == TransactionType.TRANSFER && !isSplitGroup && split.foreignAmount == null) {
            changedIf(
                split,
                split.copy(
                    sourceId = split.destinationId, sourceName = split.destinationName, sourceType = split.destinationType,
                    destinationId = split.sourceId, destinationName = split.sourceName, destinationType = split.sourceType,
                ),
            )
        } else {
            ActionResult.Unchanged
        }
        "set_amount" -> {
            val amount = parseAmount(value)?.money()
            // Like Firefly III since v6.7.22 (issue 13485): a reconciled split keeps its amount.
            if (amount == null || amount.signum() == 0 || isSplitGroup || split.foreignAmount != null || split.reconciled) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(amount = amount))
            }
        }
        "set_transaction_date" -> {
            val date = parseRuleDate(value, today)
            if (date == null) {
                ActionResult.Unchanged
            } else {
                changedIf(split, split.copy(date = OffsetDateTime.of(date, split.date.toLocalTime(), split.date.offset)))
            }
        }
        "delete_transaction" -> ActionResult.Deleted
        // convert_withdrawal, convert_deposit, convert_transfer and update_piggy are not simulated in the demo.
        else -> ActionResult.Unchanged
    }
}

/** Withdrawals get an expense account (created when missing); deposits and transfers need an existing asset account. */
private fun DemoLedger.setDestination(split: TransactionSplit, name: String): ActionResult {
    if (name.isEmpty()) return ActionResult.Unchanged
    val target = when (split.type) {
        TransactionType.WITHDRAWAL -> accountNamed(name, AccountType.EXPENSE)
        TransactionType.DEPOSIT, TransactionType.TRANSFER ->
            accounts.firstOrNull { it.type == AccountType.ASSET && it.name.equals(name, ignoreCase = true) }
        else -> null
    } ?: return ActionResult.Unchanged
    if (target.id == split.sourceId) return ActionResult.Unchanged
    val ownSide = split.type == TransactionType.DEPOSIT || split.type == TransactionType.TRANSFER
    if (ownSide && target.currency.code != split.currency.code && split.foreignAmount == null) return ActionResult.Unchanged
    return changedIf(split, split.copy(destinationId = target.id, destinationName = target.name, destinationType = target.displayType()))
}

/** Withdrawals and transfers need an existing asset account in the same currency; deposits get a revenue account. */
private fun DemoLedger.setSource(split: TransactionSplit, name: String): ActionResult {
    if (name.isEmpty()) return ActionResult.Unchanged
    val target = when (split.type) {
        TransactionType.DEPOSIT -> accountNamed(name, AccountType.REVENUE)
        TransactionType.WITHDRAWAL, TransactionType.TRANSFER ->
            accounts.firstOrNull { it.type == AccountType.ASSET && it.name.equals(name, ignoreCase = true) }
                ?.takeIf { it.currency.code == split.currency.code }
        else -> null
    } ?: return ActionResult.Unchanged
    if (target.id == split.destinationId) return ActionResult.Unchanged
    return changedIf(split, split.copy(sourceId = target.id, sourceName = target.name, sourceType = target.displayType()))
}
