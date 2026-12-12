package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.api.ApiClientFactory
import cz.vymak.lampyris.data.api.ApiErrors
import cz.vymak.lampyris.data.api.FireflyJson
import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.ConnectionTester
import cz.vymak.lampyris.domain.HttpHeader
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

/**
 * Talks to the server with plain OkHttp (independent of the cached Retrofit service), so a URL and token can be
 * checked before they are stored.
 */
class RemoteConnectionTester(private val enableHttpLogging: Boolean) : ConnectionTester {

    override suspend fun test(baseUrl: String, token: String, headers: List<HttpHeader>): ServerInfo = withContext(Dispatchers.IO) {
        ApiErrors.call {
            val client = ApiClientFactory.createClient(token, enableHttpLogging, headers)
            val api = ServerUrl.apiBase(baseUrl)
            // about/user needs a valid token, so it is the real authentication check.
            val user = get(client, api + "about/user", UserEnvelope.serializer())
            val about = get(client, api + "about", AboutEnvelope.serializer())
            val currency = runCatching { get(client, api + "currencies/primary", CurrencyEnvelope.serializer()) }
                .getOrNull()?.data
            ServerInfo(
                version = about.data.version.orEmpty(),
                apiVersion = about.data.apiVersion.orEmpty(),
                userEmail = user.data.attributes.email,
                primaryCurrency = currency?.let {
                    Currency(
                        id = it.id,
                        code = it.attributes.code,
                        symbol = it.attributes.symbol ?: it.attributes.code,
                        decimals = it.attributes.decimalPlaces ?: 2,
                        name = it.attributes.name ?: it.attributes.code,
                    )
                },
            )
        }
    }

    private fun <T> get(client: OkHttpClient, url: String, deserializer: kotlinx.serialization.DeserializationStrategy<T>): T {
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.let { readLimited(it, response.code) }.orEmpty()
            if (!response.isSuccessful) throw ApiErrors.fromHttp(response.code, body)
            return FireflyJson.decodeFromString(deserializer, body)
        }
    }

    /**
     * The body as text, at most [MAX_BODY_BYTES]: the URL is whatever the user typed, so the answer may come from
     * anything, and these three answers are a few kB. More than that is not Firefly III.
     */
    private fun readLimited(body: ResponseBody, code: Int): String {
        val source = body.source()
        // True when that many bytes could be buffered, i.e. the body is longer than the limit.
        if (source.request(MAX_BODY_BYTES + 1)) throw FireflyException.Server(code, "The response is too large")
        return source.readString(body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
    }

    private companion object {
        const val MAX_BODY_BYTES = 1024L * 1024
    }

    @Serializable
    private data class AboutEnvelope(val data: About)

    @Serializable
    private data class About(
        val version: String? = null,
        @SerialName("api_version") val apiVersion: String? = null,
    )

    @Serializable
    private data class UserEnvelope(val data: UserResource)

    @Serializable
    private data class UserResource(val id: String = "", val attributes: UserAttributes = UserAttributes())

    @Serializable
    private data class UserAttributes(val email: String? = null)

    @Serializable
    private data class CurrencyEnvelope(val data: CurrencyResource)

    @Serializable
    private data class CurrencyResource(val id: String, val attributes: CurrencyAttributes)

    @Serializable
    private data class CurrencyAttributes(
        val code: String,
        val symbol: String? = null,
        val name: String? = null,
        @SerialName("decimal_places") val decimalPlaces: Int? = null,
    )
}
