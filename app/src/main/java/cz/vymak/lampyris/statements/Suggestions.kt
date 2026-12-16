package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.matching.sameParty
import cz.vymak.lampyris.domain.matching.simplifyParty
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.util.Locale

/*
 * Category, budget and counterparty suggestions for statement rows from the user's own data:
 * - rules the server will run when the transaction is stored, with simple triggers and a set_category / set_budget
 *   action;
 * - earlier transactions with the same counterparty or description: the most frequent category and budget, and the
 *   existing expense or revenue account name, so the import does not create a near-duplicate account.
 */

internal data class Hint(
    val categoryName: String? = null,
    val budgetId: String? = null,
    /** Existing account name of the counterparty. */
    val counterparty: String? = null,
)

/** What earlier transactions say about a counterparty or a description. */
internal class HistoryIndex(groups: List<TransactionGroup>) {

    private class Tally {
        val categories = LinkedHashMap<String, Int>()
        val budgets = LinkedHashMap<String, Int>()
        val parties = LinkedHashMap<String, Int>()

        fun add(other: Tally) {
            other.categories.forEach { (name, count) -> categories.bump(name, count) }
            other.budgets.forEach { (id, count) -> budgets.bump(id, count) }
            other.parties.forEach { (name, count) -> parties.bump(name, count) }
        }
    }

    private val tallies: Map<TransactionType, Map<String, Tally>>

    init {
        val byType = HashMap<TransactionType, LinkedHashMap<String, Tally>>()
        for (split in groups.flatMap { it.splits }) {
            val party = when (split.type) {
                TransactionType.WITHDRAWAL -> split.destinationName
                TransactionType.DEPOSIT -> split.sourceName
                else -> continue
            }
            for (text in setOf(simplifyParty(party), simplifyParty(split.description))) {
                if (text.isEmpty()) continue
                val tally = byType.getOrPut(split.type) { LinkedHashMap() }.getOrPut(text) { Tally() }
                tally.categories.bump(split.categoryName)
                tally.budgets.bump(split.budgetId)
                tally.parties.bump(party.orNullIfBlank())
            }
        }
        tallies = byType
    }

    /** The hint for a row of [type] whose counterparty or description is one of [texts] (first text first). */
    fun lookup(type: TransactionType, texts: List<String?>): Hint? {
        val known = tallies[type] ?: return null
        for (text in texts) {
            val query = simplifyParty(text)
            if (query.isEmpty()) continue
            val found = known[query]?.let(::listOf) ?: known.filterKeys { sameParty(it, query) }.values
            if (found.isEmpty()) continue
            val sum = Tally().apply { found.forEach(::add) }
            return Hint(sum.categories.top(), sum.budgets.top(), sum.parties.top())
        }
        return null
    }

    private companion object {
        fun MutableMap<String, Int>.bump(key: String?, by: Int = 1) {
            if (!key.isNullOrEmpty()) this[key] = (this[key] ?: 0) + by
        }

        fun Map<String, Int>.top(): String? = maxByOrNull { it.value }?.key
    }
}

/** The transaction a rule is tested against; [amount] is positive. */
internal class RuleSubject(
    val type: TransactionType,
    val description: String,
    val sourceName: String,
    val destinationName: String,
    val amount: BigDecimal,
)

internal object RuleHints {

    private val TEXT_TRIGGER = Regex("^(description|source_account|destination_account)_(is|contains|starts|ends)$")

    /** The trigger's result, or null when it is not one this simple evaluator understands. */
    private fun matches(type: String, value: String, subject: RuleSubject): Boolean? {
        TEXT_TRIGGER.find(type)?.destructured?.let { (field, operator) ->
            val actual = when (field) {
                "description" -> subject.description
                "source_account" -> subject.sourceName
                else -> subject.destinationName
            }
            return when (operator) {
                "is" -> actual.equals(value, ignoreCase = true)
                "contains" -> actual.contains(value, ignoreCase = true)
                "starts" -> actual.startsWith(value, ignoreCase = true)
                else -> actual.endsWith(value, ignoreCase = true)
            }
        }
        if (type == USER_ACTION) return true
        if (type == "transaction_type") return value.equals(subject.type.apiValue, ignoreCase = true)
        if (!type.startsWith("amount_")) return null
        val limit = value.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
        val order = subject.amount.compareTo(limit)
        return when (type) {
            "amount_less" -> order < 0
            "amount_more" -> order > 0
            "amount_exactly", "amount_is" -> order == 0
            else -> null
        }
    }

    private fun matches(rule: Rule, subject: RuleSubject): Boolean {
        val results = rule.triggers.filter { it.active }.map { it to matches(it.type, it.value, subject) }
        // An "all triggers" rule with a trigger we cannot evaluate might not match: do not guess.
        if (rule.strict && results.any { it.second == null }) return false
        val known = results.mapNotNull { (trigger, result) -> result?.let { trigger to (it != trigger.prohibited) } }
        if (known.none { (trigger, _) -> trigger.type != USER_ACTION }) return false
        return if (rule.strict) known.all { it.second } else known.any { it.second }
    }

    /**
     * Category and budget that the first matching rules set (a matching rule with stop_processing ends the search).
     * Rules name budgets; [budgets] give their ids. Null when no rule says anything.
     */
    fun of(rules: List<Rule>, budgets: List<Suggestion>, subject: RuleSubject): Hint? {
        var category: String? = null
        var budget: String? = null
        for (rule in rules) {
            if (!rule.active || rule.moment != RuleTriggerMoment.STORE || !matches(rule, subject)) continue
            for (action in rule.actions.filter { it.active }) {
                val value = action.value.trim()
                when (action.type) {
                    "set_category" -> if (category == null) category = value
                    "clear_category" -> if (category == null) category = ""
                    "set_budget" -> if (budget == null) {
                        budget = budgets.firstOrNull { it.name.lowercase(Locale.ROOT) == value.lowercase(Locale.ROOT) }?.id
                    }
                    "clear_budget" -> if (budget == null) budget = ""
                }
            }
            if (rule.stopProcessing) break
        }
        if (category == null && budget == null) return null
        return Hint(categoryName = category.orNullIfBlank(), budgetId = budget.orNullIfBlank())
    }

    private const val USER_ACTION = "user_action"
}
