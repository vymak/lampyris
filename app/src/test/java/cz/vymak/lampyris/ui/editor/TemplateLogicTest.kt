package cz.vymak.lampyris.ui.editor

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.templates.TemplateCodec
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.shell.LaunchIntents
import cz.vymak.lampyris.ui.shell.LaunchRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TemplateLogicTest {

    private val czk = Currency(id = "1", code = "CZK", symbol = "Kč", decimals = 2)
    private val eur = Currency(id = "2", code = "EUR", symbol = "€", decimals = 2)
    private val checking = AccountField(text = "Běžný účet", id = "1", type = API_TYPE_ASSET, currency = czk)
    private val savings = AccountField(text = "Spořicí účet", id = "2", type = API_TYPE_ASSET, currency = czk)
    private val euroAccount = AccountField(text = "Eurový účet", id = "3", type = API_TYPE_ASSET, currency = eur)
    private val albert = AccountField(text = "Albert", id = "40", type = API_TYPE_EXPENSE)

    private fun split(type: TransactionType, sourceId: String, sourceName: String, destId: String, destName: String) =
        TransactionSplit(
            journalId = "11", type = type, date = OffsetDateTime.of(2026, 12, 10, 14, 0, 0, 0, ZoneOffset.UTC),
            amount = BigDecimal("450.000000000000"), currency = czk, foreignAmount = null, foreignCurrency = null,
            description = "Nákup Albert", sourceId = sourceId, sourceName = sourceName, sourceType = null,
            destinationId = destId, destinationName = destName, destinationType = null, categoryId = "7",
            categoryName = "Potraviny", budgetId = "5", budgetName = "Jídlo", subscriptionId = "9",
            subscriptionName = "Netflix", tags = listOf("týden"), notes = "Poznámka", reconciled = false,
            hasAttachments = false, order = 0,
        )

    private fun template(type: TransactionType = TransactionType.WITHDRAWAL, amount: String? = "450") = TransactionTemplate(
        id = "t1", name = "Nákup", type = type, amount = amount?.let(::BigDecimal), currencyCode = "CZK",
        description = "Nákup Albert", assetAccountId = "1", assetAccountName = "Běžný účet",
        otherAccountId = "40", otherAccountName = "Albert", categoryName = "Potraviny", budgetId = "5",
        budgetName = "Jídlo", tags = listOf("týden"), notes = "Poznámka",
    )

    private fun emptyForm(type: TransactionType = TransactionType.WITHDRAWAL) =
        newEditorForm(type, LocalDate.of(2026, 12, 12), LocalTime.of(9, 30), 1)

    // ---- Instalments ----

    @Test
    fun `a template of an instalment keeps its loan, which next to another one is an error`() {
        val mortgage = AccountField(text = "Hypotéka", id = "8", type = "Mortgage", currency = czk)
        val filled = emptyForm().withTemplate(ResolvedTemplate(template(), asset = checking, other = mortgage), czk)
        assertEquals(mortgage, filled.splits.single().counterparty)
        assertEquals("8", filled.toDraft(OffsetDateTime.of(2026, 12, 12, 9, 30, 0, 0, ZoneOffset.UTC), czk).splits.single().destinationId)
        // Its own account is gone and the form has another loan there.
        val loan = AccountField(text = "Půjčka", id = "9", type = "Loan", currency = czk)
        val next = emptyForm().copy(asset = loan).withTemplate(ResolvedTemplate(template(), other = mortgage, missing = true), czk)
        assertEquals(loan, next.asset)
        assertEquals(mortgage, next.splits.single().counterparty, "not dropped silently")
        assertEquals(R.string.editor_error_liability_pair, next.validate(czk)[FieldKey(EditorField.COUNTERPARTY, 1)]?.res)
    }

    // ---- TransactionTemplate.of ----

    @Test
    fun `a withdrawal keeps its accounts, amount and details but not the subscription`() {
        val group = TransactionGroup("641", null, listOf(split(TransactionType.WITHDRAWAL, "1", "Běžný účet", "40", "Albert")))
        val t = requireNotNull(TransactionTemplate.of(group, "  Albert týdenní  ", "id"))
        assertEquals("Albert týdenní", t.name)
        assertEquals("1", t.assetAccountId)
        assertEquals("40", t.otherAccountId)
        assertEquals(0, BigDecimal("450").compareTo(t.amount))
        assertEquals(2, t.amount?.scale()) // not the API's 12 decimals
        assertEquals("Kč", t.currencySymbol)
        assertEquals("CZK", t.currencyCode)
        assertEquals("5", t.budgetId)
    }

    @Test
    fun `a deposit takes the destination as the own account and drops the budget`() {
        val group = TransactionGroup("1", null, listOf(split(TransactionType.DEPOSIT, "50", "Zaměstnavatel", "1", "Běžný účet")))
        val t = requireNotNull(TransactionTemplate.of(group, "", "id"))
        assertEquals("Nákup Albert", t.name) // a blank name falls back to the description
        assertEquals("1", t.assetAccountId)
        assertEquals("50", t.otherAccountId)
        assertNull(t.budgetId)
    }

    @Test
    fun `split transactions and other types cannot be templates`() {
        val s = split(TransactionType.WITHDRAWAL, "1", "Běžný účet", "40", "Albert")
        assertNull(TransactionTemplate.of(TransactionGroup("1", "Dva", listOf(s, s.copy(journalId = "12"))), "x", "id"))
        val opening = s.copy(type = TransactionType.OPENING_BALANCE)
        assertNull(TransactionTemplate.of(TransactionGroup("1", null, listOf(opening)), "x", "id"))
    }

    // ---- withTemplate ----

    @Test
    fun `fills a withdrawal and keeps date and time`() {
        val form = emptyForm().withTemplate(
            ResolvedTemplate(template(), asset = checking, other = albert, category = "Potraviny", budget = Suggestion("5", "Jídlo")),
            primaryCurrency = czk,
        )
        val first = form.splits.single()
        assertEquals(checking, form.asset)
        assertEquals(albert, first.counterparty)
        assertEquals("450", first.amount)
        assertEquals("Nákup Albert", first.description)
        assertEquals("Potraviny", first.category)
        assertEquals("5", first.budgetId)
        assertEquals(listOf("týden"), first.tags)
        assertEquals("Poznámka", first.notes)
        assertEquals(LocalDate.of(2026, 12, 12), form.date)
        assertEquals(LocalTime.of(9, 30), form.time)
    }

    @Test
    fun `a typed amount stays and an amount in another currency is not filled`() {
        val typed = emptyForm().let { f -> f.copy(splits = listOf(f.splits.first().copy(amount = "99"))) }
        assertEquals("99", typed.withTemplate(ResolvedTemplate(template(), asset = checking), czk).splits.first().amount)

        val euro = emptyForm().withTemplate(ResolvedTemplate(template(), asset = euroAccount), czk)
        assertEquals("", euro.splits.first().amount)
    }

    private fun EditorForm.first() = splits.first()

    private fun EditorForm.changed(change: (SplitForm) -> SplitForm) = copy(splits = splits.map(change))

    @Test
    fun `the next template replaces the amount of the previous one, not one the user typed`() {
        fun lunch(amount: String? = "145") = ResolvedTemplate(template(amount = amount).copy(description = "Oběd v menze"), asset = checking)
        val rent = emptyForm().withTemplate(ResolvedTemplate(template(amount = "15000").copy(description = "Nájem"), asset = checking), czk)
        assertEquals("15000" to "Nájem", rent.first().let { it.amount to it.description })
        assertEquals("145" to "Oběd v menze", rent.withTemplate(lunch(), czk).first().let { it.amount to it.description })
        // A template without an amount, or one in another currency, leaves the field empty, not with the rent.
        assertEquals("" to null, rent.withTemplate(lunch(amount = null), czk).first().let { it.amount to it.templateAmount })
        assertEquals("", rent.withTemplate(lunch().copy(asset = euroAccount), czk).first().amount)
        val typed = rent.changed { it.copy(amount = "15200", templateAmount = null) }
        assertEquals("15200", typed.withTemplate(lunch(), czk).first().amount)
    }

    @Test
    fun `the foreign amount of what was there before goes with the amount a template fills in`() {
        fun SplitForm.abroad() = copy(foreignAmount = "20", foreignCurrencyCode = "EUR", knownForeignCurrency = eur)
        fun EditorForm.amounts() = first().let { listOf(it.amount, it.foreignAmount, it.foreignCurrencyCode, it.knownForeignCurrency) }
        val rent = ResolvedTemplate(template(amount = "15000"), asset = checking)
        // "Lunch for 20 euros" as a sentence fills only the foreign amount.
        val sentence = emptyForm().changed { it.abroad() }
        assertEquals(listOf("15000", "", "", null), sentence.withTemplate(rent, czk).amounts())
        val second = emptyForm().withTemplate(ResolvedTemplate(template(), asset = checking), czk).changed { it.abroad() }
        assertEquals(listOf("15000", "", "", null), second.withTemplate(rent, czk).amounts())
        // Without an amount to fill, what the user entered stays whole.
        val typed = sentence.changed { it.copy(amount = "500") }
        assertEquals(listOf("500", "20", "EUR", eur), typed.withTemplate(rent, czk).amounts())
    }

    @Test
    fun `what a picked account has replaced does not come back after a template`() {
        val replaced = ReplacedAmount("450", "CZK", "11000", null, "450", "EUR", eur)
        val moved = emptyForm().changed { it.copy(amount = "450", replaced = replaced) }
        for (amount in listOf("450", null)) {
            assertNull(moved.withTemplate(ResolvedTemplate(template(amount = amount), asset = checking), czk).first().replaced)
        }
    }

    @Test
    fun `a missing own account keeps the preselected one`() {
        val preselected = emptyForm().copy(asset = savings)
        val form = preselected.withTemplate(ResolvedTemplate(template(), asset = null, missing = true), czk)
        assertEquals(savings, form.asset)
        assertEquals("450", form.splits.first().amount) // the preselected account is in CZK as well
    }

    @Test
    fun `a transfer fills the destination and no budget or counterparty`() {
        val form = emptyForm().withTemplate(
            ResolvedTemplate(template(TransactionType.TRANSFER), asset = checking, other = savings, budget = Suggestion("5", "Jídlo")),
            czk,
        )
        assertEquals(TransactionType.TRANSFER, form.type)
        assertEquals(savings, form.destination)
        assertTrue(form.splits.first().counterparty.isBlank)
        assertNull(form.splits.first().budgetId)
    }

    @Test
    fun `a split form is left alone`() {
        val base = emptyForm()
        val split = base.copy(splits = base.splits + base.splits.first().copy(key = 2))
        assertEquals(split, split.withTemplate(ResolvedTemplate(template(), asset = checking), czk))
    }

    // ---- Storage and intents ----

    @Test
    fun `the codec keeps templates per source and drops damaged entries`() {
        val sources = mapOf("https://a" to listOf(template()), "demo" to listOf(template(TransactionType.DEPOSIT, null)))
        assertEquals(sources, TemplateCodec.decode(TemplateCodec.encode(sources)))
        assertEquals(emptyMap<String, List<TransactionTemplate>>(), TemplateCodec.decode("{not json"))
        val damaged = """{"sources":{"x":[{"id":"1","name":"A","type":"withdrawal"},{"id":"2","name":"B","type":"reconciliation"},{"id":"","name":"C","type":"deposit"}]}}"""
        assertEquals(listOf("1"), TemplateCodec.decode(damaged)["x"]?.map { it.id })
    }

    @Test
    fun `a template id survives the launch intent`() {
        val request = LaunchRequest.NewTransaction(TransactionType.DEPOSIT, templateId = "abc")
        val (action, extras) = LaunchIntents.extrasOf(request)
        assertEquals(request, LaunchIntents.launchRequestOf(action) { extras[it] }?.request)
        val tooLong = extras + (LaunchIntents.EXTRA_TEMPLATE_ID to "x".repeat(200))
        assertNull((LaunchIntents.launchRequestOf(action) { tooLong[it] }?.request as LaunchRequest.NewTransaction).templateId)
    }
}
