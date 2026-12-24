package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import retrofit2.Response
import java.io.IOException
import java.io.StringReader

/** What [NetWorthFlags] keeps, asks again and does without. */
class NetWorthFlagsTest {

    private var now = 0L
    private var asked = 0
    private var csv = "account_id,in_net_worth\n1,\n2,0\n"
    private val flags = NetWorthFlags { now }
    private val home = Credentials("https://home.example", "a")

    private suspend fun counted(
        vararg ids: String,
        server: Credentials = home,
        fresh: Boolean = false,
        export: suspend () -> Response<ResponseBody> = { Response.success(csv.toResponseBody()) },
    ): Set<String> = flags.countedAmong(server, ids.toSet(), fresh) { asked++; export() }

    @Test
    fun `the export is asked only for what is not known`() = runTest {
        assertEquals(emptySet<String>(), counted())
        assertEquals(0, asked)
        assertEquals(setOf("1"), counted("1", "2"))
        assertEquals(setOf("1"), counted("1"))
        assertEquals(1, asked)
        // An account made meanwhile; one the export does not know either is not asked for again and again.
        assertEquals(setOf("1"), counted("1", "3"))
        assertEquals(setOf("1"), counted("1", "3"))
        assertEquals(2, asked)
        // The editor always asks.
        counted("1", fresh = true)
        assertEquals(3, asked)
    }

    @Test
    fun `an account without a value may be left out on the web, one left out stays so`() = runTest {
        counted("1", "2")
        csv = "account_id,in_net_worth\n1,0\n2,0\n"
        now += NetWorthFlags.KEEP_MILLIS - 1
        assertEquals(setOf("1"), counted("1", "2"))
        now += 1
        assertEquals(emptySet<String>(), counted("1", "2"))
        assertEquals(2, asked)
        now += 100 * NetWorthFlags.KEEP_MILLIS
        assertEquals(emptySet<String>(), counted("1", "2"))
        assertEquals(2, asked)
    }

    @Test
    fun `an account that had a value is left out as soon as the server says so`() = runTest {
        csv = "account_id,in_net_worth\n1,1\n2,\n"
        assertEquals(setOf("2"), counted("2"))
        // 1 counted when the export was read; now it comes with `false`, so the user has left it out on the web.
        assertEquals(setOf("2"), counted("1", "2"))
        assertEquals(1, asked)
    }

    @Test
    fun `without the export the server's word stays and the next try waits`() = runTest {
        assertEquals(emptySet<String>(), counted("1", export = { throw IOException("offline") }))
        assertEquals(emptySet<String>(), counted("1"))
        assertEquals(1, asked)
        now += NetWorthFlags.RETRY_MILLIS
        assertEquals(setOf("1"), counted("1"))
        // A server that does not answer holds nobody up, and what is known stays.
        assertEquals(setOf("1"), counted("1", fresh = true, export = { awaitCancellation() }))
    }

    @Test
    fun `another server knows nothing of this one`() = runTest {
        counted("1")
        csv = "account_id,in_net_worth\n1,0\n"
        assertEquals(emptySet<String>(), counted("1", server = home.copy(baseUrl = "https://other.example")))
        assertEquals(2, asked)
    }

    @Test
    fun `what the app stores is known at once`() = runTest {
        counted("1")
        flags.written(home, "1", stored = true)
        assertEquals(emptySet<String>(), counted("1"))
        assertEquals(1, asked)
        // An answer that got lost: only the server knows.
        flags.written(home, "1", stored = false)
        assertEquals(setOf("1"), counted("1"))
        assertEquals(2, asked)
    }

    @Test
    fun `the columns are found by their names`() {
        val csv = "in_net_worth,name,account_id\r\n0,\"a, \"\"b\"\"\r\nc\",7\r\n,x,8\r\n1,y,9\r\n\r\n"
        assertEquals(mapOf("7" to false, "8" to true, "9" to false), NetWorthFlags.parse(StringReader(csv)))
        assertThrows(FireflyException.Server::class.java) { NetWorthFlags.parse(StringReader("{}")) }
    }
}
