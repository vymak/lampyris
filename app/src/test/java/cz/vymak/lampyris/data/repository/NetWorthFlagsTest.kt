package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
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
@OptIn(ExperimentalCoroutinesApi::class)
class NetWorthFlagsTest {

    private var now = 0L
    private var asked = 0
    private var csv = "account_id,in_net_worth\n1,\n2,0\n"
    private lateinit var flags: NetWorthFlags
    private val home = Credentials("https://home.example", "a")

    private fun flagsTest(body: suspend TestScope.() -> Unit) = runTest {
        flags = NetWorthFlags(backgroundScope) { now }
        body()
    }

    private suspend fun counted(
        vararg ids: String,
        server: Credentials = home,
        fresh: Boolean = false,
        export: suspend () -> Response<ResponseBody> = { Response.success(csv.toResponseBody()) },
    ): Set<String> = flags.countedAmong(server, ids.toSet(), fresh) { asked++; export() }

    @Test
    fun `the export is asked only for what is not known`() = flagsTest {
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
    fun `an account without a value may be left out on the web, one left out stays so`() = flagsTest {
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
    fun `an account that had a value is left out as soon as the server says so`() = flagsTest {
        csv = "account_id,in_net_worth\n1,1\n2,\n"
        assertEquals(setOf("2"), counted("2"))
        // 1 counted when the export was read; now it comes with `false`, so the user has left it out on the web.
        assertEquals(setOf("2"), counted("1", "2"))
        assertEquals(1, asked)
    }

    @Test
    fun `without the export the server's word stays and the next try waits`() = flagsTest {
        assertEquals(emptySet<String>(), counted("1", export = { throw IOException("offline") }))
        assertEquals(emptySet<String>(), counted("1"))
        assertEquals(1, asked)
        now += NetWorthFlags.RETRY_MILLIS
        assertEquals(setOf("1"), counted("1"))
        // A server that does not answer holds nobody up, and what is known stays.
        assertEquals(setOf("1"), counted("1", fresh = true, export = { awaitCancellation() }))
    }

    private fun answer(csv: String): Response<ResponseBody> = Response.success(csv.toResponseBody())

    /** How often the screens have to load again from now on. */
    private fun TestScope.reloads(): () -> Int {
        var count = 0
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { flags.changes.collect { count++ } }
        return {
            runCurrent()
            count
        }
    }

    @Test
    fun `a slow export goes on, holds up only the first list and brings the screens to load again`() = flagsTest {
        val reloads = reloads()
        val slow = CompletableDeferred<Unit>()
        suspend fun list() = counted("1", "2", export = { slow.await(); answer(csv) })
        assertEquals(emptySet<String>(), list())
        assertEquals(NetWorthFlags.WAIT_MILLIS, currentTime)
        repeat(20) { assertEquals(emptySet<String>(), list()) }
        assertEquals(NetWorthFlags.WAIT_MILLIS, currentTime, "nobody else waits")
        now += 10 * NetWorthFlags.RETRY_MILLIS
        assertEquals(emptySet<String>(), list())
        slow.complete(Unit)
        assertEquals(1, reloads())
        assertEquals(setOf("1"), list())
        assertEquals(1, asked)
    }

    @Test
    fun `a slow export is read again in the background, and what is known stays until then`() = flagsTest {
        counted("1", "2", export = { delay(8_000); answer(csv) })
        runCurrent()
        delay(8_000)
        assertEquals(setOf("1"), counted("1", "2"))
        val reloads = reloads()
        val started = currentTime
        // The same answer again is no news, another one is.
        for ((value, expected) in listOf("" to 0, "0" to 1)) {
            now += NetWorthFlags.KEEP_MILLIS
            assertEquals(setOf("1"), counted("1", "2", export = { delay(8_000); answer("account_id,in_net_worth\n1,$value\n2,0\n") }))
            assertEquals(started, currentTime - if (value == "") 0 else 8_000)
            delay(8_000)
            assertEquals(expected, reloads())
        }
        assertEquals(emptySet<String>(), counted("1", "2"))
        assertEquals(3, asked)
    }

    @Test
    fun `an answer in time needs no reload`() = flagsTest {
        val reloads = reloads()
        assertEquals(setOf("1"), counted("1", "2", export = { delay(1_000); answer(csv) }))
        assertEquals(0, reloads())
    }

    @Test
    fun `the account editor waits longer, also once the export has proven slow`() = flagsTest {
        assertEquals(setOf("1"), counted("1", fresh = true, export = { delay(4_000); answer(csv) }))
        assertEquals(4_000, currentTime)
        now += NetWorthFlags.KEEP_MILLIS
        assertEquals(setOf("1"), counted("1", export = { delay(2_000); answer(csv) }))
        delay(2_000)
        // Left out on the web since: the switch must not show what was true before.
        val started = currentTime
        assertEquals(emptySet<String>(), counted("1", fresh = true, export = { delay(2_000); answer("account_id,in_net_worth\n1,0\n") }))
        assertEquals(2_000, currentTime - started)
    }

    @Test
    fun `a flag the app writes while the export is being read is not lost`() = flagsTest {
        counted("1", "2", export = { delay(8_000); answer(csv) })
        // Read before the write: it still says that 1 has no value.
        flags.written(home, "1", stored = true)
        val after = "account_id,in_net_worth\n1,0\n2,\n"
        counted("1", "2", export = { delay(100); answer(after) })
        delay(10_000)
        assertEquals(setOf("2"), counted("1", "2"))
        assertEquals(2, asked)
    }

    @Test
    fun `another server knows nothing of this one`() = flagsTest {
        counted("1")
        csv = "account_id,in_net_worth\n1,0\n"
        assertEquals(emptySet<String>(), counted("1", server = home.copy(baseUrl = "https://other.example")))
        assertEquals(2, asked)
    }

    @Test
    fun `what the app stores is known at once`() = flagsTest {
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
