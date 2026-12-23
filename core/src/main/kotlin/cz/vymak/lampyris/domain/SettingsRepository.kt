package cz.vymak.lampyris.domain

import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The accent colour of the app (Settings → Barva): the Lampyris brand colours or one hue for the whole theme. */
enum class AccentColor { LAMPYRIS, ROSE, ORANGE, YELLOW, GREEN, BLUE, VIOLET }

/** How long the app may be left before the app lock asks again ([AppSettings.appLockDelay]). */
enum class AppLockDelay(val millis: Long) { IMMEDIATELY(0L), ONE_MINUTE(60_000L), FIVE_MINUTES(300_000L) }

/**
 * How the app reaches data: not set up yet, a real Firefly III server, offline demo data, or the user's own data kept
 * only in this phone ([LOCAL], the offline mode without a server).
 */
enum class ConnectionMode {
    NONE, SERVER, DEMO, LOCAL;

    /** Reading the data takes a network: work of the other modes must never wait for one. */
    val needsNetwork: Boolean get() = this == SERVER

    /** The user's real data: upcoming payments, budgets and balances are watched in the background too. */
    val checksInBackground: Boolean get() = this == SERVER || this == LOCAL
}

data class AppSettings(
    val connectionMode: ConnectionMode = ConnectionMode.NONE,
    /** Normalized base URL of the server, e.g. "https://firefly.example.com" (no trailing slash, no /api/v1). */
    val serverUrl: String? = null,
    /** Lampyris is dark first: the brand dark theme unless the user picks another mode. */
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** Material You colors from the wallpaper on Android 12+ instead of the brand colors (opt-in). */
    val dynamicColor: Boolean = false,
    /** The accent colour; [dynamicColor] (where supported) wins over it. */
    val accentColor: AccentColor = AccentColor.LAMPYRIS,
    /** Ask for biometrics / device credential when the app starts or returns from background. */
    val appLock: Boolean = false,
    /** With [appLock]: how long the app may stay in the background before it asks again. */
    val appLockDelay: AppLockDelay = AppLockDelay.ONE_MINUTE,
    /** Asset account preselected as the source of a new withdrawal. */
    val defaultAccountId: String? = null,
    /** Hide amounts on the dashboard until tapped (privacy in public). */
    val hideAmounts: Boolean = false,
    /** The AI setup tips ("Účtenky může číst AI" in the editor, the AI tip under Pravidla) were closed for good. */
    val aiTipDismissed: Boolean = false,
    /** The spending pace card on the Overview leaves out payments linked to a subscription ("Bez předplatného"). */
    val paceExcludesSubscriptions: Boolean = false,
    /** Send this month's figures to the Lampyris watch app (Settings → Watch); only matters while one is paired. */
    val wearSync: Boolean = true,
    /**
     * Send amounts to the watch even while [appLock] is on (Settings → Watch, opt-in): the watch has no lock of its own
     * for Lampyris. [hideAmounts] still keeps them off the watch.
     */
    val wearAmountsWithLock: Boolean = false,
    /**
     * Server URL ([serverUrl] form) for which the user went on without the Android 17 local network permission
     * ("Přesto připojit" in onboarding, "Později" in the permission dialog, e.g. a server reached through a VPN): the
     * dialog is not shown on every start for it, only when the user asks for it from a network error.
     */
    val localNetworkDeclinedFor: String? = null,
    /** Monthly income the budget planning counts with, in the primary currency; null = the average of the last months. */
    val plannedIncome: BigDecimal? = null,
    /**
     * Raised whenever a restored backup has replaced the offline data ([SettingsRepository.localDataReplaced]). Its ids
     * begin at 1 again, so a screen opened with another generation shows and changes other objects than it thinks.
     */
    val localDataGeneration: Int = 0,
) {
    /**
     * Identifies the data source: the server URL, [DEMO_SOURCE_KEY] for demo data, [LOCAL_SOURCE_KEY] for the offline
     * mode, null while not connected. Ids of
     * accounts, budgets and the like are valid only within one source (notification taps and per-source settings).
     */
    val dataSourceKey: String?
        get() = when (connectionMode) {
            ConnectionMode.SERVER -> serverUrl
            ConnectionMode.DEMO -> DEMO_SOURCE_KEY
            ConnectionMode.LOCAL -> LOCAL_SOURCE_KEY
            ConnectionMode.NONE -> null
        }

    /**
     * No amounts outside the app (notifications, the home screen widget): Hide amounts, or the app lock. The lock is
     * there for a phone that is unlocked and in someone else's hands, and that is where the notification shade and the
     * home screen are open to read.
     */
    val hidesAmountsOutsideApp: Boolean
        get() = hideAmounts || appLock

    /**
     * The watch gets no amounts: Hide amounts, or the app lock unless [wearAmountsWithLock] (notifications and the
     * home screen widget hide them with the app lock always, [hidesAmountsOutsideApp]).
     */
    val watchHidesAmounts: Boolean
        get() = hideAmounts || (appLock && !wearAmountsWithLock)

    companion object {
        /** [dataSourceKey] of the offline demo data (never a valid server URL). */
        const val DEMO_SOURCE_KEY: String = "demo"

        /** [dataSourceKey] of the offline mode's data (never a valid server URL). */
        const val LOCAL_SOURCE_KEY: String = "local"
    }
}

/**
 * A server connection: the address, the Personal Access Token and the extra HTTP [headers] a proxy in front of the
 * server needs (Cloudflare Access service tokens and the like). [toString] never shows the token or header values.
 */
data class Credentials(val baseUrl: String, val token: String, val headers: List<HttpHeader> = emptyList()) {
    override fun toString(): String = "Credentials(baseUrl=$baseUrl, token=<redacted>, headers=$headers)"
}

/** An extra HTTP header sent with every request to the own server (never to Google). [toString] hides the value. */
data class HttpHeader(val name: String, val value: String) {
    override fun toString(): String = "$name: <redacted>"
}

/**
 * Persistent app settings (DataStore). The Personal Access Token is stored encrypted with an Android Keystore key
 * and is never exposed through [settings]; only [credentials] returns it, for the HTTP client.
 */
interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun credentials(): Credentials?

    /** Saves a server connection and switches [AppSettings.connectionMode] to SERVER. */
    suspend fun saveCredentials(baseUrl: String, token: String)

    /** Switches to offline demo data. */
    suspend fun enableDemo()

    /** Switches to the offline mode; its data must exist already. A no-op where it is not stored (test doubles). */
    suspend fun enableLocal() {}

    /**
     * A restored backup has replaced the offline data: switches to the offline mode like [enableLocal] and raises
     * [AppSettings.localDataGeneration], both in one step. A no-op where it is not stored (test doubles).
     */
    suspend fun localDataReplaced() {}

    /** Forgets the server and the token and returns to onboarding (mode NONE). Other preferences stay. */
    suspend fun signOut()

    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setDynamicColor(enabled: Boolean)
    suspend fun setAccentColor(accent: AccentColor) {}
    suspend fun setAppLock(enabled: Boolean)
    suspend fun setDefaultAccountId(id: String?)
    suspend fun setHideAmounts(enabled: Boolean)
    suspend fun setAiTipDismissed(dismissed: Boolean)
    suspend fun setLocalNetworkDeclinedFor(serverUrl: String?)

    /**
     * Replaces the extra HTTP headers of the server connection (stored encrypted like the token, removed by [signOut]).
     * Saved before [saveCredentials] when connecting. A no-op where they are not stored (test doubles).
     */
    suspend fun saveHeaders(headers: List<HttpHeader>) {}

    /** [AppSettings.paceExcludesSubscriptions]; a no-op where it is not stored (test doubles). */
    suspend fun setPaceExcludesSubscriptions(enabled: Boolean) {}

    /** [AppSettings.appLockDelay]; a no-op where it is not stored (test doubles). */
    suspend fun setAppLockDelay(delay: AppLockDelay) {}

    /** [AppSettings.wearSync]; a no-op where it is not stored (test doubles). */
    suspend fun setWearSync(enabled: Boolean) {}

    /** [AppSettings.wearAmountsWithLock]; a no-op where it is not stored (test doubles). */
    suspend fun setWearAmountsWithLock(enabled: Boolean) {}

    /** [AppSettings.plannedIncome] (removed by [signOut]); a no-op where it is not stored (test doubles). */
    suspend fun setPlannedIncome(amount: BigDecimal?) {}
}
