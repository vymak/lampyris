package cz.vymak.lampyris.data.attachments

import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.RandomAccessFile
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Request sequences and bodies of [RemoteAttachmentRepository] against MockWebServer (synthetic JSON in the shapes of
 * Firefly III v6.7.15; rules in the attachments part of docs/AI_ATTACHMENTS_NOTES.md).
 */
class RemoteAttachmentRepositoryTest {

    private lateinit var server: MockWebServer
    private val settings = FakeSettings()

    @TempDir
    lateinit var dir: File

    /** "METHOD relative/path" (no query) -> response. Unknown routes answer 404. */
    private val routes = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                routes["${request.method} ${request.endpoint()}"]?.invoke(request)
                    ?: json("""{"message":"Resource not found","exception":"NotFoundHttpException"}""", 404)
        }
        server.start()
        settings.current = Credentials(server.url("/firefly").toString().trimEnd('/'), "test-token")
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun repository() = RemoteAttachmentRepository(
        settings = settings,
        apiFactory = { credentials -> RemoteAttachmentRepository.createApi(credentials, enableHttpLogging = false) },
    )

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/vnd.api+json")
        .setBody(body)

    private fun on(method: String, path: String, response: (RecordedRequest) -> MockResponse) {
        routes["$method $path"] = response
    }

    private var taken = 0

    /** The requests that reached the server since the last call, in arrival order. */
    private fun requests(): List<RecordedRequest> = List(server.requestCount - taken) {
        server.takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("Missing request")
    }.also { taken += it.size }

    private fun RecordedRequest.endpoint(): String = requestUrl!!.encodedPath.removePrefix("/firefly/api/v1/")

    private fun RecordedRequest.line(): String = "$method ${endpoint()}"

    private fun RecordedRequest.jsonBody(): JsonObject = FireflyJson.parseToJsonElement(body.readUtf8()).jsonObject

    private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.content

    private suspend fun <T : Throwable> expectThrows(type: Class<T>, block: suspend () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (type.isInstance(e)) return checkNotNull(type.cast(e))
            throw AssertionError("Expected ${type.simpleName} but got $e", e)
        }
        throw AssertionError("Expected ${type.simpleName}, nothing was thrown")
    }

    /** Runs [block] while counting the emissions of [repository]'s changes. */
    private fun withChanges(repository: RemoteAttachmentRepository, block: suspend (AtomicInteger) -> Unit) = runBlocking {
        val count = AtomicInteger()
        val job = launch(Dispatchers.Unconfined) { repository.changes.collect { count.incrementAndGet() } }
        try {
            block(count)
        } finally {
            job.cancel()
        }
    }

    private fun attachmentJson(
        id: String,
        size: Long,
        mime: String,
        journalId: String = "1234",
        filename: String = "uctenka.png",
        title: String? = "Albert",
        createdAt: String = "2026-12-10T21:00:00+01:00",
        notes: String? = null,
    ): String {
        val titleJson = title?.let { "\"$it\"" } ?: "null"
        val notesJson = notes?.let { "\"$it\"" } ?: "null"
        return """
            {"type":"attachments","id":"$id","attributes":{
              "created_at":"$createdAt","updated_at":"$createdAt",
              "attachable_id":"$journalId","attachable_type":"TransactionJournal",
              "hash":"${if (size > 0) "0cc175b9c0f1b6a831c399e269772661" else ""}","filename":"$filename",
              "download_url":"http://other-host/api/v1/attachments/$id/download",
              "upload_url":"http://other-host/api/v1/attachments/$id/upload",
              "title":$titleJson,"notes":$notesJson,"mime":"$mime","size":$size},
             "links":{"self":"http://other-host/api/v1/attachments/$id","0":{"rel":"self","uri":"/attachment/$id"}}}
        """.trimIndent()
    }

    private fun single(item: String) = json("""{"data":$item}""")

    private fun file(name: String, bytes: ByteArray): File = File(dir, name).apply { writeBytes(bytes) }

    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + Random(7).nextBytes(500)

    // ---------------------------------------------------------------------------------------------------- upload

    @Test
    fun `upload creates the record for the journal, sends the raw bytes and reads the stored attachment`() {
        on("POST", "attachments") { single(attachmentJson("42", size = 0, mime = "")) }
        on("POST", "attachments/42/upload") { MockResponse().setResponseCode(204) }
        on("GET", "attachments/42") { single(attachmentJson("42", size = pngBytes.size.toLong(), mime = "image/png")) }
        val source = file("photo.png", pngBytes)
        val repository = repository()

        withChanges(repository) { changes ->
            val attachment = repository.upload(" 1234 ", source, "účtenka: Albert/12.png", "  Albert  ")

            assertEquals("42", attachment.id)
            assertEquals(pngBytes.size.toLong(), attachment.size)
            assertEquals("image/png", attachment.mime)
            assertEquals("1234", attachment.journalId)
            assertEquals("Albert", attachment.title)
            assertEquals(1, changes.get())
        }

        val sent = requests()
        assertEquals(listOf("POST attachments", "POST attachments/42/upload", "GET attachments/42"), sent.map { it.line() })

        val create = sent[0]
        assertTrue(create.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("application/json", create.getHeader("Accept"))
        assertEquals("Bearer test-token", create.getHeader("Authorization"))
        val body = create.jsonBody()
        assertEquals("TransactionJournal", body.str("attachable_type"))
        assertEquals("1234", body.str("attachable_id"), "the JOURNAL id, trimmed")
        assertEquals("účtenka_ Albert_12.png", body.str("filename"), "no path separators or colons")
        assertEquals("Albert", body.str("title"))
        assertFalse(body.containsKey("notes"))

        val upload = sent[1]
        assertTrue(upload.getHeader("Content-Type")!!.startsWith("application/octet-stream"), "raw bytes, never multipart")
        assertEquals("application/json", upload.getHeader("Accept"), "JSON errors instead of HTML")
        assertEquals("Bearer test-token", upload.getHeader("Authorization"))
        assertEquals(pngBytes.size.toString(), upload.getHeader("Content-Length"), "known length, not chunked")
        assertArrayEquals(pngBytes, upload.body.readByteArray())
    }

    @Test
    fun `a blank title is omitted and the file name falls back to the file`() {
        on("POST", "attachments") { single(attachmentJson("43", size = 0, mime = "", title = null)) }
        on("POST", "attachments/43/upload") { MockResponse().setResponseCode(204) }
        on("GET", "attachments/43") { single(attachmentJson("43", size = 3, mime = "text/plain", title = null)) }

        runBlocking { repository().upload("77", file("note.txt", "abc".toByteArray()), "  ", title = " ") }

        val body = requests().first().jsonBody()
        assertFalse(body.containsKey("title"), "an empty title would fail min:1")
        assertEquals("note.txt", body.str("filename"))
        assertEquals("77", body.str("attachable_id"))
    }

    @Test
    fun `when reading the stored record fails, the upload still succeeds with the local size`() {
        on("POST", "attachments") { single(attachmentJson("44", size = 0, mime = "")) }
        on("POST", "attachments/44/upload") { MockResponse().setResponseCode(204) }
        on("GET", "attachments/44") { json("""{"message":"Internal Firefly III Exception: x","exception":"UndisclosedException"}""", 500) }

        val attachment = runBlocking { repository().upload("1234", file("photo.png", pngBytes), "photo.png") }

        assertEquals("44", attachment.id)
        assertEquals(pngBytes.size.toLong(), attachment.size)
        assertNull(attachment.mime)
        assertEquals(listOf("POST attachments", "POST attachments/44/upload", "GET attachments/44"), requests().map { it.line() })
    }

    @Test
    fun `a rejected upload deletes the record again and says that the server did not take the file`() {
        on("POST", "attachments") { single(attachmentJson("42", size = 0, mime = "")) }
        on("POST", "attachments/42/upload") { json("[]", 422) }
        on("DELETE", "attachments/42") { MockResponse().setResponseCode(204) }
        val repository = repository()

        withChanges(repository) { changes ->
            val error = expectThrows(FireflyException.Validation::class.java) {
                repository.upload("1234", file("archive.zip", byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3)), "archive.zip")
            }
            assertEquals(AttachmentRules.UPLOAD_REJECTED, error.message)
            assertEquals(listOf(AttachmentRules.UPLOAD_REJECTED), error.fieldErrors[AttachmentRules.FIELD_FILE])
            assertEquals(1, changes.get(), "the server changed (record created and deleted)")
        }

        val sent = requests()
        assertEquals(listOf("POST attachments", "POST attachments/42/upload", "DELETE attachments/42"), sent.map { it.line() })
        assertEquals("application/json", sent[2].getHeader("Content-Type"), "DELETE needs a Content-Type (else 415)")
    }

    @Test
    fun `a 413 page from the proxy is reported as too large for the server and the record is deleted`() {
        on("POST", "attachments") { single(attachmentJson("42", size = 0, mime = "")) }
        on("POST", "attachments/42/upload") {
            MockResponse().setResponseCode(413).setHeader("Content-Type", "text/html").setBody("<html>413 Request Entity Too Large</html>")
        }
        on("DELETE", "attachments/42") { MockResponse().setResponseCode(204) }

        val error = runBlocking {
            expectThrows(FireflyException.Validation::class.java) {
                repository().upload("1234", file("photo.png", pngBytes), "photo.png")
            }
        }

        assertEquals(AttachmentRules.SERVER_TOO_LARGE, error.message)
        assertEquals(listOf("POST attachments", "POST attachments/42/upload", "DELETE attachments/42"), requests().map { it.line() })
    }

    @Test
    fun `a connection lost during the upload deletes the record and reports a network error`() {
        on("POST", "attachments") { single(attachmentJson("42", size = 0, mime = "")) }
        on("POST", "attachments/42/upload") { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) }
        on("DELETE", "attachments/42") { MockResponse().setResponseCode(204) }

        runBlocking {
            expectThrows(FireflyException.Network::class.java) {
                repository().upload("1234", file("photo.png", pngBytes), "photo.png")
            }
        }

        val lines = requests().map { it.line() }
        assertEquals(listOf("POST attachments", "POST attachments/42/upload", "DELETE attachments/42"), lines, "the upload is not re-sent")
    }

    @Test
    fun `an invalid journal id comes back as a field error and nothing is uploaded`() {
        on("POST", "attachments") {
            json(
                """{"message":"The given ID seems invalid for this model.","errors":{"attachable_id":["The given ID seems invalid for this model."]}}""",
                422,
            )
        }

        val error = runBlocking {
            expectThrows(FireflyException.Validation::class.java) {
                repository().upload("999999", file("photo.png", pngBytes), "photo.png")
            }
        }

        assertEquals(listOf("The given ID seems invalid for this model."), error.fieldErrors["attachable_id"])
        assertEquals(listOf("POST attachments"), requests().map { it.line() })
    }

    @Test
    fun `files over 20 MB, empty or missing files and a blank journal are refused before any request`() {
        val big = File(dir, "big.pdf")
        RandomAccessFile(big, "rw").use { it.setLength(AttachmentRules.MAX_UPLOAD_BYTES + 1) }
        val repository = repository()

        runBlocking {
            val tooLarge = expectThrows(FireflyException.Validation::class.java) { repository.upload("1", big, "big.pdf") }
            assertEquals(AttachmentRules.FILE_TOO_LARGE, tooLarge.message)
            assertEquals(listOf(AttachmentRules.FILE_TOO_LARGE), tooLarge.fieldErrors[AttachmentRules.FIELD_FILE])

            val empty = expectThrows(FireflyException.Validation::class.java) {
                repository.upload("1", file("empty.txt", ByteArray(0)), "empty.txt")
            }
            assertEquals(AttachmentRules.FILE_EMPTY, empty.message)

            val missing = expectThrows(FireflyException.Validation::class.java) {
                repository.upload("1", File(dir, "missing.png"), "missing.png")
            }
            assertEquals(AttachmentRules.FILE_UNREADABLE, missing.message)

            val noJournal = expectThrows(FireflyException.Validation::class.java) {
                repository.upload("  ", file("photo.png", pngBytes), "photo.png")
            }
            assertEquals(AttachmentRules.MISSING_JOURNAL, noJournal.message)
        }

        assertEquals(0, server.requestCount)
    }

    @Test
    fun `exactly 20 MB is still allowed`() {
        val limit = File(dir, "limit.pdf")
        RandomAccessFile(limit, "rw").use { it.setLength(AttachmentRules.MAX_UPLOAD_BYTES) }
        assertEquals(AttachmentRules.MAX_UPLOAD_BYTES, AttachmentRules.checkUploadable(limit))
    }

    @Test
    fun `without credentials nothing is sent`() {
        settings.current = null
        runBlocking {
            expectThrows(FireflyException.NotConfigured::class.java) { repository().transactionAttachments("1") }
        }
        assertEquals(0, server.requestCount)
    }

    // ------------------------------------------------------------------------------------------------------ list

    @Test
    fun `list loads every page, skips unfinished uploads, maps the fields and sorts by creation`() {
        on("GET", "transactions/7/attachments") { request ->
            when (request.requestUrl!!.queryParameter("page")) {
                "1" -> json(
                    """
                    {"data":[
                      ${attachmentJson("5", size = 2048, mime = "application/pdf", journalId = "71", filename = "faktura.pdf", title = "Faktura", createdAt = "2026-12-10T10:00:00+01:00", notes = "poznámka")},
                      ${attachmentJson("3", size = 0, mime = "", journalId = "71", filename = "ghost.jpg", createdAt = "2026-12-09T10:00:00+01:00")}
                    ],"meta":{"pagination":{"total":3,"count":2,"per_page":2,"current_page":1,"total_pages":2}}}
                    """.trimIndent(),
                )
                else -> json(
                    """
                    {"data":[
                      {"type":"attachments","id":"4","attributes":{"created_at":"2026-12-08T09:30:00+01:00",
                       "attachable_id":72,"attachable_type":"TransactionJournal","hash":"abc","filename":"uctenka.jpg",
                       "title":"","notes":null,"mime":"image/jpeg","size":1000}}
                    ],"meta":{"pagination":{"total":3,"count":1,"per_page":2,"current_page":2,"total_pages":2}}}
                    """.trimIndent(),
                )
            }
        }

        val list = runBlocking { repository().transactionAttachments("7") }

        assertEquals(listOf("4", "5"), list.map { it.id }, "size 0 dropped, oldest first")
        assertEquals(
            Attachment(
                id = "4", filename = "uctenka.jpg", title = null, mime = "image/jpeg", size = 1000, journalId = "72",
                notes = null, createdAt = OffsetDateTime.parse("2026-12-08T09:30:00+01:00"),
            ),
            list[0],
        )
        val pdf = list[1]
        assertEquals("faktura.pdf", pdf.filename)
        assertEquals("Faktura", pdf.title)
        assertEquals("application/pdf", pdf.mime)
        assertEquals(2048, pdf.size)
        assertEquals("71", pdf.journalId)
        assertEquals("poznámka", pdf.notes)

        val sent = requests()
        assertEquals(listOf("1", "2"), sent.map { it.requestUrl!!.queryParameter("page") })
        assertTrue(sent.all { it.line() == "GET transactions/7/attachments" && it.requestUrl!!.queryParameter("limit") != null })
    }

    // -------------------------------------------------------------------------------------------------- download

    @Test
    fun `download streams the bytes into the target and replaces an older copy`() {
        val content = Random(11).nextBytes(300_000)
        on("GET", "attachments/9/download") {
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setHeader("Content-Disposition", "attachment; filename=\"faktura.pdf\"")
                .setBody(Buffer().write(content))
        }
        val targetDir = File(dir, "attachments/9").apply { mkdirs() }
        val target = File(targetDir, "faktura.pdf").apply { writeText("old") }

        runBlocking { repository().download("9", target) }

        assertArrayEquals(content, target.readBytes())
        assertEquals(listOf("faktura.pdf"), targetDir.list()!!.toList(), "no temporary file left")
        val request = requests().single()
        assertEquals("GET attachments/9/download", request.line())
        assertEquals("application/json", request.getHeader("Accept"), "errors as JSON, not HTML or a login redirect")
    }

    @Test
    fun `a failed download leaves no file behind`() {
        on("GET", "attachments/9/download") {
            json("""{"message":"Internal Firefly III Exception: 200000: File has not been uploaded (yet).","exception":"UndisclosedException"}""", 500)
        }
        on("GET", "attachments/10/download") {
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(Buffer().write(Random(3).nextBytes(200_000)))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        }
        val targetDir = File(dir, "downloads").apply { mkdirs() }
        val repository = repository()

        runBlocking {
            val server500 = expectThrows(FireflyException.Server::class.java) { repository.download("9", File(targetDir, "a.pdf")) }
            assertEquals(500, server500.code)
            expectThrows(FireflyException.Network::class.java) { repository.download("10", File(targetDir, "b.pdf")) }
            expectThrows(FireflyException.NotFound::class.java) { repository.download("11", File(targetDir, "c.pdf")) }
        }

        assertTrue(targetDir.list()!!.isEmpty(), "no partial or temporary files: ${targetDir.list()!!.toList()}")
    }

    // ---------------------------------------------------------------------------------------------------- delete

    @Test
    fun `delete sends DELETE and emits a change, an unknown id is NotFound`() {
        on("DELETE", "attachments/42") { MockResponse().setResponseCode(204) }
        val repository = repository()

        withChanges(repository) { changes ->
            repository.delete("42")
            assertEquals(1, changes.get())
            expectThrows(FireflyException.NotFound::class.java) { repository.delete("43") }
            assertEquals(1, changes.get(), "a failed delete changes nothing")
        }

        val sent = requests()
        assertEquals(listOf("DELETE attachments/42", "DELETE attachments/43"), sent.map { it.line() })
        assertEquals("application/json", sent[0].getHeader("Content-Type"))
    }

    // ------------------------------------------------------------------------------------------------- file names

    @Test
    fun `file names are cleaned and shortened with the extension kept`() {
        assertEquals("a_b_c.pdf", AttachmentRules.safeFileName("a/b\\c.pdf"))
        assertEquals("priloha", AttachmentRules.safeFileName(" ... "))
        assertEquals("photo.jpg", AttachmentRules.safeFileName("", File("/tmp/photo.jpg")))
        val long = AttachmentRules.safeFileName("x".repeat(400) + ".jpeg")
        assertEquals(AttachmentRules.MAX_NAME_LENGTH, long.length)
        assertTrue(long.endsWith(".jpeg"))
        assertNull(AttachmentRules.titleOf("   "))
        assertEquals(AttachmentRules.MAX_NAME_LENGTH, AttachmentRules.titleOf("t".repeat(300))!!.length)
    }

    private class FakeSettings : SettingsRepository {
        @Volatile
        var current: Credentials? = null

        override val settings: Flow<AppSettings> = MutableStateFlow(AppSettings())
        override suspend fun credentials(): Credentials? = current
        override suspend fun saveCredentials(baseUrl: String, token: String) {
            current = Credentials(baseUrl, token)
        }
        override suspend fun enableDemo() = Unit
        override suspend fun signOut() {
            current = null
        }
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override suspend fun setAppLock(enabled: Boolean) = Unit
        override suspend fun setDefaultAccountId(id: String?) = Unit
        override suspend fun setHideAmounts(enabled: Boolean) = Unit
        override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
        override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) = Unit
    }
}
