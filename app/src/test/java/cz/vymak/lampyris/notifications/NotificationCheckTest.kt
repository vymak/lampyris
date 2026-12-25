package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import cz.vymak.lampyris.ui.shell.LaunchRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

private const val SERVER = "https://firefly.example.com"
private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
private val today: LocalDate = LocalDate.of(2026, 12, 11)

/** An implementation of [T] whose every member throws; fakes delegate to it and override what a test needs. */
private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

internal class FakeSettings(settings: AppSettings) : SettingsRepository by unsupported<SettingsRepository>() {
    override val settings = MutableStateFlow(settings)
}

internal class FakeNotifications(settings: NotificationSettings) : NotificationSettingsRepository {
    override val settings = MutableStateFlow(settings)

    override suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs) =
        settings.update { it.copy(prefs = transform(it.prefs)) }

    override suspend fun updateSource(
        sourceKey: String,
        transform: (SourceNotificationState) -> SourceNotificationState,
    ) = settings.update { it.copy(sources = it.sources + (sourceKey to transform(it.source(sourceKey)))) }

    override suspend fun removeSource(sourceKey: String) = settings.update { it.copy(sources = it.sources - sourceKey) }

    override suspend fun setLastEntryDate(date: LocalDate) = settings.update { it.copy(lastEntryDate = date) }

    override suspend fun setLastReminderDate(date: LocalDate) = settings.update { it.copy(lastReminderDate = date) }
}

private class FakeRepository : FireflyRepository by unsupported<FireflyRepository>() {
    var subscriptions: List<Subscription> = emptyList()
    var budgets: List<Budget> = emptyList()
    var accounts: List<Account> = emptyList()
    var subscriptionsError: Exception? = null
    var budgetsError: Exception? = null
    var limitSpendingFrom: LocalDate? = null

    override suspend fun subscriptions(start: LocalDate, end: LocalDate): List<Subscription> {
        subscriptionsError?.let { throw it }
        return subscriptions
    }

    override suspend fun budgets(start: LocalDate, end: LocalDate, limitSpendingFrom: LocalDate?): List<Budget> {
        budgetsError?.let { throw it }
        this.limitSpendingFrom = limitSpendingFrom
        return budgets
    }

    override suspend fun accounts(type: AccountListType): List<Account> = accounts
}

internal class FakeSink : NotificationSink {
    val posted = mutableListOf<AppNotification>()
    var blocked: Set<NotificationChannelKind> = emptySet()

    override fun canPost(channel: NotificationChannelKind): Boolean = channel !in blocked

    override fun post(notification: AppNotification) {
        posted += notification
    }
}

class NotificationCheckTest {

    private val repository = FakeRepository().apply {
        subscriptions = listOf(subscription())
        budgets = listOf(budget(spent = "4500"))
        accounts = listOf(account(balance = "3000"))
    }
    private val sink = FakeSink()
    private val settings = FakeSettings(AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = SERVER))
    private val allOn = NotificationPrefs(subscriptions = true, budgets = true, lowBalance = true)
    private val notifications = FakeNotifications(
        NotificationSettings(
            prefs = allOn,
            sources = mapOf(SERVER to SourceNotificationState(thresholds = mapOf("7" to BigDecimal("5000")))),
        ),
    )
    private var now: ZonedDateTime = at("2026-12-11T10:00")

    private val check = NotificationCheck(repository, settings, notifications, sink, now = { now })

    private fun at(text: String): ZonedDateTime = LocalDateTime.parse(text).atZone(ZoneId.of("Europe/Prague"))

    private fun subscription() = Subscription(
        id = "3",
        name = "Netflix",
        currency = czk,
        amountMin = BigDecimal("199"),
        amountMax = BigDecimal("199"),
        date = LocalDate.of(2026, 1, 12),
        endDate = null,
        repeatFrequency = "monthly",
        skip = 0,
        active = true,
        payDates = listOf(LocalDate.of(2026, 12, 12)),
        paidDates = emptyList(),
        nextExpectedMatch = null,
        notes = null,
        groupTitle = null,
    )

    private fun budget(spent: String) = Budget(
        id = "5",
        name = "Jídlo",
        active = true,
        spent = emptyList(),
        limits = listOf(
            BudgetLimit(
                id = "50",
                budgetId = "5",
                start = LocalDate.of(2026, 12, 1),
                end = LocalDate.of(2026, 12, 31),
                amount = BigDecimal("5000"),
                currency = czk,
                spent = BigDecimal(spent),
                period = "monthly",
            ),
        ),
        autoBudgetType = null,
        autoBudgetAmount = null,
        autoBudgetPeriod = null,
        notes = null,
        order = null,
    )

    private fun account(balance: String) = Account(
        id = "7",
        name = "Běžný účet",
        type = AccountType.ASSET,
        role = "defaultAsset",
        currency = czk,
        balance = BigDecimal(balance),
        balanceInPrimary = null,
        active = true,
        includeInNetWorth = true,
        accountNumber = null,
        iban = null,
        liabilityType = null,
        liabilityDirection = null,
        notes = null,
        lastActivity = null,
        order = null,
        groupTitle = null,
    )

    private val sourceState get() = notifications.settings.value.source(SERVER)

    @Test
    fun theFirstCheckShowsEachKindAndRemembersIt() = runTest {
        val result = check.run(manual = false)

        assertEquals(CheckResult.Done(shown = 3, failed = false), result)
        assertEquals(listOf("sub:3:2026-12-12", "budget:50:80", "low:7"), sink.posted.map { it.key })
        assertEquals(
            listOf(LaunchRequest.Subscriptions, LaunchRequest.BudgetDetail("5"), LaunchRequest.AccountDetail("7")),
            sink.posted.map { it.launch },
        )
        assertTrue(sink.posted.all { it.dataSourceKey == SERVER })
        assertEquals(setOf("sub:3:2026-12-12", "budget:50:80", "low:7"), sourceState.fired.keys)
        assertEquals(LocalDate.of(2026, 12, 11), repository.limitSpendingFrom, "a limit counts its last day too")
        assertEquals(true, sourceState.lastCheckOk)
        assertEquals(now.toInstant(), sourceState.lastCheck)
    }

    @Test
    fun theNextPeriodicCheckShowsOnlyWhatIsNew() = runTest {
        check.run(manual = false)
        sink.posted.clear()
        repository.budgets = listOf(budget(spent = "5200"))

        assertEquals(CheckResult.Done(shown = 1, failed = false), check.run(manual = false))
        assertEquals(listOf("budget:50:100"), sink.posted.map { it.key })
    }

    @Test
    fun aCheckOnRequestShowsEverythingThatAppliesAgain() = runTest {
        check.run(manual = false)
        sink.posted.clear()

        assertEquals(CheckResult.Done(shown = 3, failed = false), check.run(manual = true))
    }

    @Test
    fun theDemoIsCheckedOnlyOnRequest() = runTest {
        settings.settings.value = AppSettings(connectionMode = ConnectionMode.DEMO)
        notifications.settings.update {
            it.copy(sources = mapOf(AppSettings.DEMO_SOURCE_KEY to SourceNotificationState(thresholds = mapOf("7" to BigDecimal("5000")))))
        }

        assertEquals(CheckResult.NotConnected, check.run(manual = false))
        assertTrue(sink.posted.isEmpty())
        assertEquals(CheckResult.Done(shown = 3, failed = false), check.run(manual = true))
        assertTrue(sink.posted.all { it.dataSourceKey == AppSettings.DEMO_SOURCE_KEY })
    }

    @Test
    fun nothingWithoutAConnectionOrAKind() = runTest {
        settings.settings.value = AppSettings(connectionMode = ConnectionMode.NONE)
        assertEquals(CheckResult.NotConnected, check.run(manual = true))

        settings.settings.value = AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = SERVER)
        notifications.settings.update { it.copy(prefs = NotificationPrefs(reminder = true)) }
        assertEquals(CheckResult.Disabled, check.run(manual = false))
        assertTrue(sink.posted.isEmpty())
    }

    @Test
    fun nightChecksWaitButARequestDoesNot() = runTest {
        now = at("2026-12-11T22:30")
        assertEquals(CheckResult.QuietHours, check.run(manual = false))
        assertTrue(sink.posted.isEmpty())
        assertTrue(sourceState.fired.isEmpty())

        assertEquals(CheckResult.Done(shown = 3, failed = false), check.run(manual = true))
    }

    @Test
    fun anUnreachableServerIsRecordedWithoutErrorNotifications() = runTest {
        repository.subscriptionsError = FireflyException.Network(RuntimeException("timeout"))
        repository.budgetsError = FireflyException.Network(RuntimeException("timeout"))

        val result = check.run(manual = false)

        // The balances could still be read.
        assertEquals(CheckResult.Done(shown = 1, failed = true), result)
        assertEquals(listOf("low:7"), sink.posted.map { it.key })
        assertEquals(false, sourceState.lastCheckOk)
    }

    @Test
    fun blockedChannelsAreSkipped() = runTest {
        sink.blocked = setOf(NotificationChannelKind.BUDGETS, NotificationChannelKind.LOW_BALANCE)
        assertEquals(CheckResult.Done(shown = 1, failed = false), check.run(manual = false))
        assertEquals(listOf(NotificationChannelKind.SUBSCRIPTIONS), sink.posted.map { it.channel })

        sink.blocked = NotificationChannelKind.entries.toSet()
        assertEquals(CheckResult.NotificationsBlocked, check.run(manual = true))
    }

    @Test
    fun aLowBalanceNotifiesAgainOnlyAfterItWentUp() = runTest {
        notifications.settings.update { it.copy(prefs = NotificationPrefs(lowBalance = true)) }
        check.run(manual = false)
        assertEquals(1, sink.posted.size)

        check.run(manual = false)
        assertEquals(1, sink.posted.size)

        repository.accounts = listOf(account(balance = "8000"))
        check.run(manual = false)
        repository.accounts = listOf(account(balance = "4000"))
        check.run(manual = false)
        assertEquals(2, sink.posted.size)
    }

    @Test
    fun textsNameTheDueDateAndAmounts() = runTest {
        check.run(manual = false)
        val (payment, budget, balance) = sink.posted

        assertEquals("Netflix", payment.title)
        assertTrue(payment.text.startsWith("Splatné zítra"), payment.text)
        assertTrue(payment.text.contains("199"), payment.text)
        assertTrue(budget.title.startsWith("Rozpočet Jídlo: 90"), budget.title)
        assertTrue(budget.text.contains("4") && budget.text.contains("5"), budget.text)
        assertTrue(balance.title.contains("Běžný účet"), balance.title)
    }

    @Test
    fun hiddenAmountsStayHiddenInNotifications() = runTest {
        settings.settings.value = settings.settings.value.copy(hideAmounts = true)
        check.run(manual = false)

        assertEquals(3, sink.posted.size)
        assertFalse(sink.posted.any { it.text.contains("Kč") || it.title.contains("Kč") }, sink.posted.toString())
    }

    /** The app lock guards an unlocked phone in someone else's hands: the notification shade must not show amounts. */
    @Test
    fun appLockHidesAmountsInNotifications() = runTest {
        settings.settings.value = settings.settings.value.copy(appLock = true)
        check.run(manual = false)

        assertEquals(3, sink.posted.size)
        assertFalse(sink.posted.any { it.text.contains("Kč") || it.title.contains("Kč") }, sink.posted.toString())
    }
}
