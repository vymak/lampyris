package cz.vymak.lampyris.integration

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File

/**
 * The way of the live tests to the TEST user of a real server. Safety guards: refuses to go on for a user with role
 * "owner" (the production owner) or for a user with more than [MAX_EXISTING_TRANSACTIONS] transactions, unless
 * FIREFLY_TEST_ALLOW_OWNER=yes is set in test-server.env (only for a separate, disposable test instance).
 */
internal object LiveServer {

    private const val MAX_EXISTING_TRANSACTIONS = 200

    /** Skips the test unless FIREFLY_LIVE_TESTS=1 and test-server.env is filled in; fails when a guard refuses. */
    fun testCredentials(): Credentials {
        assumeTrue(System.getenv("FIREFLY_LIVE_TESTS") == "1", "FIREFLY_LIVE_TESTS != 1, live tests skipped")
        val file = System.getenv("FIREFLY_TEST_ENV_FILE")?.let(::File)?.takeIf { it.isFile }
            ?: listOf(File("test-server.env"), File("../test-server.env")).firstOrNull { it.isFile }
        assumeTrue(file != null, "test-server.env not found, live tests skipped")
        val env = file!!.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().trim('"') }
        val url = ServerUrl.normalize(env["FIREFLY_TEST_URL"].orEmpty()) ?: fail("FIREFLY_TEST_URL is missing or invalid")
        val token = env["FIREFLY_TEST_TOKEN"].orEmpty()
        assumeTrue(token.length > 40 && !token.startsWith("sem-vloz"), "FIREFLY_TEST_TOKEN is not filled in")
        val allowOwner = env["FIREFLY_TEST_ALLOW_OWNER"].equals("yes", ignoreCase = true)

        guardAgainstProduction(url, token, allowOwner)

        return Credentials(url, token)
    }

    /** Reads /about/user and the transaction count with plain OkHttp; fails hard if it looks like production. */
    private fun guardAgainstProduction(url: String, token: String, allowOwner: Boolean) {
        val client = ApiClientFactory.createClient(token, enableHttpLogging = false)
        fun get(path: String): String {
            val request = Request.Builder().url(ServerUrl.apiBase(url) + path).get().build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) fail<Unit>("GET $path failed with HTTP ${response.code}")
                return body
            }
        }
        val user = FireflyJson.parseToJsonElement(get("about/user")).jsonObject["data"]!!.jsonObject
        val role = user["attributes"]?.jsonObject?.get("role")?.jsonPrimitive?.content
        if (role == "owner" && !allowOwner) {
            fail<Unit>(
                "Refusing to run: the token belongs to the instance OWNER (most likely the production account). " +
                    "Use a dedicated test user, or set FIREFLY_TEST_ALLOW_OWNER=yes for a separate disposable instance.",
            )
        }
        // Without a type v6.7.25 counts no transaction at all, and this guard would let a full account pass.
        val meta = FireflyJson.parseToJsonElement(get("transactions?type=default&limit=1")).jsonObject["meta"]!!.jsonObject
        val total = meta["pagination"]?.jsonObject?.get("total")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        if (total > MAX_EXISTING_TRANSACTIONS && !allowOwner) {
            fail<Unit>("Refusing to run: the test user already has $total transactions (max $MAX_EXISTING_TRANSACTIONS).")
        }
    }

    class FixedSettings(private val credentials: Credentials) : SettingsRepository {
        override val settings: Flow<AppSettings> =
            flowOf(AppSettings(connectionMode = ConnectionMode.SERVER, serverUrl = credentials.baseUrl, themeMode = ThemeMode.SYSTEM))
        override suspend fun credentials(): Credentials = credentials
        override suspend fun saveCredentials(baseUrl: String, token: String) = Unit
        override suspend fun enableDemo() = Unit
        override suspend fun signOut() = Unit
        override suspend fun setThemeMode(mode: ThemeMode) = Unit
        override suspend fun setDynamicColor(enabled: Boolean) = Unit
        override suspend fun setAppLock(enabled: Boolean) = Unit
        override suspend fun setDefaultAccountId(id: String?) = Unit
        override suspend fun setHideAmounts(enabled: Boolean) = Unit
        override suspend fun setAiTipDismissed(dismissed: Boolean) = Unit
        override suspend fun setLocalNetworkDeclinedFor(serverUrl: String?) = Unit
    }
}
