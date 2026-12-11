package cz.vymak.lampyris.data.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * JSON for Gemini responses. Google adds response fields over time (ignoreUnknownKeys); request bodies are built
 * with buildJsonObject in [GeminiRequests], so exactly the documented fields are sent (the ProtoJSON parser rejects
 * unknown request fields with 400).
 */
internal val GeminiJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = false
}

/** GET /v1beta/models response. No [nextPageToken] means the last page. */
@Serializable
internal data class ListModelsResponse(
    val models: List<GeminiModelDto> = emptyList(),
    val nextPageToken: String? = null,
)

@Serializable
internal data class GeminiModelDto(
    /** "models/{id}". */
    val name: String = "",
    val displayName: String? = null,
    val description: String? = null,
    val outputTokenLimit: Int? = null,
    val supportedGenerationMethods: List<String> = emptyList(),
    val thinking: Boolean? = null,
) {
    /** The id used in URLs (without "models/"). */
    val id: String get() = name.removePrefix("models/")
}

/** POST /v1beta/models/{id}:generateContent response (only the fields the app reads). */
@Serializable
internal data class GenerateContentResponse(
    val candidates: List<CandidateDto> = emptyList(),
    val promptFeedback: PromptFeedbackDto? = null,
)

@Serializable
internal data class CandidateDto(
    val content: ContentDto? = null,
    val finishReason: String? = null,
)

@Serializable
internal data class ContentDto(
    val parts: List<PartDto> = emptyList(),
)

@Serializable
internal data class PartDto(
    val text: String? = null,
    /** True for thought summaries; they are not part of the answer. */
    val thought: Boolean? = null,
)

@Serializable
internal data class PromptFeedbackDto(
    val blockReason: String? = null,
)

/** `{"error":{"code":400,"message":"…","status":"INVALID_ARGUMENT","details":[{"@type":"…ErrorInfo","reason":…}]}}` */
@Serializable
internal data class ErrorEnvelope(
    val error: ErrorDto? = null,
)

@Serializable
internal data class ErrorDto(
    val code: Int = 0,
    val message: String? = null,
    val status: String? = null,
    val details: List<JsonElement> = emptyList(),
) {
    /** `reason` of the google.rpc.ErrorInfo detail, e.g. "API_KEY_INVALID". */
    fun reason(): String? = details.asSequence()
        .mapNotNull { it as? JsonObject }
        .firstOrNull { (it["@type"] as? JsonPrimitive)?.contentOrNull == ERROR_INFO_TYPE }
        ?.let { (it["reason"] as? JsonPrimitive)?.contentOrNull }

    private companion object {
        const val ERROR_INFO_TYPE = "type.googleapis.com/google.rpc.ErrorInfo"
    }
}
