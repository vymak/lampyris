package cz.vymak.lampyris.data.templates

import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal

/*
 * The templates of every data source as one JSON document in the "templates" DataStore: a map from
 * AppSettings.dataSourceKey to its list. Amounts are plain strings (BigDecimal.toPlainString), the type its API value.
 * A damaged document or entry is dropped instead of failing, so it never breaks the editor.
 */

@Serializable
internal data class StoredTemplates(
    val sources: Map<String, List<StoredTemplate>> = emptyMap(),
)

@Serializable
internal data class StoredTemplate(
    val id: String,
    val name: String,
    val type: String,
    val amount: String? = null,
    val currencyCode: String? = null,
    val currencySymbol: String? = null,
    val description: String = "",
    val assetAccountId: String? = null,
    val assetAccountName: String? = null,
    val otherAccountId: String? = null,
    val otherAccountName: String? = null,
    val categoryName: String? = null,
    val budgetId: String? = null,
    val budgetName: String? = null,
    val tags: List<String> = emptyList(),
    val notes: String? = null,
)

internal object TemplateCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun decode(text: String?): Map<String, List<TransactionTemplate>> {
        if (text.isNullOrBlank()) return emptyMap()
        val stored = runCatching { json.decodeFromString(StoredTemplates.serializer(), text) }.getOrNull()
            ?: return emptyMap()
        return stored.sources.mapValues { (_, list) -> list.mapNotNull { it.toDomain() } }
    }

    fun encode(sources: Map<String, List<TransactionTemplate>>): String =
        json.encodeToString(
            StoredTemplates.serializer(),
            StoredTemplates(sources.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.map { it.toStored() } }),
        )

    private fun StoredTemplate.toDomain(): TransactionTemplate? {
        val type = TransactionType.fromApi(type).takeIf { it in TransactionTemplate.TYPES } ?: return null
        if (id.isBlank() || name.isBlank()) return null
        return TransactionTemplate(
            id = id,
            name = name,
            type = type,
            amount = amount?.let { runCatching { BigDecimal(it) }.getOrNull() }?.takeIf { it.signum() > 0 },
            currencyCode = currencyCode,
            currencySymbol = currencySymbol,
            description = description,
            assetAccountId = assetAccountId,
            assetAccountName = assetAccountName,
            otherAccountId = otherAccountId,
            otherAccountName = otherAccountName,
            categoryName = categoryName,
            budgetId = budgetId,
            budgetName = budgetName,
            tags = tags,
            notes = notes,
        )
    }

    private fun TransactionTemplate.toStored() = StoredTemplate(
        id = id,
        name = name,
        type = type.apiValue,
        amount = amount?.toPlainString(),
        currencyCode = currencyCode,
        currencySymbol = currencySymbol,
        description = description,
        assetAccountId = assetAccountId,
        assetAccountName = assetAccountName,
        otherAccountId = otherAccountId,
        otherAccountName = otherAccountName,
        categoryName = categoryName,
        budgetId = budgetId,
        budgetName = budgetName,
        tags = tags,
        notes = notes,
    )
}
