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
import cz.vymak.lampyris.i18n.AppTexts
import java.time.LocalDate

/*
 * Rules and rule groups of the demo and of the offline mode: CRUD with the server's validation, see
 * docs/API_MANAGEMENT_NOTES.md, section Rules. What the conditions mean is in LedgerRuleConditions.kt, what the actions do
 * in LedgerRuleActions.kt, and when rules run in LedgerRuleRuns.kt.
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
    "date_before", "date_after" -> RuleDate.parse(value, today) != null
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
