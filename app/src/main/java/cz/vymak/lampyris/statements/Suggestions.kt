package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.matching.isCashAccountName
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

/** An existing account by its id and name: a payee and a loan may have the same name. */
internal data class Party(val id: String?, val name: String)

internal data class Hint(
    val categoryName: String? = null,
    val budgetId: String? = null,
    /** The existing account of the counterparty. */
    val counterparty: Party? = null,
    /** The accounts of all those transactions, the most frequent first. */
    val parties: List<Party> = emptyList(),
)

/** What earlier transactions say about a counterparty or a description. */
internal class HistoryIndex(groups: List<TransactionGroup>) {

    private class Tally {
        val categories = LinkedHashMap<String, Int>()
        val budgets = LinkedHashMap<String, Int>()
        val parties = LinkedHashMap<Party, Int>()

        /** The bank's names in descriptions like "name – note", the way the ČSOB statement is read. */
        val named = HashSet<String>()

        /** The name of the cash account, when a payment without a payee is among them. */
        var cash: String? = null

        /** Only the parties that count as [isNamed]. */
        fun add(other: Tally, isNamed: (Party) -> Boolean) {
            other.categories.forEach { (name, count) -> categories.bump(name, count) }
            other.budgets.forEach { (id, count) -> budgets.bump(id, count) }
            other.parties.forEach { (party, count) -> if (isNamed(party)) parties.bump(party, count) }
        }
    }

    private val tallies: Map<TransactionType, Map<String, Tally>>

    init {
        val byType = HashMap<TransactionType, LinkedHashMap<String, Tally>>()
        for (split in groups.flatMap { it.splits }) {
            val (id, name) = when (split.type) {
                TransactionType.WITHDRAWAL -> split.destinationId to split.destinationName
                TransactionType.DEPOSIT -> split.sourceId to split.sourceName
                else -> continue
            }
            // Entered without a payee: that says nothing about a shop, see [lookup].
            val party = name.takeUnless(::isCashAccountName)
            val bankName = split.description.substringBefore(" – ", missingDelimiterValue = "").let(::simplifyParty)
            for (text in setOf(simplifyParty(party), simplifyParty(split.description))) {
                if (text.isEmpty()) continue
                val tally = byType.getOrPut(split.type) { LinkedHashMap() }.getOrPut(text) { Tally() }
                tally.categories.bump(split.categoryName?.ifEmpty { null })
                tally.budgets.bump(split.budgetId?.ifEmpty { null })
                tally.parties.bump(party.orNullIfBlank()?.let { Party(id, it) })
                if (bankName.isNotEmpty()) tally.named += bankName
                if (party == null) tally.cash = name.orNullIfBlank()
            }
        }
        tallies = byType
    }

    /**
     * The hint for a row of [type] whose [counterparty] or else [description] is known. A payment that only had the same
     * text gives its category and budget but not its payee: whom I paid back for a lunch says nothing about whom the bank
     * names now. Its payee counts for a row without a counterparty, or when the bank's name was its description (alone or
     * before a note) and the user has given the account another name. The cash account is one only for a row without a
     * counterparty and with the very same description, like a withdrawal from a cash machine: a payment that somebody has
     * once entered without a payee must not turn a shop into cash.
     */
    fun lookup(type: TransactionType, counterparty: String?, description: String?): Hint? {
        val known = tallies[type] ?: return null
        val bankName = simplifyParty(counterparty)
        for (text in listOf(counterparty, description)) {
            val query = simplifyParty(text)
            if (query.isEmpty()) continue
            val found = known[query]?.let { mapOf(query to it) } ?: known.filterKeys { sameParty(it, query) }
            if (found.isEmpty()) continue
            val sum = Tally()
            for ((key, tally) in found) {
                val isNamed = bankName.isEmpty() || key == bankName || bankName in tally.named
                sum.add(tally) { isNamed || sameParty(it.name, bankName) }
            }
            val parties = sum.parties.byCount()
            val cash = if (counterparty.isNullOrBlank()) known[query]?.cash else null
            return Hint(sum.categories.top(), sum.budgets.top(), parties.firstOrNull() ?: cash?.let { Party(null, it) }, parties)
        }
        return null
    }

    /**
     * The id of the account that every payment of [type] with the very same [description] went to (or came from), if there
     * is just one.
     */
    fun onlyPartyOf(type: TransactionType, description: String?): String? =
        tallies[type]?.get(simplifyParty(description))?.takeIf { it.cash == null }?.parties?.keys?.singleOrNull()?.id

    private companion object {
        fun <K : Any> MutableMap<K, Int>.bump(key: K?, by: Int = 1) {
            if (key != null) this[key] = (this[key] ?: 0) + by
        }

        fun <K> Map<K, Int>.byCount(): List<K> = entries.sortedByDescending { it.value }.map { it.key }

        fun <K> Map<K, Int>.top(): K? = byCount().firstOrNull()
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
            // The limit itself counts, as for the rules that run on the stored transaction.
            "amount_less" -> order <= 0
            "amount_more" -> order >= 0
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
     * Category and budget that [rules] (those of active groups only, in the order they run in) leave on the transaction: a
     * later rule replaces what an earlier one has set, unless its action does nothing (no category name, an unknown
     * budget), and stop_processing ends only the rule's own group. Rules name budgets; [budgets] give their ids. Null when
     * no rule says anything.
     */
    fun of(rules: List<Rule>, budgets: List<Suggestion>, subject: RuleSubject): Hint? {
        var category: String? = null
        var budget: String? = null
        val stoppedGroups = HashSet<String>()
        for (rule in rules) {
            if (!rule.active || rule.moment != RuleTriggerMoment.STORE || rule.groupId in stoppedGroups) continue
            if (!matches(rule, subject)) continue
            for (action in rule.actions.filter { it.active }) {
                val value = action.value.trim()
                when (action.type) {
                    "set_category" -> if (value.isNotEmpty()) category = value
                    "clear_category" -> category = ""
                    "set_budget" ->
                        budgets.firstOrNull { it.name.lowercase(Locale.ROOT) == value.lowercase(Locale.ROOT) }?.id?.let { budget = it }
                    "clear_budget" -> budget = ""
                }
            }
            if (rule.stopProcessing) stoppedGroups += rule.groupId
        }
        if (category == null && budget == null) return null
        return Hint(categoryName = category.orNullIfBlank(), budgetId = budget.orNullIfBlank())
    }

    private const val USER_ACTION = "user_action"
}
