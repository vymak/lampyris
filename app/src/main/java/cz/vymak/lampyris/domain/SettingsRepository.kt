package cz.vymak.lampyris.domain

import kotlinx.coroutines.flow.Flow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** How the app reaches data: not set up yet, a real Firefly III server, or offline demo data. */
enum class ConnectionMode { NONE, SERVER, DEMO }

data class AppSettings(
    val connectionMode: ConnectionMode = ConnectionMode.NONE,
    /** Normalized base URL of the server, e.g. "https://firefly.example.com" (no trailing slash, no /api/v1). */
    val serverUrl: String? = null,
    /** Lampyris is dark first: the brand dark theme unless the user picks another mode. */
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** Material You colors from the wallpaper on Android 12+ instead of the brand colors (opt-in). */
    val dynamicColor: Boolean = false,
    /** Ask for biometrics / device credential when the app starts or returns from background. */
    val appLock: Boolean = false,
    /** Asset account preselected as the source of a new withdrawal. */
    val defaultAccountId: String? = null,
    /** Hide amounts on the dashboard until tapped (privacy in public). */
    val hideAmounts: Boolean = false,
    /** The AI setup tips ("Účtenky může číst AI" in the editor, the AI tip under Pravidla) were closed for good. */
    val aiTipDismissed: Boolean = false,
    /**
     * Server URL ([serverUrl] form) for which the user went on without the Android 17 local network permission
     * ("Přesto připojit" in onboarding, "Později" in the permission dialog, e.g. a server reached through a VPN): the
     * dialog is not shown on every start for it, only when the user asks for it from a network error.
     */
    val localNetworkDeclinedFor: String? = null,
) {
    /**
     * Identifies the data source: the server URL, [DEMO_SOURCE_KEY] for demo data, null while not connected. Ids of
     * accounts, budgets and the like are valid only within one source (notification taps and per-source settings).
     */
    val dataSourceKey: String?
        get() = when (connectionMode) {
            ConnectionMode.SERVER -> serverUrl
            ConnectionMode.DEMO -> DEMO_SOURCE_KEY
            ConnectionMode.NONE -> null
        }

    companion object {
        /** [dataSourceKey] of the offline demo data (never a valid server URL). */
        const val DEMO_SOURCE_KEY: String = "demo"
    }
}

data class Credentials(val baseUrl: String, val token: String)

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

    /** Forgets the server and the token and returns to onboarding (mode NONE). Other preferences stay. */
    suspend fun signOut()

    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setDynamicColor(enabled: Boolean)
    suspend fun setAppLock(enabled: Boolean)
    suspend fun setDefaultAccountId(id: String?)
    suspend fun setHideAmounts(enabled: Boolean)
    suspend fun setAiTipDismissed(dismissed: Boolean)
    suspend fun setLocalNetworkDeclinedFor(serverUrl: String?)
}
