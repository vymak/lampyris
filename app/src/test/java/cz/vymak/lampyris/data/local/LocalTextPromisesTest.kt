package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** What the texts of the offline mode (`local_*`) promise about it where a server does something else. */
class LocalTextPromisesTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    /** local_subs_delete_text; with a server the transactions may go on showing the name. */
    @Test
    fun `a deleted subscription leaves its transactions without the link and its rules without effect`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val rent = phone.management.createSubscription(
            SubscriptionDraft(
                name = "Nájem", amountMin = BigDecimal("1000"), amountMax = BigDecimal("1000"),
                date = LocalDate.of(2026, 1, 5), repeatFrequency = RepeatFrequency.MONTHLY,
            ),
        )
        val paid = phone.repository.createTransaction(phone.expense(phone.split(bank, "1000", "Nájem 12").copy(subscriptionId = rent.id)))
        val unpaid = phone.repository.createTransaction(phone.expense(phone.split(bank, "1000", "Nájem 11")))
        assertEquals("Nájem", paid.first.subscriptionName)
        val group = phone.management.createRuleGroup(RuleGroupDraft("Platby"))
        val rule = phone.management.createRule(
            RuleDraft(
                groupId = group.id, title = "Nájem", moment = RuleTriggerMoment.MANUAL,
                triggers = listOf(RuleTrigger("description_contains", "Nájem")),
                actions = listOf(RuleAction("link_to_bill", "Nájem")),
            ),
        )

        phone.management.deleteSubscription(rent.id)
        phone.restart()

        assertEquals(listOf(rule.id), phone.management.rules().map { it.id })
        runCatching { phone.management.applyRule(rule.id, phone.today.minusDays(5), phone.today) }
        phone.restart()
        for (id in listOf(paid.id, unpaid.id)) {
            val split = phone.repository.transaction(id).first
            assertEquals(0, BigDecimal("1000").compareTo(split.amount))
            assertNull(split.subscriptionId)
            assertNull(split.subscriptionName)
        }
    }

    /** A refused entry speaks of the app, not of the demo or of a server. */
    @Test
    fun `a refused type of transaction does not speak of the demo`() = runBlocking<Unit> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka")
        val refused = assertThrows<FireflyException.Validation> {
            runBlocking { phone.repository.createTransaction(phone.expense(phone.split(bank, "10")).copy(type = TransactionType.OPENING_BALANCE)) }
        }
        val text = AppTexts.string(R.string.demo_transaction_type_unsupported)
        assertTrue(text in refused.message.orEmpty() || refused.fieldErrors.values.any { text in it }, "$refused ${refused.fieldErrors}")
        assertTrue("demo" !in text && "server" !in text, text)
    }
}
