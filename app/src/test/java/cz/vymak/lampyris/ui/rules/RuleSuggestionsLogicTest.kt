package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import cz.vymak.lampyris.domain.ai.RuleSuggestion as AiRuleSuggestion

private val CZK = Currency(id = "1", code = "CZK", symbol = "Kč")

internal fun suggestSplit(
    journalId: String,
    type: TransactionType = TransactionType.WITHDRAWAL,
    description: String = "Nákup",
    amount: String = "100",
    day: Int = 1,
    source: String? = "Běžný účet",
    sourceType: String? = "Asset account",
    destination: String? = "Obchod",
    destinationType: String? = "Expense account",
    category: String? = null,
    order: Int = 0,
): TransactionSplit = TransactionSplit(
    journalId = journalId,
    type = type,
    date = OffsetDateTime.of(2026, 11, day, 12, 0, 0, 0, ZoneOffset.ofHours(1)),
    amount = BigDecimal(amount),
    currency = CZK,
    foreignAmount = null,
    foreignCurrency = null,
    description = description,
    sourceId = "1",
    sourceName = source,
    sourceType = sourceType,
    destinationId = "2",
    destinationName = destination,
    destinationType = destinationType,
    categoryId = category?.let { "c" },
    categoryName = category,
    budgetId = null,
    budgetName = null,
    subscriptionId = null,
    subscriptionName = null,
    tags = emptyList(),
    notes = "poznámka s citlivými údaji",
    reconciled = false,
    hasAttachments = false,
    order = order,
)

internal fun suggestGroup(id: String, vararg splits: TransactionSplit, title: String? = null) =
    TransactionGroup(id = id, title = title, splits = splits.toList())

class RuleSuggestionsLogicTest {

    private fun item(
        triggerType: String = "description_contains",
        triggerValue: String = "ROHLIK",
        actionType: String = "set_category",
        actionValue: String = "Potraviny",
        key: Int = 0,
        selected: Boolean = true,
        matches: List<String> = emptyList(),
    ) = SuggestionItem(
        key = key,
        aiTitle = "Rohlík → Potraviny",
        triggerType = triggerType,
        triggerValue = triggerValue,
        actionType = actionType,
        actionValue = actionValue,
        confidence = 0.9,
        exampleIds = emptyList(),
        matchGroupIds = matches,
        selected = selected,
    )

    // ---- Period and query ----

    @Test
    fun periodsAreInclusiveAndEndToday() {
        val today = LocalDate.of(2026, 12, 10)
        assertEquals(Period(LocalDate.of(2026, 11, 11), today), SuggestionPeriod.DAYS_30.toPeriod(today))
        assertEquals(90L, SuggestionPeriod.DAYS_90.toPeriod(today).lengthInDays)
        assertEquals(180L, SuggestionPeriod.DAYS_180.toPeriod(today).lengthInDays)
    }

    @Test
    fun searchQueryAsksForUncategorisedTransactionsOfOneTypeInThePeriod() {
        val period = Period(LocalDate.of(2026, 9, 12), LocalDate.of(2026, 12, 10))
        assertEquals(
            "type:withdrawal has_no_category:true date_after:2026-09-12 date_before:2026-12-10",
            RuleSuggestionLogic.searchQuery(TransactionType.WITHDRAWAL, period),
        )
        assertEquals(
            "type:deposit has_no_category:true date_after:2026-09-12 date_before:2026-12-10",
            RuleSuggestionLogic.searchQuery(TransactionType.DEPOSIT, period),
        )
    }

    // ---- What is sent ----

    @Test
    fun maskHidesAccountNumbersCardsIbanAndEmailsButKeepsShortNumbers() {
        assertEquals("PLATBA KARTOU [číslo] ALBERT", RuleSuggestionLogic.mask("PLATBA KARTOU 516844******1234 ALBERT"))
        assertEquals("Převod na [účet]", RuleSuggestionLogic.mask("Převod na 123-1234567890/0800"))
        assertEquals("Převod na [účet]", RuleSuggestionLogic.mask("Převod na 1234567890/0100"))
        assertEquals("Platba [IBAN] nájem", RuleSuggestionLogic.mask("Platba CZ6508000000192000145399 nájem"))
        assertEquals("Faktura od [e-mail]", RuleSuggestionLogic.mask("Faktura od jan.novak@example.com"))
        assertEquals("VS [číslo]", RuleSuggestionLogic.mask("VS 1234567890"))
        assertEquals("ALBERT 0123 PRAHA", RuleSuggestionLogic.mask("ALBERT  0123   PRAHA"))
        assertTrue(RuleSuggestionLogic.containsMaskToken("ROHLIK [číslo]"))
        assertFalse(RuleSuggestionLogic.containsMaskToken("ROHLIK"))
    }

    @Test
    fun batchSendsOnlyDescriptionCounterpartyAmountAndTypeWithLocalIds() {
        val groups = listOf(
            suggestGroup("501", suggestSplit("1", description = "ROHLIK.CZ 516844******1234", destination = "Rohlik.cz", amount = "1249.90")),
            suggestGroup("502", suggestSplit("2", description = "Výběr z bankomatu", destination = "Cash account", destinationType = "Cash account")),
            suggestGroup(
                "503",
                suggestSplit("3", type = TransactionType.DEPOSIT, description = "Mzda", source = "Zaměstnavatel", sourceType = "Revenue account", destination = "Běžný účet", destinationType = "Asset account"),
            ),
            // Categorised and transfers are not candidates.
            suggestGroup("504", suggestSplit("4", category = "Jídlo")),
            suggestGroup("505", suggestSplit("5", type = TransactionType.TRANSFER)),
        )
        val batch = RuleSuggestionLogic.buildBatch(groups)

        assertEquals(listOf("1", "2", "3"), batch.candidates.map { it.id })
        assertEquals(listOf("501", "502", "503"), batch.entries.map { it.group.id })
        val first = batch.candidates[0]
        assertEquals("ROHLIK.CZ [číslo]", first.description)
        assertEquals("Rohlik.cz", first.counterparty)
        assertEquals(BigDecimal("1249.90"), first.amount)
        assertEquals("withdrawal", first.type)
        // Cash has no counterparty; deposits name their source.
        assertNull(batch.candidates[1].counterparty)
        assertEquals("Zaměstnavatel", batch.candidates[2].counterparty)
        assertEquals("deposit", batch.candidates[2].type)
        // Nothing of the own account or the notes leaves the phone.
        batch.candidates.forEach { candidate ->
            assertFalse(candidate.toString().contains("Běžný účet"))
            assertFalse(candidate.toString().contains("poznámka"))
            assertFalse(candidate.id.startsWith("50"), "no Firefly ids: $candidate")
        }
    }

    @Test
    fun ownLiabilityAccountsAreNeverSentAsCounterparty() {
        val loan = suggestSplit("1", description = "Splátka", destination = "Hypotéka KB", destinationType = "Mortgage")
        assertNull(RuleSuggestionLogic.counterparty(loan))
        val fromDebt = suggestSplit("2", type = TransactionType.DEPOSIT, source = "Půjčka od táty", sourceType = "Debt")
        assertNull(RuleSuggestionLogic.counterparty(fromDebt))
        assertEquals("Lidl", RuleSuggestionLogic.counterparty(suggestSplit("3", destination = " Lidl ")))
    }

    @Test
    fun batchUsesTheUncategorisedSplitOfASplitGroupAndRespectsTheLimit() {
        val group = suggestGroup(
            "7",
            suggestSplit("70", description = "Drogerie", category = "Domácnost", order = 0),
            suggestSplit("71", description = "Potraviny", order = 1),
        )
        val batch = RuleSuggestionLogic.buildBatch(listOf(group))
        assertEquals("Potraviny", batch.candidates.single().description)
        assertEquals("71", batch.entries.single().split.journalId)

        val many = (1..150).map { suggestGroup("$it", suggestSplit("$it")) }
        assertEquals(100, RuleSuggestionLogic.buildBatch(many).candidates.size)
    }

    @Test
    fun combineKeepsRoomForDepositsAndSortsNewestFirst() {
        val withdrawals = (1..120).map { suggestGroup("w$it", suggestSplit("w$it", day = 1 + it % 28)) }
        val deposits = (1..30).map { suggestGroup("d$it", suggestSplit("d$it", type = TransactionType.DEPOSIT, day = 1 + it % 28)) }
        val combined = RuleSuggestionLogic.combine(withdrawals, deposits)
        assertEquals(100, combined.size)
        assertEquals(20, combined.count { it.id.startsWith("d") })
        assertEquals(combined.sortedByDescending { it.date }.map { it.date }, combined.map { it.date })

        // Few withdrawals: deposits fill the rest.
        val few = RuleSuggestionLogic.combine(withdrawals.take(10), deposits)
        assertEquals(40, few.size)
    }

    // ---- Local matching (Firefly semantics) ----

    @Test
    fun descriptionTriggersFollowTheServerSemantics() {
        val entry = SuggestionEntry("1", suggestGroup("1", suggestSplit("1", description = "Platba Rohlik.cz"), title = "Nákup"), suggestSplit("1", description = "Platba Rohlik.cz"))
        assertEquals(true, RuleSuggestionLogic.matches("description_contains", "ROHLIK", entry))
        assertEquals(true, RuleSuggestionLogic.matches("description_starts", "platba", entry))
        assertEquals(false, RuleSuggestionLogic.matches("description_is", "platba rohlik.cz", entry))
        assertEquals(true, RuleSuggestionLogic.matches("description_is", "Platba Rohlik.cz", entry))
        assertEquals(false, RuleSuggestionLogic.matches("description_contains", "", entry))
        // Unknown trigger types are not evaluated locally.
        assertNull(RuleSuggestionLogic.matches("notes_contains", "x", entry))
    }

    @Test
    fun accountNamesCompareWithAsciiLowercaseAndAmountsAreInclusive() {
        val split = suggestSplit("1", destination = "ČEZ Prodej", amount = "250.00")
        val entry = SuggestionEntry("1", suggestGroup("1", split), split)
        assertEquals(true, RuleSuggestionLogic.matches("destination_account_is", "ČEZ PRODEJ", entry))
        assertEquals(false, RuleSuggestionLogic.matches("destination_account_is", "čez prodej", entry))
        assertEquals(true, RuleSuggestionLogic.matches("destination_account_contains", "prodej", entry))
        assertEquals(true, RuleSuggestionLogic.matches("amount_less", "250", entry))
        assertEquals(true, RuleSuggestionLogic.matches("amount_more", "250,00", entry))
        assertEquals(false, RuleSuggestionLogic.matches("amount_more", "250.01", entry))
        assertEquals(true, RuleSuggestionLogic.matches("transaction_type", "withdrawal", entry))
        assertEquals("Čez", "ČEZ".asciiLower())
    }

    @Test
    fun localMatchesUseTheBatchAndTheWithdrawalQualifierOfBudgets() {
        val groups = listOf(
            suggestGroup("10", suggestSplit("1", description = "ROHLIK objednávka")),
            suggestGroup("11", suggestSplit("2", type = TransactionType.DEPOSIT, description = "ROHLIK vratka", source = "Rohlik", sourceType = "Revenue account")),
            suggestGroup("12", suggestSplit("3", description = "Shell")),
        )
        val batch = RuleSuggestionLogic.buildBatch(groups)
        assertEquals(listOf("10", "11"), RuleSuggestionLogic.localMatches(item(), batch))
        assertEquals(listOf("10"), RuleSuggestionLogic.localMatches(item(actionType = "set_budget", actionValue = "Jídlo"), batch))
        // Not evaluated locally: the AI's examples count.
        val notes = item(triggerType = "notes_contains").copy(exampleIds = listOf("3"))
        assertEquals(listOf("12"), RuleSuggestionLogic.localMatches(notes, batch))
    }

    // ---- Titles ----

    @Test
    fun titlesFollowEditsAndAreMadeUnique() {
        assertEquals("ROHLIK → Potraviny", RuleSuggestionLogic.autoTitle(" ROHLIK ", "Potraviny"))
        assertEquals("Rohlík → Potraviny", item().title)
        assertEquals("ROHLIK → Jídlo", item(actionValue = "Jídlo").copy(edited = true).title)
        assertEquals("Albert", RuleSuggestionLogic.uniqueTitle("Albert", listOf("Lidl")))
        assertEquals("Albert (2)", RuleSuggestionLogic.uniqueTitle("Albert", listOf("albert")))
        assertEquals("Albert (3)", RuleSuggestionLogic.uniqueTitle("Albert", listOf("Albert", "Albert (2)")))
        val long = "x".repeat(120)
        val unique = RuleSuggestionLogic.uniqueTitle(long, listOf("x".repeat(100)))
        assertEquals(100, unique.length)
        assertTrue(unique.endsWith(" (2)"))
    }

    // ---- Validation ----

    @Test
    fun editedValuesAreValidated() {
        val reference = SuggestionReference(categories = listOf("Potraviny"), budgets = listOf("Jídlo"))
        assertNull(RuleSuggestionLogic.triggerError("description_contains", "ROHLIK"))
        assertEquals(R.string.rules_error_value_required, RuleSuggestionLogic.triggerError("description_contains", "  "))
        assertEquals(R.string.rules_error_value_quote, RuleSuggestionLogic.triggerError("description_contains", "a\"b"))
        assertEquals(R.string.rules_ai_error_masked, RuleSuggestionLogic.triggerError("description_contains", "KARTA [číslo]"))
        assertEquals(R.string.rules_error_amount, RuleSuggestionLogic.triggerError("amount_more", "abc"))
        assertNull(RuleSuggestionLogic.triggerError("amount_more", "1 250,50"))

        assertNull(RuleSuggestionLogic.actionError("set_category", "potraviny", reference))
        assertEquals(R.string.rules_ai_error_unknown_category, RuleSuggestionLogic.actionError("set_category", "Auto", reference))
        assertEquals(R.string.rules_ai_error_unknown_budget, RuleSuggestionLogic.actionError("set_budget", "Auto", reference))
        assertEquals(R.string.rules_error_value_required, RuleSuggestionLogic.actionError("add_tag", " ", reference))
        assertNull(RuleSuggestionLogic.actionError("add_tag", "nový štítek", reference))
        assertEquals("Potraviny", RuleSuggestionLogic.canonicalName("potraviny", reference.categories))
    }

    @Test
    fun budgetRulesGetTheWithdrawalQualifierAndDraftsAreStrictStoreRules() {
        val budget = item(actionType = "set_budget", actionValue = "Jídlo", triggerValue = " ROHLIK ")
        val draft = budget.toDraft(groupId = "9", title = "Rohlík → Jídlo")
        assertEquals("9", draft.groupId)
        assertEquals(RuleTriggerMoment.STORE, draft.moment)
        assertTrue(draft.strict)
        assertTrue(draft.active)
        assertFalse(draft.stopProcessing)
        assertEquals(
            listOf(
                RuleTrigger("description_contains", "ROHLIK"),
                RuleTrigger("transaction_type", "withdrawal"),
                RuleTrigger("has_no_budget", "true"),
            ),
            draft.triggers,
        )
        assertEquals(listOf(RuleAction("set_budget", "Jídlo")), draft.actions)

        // Category rules never replace a category the user chose; tag rules need no guard.
        val category = item(triggerType = "amount_more", triggerValue = "1 000,5").toDraft("9", "x")
        assertEquals(listOf(RuleTrigger("amount_more", "1000.5"), RuleTrigger("has_no_category", "true")), category.triggers)
        val tag = item(actionType = "add_tag", actionValue = "online").toDraft("9", "x")
        assertEquals(listOf(RuleTrigger("description_contains", "ROHLIK")), tag.triggers)
    }

    @Test
    fun budgetSuggestionsDoNotMatchTransactionsThatAlreadyHaveABudget() {
        val budgeted = suggestSplit("2", description = "ROHLIK doprava").copy(budgetId = "5", budgetName = "Domácnost")
        val batch = RuleSuggestionLogic.buildBatch(
            listOf(suggestGroup("10", suggestSplit("1", description = "ROHLIK objednávka")), suggestGroup("11", budgeted)),
        )
        assertEquals(listOf("10", "11"), RuleSuggestionLogic.localMatches(item(), batch))
        assertEquals(listOf("10"), RuleSuggestionLogic.localMatches(item(actionType = "set_budget", actionValue = "Jídlo"), batch))
    }

    // ---- Applying ----

    private fun rule(
        triggers: List<RuleTrigger>,
        actions: List<RuleAction> = listOf(RuleAction("set_category", "Potraviny")),
        id: String = "r1",
        title: String = "ROHLIK → Potraviny",
    ) = Rule(
        id = id, groupId = "g", groupTitle = null, title = title, description = null, order = 1, active = true,
        strict = true, stopProcessing = false, moment = RuleTriggerMoment.STORE, triggers = triggers, actions = actions,
    )

    @Test
    fun overwritesNameMatchedTransactionsWhoseCategoryOrBudgetWouldBeReplaced() {
        val groups = listOf(
            suggestGroup("1", suggestSplit("1", description = "ROHLIK objednávka")),
            suggestGroup("2", suggestSplit("2", description = "ROHLIK doprava", category = "potraviny")),
            suggestGroup("3", suggestSplit("3", description = "ROHLIK drogerie", category = "Domácnost")),
            // A split group: only the matched split counts, the other split's category stays.
            suggestGroup(
                "4",
                suggestSplit("4", description = "ROHLIK nákup"),
                suggestSplit("5", description = "Lékárna", category = "Zdraví", order = 1),
            ),
        )
        val unguarded = rule(listOf(RuleTrigger("description_contains", "rohlik")))
        assertEquals(
            listOf(ApplyOverwrite("3", "ROHLIK drogerie", OverwriteField.CATEGORY, "Domácnost", "Potraviny")),
            RuleSuggestionLogic.overwrites(unguarded, groups),
        )
        // The guard of the created rules: nothing already categorised is touched.
        val guarded = rule(listOf(RuleTrigger("description_contains", "rohlik"), RuleTrigger("has_no_category", "true")))
        assertEquals(emptyList<ApplyOverwrite>(), RuleSuggestionLogic.overwrites(guarded, groups))
        // Expressions cannot be judged here.
        val expression = rule(listOf(RuleTrigger("description_contains", "rohlik")), listOf(RuleAction("set_category", "=description")))
        assertEquals(emptyList<ApplyOverwrite>(), RuleSuggestionLogic.overwrites(expression, groups))
        // Budgets are replaced on withdrawals only.
        val budgeted = listOf(
            suggestGroup("6", suggestSplit("6", description = "ROHLIK").copy(budgetId = "1", budgetName = "Domácnost")),
            suggestGroup(
                "7",
                suggestSplit("7", type = TransactionType.DEPOSIT, description = "ROHLIK vratka")
                    .copy(budgetId = "1", budgetName = "Domácnost"),
            ),
        )
        val budget = rule(listOf(RuleTrigger("description_contains", "rohlik")), listOf(RuleAction("set_budget", "Jídlo")))
        assertEquals(
            listOf(ApplyOverwrite("6", "ROHLIK", OverwriteField.BUDGET, "Domácnost", "Jídlo")),
            RuleSuggestionLogic.overwrites(budget, budgeted),
        )
    }

    @Test
    fun createdSuggestionsFollowDeletedAndRenamedRules() {
        val created = item(selected = false).copy(status = SuggestionStatus.Created("r1", "ROHLIK → Potraviny"))
        val renamed = rule(listOf(RuleTrigger("description_contains", "ROHLIK")), title = "Rohlík")
        assertEquals(SuggestionStatus.Created("r1", "Rohlík"), RuleSuggestionLogic.syncCreated(created, listOf(renamed)).status)
        assertEquals(created, RuleSuggestionLogic.syncCreated(created, listOf(renamed.copy(title = "ROHLIK → Potraviny"))))
        val deleted = RuleSuggestionLogic.syncCreated(created, listOf(renamed.copy(id = "r2")))
        assertEquals(SuggestionStatus.Idle, deleted.status)
        assertFalse(deleted.selected)
    }

    // ---- Building the review ----

    @Test
    fun itemsArePreselectedOnlyWhenConfidentValidMatchingAndNew() {
        val groups = listOf(
            suggestGroup("10", suggestSplit("1", description = "ROHLIK objednávka")),
            suggestGroup("11", suggestSplit("2", description = "SHELL 2134", destination = "Shell")),
        )
        val batch = RuleSuggestionLogic.buildBatch(groups)
        val existing = Rule(
            id = "1", groupId = "1", groupTitle = null, title = "Shell", description = null, order = 1, active = true,
            strict = true, stopProcessing = false, moment = RuleTriggerMoment.STORE,
            triggers = listOf(RuleTrigger("destination_account_is", "shell")),
            actions = listOf(RuleAction("set_category", "Auto")),
        )
        val reference = SuggestionReference(categories = listOf("Potraviny", "Auto"), existingRules = listOf(existing))
        fun suggestion(triggerType: String, triggerValue: String, actionValue: String, confidence: Double, actionType: String = "set_category") =
            AiRuleSuggestion(
                title = "$triggerValue → $actionValue", triggerType = triggerType, triggerValue = triggerValue,
                actionType = actionType, actionValue = actionValue, exampleIds = listOf("1", "99"), confidence = confidence,
            )
        val items = RuleSuggestionLogic.buildItems(
            listOf(
                suggestion("description_contains", "rohlik", "potraviny", 0.9),
                suggestion("destination_account_is", "Shell", "Auto", 0.9),
                suggestion("description_contains", "ROHLIK", "Potraviny", 0.3),
                suggestion("description_contains", "LIDL", "Potraviny", 0.9),
                suggestion("description_contains", "ROHLIK", "Nové jméno", 0.9, actionType = "set_description"),
            ),
            batch,
            reference,
        )
        // Canonical category name, unknown example ids dropped, local matches.
        assertEquals("Potraviny", items[0].actionValue)
        assertEquals(listOf("1"), items[0].exampleIds)
        assertEquals(listOf("10"), items[0].matchGroupIds)
        assertTrue(items[0].selected)
        // Duplicate of an existing rule.
        assertEquals("Shell", items[1].duplicateOf)
        assertFalse(items[1].selected)
        // Low confidence, no match, description rewrite: not preselected.
        assertFalse(items[2].selected)
        assertFalse(items[3].selected)
        assertTrue(items[3].matchGroupIds.isEmpty())
        assertFalse(items[4].selected)
    }

    @Test
    fun selectedCategoryRulesOnTheSameTransactionsConflict() {
        val a = item(key = 1, actionValue = "Potraviny", matches = listOf("10", "11"))
        val b = item(key = 2, actionValue = "Drogerie", matches = listOf("11"))
        val c = item(key = 3, actionValue = "Auto", matches = listOf("12"))
        val marked = RuleSuggestionLogic.withConflicts(listOf(a, b, c))
        assertEquals(listOf(true, true, false), marked.map { it.conflict })
        val unselected = RuleSuggestionLogic.withConflicts(listOf(a, b.copy(selected = false), c))
        assertEquals(listOf(false, false, false), unselected.map { it.conflict })
    }
}
