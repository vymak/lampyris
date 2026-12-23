package cz.vymak.lampyris.domain

/**
 * Every failure of the data layer reaches the UI as one of these. ViewModels map them to Czech messages with
 * [cz.vymak.lampyris.ui.components.errorMessage].
 */
sealed class FireflyException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** No connection, DNS failure, timeout, TLS problem. */
    class Network(cause: Throwable) : FireflyException(cause.message ?: "network error", cause)

    /** 401: missing, expired or revoked Personal Access Token. */
    class Unauthorized(message: String = "unauthorized") : FireflyException(message)

    /** 403. */
    class Forbidden(message: String = "forbidden") : FireflyException(message)

    /** 404. */
    class NotFound(message: String = "not found") : FireflyException(message)

    /**
     * 422: the server rejected the input. [fieldErrors] maps API field paths (e.g. "transactions.0.amount") to the
     * server's messages.
     */
    class Validation(
        message: String,
        val fieldErrors: Map<String, List<String>>,
    ) : FireflyException(message)

    /** Any other HTTP error, or a response the app could not parse. */
    class Server(val code: Int, message: String) : FireflyException(message)

    /**
     * The server answered with a redirect or an HTML page instead of the API: a wrong URL, http vs https, or a
     * reverse proxy / SSO login (e.g. Authelia) in front of /api. [code] is the HTTP status.
     */
    class NotFireflyApi(val code: Int) : FireflyException("not a Firefly III API response ($code)")

    /** The app has no server URL or token yet. */
    class NotConfigured : FireflyException("not configured")

    /** The offline mode ([ConnectionMode.LOCAL]): a problem of the data stored in the phone. */
    class LocalData(val reason: Reason, cause: Throwable? = null) :
        FireflyException("local data: ${reason.name.lowercase()}", cause) {

        enum class Reason {
            /** The stored data cannot be decrypted or read. Nothing was deleted; a backup can be restored. */
            UNREADABLE,

            /** The change could not be stored (e.g. a full storage) and was taken back. */
            NOT_SAVED,

            /** The phone's Keystore refuses to make or use the key that protects the data; nothing was changed. */
            KEY_FAILED,

            /**
             * The phone's date is earlier than the data, so nobody knows since when the change should count. The user has
             * to say first which one is right; nothing was changed.
             */
            DATE_IN_DOUBT,

            /**
             * A backup is being restored and will replace everything, so a change would be lost, or would end up in the
             * restored data under an id that means something else there; nothing was changed.
             */
            RESTORING,

            /** One attachment is missing or damaged; the rest of the data is fine. */
            FILE_UNREADABLE,

            /** The offline mode does not have this function. */
            NOT_AVAILABLE,

            /**
             * The saved transaction does not exist: a rule has deleted it right after it was stored, as the user wants
             * it. (Also in the demo.) Other effects of the save stay.
             */
            DELETED_BY_RULE,
        }
    }
}

/**
 * True when a failed write may still have been stored by the server: a network error (e.g. a timeout while rules
 * run, or a connection reset before the answer), a proxy page instead of the API's answer (502/504), or a 5xx or
 * unreadable answer. Redirects and 4xx answers mean the server did not store anything.
 */
val FireflyException.writeOutcomeUnknown: Boolean
    get() = when (this) {
        is FireflyException.Network -> true
        is FireflyException.NotFireflyApi -> code !in 300..499
        is FireflyException.Server -> code == 0 || code >= 500
        else -> false
    }

/** True when a backup is being restored: any other change is refused too, so a run of many has no reason to go on. */
val FireflyException.refusedByRestore: Boolean
    get() = this is FireflyException.LocalData && reason == FireflyException.LocalData.Reason.RESTORING
