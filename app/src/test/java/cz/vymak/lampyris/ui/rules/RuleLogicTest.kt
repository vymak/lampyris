package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RuleLogicTest {

    // ---- Catalogue ----

    @Test
    fun catalogueHasTheCanonicalKeysOfFirefly6715() {
        val triggers = RuleCatalog.triggers.map { it.key }
        assertEquals(144, triggers.size)
        assertEquals(144, triggers.toSet().size)
        assertEquals(22, RuleCatalog.triggers.count { it.kind == RuleValueKind.NONE })
        assertFalse("user_action" in triggers)
        // Aliases are not offered.
        assertFalse("amount_exactly" in triggers)
        assertFalse("from_account_is" in triggers)
        assertTrue("attachment_notes_are" in triggers)
        assertFalse("attachment_notes_is" in triggers)

        val actions = RuleCatalog.actions.map { it.key }
        assertEquals(23, actions.size)
        assertEquals(23, actions.toSet().size)
        assertTrue("set_transaction_date" in actions)
        assertTrue("update_piggy" in actions)
        assertEquals(listOf("delete_transaction"), RuleCatalog.actions.filter { it.destructive }.map { it.key })
        assertEquals(144, RuleCatalog.triggersForPicker.size)
        assertEquals(23, RuleCatalog.actionsForPicker.size)
    }

    @Test
    fun unknownKeysHaveNoCatalogueEntryAndKeepTheirValue() {
        assertNull(RuleCatalog.trigger("amount_exactly"))
        assertNull(RuleCatalog.action("append_description"))
        assertEquals(" 12,5 ", RuleValues.normalizeTrigger("amount_exactly", " 12,5 "))
        assertEquals("x", RuleValues.normalizeAction("future_action", "x"))
        assertNull(RuleValues.validateTrigger("amount_exactly", ""))
        assertEquals(RuleValueError.TOO_LONG, RuleValues.validateTrigger("amount_exactly", "a".repeat(256)))
    }

    // ---- Normalization and validation ----

    @Test
    fun noValueTriggersSendTrueAndNoValueActionsSendEmpty() {
        assertEquals("true", RuleValues.normalizeTrigger("has_no_category", ""))
        assertEquals("true", RuleValues.normalizeTrigger("exists", "whatever"))
        assertEquals("", RuleValues.normalizeAction("clear_category", "Potraviny"))
        assertNull(RuleValues.validateTrigger("has_no_category", "true"))
        assertNull(RuleValues.validateAction("delete_transaction", ""))
    }

    @Test
    fun amountsAreSentWithADot() {
        assertEquals("1250.50", RuleValues.normalizeTrigger("amount_more", "1 250,50"))
        assertEquals("1250.50", RuleValues.normalizeTrigger("amount_more", "1 250,50"))
        assertNull(RuleValues.validateTrigger("amount_more", "1250.50"))
        assertEquals(RuleValueError.AMOUNT, RuleValues.validateTrigger("amount_less", "-5"))
        assertEquals(RuleValueError.AMOUNT, RuleValues.validateTrigger("amount_less", "abc"))
        assertEquals(RuleValueError.AMOUNT_ZERO, RuleValues.validateAction("set_amount", "0.00"))
        assertNull(RuleValues.validateAction("set_amount", "99.9"))
        // Expressions are left to the server.
        assertNull(RuleValues.validateAction("set_amount", "=amount*2"))
    }

    private fun assertAmount(expected: String, actual: String, typed: String) =
        assertEquals(0, actual.toBigDecimal().compareTo(expected.toBigDecimal()), "$typed: $actual")

    /** "1,250" was stored as 1.25. */
    @Test
    fun thousandsAreReadLikeInOtherAmountFields() {
        for (typed in listOf("1,250", "1.250", "1 250", "1250", "1,250.00", "1.250,00", "1'250")) {
            assertAmount("1250", RuleValues.normalizeTrigger("amount_more", typed), typed)
            assertAmount("1250", RuleValues.normalizeAction("set_amount", typed), typed)
            assertNull(RuleValues.validateTrigger("amount_more", RuleValues.normalizeTrigger("amount_more", typed)), typed)
        }
        assertEquals("1250", RuleValues.normalizeTrigger("amount_more", "1,250"))
        assertEquals("1234567", RuleValues.normalizeTrigger("amount_more", "1,234,567"))
        // More decimals than the other fields take, and what is no amount at all.
        assertEquals("0.125", RuleValues.normalizeTrigger("amount_more", "0,125"))
        assertEquals("1234.567", RuleValues.normalizeTrigger("amount_more", "1234,567"))
        assertEquals("1.2345", RuleValues.normalizeTrigger("amount_more", "1,2345"))
        for (wrong in listOf("-1,250", "1,25,250", "abc")) {
            val sent = RuleValues.normalizeTrigger("amount_more", wrong)
            assertEquals(RuleValueError.AMOUNT, RuleValues.validateTrigger("amount_more", sent), wrong)
        }
        assertEquals("=1,250", RuleValues.normalizeAction("set_amount", "=1,250"))
    }

    @Test
    fun threeDecimalsAreReadWhenThePrimaryCurrencyHasThem() {
        val typed = mapOf(
            "1.250" to "1.25", "1,250" to "1.25", "12.500" to "12.5", "123.450" to "123.45", "1 250" to "1250", "1.234,567" to "1234.567",
        )
        for ((text, amount) in typed) {
            assertAmount(amount, RuleValues.normalizeTrigger("amount_more", text, decimals = 3), text)
            assertAmount(amount, RuleValues.normalizeAction("set_amount", text, decimals = 3), text)
        }
        // A currency without decimals reads thousands like one with two.
        assertEquals("1250", RuleValues.normalizeTrigger("amount_more", "1.250", decimals = 0))
    }

    @Test
    fun aStoredAmountIsNotChangedByOpeningAndSavingTheRule() {
        /** The trigger as opened and as saved again, then the same of the action. */
        fun saved(value: String): List<String> {
            val stored = rule("1", "1", 1).copy(
                triggers = listOf(RuleTrigger("amount_more", value)),
                actions = listOf(RuleAction("set_amount", value)),
            )
            val opened = stored.toForm({ 1 })
            val draft = opened.toDraft()
            return listOf(opened.triggers[0].value, draft.triggers[0].value, opened.actions[0].value, draft.actions[0].value)
        }
        assertEquals(listOf("1.25", "1.25", "1.25", "1.25"), saved("1.250"))
        // The server reads a comma as a decimal point only in the condition; the action has not worked at all.
        assertEquals(listOf("1.25", "1.25", "1,250", "1250"), saved("1,250"))
        assertEquals(listOf("12,50", "12.50", "12,50", "12.50"), saved("12,50"))
        assertEquals(List(4) { "12" }, saved("12.000"))
        assertEquals(List(4) { "1.2340" }, saved("1.234"))
        for (value in listOf("1250", "1250.50", "99.90", "0.125", "1234.567", "=amount*2")) {
            assertEquals(List(4) { value }, saved(value), value)
        }
    }

    @Test
    fun theFormIsCheckedAndSentWithTheDecimalsOfThePrimaryCurrency() {
        val typed = form(listOf(RuleItemRow(1, "amount_more", "1.234,567")), listOf(RuleItemRow(2, "set_amount", "12.500")))
        assertTrue(validateRuleForm(typed, listOf(group), decimals = 3).isEmpty())
        val sent = typed.toDraft(decimals = 3)
        assertEquals("1234.567" to "12.500", sent.triggers[0].value to sent.actions[0].value)
    }

    @Test
    fun valuesAreRequiredCappedAndFreeOfQuotes() {
        assertEquals(RuleValueError.REQUIRED, RuleValues.validateTrigger("description_contains", "  "))
        assertEquals(RuleValueError.TOO_LONG, RuleValues.validateTrigger("description_contains", "a".repeat(256)))
        assertNull(RuleValues.validateTrigger("description_contains", "a".repeat(255)))
        assertEquals(RuleValueError.QUOTE, RuleValues.validateTrigger("description_contains", "say \"hi\""))
        assertEquals(RuleValueError.REQUIRED, RuleValues.validateAction("set_category", ""))
        // convert_withdrawal / convert_deposit may stay empty.
        assertNull(RuleValues.validateAction("convert_withdrawal", ""))
        assertEquals(RuleValueError.REQUIRED, RuleValues.validateAction("convert_transfer", ""))
    }

    @Test
    fun triggerDatesAcceptTheServerFormats() {
        listOf("2026-12-10", "today", "Start of this month", "-1m", "+3d -1w", "2026-xx-xx", "xxxx-12-xx", "2026")
            .forEach { assertNull(RuleValues.validateTrigger("date_after", it), it) }
        listOf("10. 12. 2026", "2026-13-01", "yesterdays", "1m")
            .forEach { assertEquals(RuleValueError.TRIGGER_DATE, RuleValues.validateTrigger("date_after", it), it) }
        assertNull(RuleValues.validateAction("set_transaction_date", "2026-02-28"))
        assertEquals(RuleValueError.DATE, RuleValues.validateAction("set_transaction_date", "today"))
    }

    @Test
    fun idsAndTransactionTypes() {
        assertNull(RuleValues.validateTrigger("source_account_id", "12"))
        assertEquals(RuleValueError.ID, RuleValues.validateTrigger("source_account_id", "12,13"))
        assertEquals("12,13", RuleValues.normalizeTrigger("account_id", "12, 13"))
        assertNull(RuleValues.validateTrigger("account_id", "12,13"))
        assertEquals(RuleValueError.ID_LIST, RuleValues.validateTrigger("account_id", "12;13"))
        assertEquals("withdrawal", RuleValues.normalizeTrigger("transaction_type", " Withdrawal "))
        assertNull(RuleValues.validateTrigger("transaction_type", "opening balance"))
        assertEquals(RuleValueError.TRANSACTION_TYPE, RuleValues.validateTrigger("transaction_type", "výdaj"))
    }

    // ---- Form ----

    private val group = RuleGroup(id = "1", title = "Nákupy", description = null, order = 1, active = true)

    private fun form(
        triggers: List<RuleItemRow> = listOf(RuleItemRow(1, "description_contains", "Rohlik")),
        actions: List<RuleItemRow> = listOf(RuleItemRow(2, "set_category", "Potraviny")),
    ) = RuleForm(title = "Rohlík", groupId = "1", triggers = triggers, actions = actions)

    @Test
    fun validFormHasNoErrors() {
        assertTrue(validateRuleForm(form(), listOf(group)).isEmpty())
    }

    @Test
    fun formNeedsTitleGroupAndActiveRows() {
        val errors = validateRuleForm(
            form(
                triggers = listOf(RuleItemRow(1, "description_contains", "x", active = false)),
                actions = listOf(RuleItemRow(2, "set_category", "", active = false)),
            ).copy(title = " ", groupId = "99"),
            listOf(group),
        )
        assertNotNull(errors[RuleFieldKey.Title])
        assertNotNull(errors[RuleFieldKey.Group])
        assertNotNull(errors[RuleFieldKey.Triggers])
        assertNotNull(errors[RuleFieldKey.Actions])
        // An inactive row with an empty value is still checked (it is sent).
        assertEquals(RuleFieldError.Local(RuleValueError.REQUIRED.messageRes), errors[RuleFieldKey.Row(2)])
    }

    @Test
    fun draftKeepsEveryRowInOrderWithNormalizedValues() {
        val draft = form(
            triggers = listOf(
                RuleItemRow(1, "amount_more", "100,5"),
                RuleItemRow(2, "has_any_category", "", prohibited = true),
                RuleItemRow(3, "amount_exactly", "42", active = false),
            ),
            actions = listOf(RuleItemRow(4, "clear_budget", "x"), RuleItemRow(5, "set_category", " Jídlo ")),
        ).toDraft()
        assertEquals(listOf("amount_more", "has_any_category", "amount_exactly"), draft.triggers.map { it.type })
        assertEquals(listOf("100.5", "true", "42"), draft.triggers.map { it.value })
        assertTrue(draft.triggers[1].prohibited)
        assertFalse(draft.triggers[2].active)
        assertEquals(listOf("", "Jídlo"), draft.actions.map { it.value })
        assertEquals("", draft.description)
    }

    @Test
    fun descriptionIsAlwaysSentAsPlainText() {
        assertEquals("A & B", form().copy(description = " A & B ").toDraft().description)
        val stored = rule("1", "1", 1).copy(description = "A & B", active = false)
        val draft = stored.toDraft().copy(active = true)
        assertEquals("A & B", draft.description)
        assertEquals(stored.triggers, draft.triggers)
        assertEquals(stored.actions, draft.actions)
        assertEquals(stored.strict, draft.strict)
    }

    @Test
    fun serverErrorsMapToRows() {
        val sent = form(
            triggers = listOf(RuleItemRow(10, "description_contains", "a"), RuleItemRow(11, "date_after", "x")),
            actions = listOf(RuleItemRow(20, "set_budget", "Neexistuje")),
        )
        val (mapped, unmapped) = mapServerErrors(
            mapOf(
                "triggers.1.value" to listOf("This value is invalid for the selected trigger."),
                "actions.0.value" to listOf("This value is invalid for the selected action."),
                "title" to listOf("Rule must have at least one trigger."),
                "triggers.7.value" to listOf("Out of range"),
                "strict" to listOf("Strict must be true or false."),
            ),
            sent,
        )
        assertEquals(RuleFieldError.Server("This value is invalid for the selected trigger."), mapped[RuleFieldKey.Row(11)])
        assertEquals(RuleFieldError.Server("This value is invalid for the selected action."), mapped[RuleFieldKey.Row(20)])
        assertEquals(RuleFieldError.Server("Rule must have at least one trigger."), mapped[RuleFieldKey.Title])
        assertEquals(RuleFieldError.Server("Out of range"), mapped[RuleFieldKey.Triggers])
        assertEquals(listOf("Strict must be true or false."), unmapped)
    }

    // ---- List ----

    private fun rule(id: String, groupId: String, order: Int, title: String = "Pravidlo $id", active: Boolean = true) = Rule(
        id = id,
        groupId = groupId,
        groupTitle = "Skupina $groupId",
        title = title,
        description = null,
        order = order,
        active = active,
        strict = true,
        stopProcessing = false,
        moment = RuleTriggerMoment.STORE,
        triggers = listOf(RuleTrigger("description_contains", "x")),
        actions = listOf(RuleAction("set_category", "y")),
    )

    @Test
    fun sectionsFollowGroupAndRuleOrderAndKeepOrphans() {
        val groups = listOf(
            RuleGroup(id = "2", title = "B", description = null, order = 2, active = true),
            RuleGroup(id = "1", title = "A", description = null, order = 1, active = true),
        )
        val sections = buildRuleSections(
            groups,
            listOf(rule("5", "1", 2), rule("4", "1", 1), rule("6", "2", 1), rule("7", "9", 1)),
        )
        assertEquals(listOf("1", "2", "9"), sections.map { it.group.id })
        assertEquals(listOf("4", "5"), sections[0].rules.map { it.id })
        assertTrue(sections[2].orphan)
        assertEquals("Skupina 9", sections[2].group.title)
    }

    @Test
    fun searchMatchesRuleTitlesWithoutDiacritics() {
        val sections = buildRuleSections(
            listOf(group),
            listOf(rule("1", "1", 1, title = "Rohlík"), rule("2", "1", 2, title = "Nájem")),
        )
        assertEquals(listOf("1"), sections.filterByRuleTitle("rohlik").single().rules.map { it.id })
        assertTrue(sections.filterByRuleTitle("xyz").isEmpty())
        assertEquals(sections, sections.filterByRuleTitle("  "))
    }

    @Test
    fun applyTargetsBlockWhatTheServerWouldNotRun() {
        assertEquals(ApplyTarget.Blocked.INACTIVE_RULE, ApplyTarget.forRule(rule("1", "1", 1, active = false)).blocked)
        val deleting = rule("2", "1", 1).copy(actions = listOf(RuleAction("delete_transaction", "")))
        assertTrue(ApplyTarget.forRule(deleting).deletesTransactions)
        assertEquals(
            ApplyTarget.Blocked.NO_ACTIVE_RULES,
            ApplyTarget.forGroup(group, listOf(rule("1", "1", 1, active = false), rule("3", "2", 1))).blocked,
        )
        assertNull(ApplyTarget.forGroup(group, listOf(rule("1", "1", 1))).blocked)
    }

    @Test
    fun labelsAreLowerCasedForSentencesExceptAcronyms() {
        assertEquals("popis obsahuje", "Popis obsahuje".decapitalizeLabel())
        assertEquals("ID transakce je", "ID transakce je".decapitalizeLabel())
        assertEquals("SEPA CT je", "SEPA CT je".decapitalizeLabel())
        assertEquals("číslo / IBAN", "Číslo / IBAN".decapitalizeLabel())
    }
}
