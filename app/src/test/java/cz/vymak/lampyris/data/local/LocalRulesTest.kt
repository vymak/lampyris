package cz.vymak.lampyris.data.local

import android.content.res.Resources
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.statements.ImportData
import cz.vymak.lampyris.statements.ImportPlan
import cz.vymak.lampyris.statements.ImportRow
import cz.vymak.lampyris.statements.ParsedStatement
import cz.vymak.lampyris.statements.StatementFormat
import cz.vymak.lampyris.statements.StatementRow
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.subscriptions.MatchingRuleRequest
import cz.vymak.lampyris.ui.subscriptions.buildMatchingRule
import java.io.File
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Rules that run by themselves: when a transaction is typed in, imported, edited or made by a recurring one. */
class LocalRulesTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private lateinit var bank: Account
    private lateinit var defaults: String

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        phone.repository.create("CZK")
        bank = phone.account("Banka", opening = "10000")
        defaults = ruleGroup("Pravidla")
        block()
    }

    private suspend fun ruleGroup(title: String) = phone.management.createRuleGroup(RuleGroupDraft(title = title)).id

    private fun on(type: String, value: String = "true", not: Boolean = false) = RuleTrigger(type, value, prohibited = not)

    private suspend fun rule(
        trigger: RuleTrigger,
        vararg actions: RuleAction,
        moment: RuleTriggerMoment = RuleTriggerMoment.STORE,
        group: String = defaults,
        change: (RuleDraft) -> RuleDraft = { it },
    ): Rule = phone.management.createRule(
        change(
            RuleDraft(
                groupId = group, title = "Pravidlo ${phone.management.rules().size + 1}", moment = moment,
                triggers = listOf(trigger), actions = actions.toList(),
            ),
        ),
    )

    private suspend fun tagging(tag: String, trigger: RuleTrigger = on("exists"), moment: RuleTriggerMoment = RuleTriggerMoment.STORE, group: String = defaults) =
        rule(trigger, RuleAction("add_tag", tag), moment = moment, group = group)

    private suspend fun save(description: String = "Nákup", amount: String = "100", applyRules: Boolean = true) =
        phone.repository.createTransaction(phone.expense(phone.split(bank, amount, description)).copy(applyRules = applyRules))

    private suspend fun edit(group: TransactionGroup, applyRules: Boolean = true, change: (SplitDraft) -> SplitDraft = { it }) =
        phone.repository.updateTransaction(
            group.id,
            phone.expense(change(phone.split(bank, "100", group.first.description, group.first.journalId).copy(tags = group.first.tags)))
                .copy(applyRules = applyRules),
        )

    private suspend fun stored(group: TransactionGroup): TransactionGroup {
        phone.restart()
        return phone.repository.transaction(group.id)
    }

    private suspend fun balance() = phone.repository.account(bank.id).balance

    private fun assertMoney(expected: String, actual: BigDecimal?) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected, was $actual")

    private suspend fun ledger() = phone.repository.readLedger { this }

    // ---- When and in what order ----

    @Test
    fun `a new transaction comes back with what the rules made of it, and stays so`() = offline {
        tagging("obchod", on("destination_account_is", "Obchod"))
        rule(on("description_contains", "nákup"), RuleAction("set_category", "Jídlo"), RuleAction("set_notes", "z pravidla"))
        val saved = save("Velký nákup").first
        assertEquals(listOf("obchod"), saved.tags)
        assertEquals("Jídlo", saved.categoryName)
        val again = stored(phone.repository.transactions(1).items.first { it.first.journalId == saved.journalId })
        assertEquals(saved, again.first)
        assertEquals("z pravidla", again.first.notes)
        assertEquals(listOf("Jídlo"), phone.repository.autocompleteCategories("").map { it.name }, "the category it needed exists")
    }

    @Test
    fun `every rule runs at its own moment only`() = offline {
        tagging("nová")
        tagging("upravená", moment = RuleTriggerMoment.UPDATE)
        tagging("ručně", moment = RuleTriggerMoment.MANUAL)
        val saved = save()
        assertEquals(listOf("nová"), saved.first.tags)
        val edited = edit(saved) { it.copy(tags = emptyList()) }
        assertEquals(listOf("upravená"), edited.first.tags)
        assertEquals(listOf("upravená"), stored(edited).first.tags)
    }

    @Test
    fun `a correction and a bulk edit run nothing`() = offline {
        tagging("nová")
        tagging("upravená", moment = RuleTriggerMoment.UPDATE)
        val correction = save(applyRules = false)
        assertTrue(correction.first.tags.isEmpty())
        assertTrue(edit(correction, applyRules = false).first.tags.isEmpty())
        phone.repository.updateTransactions(listOf(correction.id), BulkChange.SetCategory("Jídlo"))
        assertTrue(stored(correction).first.tags.isEmpty())
    }

    @Test
    fun `rules go group by group and see what the earlier ones did`() = offline {
        val second = ruleGroup("Druhá")
        tagging("4", on("tag_is", "3"), group = second)
        tagging("2", on("tag_is", "1")) // runs before there is a 1
        tagging("1")
        tagging("3", on("tag_is", "1"))
        assertEquals(listOf("1", "3", "4"), save().first.tags)
        phone.management.moveRule(phone.management.rules().single { it.actions.single().value == "2" }.id, +2)
        assertEquals(listOf("1", "3", "2", "4"), save().first.tags)
    }

    @Test
    fun `stop processing ends its own group only, also when the rule changed nothing`() = offline {
        val second = ruleGroup("Druhá")
        rule(on("description_is", "Nic"), RuleAction("clear_category", "")) { it.copy(stopProcessing = true) }
        tagging("první")
        tagging("druhá", group = second)
        assertEquals(listOf("druhá"), save("Nic").first.tags)
        assertEquals(listOf("první", "druhá"), save("Něco").first.tags)
    }

    @Test
    fun `an action that stops the others does so only when it changed something`() = offline {
        rule(on("exists")) {
            it.copy(
                actions = listOf(
                    RuleAction("remove_tag", "není", stopProcessing = true),
                    RuleAction("add_tag", "ano", stopProcessing = true),
                    RuleAction("add_tag", "ne"),
                    RuleAction("set_notes", "ne"),
                ),
            )
        }
        assertEquals(listOf("ano"), save().first.tags)
        assertNull(save().first.notes)
    }

    @Test
    fun `inactive rules, actions and groups do nothing`() = offline {
        val off = phone.management.createRuleGroup(RuleGroupDraft(title = "Vypnutá", active = false)).id
        tagging("ze skupiny", group = off)
        rule(on("exists"), RuleAction("add_tag", "neaktivní")) { it.copy(active = false) }
        rule(on("exists"), RuleAction("add_tag", "akce", active = false), RuleAction("add_tag", "jiná"))
        assertEquals(listOf("jiná"), save().first.tags)
    }

    @Test
    fun `any and all of the conditions`() = offline {
        val both = listOf(on("description_contains", "káva"), on("amount_more", "50"))
        rule(on("exists"), RuleAction("add_tag", "všechny")) { it.copy(triggers = both + on("has_any_category").copy(active = false)) }
        rule(on("exists"), RuleAction("add_tag", "některá")) { it.copy(triggers = both, strict = false) }
        assertEquals(listOf("všechny", "některá"), save("Káva", "60").first.tags)
        assertEquals(listOf("některá"), save("Káva", "40").first.tags)
        assertEquals(listOf("některá"), save("Čaj", "60").first.tags)
        assertEquals(emptyList<String>(), save("Čaj", "40").first.tags)
    }

    @Test
    fun `only the split that fits is changed`() = offline {
        tagging("drahé", on("amount_more", "500"))
        val group = phone.repository.createTransaction(phone.expense(phone.split(bank, "100", "Rohlíky"), phone.split(bank, "900", "Sekačka")))
        assertEquals(listOf(emptyList(), listOf("drahé")), group.splits.map { it.tags })
        assertEquals(group, stored(group))
    }

    @Test
    fun `what a rule changes does not start the rules again`() = offline {
        tagging("2", on("tag_is", "1"), RuleTriggerMoment.UPDATE)
        tagging("1", moment = RuleTriggerMoment.UPDATE)
        val saved = save()
        val edited = edit(saved)
        assertEquals(listOf("1"), edited.first.tags)
        assertEquals(listOf("1", "2"), edit(edited).first.tags, "the next edit")
    }

    @Test
    fun `a rule sees the day a transaction was entered`() = offline {
        tagging("dnes", on("created_at_on", "today"))
        val saved = phone.repository.createTransaction(
            phone.expense(phone.split(bank, "5").copy(date = phone.today.minusDays(9).atStartOfDay(phone.zone).toOffsetDateTime())),
        )
        assertEquals(listOf("dnes"), saved.first.tags)
    }

    // ---- A rule deletes what was saved ----

    private fun deletedByRule(block: suspend () -> Unit): FireflyException.LocalData {
        val error = assertThrows(FireflyException.LocalData::class.java) { runBlocking { block() } }
        assertEquals(FireflyException.LocalData.Reason.DELETED_BY_RULE, error.reason)
        assertFalse(error.writeOutcomeUnknown, "nobody may offer to save it again as if the outcome was open")
        return error
    }

    @Test
    fun `a rule may delete a new transaction, and the rest of the write stays`() = offline {
        rule(on("description_is", "Duplicita"), RuleAction("delete_transaction", ""))
        save("Jiná", "40")
        val before = ledger()
        val balance = balance()
        val changes = mutableListOf<Unit>()
        val collector = CoroutineScope(Dispatchers.Unconfined)
            .launch(start = CoroutineStart.UNDISPATCHED) { phone.repository.changes.collect { changes += it } }
        deletedByRule {
            phone.repository.createTransaction(phone.expense(phone.split(bank, "100", "Duplicita").copy(categoryName = "Nová")))
        }
        collector.cancel()
        assertEquals(1, changes.size)
        assertSame(before, ledger(), "nothing was read again")
        assertMoney("9960", balance)
        assertEquals(balance, balance())
        phone.restart()
        assertEquals(listOf("Jiná"), phone.repository.transactions(1).items.map { it.first.description })
        assertEquals(listOf("Nová"), phone.repository.autocompleteCategories("").map { it.name })
        assertEquals(balance, balance())
        assertEquals(1, phone.store.rows.keys.count { it.kind == RecordKind.TRANSACTION_TIMES } - 1, "and the opening balance")
    }

    @Test
    fun `a rule may delete an edited transaction`() = offline {
        rule(on("description_is", "Pryč"), RuleAction("delete_transaction", ""), moment = RuleTriggerMoment.UPDATE)
        val saved = save("Zatím")
        deletedByRule { edit(saved) { it.copy(description = "Pryč") } }
        phone.restart()
        assertThrows(FireflyException.NotFound::class.java) { runBlocking { phone.repository.transaction(saved.id) } }
        assertMoney("10000", balance())
    }

    @Test
    fun `a rule may delete one split and leave the others`() = offline {
        rule(on("description_is", "Sleva"), RuleAction("delete_transaction", ""), RuleAction("add_tag", "nikdy"))
        val group = phone.repository.createTransaction(
            phone.expense(phone.split(bank, "1", "Sleva"), phone.split(bank, "900", "Sekačka"), phone.split(bank, "50", "Rohlíky")),
        )
        assertEquals(listOf("Sekačka" to 0, "Rohlíky" to 1), group.splits.map { it.description to it.order })
        assertEquals(group, stored(group))
        assertMoney("9050", balance())
    }

    @Test
    fun `the message says what happened and nothing else`() {
        val shown = errorMessage(
            object : Resources(null, null, null) {
                override fun getString(id: Int): String = AppTexts.string(id)
            },
            FireflyException.LocalData(FireflyException.LocalData.Reason.DELETED_BY_RULE),
        )
        assertEquals(AppTexts.string(R.string.local_error_deleted_by_rule), shown)
        for (other in listOf(R.string.common_error_not_found, R.string.common_error_validation)) assertFalse(AppTexts.string(other) in shown)
    }

    // ---- Subscriptions ----

    /** A subscription with the rule its editor makes: 1 000 Kč ± 1 %, "Nájem" in the description. */
    private suspend fun rent(): Subscription {
        val subscription = phone.management.createSubscription(
            SubscriptionDraft(
                name = "Bydlení", amountMin = BigDecimal("1000"), amountMax = BigDecimal("1000"),
                date = LocalDate.of(2026, 12, 5), repeatFrequency = RepeatFrequency.MONTHLY,
            ),
        )
        phone.management.createRule(
            buildMatchingRule(MatchingRuleRequest("Bydlení", "Nájem", subscription.amountMin, subscription.amountMax), defaults, "Nájem", "Popis"),
        )
        return subscription
    }

    private suspend fun december() = phone.repository.subscriptions(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).single()

    private suspend fun unpaid() = phone.repository.summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)).billsUnpaid.single().amount

    @Test
    fun `a payment is linked to its subscription by the rule of the editor`() = offline {
        rent()
        assertMoney("-1000", unpaid())
        save("Nájem 12", "1020") // 2 % more
        save("Pivo", "1000")
        phone.repository.createTransaction(
            TransactionDraft(
                TransactionType.DEPOSIT,
                splits = listOf(phone.split(bank, "1000", "Nájem zpět").copy(sourceId = null, sourceName = "Soused", destinationId = bank.id, destinationName = null)),
            ),
        )
        save("Nájem 12", "1000", applyRules = false)
        assertTrue(december().paidDates.isEmpty())

        val paid = save("Nájem 12", "1000")
        assertEquals("Bydlení", paid.first.subscriptionName)
        phone.restart()
        assertEquals(listOf(paid.id), december().paidDates.map { it.transactionGroupId })
        assertTrue(december().payDates.isEmpty(), "nothing more to pay")
        assertMoney("0", unpaid())
    }

    @Test
    fun `payments follow a renamed subscription and survive a deleted one`() = offline {
        val subscription = rent()
        phone.management.updateSubscription(subscription.id, phone.management.subscriptionDraft(subscription.id).copy(name = "Nájemné"))
        phone.restart()
        assertEquals("Nájemné", save("Nájem 12", "1000").first.subscriptionName)
        phone.management.deleteSubscription(subscription.id)
        assertNull(stored(save("Nájem 1", "1000")).first.subscriptionId)
    }

    private suspend fun newPrice(subscription: Subscription, amount: String, name: String = subscription.name) = phone.management.updateSubscription(
        subscription.id,
        phone.management.subscriptionDraft(subscription.id).copy(name = name, amountMin = BigDecimal(amount), amountMax = BigDecimal(amount)),
    )

    @Test
    fun `a subscription with a new price is paid by the new payments`() = offline {
        val subscription = rent()
        newPrice(subscription, "1200", name = "Nájemné")
        phone.restart()
        val paid = save("Nájem 12", "1200")
        assertEquals(subscription.id, paid.first.subscriptionId)
        assertEquals("Nájemné", paid.first.subscriptionName)
        assertEquals(listOf(paid.id), december().paidDates.map { it.transactionGroupId })
        assertMoney("0", unpaid())
        assertNull(save("Nájem 12", "1000").first.subscriptionId, "the old price")
    }

    @Test
    fun `amounts of a rule the user has changed stay when the price changes`() = offline {
        val subscription = rent()
        val rule = phone.management.rules().single()
        val triggers = rule.triggers.map { if (it.type == "amount_less") it.copy(value = "1500") else it }
        phone.management.updateRule(rule.id, RuleDraft(groupId = rule.groupId, title = rule.title, triggers = triggers, actions = rule.actions))
        newPrice(subscription, "1200")
        phone.restart()
        assertEquals(triggers, phone.management.rules().single().triggers)
    }

    // ---- Import ----

    private val importer by lazy {
        val noAi = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AiRepository::class.java)) { _, method, _ -> error(method.name) }
        ImportData(phone.repository, phone.management, noAi as AiRepository)
    }

    private fun row(index: Int, amount: String, description: String, day: LocalDate = phone.today) =
        StatementRow(index, day, null, BigDecimal(amount), "CZK", description = description, externalId = "banka-$index")

    private suspend fun plan(account: Account, vararg rows: StatementRow): List<ImportRow> {
        val statement = ParsedStatement(
            StatementFormat.entries.first(), null, null, "CZK", phone.today.minusDays(5), phone.today, null, rows.toList(),
        )
        return ImportPlan.plan(rows.toList(), importer.context(account, phone.repository.accounts(AccountListType.ASSET), statement))
    }

    @Test
    fun `an imported payment gets the tag and the subscription of the rules`() = offline {
        rent()
        tagging("z banky", on("external_id_starts", "BANKA"))
        val written = plan(bank, row(1, "-1000", "Nájem prosinec"), row(2, "-30", "Kiosek")).map { importer.write(it, bank).group }
        assertEquals(listOf(listOf("z banky"), listOf("z banky")), written.map { it?.first?.tags })
        assertEquals(listOf("Bydlení", null), written.map { it?.first?.subscriptionName })
        phone.restart()
        assertEquals(1, december().paidDates.size)
    }

    @Test
    fun `an imported row a rule deletes is an error of that row only`() = offline {
        rule(on("description_contains", "Úrok 0"), RuleAction("delete_transaction", ""))
        val results = plan(bank, row(1, "-10", "Káva"), row(2, "-1", "Úrok 0"), row(3, "-20", "Čaj")).map { importer.write(it, bank) }
        assertEquals(listOf(true, false, true), results.map { it.group != null })
        val error = checkNotNull(results[1].error)
        assertEquals(FireflyException.LocalData.Reason.DELETED_BY_RULE, (error as FireflyException.LocalData).reason)
        assertFalse(error.writeOutcomeUnknown, "the row is not uncertain")
        phone.restart()
        assertMoney("9970", balance())
    }

    @Test
    fun `a payment turned into a transfer is known when the other statement comes`() = offline {
        val savings = phone.account("Spořicí účet", opening = "1")
        rule(on("description_contains", "spoření"), RuleAction("convert_transfer", "Spořicí účet"))
        val sent = checkNotNull(importer.write(plan(bank, row(1, "-500", "Trvalé spoření")).single(), bank).group)
        assertEquals(TransactionType.TRANSFER, sent.type)
        phone.restart()
        val received = plan(savings, row(1, "500", "Příchozí platba").copy(externalId = "jina-7")).single()
        // Another bank's id, so the user decides; but the review knows the payment.
        assertEquals(sent.id, (received.duplicate?.group ?: received.nearMatch)?.id)
        assertMoney("501", phone.repository.account(savings.id).balance)
    }

    // ---- Recurring transactions ----

    private suspend fun recurrence(first: String, applyRules: Boolean = true): String {
        val landlord = phone.repository.accounts(AccountListType.EXPENSE).firstOrNull { it.name == "Pronajímatel" }
            ?: phone.management.createAccount(AccountDraft(name = "Pronajímatel", type = AccountType.EXPENSE))
        return phone.management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.WITHDRAWAL, title = "Nájem $first $applyRules", firstDate = LocalDate.parse(first),
                repetitionType = RepetitionType.DAILY, repetitionMoment = "", repetitionSkip = 0, weekend = WeekendHandling.KEEP,
                amount = BigDecimal("1000"), transactionDescription = "Nájem", sourceId = bank.id, destinationId = landlord.id,
                applyRules = applyRules,
            ),
        ).id
    }

    private suspend fun made(recurrence: String) = phone.management.recurrenceTransactions(recurrence, 1).items

    @Test
    fun `payments that come by themselves run the rules when their recurrence wants it`() = offline {
        rent()
        val with = recurrence("2026-12-21")
        val without = recurrence("2026-12-21", applyRules = false)
        tagging("jen první", on("recurrence_id", with))
        phone.restart(daysLater = 1)
        assertEquals(listOf("Bydlení"), made(with).map { it.first.subscriptionName })
        assertEquals(listOf(listOf("jen první")), made(with).map { it.first.tags })
        assertEquals(listOf<String?>(null), made(without).map { it.first.subscriptionName })
        assertEquals(listOf(emptyList<String>()), made(without).map { it.first.tags })
        phone.restart()
        assertEquals(1, december().paidDates.size)
    }

    @Test
    fun `create now shows the rules the day of the occurrence and only then dates the transaction now`() = offline {
        val id = recurrence("2026-12-18")
        tagging("den", on("date_on", "2026-12-18"))
        tagging("dnešní", on("date_on", "today")) // the day of the occurrence is their today
        tagging("úprava", moment = RuleTriggerMoment.UPDATE)
        val created = phone.management.triggerRecurrence(id, LocalDate.of(2026, 12, 18)).single()
        assertEquals(listOf("den", "dnešní"), created.first.tags)
        assertEquals(phone.today, created.date.toLocalDate())
        assertEquals(LocalTime.of(11, 0), created.date.toLocalTime())
        assertEquals(created, stored(created))
        assertEquals(listOf(created.id), made(id).map { it.id })
    }

    @Test
    fun `a payment a rule deletes does not come again`() = offline {
        val id = recurrence("2026-12-18")
        rule(on("recurrence_id", id), RuleAction("delete_transaction", ""))
        assertTrue(phone.management.triggerRecurrence(id, LocalDate.of(2026, 12, 18)).isEmpty())
        assertTrue(ledger().triggeredOccurrences.isEmpty() && ledger().recurrenceOfGroup.isEmpty())
        phone.restart(daysLater = 3)
        assertTrue(made(id).isEmpty())
        assertEquals(LocalDate.of(2026, 12, 23), phone.management.recurrence(id).latestDate, "the days are done")
        phone.management.deleteRule(phone.management.rules().single().id)
        phone.restart()
        assertTrue(made(id).isEmpty())
        assertMoney("10000", balance())
        phone.restart(daysLater = 1)
        assertEquals(1, made(id).size, "only the new day")
    }

    @Test
    fun `missed days run the rules as of their day`() = offline {
        val id = recurrence("2026-12-21")
        tagging("včas", on("date_on", "today"))
        phone.restart(daysLater = 5)
        assertEquals(5, made(id).size)
        assertTrue(made(id).all { it.first.tags == listOf("včas") })
    }

    // ---- Speed ----

    private suspend fun millis(block: suspend () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    /** Ten years of a busy household: 15 000 transactions of 500 payees. */
    private suspend fun household() = phone.repository.writeLedger { today ->
        repeat(15_000) { i ->
            createGroup(
                TransactionDraft(
                    type = TransactionType.WITHDRAWAL,
                    splits = listOf(
                        SplitDraft(
                            date = today.minusDays(i / 4L).atTime(12, 0).atZone(phone.zone).toOffsetDateTime(),
                            amount = BigDecimal(i % 900 + 1), description = "Nákup $i", sourceId = bank.id,
                            destinationName = "Obchod ${i % 500}", categoryName = "K${i % 30}",
                        ),
                    ),
                ),
            )
        }
    }

    private suspend fun hundredRules(moment: RuleTriggerMoment) = repeat(100) { i ->
        val triggers = when (i % 10) {
            0 -> listOf(on("source_balance_lt", "0"), on("description_contains", "platba"))
            1 -> listOf(on("account_nr_contains", "$i"))
            2 -> listOf(on("date_after", "-1m"), on("destination_account_contains", "obchod $i"))
            3 -> listOf(on("has_no_category"), on("amount_more", "${i * 9}"))
            else -> listOf(on("description_contains", "obchod $i"), on("amount_more", "10"), on("tag_is", "x", not = true))
        }
        rule(on("exists"), RuleAction("add_tag", "t${i % 7}"), RuleAction("set_category", "K${i % 30}"), moment = moment) { it.copy(triggers = triggers) }
    }

    @Test
    fun `importing 500 transactions with 100 rules into 15 000 takes seconds`() = offline {
        household()
        hundredRules(RuleTriggerMoment.STORE)
        phone.restart()
        phone.repository.tags()
        val builds = ledger().indexBuilds
        val without = millis { repeat(500) { save("Platba obchod ${it % 100}", "${it + 1}", applyRules = false) } }
        val with = millis { repeat(500) { save("Platba obchod ${it % 100}", "${it + 1}") } }
        println("500 transactions into 15 000 with 100 rules: $with ms, without rules $without ms")
        assertEquals(builds, ledger().indexBuilds, "saving must not need the derived data")
        assertTrue(phone.repository.transactions(1).items.any { it.first.tags.isNotEmpty() })
        assertTrue(with < 30_000, "took $with ms")
    }

    @Test
    fun `applying a group of 100 rules to 15 000 transactions takes seconds`() = offline {
        household()
        hundredRules(RuleTriggerMoment.MANUAL)
        rule(on("amount_less", "5"), RuleAction("delete_transaction", ""), moment = RuleTriggerMoment.MANUAL)
        rule(on("exists"), RuleAction("set_notes", "vše"), moment = RuleTriggerMoment.MANUAL)
        val took = millis { phone.management.applyRuleGroup(defaults, LocalDate.of(2000, 1, 1), phone.today) }
        println("102 rules over 15 000 transactions: $took ms")
        val left = phone.repository.transactions(1)
        assertEquals(15_000 - 17 * 5, left.total, "the smallest ones are gone, nothing else")
        assertTrue(left.items.all { it.first.notes == "vše" })
        assertTrue(took < 60_000, "took $took ms")
    }

    @Test
    fun `a year of missed payments with 20 rules comes within seconds`() = offline {
        household()
        repeat(20) { i -> tagging("t$i", if (i % 2 == 0) on("source_balance_gt", "$i") else on("description_contains", "nájem")) }
        val id = recurrence("2026-12-21")
        phone.restart(daysLater = 365)
        val took = millis { phone.repository.tags() }
        println("365 missed payments with 20 rules over 15 000 transactions: $took ms")
        assertEquals(365, phone.management.recurrenceTransactions(id, 1).total)
        assertTrue(took < 20_000, "took $took ms")
        assertNotNull(made(id).first().first.tags.firstOrNull { it == "t1" })
    }
}
