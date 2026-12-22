package cz.vymak.lampyris.domain.ai

import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

/*
 * Chat with the AI about the user's own data (Gemini function calling). The model never sees the data up front: it
 * asks for it through READ-ONLY tools ([ChatToolbox]), which the app runs against the FireflyRepository (server or
 * demo), and answers from their results. Nothing in the chat can write to Firefly III.
 */

/**
 * One function the model may call. [parameters] is a JSON Schema object (type object with properties), sent as the
 * declaration's `parametersJsonSchema`. [name]: a-z, 0-9 and underscores only.
 */
data class ChatTool(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

/** The read-only tools of a chat and the code that runs them. */
interface ChatToolbox {
    val tools: List<ChatTool>

    /**
     * Runs the tool [name] with the model's [args] and returns its result as a JSON object (sent back to the model as
     * the function response). Invalid arguments or failures are returned as `{"error": "..."}`, never thrown, so the
     * model can correct itself; only [kotlinx.coroutines.CancellationException] is rethrown.
     */
    suspend fun call(name: String, args: JsonObject): JsonObject
}

/**
 * The conversation so far, opaque to the UI: the raw Gemini `contents` (user texts, the model's turns kept VERBATIM
 * with their thought signatures, function responses). [cz.vymak.lampyris.data.ai.GeminiAiRepository] reads and
 * extends it; the UI only keeps it between messages and drops it for a new conversation.
 */
class ChatHistory internal constructor(internal val contents: List<JsonObject>) {
    val isEmpty: Boolean get() = contents.isEmpty()

    companion object {
        val EMPTY = ChatHistory(emptyList())
    }
}

/** What the model is told about the situation in the system instruction. */
data class ChatContext(
    /** "Today" in the device zone; relative periods (this month, last year) are resolved against it. */
    val today: LocalDate,
    /** Primary currency code, e.g. "CZK", or null when unknown. */
    val currencyCode: String? = null,
    /** True in the demo mode (sample data, not the user's own). */
    val demo: Boolean = false,
    /** True in the offline mode: the user's own data, which no server has. */
    val offline: Boolean = false,
)

/** The model's answer to one user message. */
data class ChatAnswer(
    /** The answer text (light Markdown: **bold**, "- " lists). */
    val text: String,
    /** The history including this exchange; pass it to the next [AiRepository.chat]. */
    val history: ChatHistory,
    /** Names of the tools the model called for this answer, in order, without duplicates. */
    val toolsUsed: List<String> = emptyList(),
)
