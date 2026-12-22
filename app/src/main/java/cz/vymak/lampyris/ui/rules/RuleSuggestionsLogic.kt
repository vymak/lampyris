package cz.vymak.lampyris.ui.rules

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.ai.PrivacyMask
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import java.time.LocalDate
import cz.vymak.lampyris.domain.ai.RuleSuggestion as AiRuleSuggestion

/*
 * Pure logic of "Navrhnout pravidla pomocí AI" (docs/PHASE4_NOTES.md F2): which transactions are sent (minimised and
 * masked), how a proposal matches the loaded transactions locally (Firefly III v6.7.15 trigger semantics), validation
 * of the values the user edits, duplicates and conflicts, and the RuleDraft that is finally created.
 */

/** The period choices of the suggestions screen: the last 30 / 90 / 180 days up to today (inclusive). */
enum class SuggestionPeriod(val days: Int) {
    DAYS_30(30),
    DAYS_90(90),
    DAYS_180(180),
    ;

    fun toPeriod(today: LocalDate): Period = Period(today.minusDays(days - 1L), today)
}

/** One uncategorised transaction of the batch: the local id sent to the AI, its group and the split it stands for. */
@Immutable
data class SuggestionEntry(val localId: String, val group: TransactionGroup, val split: TransactionSplit)

/** What is sent to the AI ([candidates]) and what stays on the phone to point back to the transactions ([entries]). */
@Immutable
data class SuggestionBatch(val entries: List<SuggestionEntry>, val candidates: List<RuleCandidate>) {
    private val byLocalId: Map<String, SuggestionEntry> = entries.associateBy { it.localId }

    fun entry(localId: String): SuggestionEntry? = byLocalId[localId]

    val isEmpty: Boolean get() = entries.isEmpty()

    companion object {
        val EMPTY = SuggestionBatch(emptyList(), emptyList())
    }
}

/** Where a suggestion is in the creation. */
sealed interface SuggestionStatus {
    data object Idle : SuggestionStatus
    data object Creating : SuggestionStatus
    data class Created(val ruleId: String, val title: String) : SuggestionStatus

    /** [sent] is the rule that was asked for: it may be on the server when only the answer was lost. */
    data class Failed(val error: Throwable, val sent: RuleDraft? = null) : SuggestionStatus
}

/**
 * One AI proposal as the user reviews it. [triggerValue] and [actionValue] are what the user sees and edits (not
 * normalized yet); the errors are string resources, recomputed after every edit.
 */
@Immutable
data class SuggestionItem(
    val key: Int,
    val aiTitle: String,
    val triggerType: String,
    val triggerValue: String,
    val actionType: String,
    val actionValue: String,
    /** 0..1. */
    val confidence: Double,
    /** Local ids of the batch entries the AI gave as examples. */
    val exampleIds: List<String>,
    /** Group ids of the loaded transactions the (edited) rule matches, newest first. */
    val matchGroupIds: List<String>,
    val selected: Boolean,
    val expanded: Boolean = false,
    /** The user changed the trigger or the action value: the title follows the values. */
    val edited: Boolean = false,
    @StringRes val triggerError: Int? = null,
    @StringRes val actionError: Int? = null,
    /** Title of an existing rule with the same condition and action. */
    val duplicateOf: String? = null,
    /** A selected suggestion setting a different category matches some of the same transactions. */
    val conflict: Boolean = false,
    val status: SuggestionStatus = SuggestionStatus.Idle,
) {
    /** The rule title: the AI's one, or "value → action value" after an edit; made unique only when created. */
    val title: String
        get() = if (edited || aiTitle.isBlank()) RuleSuggestionLogic.autoTitle(triggerValue, actionValue) else aiTitle

    val isCreated: Boolean get() = status is SuggestionStatus.Created
    val hasErrors: Boolean get() = triggerError != null || actionError != null

    /**
     * The conditions that are created: the proposal's one, "type is withdrawal" for a budget (withdrawals only), and
     * the [guardTrigger] "has no category" / "has no budget".
     */
    fun triggers(): List<RuleTrigger> = buildList {
        add(RuleTrigger(type = triggerType, value = RuleValues.normalizeTrigger(triggerType, triggerValue)))
        if (needsWithdrawalQualifier) add(RuleTrigger(type = TRANSACTION_TYPE, value = TransactionType.WITHDRAWAL.apiValue))
        guardTrigger?.let { add(RuleTrigger(type = it, value = RuleValues.normalizeTrigger(it, ""))) }
    }

    /**
     * "has_no_category" for a category rule, "has_no_budget" for a budget rule, null otherwise. A deliberate addition to
     * the example rule of docs/PHASE4_NOTES.md F2.7: the proposals are made from uncategorised transactions only, so
     * their rules must never replace a category or budget the user already chose, neither when they are applied to
     * existing transactions nor when a new transaction with a chosen category is saved (Firefly III's set_category and
     * set_budget overwrite).
     */
    val guardTrigger: String?
        get() = when (actionType) {
            SET_CATEGORY -> HAS_NO_CATEGORY
            SET_BUDGET -> HAS_NO_BUDGET
            else -> null
        }

    fun actions(): List<RuleAction> =
        listOf(RuleAction(type = actionType, value = RuleValues.normalizeAction(actionType, actionValue)))

    /** Budgets apply to withdrawals only, so a budget rule gets the qualifier "transaction type is withdrawal". */
    val needsWithdrawalQualifier: Boolean
        get() = actionType == SET_BUDGET && triggerType != TRANSACTION_TYPE

    /** A rule object for the Czech summary ("Když popis obsahuje „ROHLIK“ → kategorie Potraviny"). */
    fun previewRule(): Rule = Rule(
        id = "",
        groupId = "",
        groupTitle = null,
        title = title,
        description = null,
        order = 0,
        active = true,
        strict = true,
        stopProcessing = false,
        moment = RuleTriggerMoment.STORE,
        triggers = triggers(),
        actions = actions(),
    )

    fun toDraft(groupId: String, title: String): RuleDraft = RuleDraft(
        groupId = groupId,
        title = title,
        description = null,
        active = true,
        strict = true,
        stopProcessing = false,
        moment = RuleTriggerMoment.STORE,
        triggers = triggers(),
        actions = actions(),
    )

    companion object {
        const val SET_CATEGORY = "set_category"
        const val SET_BUDGET = "set_budget"
        const val ADD_TAG = "add_tag"
        const val SET_DESCRIPTION = "set_description"
        const val TRANSACTION_TYPE = "transaction_type"
        const val HAS_NO_CATEGORY = "has_no_category"
        const val HAS_NO_BUDGET = "has_no_budget"
    }
}

/** The field of a matched transaction a rule action would replace. */
enum class OverwriteField { CATEGORY, BUDGET }

/** A transaction the created rules match whose [field] is already set to [currentValue] and would become [newValue]. */
@Immutable
data class ApplyOverwrite(
    val groupId: String,
    val description: String,
    val field: OverwriteField,
    val currentValue: String,
    val newValue: String,
)

/** Reference data the review needs: allowed names, existing rules (titles, duplicates). */
@Immutable
data class SuggestionReference(
    val categories: List<String> = emptyList(),
    val budgets: List<String> = emptyList(),
    val existingRules: List<Rule> = emptyList(),
)

object RuleSuggestionLogic {

    /** Most transactions sent in one request (docs/PHASE4_NOTES.md F2.2). */
    const val MAX_CANDIDATES: Int = 100

    /** Deposits always get at least this share of [MAX_CANDIDATES] when there are enough of them. */
    const val MIN_DEPOSITS: Int = 20

    /** Longest description sent (after masking). */
    const val MAX_SENT_TEXT: Int = 200

    /** Suggestions below this confidence are not preselected. */
    const val PRESELECT_CONFIDENCE: Double = 0.5

    /** Firefly III's account type names in transactions (types, never localised; the cash account is "Cash account"). */
    private const val EXPENSE_ACCOUNT_TYPE = "Expense account"
    private const val REVENUE_ACCOUNT_TYPE = "Revenue account"

    private val IBAN = Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]){10,30}\\b")
    private val CZ_ACCOUNT = Regex("(?<!\\d)(?:\\d{1,6}-)?\\d{2,10}/\\d{4}(?!\\d)")
    private val EMAIL = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
    private val DIGIT_RUN = Regex("\\d[\\d *\\-/.]*\\d")
    private val WHITESPACE = Regex("\\s+")

    /** The search for uncategorised transactions of one type in [period] (all terms ANDed, dates inclusive). */
    fun searchQuery(type: TransactionType, period: Period): String =
        "type:${type.apiValue} has_no_category:true date_after:${period.start} date_before:${period.end}"

    /**
     * The split of [group] the suggestions use: its first withdrawal or deposit split without a category, or null.
     * Search and list pages hold only some splits of a split group; the merged copy is enough here.
     */
    fun candidateSplit(group: TransactionGroup): TransactionSplit? =
        group.splits.sortedBy { it.order }.firstOrNull { split ->
            split.categoryName.isNullOrBlank() &&
                (split.type == TransactionType.WITHDRAWAL || split.type == TransactionType.DEPOSIT)
        }

    /**
     * The other party: the expense account of a withdrawal, the revenue account of a deposit. Null for cash, transfers
     * and the user's own accounts (a withdrawal to a loan, debt or mortgage names the user's liability).
     */
    fun counterparty(split: TransactionSplit): String? {
        val (name, type, expected) = when (split.type) {
            TransactionType.WITHDRAWAL -> Triple(split.destinationName, split.destinationType, EXPENSE_ACCOUNT_TYPE)
            TransactionType.DEPOSIT -> Triple(split.sourceName, split.sourceType, REVENUE_ACCOUNT_TYPE)
            else -> return null
        }
        if (!type.equals(expected, ignoreCase = true)) return null
        return name?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Hides account numbers, IBANs, e-mails and long digit runs (cards, variable symbols, phone numbers, dates) before
     * text leaves the phone; collapses whitespace. Short numbers ("ALBERT 0123") stay. The placeholders are those of
     * [PrivacyMask] in the UI language ("[účet]", "[číslo]" or "[account]", "[number]").
     */
    fun mask(text: String): String {
        val account = PrivacyMask.ACCOUNT_TOKEN
        val email = PrivacyMask.EMAIL_TOKEN
        val number = PrivacyMask.NUMBER_TOKEN
        return text
            .replace(IBAN) { PrivacyMask.IBAN_TOKEN }
            .replace(CZ_ACCOUNT) { account }
            .replace(EMAIL) { email }
            .replace(DIGIT_RUN) { match -> if (match.value.count(Char::isDigit) >= 6) number else match.value }
            .replace(WHITESPACE, " ")
            .trim()
    }

    /**
     * True when [value] contains one of the placeholders of [mask] in any UI language (it would never match a real
     * description).
     */
    fun containsMaskToken(value: String): Boolean = PrivacyMask.ALL_TOKENS.any { value.contains(it, ignoreCase = true) }

    /**
     * At most [limit] groups, newest first: withdrawals and deposits each already newest first; deposits keep at
     * least [minDeposits] places when there are that many.
     */
    fun combine(
        withdrawals: List<TransactionGroup>,
        deposits: List<TransactionGroup>,
        limit: Int = MAX_CANDIDATES,
        minDeposits: Int = MIN_DEPOSITS,
    ): List<TransactionGroup> {
        val depositQuota = minOf(deposits.size, maxOf(limit - withdrawals.size, minOf(minDeposits, limit)))
        val takenDeposits = deposits.take(depositQuota)
        val takenWithdrawals = withdrawals.take((limit - takenDeposits.size).coerceAtLeast(0))
        return (takenWithdrawals + takenDeposits)
            .distinctBy { it.id }
            .sortedWith(compareByDescending<TransactionGroup> { it.date }.thenByDescending { it.id.toLongOrNull() ?: 0L })
    }

    /**
     * The batch for the AI: one candidate per group (its [candidateSplit]) with a local id "1".."N" (never the Firefly
     * id), the masked description, the masked counterparty, the amount and the type. Nothing else is sent.
     */
    fun buildBatch(groups: List<TransactionGroup>, limit: Int = MAX_CANDIDATES): SuggestionBatch {
        val entries = ArrayList<SuggestionEntry>()
        val candidates = ArrayList<RuleCandidate>()
        for (group in groups) {
            if (entries.size >= limit) break
            val split = candidateSplit(group) ?: continue
            val localId = (entries.size + 1).toString()
            entries += SuggestionEntry(localId, group, split)
            candidates += RuleCandidate(
                id = localId,
                description = mask(split.description).take(MAX_SENT_TEXT),
                counterparty = counterparty(split)?.let { mask(it).take(MAX_SENT_TEXT) }?.takeIf { it.isNotEmpty() },
                amount = split.amount.abs(),
                type = split.type.apiValue,
            )
        }
        return SuggestionBatch(entries, candidates)
    }

    // ---- Local matching (Firefly III v6.7.15 semantics, docs/PHASE4_NOTES.md F2.5 and the reviewer corrections) ----

    /**
     * Whether a trigger matches [entry] as the server would: description contains/starts are case-insensitive on the
     * description or the group title; description_is is exact (PostgreSQL '='); account names compare with PHP
     * strtolower (ASCII only); amount_less/amount_more are inclusive. Null for trigger types not evaluated here.
     */
    fun matches(triggerType: String, rawValue: String, entry: SuggestionEntry): Boolean? {
        val value = RuleValues.normalizeTrigger(triggerType, rawValue)
        if (value.isEmpty()) return false
        val split = entry.split
        val title = entry.group.title?.takeIf { it.isNotBlank() }
        return when (triggerType) {
            "description_contains" ->
                split.description.contains(value, ignoreCase = true) || title?.contains(value, ignoreCase = true) == true
            "description_starts" ->
                split.description.startsWith(value, ignoreCase = true) || title?.startsWith(value, ignoreCase = true) == true
            "description_ends" ->
                split.description.endsWith(value, ignoreCase = true) || title?.endsWith(value, ignoreCase = true) == true
            "description_is" -> split.description == value || title == value
            "destination_account_is" -> split.destinationName?.asciiLower() == value.asciiLower()
            "destination_account_contains" -> split.destinationName?.asciiLower()?.contains(value.asciiLower()) == true
            "destination_account_starts" -> split.destinationName?.asciiLower()?.startsWith(value.asciiLower()) == true
            "source_account_is" -> split.sourceName?.asciiLower() == value.asciiLower()
            "source_account_contains" -> split.sourceName?.asciiLower()?.contains(value.asciiLower()) == true
            "source_account_starts" -> split.sourceName?.asciiLower()?.startsWith(value.asciiLower()) == true
            "amount_less" -> value.toBigDecimalOrNull()?.let { split.amount.abs() <= it } ?: false
            "amount_more" -> value.toBigDecimalOrNull()?.let { split.amount.abs() >= it } ?: false
            "amount_is" -> value.toBigDecimalOrNull()?.let { split.amount.abs().compareTo(it) == 0 } ?: false
            SuggestionItem.TRANSACTION_TYPE -> split.type.apiValue == value.lowercase()
            SuggestionItem.HAS_NO_CATEGORY -> split.categoryName.isNullOrBlank()
            SuggestionItem.HAS_NO_BUDGET -> split.budgetId.isNullOrBlank() && split.budgetName.isNullOrBlank()
            else -> null
        }
    }

    /**
     * Group ids of the batch transactions the suggestion matches (with the withdrawal qualifier of budget rules and the
     * guard against an existing category or budget), newest first. When the proposal's own trigger type is not
     * evaluated locally, the AI's examples stand in for it.
     */
    fun localMatches(item: SuggestionItem, batch: SuggestionBatch): List<String> {
        val evaluated = batch.entries.map { entry ->
            entry to matches(item.triggerType, item.triggerValue, entry)
        }
        val matched = if (evaluated.any { it.second == null }) {
            item.exampleIds.mapNotNull { batch.entry(it) }
        } else {
            evaluated.filter { it.second == true }.map { it.first }
        }
        val extra = item.triggers().drop(1)
        return matched
            .filter { entry -> extra.all { matches(it.type, it.value, entry) != false } }
            .map { it.group.id }
            .distinct()
    }

    /**
     * Whether [rule] matches the split of [entry] as far as it can be told here (strict = all active conditions, else
     * any; "prohibited" negates). A condition that is not evaluated locally counts as matching.
     */
    fun ruleMatches(rule: Rule, entry: SuggestionEntry): Boolean {
        val results = rule.triggers.filter { it.active }.map { trigger ->
            matches(trigger.type, trigger.value, entry)?.let { it != trigger.prohibited }
        }
        if (results.isEmpty()) return true
        return if (rule.strict) results.all { it != false } else results.any { it != false }
    }

    /**
     * The transactions of [groups] (the dry run of [rule]) whose category or budget the rule would replace with a
     * different one: an active set_category / set_budget with a fixed value (expressions cannot be known here), budgets
     * on withdrawals only. Only the splits the rule matches ([ruleMatches]) count, so a split group is not reported for
     * the category of a split the rule leaves alone. One entry per transaction and field.
     */
    fun overwrites(rule: Rule, groups: List<TransactionGroup>): List<ApplyOverwrite> {
        val actions = rule.actions.filter { it.active }
        val category = actions.lastOrNull { it.type == SuggestionItem.SET_CATEGORY }?.fixedValue()
        val budget = actions.lastOrNull { it.type == SuggestionItem.SET_BUDGET }?.fixedValue()
        if (category == null && budget == null) return emptyList()
        val result = ArrayList<ApplyOverwrite>()
        for (group in groups) {
            for (split in group.splits) {
                if (!ruleMatches(rule, SuggestionEntry(localId = "", group = group, split = split))) continue
                val description = split.description.ifBlank { group.displayTitle }
                val currentCategory = split.categoryName?.trim().orEmpty()
                if (category != null && currentCategory.isNotEmpty() && !currentCategory.equals(category, ignoreCase = true)) {
                    result += ApplyOverwrite(group.id, description, OverwriteField.CATEGORY, currentCategory, category)
                }
                val currentBudget = split.budgetName?.trim().orEmpty()
                if (budget != null && split.type == TransactionType.WITHDRAWAL && currentBudget.isNotEmpty() &&
                    !currentBudget.equals(budget, ignoreCase = true)
                ) {
                    result += ApplyOverwrite(group.id, description, OverwriteField.BUDGET, currentBudget, budget)
                }
            }
        }
        return result.distinctBy { it.groupId to it.field }
    }

    private fun RuleAction.fixedValue(): String? =
        value.trim().takeIf { it.isNotEmpty() && !RuleValues.isExpression(it) }

    /**
     * A created suggestion checked against the current [rules]: back to an unselected proposal when its rule was deleted
     * meanwhile (e.g. through "Otevřít pravidlo"), with the server's title when the rule was renamed.
     */
    fun syncCreated(item: SuggestionItem, rules: List<Rule>): SuggestionItem {
        val created = item.status as? SuggestionStatus.Created ?: return item
        val rule = rules.firstOrNull { it.id == created.ruleId }
            ?: return item.copy(status = SuggestionStatus.Idle, selected = false)
        return if (rule.title == created.title) item else item.copy(status = created.copy(title = rule.title))
    }

    /**
     * A failed proposal whose rule is among [rules] after all (only the answer was lost) becomes created, so that it is
     * not created again under another title. One the user has changed since is another rule and stays as it is.
     */
    fun recoverSent(item: SuggestionItem, rules: List<Rule>): SuggestionItem {
        val sent = (item.status as? SuggestionStatus.Failed)?.sent ?: return item
        if (item.triggers() != sent.triggers || item.actions() != sent.actions) return item
        val rule = rules.findSent(sent) ?: return item
        return item.copy(status = SuggestionStatus.Created(rule.id, rule.title), selected = false)
    }

    // ---- Titles ----

    /** "ROHLIK → Potraviny" (max 100 characters). */
    fun autoTitle(triggerValue: String, actionValue: String): String {
        val trigger = triggerValue.trim().replace(WHITESPACE, " ")
        val action = actionValue.trim().replace(WHITESPACE, " ")
        val title = when {
            trigger.isEmpty() -> action
            action.isEmpty() -> trigger
            else -> "$trigger → $action"
        }
        return title.take(RuleCatalog.MAX_TITLE_LENGTH).trim()
    }

    /**
     * [title] trimmed to 100 characters and made unique against [taken] (case-insensitive; rule titles are unique per
     * user): "Albert → Jídlo", "Albert → Jídlo (2)", ...
     */
    fun uniqueTitle(title: String, taken: Collection<String>): String {
        val takenKeys = taken.mapTo(HashSet()) { it.trim().lowercase() }
        val base = title.trim().replace(WHITESPACE, " ").ifEmpty { "?" }.take(RuleCatalog.MAX_TITLE_LENGTH).trim()
        if (base.lowercase() !in takenKeys) return base
        var n = 2
        while (true) {
            val suffix = " ($n)"
            val candidate = base.take(RuleCatalog.MAX_TITLE_LENGTH - suffix.length).trimEnd() + suffix
            if (candidate.lowercase() !in takenKeys) return candidate
            n++
        }
    }

    // ---- Validation ----

    /** Problem with the (raw, edited) trigger value, as a string resource; null when it can be created. */
    @StringRes
    fun triggerError(triggerType: String, rawValue: String): Int? {
        val value = RuleValues.normalizeTrigger(triggerType, rawValue)
        if (containsMaskToken(value)) return R.string.rules_ai_error_masked
        return RuleValues.validateTrigger(triggerType, value)?.messageRes
    }

    /** Problem with the action value; categories and budgets must be one of the existing names. */
    @StringRes
    fun actionError(actionType: String, rawValue: String, reference: SuggestionReference): Int? {
        val value = RuleValues.normalizeAction(actionType, rawValue)
        RuleValues.validateAction(actionType, value)?.let { return it.messageRes }
        if (containsMaskToken(value)) return R.string.rules_ai_error_masked
        return when (actionType) {
            SuggestionItem.SET_CATEGORY ->
                if (canonicalName(value, reference.categories) == null) R.string.rules_ai_error_unknown_category else null
            SuggestionItem.SET_BUDGET ->
                if (canonicalName(value, reference.budgets) == null) R.string.rules_ai_error_unknown_budget else null
            else -> null
        }
    }

    /** The existing name equal to [value] (exactly, else ignoring case), or null. */
    fun canonicalName(value: String, names: List<String>): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        return names.firstOrNull { it == trimmed } ?: names.firstOrNull { it.equals(trimmed, ignoreCase = true) }
    }

    /** An existing rule with an active trigger of the same type and value and an active action of the same type and value. */
    fun duplicateOf(item: SuggestionItem, rules: List<Rule>): Rule? {
        val triggerValue = RuleValues.normalizeTrigger(item.triggerType, item.triggerValue)
        val actionValue = RuleValues.normalizeAction(item.actionType, item.actionValue)
        return rules.firstOrNull { rule ->
            rule.triggers.any { it.active && !it.prohibited && it.type == item.triggerType && it.value.equals(triggerValue, ignoreCase = true) } &&
                rule.actions.any { it.active && it.type == item.actionType && it.value.equals(actionValue, ignoreCase = true) }
        }
    }

    /** Recomputes the errors, matches and duplicate of [item] after an edit or new reference data. */
    fun revalidate(item: SuggestionItem, batch: SuggestionBatch, reference: SuggestionReference): SuggestionItem {
        if (item.isCreated) return item
        val matches = localMatches(item, batch)
        return item.copy(
            triggerError = triggerError(item.triggerType, item.triggerValue),
            actionError = actionError(item.actionType, item.actionValue, reference),
            matchGroupIds = matches,
            duplicateOf = duplicateOf(item, reference.existingRules)?.title,
        )
    }

    /** Marks selected category suggestions that share a transaction with a selected one setting another category. */
    fun withConflicts(items: List<SuggestionItem>): List<SuggestionItem> {
        val categoryItems = items.filter { it.selected && it.actionType == SuggestionItem.SET_CATEGORY }
        return items.map { item ->
            val conflict = item.selected && item.actionType == SuggestionItem.SET_CATEGORY && categoryItems.any { other ->
                other.key != item.key &&
                    !other.actionValue.trim().equals(item.actionValue.trim(), ignoreCase = true) &&
                    other.matchGroupIds.any { it in item.matchGroupIds }
            }
            if (conflict == item.conflict) item else item.copy(conflict = conflict)
        }
    }

    /**
     * Turns the AI's proposals into review items: values trimmed, category/budget names canonicalised, validated,
     * matched locally; preselected when confident, valid, matching something and not a duplicate. A description
     * rewrite is never preselected (it changes the bank text other rules match on).
     */
    fun buildItems(
        suggestions: List<AiRuleSuggestion>,
        batch: SuggestionBatch,
        reference: SuggestionReference,
    ): List<SuggestionItem> {
        val items = suggestions.mapIndexed { index, suggestion ->
            val actionValue = when (suggestion.actionType) {
                SuggestionItem.SET_CATEGORY -> canonicalName(suggestion.actionValue, reference.categories)
                SuggestionItem.SET_BUDGET -> canonicalName(suggestion.actionValue, reference.budgets)
                else -> null
            } ?: suggestion.actionValue.trim()
            val draft = SuggestionItem(
                key = index,
                aiTitle = suggestion.title.trim().replace(WHITESPACE, " ").take(RuleCatalog.MAX_TITLE_LENGTH),
                triggerType = suggestion.triggerType,
                triggerValue = suggestion.triggerValue.trim(),
                actionType = suggestion.actionType,
                actionValue = actionValue,
                confidence = suggestion.confidence.takeUnless { it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.0,
                exampleIds = suggestion.exampleIds.filter { batch.entry(it) != null }.distinct(),
                matchGroupIds = emptyList(),
                selected = false,
            )
            val checked = revalidate(draft, batch, reference)
            checked.copy(
                selected = checked.confidence >= PRESELECT_CONFIDENCE &&
                    !checked.hasErrors &&
                    checked.duplicateOf == null &&
                    checked.matchGroupIds.isNotEmpty() &&
                    checked.actionType != SuggestionItem.SET_DESCRIPTION,
            )
        }
        return withConflicts(items)
    }
}

/** Like PHP strtolower since 8.2: folds ASCII letters only, so "ČEZ" becomes "Čez", never "čez". */
internal fun String.asciiLower(): String {
    val chars = CharArray(length)
    for (i in indices) {
        val c = this[i]
        chars[i] = if (c in 'A'..'Z') (c + 32) else c
    }
    return String(chars)
}
