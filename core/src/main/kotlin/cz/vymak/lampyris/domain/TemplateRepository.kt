package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.TransactionTemplate
import kotlinx.coroutines.flow.Flow

/**
 * Transaction templates of the current data source (AppSettings.dataSourceKey), kept on the device only. Ids of
 * accounts and budgets in a template are valid only within the source it was saved for, so every source has its own
 * list; nothing is listed while not connected.
 */
interface TemplateRepository {

    /** The templates of the current data source, in the order they were saved. */
    val templates: Flow<List<TransactionTemplate>>

    /** The template [id] of the current data source, or null. */
    suspend fun template(id: String): TransactionTemplate?

    /** Adds [template] to the current data source. */
    suspend fun add(template: TransactionTemplate): AddResult

    enum class AddResult { ADDED, FULL, NOT_CONNECTED }

    suspend fun rename(id: String, name: String)

    suspend fun delete(id: String)

    /** Removes every template of [sourceKey] (signing out); returns the ids that were removed. */
    suspend fun removeSource(sourceKey: String): List<String>
}
