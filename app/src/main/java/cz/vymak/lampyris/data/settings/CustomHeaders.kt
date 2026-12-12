package cz.vymak.lampyris.data.settings

import cz.vymak.lampyris.domain.HttpHeader
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * Extra HTTP headers for a server behind a proxy that checks them (Cloudflare Access service tokens:
 * CF-Access-Client-Id and CF-Access-Client-Secret; a Proxy-Authorization header). Pure.
 */

object CustomHeaders {

    /** At most this many headers. */
    const val MAX_HEADERS: Int = 5

    /** Longest name and value. */
    const val MAX_NAME_LENGTH: Int = 100
    const val MAX_VALUE_LENGTH: Int = 4096

    /**
     * Headers Lampyris sets itself or that only a client library may set: a custom one would break the connection
     * (Authorization carries the token) or the request framing.
     */
    private val RESERVED = setOf(
        "authorization", "host", "accept", "content-type", "content-length", "user-agent", "connection", "cookie",
        "transfer-encoding", "te", "upgrade", "keep-alive", "accept-encoding", "expect",
    )

    /** RFC 9110 token characters (a header name). */
    private fun isTokenChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "!#$%&'*+-.^_`|~"

    /** What is wrong with one row of the form. */
    enum class Problem { NAME_MISSING, NAME_INVALID, NAME_RESERVED, NAME_DUPLICATE, VALUE_MISSING, VALUE_INVALID, TOO_MANY }

    /**
     * Checks the rows the user typed ([HttpHeader] with untrimmed text). Fully blank rows are ignored. Returns the
     * problem of each row by index (empty = all fine).
     */
    fun problems(rows: List<HttpHeader>): Map<Int, Problem> {
        val result = LinkedHashMap<Int, Problem>()
        val seen = HashSet<String>()
        var count = 0
        rows.forEachIndexed { index, row ->
            val name = row.name.trim()
            val value = row.value.trim()
            if (name.isEmpty() && value.isEmpty()) return@forEachIndexed
            count++
            val problem = when {
                count > MAX_HEADERS -> Problem.TOO_MANY
                name.isEmpty() -> Problem.NAME_MISSING
                name.length > MAX_NAME_LENGTH || !name.all(::isTokenChar) -> Problem.NAME_INVALID
                name.lowercase() in RESERVED -> Problem.NAME_RESERVED
                !seen.add(name.lowercase()) -> Problem.NAME_DUPLICATE
                value.isEmpty() -> Problem.VALUE_MISSING
                // Only tab and printable ASCII: CR and LF could split the request, and OkHttp refuses anything else
                // (a pasted NBSP, "é") with the value in its exception message.
                value.length > MAX_VALUE_LENGTH || value.any { it != '\t' && it !in ' '..'~' } ->
                    Problem.VALUE_INVALID
                else -> null
            }
            if (problem != null) result[index] = problem
        }
        return result
    }

    /** The rows worth sending: trimmed, without blank rows. Call only when [problems] is empty. */
    fun clean(rows: List<HttpHeader>): List<HttpHeader> =
        rows.map { HttpHeader(it.name.trim(), it.value.trim()) }.filterNot { it.name.isEmpty() && it.value.isEmpty() }

    @Serializable
    private data class Stored(val name: String, val value: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** JSON of [headers] (encrypted before it is stored). */
    fun encode(headers: List<HttpHeader>): String =
        json.encodeToString(ListSerializer(Stored.serializer()), headers.map { Stored(it.name, it.value) })

    /** The headers of [text]; anything unreadable or no longer valid gives none. */
    fun decode(text: String?): List<HttpHeader> {
        if (text.isNullOrBlank()) return emptyList()
        val headers = runCatching { json.decodeFromString(ListSerializer(Stored.serializer()), text) }.getOrNull()
            ?.map { HttpHeader(it.name, it.value) } ?: return emptyList()
        return if (problems(headers).isEmpty()) clean(headers) else emptyList()
    }
}
