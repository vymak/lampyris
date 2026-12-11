package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiException

/** Maps Gemini HTTP errors to [AiException] (docs/AI_ATTACHMENTS_NOTES.md, Gemini §7 and the reviewer corrections). */
internal object GeminiErrors {

    private const val API_KEY_INVALID = "API_KEY_INVALID"
    private const val MAX_DETAIL_LENGTH = 300

    /**
     * - 400 with ErrorInfo reason API_KEY_INVALID (and 401) -> [AiException.InvalidKey]; any other 400 -> Server.
     * - 402 (prepaid credit used up) and 429 RESOURCE_EXHAUSTED -> [AiException.QuotaExceeded].
     * - 403 PERMISSION_DENIED (blocked/leaked/restricted key, unverified project, billing) -> PermissionDenied.
     * - 404 -> [AiException.ModelNotFound] when a model was addressed, else Server.
     * - everything else (3xx, 499, 5xx, 504, …) -> [AiException.Server] with the server message.
     */
    fun fromHttp(code: Int, body: String?, modelId: String?): AiException {
        val error = body?.takeIf { it.isNotBlank() }?.let {
            runCatching { GeminiJson.decodeFromString(ErrorEnvelope.serializer(), it).error }.getOrNull()
        }
        val message = error?.message?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DETAIL_LENGTH)
        return when {
            error?.reason() == API_KEY_INVALID -> AiException.InvalidKey()
            code == 401 -> AiException.InvalidKey()
            code == 402 || code == 429 -> AiException.QuotaExceeded(message)
            code == 403 -> AiException.PermissionDenied(message)
            code == 404 && modelId != null -> AiException.ModelNotFound(modelId)
            else -> AiException.Server(code, message)
        }
    }
}
