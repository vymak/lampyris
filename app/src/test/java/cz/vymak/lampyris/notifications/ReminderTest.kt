package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderTest {

    private val prague = ZoneId.of("Europe/Prague")
    private val eight = LocalTime.of(20, 0)

    private fun at(text: String): ZonedDateTime = LocalDateTime.parse(text).atZone(prague)

    @Test
    fun laterTodayFiresToday() {
        assertEquals(at("2026-12-11T20:00"), nextReminderAt(at("2026-12-11T09:30"), eight, handledToday = false))
    }

    @Test
    fun afterTheTimeAndHandledFiresTomorrow() {
        assertEquals(at("2026-12-12T20:00"), nextReminderAt(at("2026-12-11T20:05"), eight, handledToday = true))
        // Exactly at the time counts as passed.
        assertEquals(at("2026-12-12T20:00"), nextReminderAt(at("2026-12-11T20:00"), eight, handledToday = true))
    }

    @Test
    fun aMissedReminderComesSoonWithinTheCatchUp() {
        // The app set the alarm again at 20:03, before it fired in its window, or the phone booted at 22:00.
        assertEquals(at("2026-12-11T20:04"), nextReminderAt(at("2026-12-11T20:03"), eight, handledToday = false))
        assertEquals(at("2026-12-11T22:01"), nextReminderAt(at("2026-12-11T22:00"), eight, handledToday = false))
    }

    @Test
    fun tooLateForTodayWaitsForTomorrow() {
        assertEquals(at("2026-12-12T20:00"), nextReminderAt(at("2026-12-11T23:30"), eight, handledToday = false))
    }

    @Test
    fun daylightSavingChangesKeepTheLocalTime() {
        // In 2027 the clocks go forward on 28 March and back on 31 October.
        val spring = nextReminderAt(at("2027-03-27T21:00"), eight, handledToday = true)
        assertEquals(LocalDateTime.parse("2027-03-28T20:00"), spring.toLocalDateTime())
        val autumn = nextReminderAt(at("2027-10-30T21:00"), eight, handledToday = true)
        assertEquals(LocalDateTime.parse("2027-10-31T20:00"), autumn.toLocalDateTime())
    }

    @Test
    fun aTimeInsideTheSpringGapMovesForward() {
        val next = nextReminderAt(at("2027-03-27T12:00"), LocalTime.of(2, 30), handledToday = true)
        assertEquals(LocalDateTime.parse("2027-03-28T03:30"), next.toLocalDateTime())
    }

    @Test
    fun remindsOnlyWhenOnConnectedAndNotYetToday() {
        val today = LocalDate.of(2026, 12, 11)
        val on = NotificationPrefs(reminder = true)
        assertTrue(shouldRemind(on, connected = true, today = today, lastEntryDate = null, lastReminderDate = null))
        assertFalse(
            shouldRemind(NotificationPrefs(), connected = true, today = today, lastEntryDate = null, lastReminderDate = null),
        )
        assertFalse(shouldRemind(on, connected = false, today = today, lastEntryDate = null, lastReminderDate = null))
        assertFalse(shouldRemind(on, connected = true, today = today, lastEntryDate = null, lastReminderDate = today))
    }

    @Test
    fun anEntryTodaySkipsTheReminderOnlyWhenWanted() {
        val today = LocalDate.of(2026, 12, 11)
        val yesterday = today.minusDays(1)
        val skip = NotificationPrefs(reminder = true, reminderSkipIfEntered = true)
        val always = NotificationPrefs(reminder = true, reminderSkipIfEntered = false)
        assertFalse(shouldRemind(skip, connected = true, today = today, lastEntryDate = today, lastReminderDate = null))
        assertTrue(shouldRemind(skip, connected = true, today = today, lastEntryDate = yesterday, lastReminderDate = null))
        assertTrue(shouldRemind(always, connected = true, today = today, lastEntryDate = today, lastReminderDate = null))
    }
}
