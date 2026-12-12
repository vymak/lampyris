package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.api.FireflyApi.Companion.PAGE_SIZE
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.api.NotFireflyApiException
import cz.vymak.lampyris.data.api.dto.ErrorResponse
import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.Resource
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.AttachmentRepository
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

/**
 * [AttachmentRepository] over the Firefly III REST API v1 (verified against the v6.7.15 source; see the attachments
 * part of docs/AI_ATTACHMENTS_NOTES.md).
 *
 * Structured like the other remote repositories: the Retrofit service is created per [Credentials] (read from
 * [SettingsRepository] on every call) with the normal Firefly client of [ApiClientFactory], every call runs on the IO
 * dispatcher inside [ApiErrors.call], so only [FireflyException] escapes, and every write emits on [changes].
 *
 * Upload is two requests: `POST /attachments` (the record, attached to the JOURNAL id) and
 * `POST /attachments/{id}/upload` (the raw bytes as `application/octet-stream`). When the second one fails or is
 * cancelled the record is deleted again; otherwise it would stay as an empty "ghost" and the split would report
 * `has_attachments: true`. Files larger than [AttachmentRules.MAX_UPLOAD_BYTES] are refused before any request.
 * Writes are never retried automatically (the client sends write bodies one-shot); the API does not detect
 * duplicates, so a lost answer to the record request can still leave an empty record behind.
 */
class RemoteAttachmentRepository internal constructor(
    private val settings: SettingsRepository,
    private val apiFactory: (Credentials) -> AttachmentApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AttachmentRepository {

    constructor(settings: SettingsRepository, enableHttpLogging: Boolean) : this(
        settings = settings,
        apiFactory = { credentials -> createApi(credentials, enableHttpLogging) },
    )

    private val mutableChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val changes: SharedFlow<Unit> = mutableChanges.asSharedFlow()

    private class Session(val credentials: Credentials, val api: AttachmentApi)

    private val sessionLock = Mutex()

    @Volatile
    private var session: Session? = null

    private suspend fun session(): Session {
        val credentials = settings.credentials() ?: throw FireflyException.NotConfigured()
        session?.let { if (it.credentials == credentials) return it }
        return sessionLock.withLock {
            session?.takeIf { it.credentials == credentials }
                ?: Session(credentials, apiFactory(credentials)).also { session = it }
        }
    }

    private suspend fun <T> call(block: suspend (Session) -> T): T = withContext(ioDispatcher) {
        ApiErrors.call { block(session()) }
    }

    private fun notifyChanged() {
        mutableChanges.tryEmit(Unit)
    }

    override suspend fun transactionAttachments(groupId: String): List<Attachment> = call { s ->
        allPages { page -> s.api.transactionAttachments(groupId.trim(), page, PAGE_SIZE) }
            .map { it.toAttachment() }
            .filter { it.size > 0 }
            .sortedWith(AttachmentRules.order)
    }

    override suspend fun upload(journalId: String, file: File, fileName: String, title: String?): Attachment {
        val request = AttachmentStoreRequest(
            filename = AttachmentRules.safeFileName(fileName, file),
            attachableId = AttachmentRules.journalIdOf(journalId),
            title = AttachmentRules.titleOf(title),
        )
        return call { s ->
            val length = AttachmentRules.checkUploadable(file)
            val created = s.api.createAttachment(request).data
            try {
                val response = s.api.upload(created.id, file.asRequestBody(OCTET_STREAM))
                if (!response.isSuccessful) throw uploadError(response.code(), response.errorBody()?.string())
            } catch (t: Throwable) {
                deleteQuietly(s, created.id)
                notifyChanged()
                throw if (t is NotFireflyApiException && t.code == HTTP_PAYLOAD_TOO_LARGE) {
                    AttachmentRules.fileError(AttachmentRules.SERVER_TOO_LARGE)
                } else {
                    t
                }
            }
            notifyChanged()
            // The stored record tells the size and the MIME type the server detected (for the viewer). The upload
            // already succeeded, so a failed read must not turn it into an error.
            val stored = runCatchingRead { s.api.attachment(created.id).data.toAttachment() }
            stored?.takeIf { it.size > 0 } ?: created.toAttachment().copy(size = length, mime = null)
        }
    }

    override suspend fun download(attachmentId: String, target: File) = call { s ->
        val response = s.api.download(attachmentId.trim())
        if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        val body = response.body() ?: throw FireflyException.Server(response.code(), "Empty download")
        body.use {
            // The file always comes as application/octet-stream (even a JSON file); JSON here is not the file.
            if (body.contentType()?.subtype?.contains("json", ignoreCase = true) == true) {
                throw FireflyException.Server(response.code(), "JSON instead of the file")
            }
            writeAtomically(target) { output ->
                body.byteStream().limitedTo(AttachmentRules.MAX_DOWNLOAD_BYTES).use { input -> copyCancellable(input, output) }
            }
        }
    }

    override suspend fun delete(attachmentId: String) = call { s ->
        val response = s.api.deleteAttachment(attachmentId.trim())
        if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code(), response.errorBody()?.string())
        notifyChanged()
    }

    // ---- Helpers ----

    /** Removes the record of a failed upload, also when the caller was cancelled; a failure leaves the ghost. */
    private suspend fun deleteQuietly(s: Session, id: String) {
        withContext(NonCancellable) {
            try {
                s.api.deleteAttachment(id)
            } catch (e: Exception) {
                // Nothing more to do; the original error is what the user needs to see.
            }
        }
    }

    /**
     * Error of `POST /attachments/{id}/upload`: 422 with `[]` (no message) means the server did not take the file
     * (empty, a type it does not allow, or a write failure); 413 comes from nginx or a proxy in front of it.
     */
    private fun uploadError(code: Int, body: String?): FireflyException {
        if (code == HTTP_PAYLOAD_TOO_LARGE) return AttachmentRules.fileError(AttachmentRules.SERVER_TOO_LARGE)
        if (code == 422) {
            val parsed = body?.takeIf { it.isNotBlank() }?.let {
                runCatching { FireflyJson.decodeFromString(ErrorResponse.serializer(), it) }.getOrNull()
            }
            if (parsed?.message.isNullOrBlank() && ApiErrors.fieldErrors(parsed?.errors).isEmpty()) {
                return AttachmentRules.fileError(AttachmentRules.UPLOAD_REJECTED)
            }
        }
        return ApiErrors.fromHttp(code, body)
    }

    /** A follow-up read after a successful write; its failure must not hide that the write succeeded. */
    private suspend fun <T> runCatchingRead(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Every page of a list by `meta.pagination` (never `links.next`), duplicate ids dropped. */
    private suspend fun <T> allPages(fetch: suspend (page: Int) -> ListResponse<T>): List<Resource<T>> {
        val items = ArrayList<Resource<T>>()
        var page = 1
        while (true) {
            val response = fetch(page)
            items += response.data
            if (response.data.isEmpty() || page >= response.meta.pagination.totalPages || page >= MAX_PAGES) break
            page++
        }
        return items.distinctBy { it.id }
    }

    internal companion object {
        /** Safety stop for paging loops. */
        private const val MAX_PAGES = 200

        private const val HTTP_PAYLOAD_TOO_LARGE = 413

        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        /**
         * The Retrofit service of one server and token. Uses the normal Firefly client: bearer token, JSON Accept
         * header, no redirects, one-shot write bodies, Authorization redacted in debug logs (BASIC level only, so
         * file contents are never logged).
         */
        fun createApi(credentials: Credentials, enableHttpLogging: Boolean): AttachmentApi =
            ApiClientFactory.createRetrofit(
                ServerUrl.apiBase(credentials.baseUrl),
                ApiClientFactory.createClient(credentials.token, enableHttpLogging, credentials.headers),
            ).create(AttachmentApi::class.java)
    }
}
