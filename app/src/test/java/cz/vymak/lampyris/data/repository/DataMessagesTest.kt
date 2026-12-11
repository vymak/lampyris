package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.data.attachments.AttachmentRules
import cz.vymak.lampyris.data.extras.ExtrasRules
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.i18n.StringResources
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.i18n.XmlTexts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Messages of the data layer come from the string resources of the UI language (strings_data.xml). */
class DataMessagesTest {

    private fun validationMessage(block: () -> Unit): String? =
        assertThrows(FireflyException.Validation::class.java) { block() }.message

    private val liability = AccountDraft(
        name = "Hypotéka",
        type = AccountType.LIABILITY,
        liabilityType = LiabilityType.MORTGAGE,
        liabilityDirection = LiabilityDirection.CREDIT,
        interest = BigDecimal("150"),
    )

    private fun emptyName() = validationMessage { ManagementWriteRequests.createCategory(CategoryDraft(name = " ")) }

    private fun longName() = validationMessage { ManagementWriteRequests.createCategory(CategoryDraft(name = "x".repeat(101))) }

    private fun badInterest() = validationMessage { ManagementWriteRequests.createAccount(liability) }

    private fun selfLink() = validationMessage { ExtrasRules.storeRequest("1", "5", "5", null) }

    @Test
    fun `validation messages are Czech by default`() {
        assertEquals("Zadejte název.", emptyName())
        assertEquals("Text může mít nejvýš 100 znaků.", longName())
        assertEquals("Úrok musí být mezi 0 a 100 %.", badInterest())
        assertEquals("Transakci nelze propojit se sebou samou.", selfLink())
    }

    @Test
    fun `validation messages follow the English UI language`() {
        XmlTexts.withLanguage(UiLanguage.EN) {
            assertEquals("Enter a name.", emptyName())
            assertEquals("The text can have at most 100 characters.", longName())
            assertEquals("Interest must be between 0 and 100%.", badInterest())
            assertEquals("A transaction can't be linked to itself.", selfLink())
            assertEquals("The transaction to link doesn't exist or was deleted.", ExtrasRules.UNKNOWN_JOURNAL)
            assertEquals("The file is empty.", AttachmentRules.FILE_EMPTY)
            assertEquals("No budget", RemoteFireflyRepository.NO_BUDGET_NAME)
        }
        // Back in Czech after the block.
        assertEquals("Bez rozpočtu", RemoteFireflyRepository.NO_BUDGET_NAME)
    }

    @Test
    fun `both languages define the same data messages with the same placeholders`() {
        val placeholder = Regex("""%\d+\$[sd]""")
        fun dataStrings(lang: String) = StringResources.load(lang).strings.filterKeys { it.startsWith("data_") }
        val cs = dataStrings("cs")
        val en = dataStrings("en")
        assertEquals(cs.keys, en.keys)
        fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.toSet()
        cs.forEach { (name, text) -> assertEquals(placeholders(text), placeholders(en.getValue(name)), name) }
    }
}
