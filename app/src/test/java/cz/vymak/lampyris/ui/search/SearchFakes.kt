package cz.vymak.lampyris.ui.search

import cz.vymak.lampyris.data.demo.DemoFireflyRepository
import cz.vymak.lampyris.data.demo.DemoManagementRepository
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.RecentSearchItem
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.domain.model.AccountListType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

internal fun offline() = FireflyException.Network(RuntimeException("offline"))

/** The demo data; counts the calls, fails while [failTags] or [failSearch], and emits [changes] only when told to. */
internal class DemoSource(
    private val demo: DemoFireflyRepository = DemoFireflyRepository(
        clock = Clock.fixed(Instant.parse("2026-12-10T09:00:00Z"), ZoneId.of("Europe/Prague")),
        latencyMs = 0,
    ),
) : FireflyRepository by demo {
    val management = DemoManagementRepository(demo)
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    var accountCalls = 0
    val searches = mutableListOf<String>()
    var failTags = false
    var failSearch = false

    override suspend fun accounts(type: AccountListType) = demo.accounts(type).also { accountCalls++ }

    override suspend fun tags() = if (failTags) throw offline() else demo.tags()

    override suspend fun searchTransactions(query: String, page: Int) = run {
        searches += query
        if (failSearch) throw offline() else demo.searchTransactions(query, page)
    }
}

internal class FakeRecent(var list: List<RecentSearchItem> = emptyList()) : RecentSearchRepository {
    override suspend fun items() = list
    override suspend fun remember(item: RecentSearchItem) {
        list = listOf(item) + list.filter { it.key != item.key }
    }
    override suspend fun removeSource(sourceKey: String) {
        list = emptyList()
    }
}

internal class FakeSettings : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings(connectionMode = ConnectionMode.DEMO))
    override suspend fun credentials(): Credentials? = null
    override suspend fun saveCredentials(baseUrl: String, token: String) = Unit
    override suspend fun enableDemo() = Unit
    override suspend fun signOut() = Unit
    override suspend fun setThemeMode(mode: ThemeMode) = settings.update { it.copy(themeMode = mode) }
    override suspend fun setDynamicColor(enabled: Boolean) = Unit
    override suspend fun setAppLock(enabled: Boolean) = Unit
    override suspend fun setDefaultAccountId(id: String?) = Unit
    override suspend fun setHideAmounts(enabled: Boolean) = settings.update { it.copy(hideAmounts = enabled) }
    override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
    override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) = Unit
}
