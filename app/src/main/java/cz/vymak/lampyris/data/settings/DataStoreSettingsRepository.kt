package cz.vymak.lampyris.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.domain.AccentColor
import cz.vymak.lampyris.domain.AppLockDelay
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.math.BigDecimal

private val MODE = stringPreferencesKey("connection_mode")
private val PLANNED_INCOME = stringPreferencesKey("planned_income")

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = {
        listOf(SealPrivateDocument(PLANNED_INCOME, inStore = { it[MODE] == ConnectionMode.LOCAL.name }, isPrivate = { true }))
    },
)

class DataStoreSettingsRepository(
    context: Context,
    private val cipher: TokenCipher = TokenCipher(),
    /** The planned income of the offline mode is encrypted like the rest of what belongs to its data. */
    private val texts: PrivateTexts = PrivateTexts.shared,
) : SettingsRepository {

    private val dataStore = context.applicationContext.settingsDataStore

    private val preferences: Flow<Preferences> = dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val settings: Flow<AppSettings> =
        preferences.map { it.toSettings(plannedIncome = texts.open(it[PLANNED_INCOME])) }.distinctUntilChanged()

    override suspend fun credentials(): Credentials? {
        val prefs = preferences.first()
        if (prefs.connectionMode() != ConnectionMode.SERVER) return null
        val url = prefs[SERVER_URL] ?: return null
        val stored = prefs[TOKEN] ?: return null
        val token = withContext(Dispatchers.IO) { cipher.decrypt(stored) } ?: return null
        // Headers that cannot be decrypted any more are left out: the server then says what is missing.
        val headers = prefs[HEADERS]?.let { encrypted ->
            CustomHeaders.decode(withContext(Dispatchers.IO) { cipher.decrypt(encrypted) })
        }.orEmpty()
        return Credentials(url, token, headers)
    }

    override suspend fun saveHeaders(headers: List<HttpHeader>) {
        if (headers.isEmpty()) {
            dataStore.edit { it.remove(HEADERS) }
            return
        }
        val encrypted = withContext(Dispatchers.IO) { cipher.encrypt(CustomHeaders.encode(headers)) }
        dataStore.edit { it[HEADERS] = encrypted }
    }

    override suspend fun saveCredentials(baseUrl: String, token: String) {
        val encrypted = withContext(Dispatchers.IO) { cipher.encrypt(token.trim()) }
        dataStore.edit {
            it[SERVER_URL] = baseUrl
            it[TOKEN] = encrypted
            it[MODE] = ConnectionMode.SERVER.name
        }
    }

    override suspend fun enableDemo() {
        dataStore.edit { it[MODE] = ConnectionMode.DEMO.name }
    }

    override suspend fun enableLocal() {
        dataStore.edit { it[MODE] = ConnectionMode.LOCAL.name }
    }

    override suspend fun localDataReplaced() {
        dataStore.edit {
            it[MODE] = ConnectionMode.LOCAL.name
            it[LOCAL_DATA_GENERATION] = (it[LOCAL_DATA_GENERATION] ?: 0) + 1
        }
    }

    override suspend fun signOut() {
        dataStore.edit {
            it.remove(TOKEN)
            it.remove(HEADERS)
            it.remove(SERVER_URL)
            it.remove(DEFAULT_ACCOUNT)
            it.remove(LOCAL_NETWORK_DECLINED)
            it.remove(PLANNED_INCOME)
            it[MODE] = ConnectionMode.NONE.name
        }
        withContext(Dispatchers.IO) { cipher.deleteKey() }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[THEME] = mode.name }
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLOR] = enabled }
    }

    override suspend fun setAccentColor(accent: AccentColor) {
        dataStore.edit { it[ACCENT_COLOR] = accent.name }
    }

    override suspend fun setAppLock(enabled: Boolean) {
        dataStore.edit { it[APP_LOCK] = enabled }
    }

    override suspend fun setAppLockDelay(delay: AppLockDelay) {
        dataStore.edit { it[APP_LOCK_DELAY] = delay.name }
    }

    override suspend fun setDefaultAccountId(id: String?) {
        dataStore.edit { if (id == null) it.remove(DEFAULT_ACCOUNT) else it[DEFAULT_ACCOUNT] = id }
    }

    override suspend fun setHideAmounts(enabled: Boolean) {
        dataStore.edit { it[HIDE_AMOUNTS] = enabled }
    }

    override suspend fun setAiTipDismissed(dismissed: Boolean) {
        dataStore.edit { it[AI_TIP_DISMISSED] = dismissed }
    }

    override suspend fun setPaceExcludesSubscriptions(enabled: Boolean) {
        dataStore.edit { it[PACE_EXCLUDES_SUBSCRIPTIONS] = enabled }
    }

    override suspend fun setWearSync(enabled: Boolean) {
        dataStore.edit { it[WEAR_SYNC] = enabled }
    }

    override suspend fun setWearAmountsWithLock(enabled: Boolean) {
        dataStore.edit { it[WEAR_AMOUNTS_WITH_LOCK] = enabled }
    }

    override suspend fun setPlannedIncome(amount: BigDecimal?) {
        dataStore.edit {
            when {
                amount == null -> it.remove(PLANNED_INCOME)
                it.connectionMode() == ConnectionMode.LOCAL -> it[PLANNED_INCOME] = texts.seal(amount.toPlainString())
                else -> it[PLANNED_INCOME] = amount.toPlainString()
            }
        }
    }

    override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) {
        dataStore.edit {
            if (serverUrl == null) it.remove(LOCAL_NETWORK_DECLINED) else it[LOCAL_NETWORK_DECLINED] = serverUrl
        }
    }

    private fun Preferences.connectionMode(): ConnectionMode =
        this[MODE]?.let { name -> ConnectionMode.entries.firstOrNull { it.name == name } } ?: ConnectionMode.NONE

    private fun Preferences.toSettings(plannedIncome: String?) = AppSettings(
        connectionMode = connectionMode(),
        serverUrl = this[SERVER_URL],
        // Defaults (dark brand theme, no dynamic color) apply only while the user has never set these preferences.
        themeMode = this[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.DARK,
        dynamicColor = this[DYNAMIC_COLOR] ?: false,
        accentColor = this[ACCENT_COLOR]?.let { name -> AccentColor.entries.firstOrNull { it.name == name } } ?: AccentColor.LAMPYRIS,
        appLock = this[APP_LOCK] ?: false,
        appLockDelay = this[APP_LOCK_DELAY]?.let { name -> AppLockDelay.entries.firstOrNull { it.name == name } } ?: AppLockDelay.ONE_MINUTE,
        defaultAccountId = this[DEFAULT_ACCOUNT],
        hideAmounts = this[HIDE_AMOUNTS] ?: false,
        aiTipDismissed = this[AI_TIP_DISMISSED] ?: false,
        paceExcludesSubscriptions = this[PACE_EXCLUDES_SUBSCRIPTIONS] ?: false,
        wearSync = this[WEAR_SYNC] ?: true,
        wearAmountsWithLock = this[WEAR_AMOUNTS_WITH_LOCK] ?: false,
        localNetworkDeclinedFor = this[LOCAL_NETWORK_DECLINED],
        plannedIncome = plannedIncome?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 },
        localDataGeneration = this[LOCAL_DATA_GENERATION] ?: 0,
    )

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val TOKEN = stringPreferencesKey("token_encrypted")
        val HEADERS = stringPreferencesKey("headers_encrypted")
        val THEME = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val ACCENT_COLOR = stringPreferencesKey("accent_color")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val APP_LOCK_DELAY = stringPreferencesKey("app_lock_delay")
        val DEFAULT_ACCOUNT = stringPreferencesKey("default_account_id")
        val HIDE_AMOUNTS = booleanPreferencesKey("hide_amounts")
        val AI_TIP_DISMISSED = booleanPreferencesKey("ai_tip_dismissed")
        val PACE_EXCLUDES_SUBSCRIPTIONS = booleanPreferencesKey("pace_excludes_subscriptions")
        val WEAR_SYNC = booleanPreferencesKey("wear_sync")
        val WEAR_AMOUNTS_WITH_LOCK = booleanPreferencesKey("wear_amounts_with_lock")
        val LOCAL_NETWORK_DECLINED = stringPreferencesKey("local_network_declined_for")

        /** Stays also after [signOut]: it must never come back to a value a saved screen may still have. */
        val LOCAL_DATA_GENERATION = intPreferencesKey("local_data_generation")
    }
}
