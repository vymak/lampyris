package cz.vymak.lampyris.data.api

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Date

/**
 * Offset between the device clock and the server clock, learned from the HTTP `Date` header of every response.
 *
 * Why: Firefly III computes `current_balance` at the server's "now" and leaves out transactions dated later. A new
 * transaction saved with the device's current time is in the server's future when the device clock runs ahead
 * (observed: 2 s on a LAN server), so it would be missing from balances until the server clock catches up.
 */
object ServerClock {

    @Volatile
    private var offsetMillis: Long = 0

    /** Called for every HTTP response; [serverDate] is the parsed `Date` header (1 s resolution). */
    fun update(serverDate: Date?, receivedAtMillis: Long = System.currentTimeMillis()) {
        if (serverDate != null) offsetMillis = serverDate.time - receivedAtMillis
    }

    /** The server's current time as far as we know. */
    fun now(): Instant = Instant.now().plusMillis(offsetMillis)

    /**
     * Moves a time that is just slightly in the server's future (on the same day, at most [tolerance] ahead) to
     * shortly before the server's now. Deliberately future-dated transactions and other days stay unchanged.
     */
    fun clampNearFuture(
        dateTime: OffsetDateTime,
        tolerance: Duration = Duration.ofMinutes(15),
        serverNow: Instant = now(),
    ): OffsetDateTime {
        // 2 s margin: the Date header has whole-second resolution.
        val safeNow = serverNow.minusSeconds(2).atOffset(dateTime.offset).truncatedTo(ChronoUnit.SECONDS)
        val ahead = Duration.between(safeNow, dateTime)
        return if (!ahead.isNegative && !ahead.isZero && ahead <= tolerance && dateTime.toLocalDate() == safeNow.toLocalDate()) {
            safeNow
        } else {
            dateTime
        }
    }
}
