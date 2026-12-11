package cz.vymak.lampyris.data.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.util.Base64

/**
 * The category names the model may choose from. Names are trimmed, blank and duplicate names dropped, and the list
 * is capped at [MAX_CATEGORIES]. Up to [MAX_ENUM] names go into the JSON schema as an enum (plus the
 * [NO_CATEGORY] sentinel, because an `anyOf [enum, null]` is not in the documented keyword list); longer lists go
 * into the prompt and the schema field is a plain nullable string ("trim large enum lists", Gemini §5).
 */
internal class ReceiptCategories(categories: List<String>) {

    enum class Mode { NONE, ENUM, PROMPT_LIST }

    /** Trimmed name to the caller's original string (returned unchanged, so the UI can match it exactly). */
    private val options: List<Pair<String, String>> = categories
        .map { it.replace(WHITESPACE, " ").trim() to it }
        .filter { (name, _) -> name.isNotEmpty() && name != NO_CATEGORY }
        .distinctBy { it.first }
        .take(MAX_CATEGORIES)

    val names: List<String> get() = options.map { it.first }

    val mode: Mode = when {
        options.isEmpty() -> Mode.NONE
        options.size <= MAX_ENUM -> Mode.ENUM
        else -> Mode.PROMPT_LIST
    }

    /** The caller's category for the model's answer: exact match first, then ignoring case; else null. */
    fun match(answer: String?): String? {
        val name = answer?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val exact = options.firstOrNull { it.first == name }
        return (exact ?: options.firstOrNull { it.first.equals(name, ignoreCase = true) })?.second
    }

    companion object {
        const val MAX_CATEGORIES = 100
        const val MAX_ENUM = 50
        /** "No category fits" in enum mode. */
        const val NO_CATEGORY = "—"
        private val WHITESPACE = Regex("\\s+")
    }
}

/** Request bodies for generateContent (docs/AI_ATTACHMENTS_NOTES.md, Gemini §4–§6). camelCase field names only. */
internal object GeminiRequests {

    const val SMOKE_TEST_PROMPT = "Odpověz pouze: OK"

    private const val THINKING_LOW = "LOW"
    private val GENERATION = Regex("^gemini-(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * Tiny text-only request that proves the key may run inference on the model (models.list only proves that the
     * key exists). No schema, no sampling or thinking parameters; not stored in AI Studio logs.
     */
    fun smokeTest(): JsonObject = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", SMOKE_TEST_PROMPT) } }
            }
        }
        put("store", false)
    }

    /**
     * `thinkingLevel` for a receipt scan with [modelId] (docs/AI_ATTACHMENTS_NOTES.md §4.1), or null to omit
     * thinkingConfig. LOW for `gemini-4*` and the non-Lite `gemini-3*` models: their defaults are medium or high
     * (Gemini 4 Hydrogen: high), which makes a receipt slow (risking the 90 s call timeout) and bills thousands of
     * thinking tokens. Omitted for Flash-Lite (default minimal is the cheapest), for `gemini-2.5*` and older (they
     * reject thinkingLevel with 400) and for ids without a known generation (aliases, newer generations).
     */
    fun receiptThinkingLevel(modelId: String): String? {
        val generation = GENERATION.find(modelId)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return when {
            generation !in 3..4 -> null
            modelId.contains("flash-lite", ignoreCase = true) -> null
            else -> THINKING_LOW
        }
    }

    /**
     * Receipt OCR with structured output: the image part first, then the text (generateContent guidance), JSON via
     * `responseMimeType` + `responseJsonSchema`. Deliberately NOT sent: temperature/topP/topK/candidateCount
     * (ignored or rejected on current models), maxOutputTokens (would truncate the JSON), safetySettings and
     * mediaResolution (defaults). thinkingConfig only when [thinkingLevel] is set (see [receiptThinkingLevel]).
     * `store: false` keeps receipts out of AI Studio request logs.
     */
    fun receipt(
        jpeg: ByteArray,
        categories: ReceiptCategories,
        currency: String?,
        today: LocalDate,
        thinkingLevel: String? = null,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", systemPrompt(categories)) } }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", "image/jpeg")
                                // Standard Base64 without line breaks (java.util works on the JVM in unit tests too).
                                put("data", Base64.getEncoder().encodeToString(jpeg))
                            }
                        }
                        addJsonObject { put("text", userPrompt(categories, currency, today)) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseJsonSchema", receiptSchema(categories))
                if (thinkingLevel != null) putJsonObject("thinkingConfig") { put("thinkingLevel", thinkingLevel) }
            }
            put("store", false)
        }

    fun systemPrompt(categories: ReceiptCategories): String {
        val rules = buildList {
            add(
                "Uváděj jen to, co je na účtence skutečně vidět. Nic si nedomýšlej. Co nelze spolehlivě přečíst, " +
                    "vrať jako null.",
            )
            add(
                "Částky piš jako čísla s desetinnou tečkou, bez měny, mezer a oddělovačů tisíců " +
                    "(„1 234,50 Kč“ → 1234.50).",
            )
            add(
                "total = konečná částka k úhradě po všech slevách, včetně řádku „Zaokrouhlení“ (řádek „Celkem“, " +
                    "„K úhradě“, „Celkem Kč“, „Total“). Nepoužívej mezisoučet, DPH, přijatou hotovost ani " +
                    "vrácené peníze.",
            )
            add(
                "currency = kód ISO 4217 („Kč“ → CZK, „€“ → EUR). Když měna na účtence není, použij výchozí měnu ze " +
                    "zadání; když není zadaná ani ta, vrať null.",
            )
            add(
                "date = datum nákupu ve formátu RRRR-MM-DD (na českých účtenkách obvykle DD.MM.RRRR). " +
                    "Chybí-li, vrať null.",
            )
            add(
                "items = položky v pořadí jako na účtence: name (název položky), quantity (množství, u vážených " +
                    "položek v kg), amount (cena řádku). Slevy uveď jako samostatné položky se zápornou částkou, " +
                    "„Zaokrouhlení“ jako samostatnou položku se svým znaménkem. Nezahrnuj řádky DPH, mezisoučty, " +
                    "způsob platby ani vrácené peníze.",
            )
            add(
                "merchant = obchodní název prodejce nebo provozovny (ne právnická osoba s IČO, pokud je uveden i " +
                    "obchodní název).",
            )
            add(
                "description = krátký český popis transakce do 60 znaků, např. „Nákup potravin – Albert“ nebo " +
                    "„Tankování – Shell“.",
            )
            when (categories.mode) {
                ReceiptCategories.Mode.ENUM -> add(
                    "category = nejvhodnější kategorie z povolených hodnot. Když žádná nesedí, vrať " +
                        "„${ReceiptCategories.NO_CATEGORY}“.",
                )
                ReceiptCategories.Mode.PROMPT_LIST -> add(
                    "category = přesný název nejvhodnější kategorie ze seznamu povolených kategorií v zadání. Když " +
                        "žádná nesedí, vrať null.",
                )
                ReceiptCategories.Mode.NONE -> Unit
            }
            add("confidence = tvoje celková jistota od 0 do 1.")
            add(
                "Pokud na obrázku není účtenka, nastav is_receipt na false, items na prázdný seznam, description na " +
                    "prázdný text, confidence na 0 a ostatní pole na null.",
            )
            add("Neopisuj čísla platebních karet, autorizační kódy ani jiné osobní údaje.")
        }
        return buildString {
            append("Jsi asistent pro převod účtenek do osobního účetnictví (Firefly III). ")
            append("Z fotografie vytěž údaje přesně podle zadaného JSON schématu.\nPravidla:")
            rules.forEachIndexed { index, rule -> append('\n').append(index + 1).append(". ").append(rule) }
        }
    }

    fun userPrompt(categories: ReceiptCategories, currency: String?, today: LocalDate): String = buildString {
        append("Vytěž údaje z této účtenky. Dnešní datum: ").append(today).append('.')
        if (currency != null) append(" Výchozí měna: ").append(currency).append('.')
        if (categories.mode == ReceiptCategories.Mode.PROMPT_LIST) {
            append("\nPovolené kategorie:")
            categories.names.forEach { append("\n- ").append(it) }
        }
    }

    /**
     * JSON Schema (only documented keywords: type with "null" in a type array, properties, required,
     * additionalProperties, enum, format, items, description). Amounts are numbers, so constrained decoding yields a
     * plain numeric literal that is read into BigDecimal from its text, never through Double.
     */
    fun receiptSchema(categories: ReceiptCategories): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("is_receipt") {
                put("type", "boolean")
                put("description", "true, pokud je na obrázku účtenka, paragon nebo faktura")
            }
            putJsonObject("merchant") {
                nullableType("string")
                put("description", "Obchodní název prodejce nebo provozovny")
            }
            putJsonObject("date") {
                nullableType("string")
                put("format", "date")
                put("description", "Datum nákupu RRRR-MM-DD")
            }
            putJsonObject("total") {
                nullableType("number")
                put("description", "Konečná zaplacená částka po slevách včetně zaokrouhlení, desetinná tečka, bez měny")
            }
            putJsonObject("currency") {
                nullableType("string")
                put("description", "Kód měny ISO 4217, např. CZK, EUR")
            }
            putJsonObject("items") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("name") { put("type", "string") }
                        putJsonObject("quantity") {
                            nullableType("number")
                            put("description", "Množství (u vážených položek kg)")
                        }
                        putJsonObject("amount") {
                            nullableType("number")
                            put("description", "Cena řádku; sleva záporně")
                        }
                    }
                    putJsonArray("required") { ITEM_FIELDS.forEach { add(it) } }
                    put("additionalProperties", false)
                }
            }
            putJsonObject("description") {
                put("type", "string")
                put("description", "Krátký český popis transakce, max. 60 znaků")
            }
            when (categories.mode) {
                ReceiptCategories.Mode.ENUM -> putJsonObject("category") {
                    put("type", "string")
                    putJsonArray("enum") {
                        categories.names.forEach { add(it) }
                        add(ReceiptCategories.NO_CATEGORY)
                    }
                    put(
                        "description",
                        "Nejvhodnější kategorie, nebo „${ReceiptCategories.NO_CATEGORY}“, když žádná nesedí",
                    )
                }
                ReceiptCategories.Mode.PROMPT_LIST -> putJsonObject("category") {
                    nullableType("string")
                    put("description", "Přesný název kategorie ze seznamu v zadání, nebo null")
                }
                ReceiptCategories.Mode.NONE -> Unit
            }
            putJsonObject("confidence") {
                put("type", "number")
                put("description", "Celková jistota 0 až 1")
            }
        }
        putJsonArray("required") {
            RECEIPT_FIELDS.forEach { field ->
                if (field != "category" || categories.mode != ReceiptCategories.Mode.NONE) add(field)
            }
        }
        put("additionalProperties", false)
    }

    private fun JsonObjectBuilder.nullableType(type: String) {
        putJsonArray("type") {
            add(type)
            add("null")
        }
    }

    private val ITEM_FIELDS = listOf("name", "quantity", "amount")
    private val RECEIPT_FIELDS =
        listOf("is_receipt", "merchant", "date", "total", "currency", "items", "description", "category", "confidence")
}
