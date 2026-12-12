package cz.vymak.lampyris.data.settings

import cz.vymak.lampyris.data.settings.CustomHeaders.Problem
import cz.vymak.lampyris.domain.HttpHeader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomHeadersTest {

    private fun problems(vararg rows: Pair<String, String>) = CustomHeaders.problems(rows.map { HttpHeader(it.first, it.second) })

    @Test
    fun `cloudflare access headers and proxy authorization are fine`() {
        assertTrue(problems("CF-Access-Client-Id" to "abc.access", "CF-Access-Client-Secret" to "xyz").isEmpty())
        assertTrue(problems("Proxy-Authorization" to "Basic dXNlcjpwYXNz").isEmpty())
    }

    @Test
    fun `blank rows are ignored`() {
        assertTrue(problems("" to "", "X-Test" to "1", " " to " ").isEmpty())
        assertEquals(listOf(HttpHeader("X-Test", "1")), CustomHeaders.clean(listOf(HttpHeader(" ", ""), HttpHeader(" X-Test ", " 1 "))))
    }

    @Test
    fun `reports each kind of problem`() {
        assertEquals(mapOf(0 to Problem.NAME_MISSING), problems("" to "value"))
        assertEquals(mapOf(0 to Problem.NAME_INVALID), problems("Bad Name" to "v"))
        assertEquals(mapOf(0 to Problem.NAME_INVALID), problems("Ünicode" to "v"))
        assertEquals(mapOf(0 to Problem.NAME_RESERVED), problems("authorization" to "Bearer x"))
        assertEquals(mapOf(0 to Problem.NAME_RESERVED), problems("Host" to "x"))
        assertEquals(mapOf(1 to Problem.NAME_DUPLICATE), problems("X-A" to "1", "x-a" to "2"))
        assertEquals(mapOf(0 to Problem.VALUE_MISSING), problems("X-A" to " "))
        assertEquals(mapOf(0 to Problem.VALUE_INVALID), problems("X-A" to "a\r\nX-Evil: 1"))
        assertEquals(mapOf(0 to Problem.VALUE_INVALID), problems("X-A" to "café")) // OkHttp refuses non-ASCII
        assertEquals(mapOf(0 to Problem.VALUE_INVALID), problems("X-A" to "a b"))
    }

    @Test
    fun `at most five headers`() {
        val rows = (1..6).map { "X-$it" to "v" }.toTypedArray()
        assertEquals(mapOf(5 to Problem.TOO_MANY), problems(*rows))
    }

    @Test
    fun `stored headers survive encoding and damaged ones are dropped`() {
        val headers = listOf(HttpHeader("CF-Access-Client-Id", "a"), HttpHeader("CF-Access-Client-Secret", "b"))
        assertEquals(headers, CustomHeaders.decode(CustomHeaders.encode(headers)))
        assertEquals(emptyList<HttpHeader>(), CustomHeaders.decode("{broken"))
        assertEquals(emptyList<HttpHeader>(), CustomHeaders.decode(CustomHeaders.encode(listOf(HttpHeader("Host", "x")))))
    }
}
