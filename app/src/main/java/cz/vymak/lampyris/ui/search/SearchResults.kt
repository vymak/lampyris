package cz.vymak.lampyris.ui.search

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.graphics.vector.ImageVector
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.LoadState
import cz.vymak.lampyris.ui.common.dataOrNull
import cz.vymak.lampyris.ui.components.counterpartyText
import cz.vymak.lampyris.ui.format.formatDateShort

/** One row of the quick search. */
internal data class SearchOption(
    val target: SearchTarget,
    val title: String,
    val icon: ImageVector,
    val subtitle: String? = null,
    /** Highlighted parts of [title]. */
    val ranges: List<IntRange> = emptyList(),
    /** A transaction's type icon and colours instead of [icon]. */
    val transactionType: TransactionType? = null,
    val money: Money? = null,
    val remembered: Boolean = true,
) {
    /** What the recent items keep of this row (no amount), or null. */
    fun recentItem(): RecentSearchItem? =
        if (remembered) {
            RecentSearchItem(key = target.key, title = title, subtitle = subtitle, type = transactionType?.apiValue)
        } else {
            null
        }
}

/** A titled group of rows; [key] is unique among the groups. */
internal data class SearchGroup(
    val key: String,
    @param:StringRes val titleRes: Int,
    val options: List<SearchOption>,
)

/** The server's search for [query]; while [loading], [page] may still be the answer to the previous query. */
internal data class TransactionSearch(
    val query: String,
    val page: Page<TransactionGroup>? = null,
    val loading: Boolean = false,
    val error: Throwable? = null,
)

/** Everything the results are made of. */
internal data class SearchInput(
    /** Trimmed. */
    val query: String = "",
    val recent: List<RecentSearchItem> = emptyList(),
    val entities: Map<SearchEntityKind, LoadState<List<SearchEntity>>> = emptyMap(),
    val transactions: TransactionSearch? = null,
)

internal data class SearchResults(
    val query: String = "",
    val groups: List<SearchGroup> = emptyList(),
    /** Some records are still loading. */
    val loading: Boolean = false,
    /** Some records could not be loaded (the rest still works). */
    val incomplete: Boolean = false,
    val searchingTransactions: Boolean = false,
    val transactionsError: Throwable? = null,
) {
    val count: Int get() = groups.sumOf { it.options.size }

    val nothingFound: Boolean
        get() = query.isNotEmpty() && count == 0 && !loading && !searchingTransactions && transactionsError == null
}

private const val MAX_ACTIONS = 8
private const val MAX_PAGES = 6
private const val MAX_PER_KIND = 5
private const val MAX_TRANSACTIONS = 5

/**
 * The groups for [input]. Empty query: recent items, actions and screens. Otherwise actions, screens and records,
 * the group with the best match first; transactions stay last: they arrive later and must not push the instant results
 * around.
 */
internal fun buildSearchResults(
    input: SearchInput,
    context: SearchContext,
    compareTitles: Comparator<String> = naturalOrder(),
): SearchResults {
    val query = input.query
    val actions = searchActions(context)
    val pages = searchPages(context)
    if (query.isEmpty()) {
        val groups = listOf(
            SearchGroup("recent", R.string.search_group_recent, recentOptions(input, actions + pages)),
            SearchGroup("actions", R.string.search_group_actions, actions.map { it.toOption() }),
            SearchGroup("pages", R.string.search_group_pages, pages.map { it.toOption() }),
        )
        return SearchResults(groups = groups.filter { it.options.isNotEmpty() })
    }

    val ranked = buildList {
        val foundActions = rankItems(query, actions, MAX_ACTIONS, compareTitles)
        add(rankedGroup("actions", R.string.search_group_actions, foundActions) { item, ranges -> item.toOption(ranges) })
        val foundPages = rankItems(query, pages, MAX_PAGES, compareTitles)
        add(rankedGroup("pages", R.string.search_group_pages, foundPages) { item, ranges -> item.toOption(ranges) })
        for (kind in SearchEntityKind.entries) {
            val found = rankItems(query, input.entities[kind]?.dataOrNull.orEmpty(), MAX_PER_KIND, compareTitles)
            add(rankedGroup(kind.id, kind.titleRes, found) { item, ranges -> item.toOption(ranges) })
        }
    }
    val search = input.transactionsForQuery()
    return SearchResults(
        query = query,
        groups = orderGroups(ranked) + listOfNotNull(search?.let(::transactionGroup)?.takeIf { it.options.isNotEmpty() }),
        loading = input.entities.values.any { it is LoadState.Loading },
        incomplete = input.entities.values.any { it is LoadState.Error },
        searchingTransactions = search?.loading == true,
        transactionsError = search?.error,
    )
}

/** A group with the score of its [best] row. */
internal data class RankedGroup(val group: SearchGroup, val best: Double)

private fun <T : Rankable> rankedGroup(
    key: String,
    @StringRes titleRes: Int,
    found: List<Ranked<T>>,
    toOption: (item: T, ranges: List<IntRange>) -> SearchOption,
) = RankedGroup(
    group = SearchGroup(key, titleRes, found.map { toOption(it.item, it.match.ranges) }),
    best = found.firstOrNull()?.match?.score ?: 0.0,
)

/** Groups in the order of their best result (ties keep the given order); groups without results are left out. */
internal fun orderGroups(groups: List<RankedGroup>): List<SearchGroup> =
    groups.filter { it.group.options.isNotEmpty() }.sortedByDescending { it.best }.map { it.group }

/** The transaction search of the current query; until it starts, the answer to an older query counts as loading. */
private fun SearchInput.transactionsForQuery(): TransactionSearch? = when {
    !searchesTransactions(query) -> null
    transactions?.query == query -> transactions
    else -> TransactionSearch(query = query, page = transactions?.page, loading = true)
}

private fun SearchCommand.toOption(ranges: List<IntRange> = emptyList()) = SearchOption(
    target = target,
    title = title,
    icon = icon,
    subtitle = subtitle,
    ranges = ranges,
    remembered = remembered,
)

private fun SearchEntity.toOption(ranges: List<IntRange> = emptyList()) = SearchOption(
    target = SearchTarget.Record(kind, id),
    title = title,
    icon = icon,
    subtitle = subtitle,
    ranges = ranges,
    money = money,
)

/**
 * The recent items as rows. Actions and screens use their current texts (and go when they are not offered now);
 * records are shown as loaded (renamed ones with the new name, deleted ones not at all), or as remembered until then.
 */
private fun recentOptions(input: SearchInput, commands: List<SearchCommand>): List<SearchOption> {
    val commandByKey = commands.associateBy { it.target.key }
    return input.recent.mapNotNull { item ->
        when (val target = SearchTarget.fromKey(item.key)) {
            null, is SearchTarget.AllTransactions -> null
            is SearchTarget.Action, is SearchTarget.Page -> commandByKey[item.key]?.toOption()
            is SearchTarget.Record -> {
                val loaded = input.entities[target.kind]?.dataOrNull
                if (loaded != null) {
                    loaded.firstOrNull { it.id == target.id }?.toOption()
                } else {
                    SearchOption(target = target, title = item.title, icon = target.kind.icon, subtitle = item.subtitle)
                }
            }
            is SearchTarget.Transaction -> SearchOption(
                target = target,
                title = item.title,
                icon = Icons.Rounded.Receipt,
                subtitle = item.subtitle,
                transactionType = item.type?.let { TransactionType.fromApi(it) },
            )
        }
    }
}

private fun transactionGroup(search: TransactionSearch): SearchGroup {
    val page = search.page
    val rows = page?.items.orEmpty().distinctBy { it.id }.take(MAX_TRANSACTIONS).map { group ->
        val title = group.displayTitle
        SearchOption(
            target = SearchTarget.Transaction(group.id),
            title = title,
            icon = Icons.Rounded.Receipt,
            subtitle = listOfNotNull(
                formatDateShort(group.date.toLocalDate()),
                counterpartyText(group.first),
            ).joinToString(" · "),
            ranges = matchItem(search.query, title)?.ranges.orEmpty(),
            transactionType = group.type,
            money = Money(group.totalAmount, group.first.currency),
        )
    }
    if (page == null || rows.isEmpty()) return SearchGroup("transactions", R.string.common_transactions, rows)
    // While a new query is being searched, the total still belongs to the previous one.
    val showCount = !search.loading && page.total > rows.size
    val showAll = SearchOption(
        target = SearchTarget.AllTransactions(search.query),
        title = if (showCount) {
            AppTexts.string(R.string.search_show_all_count, page.total)
        } else {
            AppTexts.string(R.string.search_show_all)
        },
        icon = Icons.Rounded.Search,
        subtitle = AppTexts.string(R.string.search_show_all_supporting, search.query),
        remembered = false,
    )
    return SearchGroup("transactions", R.string.common_transactions, rows + showAll)
}
