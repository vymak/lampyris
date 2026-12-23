package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.DemoRuleCatalog
import cz.vymak.lampyris.data.demo.applyRule
import cz.vymak.lampyris.data.demo.applyRuleGroup
import cz.vymak.lampyris.data.demo.runRules
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RecurrenceDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.io.File
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** What the actions of the rules do to transactions, accounts and piggy banks: money must neither vanish nor double. */
class LocalRuleActionsTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private lateinit var bank: Account
    private lateinit var savings: Account
    private lateinit var euro: Account
    private lateinit var group: String

    private fun offline(block: suspend () -> Unit) = runBlocking<Unit> {
        phone.repository.create("CZK")
        bank = asset("Banka")
        savings = asset("Spoření")
        euro = asset("Eurový účet", "EUR")
        group = phone.management.createRuleGroup(RuleGroupDraft(title = "Pravidla")).id
        block()
    }

    private suspend fun asset(name: String, currency: String = "CZK") =
        phone.management.createAccount(AccountDraft(name = name, type = AccountType.ASSET, role = AccountRole.DEFAULT, currencyCode = currency))

    private suspend fun loan(name: String, type: LiabilityType = LiabilityType.LOAN, currency: String = "CZK") = phone.management.createAccount(
        AccountDraft(
            name = name, type = AccountType.LIABILITY, liabilityType = type, liabilityDirection = LiabilityDirection.DEBIT, currencyCode = currency,
        ),
    )

    private fun on(type: String, value: String = "true") = RuleTrigger(type, value)

    private suspend fun rule(action: RuleAction, trigger: RuleTrigger = on("exists"), moment: RuleTriggerMoment = RuleTriggerMoment.STORE) =
        phone.management.createRule(
            RuleDraft(
                groupId = group, title = "Pravidlo ${phone.management.rules().size + 1}", moment = moment,
                triggers = listOf(trigger), actions = listOf(action),
            ),
        )

    private fun split(amount: String, from: Account? = null, to: Account? = null, payee: String? = null, payer: String? = null) = SplitDraft(
        date = phone.today.atTime(9, 0).atZone(phone.zone).toOffsetDateTime(), amount = BigDecimal(amount), description = "Platba",
        sourceId = from?.id, sourceName = payer, destinationId = to?.id, destinationName = payee,
    )

    /** 10 € on the euro account's side. */
    private fun SplitDraft.with(amount: String, currency: String) = copy(foreignAmount = BigDecimal(amount), foreignCurrencyCode = currency)

    private suspend fun save(type: TransactionType, vararg splits: SplitDraft): TransactionGroup =
        phone.repository.createTransaction(TransactionDraft(type, groupTitle = "Skupina".takeIf { splits.size > 1 }, splits = splits.toList()))

    /** Saves with the one rule [type] = [value], restarts the app and gives the stored transaction. */
    private suspend fun saved(type: String, value: String, transaction: TransactionType, vararg splits: SplitDraft): TransactionGroup {
        phone.management.rules().forEach { phone.management.deleteRule(it.id) }
        rule(RuleAction(type, value))
        val returned = save(transaction, *splits)
        phone.restart()
        val again = phone.repository.transaction(returned.id)
        assertEquals(returned, again)
        return again
    }

    private suspend fun balance(account: Account) = phone.repository.account(account.id).balance.stripTrailingZeros().toPlainString()

    private suspend fun named(name: String, type: AccountListType = AccountListType.ALL) = phone.repository.accounts(type).filter { it.name == name }

    private fun TransactionSplit.route() = "${type.apiValue}: $sourceName > $destinationName"

    /** What makes a transaction one that the app itself would accept. */
    private suspend fun assertEditable(transaction: TransactionGroup) {
        val again = phone.repository.updateTransaction(
            transaction.id,
            TransactionDraft(
                transaction.type, transaction.title,
                transaction.splits.map {
                    SplitDraft(
                        journalId = it.journalId, date = it.date, amount = it.amount, description = it.description, sourceId = it.sourceId,
                        destinationId = it.destinationId, categoryName = it.categoryName, budgetId = it.budgetId, tags = it.tags, notes = it.notes,
                        foreignAmount = it.foreignAmount, foreignCurrencyCode = it.foreignCurrency?.code, subscriptionId = it.subscriptionId,
                    )
                },
            ),
        )
        assertEquals(transaction, again)
    }

    /** An action the editor offers must not quietly do nothing. */
    @Test
    fun `every action does something`() = offline {
        val budget = phone.management.createBudget(BudgetDraft("Domácnost"))
        phone.management.createBudget(BudgetDraft("Jiný"))
        phone.management.createSubscription(
            SubscriptionDraft("Fitko", BigDecimal("100"), BigDecimal("100"), LocalDate.of(2026, 1, 1), RepeatFrequency.MONTHLY),
        )
        piggy(savings)
        save(
            TransactionType.WITHDRAWAL,
            split("100", from = bank, payee = "Obchod").copy(categoryName = "Jídlo", budgetId = budget.id, tags = listOf("a"), notes = "b"),
        )
        save(TransactionType.DEPOSIT, split("100", to = bank, payer = "Firma"))
        save(TransactionType.TRANSFER, split("50", from = bank, to = savings))
        val values = mapOf(
            "set_category" to "Nová", "set_budget" to "Jiný", "add_tag" to "nový", "remove_tag" to "a", "set_description" to "Popis",
            "set_source_account" to "Spoření", "set_destination_account" to "Nový", "set_notes" to "Poznámka", "link_to_bill" to "Fitko",
            "convert_transfer" to "Spoření", "set_amount" to "7", "set_transaction_date" to "2026-12-01", "update_piggy" to "Dovolená",
        )
        for (action in DemoRuleCatalog.actions) {
            val rule = rule(RuleAction(action, values[action].orEmpty()), moment = RuleTriggerMoment.MANUAL)
            val ledger = phone.repository.readLedger { LedgerRecords.ledgerOf(LedgerRecords.all(this)) }
            fun state() = LedgerRecords.all(ledger).filter { it.kind == RecordKind.TRANSACTION || it.kind == RecordKind.PIGGY_BANK }.toSet()
            val before = state()
            ledger.applyRule(rule.id, phone.today, phone.today, phone.today)
            assertTrue(state() != before, action)
        }
    }

    // ---- Conversions ----

    @Test
    fun `an income and a transfer become an expense`() = offline {
        val income = saved("convert_withdrawal", "Vratka", TransactionType.DEPOSIT, split("100", to = bank, payer = "Obchod"))
        assertEquals("withdrawal: Banka > Vratka", income.first.route())
        assertEquals("Expense account", income.first.destinationType)
        assertEquals("-100", balance(bank))
        val transfer = saved("convert_withdrawal", "Vratka", TransactionType.TRANSFER, split("50", from = bank, to = savings))
        assertEquals("withdrawal: Banka > Vratka", transfer.first.route())
        assertEquals(listOf("-150", "0"), listOf(balance(bank), balance(savings)))
        assertEquals(1, named("Vratka").size, "the payee is created once")
        assertEquals("150", balance(named("Vratka").single()))
        for (transaction in listOf(income, transfer)) assertEditable(transaction)
    }

    @Test
    fun `an expense and a transfer become an income`() = offline {
        val budget = phone.management.createBudget(BudgetDraft("Domácnost"))
        val gym = phone.management.createSubscription(
            SubscriptionDraft("Fitko", BigDecimal("100"), BigDecimal("100"), LocalDate.of(2026, 1, 1), RepeatFrequency.MONTHLY),
        )
        val expense = saved(
            "convert_deposit", "Firma", TransactionType.WITHDRAWAL,
            split("100", from = bank, payee = "Obchod").copy(budgetId = budget.id, subscriptionId = gym.id, categoryName = "Mzda"),
        )
        assertEquals("deposit: Firma > Banka", expense.first.route())
        assertEquals(listOf(null, null, null, null), expense.first.run { listOf(budgetId, budgetName, subscriptionId, subscriptionName) })
        assertEquals("Mzda", expense.first.categoryName)
        assertEquals("100", balance(bank))
        val transfer = saved("convert_deposit", "Firma", TransactionType.TRANSFER, split("50", from = bank, to = savings))
        assertEquals("deposit: Firma > Spoření", transfer.first.route())
        assertEquals(listOf("100", "50"), listOf(balance(bank), balance(savings)))
        assertEquals(1, named("Firma").size)
        for (transaction in listOf(expense, transfer)) assertEditable(transaction)
    }

    @Test
    fun `an expense and an income become a transfer`() = offline {
        val budget = phone.management.createBudget(BudgetDraft("Domácnost"))
        val expense = saved("convert_transfer", "spoření", TransactionType.WITHDRAWAL, split("100", from = bank, payee = "Obchod").copy(budgetId = budget.id))
        assertEquals("transfer: Banka > Spoření", expense.first.route())
        assertNull(expense.first.budgetId)
        assertEquals(listOf("-100", "100"), listOf(balance(bank), balance(savings)))
        val income = saved("convert_transfer", "Spoření", TransactionType.DEPOSIT, split("30", to = bank, payer = "Já"))
        assertEquals("transfer: Spoření > Banka", income.first.route())
        assertEquals(listOf("-70", "70"), listOf(balance(bank), balance(savings)))
        for (transaction in listOf(expense, income)) assertEditable(transaction)
    }

    @Test
    fun `without a name the original other side is taken`() = offline {
        assertEquals(
            "withdrawal: Banka > Obchod",
            saved("convert_withdrawal", "", TransactionType.DEPOSIT, split("1", to = bank, payer = "Obchod")).first.route(),
        )
        assertEquals("withdrawal: Banka > Spoření", saved("convert_withdrawal", "", TransactionType.TRANSFER, split("1", from = bank, to = savings)).first.route())
        assertEquals("deposit: Obchod > Banka", saved("convert_deposit", "", TransactionType.WITHDRAWAL, split("1", from = bank, payee = "Obchod")).first.route())
        assertEquals("deposit: Banka > Spoření", saved("convert_deposit", "", TransactionType.TRANSFER, split("1", from = bank, to = savings)).first.route())
        assertEquals(setOf(AccountType.EXPENSE, AccountType.REVENUE), named("Obchod").map { it.type }.toSet())
        assertEquals(listOf("-1", "1"), listOf(balance(bank), balance(savings)))
    }

    @Test
    fun `an existing loan is taken instead of a new payee`() = offline {
        val mortgage = loan("Hypotéka", LiabilityType.MORTGAGE)
        val income = saved("convert_withdrawal", "hypotéka", TransactionType.DEPOSIT, split("100", to = bank, payer = "Kdosi"))
        assertEquals("withdrawal: Banka > Hypotéka", income.first.route())
        assertEquals("Mortgage", income.first.destinationType)
        val paid = saved("set_destination_account", "Hypotéka", TransactionType.WITHDRAWAL, split("50", from = bank, payee = "Splátka"))
        assertEquals(mortgage.id, paid.first.destinationId)
        val borrowed = saved("set_source_account", "Hypotéka", TransactionType.DEPOSIT, split("20", to = bank, payer = "Čerpání"))
        assertEquals("deposit: Hypotéka > Banka", borrowed.first.route())
        assertEquals("130", balance(mortgage))
        assertEquals("-130", balance(bank))
        assertEquals(1, named("Hypotéka").size, "no payee or payer of that name")
        for (transaction in listOf(income, paid, borrowed)) assertEditable(transaction)
    }

    @Test
    fun `a conversion that cannot be done changes nothing`() = offline {
        loan("Půjčka")
        val expense = split("100", from = bank, payee = "Obchod")
        for (name in listOf("Není", "Banka", "Půjčka")) {
            // The names are checked when a rule is saved; accounts can go later.
            val temporary = if (name == "Není") asset("Není") else null
            phone.management.rules().forEach { phone.management.deleteRule(it.id) }
            rule(RuleAction("convert_transfer", name))
            temporary?.let { phone.management.deleteAccount(it.id) }
            assertEquals("withdrawal: Banka > Obchod", save(TransactionType.WITHDRAWAL, expense).first.route(), name)
        }
        for (type in listOf("convert_deposit" to "X", "convert_transfer" to "Spoření")) {
            val split = saved(type.first, type.second, TransactionType.WITHDRAWAL, expense, expense)
            assertEquals(listOf("withdrawal: Banka > Obchod", "withdrawal: Banka > Obchod"), split.splits.map { it.route() })
        }
        assertEquals("withdrawal: Banka > Obchod", saved("convert_withdrawal", "Jiný", TransactionType.WITHDRAWAL, expense).first.route())
        assertEquals("-800", balance(bank))
        assertTrue(named("X").isEmpty() && named("Jiný").isEmpty())
    }

    @Test
    fun `conversions between currencies need the amount in both`() = offline {
        // 250 Kč paid to somebody who got 10 €: both balances are known.
        val known = saved("convert_transfer", "Eurový účet", TransactionType.WITHDRAWAL, split("250", from = bank, payee = "Směnárna").with("10", "EUR"))
        assertEquals("transfer: Banka > Eurový účet", known.first.route())
        assertEquals(listOf("-250", "10"), listOf(balance(bank), balance(euro)))
        // An income on the crown account from the euro one: the euros become the amount.
        val back = saved("convert_transfer", "Eurový účet", TransactionType.DEPOSIT, split("240", to = bank, payer = "Směnárna").with("9", "EUR"))
        assertEquals("transfer: Eurový účet > Banka", back.first.route())
        assertEquals("EUR 9 CZK 240", back.first.run { "${currency.code} ${amount.toInt()} ${foreignCurrency?.code} ${foreignAmount?.toInt()}" })
        assertEquals(listOf("-10", "1"), listOf(balance(bank), balance(euro)))
        // A transfer between them becomes an income of the euro account.
        val income = saved("convert_deposit", "Firma", TransactionType.TRANSFER, split("500", from = bank, to = euro).with("20", "EUR"))
        assertEquals("deposit: Firma > Eurový účet", income.first.route())
        assertEquals("EUR", income.first.currency.code)
        assertEquals(listOf("-10", "21"), listOf(balance(bank), balance(euro)))
        for (transaction in listOf(known, back, income)) assertEditable(transaction)

        // Nobody knows how many euros these are.
        for (split in listOf(split("250", from = bank, payee = "Obchod"), split("250", from = bank, payee = "Obchod").with("9", "USD"))) {
            assertEquals("withdrawal: Banka > Obchod", saved("convert_transfer", "Eurový účet", TransactionType.WITHDRAWAL, split).first.route())
        }
        assertEquals(listOf("-510", "21"), listOf(balance(bank), balance(euro)))
    }

    @Test
    fun `switched accounts of a transfer between currencies switch the amounts too`() = offline {
        val simple = saved("switch_accounts", "", TransactionType.TRANSFER, split("100", from = bank, to = savings))
        assertEquals("transfer: Spoření > Banka", simple.first.route())
        val exchange = saved("switch_accounts", "", TransactionType.TRANSFER, split("250", from = bank, to = euro).with("10", "EUR"))
        assertEquals("transfer: Eurový účet > Banka", exchange.first.route())
        assertEquals(listOf("350", "-100", "-10"), listOf(balance(bank), balance(savings), balance(euro)))
        for (transaction in listOf(simple, exchange)) assertEditable(transaction)
    }

    // ---- Accounts ----

    @Test
    fun `an unknown payee is created once, in the main currency`() = offline {
        for (type in listOf("set_destination_account", "convert_withdrawal")) {
            val (transaction, draft) = if (type == "convert_withdrawal") {
                TransactionType.DEPOSIT to split("10", to = euro, payer = "Kdosi")
            } else {
                TransactionType.WITHDRAWAL to split("10", from = euro, payee = "Kdosi")
            }
            val name = "Nový $type"
            val paid = saved(type, name, transaction, draft)
            assertEquals("EUR", paid.first.currency.code)
            phone.management.rules().forEach { phone.management.deleteRule(it.id) }
            save(TransactionType.WITHDRAWAL, split("300", from = bank, payee = name))
            val payee = named(name).single()
            assertEquals("CZK", payee.currency.code)
            assertEquals("300", balance(payee), "the later payments in crowns count")
        }
        assertEquals("Plátce", saved("set_source_account", "Plátce", TransactionType.DEPOSIT, split("5", to = bank, payer = "Kdosi")).first.sourceName)
        assertEquals("CZK", named("Plátce", AccountListType.REVENUE).single().currency.code)
    }

    @Test
    fun `an own account gets only money in its currency`() = offline {
        assertEquals("withdrawal: Banka > Obchod", saved("set_source_account", "Eurový účet", TransactionType.WITHDRAWAL, split("100", from = bank, payee = "Obchod")).first.route())
        assertEquals("deposit: Firma > Banka", saved("set_destination_account", "Eurový účet", TransactionType.DEPOSIT, split("100", to = bank, payer = "Firma")).first.route())
        assertEquals("transfer: Banka > Spoření", saved("set_destination_account", "Eurový účet", TransactionType.TRANSFER, split("100", from = bank, to = savings)).first.route())
        val dollars = asset("Dolarový účet", "USD")
        val exchange = split("250", from = bank, to = euro).with("10", "EUR")
        assertEquals("transfer: Banka > Eurový účet", saved("set_destination_account", "Dolarový účet", TransactionType.TRANSFER, exchange).first.route())
        assertEquals("transfer: Banka > Spoření", saved("set_destination_account", "Spoření", TransactionType.TRANSFER, exchange).first.route(), "crowns fit")
        assertEquals("transfer: Spoření > Eurový účet", saved("set_source_account", "Spoření", TransactionType.TRANSFER, exchange).first.route())
        assertEquals("0", balance(dollars))
        assertEquals("20", balance(euro))
        assertEquals("-600", balance(bank))
        assertEquals("100", balance(savings))
    }

    @Test
    fun `both sides never get the same account, and a loan never pays a loan`() = offline {
        loan("Půjčka")
        loan("Dluh", LiabilityType.DEBT)
        assertEquals("transfer: Banka > Spoření", saved("set_source_account", "Spoření", TransactionType.TRANSFER, split("1", from = bank, to = savings)).first.route())
        assertEquals("transfer: Banka > Spoření", saved("set_destination_account", "Banka", TransactionType.TRANSFER, split("1", from = bank, to = savings)).first.route())
        assertEquals("transfer: Banka > Spoření", saved("set_destination_account", "Půjčka", TransactionType.TRANSFER, split("1", from = bank, to = savings)).first.route())
        val fromLoan = split("1", from = named("Půjčka").single(), payee = "Obchod")
        assertEquals("withdrawal: Půjčka > Obchod", saved("set_destination_account", "Dluh", TransactionType.WITHDRAWAL, fromLoan).first.route())
        assertEquals(1, named("Dluh").size, "no payee that only looks like the debt")
    }

    @Test
    fun `the splits of a transaction keep one own account`() = offline {
        val group = saved("set_source_account", "Spoření", TransactionType.WITHDRAWAL, split("100", from = bank, payee = "A"), split("50", from = bank, payee = "B"))
        assertEquals(listOf("withdrawal: Spoření > A", "withdrawal: Spoření > B"), group.splits.map { it.route() })
        assertEditable(group)
        assertEquals(listOf("0", "-150"), listOf(balance(bank), balance(savings)))

        // Only the first split decides, like on the server.
        phone.management.rules().forEach { phone.management.deleteRule(it.id) }
        rule(RuleAction("set_source_account", "Spoření"), on("amount_is", "100"))
        val first = save(TransactionType.WITHDRAWAL, split("100", from = bank, payee = "A"), split("50", from = bank, payee = "B"))
        assertEquals(listOf("Spoření", "Spoření"), first.splits.map { it.sourceName })
        val second = save(TransactionType.WITHDRAWAL, split("50", from = bank, payee = "A"), split("100", from = bank, payee = "B"))
        assertEquals(listOf("Banka", "Banka"), second.splits.map { it.sourceName })
        for (transaction in listOf(first, second)) assertEditable(transaction)
        assertEquals(listOf("-150", "-300"), listOf(balance(bank), balance(savings)))
    }

    @Test
    fun `an account that does not suit every split is not taken by any`() = offline {
        val splits = arrayOf(split("250", from = bank, to = savings).with("10", "EUR"), split("50", from = bank, to = savings))
        val group = saved("set_destination_account", "Eurový účet", TransactionType.TRANSFER, *splits)
        assertEquals(listOf("transfer: Banka > Spoření", "transfer: Banka > Spoření"), group.splits.map { it.route() })
        assertEquals(listOf("-300", "300", "0"), listOf(balance(bank), balance(savings), balance(euro)))
        assertEditable(group)
    }

    // ---- Amount and date ----

    @Test
    fun `a new amount keeps the foreign one, but not between two currencies`() = offline {
        val purchase = saved("set_amount", "260", TransactionType.WITHDRAWAL, split("250", from = bank, payee = "Obchod").with("10", "EUR"))
        assertEquals(listOf(260, 10), purchase.first.run { listOf(amount.toInt(), foreignAmount?.toInt()) })
        assertEquals("-260", balance(bank))
        val exchange = saved("set_amount", "260", TransactionType.TRANSFER, split("250", from = bank, to = euro).with("10", "EUR"))
        assertEquals(250, exchange.first.amount.toInt())
        assertEquals(listOf("-510", "10"), listOf(balance(bank), balance(euro)))
        assertEquals(250, saved("set_amount", "0", TransactionType.WITHDRAWAL, split("250", from = bank, payee = "Obchod")).first.amount.toInt())
        assertEquals(250, saved("set_amount", "1E+2147483647", TransactionType.WITHDRAWAL, split("250", from = bank, payee = "Obchod")).first.amount.toInt())
        assertEquals(250, saved("set_amount", "abc", TransactionType.WITHDRAWAL, split("250", from = bank, payee = "Obchod")).first.amount.toInt())
    }

    @Test
    fun `a new date has no time and the offset of its day`() = offline {
        val summer = saved("set_transaction_date", "2026-07-01", TransactionType.WITHDRAWAL, split("1", from = bank, payee = "Obchod")).first.date
        assertEquals(LocalDate.of(2026, 7, 1).atStartOfDay().atOffset(ZoneOffset.ofHours(2)), summer)
        val winter = saved("set_transaction_date", "yesterday", TransactionType.WITHDRAWAL, split("1", from = bank, payee = "Obchod")).first.date
        assertEquals(LocalDate.of(2026, 12, 19) to LocalTime.MIDNIGHT, winter.toLocalDate() to winter.toLocalTime())
        assertEquals(ZoneOffset.ofHours(1), winter.offset)
        assertEquals(phone.today, saved("set_transaction_date", "-1m", TransactionType.WITHDRAWAL, split("1", from = bank, payee = "Obchod")).first.date.toLocalDate())
    }

    // ---- Piggy banks ----

    private suspend fun piggy(vararg accounts: Account, target: String? = "1000", name: String = "Dovolená"): PiggyBank =
        phone.management.createPiggyBank(PiggyBankDraft(name = name, accountIds = accounts.map { it.id }, targetAmount = target?.let(::BigDecimal)))

    private suspend fun inPiggy(name: String = "Dovolená") =
        phone.repository.piggyBanks().single { it.name == name }.currentAmount.stripTrailingZeros().toPlainString()

    @Test
    fun `a renamed piggy bank goes on saving`() = offline {
        val id = piggy(savings).id
        rule(RuleAction("update_piggy", "Dovolená"))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        phone.management.updatePiggyBank(id, phone.management.piggyBankDraft(id).copy(name = "Dovolená 2027"))
        phone.restart()
        assertEquals("Dovolená 2027", phone.management.rules().single().actions.single().value)
        save(TransactionType.TRANSFER, split("100", from = bank, to = savings))
        assertEquals("500", inPiggy("Dovolená 2027"))
    }

    @Test
    fun `money that comes is put aside, money that leaves is taken out`() = offline {
        piggy(savings)
        rule(RuleAction("update_piggy", "dovolená"))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        assertEquals("400", inPiggy())
        phone.restart()
        assertEquals("400", inPiggy())
        save(TransactionType.WITHDRAWAL, split("150", from = savings, payee = "Hotel"))
        assertEquals("250", inPiggy())
        save(TransactionType.WITHDRAWAL, split("300", from = savings, payee = "Letenky"))
        assertEquals("0", inPiggy(), "no more than there is")
        save(TransactionType.WITHDRAWAL, split("10", from = bank, payee = "Oběd"))
        phone.restart()
        assertEquals("0", inPiggy())
        assertEquals(3, phone.store.rows.keys.count { it.kind == RecordKind.PIGGY_EVENT }, "nothing noted for what did nothing")
    }

    @Test
    fun `a transaction counts once however often the rules run`() = offline {
        piggy(savings)
        val new = rule(RuleAction("update_piggy", "Dovolená"))
        rule(RuleAction("update_piggy", "Dovolená"), moment = RuleTriggerMoment.UPDATE)
        val sent = save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        suspend fun again() {
            phone.management.applyRule(new.id, phone.today.minusDays(1), phone.today)
            phone.management.applyRuleGroup(group, phone.today.minusDays(1), phone.today)
            assertEditable(phone.repository.transaction(sent.id))
            assertEquals("400", inPiggy())
        }
        again()
        phone.restart()
        again()
        // Deleted later: the money stays aside, as on the server, but nothing is kept about the transaction.
        phone.repository.deleteTransaction(sent.id)
        phone.restart()
        assertEquals("400", inPiggy())
        assertTrue(phone.store.rows.keys.none { it.kind == RecordKind.PIGGY_EVENT })
    }

    @Test
    fun `a deleted piggy bank or account takes its notes along`() = offline {
        piggy(savings)
        piggy(savings, name = "Kolo")
        rule(RuleAction("update_piggy", "Dovolená"))
        rule(RuleAction("update_piggy", "Kolo"))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        assertEquals("400" to "0", inPiggy() to inPiggy("Kolo"), "only what is free")
        save(TransactionType.TRANSFER, split("900", from = bank, to = savings))
        assertEquals("1000" to "0", inPiggy() to inPiggy("Kolo"), "300 are free, 900 wanted")
        fun notes() = phone.store.rows.keys.count { it.kind == RecordKind.PIGGY_EVENT }
        assertEquals(2, notes())
        phone.management.deletePiggyBank(phone.repository.piggyBanks().single { it.name == "Dovolená" }.id)
        assertEquals(0, notes())
        save(TransactionType.TRANSFER, split("100", from = bank, to = savings))
        assertEquals("100", inPiggy("Kolo"))
        assertEquals(1, notes())
        phone.management.deleteAccount(savings.id)
        assertEquals(0, notes())
    }

    @Test
    fun `no more than the target and no more than is free`() = offline {
        piggy(savings, target = "500")
        rule(RuleAction("update_piggy", "Dovolená"))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        assertEquals("500", inPiggy())
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        assertEquals("500", inPiggy())

        piggy(savings, target = null, name = "Bez cíle")
        save(TransactionType.WITHDRAWAL, split("650", from = savings, payee = "Auto")) // 550 left, all but 50 of it saved
        phone.management.rules().forEach { phone.management.deleteRule(it.id) }
        rule(RuleAction("update_piggy", "Bez cíle"))
        phone.repository.changePiggyBankAmount(phone.repository.piggyBanks().single { it.name == "Dovolená" }.id, savings.id, BigDecimal("500"), null)
        save(TransactionType.DEPOSIT, split("40", to = savings, payer = "Úrok"))
        assertEquals("40", inPiggy("Bez cíle"), "90 are free")
        // A payment of the future is not there today.
        save(
            TransactionType.DEPOSIT,
            split("60", to = savings, payer = "Úrok").copy(date = phone.today.plusDays(3).atStartOfDay(phone.zone).toOffsetDateTime()),
        )
        assertEquals("40", inPiggy("Bez cíle"), "50 are free, 60 wanted")
    }

    @Test
    fun `a piggy bank of both sides or of none stays as it is`() = offline {
        piggy(bank, savings, target = null)
        rule(RuleAction("update_piggy", "Dovolená"))
        save(TransactionType.TRANSFER, split("400", from = bank, to = savings))
        save(TransactionType.WITHDRAWAL, split("5", from = euro, payee = "Obchod"))
        assertEquals("0", inPiggy())
        assertTrue(phone.store.rows.keys.none { it.kind == RecordKind.PIGGY_EVENT })
    }

    @Test
    fun `a piggy bank counts in the currency of its account`() = offline {
        piggy(euro, target = null)
        rule(RuleAction("update_piggy", "Dovolená"))
        save(TransactionType.TRANSFER, split("250", from = bank, to = euro).with("10", "EUR"))
        assertEquals("10", inPiggy())
        save(TransactionType.TRANSFER, split("4", from = euro, to = bank).with("100", "CZK"))
        assertEquals("6", inPiggy())
    }

    @Test
    fun `running a rule over the past puts everything aside in order`() = offline {
        piggy(savings, target = null)
        val november = LocalDate.of(2026, 11, 30).atStartOfDay(phone.zone).toOffsetDateTime()
        save(TransactionType.DEPOSIT, split("1000", to = savings, payer = "Úrok").copy(date = november))
        for (day in 1..20) {
            val date = LocalDate.of(2026, 12, day).atStartOfDay(phone.zone).toOffsetDateTime()
            save(TransactionType.TRANSFER, split("100", from = bank, to = savings).copy(date = date))
            save(TransactionType.WITHDRAWAL, split("30", from = savings, payee = "Obchod").copy(date = date))
        }
        val rule = rule(RuleAction("update_piggy", "Dovolená"), moment = RuleTriggerMoment.MANUAL)
        phone.management.applyRule(rule.id, LocalDate.of(2026, 12, 1), phone.today)
        phone.restart()
        assertEquals("2400", balance(savings))
        assertEquals("1400", inPiggy())
    }

    /** The money would stay in the piggy bank, and be put there again on the day of the payment. */
    @Test
    fun `a payment of a clock ahead that filled a piggy bank stays and comes once`() = offline {
        piggy(savings, target = null)
        save(TransactionType.DEPOSIT, split("5000", to = savings, payer = "Firma").copy(description = "Výplata"))
        rule(RuleAction("update_piggy", "Dovolená"), on("description_is", "Odložit"))
        val id = phone.management.createRecurrence(
            RecurrenceDraft(
                type = TransactionType.TRANSFER, title = "Měsíčně", firstDate = LocalDate.of(2027, 1, 10), repetitionType = RepetitionType.MONTHLY,
                repetitionMoment = "10", amount = BigDecimal("100"), transactionDescription = "Odložit", sourceId = bank.id, destinationId = savings.id,
            ),
        ).id
        suspend fun days() = phone.management.recurrenceTransactions(id, 1).items.map { it.date.toLocalDate().toString() }.sorted()
        phone.restart(daysLater = 60)
        assertEquals(listOf("2027-01-10", "2027-02-10") to "200", days() to inPiggy())
        phone.restart(daysLater = -60)
        phone.rightDate()
        assertEquals(listOf("2027-01-10", "2027-02-10") to "200", days() to inPiggy())
        phone.restart(daysLater = 85)
        assertEquals(listOf("2027-01-10", "2027-02-10", "2027-03-10") to "300", days() to inPiggy())
    }

    /** Nothing known makes a rule fail, but a recurrence goes on without its rules then, and the money must not stay moved. */
    @Test
    fun `a failure among the rules gives the piggy banks back`() = offline {
        piggy(savings)
        rule(RuleAction("update_piggy", "Dovolená"))
        rule(RuleAction("add_tag", "x"))
        val sent = phone.repository.createTransaction(
            TransactionDraft(TransactionType.TRANSFER, splits = listOf(split("400", from = bank, to = savings)), applyRules = false),
        )
        val ledger = LedgerRecords.ledgerOf(phone.store.load())
        ledger.clock = object : Clock() {
            override fun getZone() = phone.zone
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant = error("no time") // asked when the tag is noted
        }
        val before = LedgerRecords.all(ledger).filter { it.kind == RecordKind.PIGGY_BANK }
        assertThrows(IllegalStateException::class.java) { ledger.runRules(sent.id, RuleTriggerMoment.STORE, phone.today) }
        assertEquals(before, LedgerRecords.all(ledger).filter { it.kind == RecordKind.PIGGY_BANK })
        assertTrue(ledger.piggyEvents.isEmpty())
        ledger.clock = phone.clock
        ledger.runRules(sent.id, RuleTriggerMoment.STORE, phone.today)
        assertEquals("400", ledger.piggyBanks.single().savedByAccount.getValue(savings.id).stripTrailingZeros().toPlainString())
    }

    // ---- Many rules at once ----

    /** Every rule on its own reads everything anew; the group reads it once and must come to the same end. */
    @Test
    fun `a group of rules does the same as its rules one by one`() = offline {
        phone.management.createBudget(BudgetDraft("Domácnost"))
        loan("Půjčka")
        repeat(10) { seed ->
            val random = Random(seed)
            phone.management.rules().forEach { phone.management.deleteRule(it.id) }
            piggy(savings, target = null, name = "Kasička $seed")
            repeat(60) {
                val day = phone.today.minusDays(random.nextLong(60)).atTime(random.nextInt(24), 0).atZone(phone.zone).toOffsetDateTime()
                val amount = "${random.nextInt(1, 500)}"
                val splits = List(if (random.nextInt(4) == 0) 2 else 1) { split(amount, payee = "Obchod ${random.nextInt(5)}", from = bank).copy(date = day) }
                val type = TransactionType.entries[random.nextInt(3)]
                save(
                    type,
                    *splits.map {
                        when (type) {
                            TransactionType.WITHDRAWAL -> it
                            TransactionType.DEPOSIT -> it.copy(sourceId = null, sourceName = it.destinationName, destinationId = savings.id, destinationName = null)
                            else -> it.copy(destinationId = savings.id, destinationName = null)
                        }
                    }.toTypedArray(),
                )
            }
            val triggers = listOf(
                on("amount_more", "250"), on("transaction_type", "withdrawal"), on("transaction_type", "transfer"),
                on("date_after", "-1m"), on("destination_account_is", "Obchod 1"), on("has_no_tag"),
                on("source_balance_lt", "-500"), on("destination_balance_gt", "300"), on("tag_is", "štítek"),
            )
            val actions = listOf(
                RuleAction("add_tag", "štítek"), RuleAction("set_amount", "77"), RuleAction("set_transaction_date", "2026-10-02"),
                RuleAction("set_transaction_date", "2026-12-15"), RuleAction("convert_deposit", ""), RuleAction("convert_withdrawal", ""),
                RuleAction("convert_transfer", "Spoření"), RuleAction("set_source_account", "Spoření"), RuleAction("set_destination_account", "Půjčka"),
                RuleAction("update_piggy", "Kasička $seed"), RuleAction("set_budget", "Domácnost"), RuleAction("switch_accounts", ""),
                RuleAction("delete_transaction", ""),
            )
            repeat(12) {
                val index = random.nextInt(actions.size + 4).coerceAtMost(actions.size - 1)
                // Deleting only some of the large ones, or nothing would be left to compare.
                val trigger = if (actions[index].type == "delete_transaction") on("amount_more", "450") else triggers.random(random)
                rule(actions[index], trigger, RuleTriggerMoment.MANUAL)
            }
            val records = phone.repository.readLedger { LedgerRecords.all(this) }
            val start = LocalDate.of(2026, 10, 1)
            val together = LedgerRecords.ledgerOf(records).also { it.clock = phone.clock }
            together.applyRuleGroup(group, start, phone.today, phone.today)
            val apart = LedgerRecords.ledgerOf(records).also { it.clock = phone.clock }
            for (rule in phone.management.rules()) {
                apart.applyRule(rule.id, start, phone.today, phone.today)
                val state = LedgerRecords.all(apart)
                assertEquals(state.toSet(), LedgerRecords.all(LedgerRecords.ledgerOf(state)).toSet(), "it can be stored and read")
            }
            assertEquals(LedgerRecords.all(apart).toSet(), LedgerRecords.all(together).toSet(), "seed $seed")
            assertTrue(records.toSet() != LedgerRecords.all(together).toSet())
        }
    }

    @Test
    fun `a rule that deletes a lot leaves the right ones`() = offline {
        repeat(40) { save(TransactionType.WITHDRAWAL, split("${it + 1}", from = bank, payee = "Obchod")) }
        val rule = rule(RuleAction("delete_transaction", ""), on("amount_less", "30"), RuleTriggerMoment.MANUAL)
        rule(RuleAction("add_tag", "zbylo"), moment = RuleTriggerMoment.MANUAL)
        phone.management.applyRuleGroup(group, phone.today, phone.today)
        phone.restart()
        assertEquals((31..40).toSet(), phone.repository.transactions(1).items.map { it.first.amount.toInt() }.toSet())
        assertTrue(phone.repository.transactions(1).items.all { it.first.tags == listOf("zbylo") })
        phone.management.applyRule(rule.id, phone.today, phone.today)
        phone.repository.updateTransactions(phone.repository.transactions(1).items.map { it.id }, BulkChange.SetCategory("X"))
        assertEquals("-355", balance(bank))
    }
}
