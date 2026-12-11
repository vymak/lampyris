package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.shell.LaunchRequest
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/*
 * The daily reminder "Nezapomeňte zapsat dnešní výdaje" (pure logic, unit-tested): when it is due and whether to show it.
 */

/** A reminder missed while the phone was off or the alarm was moved still comes this long after its time. */
internal val REMINDER_CATCH_UP: Duration = Duration.ofHours(3)

/**
 * When the reminder at [time] fires next, seen from [now] (its zone; daylight saving gaps move it forward).
 * Today's time if still ahead; today's missed one soon (within [REMINDER_CATCH_UP], e.g. after a reboot or when the
 * app re-arms the alarm while it is about to fire) unless it was already [handledToday]; else tomorrow's.
 */
internal fun nextReminderAt(now: ZonedDateTime, time: LocalTime, handledToday: Boolean): ZonedDateTime {
    val today = now.toLocalDate().atTime(time).atZone(now.zone)
    return when {
        today.isAfter(now) -> today
        !handledToday && Duration.between(today, now) < REMINDER_CATCH_UP -> now.plusMinutes(1)
        else -> now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone)
    }
}

/**
 * Whether the reminder is shown [today]: turned on, the app connected (server or demo), not shown or skipped today
 * yet ([lastReminderDate]), and with [NotificationPrefs.reminderSkipIfEntered] only when nothing was saved in the app
 * today ([lastEntryDate]).
 */
internal fun shouldRemind(
    prefs: NotificationPrefs,
    connected: Boolean,
    today: LocalDate,
    lastEntryDate: LocalDate?,
    lastReminderDate: LocalDate?,
): Boolean = prefs.reminder && connected && lastReminderDate != today &&
    !(prefs.reminderSkipIfEntered && lastEntryDate == today)

/**
 * The reminder itself: a tap opens a new expense. It carries no data source: a new expense belongs to whatever source
 * is open, so the tap works after a switch too.
 */
internal fun reminderNotification(): AppNotification = AppNotification(
    key = "reminder",
    channel = NotificationChannelKind.REMINDER,
    title = AppTexts.string(R.string.notif_reminder_title),
    text = AppTexts.string(R.string.notif_reminder_text),
    launch = LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL),
    dataSourceKey = null,
)
