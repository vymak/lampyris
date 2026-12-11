package cz.vymak.lampyris.data.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Names of the user's own objects (accounts, categories, budgets) the model may choose from in the phase 4 text
 * features (docs/PHASE4_NOTES.md F0.1; the receipt scan keeps its own [ReceiptCategories] with the same rules).
 *
 * Names are trimmed, inner whitespace (also line breaks, so a name can never break a prompt line) is collapsed to one
 * space, blank names, the [NO_CHOICE] sentinel and duplicates are dropped, and the list is capped at [maxTotal]. Up to
 * [maxEnum] names go into the JSON schema as an enum plus the [NO_CHOICE] sentinel; longer lists go into the prompt and
 * the schema field is a nullable string ("trim large enum lists", Gemini structured output). An empty list has no
 * schema property at all, because an empty enum is invalid.
 */
internal class NameChoices(
    names: List<String>,
    private val maxEnum: Int = MAX_ENUM,
    maxTotal: Int = MAX_TOTAL,
) {

    enum class Mode { NONE, ENUM, PROMPT_LIST }

    /** Normalized name to the caller's original string (returned unchanged, so the UI can match it exactly). */
    private val options: List<Pair<String, String>> = names
        .map { normalize(it) to it }
        .filter { (name, _) -> name.isNotEmpty() && name != NO_CHOICE }
        .distinctBy { it.first }
        .take(maxTotal.coerceAtLeast(0))

    /** The normalized names, as they are sent to the model. */
    val names: List<String> get() = options.map { it.first }

    val mode: Mode = when {
        options.isEmpty() -> Mode.NONE
        options.size <= maxEnum -> Mode.ENUM
        else -> Mode.PROMPT_LIST
    }

    val isEmpty: Boolean get() = options.isEmpty()

    /** The same names, never as an enum (the retry after a 400 for a schema that is too complex). */
    fun listedInPrompt(): NameChoices = NameChoices(options.map { it.second }, maxEnum = 0, maxTotal = options.size)

    /**
     * The caller's original name for the model's [answer]: exact match of the normalized text first, then ignoring
     * case. Null for null, blank, the [NO_CHOICE] sentinel and any name that is not in the list.
     */
    fun match(answer: String?): String? {
        val name = answer?.let(::normalize)?.takeIf { it.isNotEmpty() && it != NO_CHOICE } ?: return null
        val exact = options.firstOrNull { it.first == name }
        return (exact ?: options.firstOrNull { it.first.equals(name, ignoreCase = true) })?.second
    }

    /**
     * Schema of a single choice: ENUM `{"type":"string","enum":[…names,"—"]}`, PROMPT_LIST `{"type":["string","null"]}`
     * (the names are in the prompt), NONE null (drop the property and its `required` entry).
     */
    fun scalarSchema(description: String): JsonObject? = when (mode) {
        Mode.NONE -> null
        Mode.ENUM -> buildJsonObject {
            put("type", "string")
            putJsonArray("enum") {
                names.forEach { add(it) }
                add(NO_CHOICE)
            }
            put("description", description)
        }
        Mode.PROMPT_LIST -> buildJsonObject {
            putJsonArray("type") {
                add("string")
                add("null")
            }
            put("description", description)
        }
    }

    companion object {
        /** Up to this many names go into the schema as an enum (heuristic, not a documented Gemini limit). */
        const val MAX_ENUM = 50
        /** At most this many names of one kind are sent at all. */
        const val MAX_TOTAL = 100
        /** "None of the listed names fits" in enum mode (U+2014). */
        const val NO_CHOICE = "—"
        private val WHITESPACE = Regex("\\s+")

        fun normalize(name: String): String = name.replace(WHITESPACE, " ").trim()
    }
}
