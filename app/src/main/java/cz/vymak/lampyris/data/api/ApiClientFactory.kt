package cz.vymak.lampyris.data.api

import cz.vymak.lampyris.data.settings.ServerUrl
import cz.vymak.lampyris.domain.Credentials
import cz.vymak.lampyris.domain.HttpHeader
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import okio.BufferedSink
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Builds the Retrofit service for one server and token. */
object ApiClientFactory {

    fun create(credentials: Credentials, enableHttpLogging: Boolean): FireflyApi =
        createRetrofit(
            ServerUrl.apiBase(credentials.baseUrl),
            createClient(credentials.token, enableHttpLogging, credentials.headers),
        )
            .create(FireflyApi::class.java)

    /**
     * [headers]: the extra headers of the connection (a proxy in front of the server); sent with every request and
     * redacted in the log like the token.
     */
    fun createClient(
        token: String,
        enableHttpLogging: Boolean,
        headers: List<HttpHeader> = emptyList(),
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // A redirect means a wrong URL (http -> https would turn POST into GET) or an SSO proxy login page.
        .followRedirects(false)
        .followSslRedirects(false)
        // retryOnConnectionFailure stays on (default) for reads and failed connects; writes are made one-shot so
        // OkHttp never re-sends them on its own (see OneShotWritesInterceptor).
        .addInterceptor(OneShotWritesInterceptor())
        .addInterceptor(HeadersInterceptor(token, headers))
        .addInterceptor(NotApiResponseInterceptor())
        .apply {
            if (enableHttpLogging) {
                addInterceptor(
                    HttpLoggingInterceptor().apply {
                        level = HttpLoggingInterceptor.Level.BASIC
                        redactHeader("Authorization")
                        headers.forEach { redactHeader(it.name) }
                    },
                )
            }
        }
        .build()

    fun createRetrofit(baseUrl: String, client: OkHttpClient): Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(FireflyJson.asConverterFactory("application/json".toMediaType()))
        .build()

    /**
     * Firefly III needs a JSON Accept header (otherwise errors become HTML/redirects) and a Content-Type header on
     * every POST/PUT/DELETE, even without a body (otherwise 415).
     */
    private class HeadersInterceptor(private val token: String, private val extra: List<HttpHeader>) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val original = chain.request()
            val builder = original.newBuilder()
            // First, so the app's own headers below always win (the reserved names are refused when typed anyway).
            extra.forEach { builder.header(it.name, it.value) }
            builder
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .header("User-Agent", "Lampyris-Android")
            if (original.method != "GET" && original.header("Content-Type") == null) {
                builder.header("Content-Type", "application/json")
            }
            return chain.proceed(builder.build())
        }
    }

    /**
     * Marks the body of every write (POST/PUT/PATCH/DELETE with a body) as one-shot. With the default
     * retryOnConnectionFailure(true), OkHttp 4.12 transparently re-sends a request whose body was already sent when
     * reading the response fails with a recoverable IOException (e.g. a stale keep-alive connection or a proxy
     * reset). Firefly III writes are not idempotent and POST /transactions runs with error_if_duplicate_hash=false,
     * so such a retry would silently store a duplicate. RetryAndFollowUpInterceptor.recover() never retries a
     * one-shot body once the request was sent, but still retries failures while connecting (nothing sent yet), so
     * reads and connection fallbacks keep their resilience. Retrying a write is left to the user.
     */
    private class OneShotWritesInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body
            if (body == null || body.isOneShot()) return chain.proceed(request)
            return chain.proceed(request.newBuilder().method(request.method, OneShotBody(body)).build())
        }
    }

    private class OneShotBody(private val delegate: RequestBody) : RequestBody() {
        override fun contentType(): MediaType? = delegate.contentType()
        override fun contentLength(): Long = delegate.contentLength()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    }

    /**
     * Turns redirects and HTML pages (proxy login pages such as Authelia, a web server error page, a wrong path)
     * into [NotFireflyApiException], so the user gets a useful message instead of a parse error.
     */
    private class NotApiResponseInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            ServerClock.update(response.headers.getDate("Date"))
            if (response.code in 300..399) {
                val location = response.header("Location")
                response.close()
                throw NotFireflyApiException(response.code, "redirect to ${location ?: "?"}")
            }
            val contentType = response.header("Content-Type").orEmpty()
            if (response.code != 204 && contentType.contains("text/html", ignoreCase = true)) {
                val code = response.code
                response.close()
                throw NotFireflyApiException(code, "HTML instead of JSON")
            }
            return response
        }
    }
}

/** The server answered with something that is not the Firefly III API (redirect, HTML page). */
class NotFireflyApiException(val code: Int, detail: String) : IOException("Not a Firefly III API response ($code): $detail")
