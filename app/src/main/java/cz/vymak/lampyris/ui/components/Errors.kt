package cz.vymak.lampyris.ui.components

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.ui.permissions.LocalMissingLocalNetworkPermission
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Czech, user-facing description of [error] (every [FireflyException] subtype has its own text). Below
 * [cz.vymak.lampyris.ui.permissions.LocalNetworkPermissionGate], a network failure while the local network
 * permission is missing for the server (Android 17 blocks LAN traffic, typically as a timeout) is explained with
 * that permission instead of the generic "no connection" text.
 */
@Composable
@ReadOnlyComposable
fun errorMessage(error: Throwable): String {
    val resources = LocalResources.current
    if (LocalMissingLocalNetworkPermission.current && mayBeLocalNetworkBlock(error)) {
        return resources.getString(R.string.perm_local_network_error)
    }
    return errorMessage(resources, error)
}

/** Non-composable variant of [errorMessage] for code that holds [Resources] (e.g. a snackbar in a LaunchedEffect). */
fun errorMessage(resources: Resources, error: Throwable): String = when (error) {
    is FireflyException.Network -> resources.getString(networkMessageRes(error))
    is FireflyException.Unauthorized -> resources.getString(R.string.common_error_unauthorized)
    is FireflyException.Forbidden -> resources.getString(R.string.common_error_forbidden)
    is FireflyException.NotFound -> resources.getString(R.string.common_error_not_found)
    is FireflyException.Validation -> validationMessage(resources, error)
    is FireflyException.Server ->
        if (error.code > 0) {
            resources.getString(R.string.common_error_server, error.code)
        } else {
            resources.getString(R.string.common_error_server_unreadable)
        }
    is FireflyException.NotFireflyApi ->
        if (error.code > 0) {
            resources.getString(R.string.common_error_not_firefly_api, error.code)
        } else {
            resources.getString(R.string.common_error_not_firefly_api_no_code)
        }
    is FireflyException.NotConfigured -> resources.getString(R.string.common_error_not_configured)
    is FireflyException.LocalData -> resources.getString(
        when (error.reason) {
            FireflyException.LocalData.Reason.UNREADABLE -> R.string.local_error_unreadable
            FireflyException.LocalData.Reason.NOT_SAVED -> R.string.local_error_not_saved
            FireflyException.LocalData.Reason.KEY_FAILED -> R.string.local_error_key_failed
            FireflyException.LocalData.Reason.DATE_IN_DOUBT -> R.string.local_error_date_in_doubt
            FireflyException.LocalData.Reason.RESTORING -> R.string.local_error_restoring
            FireflyException.LocalData.Reason.FILE_UNREADABLE -> R.string.local_error_file_unreadable
            FireflyException.LocalData.Reason.NOT_AVAILABLE -> R.string.local_error_not_available
            FireflyException.LocalData.Reason.DELETED_BY_RULE -> R.string.local_error_deleted_by_rule
        },
    )
    else -> resources.getString(R.string.common_error_generic)
}

/** Short Czech title for [error], used as the headline of [ErrorState]. */
@Composable
@ReadOnlyComposable
fun errorTitle(error: Throwable): String = LocalResources.current.getString(errorTitleRes(error))

/** String resource of the title for [error]. */
@StringRes
fun errorTitleRes(error: Throwable): Int = when (error) {
    is FireflyException.Network -> R.string.common_error_title_network
    is FireflyException.Unauthorized -> R.string.common_error_title_unauthorized
    is FireflyException.Forbidden -> R.string.common_error_title_forbidden
    is FireflyException.NotFound -> R.string.common_error_title_not_found
    is FireflyException.Validation -> R.string.common_error_title_validation
    is FireflyException.Server -> R.string.common_error_title_server
    is FireflyException.NotFireflyApi -> R.string.common_error_title_not_firefly_api
    is FireflyException.NotConfigured -> R.string.common_error_title_not_configured
    is FireflyException.LocalData -> R.string.local_error_title
    else -> R.string.common_error_title
}

/** Icon illustrating [error] (cloud off for network problems, key for an invalid token, ...). */
fun errorIcon(error: Throwable): ImageVector = when (error) {
    is FireflyException.Network -> Icons.Rounded.CloudOff
    is FireflyException.Unauthorized -> Icons.Rounded.Key
    is FireflyException.Forbidden -> Icons.Rounded.Block
    is FireflyException.NotFound -> Icons.Rounded.SearchOff
    is FireflyException.Validation -> Icons.Rounded.ReportProblem
    is FireflyException.Server -> Icons.Rounded.Dns
    is FireflyException.NotFireflyApi -> Icons.Rounded.Language
    is FireflyException.NotConfigured -> Icons.Rounded.LinkOff
    is FireflyException.LocalData -> Icons.Rounded.PhoneAndroid
    else -> Icons.Rounded.ErrorOutline
}

/**
 * True for a network failure that a missing local network permission can cause: anything but a DNS failure (name
 * resolution is not blocked) or a TLS problem (the connection was made).
 */
internal fun mayBeLocalNetworkBlock(error: Throwable): Boolean {
    if (error !is FireflyException.Network) return false
    var cause: Throwable? = error.cause
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is UnknownHostException || cause is SSLException) return false
        cause = cause.cause
        depth++
    }
    return true
}

@StringRes
private fun networkMessageRes(error: FireflyException.Network): Int {
    var cause: Throwable? = error.cause
    var depth = 0
    while (cause != null && depth < 8) {
        when (cause) {
            is UnknownHostException -> return R.string.common_error_network_unknown_host
            is SocketTimeoutException -> return R.string.common_error_network_timeout
            is ConnectException -> return R.string.common_error_network_refused
            is SSLException -> return R.string.common_error_network_ssl
        }
        cause = cause.cause
        depth++
    }
    return R.string.common_error_network
}

/**
 * "Zadané údaje nejsou platné." plus the first field error ("Částka: …"). The top-level message of a 422 only
 * summarises the field errors (Laravel; e.g. "Duplicate of transaction #12."), so it is shown only when there is no
 * field error.
 */
private fun validationMessage(resources: Resources, error: FireflyException.Validation): String {
    val firstField = error.fieldErrors.entries.firstOrNull { entry -> entry.value.any { it.isNotBlank() } }
    val fieldText = firstField?.let { (field, messages) ->
        val message = messages.first { it.isNotBlank() }.trim()
        val label = fieldLabelRes(field)?.let { resources.getString(it) }
        if (label != null) resources.getString(R.string.common_error_field, label, message) else message
    }
    if (fieldText != null) return resources.getString(R.string.common_error_validation) + "\n" + fieldText
    val serverMessage = error.message?.trim().orEmpty()
    return if (serverMessage.isNotEmpty()) {
        resources.getString(R.string.common_error_validation_with_message, serverMessage)
    } else {
        resources.getString(R.string.common_error_validation)
    }
}

/** Maps the last segment of an API field path ("transactions.0.amount") to a Czech field label. */
@StringRes
private fun fieldLabelRes(field: String): Int? = when (field.substringAfterLast('.')) {
    "amount", "amount_min", "amount_max", "target_amount", "current_amount" -> R.string.common_amount
    "foreign_amount" -> R.string.common_foreign_amount
    "description" -> R.string.common_description
    "name", "title", "group_title" -> R.string.common_name
    "date", "start", "end", "start_date", "target_date" -> R.string.common_date
    "source_id", "source_name" -> R.string.common_source_account
    "destination_id", "destination_name" -> R.string.common_destination_account
    "account_id", "accounts" -> R.string.common_account
    "category_id", "category_name" -> R.string.common_category
    "budget_id", "budget_name" -> R.string.common_budget
    "tags" -> R.string.common_tags
    "notes" -> R.string.common_notes
    "currency_id", "currency_code", "foreign_currency_id", "foreign_currency_code" -> R.string.common_currency
    else -> null
}
