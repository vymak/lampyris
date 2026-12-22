package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.data.local.RecordCipher
import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** The background check on the offline data: no server, no network, and what is due by itself comes first. */
class LocalNotificationCheckTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val sink = FakeSink()
    private val settings = FakeSettings(AppSettings(connectionMode = ConnectionMode.LOCAL))
    private val notifications = FakeNotifications(
        NotificationSettings(prefs = NotificationPrefs(subscriptions = true, budgets = true, lowBalance = true)),
    )
    private var time = LocalTime.of(10, 0)

    private suspend fun check(manual: Boolean = false) = NotificationCheck(
        repository = phone.repository,
        settings = settings,
        notifications = notifications,
        sink = sink,
        now = { phone.today.atTime(time).atZone(phone.zone) },
    ).run(manual)

    private val state get() = notifications.settings.value.source(AppSettings.LOCAL_SOURCE_KEY)

    private suspend fun subscription(name: String, date: LocalDate) = phone.management.createSubscription(
        SubscriptionDraft(
            name = name,
            amountMin = BigDecimal("199"),
            amountMax = BigDecimal("199"),
            date = date,
            repeatFrequency = RepeatFrequency.MONTHLY,
        ),
    )

    @Test
    fun aDuePaymentIsAnnouncedOnce() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val due = subscription("Internet", phone.today.plusDays(1))
        time = LocalTime.of(22, 0)
        assertEquals(CheckResult.QuietHours, check())
        assertTrue(sink.posted.isEmpty())

        time = LocalTime.of(10, 0)
        settings.settings.value = settings.settings.value.copy(hideAmounts = true)
        assertEquals(CheckResult.Done(shown = 1, failed = false), check())
        val key = "sub:${due.id}:${phone.today.plusDays(1)}"
        assertEquals(listOf(key), sink.posted.map { it.key })
        assertEquals("local", sink.posted.single().dataSourceKey)
        assertFalse(sink.posted.single().text.contains("199"))
        assertEquals(setOf(key), state.fired.keys)
        assertEquals(true, state.lastCheckOk)

        assertEquals(CheckResult.Done(shown = 0, failed = false), check())
        assertEquals(1, sink.posted.size)
    }

    @Test
    fun unreadableDataOnlyMarksTheCheckAsFailed() = runBlocking<Unit> {
        phone.repository.create("CZK")
        subscription("Internet", phone.today.plusDays(1))
        phone.store.key = RecordCipher.newKey()
        phone.restart()
        val rows = phone.store.rows.toMap()
        assertEquals(CheckResult.Done(shown = 0, failed = true), check())
        assertEquals(false, state.lastCheckOk)
        assertEquals(rows, phone.store.rows.toMap())
    }

    /** Nothing has to run in the background for the data itself: the next look makes what is missing. */
    @Test
    fun withoutAnyNotificationTheFirstReadMakesTheMissedPayments() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val shop = phone.management.createAccount(AccountDraft(name = "Pekárna", type = AccountType.EXPENSE))
        val first = phone.today.plusDays(1)
        phone.management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL,
                title = "Pečivo",
                firstDate = first,
                repetitionType = RepetitionType.DAILY,
                repetitionMoment = "",
                amount = BigDecimal("10"),
                transactionDescription = "Pečivo",
                sourceId = bank.id,
                destinationId = shop.id,
            ),
        )
        phone.restart(daysLater = 10)
        val made = phone.repository.transactions(1).items.filter { it.first.description == "Pečivo" }
        assertEquals((0L..9L).map { first.plusDays(it) }.toSet(), made.map { it.date.toLocalDate() }.toSet())
        assertEquals(10, made.size)
    }

    @Test
    fun afterAWeekTheRecurringPaymentsComeFirst() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "1000")
        val landlord = phone.management.createAccount(AccountDraft(name = "Pronajímatel", type = AccountType.EXPENSE))
        val dueDay = phone.today.plusDays(7)
        val rent = subscription("Nájem", dueDay)
        phone.management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL,
                title = "Nájem",
                firstDate = dueDay,
                repetitionType = RepetitionType.MONTHLY,
                repetitionMoment = "${dueDay.dayOfMonth}",
                amount = BigDecimal("900"),
                transactionDescription = "Nájem",
                sourceId = bank.id,
                destinationId = landlord.id,
                subscriptionId = rent.id,
            ),
        )
        notifications.updateSource("local") { SourceNotificationState(thresholds = mapOf(bank.id to BigDecimal("500"))) }

        phone.restart(daysLater = 7)
        // The check is the first thing that reads the data after a week.
        val result = check()
        val paid = phone.repository.transactions(1).items.any { it.first.description == "Nájem" }
        assertTrue(paid)
        assertEquals(CheckResult.Done(shown = 1, failed = false), result)
        assertEquals(listOf("low:${bank.id}"), sink.posted.map { it.key })
        val balance = phone.repository.accounts(AccountListType.ASSET).single().balance
        assertEquals(0, BigDecimal("100").compareTo(balance), "was $balance")
    }
}
