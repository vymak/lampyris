package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkItemResult
import cz.vymak.lampyris.domain.BulkPlan
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SplitPatch
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.planBulkChange
import cz.vymak.lampyris.i18n.AppTexts

/*
 * Bulk edits in the demo (the remote repository does one PUT or DELETE per group). Like the server, a missing category
 * or tag is created by name, an unknown budget is a validation error, budgets are set on withdrawal splits only and no
 * rules run.
 */

internal fun DemoLedger.bulkUpdate(id: String, change: BulkChange): BulkItemResult {
    val group = transaction(id)
    val patches = when (val plan = planBulkChange(group, change)) {
        BulkPlan.Unchanged -> return BulkItemResult(id, BulkStatus.UNCHANGED)
        is BulkPlan.Skipped -> return BulkItemResult(id, BulkStatus.SKIPPED, reason = plan.reason)
        is BulkPlan.Change -> plan.patches.associateBy { it.journalId }
    }
    replaceGroup(group.copy(splits = group.splits.map { split -> patches[split.journalId]?.let { patched(split, it) } ?: split }))
    return BulkItemResult(id, BulkStatus.DONE)
}

private fun DemoLedger.patched(split: TransactionSplit, patch: SplitPatch): TransactionSplit {
    var result = split
    patch.categoryName?.let { name ->
        val category = if (name.isEmpty()) null else categoryNamed(name)
        result = result.copy(categoryId = category?.id, categoryName = category?.name)
    }
    patch.budgetId?.let { budgetId ->
        val budget = if (budgetId.isEmpty()) {
            null
        } else {
            findBudget(budgetId)
                ?: throw validation("transactions.0.budget_id", AppTexts.string(R.string.demo_budget_not_found, budgetId))
        }
        result = result.copy(budgetId = budget?.id, budgetName = budget?.name)
    }
    patch.reconciled?.let { result = result.copy(reconciled = it) }
    patch.tags?.let { tags -> result = result.copy(tags = tags.map { tagNamed(it).name }) }
    return result
}

internal fun DemoLedger.bulkDelete(id: String): BulkItemResult = try {
    deleteGroup(id)
    BulkItemResult(id, BulkStatus.DONE)
} catch (_: FireflyException.NotFound) {
    BulkItemResult(id, BulkStatus.SKIPPED, reason = BulkSkipReason.ALREADY_DELETED)
}
