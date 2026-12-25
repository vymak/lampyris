package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.repository.withoutTrailingZeros
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.matching.ruleAmountBounds
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountDraft
import cz.vymak.lampyris.domain.model.AccountRole
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.AutoBudgetType
import cz.vymak.lampyris.domain.model.Budget
import cz.vymak.lampyris.domain.model.BudgetDraft
import cz.vymak.lampyris.domain.model.BudgetLimit
import cz.vymak.lampyris.domain.model.Category
import cz.vymak.lampyris.domain.model.CategoryDraft
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.InterestPeriod
import cz.vymak.lampyris.domain.model.LiabilityDirection
import cz.vymak.lampyris.domain.model.LiabilityType
import cz.vymak.lampyris.domain.model.ObjectGroup
import cz.vymak.lampyris.domain.model.ObjectGroupMembers
import cz.vymak.lampyris.domain.model.Page
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.PiggyBankDraft
import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.SubscriptionDraft
import cz.vymak.lampyris.domain.model.Tag
import cz.vymak.lampyris.domain.model.TagDraft
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate

/*
 * Create/edit/delete of everything except transactions and rules/recurrences, on the demo ledger. Validation mirrors
 * Firefly III v6.7.15 (docs/API_MANAGEMENT_NOTES.md): the same field keys in FireflyException.Validation, messages
 * in the UI language, and the same side effects (renames update rules, deleting an account deletes its transactions, ...).
 * Every function validates first and changes the ledger only when everything is valid.
 */

internal val MSG_NAME_TAKEN: String get() = AppTexts.string(R.string.demo_name_taken)

private val BIC_PATTERN = Regex("^[A-Za-z]{6}[0-9A-Za-z]{2}([0-9A-Za-z]{3})?$")

/** Trimmed text or null when blank. */
internal fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** The day a seeded account's opening balance is reported at (the day before the generated history). */
internal fun DemoLedger.seededOpeningDate(): LocalDate = historyStart.minusDays(1)

/** Applies an object group title from a draft: null = keep [current], "" = no group, else find or create. */
internal fun DemoLedger.resolveObjectGroup(title: String?, current: String?): String? = when {
    title == null -> current
    title.isBlank() -> null
    else -> objectGroupNamed(title).id
}

private fun DemoLedger.Errors.checkNotes(notes: String?, max: Int, field: String = "notes") {
    if (notes != null && notes.length > max) add(field, AppTexts.string(R.string.demo_notes_too_long, max))
}

private fun DemoLedger.Errors.checkName(name: String, max: Int, field: String, missing: String) {
    if (name.isEmpty()) add(field, missing) else if (name.length > max) add(field, AppTexts.string(R.string.demo_name_too_long, max))
}

// =================================================================================================================
// Accounts

/** The account family whose names must be unique (all liabilities share one). */
private fun sameFamily(a: AccountType, b: AccountType): Boolean = a == b

private class CleanAccount(
    val name: String,
    val role: String?,
    val currency: Currency,
    val iban: String?,
    val bic: String?,
    val accountNumber: String?,
    val openingBalance: BigDecimal,
    val openingBalanceDate: LocalDate?,
    val virtualBalance: BigDecimal?,
    val monthlyPaymentDate: LocalDate?,
    val liabilityType: String?,
    val liabilityDirection: String?,
    val interest: BigDecimal?,
    val interestPeriod: String?,
    val notes: String?,
)

/** Validates [draft] for an account of [type] ([existing] when updating) like POST/PUT /api/v1/accounts. */
private fun DemoLedger.checkAccount(draft: AccountDraft, type: AccountType, existing: DemoAccount?): CleanAccount {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 1024, "name", AppTexts.string(R.string.demo_account_name_missing))
    val taken = accounts.any { it.id != existing?.id && sameFamily(it.type, type) && it.name.equals(name, ignoreCase = true) }
    if (name.isNotEmpty() && taken) {
        errors.add("name", AppTexts.string(R.string.demo_account_name_taken))
    }
    val ownCurrency = type == AccountType.ASSET || type == AccountType.LIABILITY

    var role: String? = null
    var monthlyPaymentDate: LocalDate? = null
    var virtualBalance: BigDecimal? = null
    if (type == AccountType.ASSET) {
        role = draft.role?.apiValue ?: existing?.role
        if (role == null) errors.add("account_role", AppTexts.string(R.string.demo_account_role_missing))
        if (role == AccountRole.CREDIT_CARD.apiValue) {
            monthlyPaymentDate = draft.monthlyPaymentDate
            if (monthlyPaymentDate == null) errors.add("monthly_payment_date", AppTexts.string(R.string.demo_credit_card_payment_date_missing))
        }
        virtualBalance = draft.virtualBalance?.money()
        if (virtualBalance != null && virtualBalance.signum() <= 0) {
            errors.add("virtual_balance", AppTexts.string(R.string.demo_virtual_balance_not_positive))
        }
    }

    var liabilityType: String? = null
    var liabilityDirection: String? = null
    var interest: BigDecimal? = null
    var interestPeriod: String? = null
    if (type == AccountType.LIABILITY) {
        liabilityType = draft.liabilityType?.apiValue ?: existing?.liabilityType
        if (liabilityType == null) errors.add("liability_type", AppTexts.string(R.string.demo_liability_type_missing))
        liabilityDirection = draft.liabilityDirection?.apiValue ?: existing?.liabilityDirection
        if (liabilityDirection == null) errors.add("liability_direction", AppTexts.string(R.string.demo_liability_direction_missing))
        interest = draft.interest
        if (interest != null && (interest.signum() < 0 || interest > BigDecimal(100))) {
            errors.add("interest", AppTexts.string(R.string.demo_interest_range))
        }
        interestPeriod = draft.interestPeriod?.apiValue
    }

    val currency: Currency = if (!ownCurrency) {
        existing?.currency ?: primary
    } else {
        val code = draft.currencyCode.clean()
        // Only a listed one: byCode also knows currencies an account cannot be kept in (see LocalCurrencies).
        val chosen = if (code == null || code.equals(existing?.currency?.code, ignoreCase = true)) {
            existing?.currency ?: primary
        } else {
            currencies.all.firstOrNull { it.code.equals(code, ignoreCase = true) }
        }
        if (chosen == null) {
            errors.add("currency_code", AppTexts.string(R.string.demo_currency_unknown))
            primary
        } else {
            if (existing != null && chosen.code != existing.currency.code) {
                if (!currencies.converts && hasAmountsInItsCurrency(existing.id)) {
                    errors.add("currency_code", AppTexts.string(R.string.local_currency_fixed))
                } else if (piggyBanks.any { existing.id in it.savedByAccount }) {
                    errors.add("currency_code", AppTexts.string(R.string.demo_currency_linked_piggy))
                }
            }
            chosen
        }
    }

    val iban = draft.iban?.filterNot { it.isWhitespace() }?.uppercase()?.takeIf { it.isNotEmpty() }
    if (iban != null) {
        if (!isValidIban(iban)) {
            errors.add("iban", AppTexts.string(R.string.demo_iban_invalid))
        } else if (accounts.any { other ->
                other.id != existing?.id && other.iban == iban && !isAllowedDuplicate(type, other.type)
            }
        ) {
            errors.add("iban", AppTexts.string(R.string.demo_iban_taken))
        }
    }
    val bic = draft.bic.clean()
    if (bic != null && !BIC_PATTERN.matches(bic)) errors.add("bic", AppTexts.string(R.string.demo_bic_invalid))
    val accountNumber = draft.accountNumber?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() }
    if (accountNumber != null) {
        if (accountNumber.length > 255) {
            errors.add("account_number", AppTexts.string(R.string.demo_account_number_too_long))
        } else if (type != AccountType.LIABILITY && accounts.any { other ->
                other.id != existing?.id && other.type != AccountType.LIABILITY && other.accountNumber == accountNumber &&
                    !isAllowedDuplicate(type, other.type)
            }
        ) {
            errors.add("account_number", AppTexts.string(R.string.demo_account_number_taken))
        }
    }

    var openingBalance = ZERO_MONEY
    var openingBalanceDate: LocalDate? = null
    if (ownCurrency) {
        val amount = draft.openingBalance?.money()?.takeIf { it.signum() != 0 }
        val date = draft.openingBalanceDate
        if (amount != null && date == null) errors.add("opening_balance_date", AppTexts.string(R.string.demo_opening_balance_date_missing))
        if (date != null && draft.openingBalance == null) errors.add("opening_balance", AppTexts.string(R.string.demo_opening_balance_missing))
        if (amount != null && date != null) {
            openingBalance = if (type == AccountType.LIABILITY) {
                if (liabilityDirection == LiabilityDirection.CREDIT.apiValue) amount.abs() else amount.abs().negate()
            } else {
                amount
            }
            // A seeded account keeps "before all history" when the editor sends back the date it was shown.
            openingBalanceDate = if (existing != null && existing.openingBalanceDate == null &&
                date == seededOpeningDate() && openingBalance.compareTo(existing.openingBalance) == 0
            ) {
                null
            } else {
                date
            }
        }
    }
    val notes = draft.notes.clean()
    errors.checkNotes(notes, 32768)
    errors.throwIfAny()
    return CleanAccount(
        name = name,
        role = role,
        currency = currency,
        iban = iban,
        bic = bic,
        accountNumber = accountNumber,
        openingBalance = openingBalance,
        openingBalanceDate = openingBalanceDate,
        virtualBalance = virtualBalance,
        monthlyPaymentDate = monthlyPaymentDate,
        liabilityType = liabilityType,
        liabilityDirection = liabilityDirection,
        interest = interest,
        interestPeriod = interestPeriod,
        notes = notes,
    )
}

/**
 * Whether transactions or recurring transactions hold amounts in the currency of account [id]: without exchange rates
 * they could not follow it into another one. Its opening balance can, that is one number the user sees in the editor.
 */
private fun DemoLedger.hasAmountsInItsCurrency(id: String): Boolean =
    index.groupsByAccount[id].orEmpty().any { it.type != TransactionType.OPENING_BALANCE } ||
        recurrences.any { recurrence -> recurrence.transactions.any { it.sourceId == id || it.destinationId == id } }

/** An IBAN may exist once on an expense and once on a revenue account; any other duplicate is refused. */
private fun isAllowedDuplicate(type: AccountType, other: AccountType): Boolean =
    (type == AccountType.EXPENSE && other == AccountType.REVENUE) || (type == AccountType.REVENUE && other == AccountType.EXPENSE)

/** ISO 13616 check: country code, check digits and mod 97 == 1. */
internal fun isValidIban(iban: String): Boolean {
    if (iban.length !in 15..34 || !iban.all { it.isLetterOrDigit() && it.code < 128 }) return false
    if (!iban[0].isLetter() || !iban[1].isLetter() || !iban[2].isDigit() || !iban[3].isDigit()) return false
    val rearranged = iban.substring(4) + iban.substring(0, 4)
    val digits = buildString {
        for (char in rearranged) append(if (char.isDigit()) char.toString() else (char.uppercaseChar() - 'A' + 10).toString())
    }
    return BigInteger(digits).mod(BigInteger.valueOf(97)) == BigInteger.ONE
}

internal fun DemoLedger.accountDraft(id: String): AccountDraft {
    val account = requireAccount(id)
    val ownCurrency = account.type == AccountType.ASSET || account.type == AccountType.LIABILITY
    val opening = if (ownCurrency) openingBalanceOf(account) else null
    return AccountDraft(
        name = account.name,
        type = account.type,
        role = AccountRole.fromApi(account.role),
        currencyCode = account.currency.code.takeIf { ownCurrency },
        iban = account.iban,
        bic = account.bic,
        accountNumber = account.accountNumber,
        // The amount of a liability is positive, its direction gives the sign.
        openingBalance = opening?.amount?.let { if (account.type == AccountType.LIABILITY) it.abs() else it },
        openingBalanceDate = opening?.date,
        virtualBalance = account.virtualBalance,
        active = account.active,
        includeInNetWorth = account.includeInNetWorth,
        notes = account.notes,
        monthlyPaymentDate = account.monthlyPaymentDate,
        liabilityType = LiabilityType.fromApi(account.liabilityType),
        liabilityDirection = LiabilityDirection.fromApi(account.liabilityDirection),
        interest = account.interest,
        interestPeriod = InterestPeriod.fromApi(account.interestPeriod),
        groupTitle = findObjectGroup(account.groupId)?.title,
    )
}

internal fun DemoLedger.createAccount(draft: AccountDraft, today: LocalDate): Account {
    val type = draft.type
    if (type != AccountType.ASSET && type != AccountType.EXPENSE && type != AccountType.REVENUE && type != AccountType.LIABILITY) {
        throw validation("type", AppTexts.string(R.string.demo_account_type_unsupported))
    }
    val clean = checkAccount(draft, type, existing = null)
    val ordered = type == AccountType.ASSET || type == AccountType.LIABILITY
    val account = DemoAccount(
        id = nextId(DemoLedger.KIND_ACCOUNT),
        name = clean.name,
        type = type,
        role = clean.role,
        currency = clean.currency,
        openingBalance = ZERO_MONEY,
        active = draft.active,
        includeInNetWorth = draft.includeInNetWorth,
        accountNumber = clean.accountNumber,
        iban = clean.iban,
        bic = clean.bic,
        liabilityType = clean.liabilityType,
        liabilityDirection = clean.liabilityDirection,
        interest = clean.interest,
        interestPeriod = clean.interestPeriod,
        virtualBalance = clean.virtualBalance,
        monthlyPaymentDate = clean.monthlyPaymentDate,
        notes = clean.notes,
        order = if (ordered) (accounts.filter { it.type == type }.maxOfOrNull { it.order ?: 0 } ?: 0) + 1 else null,
        groupId = resolveObjectGroup(draft.groupTitle, current = null),
    )
    accounts += account
    invalidate()
    setOpeningBalance(account, clean.openingBalance, clean.openingBalanceDate)
    return this.account(account.id, today)
}

/** [draft].type is ignored: an account never changes its family (a liability may switch loan/debt/mortgage). */
internal fun DemoLedger.updateAccount(id: String, draft: AccountDraft, today: LocalDate): Account {
    val existing = requireAccount(id)
    val clean = checkAccount(draft, existing.type, existing)
    // The hidden account on the other side of an opening balance can be opened from the transaction and edited too.
    val isOwn = existing.type in DemoLedger.OWN_ACCOUNTS
    val keepsSeededAmount = clean.openingBalance.signum() != 0 && clean.openingBalanceDate == null
    val updated = existing.copy(
        name = clean.name,
        role = clean.role,
        currency = clean.currency,
        openingBalance = if (keepsSeededAmount) existing.openingBalance else ZERO_MONEY,
        openingBalanceDate = null,
        active = draft.active,
        includeInNetWorth = draft.includeInNetWorth,
        accountNumber = clean.accountNumber,
        iban = clean.iban,
        bic = clean.bic,
        liabilityType = clean.liabilityType,
        liabilityDirection = clean.liabilityDirection,
        interest = clean.interest,
        interestPeriod = clean.interestPeriod,
        virtualBalance = clean.virtualBalance,
        monthlyPaymentDate = clean.monthlyPaymentDate,
        notes = clean.notes,
        groupId = resolveObjectGroup(draft.groupTitle, existing.groupId),
    )
    replaceAccount(id) { updated }
    if (updated.name != existing.name || updated.displayType() != existing.displayType()) {
        val displayType = updated.displayType()
        rewriteSplits { split ->
            var result = split
            if (split.sourceId == id) result = result.copy(sourceName = updated.name, sourceType = displayType)
            if (split.destinationId == id) result = result.copy(destinationName = updated.name, destinationType = displayType)
            result
        }
    }
    if (updated.name != existing.name) {
        if (isOwn) renameOpeningBalance(existing, updated)
        renameInRules(
            oldName = existing.name,
            newName = updated.name,
            triggerTypes = ACCOUNT_NAME_TRIGGERS,
            actionTypes = setOf(
                "set_source_account", "set_destination_account", "convert_withdrawal", "convert_deposit", "convert_transfer",
            ),
        )
    }
    followNumberInRules(existing.iban, updated.iban, alsoKeptAs = updated.accountNumber)
    followNumberInRules(existing.accountNumber, updated.accountNumber, alsoKeptAs = updated.iban)
    if (isOwn && !keepsSeededAmount) setOpeningBalance(updated, clean.openingBalance, clean.openingBalanceDate)
    invalidate()
    return account(id, today)
}

private val ACCOUNT_NAME_TRIGGERS: Set<String> = listOf("source_account", "destination_account", "account")
    .flatMap { family -> listOf("_is", "_contains", "_starts", "_ends").map { family + it } }
    .toSet()

private val ACCOUNT_NUMBER_TRIGGERS: Set<String> = listOf("source_account_nr", "destination_account_nr", "account_nr")
    .flatMap { family -> listOf("_is", "_contains", "_starts", "_ends").map { family + it } }
    .toSet()

/**
 * Conditions on the old number of an account (or its IBAN) get the new one. (The server writes the IBAN also over an old
 * account number.) A removed number leaves them as they are, an empty condition would be invalid; so does one that has
 * only moved to the other field, where the conditions still find it.
 */
private fun DemoLedger.followNumberInRules(old: String?, new: String?, alsoKeptAs: String?) {
    if (old == null || new == null || old == new || old == alsoKeptAs) return
    renameInRules(old, new, triggerTypes = ACCOUNT_NUMBER_TRIGGERS, actionTypes = emptySet())
}

/**
 * Deletes the account like the server: every transaction group with a split on it (also transfers, which changes
 * other balances), every recurrence that uses it, its share in piggy banks (a piggy bank left without accounts is
 * deleted too, the server would make it unreachable).
 */
internal fun DemoLedger.deleteAccount(id: String) {
    requireAccount(id)
    val doomedGroups = groups.filter { group -> group.splits.any { it.sourceId == id || it.destinationId == id } }
        .mapTo(HashSet()) { it.id }
    removeGroups(doomedGroups)
    val doomedRecurrences = recurrences.filter { recurrence ->
        recurrence.transactions.any { it.sourceId == id || it.destinationId == id }
    }.mapTo(HashSet()) { it.id }
    recurrences.removeAll { it.id in doomedRecurrences }
    recurrenceOfGroup.values.removeAll { it in doomedRecurrences }
    val emptied = HashSet<String>()
    for (position in piggyBanks.indices) {
        val piggyBank = piggyBanks[position]
        if (id !in piggyBank.savedByAccount) continue
        val remaining = LinkedHashMap(piggyBank.savedByAccount).apply { remove(id) }
        if (remaining.isEmpty()) emptied += piggyBank.id
        piggyBanks[position] = piggyBank.copy(savedByAccount = remaining)
    }
    piggyBanks.removeAll { it.id in emptied }
    piggyEvents.removeAll { it.piggyBankId in emptied }
    if (emptied.isNotEmpty()) clearRecurrenceLinks { if (it.piggyBankId in emptied) it.copy(piggyBankId = null) else it }
    accounts.removeAll { it.id == id }
    invalidate()
}

internal fun DemoLedger.currencyList(): List<Currency> = currencies.all

// =================================================================================================================
// Rules and recurrences touched by renames and deletes

/** Rewrites trigger values of [triggerTypes] and action values of [actionTypes] equal to [oldName]. */
internal fun DemoLedger.renameInRules(oldName: String, newName: String, triggerTypes: Set<String>, actionTypes: Set<String>) {
    for (position in rules.indices) {
        val rule = rules[position]
        val triggers = rule.triggers.map {
            if (it.type in triggerTypes && it.value.equals(oldName, ignoreCase = true)) it.copy(value = newName) else it
        }
        val actions = rule.actions.map {
            if (it.type in actionTypes && it.value.equals(oldName, ignoreCase = true)) it.copy(value = newName) else it
        }
        if (triggers != rule.triggers || actions != rule.actions) rules[position] = rule.copy(triggers = triggers, actions = actions)
    }
}

/** Applies [transform] to every recurrence transaction. */
internal fun DemoLedger.clearRecurrenceLinks(transform: (DemoRecurrenceTransaction) -> DemoRecurrenceTransaction) {
    for (position in recurrences.indices) {
        val recurrence = recurrences[position]
        val transactions = recurrence.transactions.map(transform)
        if (transactions != recurrence.transactions) recurrences[position] = recurrence.copy(transactions = transactions)
    }
}

// =================================================================================================================
// Categories

private fun DemoLedger.checkCategory(draft: CategoryDraft, existingId: String?): Pair<String, String?> {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 100, "name", AppTexts.string(R.string.demo_category_name_missing))
    if (name.isNotEmpty() && categories.any { it.id != existingId && it.name.equals(name, ignoreCase = true) }) {
        errors.add("name", MSG_NAME_TAKEN)
    }
    val notes = draft.notes.clean()
    errors.checkNotes(notes, 65535)
    errors.throwIfAny()
    return name to notes
}

internal fun DemoLedger.requireCategory(id: String): DemoCategory =
    findCategory(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_category_not_found, id))

internal fun DemoLedger.createCategory(draft: CategoryDraft): Category {
    val (name, notes) = checkCategory(draft, existingId = null)
    val category = addCategory(name, notes, resolveObjectGroup(draft.groupTitle, current = null))
    return toDomain(category, spent = emptyList(), earned = emptyList())
}

/** A rename also renames the category in transactions and in rule triggers (category_is) and actions (set_category). */
internal fun DemoLedger.updateCategory(id: String, draft: CategoryDraft): Category {
    val existing = requireCategory(id)
    val (name, notes) = checkCategory(draft, existingId = id)
    val updated = existing.copy(name = name, notes = notes, groupId = resolveObjectGroup(draft.groupTitle, existing.groupId))
    categories[categories.indexOfFirst { it.id == id }] = updated
    if (name != existing.name) {
        rewriteSplits { if (it.categoryId == id) it.copy(categoryName = name) else it }
        renameInRules(existing.name, name, triggerTypes = setOf("category_is"), actionTypes = setOf("set_category"))
    }
    invalidate()
    return toDomain(updated, spent = emptyList(), earned = emptyList())
}

/** Transactions keep existing without the category; recurrences lose it too. Rules keep the old name. */
internal fun DemoLedger.deleteCategory(id: String) {
    requireCategory(id)
    categories.removeAll { it.id == id }
    rewriteSplits { if (it.categoryId == id) it.copy(categoryId = null, categoryName = null) else it }
    clearRecurrenceLinks { if (it.categoryId == id) it.copy(categoryId = null) else it }
    invalidate()
}

// =================================================================================================================
// Tags

internal fun DemoLedger.requireTag(id: String): Tag =
    tags.firstOrNull { it.id == id } ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_tag_not_found, id))

private fun DemoLedger.checkTag(draft: TagDraft, existingId: String?): Tag {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 1024, "tag", AppTexts.string(R.string.demo_tag_name_missing))
    if (name.isNotEmpty() && tags.any { it.id != existingId && it.name.equals(name, ignoreCase = true) }) {
        errors.add("tag", MSG_NAME_TAKEN)
    }
    // The server strips line breaks from tag descriptions.
    val description = draft.description?.replace(Regex("[\\r\\n\\t]"), " ").clean()
    errors.checkNotes(description, 32768, "description")
    errors.throwIfAny()
    return Tag(id = existingId ?: "", name = name, description = description, date = draft.date)
}

internal fun DemoLedger.createTag(draft: TagDraft): Tag {
    val clean = checkTag(draft, existingId = null)
    return addTag(clean.name, clean.description, clean.date)
}

/** Renames the tag on its transactions too (rules and recurrences keep the old name, like the server). */
internal fun DemoLedger.updateTag(id: String, draft: TagDraft): Tag {
    val existing = requireTag(id)
    val updated = checkTag(draft, existingId = id)
    tags[tags.indexOfFirst { it.id == id }] = updated
    if (updated.name != existing.name) {
        rewriteSplits { split ->
            if (split.tags.none { it.equals(existing.name, ignoreCase = true) }) {
                split
            } else {
                split.copy(tags = split.tags.map { if (it.equals(existing.name, ignoreCase = true)) updated.name else it })
            }
        }
    }
    invalidate()
    return updated
}

internal fun DemoLedger.deleteTag(id: String) {
    val tag = requireTag(id)
    tags.removeAll { it.id == id }
    rewriteSplits { split ->
        if (split.tags.none { it.equals(tag.name, ignoreCase = true) }) split
        else split.copy(tags = split.tags.filterNot { it.equals(tag.name, ignoreCase = true) })
    }
    invalidate()
}

internal fun DemoLedger.tagTransactions(tagId: String, page: Int, start: LocalDate?, end: LocalDate?): Page<TransactionGroup> {
    val tag = requireTag(tagId)
    val tagged = listed(index.newestFirst.filter(::isOrdinary)) { split ->
        split.tags.any { it.equals(tag.name, ignoreCase = true) } &&
            (start == null || end == null || split.date.toLocalDate() in start..end)
    }
    return paginate(tagged, page)
}

// =================================================================================================================
// Object groups

internal fun DemoLedger.requireObjectGroup(id: String): DemoObjectGroup =
    findObjectGroup(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_object_group_not_found, id))

internal fun DemoLedger.objectGroupList(): List<ObjectGroup> =
    objectGroups.sortedWith(compareBy<DemoObjectGroup> { it.order }.thenComparator { a, b -> collator.compare(a.title, b.title) })
        .map { ObjectGroup(id = it.id, title = it.title, order = it.order) }

/** Members of the group; categories with their spending and subscriptions with their pay dates in today's month. */
internal fun DemoLedger.objectGroupMembers(id: String, today: LocalDate): ObjectGroupMembers {
    requireObjectGroup(id)
    val monthStart = today.withDayOfMonth(1)
    val monthEnd = today.withDayOfMonth(today.lengthOfMonth())
    return ObjectGroupMembers(
        accounts = accounts.filter { it.groupId == id }.sortedWith(accountOrder)
            .map { toDomain(it, balanceOf(it, today), index.lastActivity[it.id]) },
        categories = categoryList(monthStart, monthEnd).filter { it.groupId == id },
        piggyBanks = piggyBankList().filter { it.groupId == id },
        subscriptions = subscriptions.filter { it.groupId == id }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
            .map { toDomain(it, monthStart, monthEnd, today) },
    )
}

/** Renames the group and/or moves it to position [order] (1-based); the others shift and are renumbered 1..n. */
internal fun DemoLedger.updateObjectGroup(id: String, title: String, order: Int?): ObjectGroup {
    val existing = requireObjectGroup(id)
    val errors = DemoLedger.Errors()
    val clean = title.trim()
    errors.checkName(clean, 1024, "title", AppTexts.string(R.string.demo_group_title_missing))
    if (clean.isNotEmpty() && objectGroups.any { it.id != id && it.title.equals(clean, ignoreCase = true) }) {
        errors.add("title", AppTexts.string(R.string.demo_group_title_taken))
    }
    errors.throwIfAny()
    val sorted = objectGroups.sortedBy { it.order }.toMutableList()
    val position = sorted.indexOfFirst { it.id == id }
    val moved = sorted.removeAt(position).copy(title = clean)
    val target = ((order ?: existing.order) - 1).coerceIn(0, sorted.size)
    sorted.add(target, moved)
    objectGroups.clear()
    sorted.forEachIndexed { i, group -> objectGroups += group.copy(order = i + 1) }
    invalidate()
    val result = objectGroups.first { it.id == id }
    return ObjectGroup(id = result.id, title = result.title, order = result.order)
}

/** Detaches every member (accounts, categories, piggy banks, subscriptions), deletes the group, renumbers the rest. */
internal fun DemoLedger.deleteObjectGroup(id: String) {
    requireObjectGroup(id)
    accounts.replaceAll { if (it.groupId == id) it.copy(groupId = null) else it }
    categories.replaceAll { if (it.groupId == id) it.copy(groupId = null) else it }
    piggyBanks.replaceAll { if (it.groupId == id) it.copy(groupId = null) else it }
    subscriptions.replaceAll { if (it.groupId == id) it.copy(groupId = null) else it }
    objectGroups.removeAll { it.id == id }
    val renumbered = objectGroups.sortedBy { it.order }.mapIndexed { i, group -> group.copy(order = i + 1) }
    objectGroups.clear()
    objectGroups += renumbered
    invalidate()
}

// =================================================================================================================
// Budgets

internal fun DemoLedger.requireBudget(id: String): DemoBudget =
    findBudget(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_budget_not_found, id))

/** The budget with spending and limits of today's month. */
internal fun DemoLedger.budget(id: String, today: LocalDate): Budget =
    toDomain(requireBudget(id), today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()))

internal fun DemoLedger.budgetDraft(id: String): BudgetDraft {
    val budget = requireBudget(id)
    val auto = budget.autoType != AutoBudgetType.NONE
    return BudgetDraft(
        name = budget.name,
        active = budget.active,
        notes = budget.notes,
        autoBudgetType = budget.autoType,
        autoBudgetAmount = budget.autoAmount.takeIf { auto },
        autoBudgetPeriod = budget.autoPeriod,
        autoBudgetCurrencyCode = budget.autoCurrency.code.takeIf { auto },
    )
}

private class CleanBudget(val name: String, val notes: String?, val amount: BigDecimal?, val currency: Currency)

private fun DemoLedger.checkBudget(draft: BudgetDraft, existing: DemoBudget?): CleanBudget {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 100, "name", AppTexts.string(R.string.demo_budget_name_missing))
    if (name.isNotEmpty() && budgets.any { it.id != existing?.id && it.name.equals(name, ignoreCase = true) }) {
        errors.add("name", MSG_NAME_TAKEN)
    }
    // The server strips line breaks from budget notes.
    val notes = draft.notes?.replace(Regex("[\\r\\n\\t]"), " ").clean()
    errors.checkNotes(notes, 32768)
    val auto = draft.autoBudgetType != AutoBudgetType.NONE
    val amount = draft.autoBudgetAmount?.money()
    if (auto && (amount == null || amount.signum() <= 0)) {
        errors.add("auto_budget_amount", AppTexts.string(R.string.demo_auto_budget_amount_missing))
    }
    val code = draft.autoBudgetCurrencyCode.clean()
    val currency = when {
        // Kept only while there is an automatic amount in it. One switched off and on again starts in the main currency,
        // which is what the editor shows then.
        code == null -> existing?.autoCurrency?.takeIf { auto && existing.autoType != AutoBudgetType.NONE } ?: primary
        // POST silently falls back to the primary currency; PUT validates the code.
        existing == null -> currencies.byCode(code) ?: primary
        else -> currencies.byCode(code) ?: run {
            errors.add("auto_budget_currency_code", AppTexts.string(R.string.demo_currency_unknown))
            primary
        }
    }
    errors.throwIfAny()
    return CleanBudget(name = name, notes = notes, amount = if (auto) amount else null, currency = currency)
}

/** With an auto-budget the limit of the current period exists at once (POST creates it, like the server). */
internal fun DemoLedger.createBudget(draft: BudgetDraft, today: LocalDate): Budget {
    val clean = checkBudget(draft, existing = null)
    val auto = draft.autoBudgetType != AutoBudgetType.NONE
    if (auto) requireCertainDate(today)
    val budget = DemoBudget(
        id = nextId(DemoLedger.KIND_BUDGET),
        name = clean.name,
        active = draft.active,
        notes = clean.notes,
        order = (budgets.maxOfOrNull { it.order } ?: 0) + 1,
        autoType = draft.autoBudgetType,
        autoAmount = clean.amount,
        autoPeriod = draft.autoBudgetPeriod,
        autoCurrency = clean.currency,
        autoFrom = if (auto) draft.autoBudgetPeriod.nextAfter(today) else null,
    )
    budgets += budget
    if (auto) createFirstLimit(budget, today)
    invalidate()
    return toDomain(budget, today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()))
}

/**
 * Updates the budget. Like the server it never touches the limits that exist: a changed auto-budget applies from the next
 * period on, and one that was switched on (also by activating the budget) starts with the next period, without making up
 * for those it missed. A rename also renames the budget in transactions and in rules (budget_is, set_budget).
 */
internal fun DemoLedger.updateBudget(id: String, draft: BudgetDraft, today: LocalDate): Budget {
    val clean = checkBudget(draft, requireBudget(id))
    if (changesAutomatic(requireBudget(id), draft, clean)) requireCertainDate(today)
    // Usually there is nothing left to do. When the run of today has failed, the present period has the old settings too.
    if (!clockIsBehind(today)) {
        settleRecurrences(today)
        createDueLimits(requireBudget(id), today)
    }
    val existing = requireBudget(id)
    val auto = draft.autoBudgetType != AutoBudgetType.NONE
    val startsAnew = existing.autoType == AutoBudgetType.NONE || draft.autoBudgetPeriod != existing.autoPeriod ||
        (draft.active && !existing.active)
    val updated = existing.copy(
        name = clean.name,
        notes = clean.notes,
        active = draft.active,
        autoType = draft.autoBudgetType,
        autoAmount = clean.amount,
        autoPeriod = draft.autoBudgetPeriod,
        autoCurrency = clean.currency,
        autoFrom = when {
            !auto -> null
            startsAnew -> draft.autoBudgetPeriod.nextAfter(today)
            else -> existing.autoFrom
        },
    )
    budgets[budgets.indexOfFirst { it.id == id }] = updated
    if (clean.name != existing.name) {
        rewriteSplits { if (it.budgetId == id) it.copy(budgetName = clean.name) else it }
        renameInRules(existing.name, clean.name, triggerTypes = setOf("budget_is"), actionTypes = setOf("set_budget"))
    }
    invalidate()
    return toDomain(updated, today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()))
}

private fun changesAutomatic(budget: DemoBudget, draft: BudgetDraft, clean: CleanBudget): Boolean {
    if (budget.autoType == AutoBudgetType.NONE && draft.autoBudgetType == AutoBudgetType.NONE) return false
    return draft.autoBudgetType != budget.autoType || draft.autoBudgetPeriod != budget.autoPeriod || draft.active != budget.active ||
        clean.amount?.compareTo(budget.autoAmount ?: BigDecimal.ZERO) != 0 || clean.currency.code != budget.autoCurrency.code
}

/** Also deletes all its limits; transactions and recurrences lose the budget. */
internal fun DemoLedger.deleteBudget(id: String) {
    requireBudget(id)
    budgets.removeAll { it.id == id }
    budgetLimits.removeAll { it.budgetId == id }
    rewriteSplits { if (it.budgetId == id) it.copy(budgetId = null, budgetName = null) else it }
    clearRecurrenceLinks { if (it.budgetId == id) it.copy(budgetId = null) else it }
    invalidate()
}

/**
 * Sets the amount of exactly [start]..[end]: updates the limit with these dates and currency, creates one, or deletes it
 * when [amount] is null or zero. In a period that has not begun yet, a limit keeps the auto-budget from making its own,
 * and a deleted one makes way for it again.
 */
internal fun DemoLedger.setBudgetLimit(
    budgetId: String,
    start: LocalDate,
    end: LocalDate,
    amount: BigDecimal?,
    currencyCode: String?,
): BudgetLimit? {
    val budget = requireBudget(budgetId)
    val errors = DemoLedger.Errors()
    if (!start.isBefore(end)) errors.add("start", AppTexts.string(R.string.demo_period_start_after_end))
    val code = currencyCode.clean()
    val currency = if (code == null) budget.autoCurrency else currencies.byCode(code)
    if (currency == null) errors.add("currency_code", AppTexts.string(R.string.demo_currency_unknown))
    val value = amount?.money()
    if (value != null && value.signum() < 0) errors.add("amount", AppTexts.string(R.string.demo_amount_not_positive))
    errors.throwIfAny()
    checkNotNull(currency)
    val position = budgetLimits.indexOfFirst {
        it.budgetId == budgetId && it.start == start && it.end == end && it.currency.code == currency.code
    }
    if (value == null || value.signum() == 0) {
        if (position >= 0) budgetLimits.removeAt(position)
        invalidate()
        return null
    }
    val limit = if (position >= 0) {
        budgetLimits[position].copy(amount = value, automatic = false).also { budgetLimits[position] = it }
    } else {
        DemoBudgetLimit(
            id = nextId(DemoLedger.KIND_BUDGET_LIMIT),
            budgetId = budgetId,
            start = start,
            end = end,
            amount = value,
            currency = currency,
        ).also { budgetLimits += it }
    }
    invalidate()
    return toDomain(limit)
}

// =================================================================================================================
// Subscriptions

internal fun DemoLedger.requireSubscription(id: String): DemoSubscription =
    findSubscription(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_subscription_not_found, id))

internal fun DemoLedger.subscriptionDraft(id: String): SubscriptionDraft {
    val subscription = requireSubscription(id)
    return SubscriptionDraft(
        name = subscription.name,
        amountMin = subscription.amountMin,
        amountMax = subscription.amountMax,
        date = subscription.date,
        repeatFrequency = RepeatFrequency.fromApi(subscription.repeatFrequency) ?: RepeatFrequency.MONTHLY,
        skip = subscription.skip,
        endDate = subscription.endDate,
        extensionDate = subscription.extensionDate,
        active = subscription.active,
        currencyCode = subscription.currency.code,
        notes = subscription.notes,
        groupTitle = findObjectGroup(subscription.groupId)?.title,
    )
}

private fun DemoLedger.checkSubscription(draft: SubscriptionDraft, existing: DemoSubscription?): DemoSubscription {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 255, "name", AppTexts.string(R.string.demo_subscription_name_missing))
    if (name.isNotEmpty() && subscriptions.any { it.id != existing?.id && it.name.equals(name, ignoreCase = true) }) {
        errors.add("name", MSG_NAME_TAKEN)
    }
    val min = draft.amountMin.money()
    val max = draft.amountMax.money()
    if (min.signum() <= 0) errors.add("amount_min", AppTexts.string(R.string.demo_amount_not_positive))
    if (max.signum() <= 0) errors.add("amount_max", AppTexts.string(R.string.demo_amount_not_positive))
    if (min.signum() > 0 && max.signum() > 0 && min > max) {
        errors.add("amount_min", AppTexts.string(R.string.demo_subscription_min_over_max))
    }
    val endDate = draft.endDate
    if (endDate != null && !endDate.isAfter(draft.date)) errors.add("end_date", AppTexts.string(R.string.demo_subscription_end_before_first))
    val extensionDate = draft.extensionDate
    if (extensionDate != null && !extensionDate.isAfter(draft.date)) {
        errors.add("extension_date", AppTexts.string(R.string.demo_subscription_extension_before_first))
    }
    if (draft.skip !in 0..31) errors.add("skip", AppTexts.string(R.string.demo_skip_range))
    val code = draft.currencyCode.clean()
    val currency = if (code == null) existing?.currency ?: primary else currencies.byCode(code)
    if (currency == null) errors.add("currency_code", AppTexts.string(R.string.demo_currency_unknown))
    val notes = draft.notes.clean()
    errors.checkNotes(notes, 32768)
    errors.throwIfAny()
    return DemoSubscription(
        id = existing?.id ?: "",
        name = name,
        currency = currency ?: primary,
        amountMin = min,
        amountMax = max,
        date = draft.date,
        endDate = endDate,
        extensionDate = extensionDate,
        repeatFrequency = draft.repeatFrequency.apiValue,
        skip = draft.skip,
        notes = notes,
        active = draft.active,
        order = existing?.order ?: ((subscriptions.maxOfOrNull { it.order } ?: 0) + 1),
        groupId = resolveObjectGroup(draft.groupTitle, existing?.groupId),
    )
}

internal fun DemoLedger.createSubscription(draft: SubscriptionDraft, today: LocalDate): Subscription {
    val subscription = checkSubscription(draft, existing = null).copy(id = nextId(DemoLedger.KIND_SUBSCRIPTION), updatedOn = today)
    subscriptions += subscription
    invalidate()
    return toDomain(subscription, today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()), today)
}

/**
 * A rename also renames it in transactions and rules (bill_* triggers, link_to_bill), and a new price changes the amounts of
 * its rules ([renewRuleAmounts]).
 */
internal fun DemoLedger.updateSubscription(id: String, draft: SubscriptionDraft, today: LocalDate): Subscription {
    val existing = requireSubscription(id)
    val updated = checkSubscription(draft, existing).copy(updatedOn = today)
    subscriptions[subscriptions.indexOfFirst { it.id == id }] = updated
    if (updated.name != existing.name) {
        rewriteSplits { if (it.subscriptionId == id) it.copy(subscriptionName = updated.name) else it }
        renameInRules(
            existing.name,
            updated.name,
            triggerTypes = setOf("bill_is", "bill_contains", "bill_starts", "bill_ends"),
            actionTypes = setOf("link_to_bill"),
        )
    }
    renewRuleAmounts(existing, updated)
    invalidate()
    return toDomain(updated, today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()), today)
}

/**
 * The rules that link payments to [updated] and still want the amounts its editor made of the [old] price want the new one,
 * or no later payment would belong to the subscription. Amounts the user has changed stay. A server leaves them all, but
 * its web interface can link a payment by hand.
 */
private fun DemoLedger.renewRuleAmounts(old: DemoSubscription, updated: DemoSubscription) {
    val (oldLower, oldUpper) = ruleAmountBounds(old.amountMin, old.amountMax)
    val (lower, upper) = ruleAmountBounds(updated.amountMin, updated.amountMax)
    if (oldLower.compareTo(lower) == 0 && oldUpper.compareTo(upper) == 0) return
    fun RuleTrigger.wants(type: String, amount: BigDecimal) =
        this.type == type && !prohibited && value.trim().toBigDecimalOrNull()?.compareTo(amount) == 0
    for (position in rules.indices) {
        val rule = rules[position]
        if (rule.actions.none { it.type == "link_to_bill" && it.value.equals(updated.name, ignoreCase = true) }) continue
        if (rule.triggers.none { it.wants("amount_more", oldLower) } || rule.triggers.none { it.wants("amount_less", oldUpper) }) continue
        val triggers = rule.triggers.map {
            when {
                it.wants("amount_more", oldLower) -> it.copy(value = lower.toPlainString())
                it.wants("amount_less", oldUpper) -> it.copy(value = upper.toPlainString())
                else -> it
            }
        }
        rules[position] = rule.copy(triggers = triggers)
    }
}

/** Linked transactions stay (without the link); recurrences lose it. */
internal fun DemoLedger.deleteSubscription(id: String) {
    requireSubscription(id)
    subscriptions.removeAll { it.id == id }
    rewriteSplits { if (it.subscriptionId == id) it.copy(subscriptionId = null, subscriptionName = null) else it }
    clearRecurrenceLinks { if (it.subscriptionId == id) it.copy(subscriptionId = null) else it }
    invalidate()
}

// =================================================================================================================
// Piggy banks

internal fun DemoLedger.requirePiggyBank(id: String): DemoPiggyBank =
    findPiggyBank(id) ?: throw FireflyException.NotFound(AppTexts.string(R.string.demo_piggy_bank_not_found, id))

internal fun DemoLedger.piggyBankDraft(id: String): PiggyBankDraft {
    val piggyBank = requirePiggyBank(id)
    return PiggyBankDraft(
        name = piggyBank.name,
        accountIds = piggyBank.savedByAccount.keys.toList(),
        targetAmount = piggyBank.targetAmount,
        currencyId = piggyBank.currency.id,
        startDate = piggyBank.startDate,
        targetDate = piggyBank.targetDate,
        notes = piggyBank.notes,
        groupTitle = findObjectGroup(piggyBank.groupId)?.title,
    )
}

/** The same refusals as for a server (ManagementWriteRequests.updatePiggyBank) until the user confirmed the loss. */
private fun DemoLedger.checkNoMoneyRemoved(
    existing: DemoPiggyBank,
    linked: List<DemoAccount>,
    target: BigDecimal?,
    errors: DemoLedger.Errors,
) {
    val linkedIds = linked.mapTo(HashSet()) { it.id }
    val (kept, dropped) = existing.savedByAccount.entries.partition { it.key in linkedIds }
    dropped.firstOrNull { it.value.signum() > 0 }?.let { (accountId, amount) ->
        val name = findAccount(accountId)?.name ?: accountId
        errors.add(
            "accounts",
            AppTexts.string(R.string.data_piggy_account_holds_money, name, amount.withoutTrailingZeros().toPlainString()),
        )
    }
    val saved = kept.fold(BigDecimal.ZERO) { sum, entry -> sum + entry.value }
    if (target != null && target.signum() > 0 && saved > target) {
        errors.add(
            "target_amount",
            AppTexts.string(R.string.data_piggy_target_below_saved, saved.withoutTrailingZeros().toPlainString()),
        )
    }
}

private fun DemoLedger.checkPiggyBank(draft: PiggyBankDraft, existing: DemoPiggyBank?, today: LocalDate): DemoPiggyBank {
    val errors = DemoLedger.Errors()
    val name = draft.name.trim()
    errors.checkName(name, 255, "name", AppTexts.string(R.string.demo_piggy_name_missing))
    if (name.isNotEmpty() && piggyBanks.any { it.id != existing?.id && it.name.equals(name, ignoreCase = true) }) {
        errors.add("name", MSG_NAME_TAKEN)
    }
    val accountIds = draft.accountIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (accountIds.isEmpty()) errors.add("accounts", AppTexts.string(R.string.demo_piggy_accounts_missing))
    val linked = accountIds.mapIndexedNotNull { i, accountId ->
        val account = findAccount(accountId)
        if (account == null || (account.type != AccountType.ASSET && account.type != AccountType.LIABILITY)) {
            errors.add("accounts.$i.account_id", AppTexts.string(R.string.demo_piggy_account_type))
            null
        } else {
            account
        }
    }
    val currencyId = draft.currencyId.clean()
    val currency = when {
        currencyId != null -> currencies.byId(currencyId)
        else -> linked.firstOrNull()?.currency ?: existing?.currency ?: primary
    }
    if (currency == null) {
        errors.add("transaction_currency_id", AppTexts.string(R.string.demo_currency_unknown))
    } else if (linked.any { it.currency.code != currency.code }) {
        errors.add("accounts", AppTexts.string(R.string.demo_piggy_accounts_currency, currency.code))
    }
    val target = draft.targetAmount?.money()?.takeIf { it.signum() != 0 }
    if (target != null && target.signum() < 0) errors.add("target_amount", AppTexts.string(R.string.demo_piggy_target_negative))
    // An existing piggy bank may have no start date; only a new one gets today's.
    val startDate = draft.startDate ?: if (existing == null) today else existing.startDate
    val targetDate = draft.targetDate
    if (targetDate != null && startDate != null && !targetDate.isAfter(startDate)) {
        errors.add("target_date", AppTexts.string(R.string.demo_piggy_target_date_before_start))
    }
    val notes = draft.notes.clean()
    errors.checkNotes(notes, 65000)
    if (existing != null && !draft.moneyRemovalConfirmed) checkNoMoneyRemoved(existing, linked, target, errors)
    errors.throwIfAny()

    // Kept accounts keep their saved amount, new ones start empty, removed ones lose their share (like PUT).
    val saved = LinkedHashMap<String, BigDecimal>()
    for (account in linked) saved[account.id] = existing?.savedByAccount?.get(account.id) ?: ZERO_MONEY
    if (target != null) {
        // A lower target removes the excess, from the first linked account on (removeAmountFromAll of the server).
        var excess = saved.values.fold(BigDecimal.ZERO) { sum, amount -> sum + amount } - target
        for (accountId in saved.keys.toList()) {
            if (excess.signum() <= 0) break
            val amount = saved.getValue(accountId)
            val taken = amount.min(excess)
            saved[accountId] = (amount - taken).money()
            excess -= taken
        }
    }
    return DemoPiggyBank(
        id = existing?.id ?: "",
        name = name,
        currency = currency ?: primary,
        targetAmount = target,
        startDate = startDate,
        targetDate = targetDate,
        savedByAccount = saved,
        notes = notes,
        order = existing?.order ?: ((piggyBanks.maxOfOrNull { it.order } ?: 0) + 1),
        groupId = resolveObjectGroup(draft.groupTitle, existing?.groupId),
    )
}

internal fun DemoLedger.createPiggyBank(draft: PiggyBankDraft, today: LocalDate): PiggyBank {
    val piggyBank = checkPiggyBank(draft, existing = null, today).copy(id = nextId(DemoLedger.KIND_PIGGY_BANK))
    piggyBanks += piggyBank
    invalidate()
    return toDomain(piggyBank)
}

/** A rename also renames it in the rules (update_piggy). */
internal fun DemoLedger.updatePiggyBank(id: String, draft: PiggyBankDraft, today: LocalDate): PiggyBank {
    val existing = requirePiggyBank(id)
    val updated = checkPiggyBank(draft, existing, today)
    piggyBanks[piggyBanks.indexOfFirst { it.id == id }] = updated
    if (updated.name != existing.name) {
        renameInRules(existing.name, updated.name, triggerTypes = emptySet(), actionTypes = setOf("update_piggy"))
    }
    invalidate()
    return toDomain(updated)
}

internal fun DemoLedger.deletePiggyBank(id: String) {
    requirePiggyBank(id)
    piggyBanks.removeAll { it.id == id }
    piggyEvents.removeAll { it.piggyBankId == id }
    clearRecurrenceLinks { if (it.piggyBankId == id) it.copy(piggyBankId = null) else it }
    invalidate()
}
