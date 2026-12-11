package cz.vymak.lampyris.ui.settings

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.ui.components.errorMessage
import java.io.InterruptedIOException

/** Longest part of a Google error message shown to the user (they can be long and are in English). */
private const val MAX_DETAIL_LENGTH = 200

/**
 * Czech, user-facing description of an [AiException] (Gemini API with the user's own key); anything else falls back to
 * [errorMessage]. Usable by every AI screen (settings, receipt scanning).
 */
@Composable
@ReadOnlyComposable
fun aiErrorMessage(error: Throwable): String = aiErrorMessage(LocalResources.current, error)

/** Non-composable variant of [aiErrorMessage] for code that holds [Resources] (e.g. a snackbar in a LaunchedEffect). */
fun aiErrorMessage(resources: Resources, error: Throwable): String = when (error) {
    is AiException.NotConfigured -> resources.getString(R.string.ai_error_not_configured)
    is AiException.InvalidKey -> resources.getString(R.string.ai_error_invalid_key)
    // 403 has many causes (blocked or leaked key, unverified project, billing): Google's own text tells which one.
    is AiException.PermissionDenied -> withDetail(resources, resources.getString(R.string.ai_error_permission), error.detail)
    // 429/402: Google says which limit (per minute, per day, prepaid credit).
    is AiException.QuotaExceeded -> withDetail(resources, resources.getString(R.string.ai_error_quota), error.detail)
    is AiException.ModelNotFound -> resources.getString(R.string.ai_error_model_not_found, error.modelId)
    is AiException.Blocked -> resources.getString(R.string.ai_error_blocked, error.reason)
    is AiException.Unreadable -> resources.getString(R.string.ai_error_unreadable)
    is AiException.Network ->
        // SocketTimeoutException and OkHttp's call timeout are both InterruptedIOExceptions.
        if (error.hasCause<InterruptedIOException>()) {
            resources.getString(R.string.ai_error_network_timeout)
        } else {
            resources.getString(R.string.ai_error_network)
        }
    is AiException.Server -> when {
        error.code in 500..599 -> resources.getString(R.string.ai_error_server_unavailable, error.code)
        // E.g. 400 FAILED_PRECONDITION (billing, region) or INVALID_ARGUMENT: only Google's text says what to fix.
        error.code > 0 -> withDetail(resources, resources.getString(R.string.ai_error_server, error.code), error.detail)
        else -> resources.getString(R.string.ai_error_server_unknown)
    }
    is AiException.Storage -> resources.getString(R.string.ai_error_storage)
    else -> errorMessage(resources, error)
}

/** True for the errors that a new key can fix (offer "Změnit klíč"). */
fun isAiKeyProblem(error: Throwable?): Boolean =
    error is AiException.InvalidKey || error is AiException.PermissionDenied || error is AiException.NotConfigured

private fun withDetail(resources: Resources, message: String, detail: String?): String {
    val clean = detail?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
    if (clean.isEmpty()) return message
    val shown = if (clean.length > MAX_DETAIL_LENGTH) clean.take(MAX_DETAIL_LENGTH - 1).trimEnd() + "…" else clean
    return resources.getString(R.string.ai_error_with_detail, message, shown)
}

private inline fun <reified T : Throwable> Throwable.hasCause(): Boolean {
    var cause: Throwable? = this
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is T) return true
        cause = cause.cause
        depth++
    }
    return false
}
