package cz.vymak.lampyris.data.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * JSON configuration for the Firefly III API.
 * - ignoreUnknownKeys: the API adds fields between versions.
 * - isLenient: some ids/currency ids arrive as numbers where most are strings (decoded into String fields).
 * - coerceInputValues: null for a non-null field with a default takes the default.
 * - explicitNulls = false: request bodies omit null fields instead of sending "null".
 */
val FireflyJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
}

/**
 * A map of strings that PHP serializes as `{}` normally but as `[]` when empty (e.g. chart `entries`,
 * `pc_entries`). Values may be strings, numbers or null; null values are dropped.
 */
object FlexibleStringMapSerializer : KSerializer<Map<String, String>> {
    private val delegate = MapSerializer(String.serializer(), String.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): Map<String, String> {
        val input = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        return when (val element = input.decodeJsonElement()) {
            is JsonObject -> element.mapNotNull { (k, v) -> v.primitiveContentOrNull()?.let { k to it } }.toMap()
            is JsonArray -> {
                // A non-empty JSON list: use the index as key (does not occur for the fields we use, but be tolerant).
                element.mapIndexedNotNull { i, v -> v.primitiveContentOrNull()?.let { i.toString() to it } }.toMap()
            }
            else -> emptyMap()
        }
    }

    override fun serialize(encoder: Encoder, value: Map<String, String>) {
        val output = encoder as? JsonEncoder ?: return delegate.serialize(encoder, value)
        output.encodeJsonElement(JsonObject(value.mapValues { JsonPrimitive(it.value) }))
    }
}

/**
 * A list that may arrive as `[...]`, as an object keyed by index (`{"0": ..., "1": ...}`), or as null.
 * Elements are decoded with [elementSerializer]; undecodable elements are skipped.
 */
class FlexibleListSerializer<T>(private val elementSerializer: KSerializer<T>) : KSerializer<List<T>> {
    private val delegate = kotlinx.serialization.builtins.ListSerializer(elementSerializer)
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): List<T> {
        val input = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val elements: List<JsonElement> = when (val element = input.decodeJsonElement()) {
            is JsonArray -> element
            is JsonObject -> element.values.toList()
            else -> emptyList()
        }
        return elements.mapNotNull { runCatching { input.json.decodeFromJsonElement(elementSerializer, it) }.getOrNull() }
    }

    override fun serialize(encoder: Encoder, value: List<T>) = delegate.serialize(encoder, value)
}

internal fun JsonElement.primitiveContentOrNull(): String? =
    if (this is JsonNull) null else (this as? JsonPrimitive)?.jsonPrimitive?.contentOrNull
