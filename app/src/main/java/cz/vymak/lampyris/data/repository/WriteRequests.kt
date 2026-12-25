package cz.vymak.lampyris.data.repository

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.api.dto.PiggyBankAccountUpdate
import cz.vymak.lampyris.data.api.dto.PiggyBankUpdateRequest
import cz.vymak.lampyris.data.api.dto.TransactionSplitWrite
import cz.vymak.lampyris.data.api.dto.TransactionWriteRequest
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.SplitPatch
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.SplitDraft
import cz.vymak.lampyris.domain.model.TransactionDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal

/**
 * Builds request bodies of write calls from domain input. Simple input problems are reported as
 * [FireflyException.Validation] (with API-style field keys, so the UI labels them) before anything is sent.
 */
internal object WriteRequests {

    /**
     * POST transactions. `error_if_duplicate_hash` is false (the server default): with true, a second identical
     * transaction (same second, amount, description and accounts) would be rejected as a duplicate.
     */
    fun createTransaction(draft: TransactionDraft): TransactionWriteRequest {
        // The correction of a reconciliation is created between the account and its reconciliation account.
        val type = (if (draft.type == TransactionType.RECONCILIATION) "reconciliation" else writeType(draft.type))
            ?: throw validation("transactions.0.type", AppTexts.string(R.string.data_tx_type_not_creatable))
        return transactionRequest(draft, type, update = false)
    }

    /**
     * PUT transactions/{id}. Every split the editor keeps must be in [draft] (with its journal id): the server
     * deletes splits that are not listed. Empty optional values are sent as "" / [] so the server clears them
     * (null would be omitted and keep the stored value). A missing foreign amount is sent as exactly "0"
     * (see [clearingCurrency] for its currency): JournalUpdateService::updateForeignAmount clears the foreign
     * amount and currency of both legs only for the string "0" ("" becomes null and keeps them). The currency of the
     * amount is sent only for a split that moves to an own account in another one: the server would keep the old one, but
     * sent with every split it would change those stored in another currency than the first. The budget is sent as "" for
     * every type but withdrawals, so a former withdrawal loses its budget. The link to a subscription is sent only when it
     * has changed: a deleted subscription stays in its payments, but the server refuses it in a request, and with it the
     * whole edit. For system types (reconciliation, opening
     * balance, liability credit) the type and the currency are omitted, so the server keeps the stored ones.
     */
    fun updateTransaction(draft: TransactionDraft): TransactionWriteRequest =
        transactionRequest(draft, writeType(draft.type), update = true)

    /**
     * PUT transactions/{id} of a bulk edit: only the changed fields of [group], the FULL stored group. The server
     * touches only the keys that are present, so amounts, dates and accounts stay; but it DELETES every split of a
     * split group that is not listed, so unchanged splits are listed too (with just their journal id), and it
     * requires a title when more than one split is sent. Rules are not run (one could undo the edit); webhooks fire as
     * for any edit.
     */
    fun patchTransaction(group: TransactionGroup, patches: List<SplitPatch>): TransactionWriteRequest {
        val byJournal = patches.associateBy { it.journalId }
        val groupTitle = if (group.splits.size > 1) {
            (sequenceOf(group.title) + group.splits.asSequence().map { it.description })
                .firstNotNullOfOrNull { it?.trim().nonBlank() }
                ?: throw validation("group_title", AppTexts.string(R.string.data_tx_split_title_required))
        } else {
            null
        }
        return TransactionWriteRequest(
            applyRules = false,
            fireWebhooks = true,
            groupTitle = groupTitle,
            transactions = group.splits.map { split ->
                // Without the id the server could not tell the splits apart (and would delete the unlisted one).
                if (split.journalId.isBlank()) {
                    throw FireflyException.Server(0, "Transaction ${group.id} has a split without a journal id")
                }
                val patch = byJournal[split.journalId]
                TransactionSplitWrite(
                    transactionJournalId = split.journalId,
                    categoryName = patch?.categoryName,
                    budgetId = patch?.budgetId,
                    tags = patch?.tags,
                    // Sent together with it, the server refuses a new amount, currency or account of a reconciled split.
                    reconciled = patch?.reconciled,
                )
            },
        )
    }

    /** Lowercase write type of the three user types; null for system types the app does not write. */
    fun writeType(type: TransactionType): String? = when (type) {
        TransactionType.WITHDRAWAL -> "withdrawal"
        TransactionType.DEPOSIT -> "deposit"
        TransactionType.TRANSFER -> "transfer"
        TransactionType.RECONCILIATION,
        TransactionType.OPENING_BALANCE,
        TransactionType.LIABILITY_CREDIT,
        TransactionType.OTHER,
        -> null
    }

    private fun transactionRequest(draft: TransactionDraft, type: String?, update: Boolean): TransactionWriteRequest {
        if (draft.splits.isEmpty()) {
            throw validation("transactions", AppTexts.string(R.string.data_tx_no_splits))
        }
        draft.splits.forEachIndexed { index, split ->
            if (split.amount.signum() <= 0) {
                throw validation("transactions.$index.amount", AppTexts.string(R.string.data_amount_positive))
            }
        }
        val isWithdrawal = draft.type == TransactionType.WITHDRAWAL
        val groupTitle = if (draft.splits.size > 1) {
            // Required (non-blank) by the server whenever more than one split is sent, also on PUT ("" would become
            // null there and fail): fall back to the first non-blank split description.
            draft.groupTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: draft.splits.firstNotNullOfOrNull { split -> split.description.trim().takeIf { it.isNotEmpty() } }
                ?: throw validation("group_title", AppTexts.string(R.string.data_tx_split_title_required))
        } else {
            draft.groupTitle?.trim()?.takeIf { it.isNotEmpty() }
        }
        return TransactionWriteRequest(
            errorIfDuplicateHash = if (update) null else false,
            applyRules = draft.applyRules,
            fireWebhooks = draft.fireWebhooks,
            groupTitle = groupTitle,
            // order = form position (also on PUT): without it every split stores order 0 and the server lists them
            // newest journal first, so "the first split" of the answer would not be the first one the user typed.
            transactions = draft.splits.mapIndexed { index, split -> split.toWrite(type, isWithdrawal, update, index) },
        )
    }

    private fun SplitDraft.toWrite(
        type: String?,
        isWithdrawal: Boolean,
        update: Boolean,
        order: Int,
    ): TransactionSplitWrite {
        val clear = if (update) "" else null
        val source = sourceId.nonBlank()
        val destination = destinationId.nonBlank()
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        // System types (type == null) keep the currency they have.
        val currency = if (update && type != null) newCurrency() else null
        val subscription = subscriptionId.nonBlank()?.takeIf { isWithdrawal }
        val foreign = foreignAmount?.takeIf {
            // None in the currency the split itself gets.
            it.signum() > 0 && !foreignCurrencyCode.isNullOrBlank() && !foreignCurrencyCode?.trim().equals(currency, ignoreCase = true)
        }
        return TransactionSplitWrite(
            transactionJournalId = if (update) journalId.nonBlank() else null,
            type = type,
            // A day alone is midnight of the server. A device clock running ahead would put a "now" transaction in the
            // server's future (missing from balances).
            date = if (dateOnly) {
                date.toLocalDate().toString()
            } else {
                cz.vymak.lampyris.data.api.ServerClock.clampNearFuture(date).toApiDateTime()
            },
            amount = amount.toPlainString(),
            currencyCode = currency,
            description = description,
            sourceId = source,
            // An omitted account keeps the stored one; "" makes it the cash account, as an omitted one does on create.
            sourceName = if (source == null) sourceName.nonBlank() ?: clear.takeIf { sourceName != null } else null,
            destinationId = destination,
            destinationName = if (destination == null) {
                destinationName.nonBlank() ?: clear.takeIf { destinationName != null }
            } else {
                null
            },
            categoryName = categoryName?.trim().nonBlank() ?: clear,
            // A budget is only stored for withdrawals. On PUT the server touches the budget only when budget_id is
            // present (and removes it by itself only for transfers), so other types send "" to drop a stale budget.
            budgetId = budgetId.nonBlank()?.takeIf { isWithdrawal } ?: clear,
            // bill_id = subscription link (subscription_id is ignored on input by v6.7.15); withdrawals only.
            billId = if (subscription == null) clear else subscription.takeUnless { update && it == storedSubscriptionId },
            tags = if (cleanTags.isNotEmpty() || update) cleanTags else null,
            notes = notes.nonBlank() ?: clear,
            // Create: omitted = none. Update: exactly "0" clears a stored foreign amount (see updateTransaction).
            foreignAmount = foreign?.toPlainString() ?: if (update) CLEAR_FOREIGN_AMOUNT else null,
            foreignCurrencyCode = if (foreign != null) foreignCurrencyCode?.trim() else clearingCurrency(currency),
            externalId = externalId.nonBlank(),
            reconciled = true.takeIf { !update && reconciled },
            order = order,
        )
    }

    /** The currency a stored split gets with its new own account ([SplitDraft.movedFrom]); null when it keeps the stored one. */
    private fun SplitDraft.newCurrency(): String? = if (movedFrom == null) null else currencyCode?.trim().nonBlank()

    /**
     * The foreign currency to send with [CLEAR_FOREIGN_AMOUNT] when the split changes to [currency] (nearly always none).
     * The server compares the foreign currency with the new one before it clears anything, and without a code it takes the
     * stored one: 625 CZK (25 EUR) changed to 25 EUR would keep its foreign 25 EUR. With another currency beside it (the
     * former one) the "0" clears it.
     */
    private fun SplitDraft.clearingCurrency(currency: String?): String? {
        val before = movedFrom ?: return null
        if (currency == null || !before.foreignCurrencyCode.equals(currency, ignoreCase = true)) return null
        return before.currencyCode.takeUnless { it.equals(currency, ignoreCase = true) }
    }

    enum class PiggyRetry { APPLY, ALREADY_APPLIED }

    /**
     * Compares the fresh amount of [accountId] in [piggyBank] with the amount the user started from
     * ([expectedCurrent], null = no check): unchanged = APPLY; already [expectedCurrent] + [delta] after an attempt whose
     * answer was lost ([lost]) = that attempt was stored (ALREADY_APPLIED); anything else = changed meanwhile, rejected.
     * Without such an attempt the same amount was added elsewhere, as people save the same amounts regularly.
     */
    fun piggyBankRetryCheck(
        piggyBank: PiggyBank,
        accountId: String,
        delta: BigDecimal,
        expectedCurrent: BigDecimal?,
        lost: List<BigDecimal> = emptyList(),
    ): PiggyRetry {
        if (expectedCurrent == null || delta.signum() == 0) return PiggyRetry.APPLY
        val index = piggyBank.accounts.indexOfFirst { it.accountId == accountId }
        if (index < 0) return PiggyRetry.APPLY // piggyBankAmount reports the missing link
        val fresh = piggyBank.accounts[index].currentAmount
        return when {
            fresh.compareTo(expectedCurrent) == 0 -> PiggyRetry.APPLY
            lost.any { it.compareTo(delta) == 0 } && fresh.compareTo(expectedCurrent + delta) == 0 -> PiggyRetry.ALREADY_APPLIED
            else -> throw validation(
                "accounts.$index.current_amount",
                AppTexts.string(R.string.data_piggy_amount_changed),
            )
        }
    }

    /**
     * PUT piggy-banks/{id} body that adds [delta] (negative = removes) on [accountId]. The server expects the NEW
     * ABSOLUTE amount of that account and every other linked account listed (without an amount, so it keeps its
     * own); an omitted account would be detached and lose its money.
     */
    fun piggyBankAmount(piggyBank: PiggyBank, accountId: String, delta: BigDecimal): PiggyBankUpdateRequest {
        val index = piggyBank.accounts.indexOfFirst { it.accountId == accountId }
        if (index < 0) {
            throw validation("accounts", AppTexts.string(R.string.data_piggy_account_not_linked))
        }
        val field = "accounts.$index.current_amount"
        val decimals = piggyBank.currency.decimals
        val newAmount = (piggyBank.accounts[index].currentAmount + delta).scaledTo(decimals)
        if (newAmount.signum() < 0) {
            throw validation(field, AppTexts.string(R.string.data_piggy_remove_too_much))
        }
        val target = piggyBank.targetAmount
        if (target != null && delta.signum() > 0 && (piggyBank.currentAmount + delta) > target) {
            throw validation(field, AppTexts.string(R.string.data_piggy_over_target))
        }
        return PiggyBankUpdateRequest(
            accounts = piggyBank.accounts.mapIndexed { i, account ->
                PiggyBankAccountUpdate(
                    accountId = account.accountId,
                    currentAmount = if (i == index) newAmount.toPlainString() else null,
                )
            },
        )
    }

    /** The only foreign_amount value that makes v6.7.15 remove a stored foreign amount on PUT (strict '0' === check). */
    private const val CLEAR_FOREIGN_AMOUNT = "0"

    private fun String?.nonBlank(): String? = this?.takeIf { it.isNotBlank() }

    private fun validation(field: String, message: String): FireflyException.Validation =
        FireflyException.Validation(message, mapOf(field to listOf(message)))
}
