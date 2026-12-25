package cz.vymak.lampyris.statements

import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.ai.AiRepository
import cz.vymak.lampyris.domain.ai.RuleCandidate
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionListType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.mergePage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The result of writing one row: the stored transaction or the error. */
class RowResult(val group: TransactionGroup?, val error: FireflyException?)

/** The AI's answer for a row, with the budget's id. */
class AiChoice(val category: String?, val budget: Suggestion?)

/** What the statement import reads from and writes to Firefly III (or the demo). */
internal class ImportData(
    private val repository: FireflyRepository,
    private val management: ManagementRepository,
    private val ai: AiRepository,
) {

    /** The transactions of [account] around the period of [statement], for the duplicate checks. */
    suspend fun stored(account: Account, statement: ParsedStatement): List<TransactionGroup> {
        val (from, to) = ImportPlan.existingRange(statement.start, statement.end)
        return pages(MAX_EXISTING_PAGES) { repository.accountTransactions(account.id, it, from, to) }
    }

    /** Everything [ImportPlan.plan] needs for [account] and the period of [statement]. */
    suspend fun context(account: Account, ownAccounts: List<Account>, statement: ParsedStatement): ImportContext =
        coroutineScope {
            val existing = async { stored(account, statement) }
            val history = async {
                val since = statement.end.minusDays(HISTORY_DAYS)
                pages(MAX_HISTORY_PAGES) { repository.transactions(it, TransactionListType.ALL, since, statement.end) }
            }
            // Suggestions only: without rules the import still works.
            val rules = async {
                try {
                    // The rules of a switched-off group do not run on the stored transaction either.
                    val activeGroups = management.ruleGroups().filter { it.active }.mapTo(HashSet()) { it.id }
                    management.rules().filter { it.groupId in activeGroups }
                } catch (_: FireflyException) {
                    emptyList()
                }
            }
            val budgets = async { repository.autocompleteBudgets("") }
            val liabilities = async { repository.accounts(AccountListType.LIABILITIES) }
            ImportContext(
                account = account,
                ownAccounts = ownAccounts,
                liabilities = liabilities.await(),
                existing = existing.await(),
                history = history.await(),
                rules = rules.await(),
                budgets = budgets.await(),
            )
        }

    private suspend fun pages(max: Int, load: suspend (Int) -> Page<TransactionGroup>): List<TransactionGroup> {
        var items = emptyList<TransactionGroup>()
        for (number in 1..max) {
            val page = load(number)
            items = items.mergePage(page.items)
            if (page.items.isEmpty() || !page.hasMore) break
        }
        return items
    }

    /** Creates the transaction of [row]. Nothing is retried: an answer that got lost may still have been stored. */
    suspend fun write(row: ImportRow, account: Account): RowResult = try {
        RowResult(repository.createTransaction(row.draft(account)), null)
    } catch (e: FireflyException) {
        RowResult(null, e)
    }

    /**
     * Asks the AI for the rows that need a category or a budget, in batches; [onChoices] gets each batch's answers by
     * the given ids. Throws [cz.vymak.lampyris.domain.ai.AiException] or [FireflyException].
     */
    suspend fun <K> chooseCategories(rows: List<Pair<K, ImportRow>>, onChoices: (Map<K, AiChoice>) -> Unit) {
        val categories = repository.autocompleteCategories("").map { it.name }
        val budgets = repository.autocompleteBudgets("").filter { it.id != null }
        for (batch in rows.filter { it.second.needsCategory }.chunked(AiRepository.MAX_CATEGORY_ROWS)) {
            val answers = ai.suggestCategories(
                transactions = batch.mapIndexed { i, (_, row) ->
                    RuleCandidate(
                        id = i.toString(),
                        description = row.description,
                        counterparty = row.counterparty.takeIf { it != row.description },
                        amount = row.row.amount,
                        type = if (row.type == TransactionType.WITHDRAWAL) "withdrawal" else "deposit",
                    )
                },
                categories = categories,
                budgets = budgets.map { it.name },
            )
            onChoices(
                answers.associate { answer ->
                    batch[answer.id.toInt()].first to
                        AiChoice(answer.category, budgets.firstOrNull { it.name == answer.budget })
                },
            )
        }
    }

    private companion object {
        /** History for the suggestions: this many days before the statement's end. */
        const val HISTORY_DAYS = 365L
        const val MAX_HISTORY_PAGES = 10

        /** Safety stop for the duplicate check of one account. */
        const val MAX_EXISTING_PAGES = 100
    }
}
