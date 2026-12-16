package cz.vymak.lampyris.domain

/**
 * Something the user opened from the quick search. [key] says what it is ("account:3", "page:budgets",
 * "action:new_transfer", "tx:42"); [title] and [subtitle] are what was shown then (never an amount). [type] is the
 * TransactionType API value of a transaction, for its icon.
 */
data class RecentSearchItem(
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val type: String? = null,
) {
    companion object {
        const val MAX_PER_SOURCE = 6
    }
}

/**
 * Recent items of the quick search, newest first, kept on the device only. Ids are valid only within one data source
 * (AppSettings.dataSourceKey), so every source has its own list; there are none while not connected.
 */
interface RecentSearchRepository {

    /** The recent items of the current data source. */
    suspend fun items(): List<RecentSearchItem>

    /** Puts [item] first in the current data source's list. */
    suspend fun remember(item: RecentSearchItem)

    /** Removes every recent item of [sourceKey] (signing out). */
    suspend fun removeSource(sourceKey: String)
}
