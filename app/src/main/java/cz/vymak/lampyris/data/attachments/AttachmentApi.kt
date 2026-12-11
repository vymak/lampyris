package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.data.api.dto.ListResponse
import cz.vymak.lampyris.data.api.dto.SingleResponse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Attachment endpoints of the Firefly III REST API v1 (verified against the v6.7.15 source; see the attachments part
 * of docs/AI_ATTACHMENTS_NOTES.md). RELATIVE paths under `.../api/v1/`, served by the normal Firefly client from
 * [cz.vymak.lampyris.data.api.ApiClientFactory] (bearer token, `Accept: application/json` on every request, also on
 * the download, so errors come back as JSON and not as HTML or a redirect to /login).
 */
internal interface AttachmentApi {

    /**
     * Attachments of every split of a transaction GROUP ([groupId] is the group id, not a journal id). Includes
     * records whose upload never finished (size 0). Paged by `page` + `limit` with `meta.pagination`.
     */
    @GET("transactions/{id}/attachments")
    suspend fun transactionAttachments(
        @Path("id") groupId: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): ListResponse<AttachmentAttributes>

    @GET("attachments/{id}")
    suspend fun attachment(@Path("id") id: String): SingleResponse<AttachmentAttributes>

    /** Creates the metadata record only: 200 (not 201) with size 0, mime "" and hash "". */
    @POST("attachments")
    suspend fun createAttachment(@Body body: AttachmentStoreRequest): SingleResponse<AttachmentAttributes>

    /**
     * The raw file bytes as the whole body (never multipart: PHP would see an empty body). 204 on success, 422 with
     * the body `[]` for an empty body, a MIME type the server does not allow (detected from the content) or a disk
     * write failure; the three cannot be told apart.
     */
    @POST("attachments/{id}/upload")
    suspend fun upload(@Path("id") id: String, @Body body: RequestBody): Response<Unit>

    /** Always `application/octet-stream` on success, whatever the stored type. Read the body as a stream. */
    @Streaming
    @GET("attachments/{id}/download")
    suspend fun download(@Path("id") id: String): Response<ResponseBody>

    /** 204. Deletes the stored file and soft-deletes the record; cannot be undone through the API. */
    @DELETE("attachments/{id}")
    suspend fun deleteAttachment(@Path("id") id: String): Response<Unit>
}

/** Body of `POST /attachments`. [title] is omitted when null (an empty title would fail `min:1`). */
@Serializable
internal data class AttachmentStoreRequest(
    val filename: String,
    /** The JOURNAL (split) id; group ids and journal ids are separate sequences. */
    @SerialName("attachable_id") val attachableId: String,
    @SerialName("attachable_type") val attachableType: String = ATTACHABLE_TYPE_JOURNAL,
    val title: String? = null,
) {
    companion object {
        /** Case-sensitive; `Transaction` would expect the id of a transaction ROW, which the API never exposes. */
        const val ATTACHABLE_TYPE_JOURNAL = "TransactionJournal"
    }
}

/** `data.attributes` of an attachment (AttachmentTransformer). Ids are strings; `links` is ignored. */
@Serializable
internal data class AttachmentAttributes(
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("attachable_id") val attachableId: String? = null,
    @SerialName("attachable_type") val attachableType: String? = null,
    /** MD5 of the file; "" until the upload finished. */
    val hash: String? = null,
    val filename: String? = null,
    val title: String? = null,
    val notes: String? = null,
    /** Detected by the server from the content; "" until the upload finished. */
    val mime: String? = null,
    /** 0 until the upload finished (the `uploaded` flag itself is not exposed). */
    val size: Long = 0,
)
