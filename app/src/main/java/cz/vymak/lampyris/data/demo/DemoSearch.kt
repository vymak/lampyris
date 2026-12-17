package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import java.math.BigDecimal
import java.util.Locale

/** Whether one split (with its group) matches one search term. */
internal typealias DemoSplitPredicate = (TransactionGroup, TransactionSplit) -> Boolean

/**
 * A small subset of the Firefly III search syntax for the demo:
 * - free words or "quoted phrases": case-insensitive substring of description, group title, category, budget,
 *   source/destination account names, notes and tags;
 * - `amount_more:100`, `amount_less:100`, `amount:100` (also `amount_is:`), decimal comma or point;
 * - `category:Name` / `category_is:` (exact, case-insensitive), `category_contains:`;
 * - `budget:` / `budget_is:`, `tag:` / `tag_is:`, `description_contains:`, `notes_contains:`,
 *   `type:withdrawal|deposit|transfer`.
 *
 * All terms must match the same split; a group matches when any of its splits does. Unknown operators are searched
 * as plain text.
 */
internal object DemoSearch {

    /** Parsed terms, or null for a blank query. */
    fun parse(query: String): List<DemoSplitPredicate>? {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return null
        return tokens.map { predicate(it) }
    }

    private class Token(val text: String, val literal: Boolean)

    private fun tokenize(query: String): List<Token> {
        val tokens = ArrayList<Token>()
        val current = StringBuilder()
        var inQuotes = false
        var literal = false
        for (char in query) {
            when {
                char == '"' -> {
                    if (!inQuotes && current.isEmpty()) literal = true
                    inQuotes = !inQuotes
                }
                char.isWhitespace() && !inQuotes -> {
                    val text = current.toString().trim()
                    if (text.isNotEmpty()) tokens += Token(text, literal)
                    current.setLength(0)
                    literal = false
                }
                else -> current.append(char)
            }
        }
        val text = current.toString().trim()
        if (text.isNotEmpty()) tokens += Token(text, literal)
        return tokens
    }

    private fun predicate(token: Token): DemoSplitPredicate {
        if (!token.literal) {
            val colon = token.text.indexOf(':')
            if (colon > 0) {
                val key = token.text.substring(0, colon).lowercase(Locale.ROOT)
                val value = token.text.substring(colon + 1).trim()
                val operator = operator(key, value)
                if (operator != null) return operator
            }
        }
        val needle = token.text.lowercase()
        return matcher { group, split -> haystack(group, split).contains(needle) }
    }

    private fun operator(key: String, value: String): DemoSplitPredicate? {
        if (value.isEmpty()) return null
        val lower = value.lowercase()
        return when (key) {
            "amount_more", "more" -> parseAmount(value)?.let { limit -> matcher { _: TransactionGroup, split: TransactionSplit -> split.amount > limit } }
            "amount_less", "less" -> parseAmount(value)?.let { limit -> matcher { _: TransactionGroup, split: TransactionSplit -> split.amount < limit } }
            "amount", "amount_is", "amount_exactly" ->
                parseAmount(value)?.let { exact -> matcher { _: TransactionGroup, split: TransactionSplit -> split.amount.compareTo(exact) == 0 } }
            "category", "category_is" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.categoryName?.lowercase() == lower }
            "category_contains" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.categoryName?.lowercase()?.contains(lower) == true }
            "budget", "budget_is" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.budgetName?.lowercase() == lower }
            "has_no_category" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.categoryId == null }
            "has_no_budget" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.budgetId == null }
            "tag", "tag_is" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.tags.any { it.lowercase() == lower } }
            "description_contains" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.description.lowercase().contains(lower) }
            "notes_contains" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.notes?.lowercase()?.contains(lower) == true }
            "type" -> matcher { _: TransactionGroup, split: TransactionSplit -> split.type.apiValue == lower }
            "date_after", "date_from" -> parseDate(value)?.let { day -> matcher { _: TransactionGroup, split: TransactionSplit -> !split.date.toLocalDate().isBefore(day) } }
            "date_before", "date_to" -> parseDate(value)?.let { day -> matcher { _: TransactionGroup, split: TransactionSplit -> !split.date.toLocalDate().isAfter(day) } }
            "date_on", "date_is", "on" -> parseDate(value)?.let { day -> matcher { _: TransactionGroup, split: TransactionSplit -> split.date.toLocalDate() == day } }
            else -> null
        }
    }

    private fun matcher(block: DemoSplitPredicate): DemoSplitPredicate = block

    private fun parseDate(value: String): java.time.LocalDate? =
        runCatching { java.time.LocalDate.parse(value.take(10)) }.getOrNull()

    private fun parseAmount(value: String): BigDecimal? =
        value.filterNot { it.isWhitespace() || it == ' ' }.replace(',', '.').toBigDecimalOrNull()

    private fun haystack(group: TransactionGroup, split: TransactionSplit): String = buildString {
        append(split.description).append('\n')
        group.title?.let { append(it).append('\n') }
        split.categoryName?.let { append(it).append('\n') }
        split.budgetName?.let { append(it).append('\n') }
        split.sourceName?.let { append(it).append('\n') }
        split.destinationName?.let { append(it).append('\n') }
        split.notes?.let { append(it).append('\n') }
        split.tags.forEach { append(it).append('\n') }
    }.lowercase()
}
