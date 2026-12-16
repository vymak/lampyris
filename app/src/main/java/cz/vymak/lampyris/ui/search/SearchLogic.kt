package cz.vymak.lampyris.ui.search

import java.text.Normalizer
import java.util.Locale

/*
 * Matching and ranking of the quick search: diacritics- and case-insensitive ("uc" finds "Účty", "zabava" finds
 * "Zábava"), every word of the query must match, the title counts more than the keywords, and the matched parts of the
 * title are returned for highlighting.
 */

private val Marks = Regex("\\p{M}+")
private val Whitespace = Regex("\\s+")

/** [text] lower-cased without diacritics ("Č" → "c"). The result may be longer or shorter than [text]. */
internal fun fold(text: String): String =
    if (text.all { it.code < 0x80 }) {
        text.lowercase(Locale.ROOT)
    } else {
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Marks, "").lowercase(Locale.ROOT)
    }

/** A folded text; [map] has the index of the original character for each folded one, plus the original length. */
internal class FoldedText(val folded: String, val map: List<Int>)

internal fun foldWithMap(text: String): FoldedText {
    val folded = StringBuilder(text.length)
    val map = ArrayList<Int>(text.length + 1)
    var index = 0
    while (index < text.length) {
        val length = Character.charCount(text.codePointAt(index))
        val part = fold(text.substring(index, index + length))
        repeat(part.length) { map += index }
        folded.append(part)
        index += length
    }
    map += index
    return FoldedText(folded.toString(), map)
}

/** The words of a query, folded. */
internal fun queryTokens(query: String): List<String> = fold(query).split(Whitespace).filter { it.isNotEmpty() }

/** [ranges] are the matched parts of the title (indexes into the original title), sorted and merged. */
internal data class SearchMatch(val score: Double, val ranges: List<IntRange>)

/** Where [token] starts a word in [folded] (the earliest), else -1. */
private fun wordStart(folded: String, token: String): Int {
    var at = folded.indexOf(token)
    while (at > 0 && folded[at - 1].isLetterOrDigit()) at = folded.indexOf(token, at + 1)
    return at
}

/** Score of one token against the title (exact 100, prefix 80, word start 60, inside 40) and where it was found. */
private fun titleScore(folded: String, token: String): Pair<Int, Int>? {
    if (folded == token) return 100 to 0
    if (folded.startsWith(token)) return 80 to 0
    val word = wordStart(folded, token)
    if (word >= 0) return 60 to word
    val inside = folded.indexOf(token)
    return if (inside >= 0) 40 to inside else null
}

/** Score of one token against the keywords (account number, group, type …). */
private fun keywordScore(keywords: List<String>, token: String): Int? =
    keywords.mapNotNull { keyword ->
        when {
            wordStart(keyword, token) >= 0 -> 30
            token in keyword -> 20
            else -> null
        }
    }.maxOrNull()

private fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
    val merged = ArrayList<IntRange>()
    for (range in ranges.filterNot { it.isEmpty() }.sortedBy { it.first }) {
        val last = merged.lastOrNull()
        if (last != null && range.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
        } else {
            merged += range
        }
    }
    return merged
}

/**
 * Matches [query] against an item: every word must be found in the title or the keywords. Null when it does not match;
 * an empty query matches everything with score 0.
 */
internal fun matchItem(query: String, title: String, keywords: List<String> = emptyList()): SearchMatch? =
    matchTokens(queryTokens(query), title, keywords)

private fun matchTokens(tokens: List<String>, title: String, keywords: List<String>): SearchMatch? {
    if (tokens.isEmpty()) return SearchMatch(0.0, emptyList())
    val text = foldWithMap(title)
    val foldedKeywords by lazy(LazyThreadSafetyMode.NONE) { keywords.filter { it.isNotEmpty() }.map(::fold) }
    var total = 0
    val ranges = ArrayList<IntRange>()
    for (token in tokens) {
        val inTitle = titleScore(text.folded, token)
        if (inTitle != null) {
            val (score, at) = inTitle
            total += score
            ranges += text.map[at] until text.map[at + token.length]
        } else {
            total += keywordScore(foldedKeywords, token) ?: return null
        }
    }
    var score = total.toDouble() / tokens.size
    // The whole query as typed, in order: above the same words scattered.
    if (tokens.size > 1 && tokens.joinToString(" ") in text.folded) score += 15
    return SearchMatch(score, mergeRanges(ranges))
}

internal data class HighlightPart(val text: String, val mark: Boolean)

/** Splits [text] into plain and highlighted parts by [ranges]. */
internal fun highlightParts(text: String, ranges: List<IntRange>): List<HighlightPart> = buildList {
    var at = 0
    for (range in ranges) {
        if (range.first > at) add(HighlightPart(text.substring(at, range.first), mark = false))
        if (!range.isEmpty()) add(HighlightPart(text.substring(range.first, range.last + 1), mark = true))
        at = maxOf(at, range.last + 1)
    }
    if (at < text.length) add(HighlightPart(text.substring(at), mark = false))
}

/** Something the quick search ranks. */
internal interface Rankable {
    val title: String

    /** Searched too, not highlighted. */
    val keywords: List<String>

    /** Added to the score (e.g. inactive accounts get a negative one). */
    val boost: Int
}

internal data class Ranked<T>(val item: T, val match: SearchMatch)

/**
 * The items matching [query], best first (ties: shorter title, then by [compareTitles], then the given order), at most
 * [limit]. An empty query keeps the given order.
 */
internal fun <T : Rankable> rankItems(
    query: String,
    items: List<T>,
    limit: Int = Int.MAX_VALUE,
    compareTitles: Comparator<String> = naturalOrder(),
): List<Ranked<T>> {
    val tokens = queryTokens(query)
    val matched = items.mapNotNull { item ->
        matchTokens(tokens, item.title, item.keywords)?.let { match ->
            Ranked(item, if (tokens.isEmpty()) match else match.copy(score = match.score + item.boost))
        }
    }
    if (tokens.isEmpty()) return matched.take(limit)
    // A stable sort, so full ties keep the given order.
    return matched
        .sortedWith(
            compareByDescending<Ranked<T>> { it.match.score }
                .thenBy { it.item.title.length }
                .thenBy(compareTitles) { it.item.title },
        )
        .take(limit)
}

/** The transaction search runs for at least this many characters (after trimming). */
internal const val MIN_TRANSACTION_QUERY = 2

/** Whether [query] should search transactions on the server. */
internal fun searchesTransactions(query: String): Boolean = query.trim().length >= MIN_TRANSACTION_QUERY
