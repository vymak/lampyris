package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.TransactionGroup
import java.time.LocalDate
import java.util.Locale

/**
 * The search of the demo and of the offline mode. It only reads the query; like on the server its operators are the
 * conditions of the rules, evaluated by the same code ([conditionOf]), so the two cannot disagree:
 * - `operator:value` or `operator:"value with spaces"`, with every operator of Firefly III and its aliases
 *   ([OPERATORS]), e.g. `category_is:Rent`, `amount_more:100`, `date_after:2026-12-01`, `has_no_category:true`;
 * - other words and "quoted phrases": text anywhere in the description, the group title, the category, the budget, the
 *   names of both accounts, the notes and the tags, ignoring case. The server searches only description and title;
 * - a leading `-` negates the term.
 *
 * All terms must match the same split, and of a split transaction only the splits that match are found. Text with a
 * colon that is no operator (12:30) stays text. An operator whose value cannot be read (`amount_more:abc`) finds nothing.
 */
internal object DemoSearch {

    /** One term of a query. */
    sealed interface Term {
        data class Condition(val trigger: RuleTrigger) : Term

        /** [needle] is lowercase. */
        data class Text(val needle: String, val negated: Boolean) : Term
    }

    /**
     * Every key understood before the colon (lowercase) -> the canonical key of the rule condition: the 144 canonical
     * ones and the 90 aliases of Firefly III's config/search.php (v6.7.15), and `date_from` and `date_to`, which only
     * this search has.
     */
    val OPERATORS: Map<String, String> = buildMap {
        (DemoRuleCatalog.noValueTriggers + DemoRuleCatalog.valueTriggers).forEach { put(it, it) }
        fun alias(key: String, vararg aliases: String) = aliases.forEach { put(it, key) }
        alias("transaction_type", "type")
        alias("description_is", "description")
        alias("notes_is", "notes_are")
        alias("notes_contains", "notes", "notes_contain")
        alias("notes_starts", "notes_start")
        alias("notes_ends", "notes_end")
        alias("any_notes", "has_notes", "has_any_notes")
        for (suffix in DemoRuleCatalog.textSuffixes) {
            alias("source_account$suffix", "from_account$suffix")
            alias("source_account_nr$suffix", "from_account_nr$suffix")
            alias("destination_account$suffix", "to_account$suffix")
            alias("destination_account_nr$suffix", "to_account_nr$suffix")
            alias("bill$suffix", "subscription$suffix")
        }
        alias("source_account_contains", "source", "from")
        alias("destination_account_contains", "destination", "to")
        alias("category_contains", "category")
        alias("budget_contains", "budget")
        alias("bill_contains", "bill", "subscription")
        alias("has_any_bill", "has_any_subscription")
        alias("has_no_bill", "has_no_subscription")
        alias("tag_is", "tag")
        alias("external_id_contains", "external_id")
        alias("any_external_id", "has_any_external_id")
        alias("internal_reference_contains", "internal_reference")
        alias("external_url_contains", "external_url")
        alias("any_external_url", "has_any_external_url")
        alias("amount_is", "amount", "amount_exactly")
        alias("amount_less", "less", "amount_max")
        alias("amount_more", "more", "amount_min")
        alias("foreign_amount_is", "foreign_amount")
        alias("foreign_amount_less", "foreign_amount_max")
        alias("foreign_amount_more", "foreign_amount_min")
        alias("attachment_name_is", "attachment", "attachment_is", "attachment_name")
        alias("attachment_notes_are", "attachment_notes")
        alias("attachment_notes_contains", "attachment_notes_contain")
        alias("attachment_notes_starts", "attachment_notes_start")
        alias("attachment_notes_ends", "attachment_notes_end")
        for (date in DATES) alias("${date}_on", date, "${date}_is")
        alias("date_on", "on")
        alias("date_before", "before", "date_to")
        alias("date_after", "after", "date_from")
        for (time in listOf("created", "updated")) {
            alias("${time}_at_on", "${time}_on", "${time}_on_on")
            alias("${time}_at_before", "${time}_on_before")
            alias("${time}_at_after", "${time}_on_after")
        }
    }

    /** The terms of [query]; none for a blank one. */
    fun parse(query: String): List<Term> = QueryReader(query).terms()

    /**
     * [query] with its plain words looked for only in the description and the title, as a server does. For the AI chat:
     * what a word finds elsewhere would tell the model what is in the notes, and they are never sent.
     */
    fun inDescriptions(query: String): String = parse(query).joinToString(" ") { term ->
        val (negated, type, value) = when (term) {
            is Term.Text -> Triple(term.negated, "description_contains", term.needle)
            is Term.Condition -> Triple(term.trigger.prohibited, term.trigger.type, term.trigger.value)
        }
        (if (negated) "-" else "") + "$type:$QUOTE${value.replace(QUOTE.toString(), "")}$QUOTE"
    }

    /** Whether the split fits all [texts]. */
    fun matches(texts: List<Term.Text>, ref: DemoSplitRef): Boolean {
        if (texts.isEmpty()) return true
        val haystack = haystack(ref)
        return texts.all { haystack.contains(it.needle) != it.negated }
    }

    private fun haystack(ref: DemoSplitRef): String = buildString {
        val split = ref.split
        append(split.description).append('\n')
        ref.group.title?.let { append(it).append('\n') }
        split.categoryName?.let { append(it).append('\n') }
        split.budgetName?.let { append(it).append('\n') }
        split.sourceName?.let { append(it).append('\n') }
        split.destinationName?.let { append(it).append('\n') }
        split.notes?.let { append(it).append('\n') }
        split.tags.forEach { append(it).append('\n') }
    }.lowercase()

    private fun condition(type: String, value: String, negated: Boolean): Term.Condition = Term.Condition(
        when {
            // Like the server: `has_no_category:false` is the opposite, any other value counts as true.
            type in DemoRuleCatalog.noValueTriggers ->
                RuleTrigger(type, "true", prohibited = negated != value.equals("false", ignoreCase = true))
            // "1 000,50" as people write it.
            type.contains("amount_") || type.contains("_balance_") ->
                RuleTrigger(type, value.filterNot { it.isWhitespace() }.replace(',', '.'), prohibited = negated)
            else -> RuleTrigger(type, value, prohibited = negated)
        },
    )

    /** Reads one query from left to right. */
    private class QueryReader(private val query: String) {
        private var position = 0
        private val atEnd: Boolean get() = position >= query.length

        fun terms(): List<Term> {
            val terms = ArrayList<Term>()
            while (true) {
                skipSpaces()
                if (atEnd) return terms
                term()?.let { terms += it }
            }
        }

        /** Null for an empty phrase (""). */
        private fun term(): Term? {
            val start = position
            while (!atEnd && query[position] == '-') position++
            // A dash on its own is text ("Praha - Brno"), it does not negate the next word.
            if (atEnd || query[position].isWhitespace()) return Term.Text(query.substring(start, position), negated = false)
            val negated = position > start
            if (query[position] == QUOTE) return text(quoted(), negated)
            return condition(negated) ?: text(word(), negated)
        }

        private fun text(value: String, negated: Boolean): Term? =
            value.trim().takeIf { it.isNotEmpty() }?.let { Term.Text(it.lowercase(), negated) }

        /**
         * `key:value` of a known operator, also with a space after the colon, as phone keyboards write it. Otherwise
         * null and nothing is read. Only plain letters right before the colon are a key: the AI chat refuses
         * operators by the same shape, a query it lets through must not be read as one here.
         */
        private fun condition(negated: Boolean): Term? {
            val key = KEY.matchAt(query, position) ?: return null
            val type = OPERATORS[key.groupValues[1].lowercase(Locale.ROOT)] ?: return null
            val start = position
            position = key.range.last + 1
            skipSpaces()
            val value = (if (!atEnd && query[position] == QUOTE) quoted() else untilSpace()).trim()
            if (value.isEmpty()) {
                position = start
                return null
            }
            return condition(type, value, negated)
        }

        private fun skipSpaces() {
            while (!atEnd && query[position].isWhitespace()) position++
        }

        private fun untilSpace(): String {
            val start = position
            while (!atEnd && !query[position].isWhitespace()) position++
            return query.substring(start, position)
        }

        /** The text between the quote here and the next one (or the end, while somebody is still typing). */
        private fun quoted(): String {
            val start = ++position
            while (!atEnd && query[position] != QUOTE) position++
            return query.substring(start, position).also { position++ }
        }

        /** A word of text; after a colon its rest may be quoted (Code:"12 34"). */
        private fun word(): String = buildString {
            while (!atEnd && !query[position].isWhitespace()) {
                if (query[position] == QUOTE && endsWith(':')) append(quoted()) else append(query[position++])
            }
        }
    }

    private const val QUOTE = '"'

    private val KEY = Regex("([A-Za-z_]+):")
}

private val DATES = listOf(
    "date", "interest_date", "book_date", "process_date", "due_date", "payment_date", "invoice_date", "created_at", "updated_at",
)

/** The transactions with a split that fits every term of [query], newest first; an empty page for a blank query. */
internal fun DemoLedger.search(query: String, page: Int, today: LocalDate): Page<TransactionGroup> {
    val terms = DemoSearch.parse(query)
    if (terms.isEmpty()) return Page(items = emptyList(), currentPage = page.coerceAtLeast(1), totalPages = 1, total = 0)
    val conditions = terms.filterIsInstance<DemoSearch.Term.Condition>().map { conditionOf(it.trigger, today) }
    val texts = terms.filterIsInstance<DemoSearch.Term.Text>()
    // The conditions first: putting the texts of a split together costs the most.
    val found = index.splits.filter { ref -> conditions.all { it(ref) } && DemoSearch.matches(texts, ref) }
    return paginate(groupsOf(found), page)
}
