package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeFollowerTest {

    private val day = LocalDate.of(2026, 12, 20)
    private val settings = FakeSettings(AppSettings(connectionMode = ConnectionMode.LOCAL))
    private val notifications = FakeNotifications(NotificationSettings(prefs = NotificationPrefs(budgets = true)))
    private val checks = mutableListOf<Boolean>()
    private var refreshes = 0
    private val entries = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    private fun TestScope.follow() {
        val follower = ChangeFollower(settings, notifications, checkSoon = { checks += it }, refreshOutside = { refreshes++ }, today = { day })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { follower.follow(entries, changes) }
    }

    @Test
    fun whatTheDataDidByItselfIsNoEntryOfTheUser() = runTest {
        follow()
        changes.emit(Unit)
        assertNull(notifications.settings.value.lastEntryDate)
        assertEquals(1, refreshes)
        // It may have pushed a balance under its limit all the same.
        assertEquals(listOf(false), checks)
    }

    @Test
    fun aSavedTransactionIsTheEntryOfTheDay() = runTest {
        follow()
        entries.emit(Unit)
        changes.emit(Unit)
        assertEquals(day, notifications.settings.value.lastEntryDate)
        assertEquals(1, refreshes)
    }

    @Test
    fun theCheckAfterAChangeFollowsTheModeAndTheSwitches() = runTest {
        follow()
        settings.settings.value = AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = "https://firefly.example.com")
        changes.emit(Unit)
        assertEquals(listOf(true), checks)
        settings.settings.value = AppSettings(connectionMode = ConnectionMode.DEMO)
        changes.emit(Unit)
        settings.settings.value = AppSettings(connectionMode = ConnectionMode.LOCAL)
        notifications.settings.update { it.copy(prefs = NotificationPrefs(subscriptions = true)) }
        changes.emit(Unit)
        assertEquals(listOf(true), checks)
        assertEquals(3, refreshes)
    }
}
