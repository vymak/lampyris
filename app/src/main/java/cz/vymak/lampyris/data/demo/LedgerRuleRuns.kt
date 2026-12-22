package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate

/*
 * When rules run, like SearchRuleEngine of Firefly III v6.7.15: on a transaction that has just been saved ([runRules]), and
 * by hand on those of a period ([applyRule], [applyRuleGroup]), which can be tried first ([testRule], [testRuleGroup]).
 *
 * Every save goes through all the rules and an import saves hundreds of transactions, so a save must not need
 * [DemoLedger.index], which is built from the whole ledger. What rules change never starts rules again.
 */

/** The active rules of a group in their order. */
private fun DemoLedger.activeRulesOf(groupId: String): List<DemoRule> =
    rules.filter { it.groupId == groupId && it.active }
        .sortedWith(compareBy<DemoRule> { it.order }.thenBy { it.id.toLongOrNull() ?: 0L })

/** The conditions of [rule] over the ledger as it is now; good until it changes. Active flags are not checked. */
private class RuleMatcher(ledger: DemoLedger, private val rule: DemoRule, today: LocalDate, balances: BalanceBefore) {

    private val triggers = rule.triggers.filter { it.active }
        // All must hold: the ones that have to add up a balance come last.
        .let { active -> if (rule.strict) active.sortedBy { "_balance_" in it.type } else active }

    /** Read when they are needed: on most transactions the first condition of a rule fails. */
    private val conditions = triggers.map { lazy(LazyThreadSafetyMode.NONE) { ledger.conditionOf(it, today, balances) } }

    /** With [DemoRule.strict] all active triggers must match the same split, otherwise any of them. */
    fun matches(ref: DemoSplitRef): Boolean =
        if (rule.strict) conditions.all { it.value(ref) } else conditions.any { it.value(ref) }

    /** The matching ones of [refs]; a trigger with stop_processing ends the search once it found something. */
    fun matching(refs: List<DemoSplitRef>): List<DemoSplitRef> {
        if (rule.strict || triggers.none { it.stopProcessing }) return refs.filter(::matches)
        val found = HashSet<DemoSplitRef>()
        for ((i, trigger) in triggers.withIndex()) {
            val matches = refs.filter(conditions[i].value)
            found += matches
            if (trigger.stopProcessing && matches.isNotEmpty()) break
        }
        return refs.filter { it in found }
    }
}

// =================================================================================================================
// Test

/** Like the server's test, whatever the active flags of the rule and its group say. */
private fun DemoLedger.matchingSplits(rule: DemoRule, start: LocalDate, end: LocalDate, today: LocalDate): List<DemoSplitRef> =
    RuleMatcher(this, rule, today, indexedBalances()).matching(index.splitsIn(start, end))

/** The transactions with [splits], newest first, and of split ones only these: what the rule would touch. */
private fun DemoLedger.groupsOf(splits: Collection<DemoSplitRef>): List<TransactionGroup> {
    val journals = splits.mapTo(HashSet()) { it.split.journalId }
    return index.newestFirst.mapNotNull { group ->
        val found = group.splits.filter { it.journalId in journals }
        if (found.size == group.splits.size) group else group.copy(splits = found).takeIf { found.isNotEmpty() }
    }
}

internal fun DemoLedger.testRule(id: String, start: LocalDate, end: LocalDate, today: LocalDate): List<TransactionGroup> =
    groupsOf(matchingSplits(requireRule(id), start, end, today))

/** Union of the matches of the group's active rules (empty when it has none). */
internal fun DemoLedger.testRuleGroup(id: String, start: LocalDate, end: LocalDate, today: LocalDate): List<TransactionGroup> {
    requireRuleGroup(id)
    return groupsOf(activeRulesOf(id).flatMap { matchingSplits(it, start, end, today) })
}

// =================================================================================================================
// Acting

/**
 * Lets rules act on transactions and writes them straight to [DemoLedger.groups] by position. The caller drops the index
 * afterwards, and removes the [deleted] ones: until then they stay in the list, so that the positions hold.
 */
private class RuleRun(private val ledger: DemoLedger, private val today: LocalDate) {

    /** Ids of the transactions the rules have deleted. */
    val deleted = HashSet<String>()

    /** Balances at the end of today by account id, worked out on first use and then kept up to date. */
    private val balancesToday = HashMap<String, BigDecimal>()

    /** The balances right before a transaction that rules have asked for, by account id and moment. */
    private val balancesBefore = HashMap<Triple<String, Long, Long>, BigDecimal>()

    /** For the conditions of rules on one transaction: added up once, however many of them ask. */
    val balances = ledger.scannedBalances().let { scanned ->
        BalanceBefore { account, ref ->
            balancesBefore.getOrPut(Triple(account.id, ref.day, ref.second)) { scanned.of(account, ref) }
        }
    }

    /** Runs the active actions of [rule] on the splits [journalIds] of the group at [position]; true when that changed it. */
    fun act(rule: DemoRule, position: Int, journalIds: Collection<String>): Boolean {
        val before = ledger.groups[position]
        val actions = rule.actions.filter { it.active }
        for (journalId in journalIds) {
            for (action in actions) {
                val group = ledger.groups[position]
                val split = group.splits.firstOrNull { it.journalId == journalId } ?: break
                val result = ledger.perform(action, split, isSplitGroup = group.isSplit, today, ::balanceToday)
                if (result == ActionResult.Unchanged) continue
                val splits = if (result is ActionResult.Changed) {
                    group.splits.map { if (it === split) result.split else it }
                } else {
                    group.splits.filter { it !== split }.mapIndexed { i, left -> if (left.order == i) left else left.copy(order = i) }
                }
                if (splits.isEmpty()) {
                    delete(position)
                    return true
                }
                put(position, group.copy(splits = splits))
                if (action.stopProcessing || result == ActionResult.Deleted) break
            }
        }
        unify(position, before)
        val after = ledger.groups[position]
        if (after == before) return false
        ledger.stamp(before, after)
        return true
    }

    /**
     * After every rule the server gives all splits of a transaction the own account of the first one, or it could not be
     * edited any more. When the new account does not suit all of them (its currency), every split keeps its accounts.
     */
    private fun unify(position: Int, before: TransactionGroup) {
        val group = ledger.groups[position]
        val old = before.splits.associateBy { it.journalId }
        if (!group.isSplit || group.splits.all { it.hasAccountsOf(old.getValue(it.journalId)) }) return
        val unified = group.splits.map { it.withSharedAccountsOf(group.first) }
        val splits = if (unified.all { ledger.isSound(it) }) {
            unified
        } else {
            group.splits.map { it.withAccountsOf(old.getValue(it.journalId)) }
        }
        put(position, group.copy(splits = splits))
    }

    private fun put(position: Int, group: TransactionGroup) {
        val previous = ledger.groups[position]
        ledger.groups[position] = group
        val sameBalances = previous.splits.size == group.splits.size &&
            previous.splits.indices.all { previous.splits[it].booksLike(group.splits[it]) }
        if (sameBalances) return
        balancesBefore.clear()
        if (balancesToday.isEmpty()) return
        previous.splits.forEach { book(it, back = true) }
        group.splits.forEach { book(it, back = false) }
    }

    private fun delete(position: Int) {
        val group = ledger.groups[position]
        balancesBefore.clear()
        if (balancesToday.isNotEmpty()) group.splits.forEach { book(it, back = true) }
        deleted += group.id
    }

    private fun book(split: TransactionSplit, back: Boolean) {
        if (split.date.toLocalDate().isAfter(today)) return
        for (id in setOfNotNull(split.sourceId, split.destinationId)) {
            val balance = balancesToday[id] ?: continue
            val change = ledger.changeOn(ledger.findAccount(id) ?: continue, split)
            balancesToday[id] = if (back) balance - change else balance + change
        }
    }

    private fun balanceToday(account: DemoAccount): BigDecimal = balancesToday.getOrPut(account.id) {
        balanceBeforeHistory(account, today) + ledger.changesOn(account, without = deleted) { !it.date.toLocalDate().isAfter(today) }
    }
}

/** Both do the same to every balance on every day: a rule that only sets a category changes none. */
private fun TransactionSplit.booksLike(other: TransactionSplit): Boolean =
    amount == other.amount && foreignAmount == other.foreignAmount && currency.code == other.currency.code &&
        date == other.date && hasAccountsOf(other)

private fun TransactionSplit.hasAccountsOf(other: TransactionSplit): Boolean =
    sourceId == other.sourceId && destinationId == other.destinationId

private fun TransactionSplit.withSourceOf(other: TransactionSplit): TransactionSplit =
    copy(sourceId = other.sourceId, sourceName = other.sourceName, sourceType = other.sourceType)

private fun TransactionSplit.withDestinationOf(other: TransactionSplit): TransactionSplit =
    copy(destinationId = other.destinationId, destinationName = other.destinationName, destinationType = other.destinationType)

private fun TransactionSplit.withAccountsOf(other: TransactionSplit): TransactionSplit = withSourceOf(other).withDestinationOf(other)

/** The splits of a withdrawal share the source, those of a deposit the destination and those of a transfer both. */
private fun TransactionSplit.withSharedAccountsOf(other: TransactionSplit): TransactionSplit = when (type) {
    TransactionType.WITHDRAWAL -> withSourceOf(other)
    TransactionType.DEPOSIT -> withDestinationOf(other)
    TransactionType.TRANSFER -> withAccountsOf(other)
    else -> this
}

// =================================================================================================================
// On a saved transaction

/** [DemoLedger.createGroup] and the rules for new transactions; null when one of them has deleted it again. */
internal fun DemoLedger.storeTransaction(draft: TransactionDraft, today: LocalDate): TransactionGroup? {
    val group = createGroup(draft)
    return if (draft.applyRules) runRules(group.id, RuleTriggerMoment.STORE, today) else group
}

/** [DemoLedger.updateGroup] and the rules for edited transactions; null when one of them has deleted it. */
internal fun DemoLedger.changeTransaction(id: String, draft: TransactionDraft, today: LocalDate): TransactionGroup? {
    val group = updateGroup(id, draft)
    return if (draft.applyRules) runRules(group.id, RuleTriggerMoment.UPDATE, today) else group
}

/**
 * Runs the active rules of [moment] on the transaction [groupId] that has just been stored, split by split and group of
 * rules by group of rules; every rule sees what the earlier ones have done. A rule with stop_processing that matches ends
 * its own group only, also when it changed nothing. Returns what the rules have made of the transaction, null when it is
 * deleted.
 *
 * Should it ever throw, it has taken back what rules did to piggy banks; the caller decides about the transaction.
 */
internal fun DemoLedger.runRules(groupId: String, moment: RuleTriggerMoment, today: LocalDate): TransactionGroup? {
    val position = groups.indexOfLast { it.id == groupId } // a new one is the last
    if (position < 0) return null
    val ruleSets = ruleGroups.filter { it.active }.sortedBy { it.order }
        .map { group -> activeRulesOf(group.id).filter { it.moment == moment } }
    val piggyBanksBefore = piggyBanks.toList()
    val eventsBefore = piggyEvents.toSet()
    val run = RuleRun(this, today)
    try {
        for (journalId in groups[position].splits.map { it.journalId }) {
            for (rules in ruleSets) runOnSplit(rules, position, journalId, run, today)
        }
    } catch (e: Exception) {
        piggyBanks.clear()
        piggyBanks += piggyBanksBefore
        piggyEvents.clear()
        piggyEvents += eventsBefore
        throw e
    } finally {
        invalidate()
    }
    if (groupId in run.deleted) {
        removeGroups(run.deleted)
        return null
    }
    return groups[position]
}

private fun DemoLedger.runOnSplit(rules: List<DemoRule>, position: Int, journalId: String, run: RuleRun, today: LocalDate) {
    for (rule in rules) {
        val group = groups[position]
        if (group.id in run.deleted) return
        val split = group.splits.firstOrNull { it.journalId == journalId } ?: return // deleted by a rule
        if (!RuleMatcher(this, rule, today, run.balances).matches(refOf(group, split))) continue
        run.act(rule, position, listOf(journalId))
        if (rule.stopProcessing) return
    }
}

private fun refOf(group: TransactionGroup, split: TransactionSplit) = DemoSplitRef(group, split, split.date.toLocalDate().toEpochDay())

// =================================================================================================================
// By hand on a period

/** Runs the rule's active actions on its matches. An inactive rule does nothing (like the server). */
internal fun DemoLedger.applyRule(id: String, start: LocalDate, end: LocalDate, today: LocalDate) {
    val rule = requireRule(id)
    if (rule.active) applyRules(listOf(rule), start, end, today)
}

/** Runs the group's active rules one after another (stop_processing is ignored, as by the server's trigger). */
internal fun DemoLedger.applyRuleGroup(id: String, start: LocalDate, end: LocalDate, today: LocalDate) {
    requireRuleGroup(id)
    applyRules(activeRulesOf(id), start, end, today)
}

/**
 * Every rule goes through the splits of the period as the earlier rules have left them. They are read once and only the
 * changed ones are read again: neither the index nor a search through all transactions for each change.
 */
private fun DemoLedger.applyRules(rules: List<DemoRule>, start: LocalDate, end: LocalDate, today: LocalDate) {
    var refs = index.splitsIn(start, end)
    var positions = positionsOfGroups()
    for (rule in rules) {
        // All matches first, then the actions: what the rule does to one transaction must not decide about the next.
        val matches = RuleMatcher(this, rule, today, indexedBalances()).matching(refs)
        if (matches.isEmpty()) continue
        val run = RuleRun(this, today)
        val changed = HashSet<String>()
        for ((groupId, matched) in matches.groupBy { it.group.id }) {
            if (run.act(rule, positions.getValue(groupId), matched.map { it.split.journalId })) changed += groupId
        }
        invalidate() // also for a piggy bank that has changed without its transactions
        if (changed.isEmpty()) continue
        if (run.deleted.isNotEmpty()) {
            removeGroups(run.deleted)
            positions = positionsOfGroups()
        }
        refs = refs.mapNotNull { ref ->
            if (ref.group.id !in changed) return@mapNotNull ref
            val group = positions[ref.group.id]?.let { groups[it] }
            val split = group?.splits?.firstOrNull { it.journalId == ref.split.journalId } ?: return@mapNotNull null
            refOf(group, split).takeIf { split.date.toLocalDate() in start..end }
        }.sortedWith(DemoIndex.OLDEST_FIRST_SPLITS)
    }
}

private fun DemoLedger.positionsOfGroups(): Map<String, Int> {
    val positions = HashMap<String, Int>(groups.size * 2)
    groups.forEachIndexed { position, group -> positions[group.id] = position }
    return positions
}
