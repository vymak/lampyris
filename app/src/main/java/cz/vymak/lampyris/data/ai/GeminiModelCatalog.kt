package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.domain.ai.AiModel

/**
 * Which models of `models.list` the picker offers, and in which order (docs/AI_ATTACHMENTS_NOTES.md, Gemini §3).
 * The API has no modality flags, so the filter is name-based: general Gemini models with generateContent, without
 * embedding, speech, image/video generation, live, robotics, agent and other special-purpose variants.
 */
internal object GeminiModelCatalog {

    /** Fastest and cheapest general model, on the free tier, recommended by Google for structured JSON extraction. */
    const val RECOMMENDED_ID = "gemini-3.5-flash-lite"

    /** Offered when models.list succeeds but nothing passes the filter (the smoke test still checks the choice). */
    val FALLBACK: List<AiModel> = listOf(
        AiModel(id = RECOMMENDED_ID, displayName = "Gemini 3.5 Flash-Lite", supportsThinking = true, recommended = true),
        AiModel(id = "gemini-4-hydrogen", displayName = "Gemini 4 Hydrogen", supportsThinking = true),
    )

    /** Ids usable in a URL path segment (no "/", ":" or anything that would need escaping). */
    val MODEL_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

    private val EXCLUDED = Regex(
        "embed|tts|image|imagen|nano-banana|veo|lyria|live|native-audio|audio|transcribe|translate|robotics|" +
            "computer-use|omni|genie|decision|deep-research|antigravity|aqa|learnlm",
        RegexOption.IGNORE_CASE,
    )
    private val PREVIEW = Regex("(^|-)(preview|exp|experimental)(-|$)", RegexOption.IGNORE_CASE)
    /** Models without a free tier (Gemini §3 table): a free key fails on them with 429/403. */
    private val PAID_TIER_ONLY = Regex("^gemini-4-(neon|carbon)(-|$)", RegexOption.IGNORE_CASE)
    private val VERSION = Regex("^gemini-(\\d+)(?:\\.(\\d+))?")

    fun isReceiptCapable(model: GeminiModelDto): Boolean {
        val id = model.id
        return model.supportedGenerationMethods.any { it.equals("generateContent", ignoreCase = true) } &&
            id.startsWith("gemini-") &&
            MODEL_ID.matches(id) &&
            !EXCLUDED.containsMatchIn(id) &&
            (model.outputTokenLimit ?: 1) > 0
    }

    /**
     * Usable models, ordered: [RECOMMENDED_ID] first (when listed), then stable models before previews/experiments;
     * within each, Flash-Lite, then Flash, then the rest, newest version first. Never empty ([FALLBACK]).
     */
    fun receiptModels(models: List<GeminiModelDto>): List<AiModel> = models
        .filter(::isReceiptCapable)
        .distinctBy { it.id }
        .sortedWith(ORDER)
        .map { it.toAiModel() }
        .ifEmpty { FALLBACK }

    private val ORDER: Comparator<GeminiModelDto> = compareBy<GeminiModelDto>(
        { if (it.id == RECOMMENDED_ID) 0 else 1 },
        { if (PREVIEW.containsMatchIn(it.id)) 1 else 0 },
        { tier(it.id) },
        // Newest first; ids without a version (aliases such as "gemini-flash-latest") after the versioned ones.
        { -(version(it.id) ?: -1) },
        { it.id },
    )

    private fun tier(id: String): Int = when {
        id.contains("flash-lite", ignoreCase = true) -> 0
        id.contains("flash", ignoreCase = true) -> 1
        else -> 2
    }

    private fun version(id: String): Int? = VERSION.find(id)?.let { match ->
        val major = match.groupValues[1].toIntOrNull() ?: return@let null
        val minor = match.groupValues[2].toIntOrNull() ?: 0
        major * 1000 + minor
    }

    private fun GeminiModelDto.toAiModel() = AiModel(
        id = id,
        displayName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: id,
        description = description?.trim()?.takeIf { it.isNotEmpty() },
        supportsThinking = thinking == true,
        recommended = id == RECOMMENDED_ID,
        paidTierOnly = PAID_TIER_ONLY.containsMatchIn(id),
        preview = PREVIEW.containsMatchIn(id),
    )
}
