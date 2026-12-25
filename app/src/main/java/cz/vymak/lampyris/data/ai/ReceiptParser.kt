package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.ReceiptItem
import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale

/**
 * Turns a generateContent response into a validated [ReceiptScan] (docs/AI_ATTACHMENTS_NOTES.md, Gemini §4.3, §5).
 * Structured output guarantees JSON syntax, not correct values, so every field is checked; dubious values are dropped
 * with a warning (UI language) instead of failing the whole scan.
 */
internal object ReceiptParser {

    // User-facing texts (string resources, UI language). AiException.Unreadable carries them as its message, so the UI
    // may show it as is.
    val UNREADABLE_NOT_RECEIPT: String get() = AppTexts.string(R.string.aimsg_receipt_not_receipt)
    val UNREADABLE_NOTHING: String get() = AppTexts.string(R.string.aimsg_receipt_nothing)
    val UNREADABLE_TRUNCATED: String get() = AppTexts.string(R.string.aimsg_answer_truncated)
    val UNREADABLE_FORMAT: String get() = AppTexts.string(R.string.aimsg_answer_format)
    val UNREADABLE_EMPTY: String get() = AppTexts.string(R.string.aimsg_answer_empty)

    val WARNING_TOTAL: String get() = AppTexts.string(R.string.aimsg_receipt_warning_total)
    val WARNING_DATE_UNREADABLE: String get() = AppTexts.string(R.string.aimsg_receipt_warning_date_unreadable)
    val WARNING_CURRENCY_UNREADABLE: String get() = AppTexts.string(R.string.aimsg_receipt_warning_currency_unreadable)
    val WARNING_LOW_CONFIDENCE: String get() = AppTexts.string(R.string.aimsg_receipt_warning_low_confidence)

    fun warningDateRange(date: String) = AppTexts.string(R.string.aimsg_receipt_warning_date_range, date)
    fun warningSum(sum: String, total: String) = AppTexts.string(R.string.aimsg_receipt_warning_sum, sum, total)
    fun warningCurrencyDiffers(receipt: String, expected: String) =
        AppTexts.string(R.string.aimsg_receipt_warning_currency_differs, receipt, expected)

    /** finishReason values meaning that the answer was blocked (not merely incomplete). */
    private val BLOCKING_FINISH_REASONS = setOf(
        "SAFETY", "RECITATION", "SPII", "OTHER", "BLOCKLIST", "PROHIBITED_CONTENT",
        "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION", "IMAGE_OTHER",
    )

    private val LOW_CONFIDENCE = BigDecimal("0.5")
    private val MAX_MAGNITUDE = BigDecimal("1E12")
    private val SUM_TOLERANCE = BigDecimal.ONE
    private val ISO_CURRENCY = Regex("[A-Z]{3}")
    private val CZECH_DATE = Regex("(\\d{1,2})\\.\\s*(\\d{1,2})\\.\\s*(\\d{4})")
    private val WHITESPACE = Regex("\\s+")
    private const val MAX_TEXT = 200
    private const val MAX_DESCRIPTION = 100
    private const val MAX_ITEMS = 200

    fun parse(
        responseBody: String,
        categories: ReceiptCategories,
        preferredCurrency: String?,
        today: LocalDate,
    ): ReceiptScan = toScan(answerJson(responseBody), categories, preferredCurrency, today)

    /**
     * The JSON object the model answered in a generateContent [responseBody] (shared by every structured-output
     * request). A body that is not a Gemini response -> [AiException.Server] with code 0; blocked, truncated, empty or
     * non-JSON answers -> see [answerText], [AiException.Unreadable] ([UNREADABLE_FORMAT]).
     */
    fun answerJson(responseBody: String): JsonObject {
        val response = try {
            GeminiJson.decodeFromString(GenerateContentResponse.serializer(), responseBody)
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException.
            throw AiException.Server(0, "Unexpected response from the Gemini API")
        }
        return parseJsonObject(answerText(response)) ?: throw AiException.Unreadable(UNREADABLE_FORMAT)
    }

    /**
     * The model's answer: all non-thought parts of the first candidate, concatenated (never just parts[0]).
     * Throws [AiException.Blocked] for a blocked prompt or answer, [AiException.Unreadable] for MAX_TOKENS, other
     * non-STOP endings and an empty answer.
     */
    fun answerText(response: GenerateContentResponse): String {
        response.promptFeedback?.blockReason?.takeIf { it.isNotBlank() }?.let { throw AiException.Blocked(it) }
        val candidate = response.candidates.firstOrNull() ?: throw AiException.Unreadable(UNREADABLE_EMPTY)
        val finish = candidate.finishReason
        if (finish != null && finish != "STOP") {
            if (finish in BLOCKING_FINISH_REASONS) throw AiException.Blocked(finish)
            if (finish == "MAX_TOKENS") throw AiException.Unreadable(UNREADABLE_TRUNCATED)
            throw AiException.Unreadable(UNREADABLE_FORMAT)
        }
        val text = candidate.content?.parts.orEmpty()
            .filter { it.thought != true }
            .joinToString("") { it.text.orEmpty() }
        if (text.isBlank()) throw AiException.Unreadable(UNREADABLE_EMPTY)
        return text
    }

    /** The JSON object in [text]; tolerates a Markdown code fence around it. Null when it is not a JSON object. */
    fun parseJsonObject(text: String): JsonObject? {
        val trimmed = text.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { GeminiJson.parseToJsonElement(trimmed.substring(start, end + 1)) as? JsonObject }
            .getOrNull()
    }

    fun toScan(
        json: JsonObject,
        categories: ReceiptCategories,
        preferredCurrency: String?,
        today: LocalDate,
    ): ReceiptScan {
        if (json["is_receipt"].boolOrNull() == false) throw AiException.Unreadable(UNREADABLE_NOT_RECEIPT)
        val warnings = mutableListOf<String>()

        val merchant = json["merchant"].textOrNull(MAX_TEXT)
        val total = json["total"].decimalOrNull()?.takeIf { it.signum() > 0 }
        val items = readItems(json["items"])
        val date = readDate(json["date"], today, warnings)
        if (merchant == null && total == null && items.isEmpty() && date == null) {
            throw AiException.Unreadable(UNREADABLE_NOTHING)
        }
        if (total == null) warnings.add(0, WARNING_TOTAL)
        val currency = readCurrency(json["currency"], preferredCurrency, warnings)

        val itemAmounts = items.mapNotNull { it.amount }
        if (total != null && itemAmounts.isNotEmpty()) {
            val sum = itemAmounts.fold(BigDecimal.ZERO, BigDecimal::add)
            if ((sum - total).abs() > SUM_TOLERANCE) {
                warnings += warningSum(AiFormat.money(sum, currency), AiFormat.money(total, currency))
            }
        }

        val confidence = json["confidence"].decimalOrNull()
        if (confidence != null && confidence < LOW_CONFIDENCE) warnings += WARNING_LOW_CONFIDENCE

        return ReceiptScan(
            merchant = merchant,
            date = date,
            total = total,
            currencyCode = currency,
            items = items,
            description = json["description"].textOrNull(MAX_DESCRIPTION) ?: merchant?.take(MAX_DESCRIPTION),
            categoryName = categories.match(json["category"].textOrNull(MAX_TEXT)),
            notes = notes(items, currency),
            warnings = warnings,
        )
    }

    /**
     * One line per item, e.g. "2× Rohlík … 7,80 Kč" (number format of the UI language, see [AiFormat]; quantity only
     * when it is not 1).
     */
    fun notes(items: List<ReceiptItem>, currency: String?): String? {
        if (items.isEmpty()) return null
        return items.joinToString("\n") { item ->
            buildString {
                val quantity = item.quantity
                if (quantity != null && quantity.compareTo(BigDecimal.ONE) != 0) {
                    append(AiFormat.number(quantity, minDecimals = 0)).append("× ")
                }
                append(item.name)
                item.amount?.let { append(" … ").append(AiFormat.money(it, currency)) }
            }
        }
    }

    /** ISO 4217 code from the model's answer (also "Kč" and "€"), or null. */
    fun normalizeCurrency(raw: String?): String? {
        val value = raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            ISO_CURRENCY.matches(value) -> value
            value == "KČ" || value == "KC" -> "CZK"
            value == "€" -> "EUR"
            else -> null
        }
    }

    private fun readItems(element: JsonElement?): List<ReceiptItem> = (element as? JsonArray).orEmpty()
        .asSequence()
        .mapNotNull { it as? JsonObject }
        .mapNotNull { item ->
            val name = item["name"].textOrNull(MAX_TEXT) ?: return@mapNotNull null
            ReceiptItem(
                name = name,
                quantity = item["quantity"].decimalOrNull()?.takeIf { it.signum() > 0 },
                amount = item["amount"].decimalOrNull(),
            )
        }
        .take(MAX_ITEMS)
        .toList()

    private fun readDate(element: JsonElement?, today: LocalDate, warnings: MutableList<String>): LocalDate? {
        // A missing one is told as well: the form or the row keeps the day it had.
        val date = parseDate(element.textOrNull(MAX_TEXT).orEmpty())
        if (date == null) {
            warnings += WARNING_DATE_UNREADABLE
            return null
        }
        if (date.isBefore(today.minusYears(1)) || date.isAfter(today.plusDays(7))) {
            warnings += warningDateRange(AiFormat.date(date))
            return null
        }
        return date
    }

    private fun parseDate(raw: String): LocalDate? =
        runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
            ?: CZECH_DATE.find(raw)?.let { match ->
                val (day, month, year) = match.destructured
                runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
            }

    private fun readCurrency(element: JsonElement?, preferred: String?, warnings: MutableList<String>): String? {
        val raw = element.textOrNull(MAX_TEXT)
        val code = normalizeCurrency(raw)
        if (raw != null && code == null) warnings += WARNING_CURRENCY_UNREADABLE
        if (code != null && preferred != null && code != preferred) {
            warnings += warningCurrencyDiffers(code, preferred)
        }
        return code ?: preferred
    }

    private fun JsonElement?.textOrNull(maxLength: Int): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.replace(WHITESPACE, " ").trim().takeIf { it.isNotEmpty() }?.take(maxLength)
    }

    private fun JsonElement?.boolOrNull(): Boolean? =
        (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.booleanOrNull

    /**
     * A JSON number from its literal text, or a string such as "1 234,50" (never through Double). Absurd magnitudes
     * (e.g. "1E+999999999", which would not even fit into a plain string) count as unreadable.
     */
    private fun JsonElement?.decimalOrNull(): BigDecimal? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        val text = primitive.content
        val value = if (primitive.isString) parseDecimalText(text) else text.toBigDecimalOrNull()
        return value?.takeIf { it.abs() < MAX_MAGNITUDE }
    }

    fun parseDecimalText(text: String): BigDecimal? {
        val cleaned = text.replace('−', '-')
            .filter { it.isDigit() || it == '.' || it == ',' || it == '-' || it == '+' }
        if (cleaned.isEmpty()) return null
        val lastComma = cleaned.lastIndexOf(',')
        val lastDot = cleaned.lastIndexOf('.')
        val normalized = when {
            lastComma >= 0 && lastDot >= 0 ->
                if (lastComma > lastDot) cleaned.replace(".", "").replace(',', '.') else cleaned.replace(",", "")
            lastComma >= 0 -> cleaned.replace(',', '.')
            else -> cleaned
        }
        return normalized.toBigDecimalOrNull()
    }
}

/**
 * Minimal formatting for the receipt notes and the AI warnings in the UI language ([AppTexts.language]). The data layer
 * must not depend on ui/format, so this mirrors its conventions. Czech: decimal comma, NBSP between digit groups and
 * before the unit, "Kč" for CZK, "8. 12. 2026". English: decimal point, comma between digit groups, NBSP before the
 * currency code, "8 Dec 2026".
 */
internal object AiFormat {

    private const val NBSP = '\u00A0'
    private const val MAX_DECIMALS = 4
    private val EN_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** At least [minDecimals] decimals, more only when the value has them (at most 4). */
    fun number(value: BigDecimal, minDecimals: Int, language: UiLanguage = AppTexts.language): String {
        val scale = maxOf(minDecimals, value.stripTrailingZeros().scale()).coerceIn(0, MAX_DECIMALS)
        val rounded = value.setScale(scale, RoundingMode.HALF_UP)
        val plain = rounded.abs().toPlainString()
        val integer = plain.substringBefore('.')
        val fraction = plain.substringAfter('.', "")
        val (groupSeparator, decimalMark) = when (language) {
            UiLanguage.CS -> NBSP to ','
            UiLanguage.EN -> ',' to '.'
        }
        val grouped = integer.reversed().chunked(3).joinToString(groupSeparator.toString()).reversed()
        return buildString {
            if (rounded.signum() < 0) append('-')
            append(grouped)
            if (fraction.isNotEmpty()) append(decimalMark).append(fraction)
        }
    }

    fun money(value: BigDecimal, currency: String?, language: UiLanguage = AppTexts.language): String {
        val unit = when {
            currency == null -> null
            currency == "CZK" && language == UiLanguage.CS -> "Kč"
            else -> currency
        }
        return number(value, minDecimals = 2, language = language) + (unit?.let { "$NBSP$it" } ?: "")
    }

    fun date(date: LocalDate, language: UiLanguage = AppTexts.language): String = when (language) {
        UiLanguage.CS -> "${date.dayOfMonth}.$NBSP${date.monthValue}.$NBSP${date.year}"
        // As ui/format formatDate: "Mar 1, 2019".
        UiLanguage.EN -> "${EN_MONTHS[date.monthValue - 1]}$NBSP${date.dayOfMonth}, ${date.year}"
    }
}
