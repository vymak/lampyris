package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.i18n.AppTexts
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

    /** Its answer does not matter; in the UI language like every prompt. */
    val SMOKE_TEST_PROMPT: String get() = AppTexts.pick("Odpověz pouze: OK", "Reply only: OK")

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
        document: ByteArray,
        categories: ReceiptCategories,
        currency: String?,
        today: LocalDate,
        thinkingLevel: String? = null,
        mimeType: String = "image/jpeg",
    ): JsonObject =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    addJsonObject { put("text", systemPrompt(categories, document = mimeType != "image/jpeg")) }
                }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", mimeType)
                                // Standard Base64 without line breaks (java.util works on the JVM in unit tests too).
                                put("data", Base64.getEncoder().encodeToString(document))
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

    /**
     * The rules for the model in the UI language ([AppTexts.language]); the description the user sees comes back in
     * that language, while the receipt itself may be in any language. A [document] (a PDF rather than a photo) may
     * be an invoice or a payment confirmation as well.
     */
    fun systemPrompt(categories: ReceiptCategories, document: Boolean = false): String {
        val rules = buildList {
            if (document) {
                add(
                    AppTexts.pick(
                        "Dokument může být účtenka, faktura nebo potvrzení o platbě. U faktury je total částka k úhradě, " +
                            "date datum vystavení (ne splatnosti) a merchant dodavatel.",
                        "The document may be a receipt, an invoice or a payment confirmation. For an invoice, total is " +
                            "the amount due, date the issue date (not the due date) and merchant the supplier.",
                    ),
                )
            }
            add(
                AppTexts.pick(
                    "Uváděj jen to, co je na účtence skutečně vidět. Nic si nedomýšlej. Co nelze spolehlivě přečíst, " +
                        "vrať jako null.",
                    "Give only what is really visible on the receipt. Do not make anything up. What cannot be read " +
                        "reliably, return as null.",
                ),
            )
            add(
                AppTexts.pick(
                    "Částky piš jako čísla s desetinnou tečkou, bez měny, mezer a oddělovačů tisíců " +
                        "(„1 234,50 Kč“ → 1234.50).",
                    "Write amounts as numbers with a decimal point, without currency, spaces or thousands separators " +
                        "(\"1 234,50 Kč\" → 1234.50, \"$1,234.50\" → 1234.50).",
                ),
            )
            add(
                AppTexts.pick(
                    "total = konečná částka k úhradě po všech slevách, včetně řádku „Zaokrouhlení“ (řádek „Celkem“, " +
                        "„K úhradě“, „Celkem Kč“, „Total“). Nepoužívej mezisoučet, DPH, přijatou hotovost ani " +
                        "vrácené peníze.",
                    "total = the final amount to pay after all discounts, including the rounding line (\"Rounding\", " +
                        "Czech \"Zaokrouhlení\"; the line \"Total\", \"Amount due\", Czech \"Celkem\", \"K úhradě\"). Do " +
                        "not use the subtotal, VAT, cash tendered or change.",
                ),
            )
            add(
                AppTexts.pick(
                    "currency = kód ISO 4217 („Kč“ → CZK, „€“ → EUR). Když měna na účtence není, použij výchozí měnu ze " +
                        "zadání; když není zadaná ani ta, vrať null.",
                    "currency = ISO 4217 code (\"Kč\" → CZK, \"€\" → EUR, \"£\" → GBP). When the receipt shows no " +
                        "currency, use the default currency of the request; when there is none either, return null.",
                ),
            )
            add(
                AppTexts.pick(
                    "date = datum nákupu ve formátu RRRR-MM-DD (na českých účtenkách obvykle DD.MM.RRRR). " +
                        "Chybí-li, vrať null.",
                    "date = the purchase date as YYYY-MM-DD (Czech and most European receipts write DD.MM.YYYY, US " +
                        "receipts MM/DD/YYYY). When missing, return null.",
                ),
            )
            add(
                AppTexts.pick(
                    "items = položky v pořadí jako na účtence: name (název položky), quantity (množství, u vážených " +
                        "položek v kg), amount (cena řádku). Slevy uveď jako samostatné položky se zápornou částkou, " +
                        "„Zaokrouhlení“ jako samostatnou položku se svým znaménkem. Nezahrnuj řádky DPH, mezisoučty, " +
                        "způsob platby ani vrácené peníze.",
                    "items = the line items in the order of the receipt: name (as printed), quantity (for weighed " +
                        "items in kg), amount (the line price). Give discounts as separate items with a negative " +
                        "amount, the rounding line as a separate item with its sign. Leave out VAT lines, subtotals, " +
                        "the payment method and change.",
                ),
            )
            add(
                AppTexts.pick(
                    "merchant = obchodní název prodejce nebo provozovny (ne právnická osoba s IČO, pokud je uveden i " +
                        "obchodní název).",
                    "merchant = the trading name of the seller or the shop (not the legal entity with its company " +
                        "number when a trading name is shown as well).",
                ),
            )
            add(
                AppTexts.pick(
                    "description = krátký český popis transakce do 60 znaků, např. „Nákup potravin – Albert“ nebo " +
                        "„Tankování – Shell“.",
                    "description = a short description of the transaction in English, at most 60 characters, even " +
                        "when the receipt is in another language, e.g. \"Groceries – Albert\" or \"Fuel – Shell\".",
                ),
            )
            when (categories.mode) {
                ReceiptCategories.Mode.ENUM -> add(
                    AppTexts.pick(
                        "category = nejvhodnější kategorie z povolených hodnot. Když žádná nesedí, vrať " +
                            "„${ReceiptCategories.NO_CATEGORY}“.",
                        "category = the best fitting category from the allowed values. When none fits, return " +
                            "\"${ReceiptCategories.NO_CATEGORY}\".",
                    ),
                )
                ReceiptCategories.Mode.PROMPT_LIST -> add(
                    AppTexts.pick(
                        "category = přesný název nejvhodnější kategorie ze seznamu povolených kategorií v zadání. Když " +
                            "žádná nesedí, vrať null.",
                        "category = the exact name of the best fitting category from the list of allowed categories " +
                            "in the request. When none fits, return null.",
                    ),
                )
                ReceiptCategories.Mode.NONE -> Unit
            }
            add(
                AppTexts.pick(
                    "confidence = tvoje celková jistota od 0 do 1.",
                    "confidence = your overall confidence from 0 to 1.",
                ),
            )
            add(
                AppTexts.pick(
                    "Pokud na obrázku není účtenka, nastav is_receipt na false, items na prázdný seznam, description na " +
                        "prázdný text, confidence na 0 a ostatní pole na null.",
                    "When the picture shows no receipt, set is_receipt to false, items to an empty list, description " +
                        "to an empty text, confidence to 0 and the other fields to null.",
                ),
            )
            add(
                AppTexts.pick(
                    "Neopisuj čísla platebních karet, autorizační kódy ani jiné osobní údaje.",
                    "Do not copy payment card numbers, authorisation codes or other personal data.",
                ),
            )
        }
        return buildString {
            append(
                AppTexts.pick(
                    "Jsi asistent pro převod účtenek do osobního účetnictví (Firefly III). " +
                        "Z fotografie vytěž údaje přesně podle zadaného JSON schématu.\nPravidla:",
                    "You are an assistant that turns receipts into entries of a personal finance manager (Firefly " +
                        "III). Extract the data from the photo exactly according to the given JSON schema.\nRules:",
                ),
            )
            rules.forEachIndexed { index, rule -> append('\n').append(index + 1).append(". ").append(rule) }
        }
    }

    fun userPrompt(categories: ReceiptCategories, currency: String?, today: LocalDate): String = buildString {
        append(AppTexts.pick("Vytěž údaje z této účtenky. Dnešní datum: ", "Extract the data from this receipt. Today: "))
            .append(today).append('.')
        if (currency != null) append(AppTexts.pick(" Výchozí měna: ", " Default currency: ")).append(currency).append('.')
        if (categories.mode == ReceiptCategories.Mode.PROMPT_LIST) {
            append(AppTexts.pick("\nPovolené kategorie:", "\nAllowed categories:"))
            categories.names.forEach { append("\n- ").append(it) }
        }
    }

    /**
     * JSON Schema (only documented keywords: type with "null" in a type array, properties, required,
     * additionalProperties, enum, format, items, description). Amounts are numbers, so constrained decoding yields a
     * plain numeric literal that is read into BigDecimal from its text, never through Double. Descriptions in the UI
     * language, like the prompts.
     */
    fun receiptSchema(categories: ReceiptCategories): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("is_receipt") {
                put("type", "boolean")
                put(
                    "description",
                    AppTexts.pick(
                        "true, pokud je na obrázku účtenka, paragon nebo faktura",
                        "true when the picture shows a receipt, a till slip or an invoice",
                    ),
                )
            }
            putJsonObject("merchant") {
                nullableType("string")
                put(
                    "description",
                    AppTexts.pick("Obchodní název prodejce nebo provozovny", "Trading name of the seller or the shop"),
                )
            }
            putJsonObject("date") {
                nullableType("string")
                put("format", "date")
                put("description", AppTexts.pick("Datum nákupu RRRR-MM-DD", "Purchase date YYYY-MM-DD"))
            }
            putJsonObject("total") {
                nullableType("number")
                put(
                    "description",
                    AppTexts.pick(
                        "Konečná zaplacená částka po slevách včetně zaokrouhlení, desetinná tečka, bez měny",
                        "Final amount paid after discounts including rounding, decimal point, without currency",
                    ),
                )
            }
            putJsonObject("currency") {
                nullableType("string")
                put("description", AppTexts.pick("Kód měny ISO 4217, např. CZK, EUR", "ISO 4217 currency code, e.g. CZK, EUR"))
            }
            putJsonObject("items") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("name") { put("type", "string") }
                        putJsonObject("quantity") {
                            nullableType("number")
                            put(
                                "description",
                                AppTexts.pick("Množství (u vážených položek kg)", "Quantity (kg for weighed items)"),
                            )
                        }
                        putJsonObject("amount") {
                            nullableType("number")
                            put(
                                "description",
                                AppTexts.pick("Cena řádku; sleva záporně", "Line price; a discount is negative"),
                            )
                        }
                    }
                    putJsonArray("required") { ITEM_FIELDS.forEach { add(it) } }
                    put("additionalProperties", false)
                }
            }
            putJsonObject("description") {
                put("type", "string")
                put(
                    "description",
                    AppTexts.pick(
                        "Krátký český popis transakce, max. 60 znaků",
                        "Short English description of the transaction, at most 60 characters",
                    ),
                )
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
                        AppTexts.pick(
                            "Nejvhodnější kategorie, nebo „${ReceiptCategories.NO_CATEGORY}“, když žádná nesedí",
                            "The best fitting category, or \"${ReceiptCategories.NO_CATEGORY}\" when none fits",
                        ),
                    )
                }
                ReceiptCategories.Mode.PROMPT_LIST -> putJsonObject("category") {
                    nullableType("string")
                    put(
                        "description",
                        AppTexts.pick(
                            "Přesný název kategorie ze seznamu v zadání, nebo null",
                            "Exact category name from the list in the request, or null",
                        ),
                    )
                }
                ReceiptCategories.Mode.NONE -> Unit
            }
            putJsonObject("confidence") {
                put("type", "number")
                put("description", AppTexts.pick("Celková jistota 0 až 1", "Overall confidence 0 to 1"))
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
