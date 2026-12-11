package cz.vymak.lampyris.data.api

import cz.vymak.lampyris.data.api.dto.ErrorResponse
import cz.vymak.lampyris.domain.FireflyException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import retrofit2.HttpException
import java.io.IOException

/** Maps everything a Retrofit call can throw to [FireflyException]. */
object ApiErrors {

    suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: FireflyException) {
        throw e
    } catch (e: NotFireflyApiException) {
        throw FireflyException.NotFireflyApi(e.code)
    } catch (e: HttpException) {
        throw fromHttp(e.code(), e.response()?.errorBody()?.string())
    } catch (e: SerializationException) {
        throw FireflyException.Server(0, "Unexpected response from the server: ${e.message}")
    } catch (e: IllegalArgumentException) {
        // kotlinx.serialization throws IllegalArgumentException subclasses for malformed JSON too.
        throw FireflyException.Server(0, "Unexpected response from the server: ${e.message}")
    } catch (e: IOException) {
        throw FireflyException.Network(e)
    }

    fun fromHttp(code: Int, body: String?): FireflyException {
        val parsed = body?.takeIf { it.isNotBlank() }?.let {
            runCatching { FireflyJson.decodeFromString(ErrorResponse.serializer(), it) }.getOrNull()
        }
        val message = parsed?.message?.takeIf { it.isNotBlank() } ?: "HTTP $code"
        return when (code) {
            401 -> FireflyException.Unauthorized(message)
            403 -> FireflyException.Forbidden(message)
            404 -> FireflyException.NotFound(message)
            422 -> FireflyException.Validation(message, fieldErrors(parsed?.errors))
            else -> FireflyException.Server(code, message)
        }
    }

    /** Accepts `{"field": ["msg", ...]}`, `{"field": "msg"}` and `[]`. */
    fun fieldErrors(element: JsonElement?): Map<String, List<String>> {
        if (element !is JsonObject) return emptyMap()
        return element.mapValues { (_, value) ->
            when (value) {
                is JsonArray -> value.mapNotNull { it.primitiveContentOrNull() }
                else -> listOfNotNull(value.primitiveContentOrNull())
            }
        }.filterValues { it.isNotEmpty() }
    }
}
