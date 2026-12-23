package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.data.local.TestPhone
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Bulk edits started from a search also change the splits the search left out; a part can be told from a whole by its title. */
/** A search lists only the splits it has found: a bulk edit from there must not touch the others. */
class BulkEditPartsTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }

    private suspend fun bulk(shown: List<TransactionGroup>, kind: BulkKind, input: BulkEditController.() -> Unit) = coroutineScope {
        val editor = BulkEditController(phone.repository as FireflyRepository, this) {}
        editor.open(kind, shown, partsOnly = true)
        editor.input()
        editor.run()
        editor.state.first { it?.phase is BulkPhase.Result }
    }

    /** Three purchases with a part in Drogerie, as somebody has after a year of splitting them. */
    private suspend fun purchases(): List<String> {
        phone.repository.create("CZK")
        val bank = phone.account("Banka", opening = "10000")
        val whole = phone.repository.createTransaction(phone.expense(phone.split(bank, "50", "Mýdlo").copy(categoryName = "Drogerie")))
        return listOf(whole.id) + List(2) {
            phone.repository.createTransaction(
                phone.expense(
                    phone.split(bank, "800", "Jídlo").copy(categoryName = "Potraviny"),
                    phone.split(bank, "200", "Prášek").copy(categoryName = "Drogerie"),
                ),
            ).id
        }
    }

    /** The common way: find a category, select all, set another one. */
    @Test
    fun `moving a searched category leaves the others alone`() = runBlocking<Unit> {
        val ids = purchases()
        val shown = phone.repository.searchTransactions("category_is:Drogerie", 1).items
        assertEquals(listOf("50", "200", "200").sorted(), shown.map { it.totalAmount.stripTrailingZeros().toPlainString() }.sorted())
        bulk(shown, BulkKind.CATEGORY) { onCategoryChange("Domácnost") }
        assertEquals(
            listOf(listOf("Domácnost"), listOf("Potraviny", "Domácnost"), listOf("Potraviny", "Domácnost")),
            ids.map { id -> phone.repository.transaction(id).splits.map { it.categoryName } },
        )
    }

    @Test
    fun `tags and budgets go only to the parts that are listed`() = runBlocking<Unit> {
        val ids = purchases()
        val budget = phone.management.createBudget(BudgetDraft(name = "Domácnost"))
        val shown = phone.repository.searchTransactions("category_is:Drogerie", 1).items
        bulk(shown, BulkKind.ADD_TAGS) { onTagInputChange("úklid,") }
        bulk(shown, BulkKind.BUDGET) { onBudgetChange(Suggestion(budget.id, budget.name)) }
        val splits = ids.flatMap { phone.repository.transaction(it).splits }
        assertEquals(setOf("Mýdlo", "Prášek"), splits.filter { it.tags == listOf("úklid") }.map { it.description }.toSet())
        assertEquals(setOf("Mýdlo", "Prášek"), splits.filter { it.budgetId == budget.id }.map { it.description }.toSet())
        bulk(shown.map { phone.repository.transaction(it.id) }, BulkKind.REMOVE_TAGS) { onRemovedTagToggle("úklid") }
        assertTrue(ids.flatMap { phone.repository.transaction(it).splits }.all { it.tags.isEmpty() })
    }

    /** From the plain list, where a page may only not have all splits yet, the change is for the whole transaction. */
    @Test
    fun `without a search every split changes`() = runBlocking<Unit> {
        val ids = purchases()
        val listed = phone.repository.searchTransactions("category_is:Drogerie", 1).items
        val state = BulkEditState(BulkKind.CATEGORY, listed, categoryText = "Domácnost")
        assertEquals(null, state.change?.journalIds)
        assertEquals(false, state.hasParts)
        assertEquals(listed.flatMap { it.splits }.map { it.journalId }.toSet(), state.copy(partsOnly = true).change?.journalIds)
        assertEquals(true, state.copy(partsOnly = true).hasParts)
        assertEquals(3, ids.size)
    }

    /** A part keeps the title of its transaction, a whole one with one split has none: only those need to be read again. */
    @Test
    fun `a part is told by the title it keeps`() = runBlocking<Unit> {
        val ids = purchases()
        val shown = phone.repository.searchTransactions("category_is:Drogerie", 1).items
        assertEquals(mapOf(ids[0] to true, ids[1] to false, ids[2] to false), shown.associate { it.id to it.title.isNullOrBlank() })
        assertEquals(3, budgetApplicableCount(shown))
    }
}
