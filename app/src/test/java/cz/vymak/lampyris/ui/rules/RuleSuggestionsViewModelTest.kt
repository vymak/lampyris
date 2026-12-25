package cz.vymak.lampyris.ui.rules

import cz.vymak.lampyris.data.local.LocalFiles
import cz.vymak.lampyris.data.local.LocalFireflyRepository
import cz.vymak.lampyris.data.local.MemoryStore
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ai.AiException
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.SocketTimeoutException
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import cz.vymak.lampyris.domain.ai.RuleSuggestion as AiRuleSuggestion

/** An implementation of [T] that throws for every member a fake does not override. */
private inline fun <reified T : Any> unsupported(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        throw UnsupportedOperationException(method.name)
    } as T

private class FakeFirefly(
    var searchResults: Map<String, List<TransactionGroup>> = emptyMap(),
    var listResults: Map<TransactionListType, List<TransactionGroup>> = emptyMap(),
    var searchError: Exception? = null,
) : FireflyRepository by unsupported<FireflyRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    val queries = mutableListOf<String>()
    val listCalls = mutableListOf<Triple<TransactionListType, LocalDate?, LocalDate?>>()

    override suspend fun searchTransactions(query: String, page: Int): Page<TransactionGroup> {
        queries += query
        searchError?.let { throw it }
        return Page(searchResults[query].orEmpty(), currentPage = page, totalPages = 1, total = 0)
    }

    override suspend fun transactions(
        page: Int,
        type: TransactionListType,
        start: LocalDate?,
        end: LocalDate?,
    ): Page<TransactionGroup> {
        listCalls += Triple(type, start, end)
        return Page(listResults[type].orEmpty(), currentPage = page, totalPages = 1, total = 0)
    }

    override suspend fun autocompleteCategories(query: String): List<Suggestion> =
        listOf(Suggestion("1", "Potraviny"), Suggestion("2", "Auto"), Suggestion("3", " "))

    override suspend fun autocompleteBudgets(query: String): List<Suggestion> = listOf(Suggestion("1", "Jídlo"))
}

private class FakeManagement : ManagementRepository by unsupported<ManagementRepository>() {
    override val changes: SharedFlow<Unit> = MutableSharedFlow()
    var groups = mutableListOf<RuleGroup>()
    val existingRules = mutableListOf<Rule>()
    val createdGroups = mutableListOf<RuleGroupDraft>()
    val createdRules = mutableListOf<RuleDraft>()
    val failTitles = mutableSetOf<String>()

    /** Titles the server stores, but whose answer never arrives. */
    val loseAnswer = mutableSetOf<String>()
    var offline = false
    val tested = mutableListOf<Triple<String, LocalDate, LocalDate>>()
    val applied = mutableListOf<Triple<String, LocalDate, LocalDate>>()
    var testResult: List<TransactionGroup> = emptyList()

    /** Errors of the runs, by rule id. */
    val applyErrors = mutableMapOf<String, Exception>()

    override suspend fun ruleGroups(): List<RuleGroup> = groups.toList()
    override suspend fun rules(): List<Rule> = if (offline) throw FireflyException.Network(IOException("offline")) else existingRules.toList()

    override suspend fun createRuleGroup(draft: RuleGroupDraft): RuleGroup {
        createdGroups += draft
        val group = RuleGroup(id = "g${groups.size + 1}", title = draft.title, description = null, order = groups.size + 1, active = true)
        groups += group
        return group
    }

    override suspend fun createRule(draft: RuleDraft): Rule {
        if (draft.title in failTitles) throw FireflyException.Validation("title", mapOf("title" to listOf("Taken")))
        createdRules += draft
        val rule = Rule(
            id = "r${createdRules.size}", groupId = draft.groupId, groupTitle = null, title = draft.title,
            description = null, order = 1, active = draft.active, strict = draft.strict,
            stopProcessing = draft.stopProcessing, moment = draft.moment, triggers = draft.triggers, actions = draft.actions,
        )
        existingRules += rule
        if (loseAnswer.remove(draft.title)) {
            offline = true
            throw FireflyException.Network(IOException("offline"))
        }
        return rule
    }

    override suspend fun rule(id: String): Rule =
        existingRules.firstOrNull { it.id == id } ?: throw FireflyException.NotFound("rule $id")

    override suspend fun testRule(id: String, start: LocalDate, end: LocalDate): List<TransactionGroup> {
        tested += Triple(id, start, end)
        return testResult
    }

    override suspend fun applyRule(id: String, start: LocalDate, end: LocalDate) {
        applyErrors[id]?.let { throw it }
        applied += Triple(id, start, end)
    }
}

private class FakeAi(ready: Boolean = true) : AiRepository by unsupported<AiRepository>() {
    val state = MutableStateFlow(AiSettings(hasKey = ready, modelId = if (ready) "gemini" else null, unlocked = true))
    override val settings = state
    var answer: List<AiRuleSuggestion> = emptyList()
    var error: Exception? = null
    val calls = mutableListOf<Triple<List<RuleCandidate>, List<String>, List<String>>>()

    override suspend fun suggestRules(
        transactions: List<RuleCandidate>,
        categories: List<String>,
        budgets: List<String>,
    ): List<AiRuleSuggestion> {
        calls += Triple(transactions, categories, budgets)
        error?.let { throw it }
        return answer
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RuleSuggestionsViewModelTest {

    private val today = LocalDate.of(2026, 12, 10)
    private val start90 = LocalDate.of(2026, 9, 12)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private val rohlik1 = suggestGroup("501", suggestSplit("1", description = "ROHLIK.CZ objednávka", destination = "Rohlik.cz", day = 5))
    private val rohlik2 = suggestGroup("502", suggestSplit("2", description = "ROHLIK.CZ doprava", destination = "Rohlik.cz", day = 3))
    private val salary = suggestGroup(
        "503",
        suggestSplit("3", type = TransactionType.DEPOSIT, description = "Mzda", source = "Firma", sourceType = "Revenue account"),
    )
    private val categorised = suggestGroup("504", suggestSplit("4", description = "ROHLIK", category = "Potraviny"))

    private val rohlikSuggestion = AiRuleSuggestion(
        title = "Rohlík → Potraviny", triggerType = "description_contains", triggerValue = "ROHLIK",
        actionType = "set_category", actionValue = "potraviny", exampleIds = listOf("1", "2"), confidence = 0.9,
    )
    private val budgetSuggestion = AiRuleSuggestion(
        title = "Rohlík → Jídlo", triggerType = "destination_account_is", triggerValue = "Rohlik.cz",
        actionType = "set_budget", actionValue = "Jídlo", exampleIds = listOf("1"), confidence = 0.8,
    )

    private fun serverFirefly() = FakeFirefly(
        searchResults = mapOf(
            "type:withdrawal has_no_category:true date_after:$start90 date_before:$today" to listOf(rohlik1, rohlik2, categorised),
            "type:deposit has_no_category:true date_after:$start90 date_before:$today" to listOf(salary),
        ),
    )

    private fun viewModel(
        firefly: FakeFirefly = serverFirefly(),
        management: FakeManagement = FakeManagement(),
        ai: FakeAi = FakeAi(),
    ) = RuleSuggestionsViewModel(
        repository = firefly,
        management = management,
        ai = ai,
        newGroupTitle = "Návrhy AI",
        today = { today },
    )

    @Test
    fun nothingIsSentBeforeConsentAndTheSearchIsUsedOnAServer() {
        val firefly = serverFirefly()
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(firefly = firefly, ai = ai)
        assertEquals(true, vm.state.value.aiReady)

        vm.start()
        assertTrue(vm.state.value.showConsent)
        assertTrue(firefly.queries.isEmpty())
        assertTrue(ai.calls.isEmpty())

        vm.onConsentDismissed()
        assertFalse(vm.state.value.showConsent)
        assertEquals(SuggestStage.INTRO, vm.state.value.stage)

        vm.start()
        vm.onConsentAgreed()
        val state = vm.state.value
        assertEquals(SuggestStage.REVIEW, state.stage)
        assertEquals(start90, state.period?.start)
        assertEquals(2, firefly.queries.size)
        assertTrue(firefly.listCalls.isEmpty())

        val (candidates, categories, budgets) = ai.calls.single()
        // Local ids, the categorised transaction left out, names cleaned.
        assertEquals(listOf("1", "2", "3"), candidates.map { it.id })
        assertEquals(listOf("Potraviny", "Auto"), categories)
        assertEquals(listOf("Jídlo"), budgets)

        val item = state.items.single()
        assertEquals("Potraviny", item.actionValue)
        assertEquals(listOf("501", "502"), item.matchGroupIds)
        assertTrue(item.selected)
        assertNull(state.targetGroupId) // no groups: a new one is created
        assertTrue(state.needsDiscardConfirm)

        // Consent is not asked again in the same screen.
        vm.backToIntro()
        vm.start()
        assertFalse(vm.state.value.showConsent)
        assertEquals(2, ai.calls.size)
    }

    @Test
    fun offlineAnUncategorisedExpenseIsFoundBehindManyOthers(@TempDir directory: File) = runBlocking<Unit> {
        val zone = ZoneId.of("Europe/Prague")
        val clock = Clock.fixed(today.atTime(12, 0).atZone(zone).toInstant(), zone)
        val local = LocalFireflyRepository(MemoryStore(), LocalFiles(directory), clock)
        local.create("CZK")
        local.writeLedger { _ ->
            val bank = addAccount("Banka", AccountType.ASSET)
            fun expense(day: LocalDate, description: String, category: String?) = createGroup(
                TransactionDraft(
                    type = TransactionType.WITHDRAWAL,
                    splits = listOf(
                        SplitDraft(
                            date = day.atTime(12, 0).atZone(zone).toOffsetDateTime(), amount = BigDecimal.TEN,
                            description = description, sourceId = bank.id, destinationName = "Obchod", categoryName = category,
                        ),
                    ),
                ),
            )
            expense(start90, "ROHLIK.CZ", category = null)
            repeat(600) { expense(today.minusDays(it % 80L), "Nákup $it", category = "Potraviny") }
        }
        val ai = FakeAi()
        val vm = RuleSuggestionsViewModel(
            repository = local, management = FakeManagement(), ai = ai, newGroupTitle = "Návrhy AI", today = { today },
        )
        vm.start()
        vm.onConsentAgreed()
        withTimeout(30_000) { vm.state.first { it.stage == SuggestStage.NO_SUGGESTIONS || it.stage == SuggestStage.FAILED } }
        assertEquals(listOf("ROHLIK.CZ"), ai.calls.single().first.map { it.description })
    }

    @Test
    fun anUnparsableSearchFallsBackToTheList() {
        val firefly = FakeFirefly(
            listResults = mapOf(TransactionListType.WITHDRAWAL to listOf(rohlik1)),
            searchError = FireflyException.Validation("query", mapOf("query" to listOf("x"))),
        )
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(firefly = firefly, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals(SuggestStage.REVIEW, vm.state.value.stage)
        assertEquals(1, ai.calls.single().first.size)
        assertEquals(setOf(TransactionListType.WITHDRAWAL, TransactionListType.DEPOSIT), firefly.listCalls.map { it.first }.toSet())
        assertTrue(firefly.listCalls.all { it.second == start90 && it.third == today })
    }

    @Test
    fun nothingUncategorisedDoesNotCallTheAi() {
        val firefly = FakeFirefly(searchResults = emptyMap())
        val ai = FakeAi()
        val vm = viewModel(firefly = firefly, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals(SuggestStage.NOTHING_UNCATEGORISED, vm.state.value.stage)
        assertTrue(ai.calls.isEmpty())
    }

    @Test
    fun aiFailuresAndEmptyAnswersAreShown() {
        val ai = FakeAi().apply { error = AiException.QuotaExceeded(null) }
        val vm = viewModel(ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals(SuggestStage.FAILED, vm.state.value.stage)
        assertInstanceOf(AiException.QuotaExceeded::class.java, vm.state.value.error)

        ai.error = null
        vm.retry()
        assertEquals(SuggestStage.NO_SUGGESTIONS, vm.state.value.stage)
        assertEquals(3, vm.state.value.candidateCount)
    }

    @Test
    fun withoutAiNothingStarts() {
        val vm = viewModel(ai = FakeAi(ready = false))
        vm.start()
        assertEquals(false, vm.state.value.aiReady)
        assertFalse(vm.state.value.showConsent)
        assertEquals(SuggestStage.INTRO, vm.state.value.stage)
    }

    @Test
    fun selectedRulesAreCreatedInANewGroupWithUniqueTitlesAndFailuresAreKept() {
        val management = FakeManagement().apply {
            existingRules += Rule(
                id = "1", groupId = "x", groupTitle = null, title = "Rohlík → Potraviny", description = null, order = 1,
                active = true, strict = true, stopProcessing = false, moment = RuleTriggerMoment.STORE,
                triggers = listOf(RuleTrigger("description_contains", "LIDL")), actions = emptyList(),
            )
            failTitles += "Rohlík → Jídlo"
        }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion, budgetSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals(2, vm.state.value.pendingCount)

        vm.createSelected()
        val state = vm.state.value
        assertNull(state.creating)
        assertEquals(listOf("Návrhy AI"), management.createdGroups.map { it.title })
        assertEquals("g1", state.targetGroupId)

        val draft = management.createdRules.single()
        assertEquals("Rohlík → Potraviny (2)", draft.title)
        assertEquals("g1", draft.groupId)
        assertEquals(RuleTriggerMoment.STORE, draft.moment)
        assertTrue(draft.strict && draft.active)

        val (created, failed) = state.items
        assertInstanceOf(SuggestionStatus.Created::class.java, created.status)
        assertFalse(created.selected)
        assertInstanceOf(SuggestionStatus.Failed::class.java, failed.status)
        assertTrue(failed.selected)
        assertEquals(1, state.pendingCount)
        assertFalse(state.needsDiscardConfirm)

        // A retry creates only the failed one, in the same group (no second group).
        management.failTitles.clear()
        vm.createSelected()
        assertEquals(1, management.createdGroups.size)
        assertEquals(listOf("Rohlík → Potraviny (2)", "Rohlík → Jídlo"), management.createdRules.map { it.title })
        assertEquals(
            listOf(
                RuleTrigger("destination_account_is", "Rohlik.cz"),
                RuleTrigger("transaction_type", "withdrawal"),
                RuleTrigger("has_no_budget", "true"),
            ),
            management.createdRules[1].triggers,
        )
        assertEquals(
            listOf(RuleTrigger("description_contains", "ROHLIK"), RuleTrigger("has_no_category", "true")),
            management.createdRules[0].triggers,
        )
        assertEquals(0, vm.state.value.pendingCount)
    }

    private fun afterALostAnswer(management: FakeManagement): RuleSuggestionsViewModel {
        management.groups += RuleGroup(id = "7", title = "Nákupy", description = null, order = 1, active = true)
        management.loseAnswer += "Rohlík → Potraviny"
        val vm = viewModel(management = management, ai = FakeAi().apply { answer = listOf(rohlikSuggestion) })
        vm.start()
        vm.onConsentAgreed()
        vm.createSelected()
        assertInstanceOf(SuggestionStatus.Failed::class.java, vm.state.value.items.single().status)
        return vm
    }

    @Test
    fun aRetryAfterALostAnswerFindsTheRuleInsteadOfCreatingASecondOne() {
        val management = FakeManagement()
        val vm = afterALostAnswer(management)

        // Still without a connection: nothing is created blindly.
        vm.createSelected()
        assertNull(vm.state.value.creating)
        assertEquals(1, management.createdRules.size)

        management.offline = false
        vm.createSelected()
        assertEquals(SuggestionStatus.Created("r1", "Rohlík → Potraviny"), vm.state.value.items.single().status)
        assertEquals(listOf("Rohlík → Potraviny"), management.createdRules.map { it.title })
        assertEquals(0, vm.state.value.pendingCount)
    }

    @Test
    fun aProposalChangedAfterALostAnswerIsAnotherRule() {
        val management = FakeManagement()
        val vm = afterALostAnswer(management)
        management.offline = false
        vm.setActionValue(vm.state.value.items.single().key, "Auto")
        vm.createSelected()
        assertEquals(listOf("Potraviny", "Auto"), management.createdRules.map { it.actions.single().value })
    }

    @Test
    fun editsAreValidatedAndInvalidSelectionsAreNotCreated() {
        val management = FakeManagement().apply {
            groups += RuleGroup(id = "7", title = "Nákupy", description = null, order = 1, active = true)
        }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals("7", vm.state.value.targetGroupId)

        val key = vm.state.value.items.single().key
        vm.setTriggerValue(key, "KARTA [číslo]")
        assertEquals(cz.vymak.lampyris.R.string.rules_ai_error_masked, vm.state.value.items.single().triggerError)
        vm.createSelected()
        assertTrue(management.createdRules.isEmpty())

        vm.setTriggerValue(key, "objednávka")
        vm.setActionValue(key, "Auto")
        val item = vm.state.value.items.single()
        assertNull(item.triggerError)
        assertEquals("objednávka → Auto", item.title)
        assertEquals(listOf("501"), item.matchGroupIds)
        vm.createSelected()
        assertEquals("7", management.createdRules.single().groupId)
        assertEquals("objednávka → Auto", management.createdRules.single().title)
    }

    @Test
    fun applyingRunsADryRunAndAsksBeforeChangingTransactions() {
        val management = FakeManagement().apply { testResult = listOf(rohlik1, rohlik2) }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        vm.createSelected()

        vm.startApply()
        val confirm = vm.state.value.apply as SuggestApply.Confirm
        assertEquals(2, confirm.count)
        assertEquals(listOf(Triple("r1", start90, today)), management.tested)
        assertTrue(management.applied.isEmpty())

        vm.confirmApply()
        assertEquals(listOf(Triple("r1", start90, today)), management.applied)
        assertNull(vm.state.value.apply)
        assertEquals(emptyList<String>(), vm.state.value.unappliedRuleIds)
    }

    /** Two proposals under review; [create] makes rules of those at the given positions only. */
    private fun reviewed(management: FakeManagement): Pair<RuleSuggestionsViewModel, (List<Int>) -> Unit> {
        val vm = viewModel(management = management, ai = FakeAi().apply { answer = listOf(rohlikSuggestion, budgetSuggestion) })
        vm.start()
        vm.onConsentAgreed()
        val create = { positions: List<Int> ->
            vm.state.value.items.forEachIndexed { index, item -> vm.setSelected(item.key, index in positions) }
            vm.createSelected()
        }
        return vm to create
    }

    /** The screen said that they had been applied and hid the button. */
    @Test
    fun aRuleCreatedAfterTheFirstOnesWereAppliedCanBeAppliedToo() {
        val management = FakeManagement().apply { testResult = listOf(rohlik1) }
        val (vm, create) = reviewed(management)
        create(listOf(0))
        assertEquals(listOf("r1"), vm.state.value.unappliedRuleIds)
        vm.startApply()
        vm.confirmApply()
        assertEquals(emptyList<String>(), vm.state.value.unappliedRuleIds)

        create(listOf(1))
        assertEquals(listOf("r2"), vm.state.value.unappliedRuleIds)
        vm.startApply()
        vm.confirmApply()
        // The first rule is neither tested nor run again.
        assertEquals(listOf("r1", "r2"), management.tested.map { it.first })
        assertEquals(listOf("r1", "r2"), management.applied.map { it.first })
        assertEquals(emptyList<String>(), vm.state.value.unappliedRuleIds)
    }

    @Test
    fun aRunWhoseAnswerWasLostIsNotOfferedAsAFailureToRepeat() {
        val management = FakeManagement().apply { testResult = listOf(rohlik1) }
        val (vm, create) = reviewed(management)
        create(listOf(0, 1))
        val lost = FireflyException.Network(SocketTimeoutException())
        management.applyErrors["r2"] = lost
        vm.startApply()
        vm.confirmApply()
        assertEquals(SuggestApply.Unknown(lost), vm.state.value.apply)
        assertFalse(vm.state.value.isBusy)
        vm.dismissApply()
        assertNull(vm.state.value.apply)
        // The rule that did run is not offered again.
        assertEquals(listOf("r2"), vm.state.value.unappliedRuleIds)

        // A refusal is an ordinary failure: nothing ran.
        management.applyErrors["r2"] = FireflyException.Forbidden()
        vm.startApply()
        vm.confirmApply()
        assertNull(vm.state.value.apply)
        assertEquals(listOf("r1"), management.applied.map { it.first })
    }

    @Test
    fun theConfirmationNamesCategoriesTheCurrentRuleWouldReplace() {
        val homeware = suggestGroup("505", suggestSplit("5", description = "ROHLIK drogerie", category = "Domácnost"))
        val management = FakeManagement().apply { testResult = listOf(rohlik1, categorised, homeware) }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        vm.createSelected()

        // As created (with "has no category"), nothing already categorised is reported.
        vm.startApply()
        assertEquals(emptyList<ApplyOverwrite>(), (vm.state.value.apply as SuggestApply.Confirm).overwrites)
        vm.dismissApply()

        // The user removed the guard in the rule editor: the dry run's categorised transactions are named.
        val created = management.existingRules.single { it.id == "r1" }
        management.existingRules[management.existingRules.indexOf(created)] =
            created.copy(triggers = created.triggers.filter { it.type != "has_no_category" })
        vm.startApply()
        val confirm = vm.state.value.apply as SuggestApply.Confirm
        assertEquals(3, confirm.count)
        assertEquals(
            listOf(ApplyOverwrite("505", "ROHLIK drogerie", OverwriteField.CATEGORY, "Domácnost", "Potraviny")),
            confirm.overwrites,
        )
        assertEquals(1, confirm.overwriteCount)
        assertTrue(management.applied.isEmpty())
    }

    @Test
    fun aRuleDeletedMeanwhileIsSkippedAndItsSuggestionIsOfferedAgain() {
        val management = FakeManagement().apply { testResult = listOf(rohlik1) }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion, budgetSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        vm.createSelected()
        assertEquals(2, vm.state.value.createdItems.size)

        // "Otevřít pravidlo" → deleted in the editor.
        management.existingRules.removeAll { it.id == "r1" }
        vm.startApply()
        val confirm = vm.state.value.apply as SuggestApply.Confirm
        assertEquals(listOf("r2"), confirm.ruleIds)
        assertEquals(listOf("r2"), management.tested.map { it.first })
        val reverted = vm.state.value.items.first()
        assertEquals(SuggestionStatus.Idle, reverted.status)
        assertFalse(reverted.selected)
        assertNull(reverted.duplicateOf)
        assertEquals(1, vm.state.value.createdItems.size)

        vm.confirmApply()
        assertEquals(listOf("r2"), management.applied.map { it.first })

        // Every created rule gone: nothing to confirm, the suggestions are proposals again.
        val gone = FakeManagement()
        val other = viewModel(management = gone, ai = FakeAi().apply { answer = listOf(rohlikSuggestion) })
        other.start()
        other.onConsentAgreed()
        other.createSelected()
        gone.existingRules.clear()
        other.startApply()
        assertNull(other.state.value.apply)
        assertTrue(other.state.value.createdItems.isEmpty())
        assertTrue(gone.tested.isEmpty())
    }

    @Test
    fun applyingWithNothingToChangeSaysSo() {
        val management = FakeManagement()
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        vm.createSelected()
        vm.startApply()
        assertEquals(SuggestApply.NothingToDo, vm.state.value.apply)
        vm.dismissApply()
        assertNull(vm.state.value.apply)
        assertTrue(management.applied.isEmpty())
    }

    @Test
    fun theGroupDefaultsToAnExistingAiGroupAndANewGroupChoiceIsKept() {
        val management = FakeManagement().apply {
            groups += RuleGroup(id = "7", title = "Nákupy", description = null, order = 1, active = true)
            groups += RuleGroup(id = "8", title = "návrhy ai", description = null, order = 2, active = true)
        }
        val ai = FakeAi().apply { answer = listOf(rohlikSuggestion) }
        val vm = viewModel(management = management, ai = ai)
        vm.start()
        vm.onConsentAgreed()
        assertEquals("8", vm.state.value.targetGroupId)
        assertFalse(vm.state.value.canCreateNewGroup)
        vm.setTargetGroup(null) // not offered: the group exists
        assertEquals("8", vm.state.value.targetGroupId)

        management.groups.removeAt(1)
        val other = viewModel(management = management, ai = ai)
        other.start()
        other.onConsentAgreed()
        assertEquals("7", other.state.value.targetGroupId)
        other.setTargetGroup(null)
        other.createSelected()
        assertEquals(listOf("Návrhy AI"), management.createdGroups.map { it.title })
        assertEquals("g2", management.createdRules.single().groupId)
        assertEquals("g2", other.state.value.targetGroupId)
    }
}
