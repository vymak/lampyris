package cz.vymak.lampyris.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * DTOs of /about, /about/user and /currencies/primary. Every field is nullable with a default, so a missing or
 * null field never fails the whole response (FireflyJson has coerceInputValues and ignoreUnknownKeys).
 */

/** GET about: plain JSON, not JSON:API: {"data": {"version": ..., "api_version": ..., ...}}. */
@Serializable
data class AboutResponse(
    val data: AboutData = AboutData(),
)

@Serializable
data class AboutData(
    val version: String? = null,
    @SerialName("api_version") val apiVersion: String? = null,
    @SerialName("php_version") val phpVersion: String? = null,
    val os: String? = null,
    val driver: String? = null,
)

/** Attributes of GET about/user (JSON:API resource of type "users"). */
@Serializable
data class UserAttributes(
    val email: String? = null,
    val blocked: Boolean? = null,
    val role: String? = null,
)

/** Attributes of a currency resource (GET currencies/primary). Read `primary`, not the legacy `native`/`default`. */
@Serializable
data class CurrencyAttributes(
    val code: String? = null,
    val name: String? = null,
    val symbol: String? = null,
    @SerialName("decimal_places") val decimalPlaces: Int? = null,
    val enabled: Boolean? = null,
    val primary: Boolean? = null,
)
