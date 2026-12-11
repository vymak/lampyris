package cz.vymak.lampyris.ui.settings

import cz.vymak.lampyris.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The picker shows a short Czech description per model family instead of Google's English text. */
class AiModelDescriptionTest {

    @Test
    fun `known families get a Czech description, unknown ids none`() {
        assertEquals(R.string.ai_model_desc_flash_lite, modelDescriptionRes("gemini-3.5-flash-lite"))
        assertEquals(R.string.ai_model_desc_flash_lite, modelDescriptionRes("gemini-3.1-flash-lite-preview"))
        assertEquals(R.string.ai_model_desc_flash, modelDescriptionRes("gemini-3.8-flash"))
        assertEquals(R.string.ai_model_desc_flash, modelDescriptionRes("gemini-flash-latest"))
        assertEquals(R.string.ai_model_desc_large, modelDescriptionRes("gemini-4-hydrogen"))
        assertEquals(R.string.ai_model_desc_large, modelDescriptionRes("gemini-4-carbon"))
        assertEquals(R.string.ai_model_desc_large, modelDescriptionRes("gemini-2.5-pro"))
        assertNull(modelDescriptionRes("gemini-exp-1206"))
    }
}
