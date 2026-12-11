package cz.vymak.lampyris.data.notifications

import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class NotificationSettingsCodecTest {

    @Test
    fun nothingStoredMeansEverythingOff() {
        assertEquals(NotificationSettings(), NotificationSettingsCodec.decode(null))
        assertEquals(NotificationSettings(), NotificationSettingsCodec.decode(""))
        assertFalse(NotificationSettings().prefs.any)
    }

    @Test
    fun roundTripKeepsEverything() {
        val settings = NotificationSettings(
            prefs = NotificationPrefs(
                subscriptions = true,
                subscriptionLeadDays = 3,
                budgets = true,
                lowBalance = true,
                reminder = true,
                reminderTime = LocalTime.of(21, 15),
                reminderSkipIfEntered = false,
            ),
            sources = mapOf(
                "https://firefly.example.com" to SourceNotificationState(
                    thresholds = mapOf("1" to BigDecimal("5000.00"), "7" to BigDecimal("-1500.5")),
                    fired = mapOf("sub:3:2026-12-12" to LocalDate.of(2026, 12, 11)),
                    lastCheck = Instant.parse("2026-12-11T10:15:30Z"),
                    lastCheckOk = false,
                ),
                "demo" to SourceNotificationState(thresholds = mapOf("2" to BigDecimal("100"))),
            ),
            lastEntryDate = LocalDate.of(2026, 12, 10),
            lastReminderDate = LocalDate.of(2026, 12, 9),
        )
        assertEquals(settings, NotificationSettingsCodec.decode(NotificationSettingsCodec.encode(settings)))
    }

    @Test
    fun damagedValuesFallBackInsteadOfFailing() {
        val text = """
            {"reminder":true,"reminderTime":"25:99","subscriptionLeadDays":7,"lastEntryDate":"yesterday",
             "sources":{"demo":{"thresholds":{"1":"abc","2":"10"},"fired":{"x":"nope","y":"2026-12-01"}}},"future":1}
        """.trimIndent()
        val settings = NotificationSettingsCodec.decode(text)
        assertEquals(true, settings.prefs.reminder)
        assertEquals(NotificationPrefs.DEFAULT_REMINDER_TIME, settings.prefs.reminderTime)
        assertEquals(NotificationPrefs.DEFAULT_LEAD_DAYS, settings.prefs.subscriptionLeadDays)
        assertEquals(null, settings.lastEntryDate)
        assertEquals(mapOf("2" to BigDecimal("10")), settings.source("demo").thresholds)
        assertEquals(mapOf("y" to LocalDate.of(2026, 12, 1)), settings.source("demo").fired)
        assertEquals(NotificationSettings(), NotificationSettingsCodec.decode("not json"))
    }

    @Test
    fun anotherSourceStartsEmpty() {
        val settings = NotificationSettings(
            sources = mapOf("demo" to SourceNotificationState(thresholds = mapOf("1" to BigDecimal.TEN))),
        )
        assertEquals(SourceNotificationState(), settings.source("https://other.example.com"))
        assertEquals(SourceNotificationState(), settings.source(null))
    }
}
