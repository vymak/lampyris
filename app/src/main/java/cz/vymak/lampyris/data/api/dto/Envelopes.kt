package cz.vymak.lampyris.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * JSON:API envelopes used by Firefly III: {"data": [...], "meta": {"pagination": {...}}, "links": {...}}.
 * "links" is ignored (it mixes numeric and named keys).
 */

@Serializable
data class ListResponse<T>(
    val data: List<Resource<T>> = emptyList(),
    val meta: Meta = Meta(),
)

@Serializable
data class SingleResponse<T>(
    val data: Resource<T>,
)

@Serializable
data class Resource<T>(
    val id: String,
    val type: String = "",
    val attributes: T,
)

@Serializable
data class Meta(
    val pagination: Pagination = Pagination(),
)

@Serializable
data class Pagination(
    val total: Int = 0,
    val count: Int = 0,
    @SerialName("per_page") val perPage: Int = 0,
    @SerialName("current_page") val currentPage: Int = 1,
    @SerialName("total_pages") val totalPages: Int = 1,
)

/**
 * Body of 4xx/5xx responses: {"message": "...", "errors": {"field": ["..."]}, "exception": "..."}.
 * [errors] is kept as raw JSON because PHP may send `[]` instead of `{}`; see ApiErrors.fieldErrors.
 */
@Serializable
data class ErrorResponse(
    val message: String? = null,
    val errors: kotlinx.serialization.json.JsonElement? = null,
    val exception: String? = null,
)
