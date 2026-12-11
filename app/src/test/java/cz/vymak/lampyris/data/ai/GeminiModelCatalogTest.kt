package cz.vymak.lampyris.data.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Name-based picker filter and ordering (docs/AI_ATTACHMENTS_NOTES.md, Gemini §3). */
class GeminiModelCatalogTest {

    private fun model(id: String, methods: List<String> = listOf("generateContent"), outputTokenLimit: Int? = 8192) =
        GeminiModelDto(name = "models/$id", displayName = id, supportedGenerationMethods = methods, outputTokenLimit = outputTokenLimit)

    @Test
    fun `special-purpose models are excluded`() {
        val excluded = listOf(
            "gemini-embedding-001", "gemini-embed-text", "gemini-2.5-flash-preview-tts", "gemini-2.5-flash-image",
            "gemini-3-pro-image-preview", "gemini-2.0-flash-preview-image-generation", "gemini-2.0-flash-live-001",
            "gemini-2.5-flash-native-audio-preview", "gemini-robotics-er-1.5-preview",
            "gemini-2.5-computer-use-preview-10-2025", "gemini-deep-research-pro", "gemini-learnlm-2.0", "gemini-aqa",
            "imagen-4.0-generate-001", "veo-3.0-generate-preview", "gemma-3-27b-it", "learnlm-2.0-flash-experimental",
            "aqa",
        )
        excluded.forEach { assertFalse(GeminiModelCatalog.isReceiptCapable(model(it)), it) }
        assertFalse(GeminiModelCatalog.isReceiptCapable(model("gemini-decision-1", outputTokenLimit = 0)))
        assertFalse(GeminiModelCatalog.isReceiptCapable(model("gemini-3.5-flash-lite", methods = listOf("embedContent"))))
        assertFalse(GeminiModelCatalog.isReceiptCapable(model("gemini-x/../y")))
    }

    @Test
    fun `general models with generateContent are kept, also without outputTokenLimit`() {
        listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-flash-latest", "gemini-exp-1206")
            .forEach { assertTrue(GeminiModelCatalog.isReceiptCapable(model(it)), it) }
        assertTrue(GeminiModelCatalog.isReceiptCapable(model("gemini-4-neon", outputTokenLimit = null)))
        assertTrue(GeminiModelCatalog.isReceiptCapable(model("gemini-4-carbon", methods = listOf("GenerateContent"))))
    }

    @Test
    fun `without the recommended model the order still starts with the newest stable flash-lite`() {
        val ids = GeminiModelCatalog.receiptModels(
            listOf("gemini-4-hydrogen", "gemini-2.5-flash-lite", "gemini-3.1-flash-lite-preview", "gemini-3.1-flash-lite",
                "gemini-3.8-flash").map { model(it) },
        ).map { it.id }
        assertEquals(
            listOf("gemini-3.1-flash-lite", "gemini-2.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen",
                "gemini-3.1-flash-lite-preview"),
            ids,
        )
    }

    @Test
    fun `only the recommended model is marked as recommended, paid-only and preview models are flagged`() {
        val models = GeminiModelCatalog.receiptModels(
            listOf("gemini-2.5-flash-lite", "gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen",
                "gemini-3.1-flash-lite-preview").map { model(it) },
        ).associateBy { it.id }
        // Without gemini-3.5-flash-lite in the list, the first model in the order is NOT labelled as recommended.
        assertTrue(models.values.none { it.recommended })
        assertEquals(setOf("gemini-4-neon", "gemini-4-carbon"), models.values.filter { it.paidTierOnly }.map { it.id }.toSet())
        assertEquals(listOf("gemini-3.1-flash-lite-preview"), models.values.filter { it.preview }.map { it.id })

        val withRecommended = GeminiModelCatalog.receiptModels(listOf(model("gemini-3.5-flash-lite"), model("gemini-4-hydrogen")))
        assertEquals(listOf(true, false), withRecommended.map { it.recommended })
        assertTrue(GeminiModelCatalog.FALLBACK.first().recommended)
    }

    @Test
    fun `nothing usable falls back to the documented default models`() {
        assertEquals(GeminiModelCatalog.FALLBACK, GeminiModelCatalog.receiptModels(emptyList()))
        assertEquals(GeminiModelCatalog.FALLBACK, GeminiModelCatalog.receiptModels(listOf(model("gemma-3-27b-it"))))
        assertEquals(GeminiModelCatalog.RECOMMENDED_ID, GeminiModelCatalog.FALLBACK.first().id)
    }
}
