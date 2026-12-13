package cz.vymak.lampyris.domain

import cz.vymak.lampyris.domain.model.ServerInfo

/**
 * Checks a server URL and token before they are saved (onboarding, settings). Throws [FireflyException]
 * (Unauthorized for a bad token, NotFireflyApi for a wrong URL or a proxy login page, Network, ...).
 */
interface ConnectionTester {
    /**
     * [baseUrl] must already be normalized with [cz.vymak.lampyris.data.settings.ServerUrl.normalize]. [headers] are
     * the extra HTTP headers a proxy in front of the server needs (see [Credentials.headers]).
     */
    suspend fun test(baseUrl: String, token: String, headers: List<HttpHeader> = emptyList()): ServerInfo
}
