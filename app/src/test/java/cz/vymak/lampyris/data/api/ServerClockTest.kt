package cz.vymak.lampyris.data.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.OffsetDateTime

class ServerClockTest {

    private val serverNow = Instant.parse("2026-12-10T17:32:25Z")

    @Test
    fun `a time slightly in the server's future moves to just before the server's now`() {
        val deviceNow = OffsetDateTime.parse("2026-12-10T18:32:27+01:00")
        assertEquals(
            OffsetDateTime.parse("2026-12-10T18:32:23+01:00"),
            ServerClock.clampNearFuture(deviceNow, serverNow = serverNow),
        )
    }

    @Test
    fun `past times, far future times and other days stay unchanged`() {
        val past = OffsetDateTime.parse("2026-12-10T08:00:00+01:00")
        val farFuture = OffsetDateTime.parse("2026-12-10T21:00:00+01:00")
        val tomorrow = OffsetDateTime.parse("2026-12-11T00:00:05+01:00")
        assertEquals(past, ServerClock.clampNearFuture(past, serverNow = serverNow))
        assertEquals(farFuture, ServerClock.clampNearFuture(farFuture, serverNow = serverNow))
        assertEquals(tomorrow, ServerClock.clampNearFuture(tomorrow, serverNow = serverNow))
    }
}
